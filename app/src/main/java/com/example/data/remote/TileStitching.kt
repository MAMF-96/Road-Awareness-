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
import com.example.data.remote.TileRoadGraphSource.Companion.decodeTileKeyFromWayId
import com.example.data.remote.TileRoadGraphSource.Companion.sameClassFamily

internal object TileStitching {
  fun borderRoadPriority(highway: String?): Int =
    when (highway?.lowercase(Locale.US)?.removeSuffix("_link")) {
      "motorway" -> 8
      "trunk" -> 7
      "primary" -> 6
      "secondary" -> 5
      "tertiary" -> 4
      "unclassified", "residential" -> 3
      "service" -> 2
      else -> 1
    }

  private fun isNearTileEdgeWithLoadedNeighbor(
    pt: GeoPoint,
    ownTileKey: String,
    ownBounds: LoadedTileBounds?,
    loadedByKey: Map<String, LoadedTileBounds>,
    loadedTiles: List<LoadedTileBounds>,
    maxMeters: Double = 2.5,
  ): Boolean {
    val cosLat = cos(Math.toRadians(pt.lat)).coerceAtLeast(0.15)
    val mPerDegLat = 111_320.0
    val mPerDegLon = 111_320.0 * cosLat
    if (ownBounds != null) {
      val nInt = 1 shl ownBounds.z
      val dN = abs(ownBounds.north - pt.lat) * mPerDegLat
      val dS = abs(pt.lat - ownBounds.south) * mPerDegLat
      val dW = abs(GeoMath.unwrapLonDelta(pt.lon - ownBounds.west)) * mPerDegLon
      val dE = abs(GeoMath.unwrapLonDelta(ownBounds.east - pt.lon)) * mPerDegLon
      if (dN <= maxMeters && ownBounds.y > 0 && "${ownBounds.z}_${ownBounds.x}_${ownBounds.y - 1}" in loadedByKey) return true
      if (dS <= maxMeters && ownBounds.y < nInt - 1 && "${ownBounds.z}_${ownBounds.x}_${ownBounds.y + 1}" in loadedByKey) return true
      if (dW <= maxMeters && "${ownBounds.z}_${(ownBounds.x - 1 + nInt) % nInt}_${ownBounds.y}" in loadedByKey) return true
      if (dE <= maxMeters && "${ownBounds.z}_${(ownBounds.x + 1) % nInt}_${ownBounds.y}" in loadedByKey) return true
    }
    for (other in loadedTiles) {
      val otherKey = "${other.z}_${other.x}_${other.y}"
      if (otherKey == ownTileKey) continue
      val latMatch = pt.lat in (other.south - 0.0001)..(other.north + 0.0001)
      val lonMatch =
        GeoMath.unwrapLonDelta(pt.lon - other.west) >= -0.0001 &&
          GeoMath.unwrapLonDelta(other.east - pt.lon) >= -0.0001
      if (latMatch && lonMatch) {
        val dN = abs(other.north - pt.lat) * mPerDegLat
        val dS = abs(pt.lat - other.south) * mPerDegLat
        val dW = abs(GeoMath.unwrapLonDelta(pt.lon - other.west)) * mPerDegLon
        val dE = abs(GeoMath.unwrapLonDelta(other.east - pt.lon)) * mPerDegLon
        if (minOf(dN, dS, dW, dE) <= maxMeters) return true
      }
    }
    return false
  }

  /**
   * Stitches road endpoints within 2.0 m across tile boundaries when class families are
   * compatible and bearings differ < 35 deg (or either endpoint is a junction), then computes
   * border connectivity diagnostics.
   */
  fun stitchCrossTileBordersAndComputeStats(
    nodes: MutableMap<Long, OsmNode>,
    ways: MutableMap<Long, OsmWay>,
    nodeToWays: MutableMap<Long, MutableList<Long>>,
    loadedTiles: List<LoadedTileBounds>,
    wayTileKeyOverrides: Map<Long, String> = emptyMap(),
  ): BorderStitchStats {
    if (loadedTiles.isEmpty() || ways.isEmpty()) return BorderStitchStats()

    val loadedByKey = HashMap<String, LoadedTileBounds>(loadedTiles.size)
    for (b in loadedTiles) {
      loadedByKey["${b.z}_${b.x}_${b.y}"] = b
    }

    val wayTileKey = HashMap<Long, String>(ways.size)
    for ((wid, w) in ways) {
      val explicit = wayTileKeyOverrides[wid] ?: decodeTileKeyFromWayId(wid)
      if (explicit != null) {
        wayTileKey[wid] = explicit
      } else if (w.points.isNotEmpty()) {
        val mid = w.points[w.points.size / 2]
        val matched =
          loadedTiles.firstOrNull { b ->
            mid.lat in b.south..b.north &&
              GeoMath.unwrapLonDelta(mid.lon - b.west) >= -1e-6 &&
              GeoMath.unwrapLonDelta(b.east - mid.lon) >= -1e-6
          }
        if (matched != null) {
          wayTileKey[wid] = "${matched.z}_${matched.x}_${matched.y}"
        }
      }
    }

    data class BorderCandidate(
      val wayId: Long,
      val isStart: Boolean,
      var nodeId: Long,
      val point: GeoPoint,
      val tileKey: String,
      val highway: String?,
      val isJunction: Boolean,
      val outwardBearingDeg: Double,
    )

    val candidates = ArrayList<BorderCandidate>()
    for ((wid, w) in ways) {
      if (w.nodeIds.size < 2 || w.points.size < 2) continue
      val tKey = wayTileKey[wid] ?: continue
      val ownBounds = loadedByKey[tKey]
      val endpoints = listOf(true to 0, false to w.nodeIds.lastIndex)
      for ((isStart, idx) in endpoints) {
        val nid = w.nodeIds[idx]
        val pt = w.points[idx]
        if (!isNearTileEdgeWithLoadedNeighbor(pt, tKey, ownBounds, loadedByKey, loadedTiles, 2.5)) {
          continue
        }
        val neighborPt = if (isStart) w.points[1] else w.points[w.points.lastIndex - 1]
        val outwardBrng =
          if (GeoMath.haversineMeters(pt, neighborPt) > 0.05) GeoMath.bearingDeg(pt, neighborPt)
          else GeoMath.bearingDeg(w.points.first(), w.points.last())
        val isJunc = (nodeToWays[nid]?.size ?: 0) >= 2 || w.tags.junction != null
        candidates +=
          BorderCandidate(
            wayId = wid,
            isStart = isStart,
            nodeId = nid,
            point = pt,
            tileKey = tKey,
            highway = w.tags.highway,
            isJunction = isJunc,
            outwardBearingDeg = outwardBrng,
          )
      }
    }

    if (candidates.size >= 2 && loadedTiles.size >= 2) {
      // 2 m spatial hash grid
      val grid = HashMap<Long, MutableList<Int>>(candidates.size * 2)
      val cellMeters = 2.0
      val latStep = cellMeters / 111_320.0
      fun cellCoords(pt: GeoPoint): Pair<Int, Int> {
        val cy = floor(pt.lat / latStep).toInt()
        val cosLat = cos(Math.toRadians(pt.lat)).coerceAtLeast(0.15)
        val lonStep = cellMeters / (111_320.0 * cosLat)
        val cx = floor(GeoMath.normalizeLon(pt.lon) / lonStep).toInt()
        return cy to cx
      }
      fun packCell(cy: Int, cx: Int): Long = (cy.toLong() shl 32) or (cx.toLong() and 0xFFFFFFFFL)

      for ((idx, c) in candidates.withIndex()) {
        val (cy, cx) = cellCoords(c.point)
        grid.getOrPut(packCell(cy, cx)) { ArrayList(2) }.add(idx)
      }

      val parent = HashMap<Long, Long>()
      fun findRoot(id: Long): Long {
        var cur = id
        while (true) {
          val p = parent[cur] ?: return cur
          if (p == cur) return cur
          cur = p
        }
      }
      fun unionNodes(a: Long, b: Long): Long {
        val ra = findRoot(a)
        val rb = findRoot(b)
        if (ra == rb) return ra
        val keep = minOf(ra, rb)
        val drop = maxOf(ra, rb)
        parent[drop] = keep
        return keep
      }

      for (i in candidates.indices) {
        val ca = candidates[i]
        val (cy, cx) = cellCoords(ca.point)
        var bestJ = -1
        var bestDist = 2.0001
        for (dy in -1..1) {
          for (dx in -1..1) {
            val bucket = grid[packCell(cy + dy, cx + dx)] ?: continue
            for (j in bucket) {
              if (j <= i) continue
              val cb = candidates[j]
              if (cb.tileKey == ca.tileKey) continue
              val ra = findRoot(ca.nodeId)
              val rb = findRoot(cb.nodeId)
              if (ra == rb) continue
              val d = GeoMath.haversineMeters(ca.point, cb.point)
              if (d > 2.0) continue
              val brngDiff = GeoMath.absAngleDiff(ca.outwardBearingDeg, (cb.outwardBearingDeg + 180.0) % 360.0)
              val isJunc = ca.isJunction || cb.isJunction
              val classOk = sameClassFamily(ca.highway, cb.highway)
              if ((classOk && brngDiff < 35.0) || isJunc) {
                if (d < bestDist) {
                  bestDist = d
                  bestJ = j
                }
              }
            }
          }
        }
        if (bestJ >= 0) {
          val cb = candidates[bestJ]
          unionNodes(ca.nodeId, cb.nodeId)
        }
      }

      if (parent.isNotEmpty()) {
        val mergedReplacements = HashMap<Long, Long>(parent.size)
        for (k in parent.keys) {
          val root = findRoot(k)
          if (root != k) mergedReplacements[k] = root
        }
        if (mergedReplacements.isNotEmpty()) {
          // Rewrite ways referencing replaced node IDs and update node map
          val touchedWayIds = HashSet<Long>()
          for (oldId in mergedReplacements.keys) {
            nodeToWays[oldId]?.let { touchedWayIds.addAll(it) }
          }
          for (wid in touchedWayIds) {
            val w = ways[wid] ?: continue
            var changed = false
            val newIds = ArrayList<Long>(w.nodeIds.size)
            val newPts = ArrayList<GeoPoint>(w.points.size)
            for (idx in w.nodeIds.indices) {
              val origId = w.nodeIds[idx]
              val finalId = mergedReplacements[origId] ?: origId
              if (finalId != origId) changed = true
              val pt =
                if (finalId != origId) (nodes[finalId]?.point ?: w.points[idx])
                else w.points[idx]
              if (newIds.lastOrNull() != finalId) {
                newIds += finalId
                newPts += pt
              }
            }
            if (changed && newPts.size >= 2) {
              ways[wid] = w.copy(nodeIds = newIds, points = newPts)
            }
          }
          for ((oldId, keepId) in mergedReplacements) {
            val oldWays = nodeToWays.remove(oldId)
            if (oldWays != null) {
              val keepList = nodeToWays.getOrPut(keepId) { ArrayList(4) }
              for (wid in oldWays) {
                if (wid in ways && wid !in keepList) keepList.add(wid)
              }
            }
            nodes.remove(oldId)
          }
          for (c in candidates) {
            c.nodeId = mergedReplacements[c.nodeId] ?: c.nodeId
          }
        }
      }
    }

    var connected = 0
    var unconnected = 0
    val worstCandidates = ArrayList<Pair<Int, BorderEndpointInfo>>()
    for (c in candidates) {
      val touchingWays = nodeToWays[c.nodeId].orEmpty()
      val distinctTiles = touchingWays.mapNotNull { wayTileKey[it] }.toHashSet()
      if (distinctTiles.size >= 2) {
        connected++
      } else {
        unconnected++
        worstCandidates +=
          borderRoadPriority(c.highway) to
            BorderEndpointInfo(
              lat = c.point.lat,
              lon = c.point.lon,
              roadClass = c.highway ?: "unknown",
              tileKey = c.tileKey,
            )
      }
    }
    val worstTop5 =
      worstCandidates
        .sortedByDescending { it.first }
        .take(5)
        .map { it.second }

    return BorderStitchStats(
      totalBorderEndpoints = connected + unconnected,
      connectedBorderEndpoints = connected,
      unconnectedBorderEndpoints = unconnected,
      worstUnconnected = worstTop5,
    )
  }

  data class SimpleMergeResult(
    val graph: RoadGraph,
    val idCollisions: Int,
    val danglingNodeRefs: Int,
  )

  fun mergeGraphsSimpleWithStats(graphs: List<RoadGraph>): SimpleMergeResult {
    if (graphs.size == 1) {
      val g = graphs[0]
      val cleanNodeToWays = HashMap<Long, MutableList<Long>>(g.nodeToWays.size)
      var dangling = 0
      for ((nid, wIds) in g.nodeToWays) {
        val distinctIds = ArrayList<Long>(wIds.size)
        for (wid in wIds) {
          if (wid !in g.ways) dangling++
          if (wid !in distinctIds) distinctIds += wid
        }
        cleanNodeToWays[nid] = distinctIds
      }
      return SimpleMergeResult(g.copy(nodeToWays = cleanNodeToWays), idCollisions = 0, danglingNodeRefs = dangling)
    }
    val nodes = HashMap<Long, OsmNode>()
    val ways = HashMap<Long, OsmWay>()
    val wayOriginGraphIdx = HashMap<Long, Int>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    val bounds = ArrayList<LoadedTileBounds>()
    var latest = 0L
    var allCached = true
    var collisions = 0
    for ((gIdx, g) in graphs.withIndex()) {
      if (g.fetchedAtMs > latest) latest = g.fetchedAtMs
      if (!g.fromCache) allCached = false
      nodes.putAll(g.nodes)
      bounds.addAll(g.loadedTiles)
      for ((id, w) in g.ways) {
        val prev = ways[id]
        val prevIdx = wayOriginGraphIdx[id]
        if (prev != null && (prev.source != w.source || (w.source == GraphDataSource.TILES && prevIdx != gIdx))) {
          collisions++
        }
        ways[id] = w
        wayOriginGraphIdx[id] = gIdx
        for (nid in w.nodeIds.distinct()) {
          val list = nodeToWays.getOrPut(nid) { ArrayList(3) }
          if (id !in list) list.add(id)
        }
      }
    }
    var dangling = 0
    for (list in nodeToWays.values) {
      for (wid in list) {
        if (wid !in ways) dangling++
      }
    }
    return SimpleMergeResult(
      graph = RoadGraph(nodes, ways, nodeToWays, latest, allCached, GraphDataSource.TILES, bounds.distinct()),
      idCollisions = collisions,
      danglingNodeRefs = dangling,
    )
  }

  fun mergeGraphsSimple(graphs: List<RoadGraph>): RoadGraph =
    mergeGraphsSimpleWithStats(graphs).graph
}
