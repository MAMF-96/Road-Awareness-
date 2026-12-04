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

data class GridCellId(
  val mode: TravelMode,
  val latIdx: Int,
  val lonIdx: Int,
) {
  val key: String get() = "${mode.name}_${latIdx}_${lonIdx}"
  val south: Double get() = latIdx * AppConfig.CACHE_CELL_SIZE_DEG
  val north: Double get() = (latIdx + 1) * AppConfig.CACHE_CELL_SIZE_DEG
  val west: Double get() = GeoMath.normalizeLon(lonIdx * AppConfig.CACHE_CELL_SIZE_DEG)
  val east: Double get() = GeoMath.normalizeLon((lonIdx + 1) * AppConfig.CACHE_CELL_SIZE_DEG)
  val centerLat: Double get() = (south + north) * 0.5
  val centerLon: Double get() = GeoMath.normalizeLon((lonIdx + 0.5) * AppConfig.CACHE_CELL_SIZE_DEG)

  fun toBbox(): GeoBbox {
    val rawWest = lonIdx * AppConfig.CACHE_CELL_SIZE_DEG
    val rawEast = (lonIdx + 1) * AppConfig.CACHE_CELL_SIZE_DEG
    val nWest = GeoMath.normalizeLon(rawWest)
    var nEast = GeoMath.normalizeLon(rawEast)
    if (nEast < nWest && rawEast > 180.0 && rawWest <= 180.0) {
      nEast = 180.0
    }
    return GeoBbox(
      south = GeoMath.clampMercatorLat(south),
      west = nWest,
      north = GeoMath.clampMercatorLat(north),
      east = nEast,
    )
  }
}

data class GeoBbox(
  val south: Double,
  val west: Double,
  val north: Double,
  val east: Double,
)
