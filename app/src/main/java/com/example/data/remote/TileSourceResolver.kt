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

internal object TileSourceResolver {
  internal fun tileUrlFor(src: ResolvedVectorSource, tile: ZxyTile): String {
    val urlY = if (src.scheme.equals("tms", ignoreCase = true)) (1 shl tile.z) - 1 - tile.y else tile.y
    return src.tileUrlTemplate
      .replace("{z}", tile.z.toString())
      .replace("{x}", tile.x.toString())
      .replace("{y}", urlY.toString())
  }

  /** One request shape for every tile fetch (live corridor, missing keys, offline areas). */
  internal fun buildTileRequest(src: ResolvedVectorSource, tile: ZxyTile): Request =
    Request.Builder()
      .url(tileUrlFor(src, tile))
      .header("User-Agent", AppConfig.USER_AGENT)
      .header("Accept", "*/*")
      .header("X-Road-Tile-Request", "1")
      .get()
      .build()
}

internal class TileVectorSourceResolver(
  private val client: OkHttpClient,
  private val styleCacheDir: File,
  private val styleUrl: String,
  private val clockMs: () -> Long,
  private val tileUrlInfo: MutableStateFlow<TileUrlResolutionInfo>,
  private val getCachedSource: () -> ResolvedVectorSource?,
  private val setCachedSource: (ResolvedVectorSource?) -> Unit,
) {
  /** Offline-area downloads pass OPENFREEMAP explicitly; everything else follows the live road service. */
  internal fun resolveVectorSource(
    forceNetwork: Boolean = false,
    service: MapService = MapServiceRuntime.roadService(),
  ): Result<ResolvedVectorSource> {
    if (service == MapService.PROTOMAPS) {
      val key = MapServiceRuntime.state.value.apiKey
      val template = ProtomapsConfig.tileUrlTemplate(key)
      val now = clockMs()
      tileUrlInfo.value =
        TileUrlResolutionInfo(
          ok = true,
          howResolved = "protomaps",
          template = ProtomapsConfig.redact(template),
          scheme = "xyz",
          fetchedAtMs = now,
          reason = null,
        )
      return Result.success(
        ResolvedVectorSource(
          tileUrlTemplate = template,
          maxZoom = ProtomapsConfig.TILES_MAX_ZOOM,
          hasTransportationLayer = true,
          diagnosticError = null,
          fetchedAtMs = now,
          howResolved = "protomaps",
          service = MapService.PROTOMAPS,
        )
      )
    }
    val cached = getCachedSource()
    if (!forceNetwork && cached != null && cached.service == service &&
      (clockMs() - cached.fetchedAtMs) < AppConfig.TILEJSON_TTL_MS
    ) {
      return Result.success(cached)
    }
    styleCacheDir.mkdirs()

    val styleFile = File(styleCacheDir, "light_style.json")
    val tileJsonFile = File(styleCacheDir, "vector_tilejson.json")

    val styleJsonRes =
      fetchTextWithDiskFallback(styleUrl, styleFile, AppConfig.TILEJSON_TTL_MS, forceNetwork)
    if (styleJsonRes.isFailure) {
      return Result.failure(styleJsonRes.exceptionOrNull() ?: IOException("Style load failed"))
    }

    return runCatching {
      val root = JSONObject(styleJsonRes.getOrThrow())
      val sources = root.optJSONObject("sources") ?: throw IOException("Style JSON missing sources")
      var vectorSrcObj: JSONObject? = null
      val keys = sources.keys()
      while (keys.hasNext()) {
        val key = keys.next()
        val src = sources.optJSONObject(key) ?: continue
        if (src.optString("type").equals("vector", ignoreCase = true)) {
          vectorSrcObj = src
          break
        }
      }
      val srcObj = vectorSrcObj ?: throw IOException("No vector source in style JSON")

      val directTiles = srcObj.optJSONArray("tiles")
      val tileJsonUrl = srcObj.optString("url", "").takeIf { it.isNotBlank() }

      val tileJsonObj: JSONObject? =
        if (tileJsonUrl != null) {
          val tjRes =
            fetchTextWithDiskFallback(tileJsonUrl, tileJsonFile, AppConfig.TILEJSON_TTL_MS, forceNetwork)
          if (tjRes.isSuccess) JSONObject(tjRes.getOrThrow()) else null
        } else {
          null
        }

      val howResolved = if (tileJsonObj != null) "style->tilejson" else "style-inline-tiles"

      val tilesArr =
        tileJsonObj?.optJSONArray("tiles")
          ?: directTiles
          ?: throw IOException("Vector source missing tiles template")
      val tileTemplate =
        (0 until tilesArr.length())
          .map { tilesArr.optString(it) }
          .firstOrNull { it.isNotBlank() }
          ?: throw IOException("Empty tiles URL template")

      val scheme =
        tileJsonObj?.optString("scheme", "")?.takeIf { it.isNotBlank() }
          ?: srcObj.optString("scheme", "xyz").ifBlank { "xyz" }

      val maxZoom =
        tileJsonObj?.optInt("maxzoom", AppConfig.TILE_GRAPH_ZOOM)
          ?: srcObj.optInt("maxzoom", AppConfig.TILE_GRAPH_ZOOM)

      val vectorLayers =
        tileJsonObj?.optJSONArray("vector_layers")
          ?: srcObj.optJSONArray("vector_layers")
          ?: root.optJSONArray("vector_layers")

      val hasTransportation =
        if (vectorLayers != null) {
          (0 until vectorLayers.length()).any { idx ->
            vectorLayers.optJSONObject(idx)?.optString("id") == "transportation"
          }
        } else {
          val layersArr = root.optJSONArray("layers")
          layersArr != null &&
            (0 until layersArr.length()).any { idx ->
              layersArr.optJSONObject(idx)?.optString("source-layer") == "transportation"
            }
        }

      val now = clockMs()
      val resolved =
        ResolvedVectorSource(
          tileUrlTemplate = tileTemplate,
          maxZoom = maxZoom,
          hasTransportationLayer = hasTransportation,
          diagnosticError = if (hasTransportation) null else "vector_layers missing 'transportation'",
          scheme = scheme,
          fetchedAtMs = now,
          howResolved = howResolved,
        )
      tileUrlInfo.value =
        TileUrlResolutionInfo(
          ok = hasTransportation,
          howResolved = howResolved,
          template = tileTemplate,
          scheme = scheme,
          fetchedAtMs = now,
          reason = resolved.diagnosticError,
        )
      if (hasTransportation) {
        setCachedSource(resolved)
      }
      resolved
    }
  }

  private fun fetchTextWithDiskFallback(
    url: String,
    cacheFile: File,
    ttlMs: Long,
    forceNetwork: Boolean,
  ): Result<String> {
    val cached = runCatching { cacheFile.takeIf { it.exists() }?.readText() }.getOrNull()
    val ageMs = if (cacheFile.exists()) clockMs() - cacheFile.lastModified() else Long.MAX_VALUE
    if (!forceNetwork && !cached.isNullOrBlank() && ageMs < ttlMs) {
      return Result.success(cached)
    }
    if (DebugNetworkSimulator.isOfflineBlocked() || DebugNetworkSimulator.isTilesBlocked()) {
      if (!cached.isNullOrBlank()) return Result.success(cached)
    }

    val netRes =
      runCatching {
        val req =
          Request.Builder()
            .url(url)
            .header("User-Agent", AppConfig.USER_AGENT)
            .header("Accept", "*/*")
            .header("X-Road-Tile-Request", "1")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
          val body = resp.body?.string()
          if (body.isNullOrBlank()) throw IOException("Empty JSON body")
          runCatching {
            // Atomic: a truncated file would count as fresh for 6 h and block every tile load.
            val tmp = java.io.File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(body)
            if (!tmp.renameTo(cacheFile)) {
              cacheFile.delete()
              tmp.renameTo(cacheFile)
            }
          }
          body
        }
      }
    if (netRes.isSuccess) return netRes
    if (!forceNetwork && !cached.isNullOrBlank()) return Result.success(cached)
    return netRes
  }
}
