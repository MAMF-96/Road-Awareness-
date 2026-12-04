package com.example.data.remote

import android.util.Log
import com.example.config.AppConfig
import com.example.data.interfaces.CorridorGraphUpdate
import com.example.data.interfaces.MapDataSource
import com.example.data.local.CorridorCacheDao
import com.example.data.local.CorridorCacheEntity
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LoaderStats60s
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.OverpassEndpointStats
import com.example.data.model.OverpassEndpointTestResult
import com.example.data.model.OverpassRequestLog
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AreaShape
import com.example.domain.AreaShapes
import com.example.domain.CircleArea
import com.example.domain.GeoMath
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.cos
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import com.example.data.remote.OverpassCellGrid.bboxAroundPoint
import com.example.data.remote.OverpassCellGrid.computeCorridorBbox
import com.example.data.remote.OverpassCellGrid.bboxFromPoints
import com.example.data.remote.OverpassCellGrid.cellsIntersectingBbox
import com.example.data.remote.OverpassCellGrid.orderCellsByPriority
import com.example.data.remote.OverpassCellGrid.keyToCell
import com.example.data.remote.OverpassCellGrid.partitionJsonIntoCells

class OverpassMapDataSource(
  private val cacheDao: CorridorCacheDao,
  private val client: OkHttpClient = defaultOkHttpClient(),
  private val endpoints: List<String> = AppConfig.OVERPASS_ENDPOINTS,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  private val hedgeDelayMs: Long = AppConfig.OVERPASS_HEDGE_DELAY_MS,
) : MapDataSource {

  private val cellFetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val inFlightSemaphore = Semaphore(AppConfig.OVERPASS_MAX_IN_FLIGHT)
  private val endpointCooldownUntilMs = ConcurrentHashMap<String, Long>()
  private val endpointFailureStreak = ConcurrentHashMap<String, Int>()
  private val endpointScore = ConcurrentHashMap<String, Double>()
  private val endpointStatsMap = ConcurrentHashMap<String, OverpassEndpointStats>()
  private val activeCellTasks = ConcurrentHashMap<String, Deferred<CellFetchOutcome>>()
  @Volatile private var activeCorridorKeySet: Set<String> = emptySet()

  private val currentAttemptStartMs = AtomicLong(0L)
  private val started60sTimestamps = ConcurrentLinkedDeque<Long>()
  private val completed60sTimestamps = ConcurrentLinkedDeque<Long>()
  private val cancelled60sTimestamps = ConcurrentLinkedDeque<Long>()
  private val lastCellSizeMeters = AtomicInteger(400)

  private val activeHttpCalls = AtomicInteger(0)
  val maxObservedConcurrentHttpCalls = AtomicInteger(0)

  private val _requestLogs = MutableStateFlow<List<OverpassRequestLog>>(emptyList())
  override val requestLogs: StateFlow<List<OverpassRequestLog>> = _requestLogs.asStateFlow()

  private val endpointClient =
    OverpassEndpointClient(
      client, endpoints, clockMs, hedgeDelayMs, inFlightSemaphore, endpointCooldownUntilMs,
      endpointFailureStreak, endpointScore, endpointStatsMap, currentAttemptStartMs,
      lastCellSizeMeters, activeHttpCalls, maxObservedConcurrentHttpCalls, _requestLogs,
    )

  data class CellFetchOutcome(
    val cellKey: String,
    val succeeded: Boolean,
    val cachedEntity: CorridorCacheEntity?,
    val log: OverpassRequestLog?,
    val failures: List<String>,
    val error: Throwable?,
    val cellMeters: Int,
  )

  fun currentActiveRequestAgeMs(): Long? {
    val start = currentAttemptStartMs.get()
    if (start <= 0L || activeHttpCalls.get() <= 0) return null
    return (clockMs() - start).coerceAtLeast(0L)
  }

  fun endpointStats(): List<OverpassEndpointStats> =
    endpoints.map { ep ->
      val host = endpointClient.shortHost(ep)
      endpointStatsMap[host] ?: OverpassEndpointStats(
        host = host,
        lastStatus = "IDLE",
        durationMs = 0L,
        cellMeters = lastCellSizeMeters.get(),
        edgesAdded = 0,
      )
    }

  fun loaderStats60s(): LoaderStats60s {
    val cutoff = clockMs() - 60_000L
    pruneOlderThan(started60sTimestamps, cutoff)
    pruneOlderThan(completed60sTimestamps, cutoff)
    pruneOlderThan(cancelled60sTimestamps, cutoff)
    return LoaderStats60s(
      started60s = started60sTimestamps.size,
      completed60s = completed60sTimestamps.size,
      cancelled60s = cancelled60sTimestamps.size,
    )
  }

  fun cancelAllActiveRequests() {
    for ((_, task) in activeCellTasks.entries.toList()) {
      if (task.isActive) {
        task.cancel(CancellationException("Cleared cache / stopped"))
        cancelled60sTimestamps.addLast(clockMs())
      }
    }
    activeCellTasks.clear()
    activeCorridorKeySet = emptySet()
  }

  private fun pruneOlderThan(deque: ConcurrentLinkedDeque<Long>, cutoffMs: Long) {
    while (true) {
      val first = deque.peekFirst() ?: break
      if (first < cutoffMs) deque.pollFirst() else break
    }
  }

  override fun fetchCorridorStream(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    forceRefresh: Boolean,
  ): Flow<Result<CorridorGraphUpdate>> =
    flow {
      val now = clockMs()
      val corridorBbox = computeCorridorBbox(center, headingDeg, mode)
      val unorderedCells = cellsIntersectingBbox(corridorBbox, mode)
      val corridorCells = orderCellsByPriority(unorderedCells, center, headingDeg)
      val corridorKeys = corridorCells.map { it.key }
      val nextCorridorSet = corridorKeys.toHashSet()
      activeCorridorKeySet = nextCorridorSet

      // Non-abortive corridor updates: cancel ONLY per-cell tasks whose cell no longer intersects corridor
      for ((taskKey, task) in activeCellTasks.entries.toList()) {
        val baseKey = taskKey.removePrefix("P2_")
        if (forceRefresh || baseKey !in nextCorridorSet) {
          if (task.isActive) {
            task.cancel(CancellationException("Cell left active corridor"))
            cancelled60sTimestamps.addLast(clockMs())
          }
          activeCellTasks.remove(taskKey)
        }
      }

      val cachedRows = cacheDao.getCells(corridorKeys)
      val cachedByKey = cachedRows.associateBy { it.cellKey }

      val freshCached = mutableListOf<CorridorCacheEntity>()
      val staleCached = mutableListOf<CorridorCacheEntity>()
      val missingCells = mutableListOf<GridCellId>()

      for (cell in corridorCells) {
        val row = cachedByKey[cell.key]
        if (row == null || forceRefresh) {
          missingCells += cell
        } else if ((now - row.fetchedAtMs) >= AppConfig.CACHE_TTL_MS) {
          staleCached += row
        } else {
          freshCached += row
        }
      }

      val usableCached = freshCached + staleCached
      val cachedGraphs =
        usableCached.map { parseOverpassJson(it.rawOverpassJson, it.fetchedAtMs, fromCache = true) }

      if (usableCached.isNotEmpty()) {
        val immediateMerged = mergeGraphs(cachedGraphs, fromCache = true)
        val partialOrStale = missingCells.isNotEmpty() || staleCached.isNotEmpty()
        if (!partialOrStale) {
          endpointClient.appendLog(
            OverpassRequestLog(
              endpoint = "room-cache",
              durationMs = (clockMs() - now).coerceAtLeast(1L),
              cellsFetched = 0,
              cellsCached = usableCached.size,
              cellsPrefetched = 0,
              succeeded = true,
              timestampMs = now,
              source = "overpass",
              method = "CACHE",
              protocol = "local",
              status = "CACHE",
              cooldownSummary = endpointClient.formatCooldownSummary(),
            )
          )
        }
        emit(
          Result.success(
            CorridorGraphUpdate(
              graph = immediateMerged,
              isPartialOrStale = partialOrStale,
              isFromNetwork = false,
              requestLog = null,
            )
          )
        )
      }

      val cellsToFetch =
        when {
          missingCells.isNotEmpty() -> missingCells
          staleCached.isNotEmpty() -> staleCached.mapNotNull { keyToCell(it.cellKey, mode) }
          else -> emptyList()
        }

      if (cellsToFetch.isNotEmpty()) {
        val cycleFailures = mutableListOf<String>()
        var anySucceeded = false
        var lastError: Throwable? = null
        var lastWinLog: OverpassRequestLog? = null
        var succeededCellsCount = 0

        // Pass 1: Strictly ONE cell per HTTP request, priority: user cell -> ahead cells -> others
        for ((idx, cell) in cellsToFetch.withIndex()) {
          val outcome =
            fetchOrJoinSingleCell(
              cell = cell,
              anchor = GeoPoint(cell.centerLat, cell.centerLon),
              mode = mode,
              pass = 1,
              cellsCached = usableCached.size,
              priorFailures = cycleFailures.toList(),
            )
          for (f in outcome.failures) {
            if (f !in cycleFailures) cycleFailures += f
          }
          if (outcome.succeeded) {
            anySucceeded = true
            succeededCellsCount++
            if (outcome.log != null) {
              lastWinLog =
                outcome.log.copy(
                  cellsFetched = succeededCellsCount,
                  failures = cycleFailures.distinct(),
                )
            }

            val allCellsNow = cacheDao.getCells(corridorKeys)
            val allGraphs =
              allCellsNow.map { parseOverpassJson(it.rawOverpassJson, it.fetchedAtMs, fromCache = false) }
            val mergedNow = mergeGraphs(allGraphs, fromCache = false)
            val isLast = idx == cellsToFetch.lastIndex
            if (lastWinLog != null) {
              replaceLatestSuccessfulLogIfSameEndpoint(lastWinLog)
            }
            emit(
              Result.success(
                CorridorGraphUpdate(
                  graph = mergedNow,
                  isPartialOrStale = !isLast,
                  isFromNetwork = true,
                  requestLog = lastWinLog,
                )
              )
            )
          } else {
            lastError = outcome.error ?: lastError
          }
        }

        // Driving mode Pass 2: fetch service roads as a second pass for each fetched cell
        if (anySucceeded && mode == TravelMode.DRIVING) {
          var serviceAddedAny = false
          for (cell in cellsToFetch) {
            if (cell.key !in activeCorridorKeySet) break
            val added = fetchAndMergeDrivingServicePass2(cell)
            if (added) serviceAddedAny = true
          }
          if (serviceAddedAny) {
            val refreshedCells = cacheDao.getCells(corridorKeys)
            val refreshedGraphs =
              refreshedCells.map { parseOverpassJson(it.rawOverpassJson, it.fetchedAtMs, fromCache = false) }
            val mergedWithService = mergeGraphs(refreshedGraphs, fromCache = false)
            emit(
              Result.success(
                CorridorGraphUpdate(
                  graph = mergedWithService,
                  isPartialOrStale = false,
                  isFromNetwork = true,
                  requestLog = lastWinLog,
                )
              )
            )
          }
        }

        if (anySucceeded) {
          val prefetchedCount = prefetchAheadCellsIfNeeded(center, headingDeg, mode, corridorKeys)
          if (prefetchedCount > 0 && lastWinLog != null) {
            replaceLatestSuccessfulLogIfSameEndpoint(lastWinLog.copy(cellsPrefetched = prefetchedCount))
          }
        } else if (usableCached.isEmpty()) {
          val nearest = cacheDao.getNearestCell(mode.name, center.lat, center.lon)
          val nearDist =
            nearest?.let { GeoMath.haversineMeters(center, GeoPoint(it.centerLat, it.centerLon)) }
              ?: Double.MAX_VALUE
          if (nearest != null && nearDist < 4_000.0) {
            emit(
              Result.success(
                CorridorGraphUpdate(
                  graph = parseOverpassJson(nearest.rawOverpassJson, nearest.fetchedAtMs, fromCache = true),
                  isPartialOrStale = true,
                  isFromNetwork = false,
                  requestLog = lastWinLog,
                )
              )
            )
          } else {
            emit(Result.failure(lastError ?: IOException("Overpass query failed")))
          }
        }
      } else if (usableCached.isNotEmpty()) {
        val prefetchedCount = prefetchAheadCellsIfNeeded(center, headingDeg, mode, corridorKeys)
        if (prefetchedCount > 0) {
          endpointClient.appendLog(
            OverpassRequestLog(
              endpoint = endpointClient.rankEndpoints().firstOrNull() ?: AppConfig.OVERPASS_PRIMARY_URL,
              durationMs = 0L,
              cellsFetched = 0,
              cellsCached = usableCached.size,
              cellsPrefetched = prefetchedCount,
              succeeded = true,
              timestampMs = clockMs(),
              source = "overpass",
              method = "POST",
              protocol = "http/1.1",
              status = "200",
              cooldownSummary = endpointClient.formatCooldownSummary(),
            )
          )
        }
      }
    }.flowOn(Dispatchers.IO)

  private fun replaceLatestSuccessfulLogIfSameEndpoint(updated: OverpassRequestLog) {
    val cur = _requestLogs.value
    if (cur.isNotEmpty() && cur.first().succeeded && cur.first().source == "overpass") {
      _requestLogs.value = listOf(updated) + cur.drop(1)
    }
  }

  private suspend fun fetchOrJoinSingleCell(
    cell: GridCellId,
    anchor: GeoPoint,
    mode: TravelMode,
    pass: Int,
    cellsCached: Int,
    priorFailures: List<String>,
  ): CellFetchOutcome {
    val taskKey = if (pass == 1) cell.key else "P2_${cell.key}"
    val existing = activeCellTasks[taskKey]
    if (existing != null && existing.isActive) {
      return existing.await()
    }
    val deferred =
      cellFetchScope.async {
        started60sTimestamps.addLast(clockMs())
        try {
          val netOutcome =
            endpointClient.executeOverpassHedged(
              initialBbox = cell.toBbox(),
              center = anchor,
              mode = mode,
              cellsCached = cellsCached,
              cellsRequested = 1,
              servicePassOnly = (pass == 2),
              priorFailures = priorFailures,
            )
          if (netOutcome.rawJson != null) {
            val fetchedAt = clockMs()
            val entities = partitionJsonIntoCells(netOutcome.rawJson, listOf(cell), fetchedAt)
            if (pass == 1 && entities.isNotEmpty()) {
              cacheDao.upsertCells(entities)
            }
            val parsedGraph = parseOverpassJson(netOutcome.rawJson, fetchedAt, fromCache = false)
            val edgeCount = parsedGraph.ways.size
            val host = endpointClient.shortHost(netOutcome.endpoint)
            endpointStatsMap[host] =
              OverpassEndpointStats(
                host = host,
                lastStatus = netOutcome.winningLog?.status ?: "200",
                durationMs = netOutcome.durationMs,
                cellMeters = netOutcome.cellMeters,
                edgesAdded = edgeCount,
              )
            completed60sTimestamps.addLast(clockMs())
            CellFetchOutcome(
              cellKey = cell.key,
              succeeded = true,
              cachedEntity = entities.firstOrNull(),
              log = netOutcome.winningLog,
              failures = netOutcome.failures,
              error = null,
              cellMeters = netOutcome.cellMeters,
            )
          } else {
            CellFetchOutcome(
              cellKey = cell.key,
              succeeded = false,
              cachedEntity = null,
              log = netOutcome.winningLog,
              failures = netOutcome.failures,
              error = netOutcome.error,
              cellMeters = netOutcome.cellMeters,
            )
          }
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (t: Throwable) {
          // A 200 that is not Overpass JSON (captive portal, truncated body) or a DB error: fail this cell only.
          CellFetchOutcome(
            cellKey = cell.key,
            succeeded = false,
            cachedEntity = null,
            log = null,
            failures = listOf("${t::class.java.simpleName}: ${t.message?.take(120)}"),
            error = t,
            cellMeters = 0,
          )
        } finally {
          activeCellTasks.remove(taskKey)
        }
      }
    activeCellTasks[taskKey] = deferred
    return deferred.await()
  }

  private suspend fun fetchAndMergeDrivingServicePass2(cell: GridCellId): Boolean {
    return runCatching {
      val existingRow = cacheDao.getCell(cell.key) ?: return@runCatching false
      val res =
        endpointClient.executeOverpassHedged(
          initialBbox = cell.toBbox(),
          center = GeoPoint(cell.centerLat, cell.centerLon),
          mode = TravelMode.DRIVING,
          cellsCached = 1,
          cellsRequested = 1,
          servicePassOnly = true,
          logOnResult = false,
        )
      val pass2Json = res.rawJson ?: return@runCatching false
      val pass2Obj = JSONObject(pass2Json)
      val newElements = pass2Obj.optJSONArray("elements") ?: return@runCatching false
      var serviceCount = 0
      val seen = HashSet<String>()
      val baseObj = JSONObject(existingRow.rawOverpassJson)
      val mergedArr = baseObj.optJSONArray("elements") ?: JSONArray()
      for (i in 0 until mergedArr.length()) {
        val el = mergedArr.optJSONObject(i) ?: continue
        seen += "${el.optString("type")}_${el.optLong("id", -1L)}"
      }
      for (i in 0 until newElements.length()) {
        val el = newElements.optJSONObject(i) ?: continue
        val tags = el.optJSONObject("tags") ?: continue
        if (tags.optString("highway") != "service") continue
        val sig = "${el.optString("type")}_${el.optLong("id", -1L)}"
        if (seen.add(sig)) {
          mergedArr.put(el)
          serviceCount++
        }
      }
      if (serviceCount == 0) return@runCatching false
      val mergedJson = JSONObject().put("elements", mergedArr).toString()
      cacheDao.upsertCell(existingRow.copy(rawOverpassJson = mergedJson))
      true
    }.getOrDefault(false)
  }

  override suspend fun fetchCorridorGraph(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    radiusMeters: Double,
    forceRefresh: Boolean,
  ): Result<RoadGraph> =
    withContext(Dispatchers.IO) {
      var latest: Result<RoadGraph>? = null
      fetchCorridorStream(center, headingDeg, mode, forceRefresh).collect { updateRes ->
        latest = updateRes.map { it.graph }
      }
      latest ?: Result.failure(IOException("No road graph produced"))
    }

  /**
   * Graph for a circle (Area exits): cached cells plus missing ones fetched here (nearest first, capped).
   * Fails when nothing is cached and the network gave no cell.
   */
  suspend fun fetchAreaGraph(center: GeoPoint, radiusMeters: Double): Result<RoadGraph> =
    fetchAreaGraph(CircleArea(center, radiusMeters))

  /** Graph for the bounding box of [shape] (circle or polygon); the caller checks [AreaShapes.fits] first. */
  suspend fun fetchAreaGraph(shape: AreaShape): Result<RoadGraph> =
    withContext(Dispatchers.IO) {
      val mode = TravelMode.DRIVING
      val center = shape.center
      val b = shape.bounds
      val margin = 60.0
      val bbox =
        GeoBbox(
          south = GeoMath.clampMercatorLat(b.south - margin / 111_320.0),
          west = GeoMath.normalizeLon(b.west - margin / (111_320.0 * cos(Math.toRadians(center.lat)).coerceAtLeast(0.2))),
          north = GeoMath.clampMercatorLat(b.north + margin / 111_320.0),
          east = GeoMath.normalizeLon(b.east + margin / (111_320.0 * cos(Math.toRadians(center.lat)).coerceAtLeast(0.2))),
        )
      val cells =
        cellsIntersectingBbox(bbox, mode)
          .sortedBy { GeoMath.haversineMeters(center, GeoPoint(it.centerLat, it.centerLon)) }
          .take(AREA_MAX_CELLS)
      val keys = cells.map { it.key }
      val cachedKeys = cacheDao.getCells(keys).map { it.cellKey }.toHashSet()
      var lastError: Throwable? = null
      val outcomes =
        coroutineScope {
          cells.filter { it.key !in cachedKeys }.map { cell ->
            async {
              try {
                cell to fetchOrJoinSingleCell(cell, GeoPoint(cell.centerLat, cell.centerLon), mode, 1, cachedKeys.size, emptyList())
              } catch (ce: CancellationException) {
                // A live corridor update may cancel a shared cell task: only our own cancellation propagates.
                if (!currentCoroutineContext().isActive) throw ce
                null
              } catch (e: Exception) {
                // One bad cell must not lose the others.
                lastError = e
                null
              }
            }
          }.awaitAll()
        }
      val fetched = outcomes.filterNotNull().filter { it.second.succeeded }.map { it.first }
      outcomes.filterNotNull().forEach { if (!it.second.succeeded) lastError = it.second.error ?: lastError }
      for (cell in fetched) fetchAndMergeDrivingServicePass2(cell)
      val rows = cacheDao.getCells(keys)
      if (rows.isEmpty()) {
        Result.failure(lastError ?: IOException("No road data for this area"))
      } else {
        val graph = mergeGraphs(rows.map { parseOverpassJson(it.rawOverpassJson, it.fetchedAtMs, fromCache = true) }, fromCache = true)
        // Barrier / turning-circle nodes are not in the cached cells: one small extra query; failure only loses those hints.
        val extra =
          runCatching {
            withTimeoutOrNull(EXTRA_NODES_TIMEOUT_MS) {
              val res = endpointClient.executeOverpassHedged(bbox, center, mode, cachedKeys.size, 1, extraNodesOnly = true, logOnResult = false)
              res.rawJson?.let { parseOverpassJson(it, 0L, fromCache = false).nodes.filterValues { n -> n.tags.hasAnyTag() } }
            }
          }.getOrNull()
        Result.success(if (extra.isNullOrEmpty()) graph else graph.copy(nodes = graph.nodes + extra))
      }
    }

  /** Smallest enclosing island/suburb/quarter/neighbourhood/admin(>=8) area around [point] that fits the area cap; null when none or offline. */
  suspend fun fetchEnclosingArea(point: GeoPoint): List<List<GeoPoint>>? =
    withContext(Dispatchers.IO) {
      val q = buildEnclosingAreaQuery(point)
      for (url in endpointClient.rankEndpoints().take(3)) {
        val raw = endpointClient.executeSingleHttpAttempt(url, q, hedged = false, cellsCached = 0, cellsFetchedOnSuccess = 0, logOnResult = false).rawJson ?: continue
        return@withContext runCatching { AreaShapes.smallestFitting(parseEnclosingAreas(raw)) }.getOrNull()
      }
      null
    }

  override suspend fun getCachedCellCount(): Int =
    withContext(Dispatchers.IO) { cacheDao.countCells() }

  suspend fun getOldestFetchedAtMs(): Long? =
    withContext(Dispatchers.IO) { cacheDao.getOldestFetchedAtMs() }

  override suspend fun clearCache() {
    withContext(Dispatchers.IO) {
      cancelAllActiveRequests()
      cacheDao.clearAll()
    }
  }

  /**
   * Sends both a minimal test query around [center] and a real 300 m road query to every configured endpoint
   * to diagnose connectivity, HTTP status codes, and latency per mirror.
   */
  suspend fun testAllEndpoints(center: GeoPoint, mode: TravelMode): List<OverpassEndpointTestResult> =
    withContext(Dispatchers.IO) {
      val tinyBbox = bboxAroundPoint(center, 50.0)
      val tinyStr = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", tinyBbox.south, tinyBbox.west, tinyBbox.north, tinyBbox.east)
      val tinyQuery = "[out:json][timeout:${AppConfig.OVERPASS_TEST_QUERY_TIMEOUT_SEC}];node($tinyStr);out 1;"
      val testBbox = bboxAroundPoint(center, 200.0)
      val roadQuery = buildBboxQuery(testBbox, mode, AppConfig.OVERPASS_QUERY_TIMEOUT_SEC)

      endpoints.map { ep ->
        val tinyRes =
          try {
            endpointClient.executeSingleHttpAttempt(
              url = ep,
              query = tinyQuery,
              hedged = false,
              cellsCached = 0,
              cellsFetchedOnSuccess = 0,
              respectCooldownUpdate = false,
              logOnResult = true,
            )
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            AttemptOutcome(ep, null, 1L, t.message ?: "ERR", false, false, null, t, null)
          }
        val roadRes =
          try {
            endpointClient.executeSingleHttpAttempt(
              url = ep,
              query = roadQuery,
              hedged = false,
              cellsCached = 0,
              cellsFetchedOnSuccess = 0,
              respectCooldownUpdate = false,
              logOnResult = true,
            )
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            AttemptOutcome(ep, null, 1L, t.message ?: "ERR", false, false, null, t, null)
          }

        OverpassEndpointTestResult(
          endpoint = ep,
          tinyStatus = tinyRes.status,
          tinyDurationMs = tinyRes.durationMs,
          roadStatus = roadRes.status,
          roadDurationMs = roadRes.durationMs,
        )
      }
    }

  /**
   * Lightweight mirror ping using minimal 50m node query only (no road query) for fast latency & TLS timing check.
   */
  suspend fun pingAllEndpoints(center: GeoPoint): List<OverpassEndpointTestResult> =
    withContext(Dispatchers.IO) {
      val tinyBbox = bboxAroundPoint(center, 50.0)
      val tinyStr = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", tinyBbox.south, tinyBbox.west, tinyBbox.north, tinyBbox.east)
      val tinyQuery = "[out:json][timeout:${AppConfig.OVERPASS_TEST_QUERY_TIMEOUT_SEC}];node($tinyStr);out 1;"
      endpoints.map { ep ->
        val tinyRes =
          try {
            endpointClient.executeSingleHttpAttempt(
              url = ep,
              query = tinyQuery,
              hedged = false,
              cellsCached = 0,
              cellsFetchedOnSuccess = 0,
              respectCooldownUpdate = false,
              logOnResult = true,
            )
          } catch (ce: CancellationException) {
            throw ce
          } catch (t: Throwable) {
            AttemptOutcome(ep, null, 1L, t.message ?: "ERR", false, false, null, t, null)
          }
        OverpassEndpointTestResult(
          endpoint = ep,
          tinyStatus = tinyRes.status,
          tinyDurationMs = tinyRes.durationMs,
          roadStatus = "-",
          roadDurationMs = 0L,
        )
      }
    }

  private suspend fun prefetchAheadCellsIfNeeded(
    center: GeoPoint,
    headingDeg: Double,
    mode: TravelMode,
    alreadyCoveredKeys: List<String>,
  ): Int {
    val aheadStartM =
      if (mode == TravelMode.DRIVING) AppConfig.OVERPASS_DRIVING_AHEAD_M else AppConfig.OVERPASS_WALKING_AHEAD_M
    val aheadEndM = if (mode == TravelMode.DRIVING) aheadStartM + 500.0 else aheadStartM + 260.0
    val pStart = GeoMath.offsetPoint(center, headingDeg, aheadStartM)
    val pEnd = GeoMath.offsetPoint(center, headingDeg, aheadEndM)
    val sideM = if (mode == TravelMode.DRIVING) 240.0 else 160.0
    val pts =
      listOf(
        GeoMath.offsetPoint(pStart, (headingDeg + 90.0) % 360.0, sideM),
        GeoMath.offsetPoint(pStart, (headingDeg + 270.0) % 360.0, sideM),
        GeoMath.offsetPoint(pEnd, (headingDeg + 90.0) % 360.0, sideM),
        GeoMath.offsetPoint(pEnd, (headingDeg + 270.0) % 360.0, sideM),
      )
    val aheadBbox = bboxFromPoints(pts)
    val coveredSet = alreadyCoveredKeys.toHashSet()
    val candidateCells =
      orderCellsByPriority(cellsIntersectingBbox(aheadBbox, mode).filter { it.key !in coveredSet }, pStart, headingDeg)
    if (candidateCells.isEmpty()) return 0

    val existing = cacheDao.getCells(candidateCells.map { it.key }).associateBy { it.cellKey }
    val now = clockMs()
    val missing =
      candidateCells.filter { cell ->
        val row = existing[cell.key]
        row == null || (now - row.fetchedAtMs) >= AppConfig.CACHE_TTL_MS
      }
    if (missing.isEmpty()) return 0

    // One cell per request for ahead prefetch too
    var prefetched = 0
    for (cell in missing.take(2)) {
      val outcome =
        fetchOrJoinSingleCell(
          cell = cell,
          anchor = GeoPoint(cell.centerLat, cell.centerLon),
          mode = mode,
          pass = 1,
          cellsCached = 0,
          priorFailures = emptyList(),
        )
      if (outcome.succeeded) prefetched++
    }
    return prefetched
  }

  companion object {
    private val ENCLOSING_PLACES = setOf("island", "suburb", "quarter", "neighbourhood")

    fun buildEnclosingAreaQuery(p: GeoPoint): String {
      val place = "[\"place\"~\"^(${ENCLOSING_PLACES.joinToString("|")})$\"]"
      val admin = "[\"boundary\"=\"administrative\"][\"admin_level\"~\"^(8|9|10|11)$\"]"
      return String.format(
        Locale.US,
        "[out:json][timeout:25];is_in(%.6f,%.6f)->.a;(way(pivot.a)%s;rel(pivot.a)%s;rel(pivot.a)%s;);out geom;",
        p.lat, p.lon, place, place, admin,
      )
    }

    /** Rings of every qualifying `out geom` element (ways, and relations whose outer/inner ways stitch into closed rings). */
    fun parseEnclosingAreas(json: String): List<List<List<GeoPoint>>> {
      val els = JSONObject(json).optJSONArray("elements") ?: return emptyList()
      val out = ArrayList<List<List<GeoPoint>>>()
      for (i in 0 until els.length()) {
        val el = els.optJSONObject(i) ?: continue
        val tags = el.optJSONObject("tags") ?: continue
        val ok = tags.optString("place") in ENCLOSING_PLACES ||
          (tags.optString("boundary") == "administrative" && (tags.optString("admin_level").toIntOrNull() ?: 0) >= 8)
        if (!ok) continue
        fun line(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let { o -> GeoPoint(o.optDouble("lat"), o.optDouble("lon")) } }
        val segs =
          if (el.optString("type") == "way") listOf(line(el.optJSONArray("geometry")))
          else el.optJSONArray("members")?.let { m -> (0 until m.length()).mapNotNull { m.optJSONObject(it) }.filter { it.optString("type") == "way" }.map { line(it.optJSONArray("geometry")) } }.orEmpty()
        stitchRings(segs)?.let { out += it }
      }
      return out
    }

    /** Joins way fragments end to end into closed rings; null when any fragment chain stays open (partial polygon = wrong area). */
    fun stitchRings(segs: List<List<GeoPoint>>): List<List<GeoPoint>>? {
      val left = segs.filter { it.size >= 2 }.toMutableList()
      val rings = ArrayList<List<GeoPoint>>()
      while (left.isNotEmpty()) {
        val cur = left.removeAt(0).toMutableList()
        while (cur.first() != cur.last()) {
          val i = left.indexOfFirst { it.first() == cur.last() || it.last() == cur.last() }
          if (i < 0) return null
          val n = left.removeAt(i)
          cur += if (n.first() == cur.last()) n.drop(1) else n.reversed().drop(1)
        }
        if (cur.size >= 4) rings += cur
      }
      return rings.takeIf { it.isNotEmpty() }
    }

    private const val EXTRA_NODES_TIMEOUT_MS = 4_000L
    private const val AREA_MAX_CELLS = 100

    fun defaultOkHttpClient(): OkHttpClient =
      OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(AppConfig.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(AppConfig.READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(AppConfig.CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .eventListenerFactory { call ->
          val capture = call.request().tag(TimingCapture::class.java)
          object : EventListener() {
            override fun callStart(call: Call) {
              capture?.callStartMs = System.nanoTime() / 1_000_000L
            }

            override fun dnsStart(call: Call, domainName: String) {
              capture?.dnsStartMs = System.nanoTime() / 1_000_000L
            }

            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
              capture?.let { c ->
                if (c.dnsStartMs > 0L) c.dnsMs = ((System.nanoTime() / 1_000_000L) - c.dnsStartMs).coerceAtLeast(0L)
              }
            }

            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
              capture?.connectStartMs = System.nanoTime() / 1_000_000L
            }

            override fun secureConnectStart(call: Call) {
              capture?.tlsStartMs = System.nanoTime() / 1_000_000L
            }

            override fun secureConnectEnd(call: Call, handshake: Handshake?) {
              capture?.let { c ->
                if (c.tlsStartMs > 0L) c.tlsMs = ((System.nanoTime() / 1_000_000L) - c.tlsStartMs).coerceAtLeast(0L)
              }
            }

            override fun connectEnd(
              call: Call,
              inetSocketAddress: InetSocketAddress,
              proxy: Proxy,
              protocol: Protocol?,
            ) {
              capture?.let { c ->
                if (c.connectStartMs > 0L) {
                  c.connectMs = ((System.nanoTime() / 1_000_000L) - c.connectStartMs).coerceAtLeast(0L)
                }
              }
            }

            override fun responseHeadersStart(call: Call) {
              capture?.let { c ->
                if (c.callStartMs > 0L && c.firstByteMs == null) {
                  c.firstByteMs = ((System.nanoTime() / 1_000_000L) - c.callStartMs).coerceAtLeast(0L)
                }
              }
            }
          }
        }
        .addInterceptor(DebugNetworkSimulator.interceptor)
        .build()

    fun buildCellKey(center: GeoPoint, mode: TravelMode): String = OverpassParsing.buildCellKey(center, mode)

    fun halveBboxMin200m(bbox: GeoBbox, anchor: GeoPoint): GeoBbox = OverpassParsing.halveBboxMin200m(bbox, anchor)

    fun buildBboxQuery(
      bbox: GeoBbox,
      mode: TravelMode,
      timeoutSec: Int = AppConfig.OVERPASS_QUERY_TIMEOUT_SEC,
      servicePassOnly: Boolean = false,
      /** Area exits only: barrier and turning-circle nodes (no ways). */
      extraNodesOnly: Boolean = false,
    ): String = OverpassParsing.buildBboxQuery(bbox, mode, timeoutSec, servicePassOnly, extraNodesOnly)

    /**
     * Parses Overpass JSON (`out geom qt;` with `nodes` + `geometry`, as well as `out body qt;`).
     */
    fun parseOverpassJson(jsonStr: String, fetchedAtMs: Long, fromCache: Boolean): RoadGraph =
      OverpassParsing.parseOverpassJson(jsonStr, fetchedAtMs, fromCache)

    fun mergeGraphs(graphs: List<RoadGraph>, fromCache: Boolean): RoadGraph =
      OverpassParsing.mergeGraphs(graphs, fromCache)
  }
}
