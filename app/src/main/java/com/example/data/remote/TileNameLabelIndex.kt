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

internal class NameLabelIndex private constructor(
  private val bucketToLabelIndices: Map<Long, IntArray>,
  private val labels: List<TileNameLabelRecord>,
  private val densePointsByLabel: List<List<Pair<GeoPoint, Double?>>>,
) {
  fun queryCandidateIndices(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): IntArray {
    if (labels.isEmpty()) return IntArray(0)
    val marginDeg = 0.00025
    val cy0 = floor((minLat - marginDeg).coerceIn(-89.9, 89.9) / GRID_DEG).toInt()
    val cy1 = floor((maxLat + marginDeg).coerceIn(-89.9, 89.9) / GRID_DEG).toInt()
    val cx0 = floor((GeoMath.normalizeLon(minLon) - marginDeg) / GRID_DEG).toInt()
    val cx1 = floor((GeoMath.normalizeLon(maxLon) + marginDeg) / GRID_DEG).toInt()
    if (cx1 - cx0 > 60 || cy1 - cy0 > 60) {
      return IntArray(labels.size) { it }
    }
    val seen = HashSet<Int>(16)
    val out = ArrayList<Int>(16)
    for (cy in cy0..cy1) {
      for (rawCx in cx0..cx1) {
        val cx = wrapLonCell(rawCx)
        val bucket = bucketToLabelIndices[packCell(cy, cx)] ?: continue
        for (idx in bucket) {
          if (seen.add(idx)) out += idx
        }
      }
    }
    return out.toIntArray()
  }

  fun labelAt(index: Int): TileNameLabelRecord = labels[index]

  fun denseSamplesAt(index: Int): List<Pair<GeoPoint, Double?>> = densePointsByLabel[index]

  companion object {
    private const val GRID_DEG = 0.001 // ~111 m
    private val LON_WRAP = (360.0 / GRID_DEG).toInt()

    fun build(labels: List<TileNameLabelRecord>): NameLabelIndex {
      val buckets = HashMap<Long, MutableList<Int>>(labels.size * 2)
      val denseList = ArrayList<List<Pair<GeoPoint, Double?>>>(labels.size)

      for ((lIdx, lbl) in labels.withIndex()) {
        val dense = densifyLabelWithBearings(lbl.points)
        denseList += dense
        val insertedCells = HashSet<Long>(dense.size + 2)
        for ((pt, _) in dense) {
          val cy = floor(pt.lat.coerceIn(-89.9, 89.9) / GRID_DEG).toInt()
          val cx = wrapLonCell(floor(GeoMath.normalizeLon(pt.lon) / GRID_DEG).toInt())
          val cellKey = packCell(cy, cx)
          if (insertedCells.add(cellKey)) {
            buckets.getOrPut(cellKey) { ArrayList(4) }.add(lIdx)
          }
        }
      }
      val packed = HashMap<Long, IntArray>(buckets.size)
      for ((k, v) in buckets) packed[k] = v.toIntArray()
      return NameLabelIndex(packed, labels, denseList)
    }

    private fun densifyLabelWithBearings(pts: List<GeoPoint>): List<Pair<GeoPoint, Double?>> {
      if (pts.isEmpty()) return emptyList()
      if (pts.size == 1) return listOf(pts[0] to null)
      val out = ArrayList<Pair<GeoPoint, Double?>>(pts.size * 2)
      for (i in 0 until pts.lastIndex) {
        val a = pts[i]
        val b = pts[i + 1]
        val brng = GeoMath.bearingDeg(a, b)
        val dist = GeoMath.haversineMeters(a, b)
        out += a to brng
        if (dist > 18.0) {
          val steps = (dist / 15.0).toInt().coerceIn(2, 16)
          for (s in 1 until steps) {
            val f = s.toDouble() / steps.toDouble()
            val lat = a.lat + (b.lat - a.lat) * f
            val lon = GeoMath.normalizeLon(a.lon + GeoMath.unwrapLonDelta(b.lon - a.lon) * f)
            out += GeoPoint(lat, lon) to brng
          }
        }
      }
      val lastBrng = GeoMath.bearingDeg(pts[pts.lastIndex - 1], pts.last())
      out += pts.last() to lastBrng
      return out
    }

    private fun wrapLonCell(rawX: Int): Int {
      val m = rawX % LON_WRAP
      return if (m < 0) m + LON_WRAP else m
    }

    private fun packCell(cy: Int, cx: Int): Long =
      (cy.toLong() shl 32) or (cx.toLong() and 0xFFFFFFFFL)
  }
}
