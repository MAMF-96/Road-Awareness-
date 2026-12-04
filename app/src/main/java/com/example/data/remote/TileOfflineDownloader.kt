package com.example.data.remote

import com.example.config.AppConfig
import com.example.data.local.TileCacheDao
import com.example.data.local.TileCacheEntity
import com.example.data.model.DecodedTileArtifact
import com.example.data.model.GraphDataSource
import com.example.data.model.MapService
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import com.example.data.remote.TileSourceResolver.buildTileRequest
import com.example.data.remote.TileRoadGraphSource.Companion.computeTileBounds
import com.example.data.remote.TileRoadGraphSource.Companion.decodeEntityToArtifact


internal class TileOfflineDownloader(
  private val tileCacheDao: TileCacheDao,
  private val binaryCodec: TileBinaryCodec,
  private val client: OkHttpClient,
  private val clockMs: () -> Long,
  private val resolver: TileVectorSourceResolver,
  private val invalidateTileJsonCache: () -> Unit,
) {
  /**
   * Pins [tiles] for offline use (Settings -> Offline areas): the same request, Room row and decode
   * path as live loading, written to the pinned dir. Already pinned tiles are skipped; a valid rolling
   * `.bin` plus its Room row is pinned with no network. 404/410 refreshes the TileJSON once and retries.
   * [onTile] is called once per tile, never concurrently. Cancellation-cooperative.
   */
  internal suspend fun downloadTilesForOffline(
    tiles: List<ZxyTile>,
    mode: TravelMode = TravelMode.DRIVING,
    /** Update: re-download every tile (ignore already pinned and rolling copies). Old pinned files stay until replaced. */
    force: Boolean = false,
    onTile: suspend (OfflineTileResult) -> Unit,
  ) {
    withContext(Dispatchers.IO) {
      val callbackLock = Mutex()
      suspend fun report(r: OfflineTileResult) {
        callbackLock.withLock { onTile(r) }
      }

      binaryCodec.sweepPinnedTmp()
      // Phase 1: local only (already pinned, or rolling .bin + Room raw bytes).
      val needNet = ArrayList<ZxyTile>()
      if (force) needNet.addAll(tiles)
      for (chunk in (if (force) emptyList() else tiles).chunked(OFFLINE_LOCAL_CHUNK)) {
        ensureActive()
        val notPinned = ArrayList<ZxyTile>(chunk.size)
        for (t in chunk) {
          if (binaryCodec.hasPinned(t.key)) {
            report(OfflineTileResult.Pinned(t.key, binaryCodec.pinnedBytes(listOf(t.key)), fromNetwork = false))
          } else {
            notPinned += t
          }
        }
        if (notPinned.isEmpty()) continue
        val rows = tileCacheDao.getTiles(notPinned.map { it.key }).associateBy { it.tileKey }
        for (t in notPinned) {
          val row = rows[t.key]
          val bin = if (row != null) binaryCodec.readIfValid(t.key, mode) else null
          if (row != null && bin != null) {
            binaryCodec.writePinned(bin, row.rawBytes)
            if (binaryCodec.hasPinned(t.key)) {
              report(OfflineTileResult.Pinned(t.key, binaryCodec.pinnedBytes(listOf(t.key)), fromNetwork = false))
              continue
            }
          }
          needNet += t
        }
      }
      if (needNet.isEmpty()) return@withContext

      // Phase 2: network.
      if (DebugNetworkSimulator.isOfflineBlocked() || DebugNetworkSimulator.isTilesBlocked()) {
        for (t in needNet) report(OfflineTileResult.Failed(t.key, "offline", isNetworkError = true))
        return@withContext
      }
      val resolved = resolver.resolveVectorSource(forceNetwork = false, service = MapService.OPENFREEMAP)
      val firstSrc = resolved.getOrNull()
      if (firstSrc == null || !firstSrc.hasTransportationLayer) {
        val reason =
          firstSrc?.diagnosticError
            ?: resolved.exceptionOrNull()?.message
            ?: "TileJSON unavailable"
        val networkError = firstSrc == null && resolved.exceptionOrNull() is IOException
        for (t in needNet) report(OfflineTileResult.Failed(t.key, reason, isNetworkError = networkError))
        return@withContext
      }
      val srcRef = AtomicReference<ResolvedVectorSource>(firstSrc)
      val refreshLock = Mutex()
      val netSem = Semaphore(AppConfig.MAX_PARALLEL_TILE_DECODES)
      for (chunk in needNet.chunked(OFFLINE_NET_CHUNK)) {
        ensureActive()
        coroutineScope {
          chunk.map { tile ->
            async {
              netSem.withPermit {
                report(downloadOneTileForOffline(tile, mode, srcRef, refreshLock))
              }
            }
          }.awaitAll()
        }
      }
    }
  }

  private suspend fun downloadOneTileForOffline(
    tile: ZxyTile,
    mode: TravelMode,
    srcRef: AtomicReference<ResolvedVectorSource>,
    refreshLock: Mutex,
  ): OfflineTileResult {
    var retried404 = false
    while (true) {
      currentCoroutineContext().ensureActive()
      val src = srcRef.get()
      val response: Pair<Int, ByteArray?> =
        try {
          executeCancellable(buildTileRequest(src, tile))
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          return OfflineTileResult.Failed(tile.key, t.message ?: t::class.java.simpleName, isNetworkError = t is IOException)
        }
      val code = response.first
      val bytes = response.second
      if (code in 200..299) return pinNetworkTile(tile, bytes, mode)
      if ((code == 404 || code == 410) && !retried404) {
        retried404 = true
        // Same recovery as live loading: the TileJSON template rolled over. Refresh once for all tiles.
        val refreshFailed =
          refreshLock.withLock {
            if (srcRef.get() !== src) {
              false
            } else {
              invalidateTileJsonCache()
              val re = resolver.resolveVectorSource(forceNetwork = true, service = MapService.OPENFREEMAP).getOrNull()
              if (re != null) srcRef.set(re)
              re == null
            }
          }
        if (refreshFailed) return OfflineTileResult.Failed(tile.key, "HTTP $code (TileJSON refresh failed)")
        continue
      }
      return OfflineTileResult.Failed(tile.key, "HTTP $code")
    }
  }

  /** Async OkHttp call: Cancel aborts the in-flight request instead of waiting for it. Returns (code, body if 2xx). */
  private suspend fun executeCancellable(request: Request): Pair<Int, ByteArray?> =
    suspendCancellableCoroutine { cont ->
      val call = client.newCall(request)
      cont.invokeOnCancellation { runCatching { call.cancel() } }
      call.enqueue(
        object : Callback {
          override fun onFailure(call: Call, e: IOException) {
            cont.resumeWithException(e)
          }

          override fun onResponse(call: Call, response: Response) {
            val result =
              runCatching {
                response.use { resp -> resp.code to (if (resp.isSuccessful) resp.body?.bytes() else null) }
              }
            result.fold(
              onSuccess = { cont.resume(it) },
              onFailure = { cont.resumeWithException(it) },
            )
          }
        },
      )
    }

  private suspend fun pinNetworkTile(tile: ZxyTile, bytes: ByteArray?, mode: TravelMode): OfflineTileResult {
    val nowTs = clockMs()
    if (bytes != null && bytes.isNotEmpty()) {
      val entity = TileCacheEntity(tile.key, tile.z, tile.x, tile.y, bytes, nowTs)
      tileCacheDao.upsertTiles(listOf(entity))
      val dec = decodeEntityToArtifact(entity, mode, fromCache = false, clockMs)
      val art = dec.getOrNull() ?: return OfflineTileResult.Failed(tile.key, dec.exceptionOrNull()?.message ?: "decode error")
      binaryCodec.write(art, mode)
      binaryCodec.writePinned(art, bytes)
    } else {
      // HTTP 200 with an empty body = genuinely empty tile (ocean/desert): pin as an .empty marker.
      val emptyBounds = computeTileBounds(tile.z, tile.x, tile.y)
      val emptyArt =
        DecodedTileArtifact(
          tileKey = tile.key,
          z = tile.z,
          x = tile.x,
          y = tile.y,
          bounds = emptyBounds,
          graph = RoadGraph(emptyMap(), emptyMap(), emptyMap(), nowTs, fromCache = false, GraphDataSource.TILES, listOf(emptyBounds)),
          labels = emptyList(),
          pois = emptyList(),
          fetchedAtMs = nowTs,
          isEmptyDecoded = true,
        )
      binaryCodec.writePinned(emptyArt, null)
    }
    if (!binaryCodec.hasPinned(tile.key)) return OfflineTileResult.Failed(tile.key, "disk write failed")
    return OfflineTileResult.Pinned(tile.key, binaryCodec.pinnedBytes(listOf(tile.key)), fromNetwork = true)
  }

  private companion object {
    private const val OFFLINE_LOCAL_CHUNK = 64
    private const val OFFLINE_NET_CHUNK = 24
  }
}
