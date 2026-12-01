package com.example.data.offline

import android.content.Context
import android.util.Log
import com.example.data.local.RoadAwarenessDatabase
import com.example.data.model.GeoPoint
import com.example.data.offline.search.OfflineNameIndexer
import com.example.data.offline.search.OfflineSearchDatabase
import com.example.data.remote.DebugNetworkSimulator
import com.example.data.remote.OfflineTileResult
import com.example.data.remote.TileRoadGraphSource
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Offline areas: downloads the road graph (pinned z14 tiles) and the map (MapLibre offline region)
 * around a point, one area at a time, in an app-scoped background scope. Cancel = pause and keep
 * (Resume skips what is already pinned). Owns the process-wide [TileRoadGraphSource] (the VM uses it too),
 * so two codecs never write the same tile dir.
 */
class OfflineRegionManager internal constructor(
  val tileSource: TileRoadGraphSource,
  private val store: OfflineRegionStore,
  private val mapDownloader: OfflineMapDownloader,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + LOGGING_HANDLER),
  private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  /** Offline name search index builder; null = no offline search index (tests). */
  private val nameIndexer: OfflineNameIndexer? = null,
) {
  private val _state = MutableStateFlow(OfflineRegionsUiState())
  val state: StateFlow<OfflineRegionsUiState> = _state.asStateFlow()

  @Volatile private var job: Job? = null
  @Volatile private var activeRegionId: String? = null
  @Volatile private var lastMapProgressEmitMs = 0L

  /** Identifies the current run; an older run's cancel/finally must not touch the newer run's state. */
  private val runToken = AtomicLong(0L)

  /** Running offline name index builds, by region id. */
  private val indexJobs = ConcurrentHashMap<String, Job>()

  private val initJob: Job =
    scope.launch {
      val regions = safeStore { store.markInterruptedAsPaused() }
      publish(regions)
      // Before any download can start (they join initJob): files no area owns are leftovers of a lost delete race.
      if (regions != null) {
        runCatching { tileSource.sweepOrphanPinned(regions.flatMapTo(HashSet()) { it.tileKeys }) }
          .onFailure { logW("orphan pinned sweep failed", it) }
      }
    }

  // Areas downloaded before the name index existed (or whose build never finished a first chunk): index them once.
  private val indexBackfillJob: Job =
    scope.launch {
      initJob.join()
      val indexer = nameIndexer ?: return@launch
      for (r in _state.value.regions) {
        if (r.graphTilesDone <= 0 || r.status == OfflineRegionStatus.DOWNLOADING) continue
        if (indexJobs.containsKey(r.id)) continue
        val has =
          try {
            indexer.hasRows(r.id)
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            logW("offline name index check failed", t)
            true
          }
        if (!has) startNameIndex(r)
      }
    }

  private data class MapResult(val ok: Boolean, val ids: List<Long>, val bytes: Long, val error: String?)

  private enum class RunMode { NEW, RESUME, UPDATE }

  /** Tile count and rough bytes for the confirm text. */
  fun estimate(center: GeoPoint, radiusKm: Int): Pair<Int, Long> {
    val tiles = OfflineAreaMath.graphTiles(OfflineAreaMath.bboxAround(center, radiusKm)).size
    return tiles to OfflineAreaMath.estimateBytes(tiles)
  }

  /** Starts a new area. One download at a time. Returns false if busy, offline or too many tiles. */
  fun downloadAround(center: GeoPoint, radiusKm: Int, name: String): Boolean {
    if (job?.isActive == true) return false
    if (DebugNetworkSimulator.isOfflineBlocked()) {
      _state.update { it.copy(lastError = ERROR_NO_CONNECTION) }
      return false
    }
    val bbox = OfflineAreaMath.bboxAround(center, radiusKm)
    val tiles = OfflineAreaMath.graphTiles(bbox)
    if (tiles.isEmpty() || tiles.size > OfflineAreaMath.MAX_GRAPH_TILES) {
      _state.update { it.copy(lastError = ERROR_TOO_LARGE) }
      return false
    }
    val region =
      OfflineRegion(
        id = UUID.randomUUID().toString(),
        name = name.trim(),
        centerLat = center.lat,
        centerLon = center.lon,
        radiusKm = radiusKm,
        bbox = bbox,
        tileKeys = tiles.map { it.key },
        graphTilesDone = 0,
        graphBytes = 0L,
        mapRegionIds = emptyList(),
        mapBytes = 0L,
        mapComplete = false,
        tileUrlTemplate = null,
        status = OfflineRegionStatus.DOWNLOADING,
        createdAtMs = clockMs(),
      )
    launchRun(region.id, region.tileCount) { RunMode.NEW to region }
    return true
  }

  /**
   * Resume / Retry an existing area (already pinned graph tiles are skipped), or Update it when it is
   * complete and the tile server template changed (everything is downloaded again).
   */
  fun resume(regionId: String): Boolean {
    if (job?.isActive == true) return false
    if (DebugNetworkSimulator.isOfflineBlocked()) {
      _state.update { it.copy(lastError = ERROR_NO_CONNECTION) }
      return false
    }
    val known = _state.value.regions.firstOrNull { it.id == regionId }
    launchRun(regionId, known?.tileCount ?: 0) {
      // Read from the store: right after process start the state list may still be empty.
      val stored = safeStore { store.load() }?.firstOrNull { it.id == regionId } ?: return@launchRun null
      val mode =
        if (stored.status == OfflineRegionStatus.COMPLETE && isUpdateAvailable(stored, currentTemplate())) RunMode.UPDATE
        else RunMode.RESUME
      mode to stored
    }
    return true
  }

  /** Pause and keep: partial data stays usable; Resume or Delete are offered. */
  fun cancel() {
    job?.cancel()
  }

  /** Deletes an area. Tiles shared with another area are kept (ref-counted). */
  fun delete(regionId: String) {
    scope.launch {
      val running = job
      if (running != null && activeRegionId == regionId) running.cancelAndJoin()
      initJob.join()
      dropNameIndex(regionId)
      val all = safeStore { store.load() } ?: return@launch
      val target = all.firstOrNull { it.id == regionId } ?: return@launch
      runCatching { tileSource.deletePinnedTiles(keysSafeToDelete(target, all)) }
        .onFailure { logW("delete pinned tiles failed", it) }
      deleteMapRegions(target.mapRegionIds)
      publish(safeStore { store.remove(regionId) })
      // Again: a startup backfill may have started a build for this area in the meantime.
      dropNameIndex(regionId)
    }
  }

  private suspend fun deleteMapRegions(ids: List<Long>) {
    if (ids.isEmpty()) return
    withTimeoutOrNull(MAP_DELETE_TIMEOUT_MS) {
      withContext(mainDispatcher) {
        suspendCancellableCoroutine<Unit> { cont ->
          mapDownloader.delete(ids) { if (cont.isActive) cont.resume(Unit) }
        }
      }
    }
  }

  /** Rebuilds the area's offline search names from its pinned tiles in the background (replaces a running build). */
  private fun startNameIndex(region: OfflineRegion) {
    val indexer = nameIndexer ?: return
    val previous = indexJobs[region.id]
    val regionId = region.id
    val keys = region.tileKeys
    val job =
      scope.launch {
        previous?.cancelAndJoin()
        try {
          val rows = indexer.indexRegion(regionId, keys)
          logD("offline name index: $rows names for $regionId")
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          logW("offline name index failed", t)
        }
      }
    indexJobs[regionId] = job
    job.invokeOnCompletion { indexJobs.remove(regionId, job) }
  }

  /** Stops a running index build of the area and drops its names. */
  private suspend fun dropNameIndex(regionId: String) {
    val indexer = nameIndexer ?: return
    indexJobs.remove(regionId)?.cancelAndJoin()
    try {
      indexer.deleteRegion(regionId)
    } catch (ce: CancellationException) {
      throw ce
    } catch (t: Throwable) {
      logW("offline name index delete failed", t)
    }
  }

  private fun currentTemplate(): String? = tileSource.tileUrlInfo.value.template.takeIf { it.isNotBlank() }

  private fun publish(regions: List<OfflineRegion>?) {
    if (regions == null) return
    _state.update { it.copy(regions = regions) }
  }

  /** Store IO never crashes the app: failures are logged and read as null. */
  private inline fun safeStore(block: () -> List<OfflineRegion>): List<OfflineRegion>? =
    try {
      block()
    } catch (ce: CancellationException) {
      throw ce
    } catch (t: Throwable) {
      logW("offline region store failed", t)
      null
    }

  /**
   * Starts a run after the previous one (if any, e.g. just cancelled) has fully finished.
   * [prepare] runs inside the job; null = nothing to do.
   */
  private fun launchRun(regionId: String, expectedTiles: Int, prepare: suspend () -> Pair<RunMode, OfflineRegion>?) {
    val token = runToken.incrementAndGet()
    activeRegionId = regionId
    _state.update {
      it.copy(active = OfflineDownloadProgress(regionId, 0, expectedTiles, 0L, 0L, 0L), lastError = null)
    }
    val previous = job
    job =
      scope.launch {
        previous?.join()
        initJob.join()
        val prepared = prepare()
        if (prepared == null) {
          endRun(token)
          return@launch
        }
        val (mode, initial) = prepared
        runOnce(token, mode, initial.copy(status = OfflineRegionStatus.DOWNLOADING))
      }
  }

  private fun endRun(token: Long) {
    if (runToken.get() != token) return
    activeRegionId = null
    _state.update { it.copy(active = null) }
  }

  private suspend fun runOnce(token: Long, mode: RunMode, initial: OfflineRegion) {
    var region = initial
    var pinned = 0
    val createdMapIds = AtomicReference<List<Long>>(emptyList())
    val tiles = region.tileKeys.mapNotNull { OfflineAreaMath.parseTileKey(it) }
    try {
      _state.update { st ->
        val a = st.active
        if (runToken.get() != token || a == null) st else st.copy(active = a.copy(graphTotal = tiles.size))
      }
      publish(safeStore { store.upsert(region) })

      // 1. Graph first: it is what the HUD needs, and the smaller part.
      var processed = 0
      var netOk = 0
      var netFailed = 0
      var allFailuresNetwork = true
      var lastEmitMs = 0L
      tileSource.downloadTilesForOffline(tiles, force = mode == RunMode.UPDATE) { r ->
        processed += 1
        when (r) {
          is OfflineTileResult.Pinned -> {
            pinned += 1
            if (r.fromNetwork) netOk += 1
          }
          is OfflineTileResult.Failed -> {
            netFailed += 1
            if (!r.isNetworkError) allFailuresNetwork = false
          }
        }
        val now = clockMs()
        if (now - lastEmitMs >= PROGRESS_THROTTLE_MS || processed >= tiles.size) {
          lastEmitMs = now
          val graphDone = processed
          _state.update { st ->
            val a = st.active
            if (runToken.get() != token || a == null) st else st.copy(active = a.copy(graphDone = graphDone))
          }
        }
      }
      // Update keeps the old pinned copy of a tile that failed, so it is still usable.
      val graphTilesDone = if (mode == RunMode.UPDATE) maxOf(pinned, region.graphTilesDone) else pinned
      region = region.copy(graphTilesDone = graphTilesDone, graphBytes = tileSource.pinnedBytesFor(region.tileKeys))
      publish(safeStore { store.upsert(region) })
      // Offline search names come from the pinned tiles; built in the background while the map downloads.
      if (pinned > 0) startNameIndex(region)

      // No connection: every tile that needed the network failed for network reasons. MapLibre would
      // only retry forever, so stop here and say so.
      val noConnection = netFailed > 0 && netOk == 0 && allFailuresNetwork
      if (noConnection) {
        // An Update that could not reach the server leaves the old, still complete area as it was.
        region = region.copy(status = if (mode == RunMode.UPDATE) OfflineRegionStatus.COMPLETE else OfflineRegionStatus.FAILED)
        publish(safeStore { store.upsert(region) })
        _state.update { it.copy(lastError = ERROR_NO_CONNECTION) }
        return
      }

      // 2. Map second.
      val map = runMap(region, mode, createdMapIds)
      val mapIds = map.ids.ifEmpty { createdMapIds.get().ifEmpty { region.mapRegionIds } }
      val allPinned = pinned >= tiles.size
      val success = allPinned && map.ok
      region =
        region.copy(
          mapRegionIds = mapIds,
          mapBytes = if (map.bytes > 0L) map.bytes else region.mapBytes,
          mapComplete = map.ok || (mode == RunMode.UPDATE && region.mapComplete),
          // Stamp the server template only when both halves fully succeeded.
          tileUrlTemplate = if (success) currentTemplate() ?: region.tileUrlTemplate else region.tileUrlTemplate,
          // A partly failed Update keeps the old copy of each tile: the area stays usable, Update stays offered.
          status = if (success || mode == RunMode.UPDATE) OfflineRegionStatus.COMPLETE else OfflineRegionStatus.FAILED,
        )
      publish(safeStore { store.upsert(region) })
      if (!map.ok) logW("map download incomplete: ${map.error}", null)
    } catch (ce: CancellationException) {
      withContext(NonCancellable) {
        val pinnedBytes = runCatching { tileSource.pinnedBytesFor(region.tileKeys) }.getOrDefault(region.graphBytes)
        val paused =
          region.copy(
            status = if (mode == RunMode.UPDATE) OfflineRegionStatus.COMPLETE else OfflineRegionStatus.PAUSED,
            graphTilesDone = if (mode == RunMode.UPDATE) maxOf(pinned, region.graphTilesDone) else pinned,
            graphBytes = pinnedBytes,
            mapRegionIds = createdMapIds.get().ifEmpty { region.mapRegionIds },
          )
        publish(safeStore { store.update(paused.id) { paused } })
      }
      throw ce
    } catch (t: Throwable) {
      logW("offline download failed", t)
      withContext(NonCancellable) {
        val failed =
          region.copy(
            status = OfflineRegionStatus.FAILED,
            graphTilesDone = pinned,
            mapRegionIds = createdMapIds.get().ifEmpty { region.mapRegionIds },
          )
        publish(safeStore { store.update(failed.id) { failed } })
      }
    } finally {
      endRun(token)
    }
  }

  private suspend fun runMap(region: OfflineRegion, mode: RunMode, createdIds: AtomicReference<List<Long>>): MapResult {
    if (mode != RunMode.NEW && region.mapRegionIds.isNotEmpty()) {
      val again =
        awaitMap(region.id, idsForPause = { region.mapRegionIds }) { onProgress, onDone ->
          if (mode == RunMode.UPDATE) {
            mapDownloader.refresh(region.mapRegionIds, onProgress, onDone)
          } else {
            mapDownloader.resume(region.mapRegionIds, onProgress, onDone)
          }
        }
      // Regions missing from MapLibre's database (e.g. app data cleared): create them again.
      if (again.ok || again.ids.isNotEmpty()) return again
    }
    val metadata = JSONObject().put("rid", region.id).toString().toByteArray(Charsets.UTF_8)
    return awaitMap(region.id, idsForPause = { createdIds.get() }) { onProgress, onDone ->
      mapDownloader.start(
        OfflineAreaMath.mapBoxes(region.bbox),
        metadata,
        { ids -> onMapRegionsCreated(region.id, ids, createdIds) },
        onProgress,
        onDone,
      )
    }
  }

  /** Persist new MapLibre ids at once (Resume/Delete after a process death); orphan ids are deleted. */
  private fun onMapRegionsCreated(regionId: String, ids: List<Long>, createdIds: AtomicReference<List<Long>>) {
    createdIds.set(ids)
    scope.launch {
      val updated = safeStore { store.update(regionId) { it.copy(mapRegionIds = ids) } } ?: return@launch
      if (updated.none { it.id == regionId }) {
        // The area was deleted while MapLibre was still creating its region.
        deleteMapRegions(ids)
      } else {
        publish(updated)
      }
    }
  }

  private suspend fun awaitMap(
    regionId: String,
    idsForPause: () -> List<Long>,
    begin: (onProgress: (Long, Long, Long) -> Unit, onDone: (Boolean, List<Long>, Long, String?) -> Unit) -> Unit,
  ): MapResult =
    withContext(mainDispatcher) {
      suspendCancellableCoroutine<MapResult> { cont ->
        cont.invokeOnCancellation {
          // Runs on an arbitrary thread; MapLibre needs main.
          scope.launch(mainDispatcher) { mapDownloader.pause(idsForPause()) }
        }
        begin(
          { done, total, bytes -> onMapProgress(regionId, done, total, bytes) },
          { ok, ids, bytes, error -> if (cont.isActive) cont.resume(MapResult(ok, ids, bytes, error)) },
        )
      }
    }

  private fun onMapProgress(regionId: String, done: Long, total: Long, bytes: Long) {
    val now = clockMs()
    if (now - lastMapProgressEmitMs < PROGRESS_THROTTLE_MS && done < total) return
    lastMapProgressEmitMs = now
    _state.update { st ->
      val a = st.active
      if (a == null || a.regionId != regionId) st else st.copy(active = a.copy(mapDone = done, mapTotal = total, bytesSoFar = bytes))
    }
  }

  companion object {
    private const val TAG = "OfflineRegions"
    private const val PROGRESS_THROTTLE_MS = 250L
    private const val MAP_DELETE_TIMEOUT_MS = 15_000L

    const val ERROR_TOO_LARGE = "too_large"
    const val ERROR_NO_CONNECTION = "no_connection"

    private val LOGGING_HANDLER = CoroutineExceptionHandler { _, t -> logW("offline background task failed", t) }

    private fun logD(message: String) {
      runCatching { Log.d(TAG, message) }
    }

    private fun logW(message: String, t: Throwable?) {
      // Log is a stub on a plain JVM; never let logging itself throw.
      runCatching { if (t != null) Log.w(TAG, message, t) else Log.w(TAG, message) }
    }

    @Volatile private var instance: OfflineRegionManager? = null

    fun getInstance(context: Context): OfflineRegionManager =
      instance
        ?: synchronized(this) {
          instance
            ?: run {
              val app = context.applicationContext
              val source =
                TileRoadGraphSource(
                  tileCacheDao = RoadAwarenessDatabase.getInstance(app).tileCacheDao(),
                  styleCacheDir = File(app.filesDir, "map_styles"),
                )
              OfflineRegionManager(
                tileSource = source,
                store = OfflineRegionStore(File(app.filesDir, OfflineRegionStore.FILE_NAME)),
                mapDownloader = MapLibreOfflineMapDownloader(app),
                nameIndexer = OfflineNameIndexer(OfflineSearchDatabase.getInstance(app).dao(), source::readPinnedRaw),
              ).also { instance = it }
            }
        }

    /** Pure: keys owned only by [target] (not referenced by any other region). */
    fun keysSafeToDelete(target: OfflineRegion, all: List<OfflineRegion>): Set<String> {
      val usedElsewhere = HashSet<String>()
      for (r in all) {
        if (r.id != target.id) usedElsewhere.addAll(r.tileKeys)
      }
      return target.tileKeys.filterTo(LinkedHashSet()) { it !in usedElsewhere }
    }

    /** Pure: both templates known and different. */
    fun isUpdateAvailable(region: OfflineRegion, currentTemplate: String?): Boolean {
      val saved = region.tileUrlTemplate
      return !saved.isNullOrBlank() && !currentTemplate.isNullOrBlank() && saved != currentTemplate
    }
  }
}
