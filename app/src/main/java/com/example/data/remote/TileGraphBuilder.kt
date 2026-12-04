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
import com.example.data.remote.TileRoadGraphSource.Companion.DecodeBuildOutput
import com.example.data.remote.TileRoadGraphSource.Companion.roundTo1e6
import com.example.data.remote.TileRoadGraphSource.Companion.quantizedNodeId1e6
import com.example.data.remote.TileRoadGraphSource.Companion.encodeWayId
import com.example.data.remote.TileRoadGraphSource.Companion.WAY_NS_TILES
import com.example.data.remote.TileRoadGraphSource.Companion.WAY_NS_MAP
import com.example.data.remote.TileRoadGraphSource.Companion.MAX_WAY_COUNTER
import com.example.data.remote.TileRoadGraphSource.Companion.MAX_TILE_ZOOM
import com.example.data.remote.TileRoadGraphSource.Companion.computeTileBounds
import com.example.data.remote.TileRoadGraphSource.Companion.stitchCrossTileBordersAndComputeStats

internal object TileGraphBuilder {
  fun decodeEntityToArtifact(
    entity: TileCacheEntity,
    mode: TravelMode,
    fromCache: Boolean,
    clockMs: () -> Long = { System.currentTimeMillis() },
  ): Result<DecodedTileArtifact> =
    runCatching {
      val tStart = System.nanoTime()
      val dec =
        MvtDecoder.decodeWithTiming(
          rawBytes = entity.rawBytes,
          z = entity.z,
          x = entity.x,
          y = entity.y,
          layerFilter = setOf("transportation", "transportation_name", "poi", ProtomapsSchema.ROADS_LAYER),
        )
      val tile = ProtomapsSchema.normalize(dec.tile)
      val ext = tile.layers.values.firstOrNull()?.extent ?: 4096
      val layerCounts = LinkedHashMap<String, Int>()
      val samples = mutableListOf<String>()
      for ((lName, layer) in tile.layers) {
        layerCounts[lName] = layer.features.size
        if (samples.size < 2 && lName == "transportation") {
          for (feat in layer.features) {
            val pt = feat.geometries.firstOrNull()?.firstOrNull()
            if (pt != null) {
              samples += String.format(Locale.US, "%.5f,%.5f", pt.lat, pt.lon)
              if (samples.size >= 2) break
            }
          }
        }
      }
      val labels = extractLabelsFromTiles(listOf(tile))
      val pois = extractPoisFromTile(tile)
      val graph =
        buildRoadGraphFromDecodedTiles(
          tiles = listOf(tile),
          mode = mode,
          fetchedAtMs = entity.fetchedAtMs,
          fromCache = fromCache,
          preExtractedLabels = labels,
        )
      val totalMs = ((System.nanoTime() - tStart) / 1_000_000L).coerceAtLeast(1L)
      val bounds = computeTileBounds(entity.z, entity.x, entity.y, ext)
      val isEmpty = graph.ways.isEmpty() && (tile.layers["transportation"]?.features?.isEmpty() != false)
      DecodedTileArtifact(
        tileKey = entity.tileKey,
        z = entity.z,
        x = entity.x,
        y = entity.y,
        bounds = bounds,
        graph = graph,
        labels = labels,
        pois = pois,
        fetchedAtMs = entity.fetchedAtMs,
        isEmptyDecoded = isEmpty,
        extent = ext,
        layerCounts = layerCounts,
        sampleCoords = samples,
        timing = TileDecodeTiming(entity.tileKey, dec.gunzipMs, dec.decodeMs, totalMs),
      )
    }

  fun buildRoadGraphFromEntities(
    entities: List<TileCacheEntity>,
    mode: TravelMode,
    fromCache: Boolean,
  ): RoadGraph = buildRoadGraphWithStats(entities, mode, fromCache).graph

  fun buildRoadGraphWithStats(
    entities: List<TileCacheEntity>,
    mode: TravelMode,
    fromCache: Boolean,
    clockMs: () -> Long = { System.currentTimeMillis() },
  ): DecodeBuildOutput {
    val t0 = clockMs()
    val decodedTiles = ArrayList<MvtDecoder.MvtTile>(entities.size)
    var firstError: String? = null
    var gunzipSum = 0L
    var decodeSum = 0L

    for (ent in entities) {
      runCatching {
        MvtDecoder.decodeWithTiming(
          rawBytes = ent.rawBytes,
          z = ent.z,
          x = ent.x,
          y = ent.y,
          layerFilter = setOf("transportation", "transportation_name", ProtomapsSchema.ROADS_LAYER),
        )
      }.fold(
        onSuccess = { res ->
          decodedTiles += ProtomapsSchema.normalize(res.tile)
          gunzipSum += res.gunzipMs
          decodeSum += res.decodeMs
        },
        onFailure = { err ->
          if (firstError == null) {
            firstError = "${ent.tileKey}: ${err.message ?: err::class.java.simpleName}"
          }
        },
      )
    }

    val newest = entities.maxOfOrNull { it.fetchedAtMs } ?: 0L
    val stitchStart = clockMs()
    val graph = buildRoadGraphFromDecodedTiles(decodedTiles, mode, newest, fromCache)
    val stitchDur = (clockMs() - stitchStart).coerceAtLeast(0L)

    val layerCounts = LinkedHashMap<String, Int>()
    var maxExtent = 0
    val samples = mutableListOf<String>()
    for (tile in decodedTiles) {
      for ((lName, layer) in tile.layers) {
        layerCounts[lName] = (layerCounts[lName] ?: 0) + layer.features.size
        if (layer.extent > maxExtent) maxExtent = layer.extent
        if (samples.size < 3 && lName == "transportation") {
          for (feat in layer.features) {
            val pt = feat.geometries.firstOrNull()?.firstOrNull()
            if (pt != null) {
              samples += String.format(Locale.US, "%.5f,%.5f", pt.lat, pt.lon)
              if (samples.size >= 3) break
            }
          }
        }
      }
    }
    val layersSummary =
      if (layerCounts.isEmpty()) "none"
      else layerCounts.entries.joinToString(", ") { "${it.key}:${it.value}" }
    val dur = (clockMs() - t0).coerceAtLeast(1L)
    val info =
      MvtDecodeStageInfo(
        ok = decodedTiles.isNotEmpty() && firstError == null,
        tileCount = decodedTiles.size,
        layersSummary = layersSummary,
        extent = maxExtent,
        sampleCoords = if (samples.isEmpty()) "-" else samples.joinToString(" | "),
        durationMs = dur,
        errorReason = firstError,
        timingBreakdown = "gunzip=${gunzipSum}ms dec=${decodeSum}ms stitch=${stitchDur}ms",
      )
    return DecodeBuildOutput(graph = graph, decodeInfo = info)
  }

  /**
   * Builds a stitched [RoadGraph] from live MapLibre `querySourceFeatures` (`transportation` &
   * `transportation_name`), tagging all produced ways as [GraphDataSource.MAP].
   */
  fun buildRoadGraphFromLiveFeatures(
    features: List<LiveMapVectorFeature>,
    @Suppress("UNUSED_PARAMETER") mode: TravelMode = TravelMode.DRIVING,
    fetchedAtMs: Long = System.currentTimeMillis(),
  ): RoadGraph {
    val labelFeats =
      features.filter { it.layerName == "transportation_name" }.map { f ->
        MvtDecoder.MvtFeature(
          id = 0L,
          geomType = MvtDecoder.GeomType.LINESTRING,
          tags = f.tags,
          geometries = f.geometries,
        )
      }
    val transFeats =
      features.filter { it.layerName == "transportation" }.map { f ->
        MvtDecoder.MvtFeature(
          id = 0L,
          geomType = MvtDecoder.GeomType.LINESTRING,
          tags = f.tags,
          geometries = f.geometries,
        )
      }
    val roadsFeats =
      features.filter { it.layerName == ProtomapsSchema.ROADS_LAYER }.map { f ->
        MvtDecoder.MvtFeature(id = 0L, geomType = MvtDecoder.GeomType.LINESTRING, tags = f.tags, geometries = f.geometries)
      }
    val layers = HashMap<String, MvtDecoder.MvtLayer>()
    if (roadsFeats.isNotEmpty()) {
      layers[ProtomapsSchema.ROADS_LAYER] = MvtDecoder.MvtLayer(ProtomapsSchema.ROADS_LAYER, 4096, roadsFeats)
    }
    if (labelFeats.isNotEmpty()) {
      layers["transportation_name"] = MvtDecoder.MvtLayer("transportation_name", 4096, labelFeats)
    }
    if (transFeats.isNotEmpty()) {
      layers["transportation"] = MvtDecoder.MvtLayer("transportation", 4096, transFeats)
    }
    val syntheticTile =
      ProtomapsSchema.normalize(MvtDecoder.MvtTile(z = AppConfig.TILE_GRAPH_ZOOM, x = 0, y = 0, layers = layers))
    return buildRoadGraphFromDecodedTiles(
      tiles = listOf(syntheticTile),
      mode = TravelMode.DRIVING,
      fetchedAtMs = fetchedAtMs,
      fromCache = false,
      graphSource = GraphDataSource.MAP,
      populateLoadedBounds = false,
    )
  }

  fun extractLabelsFromTiles(tiles: List<MvtDecoder.MvtTile>): List<TileNameLabelRecord> {
    val labels = mutableListOf<TileNameLabelRecord>()
    for (tile in tiles) {
      val nameLayer = tile.layers["transportation_name"] ?: continue
      for (feat in nameLayer.features) {
        val t = feat.tags
        val tagMap = LinkedHashMap<String, String>()
        for ((k, v) in t) {
          val trimmed = v.trim()
          if (trimmed.isNotEmpty() && (OsmTags.isAllowedKey(k) || k == "name_en" || k == "name_ar" || k == "int_name" || k == "name:latin" || k == "name:nonlatin")) {
            tagMap[k] = trimmed
            if (k == "name_en" && !tagMap.containsKey("name:en")) tagMap["name:en"] = trimmed
            if (k == "name_ar" && !tagMap.containsKey("name:ar")) tagMap["name:ar"] = trimmed
          }
        }
        val hasAnyNameOrRef =
          tagMap.keys.any {
            it == "name" || it == "ref" || it.startsWith("name:") || it == "name_en" || it == "name_ar" || it == "int_name"
          }
        if (!hasAnyNameOrRef) continue
        val lblClass = t["class"]?.lowercase(Locale.US)
        for (geom in feat.geometries) {
          if (geom.isNotEmpty()) {
            labels += TileNameLabelRecord(geom, lblClass, tagMap)
          }
        }
      }
    }
    return labels
  }

  fun extractPoisFromTile(tile: MvtDecoder.MvtTile): List<PoiItem> {
    val poiLayer = tile.layers["poi"] ?: return emptyList()
    val res = ArrayList<PoiItem>(poiLayer.features.size)
    var idx = 0L
    for (feat in poiLayer.features) {
      val pt = feat.geometries.firstOrNull()?.firstOrNull() ?: continue
      val t = feat.tags
      val tagMap = LinkedHashMap<String, String>()
      for ((k, v) in t) {
        val trimmed = v.trim()
        if (trimmed.isNotEmpty() && (OsmTags.isAllowedKey(k) || k == "name_en" || k == "class" || k == "subclass")) {
          tagMap[k] = trimmed
        }
      }
      val tags = OsmTags.fromMap(tagMap)
      val bName = BilingualName.fromOsmTags(tags)
      if (!bName.hasAny) continue
      val cls = t["class"]?.lowercase(Locale.US) ?: ""
      val sub = t["subclass"]?.lowercase(Locale.US) ?: ""
      val cat = mapPoiCategory(cls, sub)
      val rawId =
        if (feat.id != 0L) -((tile.x.toLong() shl 20) xor (tile.y.toLong() shl 8) xor feat.id.and(0xFFFFFL)) - 3_000_000_000L
        else -(((tile.x.toLong() * 31L + tile.y.toLong()) * 1000L + idx++) + 3_000_000_000L)
      res +=
        PoiItem(
          id = rawId,
          name = bName,
          category = cat,
          point = GeoPoint(roundTo1e6(pt.lat), GeoMath.normalizeLon(roundTo1e6(pt.lon))),
          osmTags = tagMap,
          source = GraphDataSource.TILES,
        )
    }
    return res
  }

  private fun mapPoiCategory(cls: String, sub: String): PoiCategory =
    when {
      cls == "fuel" || sub == "fuel" -> PoiCategory.FUEL
      cls == "parking" || sub == "parking" -> PoiCategory.PARKING
      cls == "hospital" || sub in setOf("hospital", "clinic", "pharmacy") -> PoiCategory.HOSPITAL
      cls == "police" || sub == "police" -> PoiCategory.POLICE
      cls in setOf("railway", "bus", "subway", "station") || sub in setOf("station", "halt", "tram_stop", "bus_station", "subway_entrance") ->
        PoiCategory.TRANSIT
      cls in setOf("restaurant", "fast_food") || sub in setOf("restaurant", "fast_food") -> PoiCategory.RESTAURANT
      cls == "cafe" || sub == "cafe" -> PoiCategory.CAFE
      cls == "shop" || sub in setOf("supermarket", "mall", "convenience", "shop") -> PoiCategory.SHOP
      cls in setOf("attraction", "monument", "museum", "place_of_worship") || sub in setOf("mosque", "church", "monument", "museum", "landmark") ->
        PoiCategory.LANDMARK
      else -> PoiCategory.OTHER
    }

  fun inspectLabelsNearWay(
    way: OsmWay,
    labels: List<TileNameLabelRecord>,
    radiusMeters: Double = 20.0,
  ): List<NearbyTileLabelDiagnostic> {
    if (labels.isEmpty() || way.points.size < 2) return emptyList()
    val tClass = way.tags.highway?.lowercase(Locale.US)
    val midWayIdx = (way.points.size / 2).coerceIn(0, way.points.lastIndex)
    val midWayPt = way.points[midWayIdx]
    val matches = ArrayList<NearbyTileLabelDiagnostic>()

    for (lbl in labels) {
      val sample = lbl.points.firstOrNull() ?: continue
      if (abs(sample.lat - midWayPt.lat) > 0.008 || abs(GeoMath.unwrapLonDelta(sample.lon - midWayPt.lon)) > 0.008) {
        continue
      }
      var bestDist = Double.MAX_VALUE
      var bestLblBearing: Double? = null
      var bestWaySnapSegIdx = 0
      for (i in lbl.points.indices) {
        val lp = lbl.points[i]
        val snap = GeoMath.snapToPolyline(lp, way.points)
        if (snap.distanceMeters < bestDist) {
          bestDist = snap.distanceMeters
          bestWaySnapSegIdx = snap.segmentIndex
          bestLblBearing =
            if (lbl.points.size >= 2) {
              val p0 = lbl.points[i.coerceAtMost(lbl.points.lastIndex - 1)]
              val p1 = lbl.points[(i + 1).coerceAtMost(lbl.points.lastIndex)]
              if (GeoMath.haversineMeters(p0, p1) > 0.5) GeoMath.bearingDeg(p0, p1) else null
            } else null
        }
      }
      if (bestDist <= radiusMeters) {
        val reason =
          when {
            !sameClassFamily(tClass, lbl.labelClass) -> "class"
            bestLblBearing != null && isPerpendicularConflict(way.points, bestWaySnapSegIdx, bestLblBearing) -> "perp"
            bestDist > TILE_NAME_RELAXED_ATTACH_MAX_METERS -> "dist>${TILE_NAME_RELAXED_ATTACH_MAX_METERS.toInt()}m"
            else -> null
          }
        matches +=
          NearbyTileLabelDiagnostic(
            name = lbl.tagMap["name"],
            nameAr = lbl.tagMap["name:ar"],
            nameEn = lbl.tagMap["name:en"] ?: lbl.tagMap["name_en"],
            ref = lbl.tagMap["ref"],
            labelClass = lbl.labelClass,
            distanceMeters = bestDist,
            rejectReason = reason,
          )
      }
    }
    return matches.sortedBy { it.distanceMeters }.take(5)
  }

  private const val TILE_NAME_RELAXED_ATTACH_MAX_METERS = 16.0

  fun auditUnnamedWaysWithLabels(
    unnamedWaysWithDist: List<Pair<OsmWay, Double>>,
    labels: List<TileNameLabelRecord>,
    radiusMeters: Double = 25.0,
  ): List<UnnamedStreetLabelAudit> {
    if (unnamedWaysWithDist.isEmpty()) return emptyList()
    val out = ArrayList<UnnamedStreetLabelAudit>(unnamedWaysWithDist.size)
    for ((way, alongDist) in unnamedWaysWithDist.take(24)) {
      val hw = way.tags.highway ?: "road"
      if (way.points.size < 2) continue
      var bestDist = Double.MAX_VALUE
      var bestLabel: TileNameLabelRecord? = null
      var bestSegIdx = 0
      var bestLblBearing: Double? = null
      val refPt = way.points[way.points.size / 2]

      for (lbl in labels) {
        val sample = lbl.points.firstOrNull() ?: continue
        if (abs(sample.lat - refPt.lat) > 0.012 || abs(GeoMath.unwrapLonDelta(sample.lon - refPt.lon)) > 0.012) {
          continue
        }
        for (i in lbl.points.indices) {
          val lp = lbl.points[i]
          val snap = GeoMath.snapToPolyline(lp, way.points)
          if (snap.distanceMeters < bestDist) {
            bestDist = snap.distanceMeters
            bestLabel = lbl
            bestSegIdx = snap.segmentIndex
            bestLblBearing =
              if (lbl.points.size >= 2) {
                val p0 = lbl.points[i.coerceAtMost(lbl.points.lastIndex - 1)]
                val p1 = lbl.points[(i + 1).coerceAtMost(lbl.points.lastIndex)]
                if (GeoMath.haversineMeters(p0, p1) > 0.5) GeoMath.bearingDeg(p0, p1) else null
              } else null
          }
        }
      }

      val entry =
        if (bestLabel == null || bestDist > radiusMeters) {
          UnnamedStreetLabelAudit(
            wayId = way.id,
            highway = hw,
            alongDistMeters = alongDist,
            nearestLabelName = bestLabel?.let { it.tagMap["name"] ?: it.tagMap["name:en"] ?: it.tagMap["name:ar"] ?: it.tagMap["ref"] },
            nearestLabelClass = bestLabel?.labelClass,
            distanceMeters = if (bestDist < Double.MAX_VALUE) bestDist else null,
            rejectReason = "no_label_within_${radiusMeters.toInt()}m",
          )
        } else {
          val lblName =
            bestLabel.tagMap["name"]
              ?: bestLabel.tagMap["name:en"]
              ?: bestLabel.tagMap["name:ar"]
              ?: bestLabel.tagMap["ref"]
          val reason =
            when {
              lblName.isNullOrBlank() -> "empty_label_tags"
              !sameClassFamily(way.tags.highway, bestLabel.labelClass) -> "class_mismatch(${way.tags.highway}!=${bestLabel.labelClass})"
              bestLblBearing != null && isPerpendicularConflict(way.points, bestSegIdx, bestLblBearing) -> "perpendicular"
              bestDist > TILE_NAME_RELAXED_ATTACH_MAX_METERS -> "dist=${bestDist.toInt()}m>${TILE_NAME_RELAXED_ATTACH_MAX_METERS.toInt()}m"
              else -> "attached_or_tag_filtered"
            }
          UnnamedStreetLabelAudit(
            wayId = way.id,
            highway = hw,
            alongDistMeters = alongDist,
            nearestLabelName = lblName,
            nearestLabelClass = bestLabel.labelClass,
            distanceMeters = bestDist,
            rejectReason = reason,
          )
        }
      out += entry
      runCatching { android.util.Log.d("TileLabelAudit", entry.toReportLine()) }
    }
    return out
  }

  /**
   * Converts decoded MVT tiles (`transportation` + `transportation_name`) into a stitched [RoadGraph].
   * Uses a 0.001° spatial hash index for label attachment within 6.0 m with directional alignment filtering.
   */
  fun buildRoadGraphFromDecodedTiles(
    tiles: List<MvtDecoder.MvtTile>,
    @Suppress("UNUSED_PARAMETER") mode: TravelMode = TravelMode.DRIVING,
    fetchedAtMs: Long,
    fromCache: Boolean,
    graphSource: GraphDataSource = GraphDataSource.TILES,
    populateLoadedBounds: Boolean = true,
    preExtractedLabels: List<TileNameLabelRecord>? = null,
  ): RoadGraph {
    val labels = preExtractedLabels ?: extractLabelsFromTiles(tiles)
    val labelIndex = NameLabelIndex.build(labels)

    data class RawSegment(
      val wayIdSeed: Long,
      val points: List<GeoPoint>,
      val tClass: String?,
      val mappedHighway: String,
      val rawTagMap: Map<String, String>,
    )
    val segments = mutableListOf<RawSegment>()
    val namespace = if (graphSource == GraphDataSource.MAP) WAY_NS_MAP else WAY_NS_TILES
    val countersByTile = HashMap<Long, Long>()

    for (tile in tiles) {
      require(tile.z in 0..MAX_TILE_ZOOM) { "Tile zoom must be <= $MAX_TILE_ZOOM (got ${tile.z})" }
      val transLayer = tile.layers["transportation"] ?: continue
      val tileKeyPacked =
        (tile.z.toLong() shl 40) or
          ((tile.x.toLong() and 0xFFFFL) shl 20) or
          (tile.y.toLong() and 0xFFFFL)
      var tileCounter = countersByTile[tileKeyPacked] ?: 0L
      var overflowedTile = tileCounter >= MAX_WAY_COUNTER

      for (feat in transLayer.features) {
        if (overflowedTile) break
        if (feat.geomType != MvtDecoder.GeomType.LINESTRING) continue
        val props = feat.tags
        val tClass = props["class"]?.lowercase(Locale.US)
        val subclass = props["subclass"]?.lowercase(Locale.US)
        val ramp = props["ramp"] == "1" || props["ramp"] == "true"
        val service = props["service"]?.lowercase(Locale.US)
        val mappedHighway = mapTileClassToHighway(tClass, subclass, service, ramp) ?: continue

        val baseMap = LinkedHashMap<String, String>()
        baseMap["highway"] = mappedHighway
        service?.let { baseMap["service"] = it }
        when (props["oneway"]) {
          "1", "true", "yes" -> baseMap["oneway"] = "yes"
          "-1" -> baseMap["oneway"] = "-1"
        }
        val brunnel = props["brunnel"]?.lowercase(Locale.US)
        if (brunnel == "bridge") baseMap["bridge"] = "yes"
        if (brunnel == "tunnel") baseMap["tunnel"] = "yes"
        props["layer"]?.takeIf { it.isNotBlank() }?.let { baseMap["layer"] = it }

        for (poly in feat.geometries) {
          if (poly.size < 2) continue
          if (tileCounter >= MAX_WAY_COUNTER) {
            overflowedTile = true
            runCatching {
              android.util.Log.w(
                "TileRoadGraphSource",
                "Tile ${tile.z}/${tile.x}/${tile.y} (ns=$namespace) exceeded $MAX_WAY_COUNTER segments; skipping further segments",
              )
            }
            break
          }
          val sanitized =
            poly.map { pt ->
              GeoPoint(
                lat = roundTo1e6(pt.lat),
                lon = GeoMath.normalizeLon(roundTo1e6(pt.lon)),
              )
            }
          val wayId = encodeWayId(namespace, tile.z, tile.x, tile.y, tileCounter++)
          segments += RawSegment(wayId, sanitized, tClass, mappedHighway, baseMap)
        }
      }
      countersByTile[tileKeyPacked] = tileCounter
    }

    val nodes = HashMap<Long, OsmNode>(segments.size * 4)
    val ways = HashMap<Long, OsmWay>(segments.size)
    val nodeToWays = HashMap<Long, MutableList<Long>>(segments.size * 4)

    for (seg in segments) {
      val attached = findNearestLabelIndexed(seg.points, seg.mappedHighway, seg.tClass, labelIndex)
      val mergedTags =
        if (attached != null) {
          val combined = LinkedHashMap<String, String>(seg.rawTagMap.size + attached.tagMap.size)
          combined.putAll(attached.tagMap)
          combined.putAll(seg.rawTagMap)
          combined.remove("destination")
          combined.remove("destination:ref")
          OsmTags.fromMap(combined)
        } else {
          OsmTags.fromMap(seg.rawTagMap)
        }

      val ndIds = ArrayList<Long>(seg.points.size)
      val cleanPts = ArrayList<GeoPoint>(seg.points.size)
      for (pt in seg.points) {
        val nid = quantizedNodeId1e6(pt.lat, pt.lon)
        if (ndIds.lastOrNull() == nid) continue
        if (!nodes.containsKey(nid)) {
          nodes[nid] = OsmNode(id = nid, point = pt)
        }
        ndIds += nid
        cleanPts += pt
      }
      if (cleanPts.size < 2) continue

      val way =
        OsmWay(
          id = seg.wayIdSeed,
          nodeIds = ndIds,
          points = cleanPts,
          tags = mergedTags,
          source = graphSource,
        )
      ways[way.id] = way
      for (nid in ndIds.distinct()) {
        val list = nodeToWays.getOrPut(nid) { ArrayList(3) }
        if (way.id !in list) list.add(way.id)
      }
    }

    val loadedTiles =
      if (!populateLoadedBounds) {
        emptyList()
      } else {
        tiles.map { tile ->
          val ext = tile.layers.values.firstOrNull()?.extent ?: 4096
          computeTileBounds(tile.z, tile.x, tile.y, ext)
        }
      }

    val planarizeStats =
      TileEndpointPlanarizer.planarize(
        nodes = nodes,
        ways = ways,
        nodeToWays = nodeToWays,
        loadedTiles = loadedTiles,
      )

    val stitchStats =
      if (loadedTiles.isNotEmpty()) {
        stitchCrossTileBordersAndComputeStats(
          nodes = nodes,
          ways = ways,
          nodeToWays = nodeToWays,
          loadedTiles = loadedTiles,
        )
      } else {
        BorderStitchStats()
      }

    return RoadGraph(
      nodes = nodes,
      ways = ways,
      nodeToWays = nodeToWays,
      fetchedAtMs = fetchedAtMs,
      fromCache = fromCache,
      source = graphSource,
      loadedTiles = loadedTiles,
      borderStitchStats = stitchStats,
      planarizeStats = planarizeStats,
      hasBeenPlanarized = true,
    )
  }

  private fun findNearestLabelIndexed(
    wayPoints: List<GeoPoint>,
    mappedHighway: String,
    transportClass: String?,
    labelIndex: NameLabelIndex,
  ): TileNameLabelRecord? {
    if (wayPoints.size < 2) return null
    var wMinLat = 90.0
    var wMaxLat = -90.0
    var wMinLon = 180.0
    var wMaxLon = -180.0
    for (p in wayPoints) {
      if (p.lat < wMinLat) wMinLat = p.lat
      if (p.lat > wMaxLat) wMaxLat = p.lat
      if (p.lon < wMinLon) wMinLon = p.lon
      if (p.lon > wMaxLon) wMaxLon = p.lon
    }
    val candIndices = labelIndex.queryCandidateIndices(wMinLat, wMaxLat, wMinLon, wMaxLon)
    if (candIndices.isEmpty()) return null

    val maxTightM = AppConfig.TILE_NAME_ATTACH_MAX_METERS
    val maxRelaxedM = TILE_NAME_RELAXED_ATTACH_MAX_METERS
    val bboxMarginLat = (maxRelaxedM + 6.0) / 111_320.0
    val cosLat = cos(Math.toRadians((wMinLat + wMaxLat) * 0.5)).coerceAtLeast(0.15)
    val bboxMarginLon = (maxRelaxedM + 6.0) / (111_320.0 * cosLat)

    var bestTightLabel: TileNameLabelRecord? = null
    var bestTightDist = maxTightM + 0.001
    var bestRelaxedLabel: TileNameLabelRecord? = null
    var bestRelaxedDist = maxRelaxedM + 0.001

    for (idx in candIndices) {
      val lbl = labelIndex.labelAt(idx)
      if (!sameClassFamily(mappedHighway, lbl.labelClass) && !sameClassFamily(transportClass, lbl.labelClass)) {
        continue
      }
      val samples = labelIndex.denseSamplesAt(idx)
      for ((sp, lblBrng) in samples) {
        if (sp.lat < wMinLat - bboxMarginLat || sp.lat > wMaxLat + bboxMarginLat ||
          sp.lon < wMinLon - bboxMarginLon || sp.lon > wMaxLon + bboxMarginLon
        ) {
          continue
        }
        val snap = GeoMath.snapToPolyline(sp, wayPoints)
        if (snap.distanceMeters <= maxTightM && snap.distanceMeters < bestTightDist) {
          if (lblBrng == null || !isPerpendicularConflict(wayPoints, snap.segmentIndex, lblBrng)) {
            bestTightDist = snap.distanceMeters
            bestTightLabel = lbl
          }
        } else if (snap.distanceMeters <= maxRelaxedM && snap.distanceMeters < bestRelaxedDist) {
          if (lblBrng == null || !isPerpendicularConflict(wayPoints, snap.segmentIndex, lblBrng)) {
            bestRelaxedDist = snap.distanceMeters
            bestRelaxedLabel = lbl
          }
        }
      }
    }
    return bestTightLabel ?: bestRelaxedLabel
  }

  private fun isPerpendicularConflict(
    wayPoints: List<GeoPoint>,
    segIdx: Int,
    labelBearingDeg: Double,
  ): Boolean {
    if (wayPoints.size < 2) return false
    val i = segIdx.coerceIn(0, wayPoints.lastIndex - 1)
    val a = wayPoints[i]
    val b = wayPoints[i + 1]
    if (GeoMath.haversineMeters(a, b) < 0.5) return false
    val wayBearing = GeoMath.bearingDeg(a, b)
    val diff = GeoMath.absAngleDiff(wayBearing, labelBearingDeg)
    return diff > 45.0 && diff < 135.0
  }

  internal fun sameClassFamily(transportClass: String?, labelClass: String?): Boolean {
    if (transportClass == null || labelClass == null) return true
    val tc = transportClass.removeSuffix("_link")
    val lc = labelClass.removeSuffix("_link")
    if (tc == lc) return true
    return classFamily(tc) == classFamily(lc)
  }

  internal fun classFamily(cls: String): String =
    when (cls) {
      "motorway", "trunk" -> "express"
      "primary", "secondary", "tertiary" -> "arterial"
      "minor", "residential", "unclassified", "living_street", "service", "track" -> "local"
      "path", "footway", "pedestrian", "steps", "cycleway" -> "nonmotorized"
      else -> cls
    }

  private fun mapTileClassToHighway(
    tClass: String?,
    subclass: String?,
    service: String?,
    ramp: Boolean,
  ): String? {
    val base = tClass ?: subclass ?: return null
    if (base == "ferry" || base == "rail" || base == "transit" || base == "aerialway") return null
    if (ramp) {
      return when (base.removeSuffix("_link")) {
        "motorway" -> "motorway_link"
        "trunk" -> "trunk_link"
        "primary" -> "primary_link"
        "secondary" -> "secondary_link"
        "tertiary" -> "tertiary_link"
        else -> "secondary_link"
      }
    }
    return when (base) {
      "minor" -> subclass ?: "residential"
      "path" -> subclass ?: "path"
      "service" -> "service"
      else -> base
    }
  }
}
