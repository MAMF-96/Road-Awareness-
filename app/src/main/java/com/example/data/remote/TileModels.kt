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

data class ZxyTile(
  val z: Int,
  val x: Int,
  val y: Int,
) {
  val key: String get() = "${z}_${x}_${y}"
}

/** Outcome of pinning one z14 tile for an offline area ([TileRoadGraphSource.downloadTilesForOffline]). */
sealed interface OfflineTileResult {
  val tileKey: String

  data class Pinned(
    override val tileKey: String,
    val bytesOnDisk: Long,
    val fromNetwork: Boolean,
  ) : OfflineTileResult

  data class Failed(
    override val tileKey: String,
    val reason: String,
    /** True when the tile failed because the network was unreachable (IOException / debug offline). */
    val isNetworkError: Boolean = false,
  ) : OfflineTileResult
}

internal data class ResolvedVectorSource(
  val tileUrlTemplate: String,
  val maxZoom: Int,
  val hasTransportationLayer: Boolean,
  val diagnosticError: String?,
  val scheme: String = "xyz",
  val fetchedAtMs: Long = 0L,
  val howResolved: String = "style->tilejson",
  val service: MapService = MapService.OPENFREEMAP,
)
