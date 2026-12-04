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

import com.example.data.remote.OverpassMapDataSource.Companion.buildCellKey

internal object OverpassCellGrid {
  internal fun bboxAroundPoint(center: GeoPoint, halfMeters: Double): GeoBbox {
    val dLat = halfMeters / 111_320.0
    val cosLat = cos(Math.toRadians(center.lat)).coerceAtLeast(0.2)
    val dLon = halfMeters / (111_320.0 * cosLat)
    return GeoBbox(
      south = GeoMath.clampMercatorLat(center.lat - dLat),
      west = GeoMath.normalizeLon(center.lon - dLon),
      north = GeoMath.clampMercatorLat(center.lat + dLat),
      east = GeoMath.normalizeLon(center.lon + dLon),
    )
  }

  internal fun computeCorridorBbox(origin: GeoPoint, headingDeg: Double, mode: TravelMode): GeoBbox {
    val radiusM =
      if (mode == TravelMode.DRIVING) AppConfig.OVERPASS_DRIVING_RADIUS_M
      else AppConfig.OVERPASS_WALKING_RADIUS_M
    val aheadM =
      if (mode == TravelMode.DRIVING) AppConfig.OVERPASS_DRIVING_AHEAD_M
      else AppConfig.OVERPASS_WALKING_AHEAD_M

    val backPoint = GeoMath.offsetPoint(origin, (headingDeg + 180.0) % 360.0, radiusM)
    val aheadPoint = GeoMath.offsetPoint(origin, headingDeg, aheadM)
    val aheadTip = GeoMath.offsetPoint(aheadPoint, headingDeg, radiusM * 0.5)

    val pts =
      listOf(
        origin,
        backPoint,
        aheadPoint,
        aheadTip,
        GeoMath.offsetPoint(origin, (headingDeg + 90.0) % 360.0, radiusM),
        GeoMath.offsetPoint(origin, (headingDeg + 270.0) % 360.0, radiusM),
        GeoMath.offsetPoint(aheadPoint, (headingDeg + 90.0) % 360.0, radiusM),
        GeoMath.offsetPoint(aheadPoint, (headingDeg + 270.0) % 360.0, radiusM),
      )

    return bboxFromPoints(pts)
  }

  internal fun bboxFromPoints(pts: List<GeoPoint>): GeoBbox {
    val minLat = GeoMath.clampMercatorLat(pts.minOf { it.lat })
    val maxLat = GeoMath.clampMercatorLat(pts.maxOf { it.lat })
    val originLon = pts.first().lon
    val unwrappedOffsets = pts.map { GeoMath.unwrapLonDelta(it.lon - originLon) }
    val minLon = GeoMath.normalizeLon(originLon + unwrappedOffsets.min())
    val maxLon = GeoMath.normalizeLon(originLon + unwrappedOffsets.max())
    return GeoBbox(south = minLat, west = minLon, north = maxLat, east = maxLon)
  }

  internal fun cellsIntersectingBbox(bbox: GeoBbox, mode: TravelMode): List<GridCellId> {
    val step = AppConfig.CACHE_CELL_SIZE_DEG
    val lonCellsCount = kotlin.math.round(360.0 / step).toInt()
    val halfCells = lonCellsCount / 2
    val subBoxes = GeoMath.splitBboxAtAntimeridian(bbox.south, bbox.west, bbox.north, bbox.east)
    val seen = LinkedHashSet<GridCellId>()
    for (sub in subBoxes) {
      val minLatIdx = floor(sub.south / step).toInt()
      val maxLatIdx = floor(sub.north / step).toInt()
      val minLonIdx = floor(sub.west / step).toInt()
      val maxLonIdx = floor(sub.east / step).toInt()
      for (latIdx in minLatIdx..maxLatIdx) {
        for (rawLonIdx in minLonIdx..maxLonIdx) {
          var wrappedIdx = ((rawLonIdx + halfCells) % lonCellsCount + lonCellsCount) % lonCellsCount - halfCells
          if (wrappedIdx == halfCells) wrappedIdx = -halfCells
          seen += GridCellId(mode, latIdx, wrappedIdx)
        }
      }
    }
    return seen.toList()
  }

  internal fun orderCellsByPriority(
    cells: List<GridCellId>,
    userCenter: GeoPoint,
    headingDeg: Double,
  ): List<GridCellId> {
    if (cells.size <= 1) return cells
    val userCellKey = buildCellKey(userCenter, cells.first().mode)
    val aheadCenter = GeoMath.offsetPoint(userCenter, headingDeg, 350.0)
    val aheadCellKey = buildCellKey(aheadCenter, cells.first().mode)
    return cells.sortedWith(
      compareBy<GridCellId> {
        when (it.key) {
          userCellKey -> 0
          aheadCellKey -> 1
          else -> 2
        }
      }.thenBy { cell ->
        GeoMath.haversineMeters(userCenter, GeoPoint(cell.centerLat, cell.centerLon))
      }
    )
  }

  internal fun keyToCell(key: String, fallbackMode: TravelMode): GridCellId? {
    val parts = key.split("_")
    if (parts.size != 3) return null
    val mode = runCatching { TravelMode.valueOf(parts[0]) }.getOrDefault(fallbackMode)
    val latIdx = parts[1].toIntOrNull() ?: return null
    val lonIdx = parts[2].toIntOrNull() ?: return null
    return GridCellId(mode, latIdx, lonIdx)
  }

  internal fun partitionJsonIntoCells(
    rawJson: String,
    cells: List<GridCellId>,
    fetchedAtMs: Long,
  ): List<CorridorCacheEntity> {
    val root = runCatching { JSONObject(rawJson) }.getOrNull()
    val elements = root?.optJSONArray("elements") ?: JSONArray()

    val nodeCoords = HashMap<Long, Pair<Double, Double>>()
    val nodeElementsById = HashMap<Long, JSONObject>()
    val taggedNodeElements = mutableListOf<Triple<Double, Double, JSONObject>>()
    val wayElements = mutableListOf<Triple<GeoBbox, JSONObject, Boolean>>()

    for (i in 0 until elements.length()) {
      val el = elements.optJSONObject(i) ?: continue
      when (el.optString("type")) {
        "node" -> {
          val id = el.optLong("id", -1L)
          val lat = el.optDouble("lat", Double.NaN)
          val rawLon = el.optDouble("lon", Double.NaN)
          if (!lat.isNaN() && !rawLon.isNaN()) {
            val lon = GeoMath.normalizeLon(rawLon)
            if (id >= 0) {
              nodeCoords[id] = lat to lon
              nodeElementsById[id] = el
            }
            if (el.optJSONObject("tags") != null) {
              taggedNodeElements += Triple(lat, lon, el)
            }
          }
        }
        "way" -> {
          val geom = el.optJSONArray("geometry")
          if (geom != null && geom.length() >= 2) {
            var s = 90.0
            var n = -90.0
            var w = 180.0
            var e = -180.0
            for (g in 0 until geom.length()) {
              val pt = geom.optJSONObject(g) ?: continue
              val lat = pt.optDouble("lat", Double.NaN)
              val rawLon = pt.optDouble("lon", Double.NaN)
              if (!lat.isNaN() && !rawLon.isNaN()) {
                val lon = GeoMath.normalizeLon(rawLon)
                if (lat < s) s = lat
                if (lat > n) n = lat
                if (lon < w) w = lon
                if (lon > e) e = lon
              }
            }
            if (s <= n && w <= e) {
              wayElements += Triple(GeoBbox(s, w, n, e), el, false)
            }
          } else {
            val nds = el.optJSONArray("nodes")
            if (nds != null && nds.length() >= 2) {
              var s = 90.0
              var n = -90.0
              var w = 180.0
              var e = -180.0
              var foundAny = false
              for (j in 0 until nds.length()) {
                val c = nodeCoords[nds.optLong(j)] ?: continue
                foundAny = true
                if (c.first < s) s = c.first
                if (c.first > n) n = c.first
                if (c.second < w) w = c.second
                if (c.second > e) e = c.second
              }
              if (foundAny) {
                wayElements += Triple(GeoBbox(s, w, n, e), el, true)
              }
            }
          }
        }
      }
    }

    val pad = 0.0003
    return cells.map { cell ->
      val cellElements = JSONArray()
      val cellBox = cell.toBbox()
      val cs = cellBox.south - pad
      val cn = cellBox.north + pad
      val cw = cellBox.west - pad
      val ce = cellBox.east + pad

      val addedNodeIds = HashSet<Long>()
      for ((lat, lon, nodeEl) in taggedNodeElements) {
        if (lat in cs..cn && lon in cw..ce) {
          val id = nodeEl.optLong("id", -1L)
          if (id >= 0) addedNodeIds += id
          cellElements.put(nodeEl)
        }
      }

      val neededNodeIds = HashSet<Long>()
      for ((wb, wayEl, needsNodes) in wayElements) {
        val intersects =
          wb.north >= cs && wb.south <= cn &&
            (wb.east >= cw && wb.west <= ce || cells.size == 1)
        if (intersects) {
          cellElements.put(wayEl)
          if (needsNodes) {
            val nds = wayEl.optJSONArray("nodes")
            if (nds != null) {
              for (j in 0 until nds.length()) {
                val nid = nds.optLong(j, -1L)
                if (nid >= 0 && nid !in addedNodeIds) neededNodeIds += nid
              }
            }
          }
        }
      }

      for (nid in neededNodeIds) {
        nodeElementsById[nid]?.let { cellElements.put(it) }
      }

      val cellObj = JSONObject().put("elements", cellElements)
      CorridorCacheEntity(
        cellKey = cell.key,
        mode = cell.mode.name,
        centerLat = cell.centerLat,
        centerLon = cell.centerLon,
        rawOverpassJson = cellObj.toString(),
        fetchedAtMs = fetchedAtMs,
      )
    }
  }
}
