package com.example.data.remote

import com.example.config.AppConfig
import com.example.data.interfaces.CorridorGraphUpdate
import com.example.data.interfaces.MapDataSource
import com.example.data.local.TileCacheDao
import com.example.data.local.TileCacheEntity
import com.example.data.model.BilingualName
import com.example.data.model.BorderEndpointInfo
import com.example.data.model.BorderStitchStats
import com.example.data.model.DecodedTileArtifact
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LiveMapVectorFeature
import com.example.data.model.LoadedTileBounds
import com.example.data.model.MapService
import com.example.data.model.MvtDecodeStageInfo
import com.example.data.model.NearbyTileLabelDiagnostic
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.OverpassRequestLog
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RoadGraph
import com.example.data.model.TileDecodeTiming
import com.example.data.model.TileFetchStageInfo
import com.example.data.model.TileNameLabelRecord
import com.example.data.model.TileUrlResolutionInfo
import com.example.data.model.TravelMode
import com.example.data.model.UnnamedStreetLabelAudit
import com.example.domain.GeoMath
import com.example.domain.TileEndpointPlanarizer
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.tan
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import com.example.data.remote.TileSourceResolver.buildTileRequest
import com.example.data.remote.TileSourceResolver.tileUrlFor

/**
 * MapDataSource backed by z14 MVT vector tiles from the same keyless vector source as MAP_STYLE_LIGHT_URL.
 * Supports incremental per-tile streaming, bounded concurrency (3), binary disk caching of pre-decoded
 * stitched tiles (stitched_z14 .bin files, 30-day / 200 MB LRU), spatial hash label attachment, and POI extraction.
 */
class TileRoadGraphSource(
  private val tileCacheDao: TileCacheDao,
  private val styleCacheDir: File,
  private val client: OkHttpClient = defaultOkHttpClient(),
  private val styleUrl: String = AppConfig.MAP_STYLE_LIGHT_URL,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) : MapDataSource {

  private val binaryCodec = TileBinaryCodec(styleCacheDir, clockMs = clockMs)

  private val _requestLogs = MutableStateFlow<List<OverpassRequestLog>>(emptyList())
  override val requestLogs: StateFlow<List<OverpassRequestLog>> = _requestLogs.asStateFlow()

  private val _tileUrlInfo = MutableStateFlow(TileUrlResolutionInfo())
  val tileUrlInfo: StateFlow<TileUrlResolutionInfo> = _tileUrlInfo.asStateFlow()

  private val _tileFetchInfo = MutableStateFlow(TileFetchStageInfo())
  val tileFetchInfo: StateFlow<TileFetchStageInfo> = _tileFetchInfo.asStateFlow()

  private val _mvtDecodeInfo = MutableStateFlow(MvtDecodeStageInfo())
  val mvtDecodeInfo: StateFlow<MvtDecodeStageInfo> = _mvtDecodeInfo.asStateFlow()

  @Volatile private var cachedVectorSource: ResolvedVectorSource? = null
  private val vectorSourceResolver =
    TileVectorSourceResolver(client, styleCacheDir, styleUrl, clockMs, _tileUrlInfo, { cachedVectorSource }, { cachedVectorSource = it })
  private val offlineDownloader =
    TileOfflineDownloader(tileCacheDao, binaryCodec, client, clockMs, vectorSourceResolver, ::invalidateTileJsonCache)
  @Volatile private var lastTileRowsPruneMs = 0L

  fun diskStats(): TileBinaryCodec.DiskStats = binaryCodec.getDiskStats()

  fun invalidateTileJsonCache() {
    cachedVectorSource = null
    runCatching { File(styleCacheDir, "vector_tilejson.json").delete() }
    runCatching { File(styleCacheDir, "light_style.json").delete() }
  }

  suspend fun forceInvalidateTileJsonAndClearCache() {
    withContext(Dispatchers.IO) {
      invalidateTileJsonCache()
      tileCacheDao.clearAll()
      binaryCodec.clearAll()
    }
  }

  override fun fetchCorridorStream(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    forceRefresh: Boolean,
  ): Flow<Result<CorridorGraphUpdate>> =
    fetchCorridorStreamWithWindow(
      center = center,
      headingDeg = headingDeg,
      mode = mode,
      horizonMeters = if (mode == TravelMode.DRIVING) AppConfig.DRIVING_DEFAULT_HORIZON_M else AppConfig.WALKING_LOOKAHEAD_M,
      alreadyInMemoryFreshKeys = emptySet(),
      trailingBreadcrumbs = emptyList(),
      forceRefresh = forceRefresh,
    )

  fun computeRequiredTiles(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    horizonMeters: Double,
    trailingBreadcrumbs: List<GeoPoint> = emptyList(),
    zoom: Int = AppConfig.TILE_GRAPH_ZOOM,
  ): Pair<String, List<ZxyTile>> {
    val (cx, cy) = latLonToTile(center.lat, center.lon, zoom)
    val centerTileKey = "${zoom}_${cx}_${cy}"
    val aheadM =
      if (mode == TravelMode.DRIVING) horizonMeters.coerceIn(AppConfig.DRIVING_MIN_LOOKAHEAD_M, AppConfig.DRIVING_MAX_LOOKAHEAD_M)
      else AppConfig.WALKING_LOOKAHEAD_M
    val corridorWidthM = if (mode == TravelMode.DRIVING) 380.0 else 220.0
    val ordered = LinkedHashSet<ZxyTile>()
    val nInt = 1 shl zoom

    // 1. Center tile first
    ordered += ZxyTile(zoom, ((cx % nInt) + nInt) % nInt, cy.coerceIn(0, nInt - 1))

    // 2. Tiles along heading up to horizonMeters (400m steps -> center + ahead)
    val stepM = 450.0
    var d = stepM
    while (d <= aheadM + 200.0) {
      val aheadPt = GeoMath.offsetPoint(center, headingDeg, min(d, aheadM))
      val leftPt = GeoMath.offsetPoint(aheadPt, (headingDeg + 270.0) % 360.0, corridorWidthM)
      val rightPt = GeoMath.offsetPoint(aheadPt, (headingDeg + 90.0) % 360.0, corridorWidthM)
      for (pt in listOf(aheadPt, leftPt, rightPt)) {
        val (tx, ty) = latLonToTile(pt.lat, pt.lon, zoom)
        ordered += ZxyTile(zoom, ((tx % nInt) + nInt) % nInt, ty.coerceIn(0, nInt - 1))
      }
      d += stepM
    }

    // 3. 3x3 around user (side + immediate behind)
    for (dy in -1..1) {
      for (dx in -1..1) {
        val wx = (((cx + dx) % nInt) + nInt) % nInt
        val wy = (cy + dy).coerceIn(0, nInt - 1)
        ordered += ZxyTile(zoom, wx, wy)
      }
    }

    // 4. Trailing breadcrumbs (up to 2 km behind)
    for (bp in trailingBreadcrumbs) {
      val (tx, ty) = latLonToTile(bp.lat, bp.lon, zoom)
      ordered += ZxyTile(zoom, ((tx % nInt) + nInt) % nInt, ty.coerceIn(0, nInt - 1))
    }

    return centerTileKey to ordered.toList()
  }

  fun fetchCorridorStreamWithWindow(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    horizonMeters: Double,
    alreadyInMemoryFreshKeys: Set<String> = emptySet(),
    trailingBreadcrumbs: List<GeoPoint> = emptyList(),
    forceRefresh: Boolean = false,
  ): Flow<Result<CorridorGraphUpdate>> =
    channelFlow {
      val startMs = clockMs()
      val roadServiceAtStart = MapServiceRuntime.roadService()
      if (forceRefresh) {
        invalidateTileJsonCache()
      }

      val resolvedFromDiskOrMem = resolveVectorSource(forceNetwork = forceRefresh)
      var vecSrc =
        if (resolvedFromDiskOrMem.isSuccess) {
          resolvedFromDiskOrMem.getOrThrow()
        } else {
          // Even if style/TileJSON fetch failed, check if we still have cached Room/binary tiles!
          null
        }

      val zoom =
        if (vecSrc != null) minOf(AppConfig.TILE_GRAPH_ZOOM, vecSrc.maxZoom).coerceAtLeast(10)
        else AppConfig.TILE_GRAPH_ZOOM
      val (centerTileKey, tilesNeeded) =
        computeRequiredTiles(center, headingDeg, mode, horizonMeters, trailingBreadcrumbs, zoom)
      val tilesToWork =
        if (forceRefresh) tilesNeeded
        else tilesNeeded.filter { it.key !in alreadyInMemoryFreshKeys }

      if (tilesToWork.isEmpty() && alreadyInMemoryFreshKeys.isNotEmpty()) {
        // Everything required in window is already fresh in memory!
        _tileFetchInfo.value =
          TileFetchStageInfo(
            ok = true,
            centerTileKey = centerTileKey,
            requestedCount = tilesNeeded.size,
            okCount = tilesNeeded.size,
            cacheHitCount = tilesNeeded.size,
            netHitCount = 0,
            totalBytes = 0L,
            lastHttpStatus = "MEM",
            contentEncoding = "memory",
            durationMs = 1L,
            reason = null,
          )
        return@channelFlow
      }

      // Phase A: Fast read from pre-decoded binary cache (`stitched_z14/*.bin`) and Room PBF cache
      val binaryHits = ArrayList<DecodedTileArtifact>()
      val needRoomOrNet = ArrayList<ZxyTile>()
      // Room rows are only needed for tiles whose `.bin` is missing; load them lazily, once, for those.
      val binArtifacts = HashMap<String, DecodedTileArtifact?>()
      if (!forceRefresh) {
        for (t in tilesToWork) {
          binArtifacts[t.key] = readLocalOrRepair(t, mode, ignoreTtl = DebugNetworkSimulator.isOfflineBlocked())
        }
      }
      val cachedRowsByKey =
        if (forceRefresh) emptyMap()
        else {
          val missKeys = tilesToWork.map { it.key }.filter { binArtifacts[it] == null }
          if (missKeys.isEmpty()) emptyMap() else tileCacheDao.getTiles(missKeys).associateBy { it.tileKey }
        }

      val freshPbfRows = ArrayList<TileCacheEntity>()
      val stalePbfRows = ArrayList<TileCacheEntity>()
      val missingTiles = ArrayList<ZxyTile>()

      for (t in tilesToWork) {
        if (!forceRefresh) {
          val binArt = binArtifacts[t.key]
          if (binArt != null) {
            binaryHits += binArt
            val age = clockMs() - binArt.fetchedAtMs
            val offlineToggle = DebugNetworkSimulator.isOfflineBlocked()
            // Center: refresh after 10 min. Any tile older than the TTL can only be a pinned offline-area
            // copy (the rolling read enforces the TTL): serve it now and refetch it when online.
            if (!offlineToggle &&
              ((age >= AppConfig.DATA_UPDATING_STALE_AGE_MS && t.key == centerTileKey) || age >= AppConfig.CACHE_TTL_MS)
            ) {
              missingTiles += t
            }
            continue
          }
        }
        val row = cachedRowsByKey[t.key]
        when {
          row == null || forceRefresh -> missingTiles += t
          (clockMs() - row.fetchedAtMs) >= AppConfig.CACHE_TTL_MS -> {
            stalePbfRows += row
            if (!DebugNetworkSimulator.isOfflineBlocked()) missingTiles += t
          }
          else -> freshPbfRows += row
        }
        needRoomOrNet += t
      }

      val totalGunzipMs = AtomicLong(0L)
      val totalDecodeMs = AtomicLong(0L)
      val cumulativeLayerCounts = LinkedHashMap<String, Int>()
      val cumulativeSamples = mutableListOf<String>()
      var maxExtentObserved = 4096
      val decodeLock = Mutex()
      val emittedCount = AtomicInteger(0)
      val totalBytesAtomic = AtomicLong(0L)

      suspend fun publishArtifact(artifact: DecodedTileArtifact, isFromNet: Boolean, isPartial: Boolean, log: OverpassRequestLog?) {
        decodeLock.withLock {
          emittedCount.incrementAndGet()
          for ((lk, lv) in artifact.layerCounts) {
            cumulativeLayerCounts[lk] = (cumulativeLayerCounts[lk] ?: 0) + lv
          }
          if (artifact.extent > maxExtentObserved) maxExtentObserved = artifact.extent
          if (cumulativeSamples.size < 3) {
            for (s in artifact.sampleCoords) {
              if (cumulativeSamples.size < 3) cumulativeSamples += s
            }
          }
          artifact.timing?.let { tm ->
            totalGunzipMs.addAndGet(tm.gunzipMs)
            totalDecodeMs.addAndGet(tm.decodeMs)
          }
          val layersSummary =
            if (cumulativeLayerCounts.isEmpty()) "none"
            else cumulativeLayerCounts.entries.joinToString(", ") { "${it.key}:${it.value}" }
          _mvtDecodeInfo.value =
            MvtDecodeStageInfo(
              ok = true,
              tileCount = emittedCount.get(),
              layersSummary = layersSummary,
              extent = maxExtentObserved,
              sampleCoords = if (cumulativeSamples.isEmpty()) "-" else cumulativeSamples.joinToString(" | "),
              durationMs = (clockMs() - startMs).coerceAtLeast(1L),
              errorReason = null,
              timingBreakdown = "gunzip=${totalGunzipMs.get()}ms dec=${totalDecodeMs.get()}ms bin=${binaryHits.size}",
            )
        }
        send(
          Result.success(
            CorridorGraphUpdate(
              graph = artifact.graph,
              isPartialOrStale = isPartial,
              isFromNetwork = isFromNet,
              requestLog = log,
              tileKey = artifact.tileKey,
              decodedArtifacts = listOf(artifact),
              pois = artifact.pois,
              emptyTileKeys = if (artifact.isEmptyDecoded) setOf(artifact.tileKey) else emptySet(),
            )
          )
        )
      }

      if (binaryHits.isNotEmpty()) {
        for ((idx, binArt) in binaryHits.withIndex()) {
          val isLastLocal = idx == binaryHits.lastIndex && freshPbfRows.isEmpty() && stalePbfRows.isEmpty()
          publishArtifact(
            artifact = binArt,
            isFromNet = false,
            isPartial = missingTiles.isNotEmpty() || !isLastLocal,
            log = null,
          )
        }
      }

      // Decode cached PBF rows concurrently (max 3) & emit incrementally as each finishes
      val pbfToDecode = freshPbfRows + stalePbfRows
      if (pbfToDecode.isNotEmpty()) {
        totalBytesAtomic.addAndGet(pbfToDecode.sumOf { it.rawBytes.size.toLong() })
        val decodeSem = Semaphore(AppConfig.MAX_PARALLEL_TILE_DECODES)
        var firstDecodeErr: String? = null
        coroutineScope {
          pbfToDecode.mapIndexed { idx, row ->
            async(Dispatchers.Default) {
              decodeSem.withPermit {
                val res = decodeEntityToArtifact(row, mode, fromCache = true, clockMs)
                if (res.isSuccess) {
                  val art = res.getOrThrow()
                  binaryCodec.write(art, mode, row.rawBytes)
                  publishArtifact(
                    artifact = art,
                    isFromNet = false,
                    isPartial = missingTiles.isNotEmpty() || idx < pbfToDecode.lastIndex,
                    log = null,
                  )
                } else if (firstDecodeErr == null) {
                  firstDecodeErr = res.exceptionOrNull()?.message
                }
              }
            }
          }.awaitAll()
        }
        if (emittedCount.get() == 0 && firstDecodeErr != null) {
          _mvtDecodeInfo.value = _mvtDecodeInfo.value.copy(ok = false, errorReason = firstDecodeErr)
        }
      }

      val localHitsCount = binaryHits.size + pbfToDecode.size
      if (localHitsCount > 0 && missingTiles.isEmpty()) {
        _tileFetchInfo.value =
          TileFetchStageInfo(
            ok = true,
            centerTileKey = centerTileKey,
            requestedCount = tilesNeeded.size,
            okCount = tilesNeeded.size,
            cacheHitCount = localHitsCount,
            netHitCount = 0,
            totalBytes = totalBytesAtomic.get(),
            lastHttpStatus = if (binaryHits.isNotEmpty() && pbfToDecode.isEmpty()) "BIN" else "CACHE",
            contentEncoding = "cache",
            durationMs = (clockMs() - startMs).coerceAtLeast(1L),
            reason = null,
          )
        appendLog(
          OverpassRequestLog(
            endpoint = "tile-cache",
            durationMs = (clockMs() - startMs).coerceAtLeast(1L),
            cellsFetched = 0,
            cellsCached = localHitsCount,
            succeeded = true,
            timestampMs = clockMs(),
            source = "tiles",
            method = "CACHE",
            protocol = "local",
            status = "CACHE",
          )
        )
        return@channelFlow
      }

      if (missingTiles.isEmpty()) return@channelFlow

      // Resolve TileJSON if we didn't have it yet
      if (vecSrc == null) {
        val reRes = resolveVectorSource(forceNetwork = true)
        if (reRes.isFailure) {
          val err = reRes.exceptionOrNull() ?: IOException("Style fetch failed")
          _tileUrlInfo.value =
            TileUrlResolutionInfo(
              ok = false,
              howResolved = "style->tilejson",
              template = "",
              scheme = "xyz",
              fetchedAtMs = clockMs(),
              reason = err.message ?: "Style fetch failed",
            )
          appendLog(
            OverpassRequestLog(
              endpoint = styleUrl,
              durationMs = (clockMs() - startMs).coerceAtLeast(1L),
              cellsFetched = 0,
              cellsCached = localHitsCount,
              failures = listOf(err.message ?: "Style fetch failed"),
              succeeded = false,
              timestampMs = clockMs(),
              source = "tiles",
              method = "GET",
              protocol = "http/1.1",
              status = "ERR",
            )
          )
          if (localHitsCount == 0 && alreadyInMemoryFreshKeys.isEmpty()) {
            MapServiceRuntime.reportFailure(roadServiceAtStart, err.message ?: "style fetch failed")
            send(Result.failure(err))
          }
          return@channelFlow
        }
        vecSrc = reRes.getOrThrow()
      }

      if (!vecSrc.hasTransportationLayer) {
        val msg = vecSrc.diagnosticError ?: "transportation layer missing in TileJSON"
        _tileUrlInfo.value =
          TileUrlResolutionInfo(
            ok = false,
            howResolved = vecSrc.howResolved,
            template = vecSrc.tileUrlTemplate,
            scheme = vecSrc.scheme,
            fetchedAtMs = vecSrc.fetchedAtMs,
            reason = msg,
          )
        if (localHitsCount == 0 && alreadyInMemoryFreshKeys.isEmpty()) {
          send(Result.failure(IOException(msg)))
        }
        return@channelFlow
      }

      // Phase B: Download & decode missing tiles with concurrency = 3, prioritizing user's center tile
      val fetchStart = clockMs()
      val netSem = Semaphore(AppConfig.MAX_PARALLEL_TILE_DECODES)
      val srcMutex = Mutex()
      val refreshed404 = AtomicInteger(0)
      val downloadedEntities = ArrayList<TileCacheEntity>()
      val failures = ArrayList<String>()
      var lastProtocol = "http/1.1"
      var lastStatus = "200"
      var lastEncoding = "identity"
      var lastUrl = vecSrc.tileUrlTemplate
      val netOkCount = AtomicInteger(0)

      suspend fun fetchAndEmitSingleTile(tile: ZxyTile, isCenter: Boolean) {
        netSem.withPermit {
          var retried404 = false
          while (true) {
            val activeSrc = srcMutex.withLock { vecSrc!! }
            val tileUrl = tileUrlFor(activeSrc, tile)
            var shouldRetry = false
            try {
              val req = buildTileRequest(activeSrc, tile)
              client.newCall(req).execute().use { resp ->
                srcMutex.withLock {
                  lastUrl = tileUrl
                  lastProtocol = resp.protocol.toString()
                  lastStatus = resp.code.toString()
                  lastEncoding = resp.header("Content-Encoding")?.takeIf { it.isNotBlank() } ?: "identity"
                }
                if (resp.isSuccessful) {
                  val bytes = resp.body?.bytes()
                  val nowTs = clockMs()
                  if (bytes != null && bytes.isNotEmpty()) {
                    totalBytesAtomic.addAndGet(bytes.size.toLong())
                    val entity =
                      TileCacheEntity(
                        tileKey = tile.key,
                        z = tile.z,
                        x = tile.x,
                        y = tile.y,
                        rawBytes = bytes,
                        fetchedAtMs = nowTs,
                      )
                    srcMutex.withLock { downloadedEntities += entity }
                    tileCacheDao.upsertTiles(listOf(entity))
                    if (nowTs - lastTileRowsPruneMs >= 60L * 60L * 1000L) {
                      lastTileRowsPruneMs = nowTs // at most hourly
                      runCatching { tileCacheDao.deleteOlderThan(nowTs - AppConfig.CACHE_TTL_MS) }
                    }
                    val decRes = decodeEntityToArtifact(entity, mode, fromCache = false, clockMs)
                    if (decRes.isSuccess) {
                      val art = decRes.getOrThrow()
                      binaryCodec.write(art, mode, entity.rawBytes)
                      val doneNow = netOkCount.incrementAndGet()
                      val isLastNet = doneNow >= missingTiles.size
                      publishArtifact(
                        artifact = art,
                        isFromNet = true,
                        isPartial = !isLastNet,
                        log = null,
                      )
                    } else {
                      srcMutex.withLock {
                        failures += "${tile.key}: ${decRes.exceptionOrNull()?.message ?: "decode error"}"
                      }
                    }
                  } else {
                    // HTTP 200 with empty body = genuinely empty map tile (ocean/desert)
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
                    val doneNow = netOkCount.incrementAndGet()
                    publishArtifact(
                      artifact = emptyArt,
                      isFromNet = true,
                      isPartial = doneNow < missingTiles.size,
                      log = null,
                    )
                  }
                } else if ((resp.code == 404 || resp.code == 410) && !retried404) {
                  retried404 = true
                  if (refreshed404.compareAndSet(0, 1)) {
                    invalidateTileJsonCache()
                    val reResolved = resolveVectorSource(forceNetwork = true)
                    if (reResolved.isSuccess) {
                      srcMutex.withLock { vecSrc = reResolved.getOrThrow() }
                      shouldRetry = true
                    } else {
                      srcMutex.withLock { failures += "${tile.key}: HTTP ${resp.code} (TileJSON refresh failed)" }
                    }
                  } else {
                    shouldRetry = true
                  }
                } else {
                  srcMutex.withLock { failures += "${tile.key}: HTTP ${resp.code}" }
                }
              }
            } catch (ce: CancellationException) {
              throw ce
            } catch (t: Throwable) {
              srcMutex.withLock {
                lastUrl = tileUrl
                lastStatus = "ERR"
                failures += "${tile.key}: ${t.message ?: t::class.java.simpleName}"
              }
            }
            if (!shouldRetry) break
            if (isCenter) continue
          }
        }
      }

      // Center tile first if missing so user sees their own road in < 1s
      val centerTile = missingTiles.firstOrNull { it.key == centerTileKey }
      val restTiles = missingTiles.filterNot { it.key == centerTileKey }
      if (centerTile != null) {
        fetchAndEmitSingleTile(centerTile, isCenter = true)
      }
      if (restTiles.isNotEmpty()) {
        coroutineScope {
          restTiles.map { tile ->
            async(Dispatchers.IO) {
              fetchAndEmitSingleTile(tile, isCenter = false)
            }
          }.awaitAll()
        }
      }

      val fetchDur = (clockMs() - fetchStart).coerceAtLeast(1L)
      val okTotal = localHitsCount + netOkCount.get() + alreadyInMemoryFreshKeys.size
      _tileFetchInfo.value =
        TileFetchStageInfo(
          ok = okTotal > 0,
          centerTileKey = centerTileKey,
          requestedCount = tilesNeeded.size,
          okCount = okTotal,
          cacheHitCount = localHitsCount + alreadyInMemoryFreshKeys.size,
          netHitCount = netOkCount.get(),
          totalBytes = totalBytesAtomic.get(),
          lastHttpStatus = lastStatus,
          contentEncoding = lastEncoding,
          durationMs = fetchDur,
          reason = failures.firstOrNull(),
        )

      val log =
        OverpassRequestLog(
          endpoint = lastUrl,
          durationMs = fetchDur,
          cellsFetched = netOkCount.get(),
          cellsCached = localHitsCount + alreadyInMemoryFreshKeys.size,
          failures = failures,
          succeeded = netOkCount.get() > 0 || localHitsCount > 0,
          timestampMs = clockMs(),
          source = "tiles",
          method = "GET",
          protocol = lastProtocol,
          status = lastStatus,
          responseSizeKb = totalBytesAtomic.get() / 1024.0,
        )
      appendLog(log)

      if (netOkCount.get() == 0 && localHitsCount == 0 && alreadyInMemoryFreshKeys.isEmpty()) {
        MapServiceRuntime.reportFailure(roadServiceAtStart, ProtomapsConfig.redact(failures.firstOrNull() ?: "Tile fetch failed"))
        send(Result.failure(IOException(failures.firstOrNull() ?: "Tile fetch failed")))
      }
    }.flowOn(Dispatchers.IO)

  suspend fun fetchMissingTileKeys(
    tileKeys: Set<String>,
    mode: TravelMode,
  ): List<DecodedTileArtifact> =
    withContext(Dispatchers.IO) {
      if (tileKeys.isEmpty()) {
        return@withContext emptyList()
      }
      val parsed =
        tileKeys.mapNotNull { key ->
          val parts = key.split('_')
          if (parts.size != 3) return@mapNotNull null
          val z = parts[0].toIntOrNull() ?: return@mapNotNull null
          val x = parts[1].toIntOrNull() ?: return@mapNotNull null
          val y = parts[2].toIntOrNull() ?: return@mapNotNull null
          ZxyTile(z, x, y)
        }.take(6)
      if (parsed.isEmpty()) return@withContext emptyList()

      val out = ArrayList<DecodedTileArtifact>(parsed.size)
      val needNet = ArrayList<ZxyTile>()
      val cachedRows = tileCacheDao.getTiles(parsed.map { it.key }).associateBy { it.tileKey }
      for (t in parsed) {
        val binArt = readLocalOrRepair(t, mode, ignoreTtl = false)
        if (binArt != null) {
          out += binArt
          continue
        }
        val row = cachedRows[t.key]
        if (row != null && (clockMs() - row.fetchedAtMs) < AppConfig.CACHE_TTL_MS) {
          val dec = decodeEntityToArtifact(row, mode, fromCache = true, clockMs)
          if (dec.isSuccess) {
            val art = dec.getOrThrow()
            binaryCodec.write(art, mode, row.rawBytes)
            out += art
            continue
          }
        }
        needNet += t
      }
      if (needNet.isEmpty()) return@withContext out
      // Debug offline toggle: local + pinned reads above still serve; only the network is skipped.
      if (DebugNetworkSimulator.isTilesBlocked() || DebugNetworkSimulator.isOfflineBlocked()) {
        return@withContext out
      }

      val vecSrc = resolveVectorSource(forceNetwork = false).getOrNull() ?: return@withContext out
      if (!vecSrc.hasTransportationLayer) return@withContext out

      for (tile in needNet) {
        runCatching {
          val req = buildTileRequest(vecSrc, tile)
          client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
              android.util.Log.w("TileRoadGraphSource", "Tile ${tile.z}/${tile.x}/${tile.y} fetch failed: HTTP ${resp.code}")
              return@use
            }
            val bytes = resp.body?.bytes()
            val nowTs = clockMs()
            if (bytes != null && bytes.isNotEmpty()) {
              val entity = TileCacheEntity(tile.key, tile.z, tile.x, tile.y, bytes, nowTs)
              tileCacheDao.upsertTiles(listOf(entity))
              val dec = decodeEntityToArtifact(entity, mode, fromCache = false, clockMs)
              if (dec.isSuccess) {
                val art = dec.getOrThrow()
                binaryCodec.write(art, mode, entity.rawBytes)
                out += art
              }
            } else {
              val emptyBounds = computeTileBounds(tile.z, tile.x, tile.y)
              out +=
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
            }
          }
        }
      }
      out
    }

  override suspend fun fetchCorridorGraph(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    radiusMeters: Double,
    forceRefresh: Boolean,
  ): Result<RoadGraph> =
    withContext(Dispatchers.IO) {
      val collected = ArrayList<RoadGraph>()
      var lastFailure: Throwable? = null
      fetchCorridorStream(center, headingDeg, mode, forceRefresh).collect { res ->
        res.fold(
          onSuccess = { collected += it.graph },
          onFailure = { lastFailure = it },
        )
      }
      if (collected.isEmpty()) {
        Result.failure(lastFailure ?: IOException("No tile graph produced"))
      } else {
        Result.success(mergeGraphsSimple(collected))
      }
    }

  override suspend fun getCachedCellCount(): Int =
    withContext(Dispatchers.IO) { tileCacheDao.countTiles() }

  suspend fun getOldestFetchedAtMs(): Long? =
    withContext(Dispatchers.IO) { tileCacheDao.getOldestFetchedAtMs() }

  override suspend fun clearCache() {
    withContext(Dispatchers.IO) {
      invalidateTileJsonCache()
      tileCacheDao.clearAll()
      binaryCodec.clearAll()
    }
  }

  /** Bytes on disk of the pinned (offline-area) files for these tile keys. */
  fun pinnedBytesFor(keys: Collection<String>): Long = binaryCodec.pinnedBytes(keys)

  fun deletePinnedTiles(keys: Collection<String>) = binaryCodec.deletePinned(keys)

  /** Removes pinned files no area owns (leftovers of a delete/refresh race). */
  fun sweepOrphanPinned(ownedKeys: Set<String>): Int = binaryCodec.sweepOrphanPinned(ownedKeys)

  /** Raw MVT bytes of a pinned tile (offline name index), or null. */
  fun readPinnedRaw(tileKey: String): ByteArray? = binaryCodec.readPinnedRaw(tileKey)

  fun pinnedDiskStats(): TileBinaryCodec.DiskStats = binaryCodec.pinnedStats()

  suspend fun downloadTilesForOffline(
    tiles: List<ZxyTile>,
    mode: TravelMode = TravelMode.DRIVING,
    /** Update: re-download every tile (ignore already pinned and rolling copies). Old pinned files stay until replaced. */
    force: Boolean = false,
    onTile: suspend (OfflineTileResult) -> Unit,
  ) = offlineDownloader.downloadTilesForOffline(tiles, mode, force, onTile)

  /**
   * Rolling cache, then pinned copy (inside [TileBinaryCodec.readIfValid]); when the pinned `.bin` is
   * unreadable (DECODER_VERSION bump) but its raw `.pbf` exists, re-decode and re-pin it.
   */
  private fun readLocalOrRepair(tile: ZxyTile, mode: TravelMode, ignoreTtl: Boolean): DecodedTileArtifact? {
    val local = binaryCodec.readIfValid(tile.key, mode, ignoreTtl = ignoreTtl)
    if (local != null) return local
    val raw = binaryCodec.readPinnedRaw(tile.key) ?: return null
    val fetchedAt = binaryCodec.pinnedFetchedAtMs(tile.key) ?: clockMs()
    val entity = TileCacheEntity(tile.key, tile.z, tile.x, tile.y, raw, fetchedAt)
    val art = decodeEntityToArtifact(entity, mode, fromCache = true, clockMs).getOrNull() ?: return null
    binaryCodec.refreshPinnedIfPresent(art, raw)
    return art
  }

  private fun appendLog(log: OverpassRequestLog) {
    _requestLogs.value = (listOf(log.copy(endpoint = ProtomapsConfig.redact(log.endpoint))) + _requestLogs.value).take(12)
  }

  private fun resolveVectorSource(
    forceNetwork: Boolean = false,
    service: MapService = MapServiceRuntime.roadService(),
  ): Result<ResolvedVectorSource> = vectorSourceResolver.resolveVectorSource(forceNetwork, service)

  companion object {
    data class DecodeBuildOutput(
      val graph: RoadGraph,
      val decodeInfo: MvtDecodeStageInfo,
    )

    fun defaultOkHttpClient(): OkHttpClient =
      OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(AppConfig.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(AppConfig.READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(AppConfig.CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .addInterceptor(DebugNetworkSimulator.interceptor)
        .build()

    fun tilesCoveringBbox(bbox: GeoBbox, zoom: Int): List<ZxyTile> = TileGeometry.tilesCoveringBbox(bbox, zoom)

    fun tilesCoveringCenter3x3AndBbox(center: GeoPoint, bbox: GeoBbox, zoom: Int): List<ZxyTile> =
      TileGeometry.tilesCoveringCenter3x3AndBbox(center, bbox, zoom)

    fun latLonToTile(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> = TileGeometry.latLonToTile(lat, lon, zoom)

    fun computeTileBounds(z: Int, x: Int, y: Int, extent: Int = 4096): LoadedTileBounds =
      TileGeometry.computeTileBounds(z, x, y, extent)

    fun decodeEntityToArtifact(
      entity: TileCacheEntity,
      mode: TravelMode,
      fromCache: Boolean,
      clockMs: () -> Long = { System.currentTimeMillis() },
    ): Result<DecodedTileArtifact> = TileGraphBuilder.decodeEntityToArtifact(entity, mode, fromCache, clockMs)

    fun buildRoadGraphFromEntities(
      entities: List<TileCacheEntity>,
      mode: TravelMode,
      fromCache: Boolean,
    ): RoadGraph = TileGraphBuilder.buildRoadGraphFromEntities(entities, mode, fromCache)

    fun buildRoadGraphWithStats(
      entities: List<TileCacheEntity>,
      mode: TravelMode,
      fromCache: Boolean,
      clockMs: () -> Long = { System.currentTimeMillis() },
    ): DecodeBuildOutput = TileGraphBuilder.buildRoadGraphWithStats(entities, mode, fromCache, clockMs)

    fun buildRoadGraphFromLiveFeatures(
      features: List<LiveMapVectorFeature>,
      @Suppress("UNUSED_PARAMETER") mode: TravelMode = TravelMode.DRIVING,
      fetchedAtMs: Long = System.currentTimeMillis(),
    ): RoadGraph = TileGraphBuilder.buildRoadGraphFromLiveFeatures(features, mode, fetchedAtMs)

    fun extractLabelsFromTiles(tiles: List<MvtDecoder.MvtTile>): List<TileNameLabelRecord> =
      TileGraphBuilder.extractLabelsFromTiles(tiles)

    fun extractPoisFromTile(tile: MvtDecoder.MvtTile): List<PoiItem> = TileGraphBuilder.extractPoisFromTile(tile)

    fun inspectLabelsNearWay(
      way: OsmWay,
      labels: List<TileNameLabelRecord>,
      radiusMeters: Double = 20.0,
    ): List<NearbyTileLabelDiagnostic> = TileGraphBuilder.inspectLabelsNearWay(way, labels, radiusMeters)

    fun auditUnnamedWaysWithLabels(
      unnamedWaysWithDist: List<Pair<OsmWay, Double>>,
      labels: List<TileNameLabelRecord>,
      radiusMeters: Double = 25.0,
    ): List<UnnamedStreetLabelAudit> = TileGraphBuilder.auditUnnamedWaysWithLabels(unnamedWaysWithDist, labels, radiusMeters)

    /**
     * Converts decoded MVT tiles (`transportation` + `transportation_name`) into a stitched [RoadGraph].
     * Uses a 0.001° spatial hash index for label attachment within 6.0 m with directional alignment filtering.
     */
    fun buildRoadGraphFromDecodedTiles(
      tiles: List<MvtDecoder.MvtTile>,
      @Suppress("UNUSED_PARAMETER") mode: TravelMode = TravelMode.DRIVING,
      fetchedAtMs: Long,
      fromCache: Boolean,
      graphSource: GraphDataSource = GraphDataSource.TILES,
      populateLoadedBounds: Boolean = true,
      preExtractedLabels: List<TileNameLabelRecord>? = null,
    ): RoadGraph =
      TileGraphBuilder.buildRoadGraphFromDecodedTiles(
        tiles, mode, fetchedAtMs, fromCache, graphSource, populateLoadedBounds, preExtractedLabels,
      )

    internal fun sameClassFamily(transportClass: String?, labelClass: String?): Boolean =
      TileGraphBuilder.sameClassFamily(transportClass, labelClass)

    internal fun classFamily(cls: String): String = TileGraphBuilder.classFamily(cls)

    const val DECODER_VERSION = 4
    const val WAY_NS_TILES = 1
    const val WAY_NS_MAP = 2
    const val MAX_WAY_COUNTER = 1L shl 20
    const val MAX_TILE_ZOOM = 16

    fun decodeTileKeyFromWayId(wayId: Long): String? {
      if (wayId >= 0L) return null
      val mag = -wayId
      val ns = ((mag ushr 57) and 0x1FL).toInt()
      if (ns != WAY_NS_TILES && ns != WAY_NS_MAP) return null
      val z = ((mag ushr 52) and 0x1FL).toInt()
      val x = ((mag ushr 36) and 0xFFFFL).toInt()
      val y = ((mag ushr 20) and 0xFFFFL).toInt()
      return "${z}_${x}_${y}"
    }

    fun stitchCrossTileBordersAndComputeStats(
      nodes: MutableMap<Long, OsmNode>,
      ways: MutableMap<Long, OsmWay>,
      nodeToWays: MutableMap<Long, MutableList<Long>>,
      loadedTiles: List<LoadedTileBounds>,
      wayTileKeyOverrides: Map<Long, String> = emptyMap(),
    ): BorderStitchStats =
      TileStitching.stitchCrossTileBordersAndComputeStats(nodes, ways, nodeToWays, loadedTiles, wayTileKeyOverrides)

    fun encodeWayId(namespace: Int, z: Int, x: Int, y: Int, counter: Long): Long {
      require(namespace in 1..31) { "Namespace must be in 1..31 (got $namespace)" }
      require(z in 0..MAX_TILE_ZOOM) { "Zoom must be <= $MAX_TILE_ZOOM (got $z)" }
      require(counter in 0 until MAX_WAY_COUNTER) { "Way counter $counter exceeds < $MAX_WAY_COUNTER" }
      val magnitude =
        (namespace.toLong() shl 57) or
          (z.toLong() shl 52) or
          ((x.toLong() and 0xFFFFL) shl 36) or
          ((y.toLong() and 0xFFFFL) shl 20) or
          counter
      return -magnitude
    }

    internal fun mergeGraphsSimpleWithStats(graphs: List<RoadGraph>): TileStitching.SimpleMergeResult =
      TileStitching.mergeGraphsSimpleWithStats(graphs)

    private fun mergeGraphsSimple(graphs: List<RoadGraph>): RoadGraph = TileStitching.mergeGraphsSimple(graphs)

    fun roundTo1e6(v: Double): Double =
      (v * AppConfig.TILE_ENDPOINT_ROUND_SCALE).roundToLong() / AppConfig.TILE_ENDPOINT_ROUND_SCALE

    fun quantizedNodeId1e6(lat: Double, lon: Double): Long {
      val qLat = (lat * AppConfig.TILE_ENDPOINT_ROUND_SCALE).roundToLong()
      val qLon = (GeoMath.normalizeLon(lon) * AppConfig.TILE_ENDPOINT_ROUND_SCALE).roundToLong()
      val hash = (qLat * 1_000_003L) xor (qLon shl 24) xor (qLon ushr 4)
      return -(kotlin.math.abs(hash and 0x3FFFFFFFFFFFFFFFL) + 1_000_000_000L)
    }
  }
}
