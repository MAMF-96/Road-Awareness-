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

internal object OverpassParsing {
  fun buildCellKey(center: GeoPoint, mode: TravelMode): String {
    val step = AppConfig.CACHE_CELL_SIZE_DEG
    val lonCellsCount = kotlin.math.round(360.0 / step).toInt()
    val halfCells = lonCellsCount / 2
    val latIdx = floor(GeoMath.clampMercatorLat(center.lat) / step).toInt()
    val rawLonIdx = floor(GeoMath.normalizeLon(center.lon) / step).toInt()
    var wrappedIdx = ((rawLonIdx + halfCells) % lonCellsCount + lonCellsCount) % lonCellsCount - halfCells
    if (wrappedIdx == halfCells) wrappedIdx = -halfCells
    return "${mode.name}_${latIdx}_${wrappedIdx}"
  }

  fun halveBboxMin200m(bbox: GeoBbox, anchor: GeoPoint): GeoBbox {
    val centerLat = (bbox.south + bbox.north) * 0.5
    val centerLon = GeoMath.normalizeLon(bbox.west + GeoMath.unwrapLonDelta(bbox.east - bbox.west) * 0.5)
    val curHalfLat = (bbox.north - bbox.south) * 0.5
    val curHalfLon = kotlin.math.abs(GeoMath.unwrapLonDelta(bbox.east - bbox.west)) * 0.5

    val minHalfLat = AppConfig.OVERPASS_MIN_BBOX_HALF_METERS / 111_320.0
    val cosLat = cos(Math.toRadians(anchor.lat)).coerceAtLeast(0.2)
    val minHalfLon = AppConfig.OVERPASS_MIN_BBOX_HALF_METERS / (111_320.0 * cosLat)

    val nextHalfLat = (curHalfLat * 0.5).coerceAtLeast(minHalfLat)
    val nextHalfLon = (curHalfLon * 0.5).coerceAtLeast(minHalfLon)
    return GeoBbox(
      south = GeoMath.clampMercatorLat(centerLat - nextHalfLat),
      west = GeoMath.normalizeLon(centerLon - nextHalfLon),
      north = GeoMath.clampMercatorLat(centerLat + nextHalfLat),
      east = GeoMath.normalizeLon(centerLon + nextHalfLon),
    )
  }

  fun buildBboxQuery(
    bbox: GeoBbox,
    mode: TravelMode,
    timeoutSec: Int = AppConfig.OVERPASS_QUERY_TIMEOUT_SEC,
    servicePassOnly: Boolean = false,
    /** Area exits only: barrier and turning-circle nodes (no ways). */
    extraNodesOnly: Boolean = false,
  ): String {
    val boxes = GeoMath.splitBboxAtAntimeridian(bbox.south, bbox.west, bbox.north, bbox.east)
    if (extraNodesOnly) {
      val parts =
        boxes.joinToString(" ") { b ->
          val s = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b.south, b.west, b.north, b.east)
          """node["barrier"]($s); node["highway"~"^(turning_circle|turning_loop)$"]($s); node["noexit"="yes"]($s);"""
        }
      return """[out:json][timeout:$timeoutSec]; ($parts); out;"""
    }
    val wayClause =
      if (servicePassOnly) {
        """way["highway"="service"]"""
      } else {
        val excludeRegex =
          if (mode == TravelMode.DRIVING) {
            "^(proposed|construction|abandoned|razed|platform|raceway|bus_guideway|footway|steps|path|corridor|pedestrian|cycleway|bridleway|service)$"
          } else {
            "^(proposed|construction|abandoned|razed|platform|raceway|bus_guideway)$"
          }
        """way["highway"]["highway"!~"$excludeRegex"]"""
      }

    val body =
      if (boxes.size == 1) {
        val b = boxes[0]
        val bboxStr = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b.south, b.west, b.north, b.east)
        if (servicePassOnly) """$wayClause($bboxStr);"""
        else """($wayClause($bboxStr); node["traffic_calming"]($bboxStr););"""
      } else {
        val parts =
          boxes.joinToString(" ") { b ->
            val bboxStr = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b.south, b.west, b.north, b.east)
            if (servicePassOnly) """$wayClause($bboxStr);"""
            else """$wayClause($bboxStr); node["traffic_calming"]($bboxStr);"""
          }
        """($parts);"""
      }
    return """[out:json][timeout:$timeoutSec]; $body out geom qt;"""
  }

  /**
   * Parses Overpass JSON (`out geom qt;` with `nodes` + `geometry`, as well as `out body qt;`).
   */
  fun parseOverpassJson(jsonStr: String, fetchedAtMs: Long, fromCache: Boolean): RoadGraph {
    val root = JSONObject(jsonStr)
    val elements =
      root.optJSONArray("elements")
        ?: return RoadGraph(emptyMap(), emptyMap(), emptyMap(), fetchedAtMs, fromCache, GraphDataSource.OVERPASS)

    val nodes = HashMap<Long, OsmNode>(elements.length())
    val coordToTaggedNode = HashMap<Long, OsmNode>()
    val rawWays = mutableListOf<Triple<Long, List<Long>, OsmTags>>()

    for (i in 0 until elements.length()) {
      val el = elements.optJSONObject(i) ?: continue
      if (el.optString("type") != "node") continue
      val id = el.optLong("id", -1L)
      if (id < 0) continue
      val lat = el.optDouble("lat", Double.NaN)
      val rawLon = el.optDouble("lon", Double.NaN)
      if (lat.isNaN() || rawLon.isNaN()) continue
      val lon = GeoMath.normalizeLon(rawLon)

      val filteredTags = extractAllowedTags(el.optJSONObject("tags"))
      val osmNode = OsmNode(id = id, point = GeoPoint(lat, lon), tags = filteredTags)
      nodes[id] = osmNode
      if (filteredTags.hasAnyTag()) {
        coordToTaggedNode[quantizedCoordKey(lat, lon)] = osmNode
      }
    }

    for (i in 0 until elements.length()) {
      val el = elements.optJSONObject(i) ?: continue
      if (el.optString("type") != "way") continue
      val id = el.optLong("id", -1L)
      if (id < 0) continue
      val filteredTags = extractAllowedTags(el.optJSONObject("tags"))
      val geomArray = el.optJSONArray("geometry")
      val ndArray = el.optJSONArray("nodes")

      if (geomArray != null && geomArray.length() >= 2) {
        val ndIds = ArrayList<Long>(geomArray.length())
        for (j in 0 until geomArray.length()) {
          val pt = geomArray.optJSONObject(j) ?: continue
          val lat = pt.optDouble("lat", Double.NaN)
          val rawLon = pt.optDouble("lon", Double.NaN)
          if (lat.isNaN() || rawLon.isNaN()) continue
          val lon = GeoMath.normalizeLon(rawLon)

          val explicitNodeId =
            if (ndArray != null && ndArray.length() == geomArray.length()) ndArray.optLong(j, -1L) else -1L
          val coordKey = quantizedCoordKey(lat, lon)
          val taggedAtCoord = coordToTaggedNode[coordKey]
          val nodeId =
            when {
              explicitNodeId >= 0L -> explicitNodeId
              taggedAtCoord != null -> taggedAtCoord.id
              else -> -((coordKey and 0x3FFFFFFFFFFFFFFFL) + 1L)
            }
          if (!nodes.containsKey(nodeId)) {
            nodes[nodeId] =
              OsmNode(
                id = nodeId,
                point = GeoPoint(lat, lon),
                tags = taggedAtCoord?.tags ?: OsmTags(),
              )
          }
          ndIds.add(nodeId)
        }
        if (ndIds.size >= 2) {
          rawWays.add(Triple(id, ndIds, filteredTags))
        }
      } else if (ndArray != null) {
        val ndIds = ArrayList<Long>(ndArray.length())
        for (j in 0 until ndArray.length()) {
          ndIds.add(ndArray.optLong(j))
        }
        if (ndIds.size >= 2) {
          rawWays.add(Triple(id, ndIds, filteredTags))
        }
      }
    }

    val ways = HashMap<Long, OsmWay>(rawWays.size)
    val nodeToWays = HashMap<Long, MutableList<Long>>()

    for ((wayId, ndIds, tags) in rawWays) {
      val pts = ArrayList<GeoPoint>(ndIds.size)
      val validIds = ArrayList<Long>(ndIds.size)
      for (nid in ndIds) {
        val node = nodes[nid] ?: continue
        validIds.add(nid)
        pts.add(node.point)
      }
      if (pts.size >= 2) {
        ways[wayId] =
          OsmWay(
            id = wayId,
            nodeIds = validIds,
            points = pts,
            tags = tags,
            source = GraphDataSource.OVERPASS,
          )
        for (nid in validIds.distinct()) {
          nodeToWays.getOrPut(nid) { mutableListOf() }.add(wayId)
        }
      }
    }

    return RoadGraph(
      nodes = nodes,
      ways = ways,
      nodeToWays = nodeToWays,
      fetchedAtMs = fetchedAtMs,
      fromCache = fromCache,
      source = GraphDataSource.OVERPASS,
    )
  }

  fun mergeGraphs(graphs: List<RoadGraph>, fromCache: Boolean): RoadGraph {
    if (graphs.isEmpty()) {
      return RoadGraph(emptyMap(), emptyMap(), emptyMap(), fetchedAtMs = 0L, fromCache = fromCache, source = GraphDataSource.OVERPASS)
    }
    if (graphs.size == 1) {
      return graphs[0].copy(fromCache = fromCache)
    }
    val nodes = HashMap<Long, OsmNode>()
    val ways = HashMap<Long, OsmWay>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    var newestFetch = 0L

    for (g in graphs) {
      if (g.fetchedAtMs > newestFetch) newestFetch = g.fetchedAtMs
      nodes.putAll(g.nodes)
      for ((wayId, way) in g.ways) {
        if (!ways.containsKey(wayId)) {
          ways[wayId] = way
          for (nid in way.nodeIds.distinct()) {
            nodeToWays.getOrPut(nid) { mutableListOf() }.add(wayId)
          }
        }
      }
    }
    return RoadGraph(
      nodes = nodes,
      ways = ways,
      nodeToWays = nodeToWays,
      fetchedAtMs = newestFetch,
      fromCache = fromCache,
      source = GraphDataSource.OVERPASS,
    )
  }

  private fun quantizedCoordKey(lat: Double, lon: Double): Long {
    val latE7 = kotlin.math.round(lat * 1e7).toLong()
    val lonE7 = kotlin.math.round(GeoMath.normalizeLon(lon) * 1e7).toLong()
    return (latE7 * 1_000_003L) xor (lonE7 shl 28) xor (lonE7 ushr 3)
  }

  private fun extractAllowedTags(tagsObj: JSONObject?): OsmTags {
    if (tagsObj == null) return OsmTags()
    val map = HashMap<String, String>()
    val keys = tagsObj.keys()
    while (keys.hasNext()) {
      val key = keys.next()
      if (OsmTags.isAllowedKey(key)) {
        val value = tagsObj.optString(key, "")
        if (value.isNotBlank()) {
          map[key] = value
        }
      }
    }
    return OsmTags.fromMap(map)
  }
}
