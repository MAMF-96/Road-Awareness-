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

internal object TileGeometry {
  fun tilesCoveringBbox(bbox: GeoBbox, zoom: Int): List<ZxyTile> {
    val nInt = 1 shl zoom
    val subBoxes = GeoMath.splitBboxAtAntimeridian(bbox.south, bbox.west, bbox.north, bbox.east)
    val res = LinkedHashSet<ZxyTile>()
    for (sub in subBoxes) {
      val (xMin, yMin) = latLonToTile(sub.north, sub.west, zoom)
      val (xMax, yMax) = latLonToTile(sub.south, sub.east, zoom)
      for (rawX in minOf(xMin, xMax)..maxOf(xMin, xMax)) {
        val wx = ((rawX % nInt) + nInt) % nInt
        for (y in minOf(yMin, yMax)..maxOf(yMin, yMax)) {
          res += ZxyTile(zoom, wx, y)
        }
      }
    }
    return res.toList()
  }

  fun tilesCoveringCenter3x3AndBbox(center: GeoPoint, bbox: GeoBbox, zoom: Int): List<ZxyTile> {
    val nInt = 1 shl zoom
    val (cx, cy) = latLonToTile(center.lat, center.lon, zoom)
    val ordered = LinkedHashSet<ZxyTile>()
    ordered += ZxyTile(zoom, ((cx % nInt) + nInt) % nInt, cy.coerceIn(0, nInt - 1))
    for (dy in -1..1) {
      for (dx in -1..1) {
        val wx = (((cx + dx) % nInt) + nInt) % nInt
        val wy = (cy + dy).coerceIn(0, nInt - 1)
        ordered += ZxyTile(zoom, wx, wy)
      }
    }
    for (t in tilesCoveringBbox(bbox, zoom)) {
      ordered += t
    }
    return ordered.toList()
  }

  fun latLonToTile(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
    val n = 2.0.pow(zoom)
    val maxIdx = n.toInt() - 1
    val clampedLat = GeoMath.clampMercatorLat(lat)
    val normLon = GeoMath.normalizeLon(lon)
    val latRad = Math.toRadians(clampedLat)
    val x = floor((normLon + 180.0) / 360.0 * n).toInt().coerceIn(0, maxIdx)
    val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt().coerceIn(0, maxIdx)
    return x to y
  }

  fun computeTileBounds(z: Int, x: Int, y: Int, extent: Int = 4096): LoadedTileBounds {
    val sw = MvtDecoder.tilePxToGeoPoint(z, x, y, 0, extent, extent)
    val ne = MvtDecoder.tilePxToGeoPoint(z, x, y, extent, 0, extent)
    return LoadedTileBounds(
      z = z,
      x = x,
      y = y,
      south = minOf(sw.lat, ne.lat),
      west = minOf(sw.lon, ne.lon),
      north = maxOf(sw.lat, ne.lat),
      east = maxOf(sw.lon, ne.lon),
    )
  }
}
