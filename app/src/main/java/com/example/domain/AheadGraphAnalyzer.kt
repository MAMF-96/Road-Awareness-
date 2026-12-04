package com.example.domain

import com.example.config.AppConfig
import com.example.data.model.AheadAnalysisResult
import com.example.data.model.parseLanesFor
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.AnalysisHealthInfo
import com.example.data.model.BandRelationCounts
import com.example.data.model.BandRoadDiagnostic
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.DividedRoadInfo
import com.example.data.model.EmptyCorridorReason
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LandmarkAheadItem
import com.example.data.model.LocalPoint
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.PassByRelation
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TileNameLabelRecord
import com.example.data.model.TracedPathSegment
import com.example.data.model.TravelMode
import com.example.data.model.UnnamedStreetLabelAudit
import com.example.data.remote.TileRoadGraphSource
import com.example.data.repository.RoadGraphRepository
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

object AheadGraphAnalyzer {
  private val WALKING_PATH_HIGHWAYS = setOf("footway", "path", "pedestrian", "steps")
  private val NON_DRIVING_HIGHWAYS =
    setOf("footway", "path", "pedestrian", "steps", "cycleway", "corridor", "raceway", "bus_guideway")
  private val NON_WALKING_HIGHWAYS = setOf("motorway", "motorway_link", "raceway", "bus_guideway")
  private val IGNORED_DRIVING_SERVICES = setOf("driveway", "parking_aisle", "drive-through")
  private val LINK_HIGHWAYS =
    setOf("motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link")
  private val BARRIER_BLOCKING_TYPES = setOf("gate", "lift_gate", "bollard")
  private val CHECKPOINT_BARRIER_TYPES = setOf("border_control", "checkpoint")
  private const val BUMP_CLUSTER_M = 25.0
  private val SPEED_BUMP_VALUES = setOf("bump", "hump", "table", "cushion", "yes", "dip", "rumble_strip", "speed_bump", "speed_hump")
  private val ONEWAY_VALUES = setOf("yes", "-1")

  private const val DRIVING_COMPOSITE_CORRIDOR_M = 800.0
  private const val WALKING_COMPOSITE_CORRIDOR_M = 250.0
  private const val MAX_COMPOSITE_CACHE_ENTRIES = 12

  private data class CompositeCacheKey(
    val cellGroup: String,
    /** ~10 m bucket of the snapped position: distances are measured from it, so a hit must not reuse old ones. */
    val positionBucket: Long,
    val fetchedAtMs: Long,
    val wayCount: Int,
    val nodeCount: Int,
    val source: GraphDataSource,
    val matchedWayId: Long,
    val segmentIndex: Int,
    val forwardAlongWay: Boolean,
    val mode: TravelMode,
    val lookaheadBucket: Int,
    val loadedTileCount: Int,
    val loadedTilesHash: Int,
    val taggedNodesHash: Int,
    val waysSignatureHash: Int,
    val showMinorJunctions: Boolean,
    val landmarksEnabled: Boolean,
    val poisHash: Int,
    val hasBeenPlanarized: Boolean,
    val tileLabelsSize: Int = 0,
    /** Snapshot version; when set it replaces the whole-graph hashes (they are then 0). */
    val graphVersion: Long? = null,
  )

  private data class CycleCacheKey(
    val fetchedAtMs: Long,
    val wayCount: Int,
    val nodeCount: Int,
    val source: GraphDataSource,
    val waysSignatureHash: Int,
    val hasBeenPlanarized: Boolean,
  )

  private val compositeCacheLock = Any()
  private val compositeAnalysisCache =
    object : LinkedHashMap<CompositeCacheKey, AheadAnalysisResult>(MAX_COMPOSITE_CACHE_ENTRIES, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CompositeCacheKey, AheadAnalysisResult>?): Boolean =
        size > MAX_COMPOSITE_CACHE_ENTRIES
    }
  private val roundaboutCycleCache =
    object : LinkedHashMap<CycleCacheKey, RoundaboutCycleInfo>(2, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CycleCacheKey, RoundaboutCycleInfo>?): Boolean =
        size > 2
    }

  fun clearCompositeCache() {
    synchronized(compositeCacheLock) {
      compositeAnalysisCache.clear()
      roundaboutCycleCache.clear()
    }
  }

  private fun computeTaggedNodesHash(graph: RoadGraph): Int {
    var h = graph.nodes.size
    if (graph.nodes.size > 8_000) {
      // Fast sample + key-tag check on large graphs to keep Chunk 1 sub-200ms
      var idx = 0
      for (node in graph.nodes.values) {
        if ((idx++ and 7) == 0 && node.tags.hasAnyTag()) {
          h = 31 * h + node.id.hashCode()
          h = 31 * h + (node.tags.highway?.hashCode() ?: 0)
          h = 31 * h + (node.tags.barrier?.hashCode() ?: 0)
        }
      }
      return h
    }
    for (node in graph.nodes.values) {
      if (node.tags.hasAnyTag()) {
        h = 31 * h + node.id.hashCode()
        h = 31 * h + node.tags.hashCode()
      }
    }
    return h
  }

  private fun computeWaysSignatureHash(graph: RoadGraph): Int {
    var h = graph.ways.size
    val large = graph.ways.size > 4_000
    var idx = 0
    for (way in graph.ways.values) {
      if (large && (idx++ and 3) != 0) continue
      h = 31 * h + way.id.hashCode()
      h = 31 * h + way.nodeIds.size
      h = 31 * h + (way.tags.highway?.hashCode() ?: 0)
      h = 31 * h + (way.tags.oneway?.hashCode() ?: 0)
    }
    return h
  }

  private fun buildCellGroupKey(graph: RoadGraph, origin: GeoPoint): String {
    val cellDeg = AppConfig.CACHE_CELL_SIZE_DEG
    val originLat = floor(origin.lat / cellDeg).toInt()
    val originLon = floor(origin.lon / cellDeg).toInt()
    if (graph.ways.size > 4_000) {
      return "${originLat}_${originLon}:${graph.loadedTiles.size}"
    }
    val cells = sortedSetOf("${originLat}_${originLon}")
    for (way in graph.ways.values) {
      val pt = way.points.firstOrNull() ?: continue
      val cLat = floor(pt.lat / cellDeg).toInt()
      val cLon = floor(pt.lon / cellDeg).toInt()
      if (abs(cLat - originLat) <= 2 && abs(cLon - originLon) <= 2) {
        cells += "${cLat}_${cLon}"
      }
    }
    return cells.joinToString(",")
  }

  /**
   * Prefilter for full-graph scans: ways that may have a segment inside the lat/lon box grown by [marginMeters],
   * in graph.ways iteration order so tie-breaks match a full scan. Callers keep all their own checks.
   * Without a usable index (or near poles / across the antimeridian) it returns every way.
   */
  private fun waysInBox(
    graph: RoadGraph,
    spatialIndex: SpatialGraphIndex?,
    minLat: Double,
    maxLat: Double,
    minLon: Double,
    maxLon: Double,
    marginMeters: Double,
  ): Collection<OsmWay> {
    if (spatialIndex == null || spatialIndex.graph !== graph || maxLon - minLon > 1.0 || maxLat - minLat > 1.0 ||
      abs(minLat) > 80.0 || abs(maxLat) > 80.0
    ) {
      return graph.ways.values
    }
    val center = GeoPoint((minLat + maxLat) / 2.0, (minLon + maxLon) / 2.0)
    val halfLatM = (maxLat - minLat) / 2.0 * 111_320.0
    val halfLonM = (maxLon - minLon) / 2.0 * 111_320.0 * cos(Math.toRadians(center.lat))
    val ordinal = spatialIndex.wayOrdinal
    return spatialIndex.queryWaysAround(center, max(halfLatM, halfLonM) + marginMeters)
      .sortedBy { ordinal[it.id] ?: Int.MAX_VALUE }
  }

  private fun waysInBox(graph: RoadGraph, spatialIndex: SpatialGraphIndex?, pts: List<GeoPoint>, marginMeters: Double): Collection<OsmWay> {
    if (pts.isEmpty()) return graph.ways.values
    var minLat = 90.0
    var maxLat = -90.0
    var minLon = 180.0
    var maxLon = -180.0
    for (p in pts) {
      if (p.lat < minLat) minLat = p.lat
      if (p.lat > maxLat) maxLat = p.lat
      if (p.lon < minLon) minLon = p.lon
      if (p.lon > maxLon) maxLon = p.lon
    }
    return waysInBox(graph, spatialIndex, minLat, maxLat, minLon, maxLon, marginMeters)
  }

  /** Fixed analysis horizon (about 3 km driving), never tied to speed. */
  fun computeLookaheadMeters(
    mode: TravelMode,
    configuredHorizonMeters: Double = AppConfig.DRIVING_DEFAULT_HORIZON_M,
  ): Double =
    if (mode == TravelMode.WALKING) AppConfig.WALKING_LOOKAHEAD_M else configuredHorizonMeters

  fun effectiveLayer(tags: OsmTags): Int {
    tags.layer?.trim()?.toIntOrNull()?.let { return it }
    if (tags.bridge != null && tags.bridge != "no") return 1
    if (tags.tunnel != null && tags.tunnel != "no") return -1
    return 0
  }

  private data class TracedSegment(
    val p1: GeoPoint,
    val p2: GeoPoint,
    val nodeId1: Long?,
    val nodeId2: Long?,
    val cumDistAtP1: Double,
    val segLenMeters: Double,
    val bearingDeg: Double,
    val way: OsmWay,
    val idx1: Int,
    val forward: Boolean,
    val forkReason: String = "",
  )

  private data class ClassificationOutcome(
    val type: FeatureType,
    val ruleId: String,
    val confidence: Double,
    val roundaboutCycleId: Int? = null,
    val forcedBlockedBranch: Boolean = false,
  )

  fun analyzeAhead(
    graph: RoadGraph,
    matched: RoadCandidate,
    mode: TravelMode,
    speedMps: Double,
  ): List<RoadFeature> = analyzeAheadDetailed(graph, matched, mode, speedMps).features

  private data class StartResolution(
    val candidate: RoadCandidate,
    val originalMatchedId: Long,
    val originalMatchedInGraph: Boolean,
    val resolvedFromAliasWayId: Long?,
    val fallbackNearestWayId: Long?,
    val duplicateMatchedIds: List<String>,
  )

  private fun resolveStartCandidate(
    graph: RoadGraph,
    matched: RoadCandidate,
    mode: TravelMode,
    spatialIndex: SpatialGraphIndex? = null,
  ): StartResolution {
    val origId = matched.way.id
    val inGraphDirect = graph.ways[origId]
    var aliasId: Long? = null
    var fallbackId: Long? = null

    val resolvedWayCand: RoadCandidate =
      when {
        inGraphDirect != null -> {
          val clampedIdx = matched.segmentIndex.coerceIn(0, (inGraphDirect.points.size - 2).coerceAtLeast(0))
          matched.copy(way = inGraphDirect, segmentIndex = clampedIdx)
        }
        else -> {
          val aliasedWay = graph.wayAliases[origId]?.let { graph.ways[it] }
          if (aliasedWay != null && aliasedWay.points.size >= 2) {
            aliasId = aliasedWay.id
            projectCandidateOntoWay(matched, aliasedWay)
          } else {
            val fam = RoadGraphRepository.highwayClassFamily(matched.way.tags.highway)
            val fallbackWay =
              findNearestFallbackWay(graph, matched.snappedPoint, fam, maxDistMeters = 10.0, requireSameFamily = true, mode = mode, spatialIndex = spatialIndex)
                ?: findNearestFallbackWay(graph, matched.snappedPoint, fam, maxDistMeters = 30.0, requireSameFamily = false, mode = mode, spatialIndex = spatialIndex)
            if (fallbackWay != null && fallbackWay.points.size >= 2) {
              fallbackId = fallbackWay.id
              projectCandidateOntoWay(matched, fallbackWay)
            } else {
              matched
            }
          }
        }
      }

    val dupDescriptions = LinkedHashSet<String>()
    graph.duplicateGroupsByKeptId[resolvedWayCand.way.id]?.let { dupDescriptions.addAll(it) }
    graph.duplicateGroupsByKeptId[origId]?.let { dupDescriptions.addAll(it) }
    for ((aliasKey, keptVal) in graph.wayAliases) {
      if (keptVal == resolvedWayCand.way.id || keptVal == origId) {
        dupDescriptions += "$aliasKey(alias)"
      }
    }
    if (resolvedWayCand.way.points.size >= 2) {
      val pt = resolvedWayCand.snappedPoint
      val degLatPad = 0.0020
      val degLonPad = 0.0025
      // nearBox needs an endpoint within 0.008 deg (~891 m) or a snap within 12 m: 950 m covers both.
      for (cand in waysInBox(graph, spatialIndex, pt.lat, pt.lat, pt.lon, pt.lon, marginMeters = 950.0)) {
        if (cand.id == resolvedWayCand.way.id || cand.points.size < 2) continue
        var cMinLat = 90.0
        var cMaxLat = -90.0
        var cMinLon = 180.0
        var cMaxLon = -180.0
        for (p in cand.points) {
          if (p.lat < cMinLat) cMinLat = p.lat
          if (p.lat > cMaxLat) cMaxLat = p.lat
          if (p.lon < cMinLon) cMinLon = p.lon
          if (p.lon > cMaxLon) cMaxLon = p.lon
        }
        if (pt.lat < cMinLat - degLatPad || pt.lat > cMaxLat + degLatPad ||
          pt.lon < cMinLon - degLonPad || pt.lon > cMaxLon + degLonPad
        ) {
          continue
        }
        val p0 = cand.points.first()
        val pLast = cand.points.last()
        val nearBox =
          (abs(p0.lat - pt.lat) <= 0.008 && abs(p0.lon - pt.lon) <= 0.008) ||
            (abs(pLast.lat - pt.lat) <= 0.008 && abs(pLast.lon - pt.lon) <= 0.008) ||
            GeoMath.snapToPolyline(pt, cand.points).distanceMeters <= 12.0
        if (nearBox && RoadGraphRepository.areWaysDuplicatePhysicalRoad(resolvedWayCand.way, cand)) {
          dupDescriptions += "${cand.id}(${cand.source.name.lowercase()})"
        }
      }
    }

    return StartResolution(
      candidate = resolvedWayCand,
      originalMatchedId = origId,
      originalMatchedInGraph = inGraphDirect != null,
      resolvedFromAliasWayId = aliasId,
      fallbackNearestWayId = fallbackId,
      duplicateMatchedIds = dupDescriptions.toList(),
    )
  }

  private fun projectCandidateOntoWay(orig: RoadCandidate, targetWay: OsmWay): RoadCandidate {
    val snap = GeoMath.snapToPolyline(orig.snappedPoint, targetWay.points)
    val origPts = orig.way.points
    val origIdx = orig.segmentIndex.coerceIn(0, (origPts.size - 2).coerceAtLeast(0))
    val origBearing =
      if (origPts.size >= 2) {
        val b = GeoMath.bearingDeg(origPts[origIdx], origPts[origIdx + 1])
        if (orig.forwardAlongWay) b else (b + 180.0) % 360.0
      } else {
        0.0
      }
    val fwd = GeoMath.absAngleDiff(snap.segmentBearingDeg, origBearing) <= 90.0
    return RoadCandidate(
      way = targetWay,
      name = BilingualName.fromOsmTags(targetWay.tags).takeIf { it.hasAny } ?: orig.name,
      confidence = orig.confidence,
      lateralOffsetMeters = snap.distanceMeters,
      bearingDiffDeg = min(orig.bearingDiffDeg, GeoMath.absAngleDiff(snap.segmentBearingDeg, origBearing)),
      snappedPoint = snap.snappedPoint,
      segmentIndex = snap.segmentIndex.coerceIn(0, (targetWay.points.size - 2).coerceAtLeast(0)),
      forwardAlongWay = fwd,
    )
  }

  private fun findNearestFallbackWay(
    graph: RoadGraph,
    point: GeoPoint,
    targetFamily: String,
    maxDistMeters: Double,
    requireSameFamily: Boolean,
    mode: TravelMode,
    spatialIndex: SpatialGraphIndex? = null,
  ): OsmWay? {
    val degPad = (maxDistMeters / 111_000.0) + 0.002
    var bestWay: OsmWay? = null
    var bestDist = maxDistMeters
    for (way in waysInBox(graph, spatialIndex, point.lat, point.lat, point.lon, point.lon, marginMeters = maxDistMeters * 1.2 + 10.0)) {
      if (way.points.size < 2) continue
      if (!isRelevantForMode(way, mode) && !isRoadWorksWay(way)) continue
      if (requireSameFamily && RoadGraphRepository.highwayClassFamily(way.tags.highway) != targetFamily) continue
      var minLat = 90.0
      var maxLat = -90.0
      var minLon = 180.0
      var maxLon = -180.0
      for (p in way.points) {
        if (p.lat < minLat) minLat = p.lat
        if (p.lat > maxLat) maxLat = p.lat
        if (p.lon < minLon) minLon = p.lon
        if (p.lon > maxLon) maxLon = p.lon
      }
      if (point.lat < minLat - degPad || point.lat > maxLat + degPad ||
        point.lon < minLon - degPad || point.lon > maxLon + degPad
      ) {
        continue
      }
      val d = GeoMath.snapToPolyline(point, way.points).distanceMeters
      if (d <= bestDist) {
        bestDist = d
        bestWay = way
      }
    }
    return bestWay
  }

  fun analyzeAheadDetailed(
    graph: RoadGraph,
    matched: RoadCandidate,
    mode: TravelMode,
    speedMps: Double,
    configuredHorizonMeters: Double = AppConfig.DRIVING_DEFAULT_HORIZON_M,
    showMinorJunctions: Boolean = true,
    pois: List<PoiItem> = emptyList(),
    landmarksEnabled: Boolean = true,
    budgetMs: Long = 150L,
    shouldAbort: () -> Boolean = { false },
    tileLabels: List<TileNameLabelRecord> = emptyList(),
    /** Optional index over [graph]; used only when built from this same graph instance. Same results, local scans. */
    spatialIndex: SpatialGraphIndex? = null,
    /** Optional snapshot version of [graph]; when set it stands in for whole-graph hashes in the cache key. */
    graphVersion: Long? = null,
    onChunkPublished: ((AheadAnalysisResult) -> Unit)? = null,
  ): AheadAnalysisResult {
    val startNs = System.nanoTime()
    val hardSafetyDeadlineNs = startNs + 600_000_000L
    val isReducedHorizon = graph.ways.size > 8_000
    val rawLookahead = computeLookaheadMeters(mode, configuredHorizonMeters)
    val maxLookahead = if (isReducedHorizon) min(rawLookahead, 3_000.0) else rawLookahead
    val compositeCorridorMeters =
      if (mode == TravelMode.DRIVING) DRIVING_COMPOSITE_CORRIDOR_M else WALKING_COMPOSITE_CORRIDOR_M

    val resolveStartNs = System.nanoTime()
    val resolution = resolveStartCandidate(graph, matched, mode, spatialIndex)
    val resolvedMatched = resolution.candidate
    val resolveMs = (System.nanoTime() - resolveStartNs) / 1_000_000L

    val cacheKey =
      CompositeCacheKey(
        cellGroup =
          if (graphVersion != null) {
            "${floor(resolvedMatched.snappedPoint.lat / AppConfig.CACHE_CELL_SIZE_DEG).toInt()}_" +
              "${floor(resolvedMatched.snappedPoint.lon / AppConfig.CACHE_CELL_SIZE_DEG).toInt()}"
          } else {
            buildCellGroupKey(graph, resolvedMatched.snappedPoint)
          },
        positionBucket =
          (resolvedMatched.snappedPoint.lat * 1e4).roundToLong() * 4_000_000L + (resolvedMatched.snappedPoint.lon * 1e4).roundToLong(),
        fetchedAtMs = graph.fetchedAtMs,
        wayCount = graph.ways.size,
        nodeCount = graph.nodes.size,
        source = graph.source,
        matchedWayId = resolvedMatched.way.id,
        segmentIndex = resolvedMatched.segmentIndex,
        forwardAlongWay = resolvedMatched.forwardAlongWay,
        mode = mode,
        lookaheadBucket = (maxLookahead / 50.0).toInt(),
        loadedTileCount = graph.loadedTiles.size,
        loadedTilesHash = graph.loadedTiles.hashCode(),
        taggedNodesHash = if (graphVersion != null) 0 else computeTaggedNodesHash(graph),
        waysSignatureHash = if (graphVersion != null) 0 else computeWaysSignatureHash(graph),
        showMinorJunctions = showMinorJunctions,
        landmarksEnabled = landmarksEnabled,
        poisHash = pois.size * 31 + pois.firstOrNull()?.id.hashCode(),
        hasBeenPlanarized = graph.hasBeenPlanarized,
        tileLabelsSize = tileLabels.size,
        graphVersion = graphVersion,
      )
    synchronized(compositeCacheLock) {
      compositeAnalysisCache[cacheKey]?.let { cached ->
        val h = cached.analysisHealth
        val sameResolution =
          h.matchedWayId == resolution.originalMatchedId &&
            h.matchedWayInGraph == resolution.originalMatchedInGraph &&
            h.resolvedFromAliasWayId == resolution.resolvedFromAliasWayId &&
            h.fallbackNearestWayId == resolution.fallbackNearestWayId &&
            h.duplicateMatchedIds == resolution.duplicateMatchedIds
        val out =
          if (sameResolution) {
            cached
          } else {
            cached.copy(
              analysisHealth =
                h.copy(
                  matchedWayId = resolution.originalMatchedId,
                  matchedWayInGraph = resolution.originalMatchedInGraph,
                  resolvedFromAliasWayId = resolution.resolvedFromAliasWayId,
                  fallbackNearestWayId = resolution.fallbackNearestWayId,
                  duplicateMatchedIds = resolution.duplicateMatchedIds,
                ),
            )
          }
        onChunkPublished?.invoke(out)
        return out
      }
    }

    val traceLimit = min(maxOf(maxLookahead, compositeCorridorMeters), if (isReducedHorizon) 3_000.0 else Double.MAX_VALUE)
    val features = mutableListOf<RoadFeature>()
    val visitedWayIds = mutableSetOf<Long>()
    val visitedJunctionNodes = mutableSetOf<Long>()
    val visitedPointNodes = mutableSetOf<Long>()
    val visitedRoundaboutCycles = mutableSetOf<Int>()
    val tracedSegments = mutableListOf<TracedSegment>()
    val loadingAheadTileKeys = LinkedHashSet<String>()
    var isPartialBudgetResult = false
    val stepTimings = LinkedHashMap<String, Long>()
    stepTimings["resolve"] = resolveMs
    var budgetHitStep: String? = null

    val cycleStartNs = System.nanoTime()
    val cycleBudgetNs =
      when {
        graph.ways.size > 4_000 -> 12_000_000L
        else -> 80_000_000L
      }
    val roundaboutInfo =
      detectGeometricCyclesLocal(
        graph = graph,
        center = resolvedMatched.snappedPoint,
        maxRadiusMeters = min(maxLookahead, if (isReducedHorizon) 650.0 else 900.0),
        deadlineNs = min(startNs + cycleBudgetNs, hardSafetyDeadlineNs),
        spatialIndex = spatialIndex,
      )
    stepTimings["cycles"] = (System.nanoTime() - cycleStartNs) / 1_000_000L

    var currentWay = resolvedMatched.way
    var forward = resolvedMatched.forwardAlongWay
    var startNodeIndex = if (forward) resolvedMatched.segmentIndex + 1 else resolvedMatched.segmentIndex
    var prevPoint = resolvedMatched.snappedPoint
    var prevNodeId: Long? = null
    var prevIdx = resolvedMatched.segmentIndex
    var accumulatedDist = 0.0
    var stepGuard = 0
    var currentForkReason = "matched_start"
    var horizonStoppedAtUnloadedBorder = false
    var renamedSinceStart = false

    // If the user is already matched onto a highway=construction or access=no way, surface ROAD_WORKS immediately
    if (isRoadWorksWay(currentWay) && currentWay.points.size >= 2) {
      val aheadPts = sliceWorldPath(currentWay, startNodeIndex.coerceIn(0, currentWay.points.lastIndex), forward, takeBack = false, maxMeters = 60.0)
      val bearing =
        if (aheadPts.size >= 2) GeoMath.bearingDeg(aheadPts[0], aheadPts[1])
        else GeoMath.bearingDeg(
          currentWay.points[resolvedMatched.segmentIndex],
          currentWay.points[(resolvedMatched.segmentIndex + 1).coerceAtMost(currentWay.points.lastIndex)],
        )
      val blockedBranch =
        RoadBranch(
          badgeId = "1A",
          wayId = currentWay.id,
          name = BilingualName.fromOsmTags(currentWay.tags),
          leadsTo = BilingualName.destinationFromOsmTags(currentWay.tags),
          distanceMeters = 0.0,
          status = BranchStatus.BLOCKED,
          relativeDirection = RelativeDirection.AHEAD,
          bearingDeltaDeg = 0.0,
          worldPoints = aheadPts,
          localPoints = aheadPts.map { GeoMath.projectToHeadingFrame(resolvedMatched.snappedPoint, bearing, it) },
          osmTags = currentWay.tags,
        )
      features +=
        RoadFeature(
          index = 1,
          type = FeatureType.ROAD_WORKS,
          distanceMeters = 0.0,
          anchor = resolvedMatched.snappedPoint,
          anchorNodeId = currentWay.nodeIds.getOrNull(resolvedMatched.segmentIndex),
          incomingLocalPoints = emptyList(),
          incomingWorldPoints = emptyList(),
          outgoingMainLocalPoints = blockedBranch.localPoints,
          outgoingMainWorldPoints = aheadPts,
          branches = listOf(blockedBranch),
          osmTags = currentWay.tags,
          source = currentWay.source,
          ruleId = if (currentWay.tags.highway?.lowercase() == "construction") "osm_highway_construction" else "osm_access_no",
          confidence = 0.97,
        )
    }

    var traceExhausted = false
    val canTraceStart =
      (resolution.originalMatchedInGraph || resolution.resolvedFromAliasWayId != null || resolution.fallbackNearestWayId != null || graph.ways.containsKey(currentWay.id)) &&
        currentWay.points.size >= 2

    fun traceUpTo(
      limitMeters: Double,
      stageDeadlineNs: Long,
      allowFirstSegmentGrace: Boolean,
    ) {
      if (!canTraceStart || traceExhausted) return
      while (accumulatedDist < limitMeters && stepGuard++ < 320) {
        val nowNs = System.nanoTime()
        if (shouldAbort()) {
          isPartialBudgetResult = true
          if (budgetHitStep == null) budgetHitStep = "trace_aborted"
          break
        }
        val exceededStage = nowNs > stageDeadlineNs
        if (exceededStage && (!allowFirstSegmentGrace || tracedSegments.isNotEmpty() || nowNs > hardSafetyDeadlineNs)) {
          isPartialBudgetResult = true
          if (budgetHitStep == null) {
            budgetHitStep = if (nowNs > hardSafetyDeadlineNs) "chunk1_safety_600ms" else "trace_budget"
          }
          break
        }
        visitedWayIds += currentWay.id
        val indices =
          if (forward) {
            if (startNodeIndex <= currentWay.points.lastIndex) (startNodeIndex until currentWay.points.size).toList()
            else emptyList()
          } else {
            if (startNodeIndex >= 0) (startNodeIndex downTo 0).toList()
            else emptyList()
          }

        var lastTraversedNodeId: Long? =
          if (indices.isEmpty()) {
            currentWay.nodeIds.getOrNull(prevIdx.coerceIn(0, currentWay.nodeIds.lastIndex))
          } else {
            null
          }
        var lastIncomingBearing =
          if (indices.isNotEmpty()) {
            val firstPt = currentWay.points[indices.first()]
            if (GeoMath.haversineMeters(prevPoint, firstPt) > 1.0) {
              GeoMath.bearingDeg(prevPoint, firstPt)
            } else {
              val pIdx = if (forward) (indices.first() - 1).coerceAtLeast(0) else (indices.first() + 1).coerceAtMost(currentWay.points.lastIndex)
              GeoMath.bearingDeg(currentWay.points[pIdx], currentWay.points[indices.first()])
            }
          } else if (currentWay.points.size >= 2) {
            val i0 = resolvedMatched.segmentIndex.coerceIn(0, currentWay.points.lastIndex - 1)
            val b = GeoMath.bearingDeg(currentWay.points[i0], currentWay.points[i0 + 1])
            if (forward) b else (b + 180.0) % 360.0
          } else {
            0.0
          }

        for (posInList in indices.indices) {
          val idx = indices[posInList]
          val pt = currentWay.points[idx]
          val segStartDist = accumulatedDist
          val segDist = GeoMath.haversineMeters(prevPoint, pt)
          accumulatedDist += segDist
          if (segDist > 1.0) {
            lastIncomingBearing = GeoMath.bearingDeg(prevPoint, pt)
          }
          val nodeId = currentWay.nodeIds.getOrNull(idx)
          if (segDist > 0.25) {
            tracedSegments +=
              TracedSegment(
                p1 = prevPoint,
                p2 = pt,
                nodeId1 = prevNodeId,
                nodeId2 = nodeId,
                cumDistAtP1 = segStartDist,
                segLenMeters = segDist,
                bearingDeg = lastIncomingBearing,
                way = currentWay,
                idx1 = prevIdx,
                forward = forward,
                forkReason = currentForkReason,
              )
          }
          if (accumulatedDist >= limitMeters) {
            lastTraversedNodeId = nodeId
            prevPoint = pt
            prevNodeId = nodeId
            prevIdx = idx
            startNodeIndex = if (forward) idx + 1 else idx - 1
            break
          }

          lastTraversedNodeId = nodeId

          // 1) Node-level Overpass features
          if (nodeId != null && nodeId !in visitedPointNodes) {
            val node = graph.nodes[nodeId]
            if (node != null) {
              if (mode == TravelMode.WALKING && (node.tags.highway == "crossing" || node.tags.crossing != null)) {
                visitedPointNodes += nodeId
                val incoming = sliceWorldPath(currentWay, idx, forward, takeBack = true, maxMeters = 45.0)
                val outgoing = sliceWorldPath(currentWay, idx, forward, takeBack = false, maxMeters = 45.0)
                features +=
                  buildPointFeature(
                    index = features.size + 1,
                    type = FeatureType.CROSSWALK,
                    distance = accumulatedDist,
                    anchor = pt,
                    nodeId = nodeId,
                    headingDeg = lastIncomingBearing,
                    incomingWorld = incoming,
                    outgoingWorld = outgoing,
                    tags = node.tags.takeIf { it.hasAnyTag() } ?: currentWay.tags,
                    isCrosswalk = true,
                    source = currentWay.source,
                    ruleId = "osm_crossing",
                    confidence = 0.96,
                  )
              } else if (currentWay.source != GraphDataSource.TILES && nodeId > 0L) {
                val nodeFeature = classifyOverpassNodeTag(node.tags)
                if (nodeFeature != null) {
                  visitedPointNodes += nodeId
                  val incoming = sliceWorldPath(currentWay, idx, forward, takeBack = true, maxMeters = 50.0)
                  val outgoing = sliceWorldPath(currentWay, idx, forward, takeBack = false, maxMeters = 50.0)
                  features +=
                    buildPointFeature(
                      index = features.size + 1,
                      type = nodeFeature.type,
                      distance = accumulatedDist,
                      anchor = pt,
                      nodeId = nodeId,
                      headingDeg = lastIncomingBearing,
                      incomingWorld = incoming,
                      outgoingWorld = outgoing,
                      tags = node.tags,
                      source = GraphDataSource.OVERPASS,
                      ruleId = nodeFeature.ruleId,
                      confidence = nodeFeature.confidence,
                    )
                }
              }
            }
          }

          // 2) Connected ways at node
          val connectedWaysAtNode =
            if (nodeId != null) {
              (graph.nodeToWays[nodeId] ?: emptyList())
                .mapNotNull { graph.ways[it] }
                .filter { isWayCountedAtNode(it, currentWay.id, mode) }
            } else {
              emptyList()
            }

          // 3) Junction / Branching / Endpoint detection
          if (nodeId != null && nodeId !in visitedJunctionNodes) {
            val isEndpoint = idx == if (forward) currentWay.points.lastIndex else 0
            val hasOtherWays = connectedWaysAtNode.any { it.id != currentWay.id }
            val currentWayHasAheadSegment = !isEndpoint

            if (hasOtherWays || (isEndpoint && connectedWaysAtNode.size <= 1)) {
              val nextHopAtNode =
                if (isEndpoint) {
                  findContinuationWay(
                    graph = graph,
                    fromNodeId = nodeId,
                    currentWay = currentWay,
                    incomingBearing = lastIncomingBearing,
                    visitedWayIds = visitedWayIds,
                    mode = mode,
                  )
                } else {
                  null
                }
              val outgoingEdges =
                extractOutgoingEdges(
                  graph = graph,
                  junctionNodeId = nodeId,
                  incomingWay = currentWay,
                  incomingForward = forward,
                  incomingBearing = lastIncomingBearing,
                  includeCurrentAhead = currentWayHasAheadSegment,
                  currentIdx = idx,
                  mode = mode,
                )

              if (outgoingEdges.isNotEmpty() || isEndpoint) {
                val incomingWorld = sliceWorldPath(currentWay, idx, forward, takeBack = true, maxMeters = 60.0)
                val feature =
                  classifyJunctionOrEndpoint(
                    graph = graph,
                    roundaboutInfo = roundaboutInfo,
                    visitedRoundaboutCycles = visitedRoundaboutCycles,
                    featureIndex = features.size + 1,
                    distance = accumulatedDist,
                    junctionPoint = pt,
                    junctionNodeId = nodeId,
                    incomingWay = currentWay,
                    incomingBearing = lastIncomingBearing,
                    incomingWorld = incomingWorld,
                    edges = outgoingEdges,
                    includeCurrentAhead = currentWayHasAheadSegment,
                    nextHop = nextHopAtNode,
                    mode = mode,
                    incomingForward = forward,
                  )
                if (feature != null) {
                  visitedJunctionNodes += nodeId
                  features += feature
                }
              }
            }
          }

          prevPoint = pt
          prevNodeId = nodeId
          prevIdx = idx
          startNodeIndex = if (forward) idx + 1 else idx - 1
        }

        if (accumulatedDist >= limitMeters) {
          break
        }
        if (lastTraversedNodeId == null) {
          if (accumulatedDist < traceLimit &&
            isNearUnloadedOrPendingTileBorder(prevPoint, graph, currentWay.id, loadingAheadTileKeys)
          ) {
            horizonStoppedAtUnloadedBorder = true
          }
          traceExhausted = true
          break
        }

        // Continue along straightest open continuation way from lastTraversedNodeId
        val nextHop =
          findContinuationWay(
            graph = graph,
            fromNodeId = lastTraversedNodeId,
            currentWay = currentWay,
            incomingBearing = lastIncomingBearing,
            visitedWayIds = visitedWayIds,
            mode = mode,
          )
        if (nextHop == null) {
          val stopPt = graph.nodes[lastTraversedNodeId]?.point ?: prevPoint
          if (isNearUnloadedOrPendingTileBorder(stopPt, graph, currentWay.id, loadingAheadTileKeys)) {
            horizonStoppedAtUnloadedBorder = true
          }
          traceExhausted = true
          break
        }

        val prevWay = currentWay
        currentWay = nextHop.way
        forward = nextHop.forward
        currentForkReason = nextHop.reason
        startNodeIndex = if (forward) nextHop.nodeIndex + 1 else nextHop.nodeIndex - 1
        prevNodeId = lastTraversedNodeId
        prevIdx = nextHop.nodeIndex

        // Rule 3: Detect road continuation under another name/ref and emit center "Road continues as <name>"
        if (!isRoadWorksWay(prevWay) && !isRoadWorksWay(currentWay)) {
          val nextName = BilingualName.fromOsmTags(currentWay.tags)
          // Back on the road you started on (e.g. after an unnamed connector) before any rename: not "continues as".
          val backOnMatchedRoad = !renamedSinceStart && hasSameRefOrName(resolvedMatched.way.tags, currentWay.tags)
          if (nextName.hasAny &&
            !backOnMatchedRoad &&
            !hasSameRefOrName(prevWay.tags, currentWay.tags) &&
            !sameRoadIdentityForDivided(prevWay.tags, currentWay.tags)
          ) {
            renamedSinceStart = true
            val existingIdx =
              features.indexOfLast {
                it.anchorNodeId == lastTraversedNodeId &&
                  it.type in setOf(
                    FeatureType.T_JUNCTION,
                    FeatureType.Y_JUNCTION,
                    FeatureType.FOUR_WAY,
                    FeatureType.MULTI_WAY,
                    FeatureType.FORK,
                    FeatureType.MERGE,
                  )
              }
            if (existingIdx >= 0) {
              val existing = features[existingIdx]
              if (existing.continuesAsName == null) {
                features[existingIdx] = existing.copy(continuesAsName = nextName)
              }
            } else {
              val transitionPt = currentWay.points[nextHop.nodeIndex]
              val prevContIdx = if (prevWay.nodeIds.isNotEmpty()) prevWay.nodeIds.indexOf(lastTraversedNodeId).coerceAtLeast(0) else 0
              val incomingW = sliceWorldPath(prevWay, prevContIdx, tracedSegments.lastOrNull()?.forward ?: forward, takeBack = true, maxMeters = 45.0)
              val outgoingW = sliceWorldPath(currentWay, nextHop.nodeIndex, forward, takeBack = false, maxMeters = 60.0)
              features +=
                buildPointFeature(
                  index = features.size + 1,
                  type = FeatureType.FORK,
                  distance = accumulatedDist,
                  anchor = transitionPt,
                  nodeId = lastTraversedNodeId,
                  headingDeg = lastIncomingBearing,
                  incomingWorld = incomingW,
                  outgoingWorld = outgoingW,
                  tags = currentWay.tags,
                  source = currentWay.source,
                  ruleId = "road_continues_as_name",
                  confidence = 0.95,
                ).copy(continuesAsName = nextName)
            }
          }
        }

        if (isRoadWorksWay(currentWay)) {
          traceExhausted = true
          break
        }

        // Detect entering a bridge / tunnel / footbridge on way transition
        val wayIsBridge = currentWay.tags.bridge != null && currentWay.tags.bridge != "no"
        val wayIsTunnel = currentWay.tags.tunnel != null && currentWay.tags.tunnel != "no"
        val wayIsFootbridge = wayIsBridge && mode == TravelMode.WALKING && currentWay.tags.highway in WALKING_PATH_HIGHWAYS
        if ((wayIsBridge || wayIsTunnel) && accumulatedDist > 8.0) {
          val anchorPt = currentWay.points[nextHop.nodeIndex]
          val alreadyAtNode =
            features.any {
              it.anchorNodeId == lastTraversedNodeId &&
                (it.type == FeatureType.BRIDGE || it.type == FeatureType.TUNNEL || it.type == FeatureType.FOOTBRIDGE)
            }
          if (!alreadyAtNode) {
            val incoming = listOf(prevPoint, anchorPt)
            val outgoing = sliceWorldPath(currentWay, nextHop.nodeIndex, forward, takeBack = false, maxMeters = 60.0)
            val (fType, rId) =
              when {
                wayIsFootbridge -> FeatureType.FOOTBRIDGE to "osm_footbridge"
                wayIsBridge -> FeatureType.BRIDGE to "osm_bridge"
                else -> FeatureType.TUNNEL to "osm_tunnel"
              }
            features +=
              buildPointFeature(
                index = features.size + 1,
                type = fType,
                distance = accumulatedDist,
                anchor = anchorPt,
                nodeId = lastTraversedNodeId,
                headingDeg = lastIncomingBearing,
                incomingWorld = incoming,
                outgoingWorld = outgoing,
                tags = currentWay.tags,
                isBridge = wayIsBridge && !wayIsFootbridge,
                isTunnel = wayIsTunnel,
                isFootbridge = wayIsFootbridge,
                source = currentWay.source,
                ruleId = rId,
                confidence = if (currentWay.source == GraphDataSource.TILES) 0.88 else 0.96,
              ).let { feat ->
                // Bridge / tunnel length along the travel direction (this way only; split ways may
                // make it shorter, never longer). Used for "no exit for X m" in the ladder / HUD.
                val spanPts = sliceWorldPath(currentWay, nextHop.nodeIndex, forward, takeBack = false, maxMeters = 5_000.0)
                val spanLen = GeoMath.polylineLengthMeters(spanPts)
                if (spanLen >= 20.0) feat.copy(rangeEndDistanceMeters = accumulatedDist + spanLen) else feat
              }
          }
        }
      }
    }

    fun ensureFallbackSegmentIfTraceEmpty() {
      if (tracedSegments.isEmpty() && canTraceStart && resolvedMatched.way.points.size >= 2) {
        val w = resolvedMatched.way
        val idx = resolvedMatched.segmentIndex.coerceIn(0, w.points.lastIndex - 1)
        val pFrom = resolvedMatched.snappedPoint
        val pTo = if (resolvedMatched.forwardAlongWay) w.points[idx + 1] else w.points[idx]
        val altFrom = w.points[idx]
        val altTo = w.points[idx + 1]
        val segFrom = if (GeoMath.haversineMeters(pFrom, pTo) > 0.25) pFrom else altFrom
        val segTo = if (GeoMath.haversineMeters(pFrom, pTo) > 0.25) pTo else altTo
        val segLen = GeoMath.haversineMeters(segFrom, segTo)
        if (segLen > 0.1) {
          tracedSegments +=
            TracedSegment(
              p1 = segFrom,
              p2 = segTo,
              nodeId1 = w.nodeIds.getOrNull(idx),
              nodeId2 = w.nodeIds.getOrNull(idx + 1),
              cumDistAtP1 = 0.0,
              segLenMeters = segLen,
              bearingDeg = GeoMath.bearingDeg(segFrom, segTo),
              way = w,
              idx1 = idx,
              forward = resolvedMatched.forwardAlongWay,
              forkReason = "terminal_segment_fallback",
            )
        }
      }
    }

    fun runBandScanForHorizon(
      horizonM: Double,
      dividedRoadInfo: DividedRoadInfo?,
      dividedPartnerWayIds: Set<Long>,
      tracedMainWayIds: Set<Long>,
      indexed: List<RoadFeature>,
      bandDeadlineNs: Long,
    ): PassByStreetDetector.PassByScanResult {
      if (tracedSegments.isEmpty()) {
        return PassByStreetDetector.PassByScanResult(emptyList(), emptyList(), BandRelationCounts())
      }
      val corridorNodeDists = HashMap<Long, Double>(tracedSegments.size * 2)
      for (seg in tracedSegments) {
        seg.nodeId1?.let { nid ->
          val prev = corridorNodeDists[nid]
          if (prev == null || seg.cumDistAtP1 < prev) corridorNodeDists[nid] = seg.cumDistAtP1
        }
        seg.nodeId2?.let { nid ->
          val endD = seg.cumDistAtP1 + seg.segLenMeters
          val prev = corridorNodeDists[nid]
          if (prev == null || endD < prev) corridorNodeDists[nid] = endD
        }
      }
      val samples =
        tracedSegments.map { s ->
          PassByStreetDetector.CorridorSample(
            p1 = s.p1,
            p2 = s.p2,
            distAtP1 = s.cumDistAtP1,
            segLen = s.segLenMeters,
            bearingDeg = s.bearingDeg,
            way = s.way,
            nodeId1 = s.nodeId1,
            nodeId2 = s.nodeId2,
          )
        }
      return PassByStreetDetector.detectPassByStreetsWithDiagnostics(
        graph = graph,
        corridorSamples = samples,
        corridorWayIds = tracedMainWayIds,
        corridorNodeDists = corridorNodeDists,
        existingFeatures = indexed,
        dividedRoad = dividedRoadInfo,
        maxLookaheadMeters = horizonM,
        mode = mode,
        deadlineNs = bandDeadlineNs,
        dividedPartnerWayIds = dividedPartnerWayIds,
        showMinorJunctions = showMinorJunctions,
      )
    }

    fun assembleChunkResult(
      chunkHorizonM: Double,
      chunkNum: Int,
      includeLandmarks: Boolean,
      includeLabelAudits: Boolean,
      forceBandScan: Boolean,
      previousBandScan: PassByStreetDetector.PassByScanResult?,
      bandScanReasonOut: Pair<String, String?>,
    ): AheadAnalysisResult {
      val snapshotFeatures = features.toMutableList()
      if (snapshotFeatures.isEmpty() || snapshotFeatures.none { it.type == FeatureType.SHARP_CURVE || it.type == FeatureType.HAIRPIN || it.type == FeatureType.WINDING_ROAD }) {
        val cStart = System.nanoTime()
        if (!shouldAbort() && tracedSegments.isNotEmpty()) {
          snapshotFeatures +=
            detectPathCurves(
              matched = resolvedMatched,
              tracedSegments = tracedSegments,
              maxLookahead = chunkHorizonM,
            )
        }
        stepTimings["curves"] = (System.nanoTime() - cStart) / 1_000_000L
      }

      if (!shouldAbort() && System.nanoTime() <= hardSafetyDeadlineNs && tracedSegments.isNotEmpty()) {
        val xStart = System.nanoTime()
        detectGradeSeparatedCrossings(
          graph = graph,
          tracedSegments = tracedSegments,
          maxLookahead = min(traceLimit, chunkHorizonM),
          existingFeatures = snapshotFeatures,
        )
        stepTimings["crossings"] = (System.nanoTime() - xStart) / 1_000_000L
      }

      val gStart = System.nanoTime()
      val dividedRoadInfo = detectDividedRoadPartner(graph, resolvedMatched, tracedSegments, mode, spatialIndex)
      val dividedPartnerWayIds =
        if (dividedRoadInfo != null) {
          graph.ways[dividedRoadInfo.partnerWayId]
            ?.let { collectConnectedSameIdentityOneway(graph, it, mode) }
            .orEmpty()
            .mapTo(HashSet()) { it.id }
        } else {
          emptySet()
        }
      val tracedMainWays = tracedSegments.map { it.way }.distinctBy { it.id }.ifEmpty { listOf(resolvedMatched.way) }
      val tracedMainWayIds = tracedMainWays.mapTo(HashSet()) { it.id }.apply {
        add(resolvedMatched.way.id)
        add(resolution.originalMatchedId)
      }

      val nearbyUnreachableLinks = mutableListOf<String>()
      val groupedFeatures =
        if (!shouldAbort() && tracedSegments.isNotEmpty()) {
          applyCompositeGrouping(
            graph = graph,
            matched = resolvedMatched,
            tracedSegments = tracedSegments.filter { it.cumDistAtP1 <= min(compositeCorridorMeters, chunkHorizonM) },
            fullTracedSegments = tracedSegments,
            rawFeatures = snapshotFeatures,
            dividedRoad = dividedRoadInfo,
            compositeCorridorMeters = compositeCorridorMeters,
            maxStandaloneLookahead = chunkHorizonM,
            mode = mode,
            unreachableLinkLogsOut = nearbyUnreachableLinks,
            spatialIndex = spatialIndex,
          )
        } else {
          snapshotFeatures.sortedBy { it.distanceMeters }
        }

      val corridorWorldPts = ArrayList<GeoPoint>(tracedSegments.size + 1)
      corridorWorldPts += resolvedMatched.snappedPoint
      for (seg in tracedSegments) {
        if (seg.cumDistAtP1 > chunkHorizonM) break
        if (GeoMath.haversineMeters(corridorWorldPts.last(), seg.p2) > 0.8) {
          corridorWorldPts += seg.p2
        }
      }

      // Hard boundary check + Rule 1 & 2 (main road & opposite carriageway & duplicates are NEVER listed as branches)
      val boundedGrouped =
        groupedFeatures.mapNotNull { feat ->
          if (feat.distanceMeters > chunkHorizonM + 0.01) return@mapNotNull null
          if (corridorWorldPts.size >= 2) {
            val snap = GeoMath.snapToPolyline(feat.anchor, corridorWorldPts)
            if (snap.distanceMeters > 5.0) return@mapNotNull null
          } else if (GeoMath.haversineMeters(feat.anchor, resolvedMatched.snappedPoint) > 5.0) {
            return@mapNotNull null
          }
          if (feat.branches.isEmpty()) {
            feat
          } else {
            var droppedOwnSquareRing = false
            val keptBranches =
              feat.branches.filter { br ->
                if (br.distanceMeters > chunkHorizonM + 0.01) return@filter false
                val aliasedBrId = graph.wayAliases[br.wayId]
                val brWay = graph.ways[br.wayId]
                val isDuplicateMain =
                  brWay != null &&
                    hasSameRefOrName(resolvedMatched.way.tags, brWay.tags) &&
                    tracedMainWays.any { mw -> RoadGraphRepository.areWaysDuplicatePhysicalRoad(brWay, mw) }
                // Another way of the square you are on (same name, touching a traced way of that square) is not a side street.
                val isOwnSquareRing =
                  brWay != null &&
                    isSameNamedSquare(resolvedMatched.way.tags, brWay.tags) &&
                    tracedMainWays.any { mw -> isSameNamedSquare(mw.tags, brWay.tags) && mw.nodeIds.any { it in brWay.nodeIds } }
                if (isOwnSquareRing) droppedOwnSquareRing = true
                if (feat.type != FeatureType.ROAD_WORKS &&
                  (br.isMainContinuation ||
                    br.wayId in tracedMainWayIds ||
                    (aliasedBrId != null && aliasedBrId in tracedMainWayIds) ||
                    br.wayId in dividedPartnerWayIds ||
                    (aliasedBrId != null && aliasedBrId in dividedPartnerWayIds) ||
                    isDuplicateMain ||
                    isOwnSquareRing)
                ) {
                  return@filter false
                }
                val dep = br.departurePoint ?: br.worldPoints.firstOrNull() ?: feat.anchor
                if (corridorWorldPts.size >= 2) {
                  GeoMath.snapToPolyline(dep, corridorWorldPts).distanceMeters <= 5.0
                } else {
                  GeoMath.haversineMeters(dep, resolvedMatched.snappedPoint) <= 5.0
                }
              }
            if (keptBranches.isEmpty() && feat.continuesAsName == null && (
                droppedOwnSquareRing ||
                  feat.isInterchangeGroup() ||
                  feat.type in setOf(
                    FeatureType.T_JUNCTION,
                    FeatureType.Y_JUNCTION,
                    FeatureType.FOUR_WAY,
                    FeatureType.MULTI_WAY,
                    FeatureType.FORK,
                    FeatureType.MERGE,
                    FeatureType.OFF_RAMP,
                    FeatureType.ON_RAMP,
                    FeatureType.SERVICE_ROAD,
                    FeatureType.U_TURN,
                  )
                )
            ) {
              return@mapNotNull null
            }
            feat.copy(branches = keptBranches)
          }
        }

      val sortedGrouped = boundedGrouped.sortedBy { it.distanceMeters }
      var hiddenMinorCount = 0
      val filteredFeatures =
        if (showMinorJunctions) {
          sortedGrouped
        } else {
          sortedGrouped.filter { feat ->
            val minor = isMinorJunctionOnArterial(resolvedMatched, feat, mode)
            if (minor) hiddenMinorCount++
            !minor
          }
        }

      val indexed =
        clusterSpeedBumps(filteredFeatures).mapIndexed { idx, feat ->
          val num = idx + 1
          val relettered =
            feat.branches.mapIndexed { bIdx, branch ->
              val letter = ('A' + bIdx)
              branch.copy(badgeId = "$num$letter")
            }
          feat.copy(index = num, branches = relettered)
        }
      stepTimings["group"] = (System.nanoTime() - gStart) / 1_000_000L

      val loadedCorridorMeters =
        tracedSegments.lastOrNull()?.let { (it.cumDistAtP1 + it.segLenMeters).coerceAtMost(maxLookahead) } ?: 0.0

      val landmarksAhead =
        if (includeLandmarks && landmarksEnabled && pois.isNotEmpty() && tracedSegments.isNotEmpty() && !shouldAbort()) {
          extractLandmarksAhead(pois, tracedSegments, chunkHorizonM, mode)
        } else {
          emptyList()
        }

      val featureTimeline =
        indexed.map { mapped ->
          val rawTitle =
            when {
              mapped.continuesAsName != null -> mapped.continuesAsName
              else ->
                mapped.branches.firstOrNull { it.name.hasAny }?.name
                  ?: BilingualName.fromOsmTags(mapped.osmTags)
            }
          val branchTitle =
            if (!rawTitle.hasAny && mapped.branches.isNotEmpty()) {
              BilingualName(arabic = "شارع بلا اسم", english = "Unnamed street", ref = null)
            } else {
              rawTitle
            }
          val branchNames =
            mapped.branches.mapNotNull { br ->
              val n = br.name.primaryText ?: br.name.ref
              if (n.isNullOrBlank()) "Unnamed street" else n
            }.distinct()
          val summary =
            when {
              mapped.continuesAsName != null && branchNames.isEmpty() -> mapped.continuesAsName.primaryText
              branchNames.isNotEmpty() -> branchNames.joinToString(" · ")
              mapped.branches.isNotEmpty() -> "${mapped.branches.size}"
              else -> null
            }
          val status =
            when {
              mapped.branches.any { it.status == BranchStatus.OPEN } -> BranchStatus.OPEN
              mapped.branches.any { it.status == BranchStatus.UNVERIFIED } -> BranchStatus.UNVERIFIED
              mapped.branches.isNotEmpty() && mapped.branches.all { it.status == BranchStatus.BLOCKED } -> BranchStatus.BLOCKED
              else -> null
            }
          val side = sideBranchFeature(graph, mapped, mode)
          AheadTimelineEntry(
            featureIndex = mapped.index,
            type = mapped.effectiveDisplayType(),
            distanceMeters = mapped.distanceMeters,
            title = branchTitle,
            branchSummary = summary,
            status = status,
            anchor = mapped.anchor,
            isLandmark = false,
            primaryWayId = mapped.branches.firstOrNull()?.wayId,
            branchWayIds = mapped.branches.map { it.wayId },
            continuesAsName = mapped.continuesAsName,
            forkMainName = mapped.forkMainName,
            sideBranchType = side?.first,
            sideBranchDistMeters = side?.second,
          )
        }

      // Band scan: Chunk 1 ALWAYS runs even if tight; later chunks preserve prior band scan if aborted/empty
      val bStart = System.nanoTime()
      var bandStatus = bandScanReasonOut.first
      var bandReason = bandScanReasonOut.second
      val passByScan =
        if (tracedSegments.isEmpty()) {
          bandStatus = "skipped"
          bandReason = "empty_traced_segments"
          PassByStreetDetector.PassByScanResult(emptyList(), emptyList(), BandRelationCounts())
        } else if (forceBandScan || !shouldAbort()) {
          val bandBudgetNs = bStart + if (chunkNum == 1 && traceLimit > 600.0) 25_000_000L else if (chunkNum == 1) 65_000_000L else 70_000_000L
          val scan = runBandScanForHorizon(chunkHorizonM, dividedRoadInfo, dividedPartnerWayIds, tracedMainWayIds, indexed, bandBudgetNs)
          if (previousBandScan != null && scan.entries.size < previousBandScan.entries.size && System.nanoTime() > bandBudgetNs) {
            bandStatus = "ran_chunk1_preserved"
            bandReason = "later_chunk_band_timeout"
            previousBandScan
          } else {
            bandStatus = "ran"
            bandReason = "chunk$chunkNum"
            scan
          }
        } else if (previousBandScan != null) {
          bandStatus = "ran_chunk1_preserved"
          bandReason = "aborted_before_chunk${chunkNum}_band"
          previousBandScan
        } else {
          bandStatus = "skipped"
          bandReason = "aborted"
          PassByStreetDetector.PassByScanResult(emptyList(), emptyList(), BandRelationCounts())
        }
      stepTimings["bandScan"] = (System.nanoTime() - bStart) / 1_000_000L

      val landmarkTimeline =
        landmarksAhead.map { lm ->
          AheadTimelineEntry(
            featureIndex = null,
            type = FeatureType.SERVICE_ROAD,
            distanceMeters = lm.distanceMeters,
            title = lm.name,
            branchSummary = lm.category.name.lowercase().replaceFirstChar { it.uppercase() },
            status = null,
            anchor = lm.point,
            isLandmark = true,
          )
        }

      val fullTimeline = (featureTimeline + passByScan.entries + landmarkTimeline).sortedBy { it.distanceMeters }
      val tracedPathLog = buildTracedPathSegmentLogs(tracedSegments)

      val labelAudits: List<UnnamedStreetLabelAudit> =
        if (includeLabelAudits && tileLabels.isNotEmpty()) {
          val lStart = System.nanoTime()
          val unnamedList = ArrayList<Pair<OsmWay, Double>>()
          val seenAuditIds = HashSet<Long>()
          for (feat in indexed) {
            for (br in feat.branches) {
              if (!br.name.hasAny && seenAuditIds.add(br.wayId)) {
                graph.ways[br.wayId]?.let { unnamedList += it to br.distanceMeters }
              }
            }
          }
          for (e in passByScan.entries) {
            val wid = e.primaryWayId ?: continue
            val w = graph.ways[wid] ?: continue
            if (!BilingualName.fromOsmTags(w.tags).hasAny && seenAuditIds.add(wid)) {
              unnamedList += w to e.distanceMeters
            }
          }
          val audits = TileRoadGraphSource.auditUnnamedWaysWithLabels(unnamedList, tileLabels, radiusMeters = 25.0)
          stepTimings["labelAudit"] = (System.nanoTime() - lStart) / 1_000_000L
          audits
        } else {
          emptyList()
        }

      val emptyReason =
        if (tracedSegments.isEmpty()) {
          when {
            !resolution.originalMatchedInGraph &&
              resolution.resolvedFromAliasWayId == null &&
              resolution.fallbackNearestWayId == null -> EmptyCorridorReason.MATCHED_WAY_MISSING
            shouldAbort() -> EmptyCorridorReason.ABORTED
            isPartialBudgetResult -> EmptyCorridorReason.DEADLINE_BEFORE_FIRST_SEG
            else -> EmptyCorridorReason.NO_OUTGOING_PATH
          }
        } else {
          EmptyCorridorReason.NONE
        }

      val health =
        AnalysisHealthInfo(
          matchedWayId = resolution.originalMatchedId,
          matchedWaySource = resolvedMatched.way.source.name.lowercase(),
          matchedWayInGraph = resolution.originalMatchedInGraph,
          resolvedFromAliasWayId = resolution.resolvedFromAliasWayId,
          fallbackNearestWayId = resolution.fallbackNearestWayId,
          duplicateMatchedIds = resolution.duplicateMatchedIds,
          tracedSegmentsCount = tracedSegments.size,
          tracedMeters = loadedCorridorMeters,
          stepTimingsMs = stepTimings.toMap(),
          budgetHitStep = budgetHitStep,
          bandScanStatus = bandStatus,
          bandScanReason = bandReason,
          emptyCorridorReason = emptyReason,
          chunkCountPublished = chunkNum,
          chunk1Ms = stepTimings["chunk1"] ?: 0L,
          mergedSameWay = passByScan.mergedSameWay,
          mergedCollinear = passByScan.mergedCollinear,
          excludedByClass = passByScan.excludedByClass,
          unnamedKept = passByScan.unnamedKept,
        )

      return AheadAnalysisResult(
        features = indexed,
        dividedRoad = dividedRoadInfo,
        timelineEntries = fullTimeline,
        corridorWorldPoints = corridorWorldPts,
        loadedCorridorMeters = loadedCorridorMeters,
        hiddenMinorCount = hiddenMinorCount,
        landmarksAhead = landmarksAhead,
        tracedPathSegments = tracedPathLog,
        horizonStoppedAtUnloadedBorder = horizonStoppedAtUnloadedBorder,
        nearbyUnreachableLinks = nearbyUnreachableLinks.distinct(),
        isPartialBudgetResult = isPartialBudgetResult,
        isReducedHorizon = isReducedHorizon,
        loadingAheadTileKeys = loadingAheadTileKeys.toList(),
        bandDiagnostics = passByScan.diagnostics,
        bandCounts = passByScan.counts,
        analysisHealth = health,
        unnamedLabelAudits = labelAudits,
      )
    }

    // CHUNK 1: Nearest 0..600 m (~120 ms budget, 600 ms safety fallback)
    val chunk1Limit = min(600.0, traceLimit)
    val t1Start = System.nanoTime()
    val chunk1SoftDeadline = startNs + minOf(120L, budgetMs.coerceAtLeast(120L)) * 1_000_000L
    traceUpTo(chunk1Limit, chunk1SoftDeadline, allowFirstSegmentGrace = true)
    ensureFallbackSegmentIfTraceEmpty()
    stepTimings["traceChunk1"] = (System.nanoTime() - t1Start) / 1_000_000L
    stepTimings["chunk1"] = (System.nanoTime() - startNs) / 1_000_000L

    var publishedChunks = 1
    var latestBandScan: PassByStreetDetector.PassByScanResult? = null
    val chunk1Result =
      assembleChunkResult(
        chunkHorizonM = chunk1Limit,
        chunkNum = 1,
        includeLandmarks = traceLimit <= 600.0,
        includeLabelAudits = traceLimit <= 600.0,
        forceBandScan = true,
        previousBandScan = null,
        bandScanReasonOut = "ran" to "chunk1",
      )
    latestBandScan =
      PassByStreetDetector.PassByScanResult(
        entries = chunk1Result.timelineEntries.filter { it.isPassByStreet },
        diagnostics = chunk1Result.bandDiagnostics,
        counts = chunk1Result.bandCounts,
        mergedSameWay = chunk1Result.analysisHealth.mergedSameWay,
        mergedCollinear = chunk1Result.analysisHealth.mergedCollinear,
        excludedByClass = chunk1Result.analysisHealth.excludedByClass,
        unnamedKept = chunk1Result.analysisHealth.unnamedKept,
      )
    if (traceLimit <= 600.0) {
      if (!chunk1Result.isPartialBudgetResult) {
        synchronized(compositeCacheLock) { compositeAnalysisCache[cacheKey] = chunk1Result }
      }
      onChunkPublished?.invoke(chunk1Result)
      return chunk1Result
    }
    onChunkPublished?.invoke(chunk1Result)

    // CHUNK 2: 600..1500 m (~120 ms budget)
    val chunk2Limit = min(1_500.0, traceLimit)
    if (traceLimit > 600.0 && !shouldAbort() && !horizonStoppedAtUnloadedBorder && !traceExhausted && accumulatedDist < chunk2Limit) {
      val t2Start = System.nanoTime()
      traceUpTo(chunk2Limit, t2Start + 120_000_000L, allowFirstSegmentGrace = false)
      stepTimings["traceChunk2"] = (System.nanoTime() - t2Start) / 1_000_000L
      if (traceLimit > 1_500.0 && onChunkPublished != null && !shouldAbort()) {
        publishedChunks = 2
        val chunk2Res =
          assembleChunkResult(
            chunkHorizonM = chunk2Limit,
            chunkNum = 2,
            includeLandmarks = false,
            includeLabelAudits = false,
            forceBandScan = false,
            previousBandScan = latestBandScan,
            bandScanReasonOut = "ran" to "chunk2",
          )
        latestBandScan =
          PassByStreetDetector.PassByScanResult(
            entries = chunk2Res.timelineEntries.filter { it.isPassByStreet },
            diagnostics = chunk2Res.bandDiagnostics,
            counts = chunk2Res.bandCounts,
            mergedSameWay = chunk2Res.analysisHealth.mergedSameWay,
            mergedCollinear = chunk2Res.analysisHealth.mergedCollinear,
            excludedByClass = chunk2Res.analysisHealth.excludedByClass,
            unnamedKept = chunk2Res.analysisHealth.unnamedKept,
          )
        onChunkPublished.invoke(chunk2Res)
      }
    }

    // CHUNK 3: 1500 m..traceLimit (~120 ms+ remaining budget)
    if (traceLimit > 1_500.0 && !shouldAbort() && !horizonStoppedAtUnloadedBorder && !traceExhausted && accumulatedDist < traceLimit) {
      val t3Start = System.nanoTime()
      val chunk3BudgetMs = maxOf(120L, budgetMs)
      traceUpTo(traceLimit, t3Start + chunk3BudgetMs * 1_000_000L, allowFirstSegmentGrace = false)
      stepTimings["traceChunk3"] = (System.nanoTime() - t3Start) / 1_000_000L
    }

    val finalChunkNum = if (traceLimit > 1_500.0) publishedChunks + 1 else 2
    val finalResult =
      assembleChunkResult(
        chunkHorizonM = maxLookahead,
        chunkNum = finalChunkNum,
        includeLandmarks = true,
        includeLabelAudits = true,
        forceBandScan = false,
        previousBandScan = latestBandScan,
        bandScanReasonOut = "ran" to "final",
      )
    if (!finalResult.isPartialBudgetResult) {
      synchronized(compositeCacheLock) {
        compositeAnalysisCache[cacheKey] = finalResult
      }
    }
    return finalResult
  }

  private fun buildTracedPathSegmentLogs(tracedSegments: List<TracedSegment>): List<TracedPathSegment> {
    if (tracedSegments.isEmpty()) return emptyList()
    val out = mutableListOf<TracedPathSegment>()
    var curWay = tracedSegments.first().way
    var startDist = tracedSegments.first().cumDistAtP1
    var endDist = startDist + tracedSegments.first().segLenMeters
    var reason = tracedSegments.first().forkReason
    for (i in 1 until tracedSegments.size) {
      val s = tracedSegments[i]
      if (s.way.id == curWay.id) {
        endDist = s.cumDistAtP1 + s.segLenMeters
      } else {
        out +=
          TracedPathSegment(
            wayId = curWay.id,
            name = curWay.tags.name ?: curWay.tags.nameEn ?: curWay.tags.nameAr ?: curWay.tags.ref ?: "unnamed",
            highway = curWay.tags.highway ?: "unknown",
            oneway = curWay.tags.effectiveOneway() ?: "no",
            startDistMeters = startDist,
            endDistMeters = endDist,
            forkReason = reason,
          )
        curWay = s.way
        startDist = s.cumDistAtP1
        endDist = s.cumDistAtP1 + s.segLenMeters
        reason = s.forkReason
      }
    }
    out +=
      TracedPathSegment(
        wayId = curWay.id,
        name = curWay.tags.name ?: curWay.tags.nameEn ?: curWay.tags.nameAr ?: curWay.tags.ref ?: "unnamed",
        highway = curWay.tags.highway ?: "unknown",
        oneway = curWay.tags.effectiveOneway() ?: "no",
        startDistMeters = startDist,
        endDistMeters = endDist,
        forkReason = reason,
      )
    return out
  }

  private fun isMinorJunctionOnArterial(
    matched: RoadCandidate,
    feature: RoadFeature,
    mode: TravelMode,
  ): Boolean {
    // Curves never depend on the minor-junctions toggle (user decision).
    if (feature.continuesAsName != null || feature.forkMainName != null) return false
    if (feature.type !in setOf(FeatureType.T_JUNCTION, FeatureType.Y_JUNCTION, FeatureType.SERVICE_ROAD)) return false
    val sideBranches =
      feature.branches.filter { br ->
        br.relativeDirection != RelativeDirection.AHEAD && abs(br.bearingDeltaDeg) > 15.0
      }
    if (sideBranches.isEmpty()) return false
    // Rule 6: Hide NOTHING in horizon except driveways & parking aisles (and beyond 1 km unnamed service alleys)
    val allDrivewayOrParking =
      sideBranches.all { br ->
        br.osmTags.highway?.lowercase() == "service" &&
          br.osmTags.service?.lowercase() in IGNORED_DRIVING_SERVICES
      }
    if (allDrivewayOrParking) return true

    if (feature.distanceMeters > 1_000.0) {
      val allFarUnnamedService =
        sideBranches.all { br ->
          val hw = br.osmTags.highway?.lowercase()
          val hasIdentity =
            BilingualName.fromOsmTags(br.osmTags).hasAny ||
              !br.osmTags.ref.isNullOrBlank() ||
              !br.osmTags.destination.isNullOrBlank()
          hw == "service" && !hasIdentity
        }
      if (allFarUnnamedService) return true
    }
    return false
  }

  private fun extractLandmarksAhead(
    pois: List<PoiItem>,
    tracedSegments: List<TracedSegment>,
    maxLookaheadMeters: Double,
    mode: TravelMode,
  ): List<LandmarkAheadItem> {
    val maxLateralM = if (mode == TravelMode.DRIVING) 65.0 else 32.0
    val notableCats =
      setOf(
        PoiCategory.FUEL,
        PoiCategory.HOSPITAL,
        PoiCategory.POLICE,
        PoiCategory.TRANSIT,
        PoiCategory.LANDMARK,
      )
    val candidates = mutableListOf<LandmarkAheadItem>()
    for (poi in pois) {
      if (!poi.name.hasAny) continue
      if (poi.category !in notableCats && poi.category != PoiCategory.SHOP) continue
      var bestDistAlong = Double.MAX_VALUE
      var bestLateral = Double.MAX_VALUE
      var bestBearing = 0.0
      for (seg in tracedSegments) {
        if (seg.cumDistAtP1 > maxLookaheadMeters) break
        val snap = GeoMath.projectPointOnSegment(poi.point, seg.p1, seg.p2)
        if (snap.distanceMeters <= maxLateralM && snap.distanceMeters < bestLateral) {
          val along = seg.cumDistAtP1 + seg.segLenMeters * snap.t
          if (along in 5.0..maxLookaheadMeters) {
            bestLateral = snap.distanceMeters
            bestDistAlong = along
            bestBearing = seg.bearingDeg
          }
        }
      }
      if (bestLateral <= maxLateralM) {
        val segClosest = tracedSegments.minByOrNull { abs(it.cumDistAtP1 - bestDistAlong) }
        val delta =
          if (segClosest != null) {
            val brngToPoi = GeoMath.bearingDeg(segClosest.p1, poi.point)
            GeoMath.signedAngleDelta(bestBearing, brngToPoi)
          } else {
            0.0
          }
        val side =
          when {
            delta < -12.0 -> RelativeDirection.LEFT
            delta > 12.0 -> RelativeDirection.RIGHT
            else -> RelativeDirection.AHEAD
          }
        candidates +=
          LandmarkAheadItem(
            id = poi.id,
            name = poi.name,
            category = poi.category,
            point = poi.point,
            distanceMeters = bestDistAlong,
            side = side,
          )
      }
    }
    val deduped = mutableListOf<LandmarkAheadItem>()
    for (item in candidates.sortedBy { it.distanceMeters }) {
      val dup =
        deduped.any { prev ->
          abs(prev.distanceMeters - item.distanceMeters) < 40.0 &&
            (prev.name.primaryText?.equals(item.name.primaryText, ignoreCase = true) == true)
        }
      if (!dup) deduped += item
      if (deduped.size >= 24) break
    }
    return deduped
  }

  private data class CensusHit(
    val type: FeatureType,
    val distFromCenter: Double,
    val anchor: GeoPoint,
    val jumpPoint: GeoPoint,
    val jumpHeadingDeg: Double,
    val dedupKey: String,
  )

  /**
   * Computes counts per [FeatureType] within [radiusMeters] (default 1.5 km) of [center],
   * and for each type provides a mock jump position 150 m before the nearest instance, facing it.
   */
  fun computeFeatureCensus(
    graph: RoadGraph,
    center: GeoPoint,
    mode: TravelMode,
    radiusMeters: Double = 1500.0,
  ): List<FeatureCensusEntry> {
    if (graph.ways.isEmpty()) return emptyList()

    val hits = mutableListOf<CensusHit>()
    val seenKeys = HashSet<String>()
    val roundaboutInfo = detectGeometricCycles(graph)

    fun addHit(hit: CensusHit) {
      if (hit.distFromCenter > radiusMeters) return
      if (seenKeys.add(hit.dedupKey)) {
        hits += hit
      }
    }

    // Helper: walk backwards along road graph from (way, nodeIdx, forward) up to 150m
    fun computeJumpBefore(way: OsmWay, nodeIdx: Int, forwardToFeature: Boolean, anchor: GeoPoint): Pair<GeoPoint, Double> {
      var curWay = way
      var curIdx = nodeIdx
      var walkBackFwd = !forwardToFeature // direction AWAY from feature
      var prevPt = anchor
      var remaining = 150.0
      val visited = mutableSetOf(curWay.id)
      var hops = 0
      var lastPtTowardFeature = anchor

      while (remaining > 0.5 && hops++ < 10) {
        val step = if (walkBackFwd) 1 else -1
        var i = curIdx + step
        while (i in curWay.points.indices) {
          val nextPt = curWay.points[i]
          val seg = GeoMath.haversineMeters(prevPt, nextPt)
          if (seg >= remaining && seg > 0.1) {
            val frac = remaining / seg
            val jp =
              GeoPoint(
                lat = prevPt.lat + (nextPt.lat - prevPt.lat) * frac,
                lon = prevPt.lon + (nextPt.lon - prevPt.lon) * frac,
              )
            val hdg = GeoMath.bearingDeg(jp, prevPt)
            return jp to hdg
          }
          remaining -= seg
          lastPtTowardFeature = prevPt
          prevPt = nextPt
          curIdx = i
          i += step
        }

        val endNodeId = curWay.nodeIds.getOrNull(curIdx) ?: break
        val incomingBearingAway =
          if (GeoMath.haversineMeters(lastPtTowardFeature, prevPt) > 0.5) {
            GeoMath.bearingDeg(lastPtTowardFeature, prevPt)
          } else {
            0.0
          }
        // Pick straightest connected way continuing backwards
        var bestNext: Triple<OsmWay, Int, Boolean>? = null
        var bestDiff = 100.0
        for (wId in graph.nodeToWays[endNodeId].orEmpty()) {
          if (wId in visited) continue
          val cand = graph.ways[wId] ?: continue
          if (!isRelevantForMode(cand, mode)) continue
          val idxOnCand = cand.nodeIds.indexOf(endNodeId)
          if (idxOnCand < 0) continue
          if (idxOnCand + 1 < cand.points.size) {
            val d = GeoMath.absAngleDiff(incomingBearingAway, GeoMath.bearingDeg(cand.points[idxOnCand], cand.points[idxOnCand + 1]))
            if (d < bestDiff) {
              bestDiff = d
              bestNext = Triple(cand, idxOnCand, true)
            }
          }
          if (idxOnCand - 1 >= 0) {
            val d = GeoMath.absAngleDiff(incomingBearingAway, GeoMath.bearingDeg(cand.points[idxOnCand], cand.points[idxOnCand - 1]))
            if (d < bestDiff) {
              bestDiff = d
              bestNext = Triple(cand, idxOnCand, false)
            }
          }
        }
        if (bestNext == null) break
        visited += bestNext.first.id
        curWay = bestNext.first
        curIdx = bestNext.second
        walkBackFwd = bestNext.third
      }

      val hdg =
        if (GeoMath.haversineMeters(prevPt, lastPtTowardFeature) > 0.5) {
          GeoMath.bearingDeg(prevPt, lastPtTowardFeature)
        } else if (GeoMath.haversineMeters(prevPt, anchor) > 0.5) {
          GeoMath.bearingDeg(prevPt, anchor)
        } else {
          0.0
        }
      return prevPt to hdg
    }

    // 1) Scan ways & nodes within 1.5 km
    for (way in graph.ways.values) {
      if (way.points.size < 2) continue
      val relevant = isRelevantForMode(way, mode)
      if (!relevant && !isRoadWorksWay(way)) continue
      val midPt = way.points[way.points.size / 2]
      val approxWayDist = GeoMath.haversineMeters(center, midPt)
      if (approxWayDist > radiusMeters + 600.0) continue

      // Road works
      if (isRoadWorksWay(way)) {
        val anchor = way.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(way, 0, forwardToFeature = true, anchor = anchor)
          addHit(CensusHit(FeatureType.ROAD_WORKS, d, anchor, jp, hdg, "RW_${way.id}"))
        }
      }

      // Bridge / Tunnel / Footbridge way-level census
      val wayIsBridge = way.tags.bridge != null && way.tags.bridge != "no"
      val wayIsTunnel = way.tags.tunnel != null && way.tags.tunnel != "no"
      if (wayIsBridge || wayIsTunnel) {
        val anchor = way.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val fType =
            when {
              wayIsBridge && mode == TravelMode.WALKING && way.tags.highway in WALKING_PATH_HIGHWAYS -> FeatureType.FOOTBRIDGE
              wayIsBridge -> FeatureType.BRIDGE
              else -> FeatureType.TUNNEL
            }
          val (jp, hdg) = computeJumpBefore(way, 0, forwardToFeature = true, anchor = anchor)
          addHit(CensusHit(fType, d, anchor, jp, hdg, "${fType.name}_${way.id}"))
        }
      }

      // Path-based curves & S-bends on this way
      val wayCurves = detectWayCurvesForCensus(way)
      for (wc in wayCurves) {
        val anchor = wc.anchor
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(way, 0, true, anchor)
          addHit(CensusHit(wc.type, d, anchor, jp, hdg, "${wc.type.name}_${way.id}_${(wc.distanceMeters / 20.0).toInt()}"))
        }
      }

      for (idx in way.points.indices) {
        val pt = way.points[idx]
        val d = GeoMath.haversineMeters(center, pt)
        if (d > radiusMeters) continue
        val nid = way.nodeIds.getOrNull(idx)

        // Determine approaching direction along this way
        val (approachFwd, approachBearing) =
          if (idx > 0) {
            true to GeoMath.bearingDeg(way.points[idx - 1], pt)
          } else {
            false to GeoMath.bearingDeg(way.points[1], pt)
          }

        // Node-level Overpass tags
        if (nid != null) {
          val node = graph.nodes[nid]
          if (node != null) {
            if (mode == TravelMode.WALKING && (node.tags.highway == "crossing" || node.tags.crossing != null)) {
              val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
              addHit(CensusHit(FeatureType.CROSSWALK, d, pt, jp, hdg, "CW_$nid"))
            }
            if (way.source != GraphDataSource.TILES && nid > 0L) {
              val nodeFeat = classifyOverpassNodeTag(node.tags)
              if (nodeFeat != null) {
                val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
                addHit(CensusHit(nodeFeat.type, d, pt, jp, hdg, "${nodeFeat.type.name}_$nid"))
              }
            }
          }
        }

        val connected =
          if (nid != null) {
            graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }.filter { isWayCountedAtNode(it, way.id, mode) }
          } else {
            emptyList()
          }

        // Junctions & Endpoints
        if (nid != null) {
          val isEndpoint = idx == 0 || idx == way.points.lastIndex
          val hasOther = connected.any { it.id != way.id }
          if (hasOther || (isEndpoint && connected.size <= 1)) {
            val includeAhead = !isEndpoint
            val edges =
              extractOutgoingEdges(
                graph = graph,
                junctionNodeId = nid,
                incomingWay = way,
                incomingForward = approachFwd,
                incomingBearing = approachBearing,
                includeCurrentAhead = includeAhead,
                currentIdx = idx,
                mode = mode,
              )
            if (edges.isNotEmpty() || isEndpoint) {
              val visitedCyclesLocal = mutableSetOf<Int>()
              val feat =
                classifyJunctionOrEndpoint(
                  graph = graph,
                  roundaboutInfo = roundaboutInfo,
                  visitedRoundaboutCycles = visitedCyclesLocal,
                  featureIndex = 1,
                  distance = d,
                  junctionPoint = pt,
                  junctionNodeId = nid,
                  incomingWay = way,
                  incomingBearing = approachBearing,
                  incomingWorld = sliceWorldPath(way, idx, approachFwd, takeBack = true, maxMeters = 50.0),
                  edges = edges,
                  includeCurrentAhead = includeAhead,
                  mode = mode,
                  incomingForward = approachFwd,
                )
              if (feat != null) {
                val dedup =
                  if (feat.type == FeatureType.ROUNDABOUT && roundaboutInfo.roundaboutNodeToCycle.containsKey(nid)) {
                    "RB_CYCLE_${roundaboutInfo.roundaboutNodeToCycle[nid]}"
                  } else {
                    "${feat.type.name}_$nid"
                  }
                val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
                addHit(CensusHit(feat.type, d, pt, jp, hdg, dedup))
              }
            }
          }
        }
      }
    }

    // 2) Grade-separated crossings within 1.5 km
    val waysList = graph.ways.values.filter { it.points.size >= 2 && it.tags.highway != null }
    for (i in waysList.indices) {
      val w1 = waysList[i]
      if (!isRelevantForMode(w1, mode)) continue
      if (GeoMath.haversineMeters(center, w1.points[w1.points.size / 2]) > radiusMeters + 400.0) continue
      val w1Nodes = w1.nodeIds.toHashSet()
      val l1 = effectiveLayer(w1.tags)

      for (j in i + 1 until waysList.size) {
        val w2 = waysList[j]
        val l2 = effectiveLayer(w2.tags)
        if (l1 == l2) continue
        val shared = w1Nodes.intersect(w2.nodeIds.toHashSet())
        if (!bboxesOverlap(w1.points, w2.points)) continue

        for (s1 in 0 until w1.points.lastIndex) {
          val a1 = w1.points[s1]
          val a2 = w1.points[s1 + 1]
          for (s2 in 0 until w2.points.lastIndex) {
            val b1 = w2.points[s2]
            val b2 = w2.points[s2 + 1]
            val inter = segmentIntersection(a1, a2, b1, b2) ?: continue
            val (t, _, crossPt) = inter
            val nearShared =
              shared.any { sn ->
                val sPt = graph.nodes[sn]?.point ?: return@any false
                GeoMath.haversineMeters(crossPt, sPt) < 3.0
              }
            if (nearShared) continue
            val dist = GeoMath.haversineMeters(center, crossPt)
            if (dist > radiusMeters) continue
            val fType = if (l2 > l1) FeatureType.OVERPASS_ABOVE else FeatureType.UNDERPASS_BELOW
            val (jp, hdg) = computeJumpBefore(w1, s1 + 1, forwardToFeature = true, anchor = crossPt)
            // Adjust distance roughly to crossPt from s1
            val segBearing = GeoMath.bearingDeg(a1, a2)
            val crossJp =
              if (GeoMath.haversineMeters(jp, crossPt) < 20.0) GeoMath.offsetPoint(crossPt, (segBearing + 180.0) % 360.0, 150.0) to segBearing
              else jp to hdg
            addHit(CensusHit(fType, dist, crossPt, crossJp.first, crossJp.second, "${fType.name}_${w1.id}_${w2.id}"))
            break
          }
        }
      }
    }

    // 3) Composite features census within 1.5 km (Staggered, Divided Road, Median Opening, Frontage Road, Interchanges)
    appendCompositeCensusHits(
      graph = graph,
      center = center,
      mode = mode,
      radiusMeters = radiusMeters,
      hits = hits,
      addHit = { addHit(it) },
      computeJumpBefore = { way, idx, fwd, anchor -> computeJumpBefore(way, idx, fwd, anchor) },
    )

    return hits
      .groupBy { it.type }
      .map { (type, list) ->
        val nearest = list.minBy { it.distFromCenter }
        FeatureCensusEntry(
          type = type,
          count = list.size,
          nearestDistanceMeters = nearest.distFromCenter,
          jumpPoint = nearest.jumpPoint,
          jumpHeadingDeg = nearest.jumpHeadingDeg,
        )
      }
      .sortedBy { it.nearestDistanceMeters }
  }

  private data class RawEdge(
    val way: OsmWay,
    val worldPoints: List<GeoPoint>,
    val bearingDeg: Double,
    val bearingDelta: Double,
    val status: BranchStatus,
    val isContinuationOfCurrentWay: Boolean,
    val touchesAtStart: Boolean,
    val touchesAtEnd: Boolean,
    val outgoingForward: Boolean = true,
  )

  private data class NextHop(
    val way: OsmWay,
    val nodeIndex: Int,
    val forward: Boolean,
    val reason: String = "",
  )

  private fun isRoadWorksWay(way: OsmWay): Boolean {
    val hw = way.tags.highway?.lowercase()
    val acc = way.tags.access?.lowercase()
    return hw == "construction" || acc == "no"
  }

  internal fun isRelevantForMode(way: OsmWay, mode: TravelMode): Boolean {
    val hw = way.tags.highway?.lowercase()?.trim() ?: return false
    return when (mode) {
      TravelMode.DRIVING -> hw !in NON_DRIVING_HIGHWAYS
      TravelMode.WALKING -> hw !in NON_WALKING_HIGHWAYS
    }
  }

  private fun isWayCountedAtNode(
    way: OsmWay,
    currentWayId: Long,
    mode: TravelMode,
  ): Boolean {
    if (!isRelevantForMode(way, mode)) return false
    if (mode == TravelMode.DRIVING && way.id != currentWayId) {
      val hw = way.tags.highway?.lowercase()
      val svc = way.tags.service?.lowercase()
      // Named service links are real streets; only anonymous driveways/parking aisles are ignored.
      val named = !way.tags.name.isNullOrBlank() || !way.tags.nameEn.isNullOrBlank() || !way.tags.nameAr.isNullOrBlank()
      if (hw == "service" && svc in IGNORED_DRIVING_SERVICES && !named) {
        return false
      }
    }
    return true
  }

  /** Bumps within BUMP_CLUSTER_M of the previous bump merge into the first; the rest sit in hiddenSubFeatures (count = 1 + size). */
  internal fun clusterSpeedBumps(sorted: List<RoadFeature>): List<RoadFeature> {
    val out = ArrayList<RoadFeature>(sorted.size)
    for (f in sorted) {
      val i = if (f.type == FeatureType.SPEED_BUMP) out.indexOfLast { it.type == FeatureType.SPEED_BUMP } else -1
      val head = out.getOrNull(i)
      val last = head?.let { it.hiddenSubFeatures.lastOrNull() ?: it }
      if (head != null && last != null && f.distanceMeters - last.distanceMeters <= BUMP_CLUSTER_M) {
        out[i] = head.copy(hiddenSubFeatures = head.hiddenSubFeatures + f)
      } else {
        out += f
      }
    }
    return out
  }

  private fun classifyOverpassNodeTag(tags: OsmTags): ClassificationOutcome? {
    val b = tags.barrier?.lowercase()
    val hw = tags.highway?.lowercase()
    val mil = tags.military?.lowercase()
    return when {
      b == "toll_booth" -> ClassificationOutcome(FeatureType.TOLL_PLAZA, "osm_toll_booth", 0.98)
      hw == "toll_gantry" -> ClassificationOutcome(FeatureType.TOLL_PLAZA, "osm_toll_gantry", 0.98)
      mil == "checkpoint" -> ClassificationOutcome(FeatureType.CHECKPOINT, "osm_military_checkpoint", 0.98)
      b in CHECKPOINT_BARRIER_TYPES -> ClassificationOutcome(FeatureType.CHECKPOINT, "osm_barrier_$b", 0.97)
      b in BARRIER_BLOCKING_TYPES -> ClassificationOutcome(FeatureType.BARRIER, "osm_barrier_$b", 0.96)
      hw == "mini_roundabout" -> ClassificationOutcome(FeatureType.MINI_ROUNDABOUT, "osm_mini_roundabout", 0.98)
      tags.trafficCalming?.lowercase() in SPEED_BUMP_VALUES ->
        ClassificationOutcome(FeatureType.SPEED_BUMP, "osm_traffic_calming_${tags.trafficCalming}", 0.95)
      else -> null
    }
  }

  private fun extractOutgoingEdges(
    graph: RoadGraph,
    junctionNodeId: Long,
    incomingWay: OsmWay,
    incomingForward: Boolean,
    incomingBearing: Double,
    includeCurrentAhead: Boolean,
    currentIdx: Int,
    mode: TravelMode,
  ): List<RawEdge> {
    val result = mutableListOf<RawEdge>()

    // Current way ahead segment (if junction is mid-way)
    if (includeCurrentAhead) {
      val aheadPts = sliceWorldPath(incomingWay, currentIdx, incomingForward, takeBack = false, maxMeters = 65.0)
      if (aheadPts.size >= 2) {
        val brng = GeoMath.bearingDeg(aheadPts[0], aheadPts[1])
        result +=
          RawEdge(
            way = incomingWay,
            worldPoints = aheadPts,
            bearingDeg = brng,
            bearingDelta = GeoMath.signedAngleDelta(incomingBearing, brng),
            status = evaluateBranchStatus(incomingWay, outgoingForward = incomingForward, mode = mode),
            isContinuationOfCurrentWay = true,
            touchesAtStart = currentIdx == 0,
            touchesAtEnd = currentIdx == incomingWay.points.lastIndex,
            outgoingForward = incomingForward,
          )
      }
    }

    val waysAtNode = graph.nodeToWays[junctionNodeId].orEmpty().mapNotNull { graph.ways[it] }
    for (way in waysAtNode) {
      if (way.id == incomingWay.id) continue
      if (!isWayCountedAtNode(way, incomingWay.id, mode)) continue

      way.nodeIds.forEachIndexed { idx, nid ->
        if (nid != junctionNodeId) return@forEachIndexed
        val atStart = idx == 0
        val atEnd = idx == way.points.lastIndex
        if (idx + 1 < way.points.size) {
          val pts = sliceWorldPath(way, idx, forward = true, takeBack = false, maxMeters = 65.0)
          if (pts.size >= 2) {
            val brng = GeoMath.bearingDeg(pts[0], pts[1])
            result +=
              RawEdge(
                way = way,
                worldPoints = pts,
                bearingDeg = brng,
                bearingDelta = GeoMath.signedAngleDelta(incomingBearing, brng),
                status = evaluateBranchStatus(way, outgoingForward = true, mode = mode),
                isContinuationOfCurrentWay = false,
                touchesAtStart = atStart,
                touchesAtEnd = atEnd,
                outgoingForward = true,
              )
          }
        }
        if (idx - 1 >= 0) {
          val pts = sliceWorldPath(way, idx, forward = false, takeBack = false, maxMeters = 65.0)
          if (pts.size >= 2) {
            val brng = GeoMath.bearingDeg(pts[0], pts[1])
            result +=
              RawEdge(
                way = way,
                worldPoints = pts,
                bearingDeg = brng,
                bearingDelta = GeoMath.signedAngleDelta(incomingBearing, brng),
                status = evaluateBranchStatus(way, outgoingForward = false, mode = mode),
                isContinuationOfCurrentWay = false,
                touchesAtStart = atStart,
                touchesAtEnd = atEnd,
                outgoingForward = false,
              )
          }
        }
      }
    }

    // Remove near-duplicate directions on the exact same way
    return result.distinctBy { "${it.way.id}_${(it.bearingDeg / 15).toInt()}" }
  }

  fun evaluateBranchStatus(
    way: OsmWay,
    outgoingForward: Boolean,
    mode: TravelMode,
  ): BranchStatus {
    val hw = way.tags.highway?.lowercase()
    if (hw == "construction" || way.tags.access?.lowercase() == "no") {
      return BranchStatus.BLOCKED
    }
    if (hw == "proposed" || hw == "road") {
      return BranchStatus.UNVERIFIED
    }
    if (mode == TravelMode.WALKING && hw in WALKING_PATH_HIGHWAYS) {
      return BranchStatus.OPEN
    }
    when (way.tags.effectiveOneway()) {
      "yes" -> return if (outgoingForward) BranchStatus.OPEN else BranchStatus.BLOCKED
      "-1" -> return if (!outgoingForward) BranchStatus.OPEN else BranchStatus.BLOCKED
      "no" -> return BranchStatus.OPEN
    }
    // Non-motorway *_link without explicit oneway tag -> Unverified
    if (hw in LINK_HIGHWAYS) {
      return BranchStatus.UNVERIFIED
    }
    return BranchStatus.OPEN
  }

  private fun classifyJunctionOrEndpoint(
    graph: RoadGraph,
    roundaboutInfo: RoundaboutCycleInfo,
    visitedRoundaboutCycles: MutableSet<Int>,
    featureIndex: Int,
    distance: Double,
    junctionPoint: GeoPoint,
    junctionNodeId: Long,
    incomingWay: OsmWay,
    incomingBearing: Double,
    incomingWorld: List<GeoPoint>,
    edges: List<RawEdge>,
    includeCurrentAhead: Boolean,
    mode: TravelMode,
    nextHop: NextHop? = null,
    incomingForward: Boolean = true,
  ): RoadFeature? {
    val node = graph.nodes[junctionNodeId]
    val nodeTags = node?.tags

    if (edges.isEmpty()) {
      // 1. Turning circle / turning loop node tag -> CUL_DE_SAC
      if (nodeTags?.highway?.lowercase() in setOf("turning_circle", "turning_loop")) {
        return RoadFeature(
          index = featureIndex,
          type = FeatureType.CUL_DE_SAC,
          distanceMeters = distance,
          anchor = junctionPoint,
          anchorNodeId = junctionNodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = emptyList(),
          outgoingMainWorldPoints = emptyList(),
          branches = emptyList(),
          osmTags = nodeTags ?: incomingWay.tags,
          source = incomingWay.source,
          ruleId = "osm_turning_circle",
          confidence = 0.98,
        )
      }

      // 2. Geometric loop of radius < 25m -> CUL_DE_SAC
      if (junctionNodeId in roundaboutInfo.culDeSacLoopNodes || isTerminalLoopUnder25m(incomingWay.points)) {
        return RoadFeature(
          index = featureIndex,
          type = FeatureType.CUL_DE_SAC,
          distanceMeters = distance,
          anchor = junctionPoint,
          anchorNodeId = junctionNodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = emptyList(),
          outgoingMainWorldPoints = emptyList(),
          branches = emptyList(),
          osmTags = incomingWay.tags,
          source = incomingWay.source,
          ruleId = "geom_cul_de_sac_loop",
          confidence = 0.86,
        )
      }

      // 3. Explicit noexit=yes confirms DEAD_END (confidence 1.0)
      val hasNoExit =
        nodeTags?.noexit?.lowercase() == "yes" || incomingWay.tags.noexit?.lowercase() == "yes"
      if (hasNoExit) {
        return RoadFeature(
          index = featureIndex,
          type = FeatureType.DEAD_END,
          distanceMeters = distance,
          anchor = junctionPoint,
          anchorNodeId = junctionNodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = emptyList(),
          outgoingMainWorldPoints = emptyList(),
          branches = emptyList(),
          osmTags = nodeTags?.takeIf { it.hasAnyTag() } ?: incomingWay.tags,
          source = incomingWay.source,
          ruleId = "osm_noexit",
          confidence = 1.0,
        )
      }

      // 4. Never emit DEAD_END within 6m of a tile border unless neighbouring tile IS loaded AND has no endpoint within 2m
      if (isNearUnloadedOrPendingTileBorder(junctionPoint, graph, incomingWay.id)) {
        return null
      }

      return RoadFeature(
        index = featureIndex,
        type = FeatureType.DEAD_END,
        distanceMeters = distance,
        anchor = junctionPoint,
        anchorNodeId = junctionNodeId,
        incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
        incomingWorldPoints = incomingWorld,
        outgoingMainLocalPoints = emptyList(),
        outgoingMainWorldPoints = emptyList(),
        branches = emptyList(),
        osmTags = incomingWay.tags,
        source = incomingWay.source,
        ruleId = "geom_dead_end",
        confidence = 0.80,
      )
    }

    // Rule 1 & 2: Identify main path continuation AND opposite divided carriageway so neither is ever listed as a branch
    val incomingIsOneway = incomingWay.tags.effectiveOneway() in setOf("yes", "-1")
    fun isOppositeDividedEdge(edge: RawEdge): Boolean {
      if (!incomingIsOneway) return false
      if (edge.isContinuationOfCurrentWay || edge.way.id == incomingWay.id) return false
      val hw = edge.way.tags.highway?.lowercase()
      if (hw in LINK_HIGHWAYS || hw == "service") return false
      if (edge.way.tags.effectiveOneway() !in setOf("yes", "-1")) return false
      return sameRoadIdentityForDivided(incomingWay.tags, edge.way.tags) && abs(edge.bearingDelta) >= 135.0
    }

    val mainContinuationEdge =
      edges.firstOrNull { it.isContinuationOfCurrentWay }
        ?: nextHop?.let { nh ->
          edges.firstOrNull { it.way.id == nh.way.id && it.outgoingForward == nh.forward }
        }
        ?: edges.firstOrNull { edge ->
          !edge.isContinuationOfCurrentWay &&
            !isOppositeDividedEdge(edge) &&
            abs(edge.bearingDelta) <= 25.0 &&
            hasSameRefOrName(incomingWay.tags, edge.way.tags)
        }

    val branchEdges =
      edges.filter { edge ->
        edge != mainContinuationEdge &&
          !edge.isContinuationOfCurrentWay &&
          !isOppositeDividedEdge(edge)
      }

    // Check ROAD_WORKS on continuation or *_link merge into non-link main road if no side branches exist
    val incomingIsLinkEarly = incomingWay.tags.highway?.lowercase() in LINK_HIGHWAYS
    if (branchEdges.isEmpty()) {
      val contWay = mainContinuationEdge?.way ?: if (edges.size == 1) edges[0].way else null
      val contEdge = mainContinuationEdge ?: edges.firstOrNull()
      if (contWay != null && contEdge != null && isRoadWorksWay(contWay)) {
        val nextBranch =
          RoadBranch(
            badgeId = "${featureIndex}A",
            wayId = contWay.id,
            name = BilingualName.fromOsmTags(contWay.tags),
            leadsTo = BilingualName.destinationFromOsmTags(contWay.tags),
            distanceMeters = distance,
            status = BranchStatus.BLOCKED,
            relativeDirection = RelativeDirection.AHEAD,
            bearingDeltaDeg = contEdge.bearingDelta,
            worldPoints = contEdge.worldPoints,
            localPoints = contEdge.worldPoints.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
            osmTags = contWay.tags,
            departurePoint = junctionPoint,
          )
        return RoadFeature(
          index = featureIndex,
          type = FeatureType.ROAD_WORKS,
          distanceMeters = distance,
          anchor = junctionPoint,
          anchorNodeId = junctionNodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = nextBranch.localPoints,
          outgoingMainWorldPoints = contEdge.worldPoints,
          branches = listOf(nextBranch),
          osmTags = contWay.tags,
          source = contWay.source,
          ruleId = if (contWay.tags.highway?.lowercase() == "construction") "osm_highway_construction" else "osm_access_no",
          confidence = 0.97,
        )
      }
      if (incomingIsLinkEarly &&
        contWay != null &&
        contEdge != null &&
        contWay.tags.highway?.lowercase() !in LINK_HIGHWAYS
      ) {
        val mergeTargetName = BilingualName.fromOsmTags(contWay.tags).takeIf { it.hasAny }
        return RoadFeature(
          index = featureIndex,
          type = FeatureType.MERGE,
          distanceMeters = distance,
          anchor = junctionPoint,
          anchorNodeId = junctionNodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = contEdge.worldPoints.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
          outgoingMainWorldPoints = contEdge.worldPoints,
          branches = emptyList(),
          osmTags = contWay.tags,
          source = contWay.source,
          ruleId = "ramp_link_merge_into_main",
          confidence = 0.93,
          continuesAsName = mergeTargetName,
        )
      }
      return null
    }

    val hasUTurn =
      branchEdges.any { edge ->
        edge.way.id != incomingWay.id &&
          (
            (
              abs(edge.bearingDelta) >= 145.0 &&
                (
                  edge.way.tags.highway?.lowercase() in LINK_HIGHWAYS ||
                    junctionNodeId in roundaboutInfo.culDeSacLoopNodes ||
                    isTerminalLoopUnder25m(edge.way.points)
                )
            ) ||
              // Median opening leaves at ~90 deg; the reversal happens only after crossing the median.
              isMedianUTurnConnector(graph, edge.way, incomingWay, mode, junctionNodeId)
          )
      }

    val incomingIsLink = incomingWay.tags.highway?.lowercase() in LINK_HIGHWAYS
    val hasOsmRoundabout =
      edges.any { it.way.tags.junction?.lowercase() in setOf("roundabout", "circular") } ||
        incomingWay.tags.junction?.lowercase() in setOf("roundabout", "circular")
    val geomCycleId = roundaboutInfo.roundaboutNodeToCycle[junctionNodeId]
    val hasCulDeSacLoop = junctionNodeId in roundaboutInfo.culDeSacLoopNodes

    val linkEdges = branchEdges.filter { it.way.tags.highway?.lowercase() in LINK_HIGHWAYS }
    val nonLinkEdges = branchEdges.filter { it.way.tags.highway?.lowercase() !in LINK_HIGHWAYS }

    val hasService = branchEdges.any { it.way.tags.highway?.lowercase() == "service" }
    val hasFootpath = mode == TravelMode.WALKING && branchEdges.any { it.way.tags.highway?.lowercase() in WALKING_PATH_HIGHWAYS }
    val hasFootbridge =
      mode == TravelMode.WALKING &&
        branchEdges.any {
          it.way.tags.highway?.lowercase() in WALKING_PATH_HIGHWAYS &&
            it.way.tags.bridge != null &&
            it.way.tags.bridge != "no"
        }

    val geometryEdges = branchEdges + listOfNotNull(mainContinuationEdge)
    val straightEdge = mainContinuationEdge ?: geometryEdges.minByOrNull { abs(it.bearingDelta) }
    val hasStraight =
      mainContinuationEdge != null || (straightEdge != null && abs(straightEdge.bearingDelta) <= 22.0)

    val flyoverEdge =
      if (hasOsmRoundabout || geomCycleId != null) {
        null
      } else {
        branchEdges.firstOrNull { edge ->
          edge.way.id != incomingWay.id &&
            flyoverUTurnChain(graph, incomingWay, incomingBearing, junctionNodeId, edge.way, mode) != null
        }
      }

    val outcome =
      (if (flyoverEdge != null) ClassificationOutcome(FeatureType.U_TURN, "flyover_u_turn", 0.9) else null) ?: classifyFeatureOutcome(
        hasOsmRoundabout = hasOsmRoundabout,
        geomCycleId = geomCycleId,
        visitedRoundaboutCycles = visitedRoundaboutCycles,
        hasCulDeSacLoop = hasCulDeSacLoop,
        nodeTags = nodeTags,
        hasFootbridge = hasFootbridge,
        hasFootpath = hasFootpath,
        incomingIsLink = incomingIsLink,
        includeCurrentAhead = includeCurrentAhead || mainContinuationEdge != null,
        linkEdges = linkEdges,
        nonLinkEdges = nonLinkEdges,
        edges = geometryEdges,
        straightEdge = straightEdge,
        hasStraight = hasStraight,
        hasService = hasService,
        hasUTurn = hasUTurn,
      ) ?: return null

    if (outcome.roundaboutCycleId != null) {
      visitedRoundaboutCycles += outcome.roundaboutCycleId
    }

    // Branches NEVER include mainContinuationEdge or opposite carriageway
    val sortedBranchEdges = branchEdges.sortedBy { it.bearingDelta }

    var badgeIdx = 0
    val branches =
      sortedBranchEdges.flatMap { edge ->
        val relDir =
          when {
            edge.bearingDelta < -18.0 -> RelativeDirection.LEFT
            edge.bearingDelta > 18.0 -> RelativeDirection.RIGHT
            else -> RelativeDirection.AHEAD
          }
        val chain =
          if (edge.way.id != incomingWay.id) {
            chainedRampSplit(graph, edge.way, junctionNodeId, mode, incomingBearing)
          } else {
            null
          }
        if (chain != null) {
          // The ramp splits again shortly after: show every leaf as one option of this decision.
          return@flatMap chain.leaves.map { leaf ->
            val world = chain.rampPoints + leaf.points.drop(1)
            RoadBranch(
              badgeId = "${featureIndex}${'A' + badgeIdx++}",
              wayId = leaf.way.id,
              name = BilingualName.fromOsmTags(leaf.way.tags),
              leadsTo = BilingualName.destinationFromOsmTags(leaf.way.tags),
              distanceMeters = distance,
              status = edge.status,
              relativeDirection = relDir,
              bearingDeltaDeg = edge.bearingDelta,
              worldPoints = world,
              localPoints = world.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
              osmTags = leaf.tags,
              departurePoint = junctionPoint,
              isMainContinuation = false,
              thenDirection = leaf.thenDirection,
            )
          }
        }
        listOf(
          RoadBranch(
            badgeId = "${featureIndex}${'A' + badgeIdx++}",
            wayId = edge.way.id,
            name = BilingualName.fromOsmTags(edge.way.tags),
            leadsTo = BilingualName.destinationFromOsmTags(edge.way.tags),
            distanceMeters = distance,
            status = edge.status,
            relativeDirection = relDir,
            bearingDeltaDeg = edge.bearingDelta,
            worldPoints = edge.worldPoints,
            localPoints = edge.worldPoints.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
            osmTags = edge.way.tags,
            departurePoint = junctionPoint,
            isMainContinuation = false,
          ),
        )
      }

    val mainOut =
      mainContinuationEdge?.worldPoints
        ?: if (hasStraight && straightEdge != null) straightEdge.worldPoints else emptyList()

    val forkMainName =
      if (outcome.type == FeatureType.FORK && mainContinuationEdge != null) {
        val candName = BilingualName.fromOsmTags(mainContinuationEdge.way.tags)
        if (candName.hasAny) candName
        else BilingualName.fromOsmTags(incomingWay.tags).takeIf { it.hasAny }
          ?: BilingualName(arabic = "الطريق الرئيسي", english = "Main", ref = null)
      } else {
        null
      }

    return RoadFeature(
      index = featureIndex,
      type = outcome.type,
      distanceMeters = distance,
      anchor = junctionPoint,
      anchorNodeId = junctionNodeId,
      incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
      incomingWorldPoints = incomingWorld,
      outgoingMainLocalPoints = mainOut.map { GeoMath.projectToHeadingFrame(junctionPoint, incomingBearing, it) },
      outgoingMainWorldPoints = mainOut,
      branches = branches,
      osmTags = incomingWay.tags,
      isFootbridge = hasFootbridge,
      source =
        if (edges.any { it.way.source == GraphDataSource.OVERPASS } || incomingWay.source == GraphDataSource.OVERPASS) {
          GraphDataSource.OVERPASS
        } else {
          incomingWay.source
        },
      ruleId = outcome.ruleId,
      confidence = outcome.confidence,
      forkMainName = forkMainName,
      lanes = parseLanesFor(incomingWay.tags, incomingForward),
    )
  }

  private fun classifyFeatureOutcome(
    hasOsmRoundabout: Boolean,
    geomCycleId: Int?,
    visitedRoundaboutCycles: Set<Int>,
    hasCulDeSacLoop: Boolean,
    nodeTags: OsmTags?,
    hasFootbridge: Boolean,
    hasFootpath: Boolean,
    incomingIsLink: Boolean,
    includeCurrentAhead: Boolean,
    linkEdges: List<RawEdge>,
    nonLinkEdges: List<RawEdge>,
    edges: List<RawEdge>,
    straightEdge: RawEdge?,
    hasStraight: Boolean,
    hasService: Boolean,
    hasUTurn: Boolean,
  ): ClassificationOutcome? {
    // Roundabouts
    if (hasOsmRoundabout) {
      if (geomCycleId != null && geomCycleId in visitedRoundaboutCycles) return null
      return ClassificationOutcome(FeatureType.ROUNDABOUT, "osm_junction_roundabout", 1.0, geomCycleId)
    }
    if (geomCycleId != null) {
      if (geomCycleId in visitedRoundaboutCycles) return null
      return ClassificationOutcome(FeatureType.ROUNDABOUT, "geom_tile_roundabout", 0.85, geomCycleId)
    }
    if (nodeTags?.highway?.lowercase() == "mini_roundabout") {
      return ClassificationOutcome(FeatureType.MINI_ROUNDABOUT, "osm_mini_roundabout", 0.98)
    }

    // Cul-de-sac terminal loop
    if (hasCulDeSacLoop && edges.size <= 2) {
      return ClassificationOutcome(FeatureType.CUL_DE_SAC, "geom_cul_de_sac_loop", 0.86)
    }

    // Footbridge / Footpath
    if (hasFootbridge) {
      return ClassificationOutcome(FeatureType.FOOTBRIDGE, "osm_footbridge", 0.95)
    }
    if (hasFootpath && edges.none { it.way.tags.highway !in WALKING_PATH_HIGHWAYS && !it.isContinuationOfCurrentWay }) {
      return ClassificationOutcome(FeatureType.FOOTPATH, "osm_footpath", 0.94)
    }

    // Ramps:
    // 1. User is on a link and it ends at a non-link road ahead => MERGE
    if (incomingIsLink && !includeCurrentAhead && nonLinkEdges.isNotEmpty()) {
      return ClassificationOutcome(FeatureType.MERGE, "ramp_link_merge_into_main", 0.93)
    }

    // 2. Link edge at a junction on the user's path:
    if (linkEdges.isNotEmpty()) {
      val knownLink =
        linkEdges.firstOrNull {
          val eff = it.way.tags.effectiveOneway()
          eff == "yes" || eff == "-1"
        }
      if (knownLink != null) {
        return if (knownLink.status == BranchStatus.OPEN) {
          ClassificationOutcome(FeatureType.OFF_RAMP, "ramp_off", 0.94)
        } else {
          ClassificationOutcome(FeatureType.ON_RAMP, "ramp_on", 0.94)
        }
      }
      // If link direction is unknown -> do NOT default to OFF_RAMP; keep Unverified branch status & classify by geometry
    }

    val confScale = if (linkEdges.isNotEmpty()) 0.72 else 1.0
    val suffix = if (linkEdges.isNotEmpty()) "_unverified_link" else ""

    return when {
      edges.size >= 4 -> ClassificationOutcome(FeatureType.MULTI_WAY, "junc_multi_way$suffix", 0.92 * confScale)
      edges.size == 3 -> ClassificationOutcome(FeatureType.FOUR_WAY, "junc_four_way$suffix", 0.95 * confScale)
      edges.size == 2 && !hasStraight -> {
        val deltas = edges.map { abs(it.bearingDelta) }
        when {
          deltas.all { it in 22.0..70.0 } ->
            ClassificationOutcome(FeatureType.FORK, "geom_fork$suffix", 0.88 * confScale)
          deltas.any { it > 70.0 } ->
            ClassificationOutcome(FeatureType.T_JUNCTION, "geom_t_junction$suffix", 0.90 * confScale)
          else ->
            ClassificationOutcome(FeatureType.Y_JUNCTION, "geom_y_junction$suffix", 0.84 * confScale)
        }
      }
      edges.size == 2 && hasStraight -> {
        val side = edges.firstOrNull { it != straightEdge }
        when {
          side != null && abs(side.bearingDelta) in 18.0..58.0 -> {
            if (side.status == BranchStatus.BLOCKED) {
              ClassificationOutcome(FeatureType.MERGE, "geom_merge$suffix", 0.82 * confScale)
            } else {
              ClassificationOutcome(FeatureType.FORK, "geom_fork$suffix", 0.85 * confScale)
            }
          }
          hasService -> ClassificationOutcome(FeatureType.SERVICE_ROAD, "osm_service_road$suffix", 0.90 * confScale)
          hasUTurn -> ClassificationOutcome(FeatureType.U_TURN, "geom_u_turn$suffix", 0.88 * confScale)
          else -> ClassificationOutcome(FeatureType.T_JUNCTION, "geom_t_junction$suffix", 0.92 * confScale)
        }
      }
      hasUTurn -> ClassificationOutcome(FeatureType.U_TURN, "geom_u_turn$suffix", 0.88 * confScale)
      hasService -> ClassificationOutcome(FeatureType.SERVICE_ROAD, "osm_service_road$suffix", 0.90 * confScale)
      else -> ClassificationOutcome(FeatureType.Y_JUNCTION, "geom_y_fallback$suffix", 0.70 * confScale)
    }
  }

  private fun detectGradeSeparatedCrossings(
    graph: RoadGraph,
    tracedSegments: List<TracedSegment>,
    maxLookahead: Double,
    existingFeatures: MutableList<RoadFeature>,
  ) {
    if (tracedSegments.isEmpty()) return

    var cMinLat = 90.0
    var cMaxLat = -90.0
    var cMinLon = 180.0
    var cMaxLon = -180.0
    var anyUserNonZeroLayer = false
    for (seg in tracedSegments) {
      if (effectiveLayer(seg.way.tags) != 0) anyUserNonZeroLayer = true
      if (seg.p1.lat < cMinLat) cMinLat = seg.p1.lat
      if (seg.p1.lat > cMaxLat) cMaxLat = seg.p1.lat
      if (seg.p2.lat < cMinLat) cMinLat = seg.p2.lat
      if (seg.p2.lat > cMaxLat) cMaxLat = seg.p2.lat
      if (seg.p1.lon < cMinLon) cMinLon = seg.p1.lon
      if (seg.p1.lon > cMaxLon) cMaxLon = seg.p1.lon
      if (seg.p2.lon < cMinLon) cMinLon = seg.p2.lon
      if (seg.p2.lon > cMaxLon) cMaxLon = seg.p2.lon
    }
    cMinLat -= 0.0006
    cMaxLat += 0.0006
    cMinLon -= 0.0006
    cMaxLon += 0.0006

    val candidateCrossingWays =
      graph.ways.values.filter { w ->
        if (w.points.size < 2) return@filter false
        if (!anyUserNonZeroLayer && w.tags.layer == null && w.tags.bridge == null && w.tags.tunnel == null) {
          return@filter false
        }
        val hw = w.tags.highway?.lowercase() ?: return@filter false
        if (hw == "proposed" || hw == "abandoned" || hw == "razed") return@filter false
        var wMinLat = 90.0
        var wMaxLat = -90.0
        var wMinLon = 180.0
        var wMaxLon = -180.0
        for (p in w.points) {
          if (p.lat < wMinLat) wMinLat = p.lat
          if (p.lat > wMaxLat) wMaxLat = p.lat
          if (p.lon < wMinLon) wMinLon = p.lon
          if (p.lon > wMaxLon) wMaxLon = p.lon
        }
        !(wMaxLat < cMinLat || wMinLat > cMaxLat || wMaxLon < cMinLon || wMinLon > cMaxLon)
      }

    for (seg in tracedSegments) {
      val userLayer = effectiveLayer(seg.way.tags)
      val segNodes = seg.way.nodeIds.toHashSet()
      val sMinLat = minOf(seg.p1.lat, seg.p2.lat) - 0.0005
      val sMaxLat = maxOf(seg.p1.lat, seg.p2.lat) + 0.0005
      val sMinLon = minOf(seg.p1.lon, seg.p2.lon) - 0.0005
      val sMaxLon = maxOf(seg.p1.lon, seg.p2.lon) + 0.0005

      for (other in candidateCrossingWays) {
        if (other.id == seg.way.id) continue
        val otherLayer = effectiveLayer(other.tags)
        if (otherLayer == userLayer) continue

        // Fast bbox check
        var oMinLat = 90.0
        var oMaxLat = -90.0
        var oMinLon = 180.0
        var oMaxLon = -180.0
        for (p in other.points) {
          if (p.lat < oMinLat) oMinLat = p.lat
          if (p.lat > oMaxLat) oMaxLat = p.lat
          if (p.lon < oMinLon) oMinLon = p.lon
          if (p.lon > oMaxLon) oMaxLon = p.lon
        }
        if (oMaxLat < sMinLat || oMinLat > sMaxLat || oMaxLon < sMinLon || oMinLon > sMaxLon) continue

        val sharedNodes = segNodes.intersect(other.nodeIds.toHashSet())

        for (k in 0 until other.points.lastIndex) {
          val b1 = other.points[k]
          val b2 = other.points[k + 1]
          val inter = segmentIntersection(seg.p1, seg.p2, b1, b2) ?: continue
          val (t, _, crossPt) = inter

          // Must NOT cross at a shared node
          val crossesAtSharedNode =
            sharedNodes.any { sn ->
              val sp = graph.nodes[sn]?.point ?: return@any false
              GeoMath.haversineMeters(crossPt, sp) < 3.0
            }
          if (crossesAtSharedNode) continue

          val dist = seg.cumDistAtP1 + t * seg.segLenMeters
          if (dist < 2.0 || dist > maxLookahead) continue

          val isAbove = otherLayer > userLayer
          val fType = if (isAbove) FeatureType.OVERPASS_ABOVE else FeatureType.UNDERPASS_BELOW

          // Deduplicate parallel dual-carriageway decks within 22m
          val dup = existingFeatures.any { it.type == fType && abs(it.distanceMeters - dist) < 22.0 }
          if (dup) continue

          val incomingWorld = sliceWorldPath(seg.way, seg.idx1, seg.forward, takeBack = true, maxMeters = 45.0) + crossPt
          val outgoingWorld = listOf(crossPt) + sliceWorldPath(seg.way, seg.idx1, seg.forward, takeBack = false, maxMeters = 45.0)

          val otherForwardEnd = GeoMath.offsetPoint(crossPt, GeoMath.bearingDeg(b1, b2), 35.0)
          val otherBackEnd = GeoMath.offsetPoint(crossPt, GeoMath.bearingDeg(b2, b1), 35.0)
          val crossLocal =
            listOf(otherBackEnd, crossPt, otherForwardEnd).map {
              GeoMath.projectToHeadingFrame(crossPt, seg.bearingDeg, it)
            }

          existingFeatures +=
            RoadFeature(
              index = existingFeatures.size + 1,
              type = fType,
              distanceMeters = dist,
              anchor = crossPt,
              anchorNodeId = other.id,
              incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(crossPt, seg.bearingDeg, it) },
              incomingWorldPoints = incomingWorld,
              outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(crossPt, seg.bearingDeg, it) },
              outgoingMainWorldPoints = outgoingWorld,
              branches = emptyList(),
              osmTags = other.tags,
              isBridge = isAbove,
              isTunnel = !isAbove && other.tags.tunnel != null && other.tags.tunnel != "no",
              source = if (other.source == GraphDataSource.OVERPASS) GraphDataSource.OVERPASS else seg.way.source,
              ruleId = if (isAbove) "grade_overpass_above" else "grade_underpass_below",
              confidence = 0.92,
              crossingLocalPoints = crossLocal,
            )
          break
        }
      }
    }
  }

  internal data class RampLeaf(
    val way: OsmWay,
    val points: List<GeoPoint>,
    val tags: OsmTags,
    val thenDirection: RelativeDirection,
  )

  internal data class ChainedRamp(val endNodeId: Long, val rampPoints: List<GeoPoint>, val leaves: List<RampLeaf>)

  /**
   * A short oneway non-link road that leaves [fromNodeId] and splits again within 150 m (Al-Azhar tunnel portal).
   * Returns the leaf options, or null when [ramp] is not such a ramp. Shared by the junction and pass-by code.
   */
  internal fun chainedRampSplit(
    graph: RoadGraph,
    ramp: OsmWay,
    fromNodeId: Long,
    mode: TravelMode,
    incomingBearing: Double,
  ): ChainedRamp? {
    if (ramp.points.size < 2 || ramp.nodeIds.size != ramp.points.size) return null
    if (ramp.tags.effectiveOneway().let { it != "yes" && it != "-1" }) return null
    val hw = ramp.tags.highway?.lowercase() ?: return null
    if (hw !in setOf("motorway", "trunk", "primary", "secondary", "tertiary")) return null
    if (GeoMath.polylineLengthMeters(ramp.points) > 150.0) return null
    val fromStart = ramp.nodeIds.first() == fromNodeId
    if (!fromStart && ramp.nodeIds.last() != fromNodeId) return null
    if (evaluateBranchStatus(ramp, fromStart, mode) == BranchStatus.BLOCKED) return null
    val endId = if (fromStart) ramp.nodeIds.last() else ramp.nodeIds.first()
    if (endId == fromNodeId) return null
    val rampPts = if (fromStart) ramp.points else ramp.points.reversed()
    // Gate shared by junction and pass-by code: must diverge 15-60 deg from the travel direction.
    if (GeoMath.absAngleDiff(incomingBearing, GeoMath.bearingDeg(rampPts[0], rampPts[1])) !in 15.0..60.0) return null
    val rampEndBrg = GeoMath.bearingDeg(rampPts[rampPts.lastIndex - 1], rampPts.last())
    val leaves = ArrayList<RampLeaf>()
    for (wid in graph.nodeToWays[endId].orEmpty()) {
      if (wid == ramp.id) continue
      val w = graph.ways[wid] ?: continue
      if (w.nodeIds.size != w.points.size || !isRelevantForMode(w, mode)) continue
      w.nodeIds.forEachIndexed { idx, nid ->
        if (nid != endId) return@forEachIndexed
        for (fwd in listOf(true, false)) {
          if (fwd && idx + 1 >= w.points.size) continue
          if (!fwd && idx == 0) continue
          if (evaluateBranchStatus(w, fwd, mode) == BranchStatus.BLOCKED) continue
          val pts = sliceWorldPath(w, idx, fwd, takeBack = false, maxMeters = 65.0)
          if (pts.size < 2) continue
          val d = GeoMath.signedAngleDelta(rampEndBrg, GeoMath.bearingDeg(pts[0], pts[1]))
          val then =
            when {
              d < -18.0 -> RelativeDirection.LEFT
              d > 18.0 -> RelativeDirection.RIGHT
              else -> RelativeDirection.AHEAD
            }
          // Tunnel/layer tags on the leaf, or on a way joined within 100 m of the split, apply to the option.
          var tags = w.tags
          if (tags.tunnel.isNullOrBlank() || tags.tunnel == "no") {
            var walked = 0.0
            var i = idx
            val step = if (fwd) 1 else -1
            while (i in w.points.indices && walked <= 100.0) {
              val tw =
                graph.nodeToWays[w.nodeIds[i]].orEmpty().firstNotNullOfOrNull { id ->
                  graph.ways[id]?.takeIf { it.id != w.id && it.id != ramp.id && !it.tags.tunnel.isNullOrBlank() && it.tags.tunnel != "no" }
                }
              if (tw != null) {
                tags = tags.copy(tunnel = tw.tags.tunnel, layer = tags.layer ?: tw.tags.layer)
                break
              }
              if (i + step !in w.points.indices) break
              walked += GeoMath.haversineMeters(w.points[i], w.points[i + step])
              i += step
            }
          }
          leaves += RampLeaf(w, pts, tags, then)
        }
      }
    }
    return if (leaves.size >= 2) ChainedRamp(endId, rampPts, leaves) else null
  }

  /** True when [way] is a chained ramp touching [userWay], or one of that ramp's leaf options. */
  internal fun isChainedRampPart(
    graph: RoadGraph,
    way: OsmWay,
    userWay: OsmWay,
    mode: TravelMode,
    travelBearingAt: (OsmWay, GeoPoint) -> Double?,
  ): Boolean {
    if (way.id == userWay.id) return false
    val userNodes = userWay.nodeIds.toSet()
    fun rampFrom(r: OsmWay): ChainedRamp? =
      r.nodeIds.firstOrNull { it in userNodes }?.let { n ->
        val pt = graph.nodes[n]?.point ?: return@let null
        val brg = travelBearingAt(userWay, pt) ?: return@let null
        chainedRampSplit(graph, r, n, mode, brg)
      }
    if (rampFrom(way) != null) return true
    for (nid in way.nodeIds) {
      for (rid in graph.nodeToWays[nid].orEmpty()) {
        val r = graph.ways[rid]?.takeIf { it.id != way.id && it.id != userWay.id } ?: continue
        val chain = rampFrom(r) ?: continue
        if (chain.endNodeId == nid && chain.leaves.any { it.way.id == way.id }) return true
      }
    }
    return false
  }

  /** Bearing of a oneway [way] in its travel direction at node index [idx]. */
  private fun directedBearingAtIndex(way: OsmWay, idx: Int): Double? {
    val fwd = way.tags.effectiveOneway() == "yes"
    val pts = way.points
    val (a, b) =
      if (fwd) {
        if (idx + 1 < pts.size) pts[idx] to pts[idx + 1] else if (idx > 0) pts[idx - 1] to pts[idx] else return null
      } else {
        if (idx > 0) pts[idx] to pts[idx - 1] else if (idx + 1 < pts.size) pts[idx + 1] to pts[idx] else return null
      }
    return GeoMath.bearingDeg(a, b)
  }

  /**
   * [other] (at node [atNodeId]) is the opposite carriageway of [userWay]: oneway, antiparallel (>= 150 deg) to
   * [userBrg], same name/ref or (one side unnamed and within [unnamedMaxLateral]). Shared by median and flyover U-turns.
   */
  private fun isOppositeCarriageway(
    userWay: OsmWay,
    userBrg: Double,
    other: OsmWay,
    atNodeId: Long,
    lateral: Double,
    unnamedMaxLateral: Double,
    mode: TravelMode,
  ): Boolean {
    if (other.id == userWay.id || other.nodeIds.size != other.points.size || !isRelevantForMode(other, mode)) return false
    if (other.tags.effectiveOneway().let { it != "yes" && it != "-1" }) return false
    val otherBrg = directedBearingAtIndex(other, other.nodeIds.indexOf(atNodeId)) ?: return false
    if (GeoMath.absAngleDiff(userBrg, otherBrg) < 150.0) return false
    return sameRoadIdentityForDivided(userWay.tags, other.tags) ||
      ((!hasAnyNameOrRef(userWay.tags) || !hasAnyNameOrRef(other.tags)) && lateral <= unnamedMaxLateral)
  }

  private fun isGradeSeparatedWay(w: OsmWay): Boolean =
    (w.tags.bridge != null && w.tags.bridge != "no") || (w.tags.layer?.trim()?.toIntOrNull()?.let { it != 0 } == true)

  /**
   * Follows the branch [first] leaving [junctionNodeId] of oneway [userWay]: <= 6 ways, <= 1.2 km, at least one
   * bridge/layer way, ending on the opposite carriageway within 250 m. Returns the ids of the chain ways, or null.
   * Shared by junction classification (flyover_u_turn) and pass-by exclusion.
   */
  internal fun flyoverUTurnChain(
    graph: RoadGraph,
    userWay: OsmWay,
    userBrg: Double,
    junctionNodeId: Long,
    first: OsmWay,
    mode: TravelMode,
  ): Set<Long>? {
    if (userWay.tags.effectiveOneway().let { it != "yes" && it != "-1" } || userWay.points.size < 2) return null
    fun lateralToUser(p: GeoPoint): Double =
      userWay.points.zipWithNext().minOf { (a, b) -> GeoMath.projectPointOnSegment(p, a, b).distanceMeters }

    fun dfs(way: OsmWay, fromId: Long, depth: Int, len: Double, grade: Boolean, path: Set<Long>): Set<Long>? {
      if (depth > 6 || way.nodeIds.size != way.points.size) return null
      for (idx in way.nodeIds.indices) {
        if (way.nodeIds[idx] != fromId) continue
        for (fwd in listOf(true, false)) {
          if (fwd && idx + 1 >= way.points.size) continue
          if (!fwd && idx == 0) continue
          if (evaluateBranchStatus(way, fwd, mode) == BranchStatus.BLOCKED) continue
          val pts = if (fwd) way.points.subList(idx, way.points.size) else way.points.subList(0, idx + 1).reversed()
          val newLen = len + GeoMath.polylineLengthMeters(pts)
          if (newLen > 1200.0) continue
          val g = grade || isGradeSeparatedWay(way)
          val endId = if (fwd) way.nodeIds.last() else way.nodeIds.first()
          val newPath = path + way.id
          val lateral = lateralToUser(pts.last())
          for (oid in graph.nodeToWays[endId].orEmpty()) {
            if (oid in newPath || oid == userWay.id) continue
            val o = graph.ways[oid] ?: continue
            if (g && lateral <= 250.0 && isOppositeCarriageway(userWay, userBrg, o, endId, lateral, 40.0, mode)) return newPath
          }
          for (oid in graph.nodeToWays[endId].orEmpty()) {
            if (oid in newPath || oid == userWay.id) continue
            val o = graph.ways[oid] ?: continue
            if (!isRelevantForMode(o, mode)) continue
            dfs(o, endId, depth + 1, newLen, g, newPath)?.let { return it }
          }
        }
      }
      return null
    }
    return dfs(first, junctionNodeId, 1, 0.0, false, emptySet())
  }

  /**
   * Short connector from [userWay] (oneway carriageway) across a median to the antiparallel oneway carriageway
   * of the same divided road. Shared by U-turn classification and pass-by street exclusion.
   */
  internal fun isMedianUTurnConnector(
    graph: RoadGraph,
    connector: OsmWay,
    userWay: OsmWay,
    mode: TravelMode,
    junctionNodeId: Long? = null,
  ): Boolean {
    if (connector.id == userWay.id || connector.points.size < 2 || connector.nodeIds.size != connector.points.size) return false
    if (userWay.nodeIds.size != userWay.points.size) return false
    if (userWay.tags.effectiveOneway().let { it != "yes" && it != "-1" }) return false
    if (GeoMath.polylineLengthMeters(connector.points) > 85.0) return false
    val first = connector.nodeIds.first()
    val last = connector.nodeIds.last()
    val joints =
      listOf(first, last).distinct().filter { it in userWay.nodeIds && (junctionNodeId == null || it == junctionNodeId) }
    for (j in joints) {
      val fromStart = j == first
      // Must be enterable from our carriageway (connector's own oneway).
      if (evaluateBranchStatus(connector, fromStart, mode) == BranchStatus.BLOCKED) continue
      val userIdx = userWay.nodeIds.indexOf(j)
      val userBrg = directedBearingAtIndex(userWay, userIdx) ?: continue
      val jPt = userWay.points[userIdx]
      val awayPt = if (fromStart) connector.points[1] else connector.points[connector.points.lastIndex - 1]
      if (GeoMath.absAngleDiff(userBrg, GeoMath.bearingDeg(jPt, awayPt)) < 45.0) continue
      val farIdx = if (fromStart) connector.nodeIds.lastIndex else 0
      val farId = connector.nodeIds[farIdx]
      if (farId == j) continue
      val lateral = GeoMath.haversineMeters(jPt, connector.points[farIdx])
      for (otherId in graph.nodeToWays[farId].orEmpty()) {
        if (otherId == connector.id || otherId == userWay.id) continue
        val other = graph.ways[otherId] ?: continue
        if (isOppositeCarriageway(userWay, userBrg, other, farId, lateral, 40.0, mode)) return true
      }
    }
    return false
  }

  private fun isNearUnloadedOrPendingTileBorder(
    pt: GeoPoint,
    graph: RoadGraph,
    currentWayId: Long? = null,
    missingTileKeysOut: MutableSet<String>? = null,
  ): Boolean {
    // 1) If ANY other way has an endpoint within 3.0 m of this endpoint -> treat as unsnapped continuation, never dead end.
    val degEps = 0.0001
    for ((wid, w) in graph.ways) {
      if (wid == currentWayId || w.points.isEmpty()) continue
      val first = w.points.first()
      if (abs(first.lat - pt.lat) <= degEps && abs(first.lon - pt.lon) <= degEps &&
        GeoMath.haversineMeters(pt, first) <= 3.0
      ) {
        return true
      }
      val last = w.points.last()
      if (abs(last.lat - pt.lat) <= degEps && abs(last.lon - pt.lon) <= degEps &&
        GeoMath.haversineMeters(pt, last) <= 3.0
      ) {
        return true
      }
    }

    val loaded = graph.loadedTiles
    if (loaded.isEmpty()) {
      // Overpass-only graph with no tile bounds: allow unless tile-backed without planarization
      return (graph.source == GraphDataSource.TILES || graph.source == GraphDataSource.MERGED) && !graph.hasBeenPlanarized
    }

    // 2) Planarization must have run before emitting DEAD_END on tile-backed graphs
    if (!graph.hasBeenPlanarized) {
      return true
    }

    val loadedByKey = loaded.associateBy { "${it.z}_${it.x}_${it.y}" }
    // Find tile containing endpoint
    val ownTile =
      loaded.firstOrNull { b ->
        pt.lat in (b.south - 0.0001)..(b.north + 0.0001) &&
          GeoMath.unwrapLonDelta(pt.lon - b.west) >= -0.0001 &&
          GeoMath.unwrapLonDelta(b.east - pt.lon) >= -0.0001
      } ?: return true

    // 3) All 8 neighbors around endpoint's tile must be loaded
    val nTiles = 1 shl ownTile.z
    var anyNeighborMissing = false
    for (dy in -1..1) {
      for (dx in -1..1) {
        if (dx == 0 && dy == 0) continue
        val ny = ownTile.y + dy
        if (ny < 0 || ny >= nTiles) continue
        val nx = (ownTile.x + dx + nTiles) % nTiles
        val nKey = "${ownTile.z}_${nx}_${ny}"
        if (nKey !in loadedByKey) {
          anyNeighborMissing = true
          missingTileKeysOut?.add(nKey)
        }
      }
    }
    if (anyNeighborMissing) return true

    // 4) Endpoint must lie at least 30 m inside the loaded-tile union outer perimeter
    val interiorThresholdM = 30.0
    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minWest = Double.MAX_VALUE
    var maxEast = -Double.MAX_VALUE
    for (t in loaded) {
      if (t.south < minLat) minLat = t.south
      if (t.north > maxLat) maxLat = t.north
      if (t.west < minWest) minWest = t.west
      if (t.east > maxEast) maxEast = t.east
    }
    val dUnionWest = GeoMath.haversineMeters(pt, GeoPoint(pt.lat, minWest))
    val dUnionEast = GeoMath.haversineMeters(pt, GeoPoint(pt.lat, maxEast))
    val dUnionNorth = GeoMath.haversineMeters(pt, GeoPoint(maxLat, pt.lon))
    val dUnionSouth = GeoMath.haversineMeters(pt, GeoPoint(minLat, pt.lon))
    if (minOf(dUnionWest, dUnionEast, dUnionNorth, dUnionSouth) < interiorThresholdM) {
      return true
    }

    // Also check individual loaded tile edges within 30m that lack an adjacent loaded tile
    for (tile in loaded) {
      if (pt.lat < tile.south - 0.0005 || pt.lat > tile.north + 0.0005 ||
        pt.lon < tile.west - 0.0005 || pt.lon > tile.east + 0.0005
      ) {
        continue
      }
      val nInt = 1 shl tile.z
      val dW = GeoMath.haversineMeters(pt, GeoPoint(pt.lat, tile.west))
      val dE = GeoMath.haversineMeters(pt, GeoPoint(pt.lat, tile.east))
      val dN = GeoMath.haversineMeters(pt, GeoPoint(tile.north, pt.lon))
      val dS = GeoMath.haversineMeters(pt, GeoPoint(tile.south, pt.lon))
      if (dW <= interiorThresholdM && "${tile.z}_${(tile.x - 1 + nInt) % nInt}_${tile.y}" !in loadedByKey) return true
      if (dE <= interiorThresholdM && "${tile.z}_${(tile.x + 1) % nInt}_${tile.y}" !in loadedByKey) return true
      if (dN <= interiorThresholdM && tile.y > 0 && "${tile.z}_${tile.x}_${tile.y - 1}" !in loadedByKey) return true
      if (dS <= interiorThresholdM && tile.y < nInt - 1 && "${tile.z}_${tile.x}_${tile.y + 1}" !in loadedByKey) return true
    }
    return false
  }

  private fun isTerminalLoopUnder25m(points: List<GeoPoint>): Boolean {
    if (points.size < 5) return false
    val endPt = points.last()
    val startPt = points.first()
    // Check tail loop at end or start
    for (tail in listOf(points.takeLast(16), points.take(16))) {
      if (tail.size < 5) continue
      val tip = tail.last()
      val anchorIdx = (0 until tail.size - 3).firstOrNull { GeoMath.haversineMeters(tip, tail[it]) < 14.0 }
      if (anchorIdx != null) {
        val loopPts = tail.subList(anchorIdx, tail.size)
        val cLat = loopPts.map { it.lat }.average()
        val cLon = loopPts.map { it.lon }.average()
        val centroid = GeoPoint(cLat, cLon)
        val meanR = loopPts.map { GeoMath.haversineMeters(centroid, it) }.average()
        if (meanR in 3.0..25.0) return true
      }
    }
    if (GeoMath.haversineMeters(startPt, endPt) < 12.0 && points.size >= 5) {
      val centroid = GeoPoint(points.map { it.lat }.average(), points.map { it.lon }.average())
      val meanR = points.map { GeoMath.haversineMeters(centroid, it) }.average()
      if (meanR in 3.0..25.0) return true
    }
    return false
  }

  private data class TopoEdge(
    val id: Int,
    val u: Long,
    val v: Long,
    val wayId: Long,
    val points: List<GeoPoint>,
    val lengthMeters: Double,
  )

  private data class RoundaboutCycleInfo(
    val roundaboutNodeToCycle: Map<Long, Int>,
    val culDeSacLoopNodes: Set<Long>,
  )

  /**
   * Detects geometric roundabouts (3-12 edges, total length 25-400m, all turning same direction,
   * mean radius 8-60m, 3+ attached external roads) and cul-de-sac loops (radius < 25m, 1 stem road).
   */
  private fun detectGeometricCycles(graph: RoadGraph): RoundaboutCycleInfo =
    detectGeometricCyclesLocal(graph, center = null, maxRadiusMeters = Double.MAX_VALUE, deadlineNs = Long.MAX_VALUE)

  private fun detectGeometricCyclesLocal(
    graph: RoadGraph,
    center: GeoPoint?,
    maxRadiusMeters: Double,
    deadlineNs: Long,
    spatialIndex: SpatialGraphIndex? = null,
  ): RoundaboutCycleInfo {
    val cycleCacheKey =
      if (center == null) {
        CycleCacheKey(
          fetchedAtMs = graph.fetchedAtMs,
          wayCount = graph.ways.size,
          nodeCount = graph.nodes.size,
          source = graph.source,
          waysSignatureHash = computeWaysSignatureHash(graph),
          hasBeenPlanarized = graph.hasBeenPlanarized,
        )
      } else {
        null
      }
    if (cycleCacheKey != null) {
      synchronized(compositeCacheLock) {
        roundaboutCycleCache[cycleCacheKey]?.let { return it }
      }
    }

    val topoEdges = mutableListOf<TopoEdge>()
    val adj = HashMap<Long, MutableList<TopoEdge>>()
    var edgeIdSeq = 0
    val degPad = if (center != null) ((maxRadiusMeters + 350.0) / 111_000.0) else 180.0
    // Index box = the mid/first-point filter box below (lon pad is 1.3 x degPad degrees).
    val cycleWays =
      if (center == null) graph.ways.values
      else waysInBox(graph, spatialIndex, center.lat - degPad, center.lat + degPad, center.lon - degPad * 1.3, center.lon + degPad * 1.3, 50.0)

    for (way in cycleWays) {
      val hw = way.tags.highway?.lowercase() ?: continue
      if (hw in NON_DRIVING_HIGHWAYS) continue
      if (way.nodeIds.size < 2 || way.points.size != way.nodeIds.size) continue
      if (center != null) {
        val mid = way.points[way.points.size / 2]
        if (abs(mid.lat - center.lat) > degPad && abs(way.points.first().lat - center.lat) > degPad) continue
        if (abs(GeoMath.unwrapLonDelta(mid.lon - center.lon)) > degPad * 1.3 &&
          abs(GeoMath.unwrapLonDelta(way.points.first().lon - center.lon)) > degPad * 1.3
        ) continue
      }

      var segStart = 0
      for (i in 1 until way.nodeIds.size) {
        val nid = way.nodeIds[i]
        val isSplit = i == way.nodeIds.lastIndex || (graph.nodeToWays[nid]?.size ?: 0) >= 2
        if (isSplit) {
          val u = way.nodeIds[segStart]
          val v = way.nodeIds[i]
          val subPts = way.points.subList(segStart, i + 1)
          val len = GeoMath.polylineLengthMeters(subPts)
          if (len > 0.5 && u != v) {
            val edge = TopoEdge(edgeIdSeq++, u, v, way.id, subPts, len)
            topoEdges += edge
            adj.getOrPut(u) { mutableListOf() }.add(edge)
            adj.getOrPut(v) { mutableListOf() }.add(edge)
          }
          segStart = i
        }
      }
    }

    if (topoEdges.isEmpty()) {
      val emptyRes = RoundaboutCycleInfo(emptyMap(), emptySet())
      if (cycleCacheKey != null) {
        synchronized(compositeCacheLock) {
          roundaboutCycleCache[cycleCacheKey] = emptyRes
        }
      }
      return emptyRes
    }

    val roundaboutNodeToCycle = HashMap<Long, Int>()
    val culDeSacLoopNodes = HashSet<Long>()
    val seenCycleSignatures = HashSet<Long>()
    var cycleSeq = 1

    // Preallocated primitive DFS stack (zero Long/Int boxing during traversal)
    val stackNodes = LongArray(13)
    val stackEdges = arrayOfNulls<TopoEdge>(12)
    val sortedNodes =
      if (center != null) {
        val cLat = center.lat
        val cLon = center.lon
        val cosLat = cos(Math.toRadians(cLat)).coerceAtLeast(0.15)
        adj.keys.sortedBy { nid ->
          val pt = graph.nodes[nid]?.point
          if (pt == null) {
            Double.MAX_VALUE
          } else {
            val dLat = pt.lat - cLat
            val dLon = GeoMath.unwrapLonDelta(pt.lon - cLon) * cosLat
            dLat * dLat + dLon * dLon
          }
        }
      } else {
        adj.keys.sorted()
      }
    val mPerDegLat = 111_320.0
    val maxDfsVisitsPerStart = 256
    val maxStartRadiusM = 180.0
    val maxStartRadiusSq = maxStartRadiusM * maxStartRadiusM

    var checkedStarts = 0
    for (startNode in sortedNodes) {
      if ((checkedStarts++ and 31) == 0 && System.nanoTime() > deadlineNs) break
      val startNeighbors = adj[startNode] ?: continue
      if (startNeighbors.size < 2) continue

      val firstEdge = startNeighbors[0]
      val startPt = if (firstEdge.u == startNode) firstEdge.points.first() else firstEdge.points.last()
      val mPerDegLon = 111_320.0 * cos(Math.toRadians(startPt.lat)).coerceAtLeast(0.15)
      stackNodes[0] = startNode
      var visitsForStart = 0

      fun dfs(curr: Long, depth: Int, accumLen: Double) {
        if (depth >= 12 || visitsForStart >= maxDfsVisitsPerStart) return
        visitsForStart++
        val edges = adj[curr] ?: return
        for (ei in edges.indices) {
          val edge = edges[ei]
          var edgeUsed = false
          for (k in 0 until depth) {
            if (stackEdges[k]?.id == edge.id) {
              edgeUsed = true
              break
            }
          }
          if (edgeUsed) continue

          val next = if (edge.u == curr) edge.v else edge.u
          val nextLen = accumLen + edge.lengthMeters
          if (nextLen > 400.0) continue

          if (next == startNode && depth in 2..11) {
            // Canonical orientation guard: avoid duplicate clockwise/counter-clockwise traversals
            if (nextLen >= 25.0 && stackNodes[1] <= curr) {
              // Fast FNV-1a-like order-independent 64-bit signature of sorted edge IDs
              val edgeIds = IntArray(depth + 1)
              for (k in 0 until depth) edgeIds[k] = stackEdges[k]!!.id
              edgeIds[depth] = edge.id
              edgeIds.sort()
              var sigHash = -3750763034362895579L
              for (eid in edgeIds) {
                sigHash = (sigHash xor eid.toLong()) * 1099511628211L
              }
              if (seenCycleSignatures.add(sigHash)) {
                val cycleNodes = ArrayList<Long>(depth + 1)
                val totalEdges = ArrayList<TopoEdge>(depth + 1)
                for (k in 0..depth) cycleNodes += stackNodes[k]
                for (k in 0 until depth) totalEdges += stackEdges[k]!!
                totalEdges += edge
                val ringPts = buildCycleRingPoints(cycleNodes, totalEdges)
                val geomOk = evaluateCycleGeometry(ringPts)
                if (geomOk != null) {
                  val externalEdges = HashSet<Int>(8)
                  for (cn in cycleNodes) {
                    val incList = adj[cn] ?: continue
                    for (inc in incList) {
                      var inCycle = false
                      for (ce in totalEdges) {
                        if (ce.id == inc.id) {
                          inCycle = true
                          break
                        }
                      }
                      if (!inCycle) externalEdges += inc.id
                    }
                  }
                  if (geomOk.meanRadius in 8.0..60.0 && externalEdges.size >= 3) {
                    val cid = cycleSeq++
                    for (cn in cycleNodes) {
                      roundaboutNodeToCycle[cn] = cid
                    }
                  } else if (geomOk.meanRadius < 25.0 && externalEdges.size <= 1) {
                    culDeSacLoopNodes.addAll(cycleNodes)
                  }
                }
              }
            }
          } else if (next > startNode && depth < 11) {
            var alreadyVisited = false
            for (k in 0..depth) {
              if (stackNodes[k] == next) {
                alreadyVisited = true
                break
              }
            }
            if (alreadyVisited) continue

            val nextPt = if (edge.u == next) edge.points.first() else edge.points.last()
            val dx = GeoMath.unwrapLonDelta(nextPt.lon - startPt.lon) * mPerDegLon
            val dy = (nextPt.lat - startPt.lat) * mPerDegLat
            val distSq = dx * dx + dy * dy
            if (distSq > maxStartRadiusSq) continue
            val straightBack = kotlin.math.sqrt(distSq)
            if (nextLen + straightBack > 405.0) continue

            stackNodes[depth + 1] = next
            stackEdges[depth] = edge
            dfs(next, depth + 1, nextLen)
            stackEdges[depth] = null
          }
        }
      }

      dfs(startNode, 0, 0.0)
    }

    val result = RoundaboutCycleInfo(roundaboutNodeToCycle, culDeSacLoopNodes)
    if (cycleCacheKey != null) {
      synchronized(compositeCacheLock) {
        roundaboutCycleCache[cycleCacheKey] = result
      }
    }
    return result
  }

  private fun buildCycleRingPoints(nodes: List<Long>, edges: List<TopoEdge>): List<GeoPoint> {
    val ring = ArrayList<GeoPoint>(edges.size * 4)
    for (i in edges.indices) {
      val e = edges[i]
      val fromNode = nodes[i]
      val pts = if (e.u == fromNode) e.points else e.points.reversed()
      for (p in pts) {
        if (ring.isEmpty() || GeoMath.haversineMeters(ring.last(), p) > 0.5) {
          ring += p
        }
      }
    }
    if (ring.size >= 2 && GeoMath.haversineMeters(ring.first(), ring.last()) < 0.5) {
      ring.removeAt(ring.lastIndex)
    }
    return ring
  }

  private data class CycleGeomStats(val meanRadius: Double)

  private fun evaluateCycleGeometry(ringPts: List<GeoPoint>): CycleGeomStats? {
    if (ringPts.size < 3) return null
    val turns = ArrayList<Double>(ringPts.size)
    val n = ringPts.size
    for (i in 0 until n) {
      val pPrev = ringPts[(i - 1 + n) % n]
      val pCurr = ringPts[i]
      val pNext = ringPts[(i + 1) % n]
      val b1 = GeoMath.bearingDeg(pPrev, pCurr)
      val b2 = GeoMath.bearingDeg(pCurr, pNext)
      val delta = GeoMath.signedAngleDelta(b1, b2)
      if (abs(delta) >= 2.0) {
        turns += delta
      }
    }
    if (turns.size < 3) return null
    val allPositive = turns.all { it > -4.0 } && turns.any { it > 8.0 }
    val allNegative = turns.all { it < 4.0 } && turns.any { it < -8.0 }
    if (!allPositive && !allNegative) return null

    val cLat = ringPts.map { it.lat }.average()
    val cLon = ringPts.map { it.lon }.average()
    val centroid = GeoPoint(cLat, cLon)
    val radii = ringPts.map { GeoMath.haversineMeters(centroid, it) }
    val meanR = radii.average()
    val minR = radii.minOrNull() ?: 0.0
    if (meanR < 4.0 || minR < meanR * 0.42) return null

    return CycleGeomStats(meanR)
  }

  private fun bboxesOverlap(pts1: List<GeoPoint>, pts2: List<GeoPoint>): Boolean {
    var minLat1 = 90.0
    var maxLat1 = -90.0
    var minLon1 = 180.0
    var maxLon1 = -180.0
    for (p in pts1) {
      if (p.lat < minLat1) minLat1 = p.lat
      if (p.lat > maxLat1) maxLat1 = p.lat
      if (p.lon < minLon1) minLon1 = p.lon
      if (p.lon > maxLon1) maxLon1 = p.lon
    }
    var minLat2 = 90.0
    var maxLat2 = -90.0
    var minLon2 = 180.0
    var maxLon2 = -180.0
    for (p in pts2) {
      if (p.lat < minLat2) minLat2 = p.lat
      if (p.lat > maxLat2) maxLat2 = p.lat
      if (p.lon < minLon2) minLon2 = p.lon
      if (p.lon > maxLon2) maxLon2 = p.lon
    }
    val pad = 0.0002
    return maxLat1 + pad >= minLat2 && minLat1 - pad <= maxLat2 &&
      maxLon1 + pad >= minLon2 && minLon1 - pad <= maxLon2
  }

  /**
   * 2D segment-segment intersection in local meters relative to [a1].
   * Returns (t along a1->a2, u along b1->b2, intersection GeoPoint) or null.
   */
  private fun segmentIntersection(
    a1: GeoPoint,
    a2: GeoPoint,
    b1: GeoPoint,
    b2: GeoPoint,
  ): Triple<Double, Double, GeoPoint>? {
    val refLatRad = Math.toRadians((a1.lat + a2.lat) * 0.5)
    val mLat = 111_132.92
    val mLon = 111_412.84 * cos(refLatRad)

    val ax = 0.0
    val ay = 0.0
    val dx1 = (a2.lon - a1.lon) * mLon
    val dy1 = (a2.lat - a1.lat) * mLat
    val bx = (b1.lon - a1.lon) * mLon
    val by = (b1.lat - a1.lat) * mLat
    val dx2 = (b2.lon - b1.lon) * mLon
    val dy2 = (b2.lat - b1.lat) * mLat

    if (hypot(dx1, dy1) < 0.1 || hypot(dx2, dy2) < 0.1) return null

    val denom = dx1 * dy2 - dy1 * dx2
    if (abs(denom) < 1e-6) return null

    val qpx = bx - ax
    val qpy = by - ay
    val t = (qpx * dy2 - qpy * dx2) / denom
    val u = (qpx * dy1 - qpy * dx1) / denom
    if (t !in 0.0..1.0 || u !in 0.0..1.0) return null

    val interPt =
      GeoPoint(
        lat = a1.lat + (a2.lat - a1.lat) * t,
        lon = a1.lon + (a2.lon - a1.lon) * t,
      )
    return Triple(t, u, interPt)
  }

  private fun hasSameRefOrName(tagsA: OsmTags, tagsB: OsmTags): Boolean {
    val refA = tagsA.ref?.trim()
    val refB = tagsB.ref?.trim()
    if (!refA.isNullOrEmpty() && !refB.isNullOrEmpty() && refA.equals(refB, ignoreCase = true)) return true
    return anyTrimmedNameEquals(tagsA.name, tagsB) ||
      anyTrimmedNameEquals(tagsA.nameEn, tagsB) ||
      anyTrimmedNameEquals(tagsA.nameAr, tagsB)
  }

  private fun anyTrimmedNameEquals(rawA: String?, tagsB: OsmTags): Boolean {
    val a = rawA?.trim()
    if (a.isNullOrEmpty()) return false
    tagsB.name?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    tagsB.nameEn?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    tagsB.nameAr?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    return false
  }

  /** Two ways of one named square / roundabout (OSM splits a ring into several ways with the same name). */
  internal fun isSameNamedSquare(tagsA: OsmTags, tagsB: OsmTags): Boolean =
    (isSquareOrRoundabout(tagsA) || isSquareOrRoundabout(tagsB)) &&
      (anyTrimmedNameEquals(tagsA.name, tagsB) || anyTrimmedNameEquals(tagsA.nameEn, tagsB) || anyTrimmedNameEquals(tagsA.nameAr, tagsB))

  private fun findContinuationWay(
    graph: RoadGraph,
    fromNodeId: Long,
    currentWay: OsmWay,
    incomingBearing: Double,
    visitedWayIds: Set<Long>,
    mode: TravelMode,
  ): NextHop? {
    data class ScoredHop(val hop: NextHop, val cand: ElectronicHorizon.PathCandidate)
    val candidates = mutableListOf<ScoredHop>()
    val wayIds = graph.nodeToWays[fromNodeId].orEmpty()
    val curRank = highwayRank(currentWay.tags.highway)
    val curIsService = currentWay.tags.highway?.lowercase() == "service"

    for (wId in wayIds) {
      val aliasedId = graph.wayAliases[wId]
      if (wId == currentWay.id || wId in visitedWayIds || (aliasedId != null && (aliasedId == currentWay.id || aliasedId in visitedWayIds))) {
        continue
      }
      val way = graph.ways[wId] ?: continue
      if (RoadGraphRepository.areWaysDuplicatePhysicalRoad(way, currentWay)) continue
      if (!isRelevantForMode(way, mode) && !isRoadWorksWay(way)) continue
      val idx = way.nodeIds.indexOf(fromNodeId)
      if (idx < 0) continue

      val hw = way.tags.highway?.lowercase()
      val sameRefOrName = hasSameRefOrName(currentWay.tags, way.tags)

      // Guard: never jump onto a parallel carriageway or frontage road unless it shares same ref/name
      if (!sameRefOrName) {
        if (!curIsService && curRank >= 3 && hw == "service") continue
        if (currentWay.points.size >= 2 && way.points.size >= 2) {
          val overlap = measureParallelOverlap(currentWay.points, way.points, maxLateralMeters = 50.0)
          if (overlap != null && overlap.lateralMeters in 3.0..50.0 &&
            overlap.undirectedBearingDiffDeg < 20.0 && overlap.overlapMeters > 20.0
          ) {
            continue
          }
        }
      }

      fun evalDir(outForward: Boolean, nextIdx: Int) {
        val status = evaluateBranchStatus(way, outgoingForward = outForward, mode = mode)
        if (status == BranchStatus.BLOCKED && !isRoadWorksWay(way)) return
        val brng = GeoMath.bearingDeg(way.points[idx], way.points[nextIdx])
        val angleDiff = GeoMath.absAngleDiff(incomingBearing, brng)
        if (angleDiff >= ElectronicHorizon.MAX_TURN_DEG) return

        val reasons = mutableListOf<String>()
        if (sameRefOrName) reasons += "same_id"
        if (highwayRank(hw) >= curRank) reasons += "same_class"
        if (reasons.isEmpty()) reasons += "straightest"
        val label = "${reasons.joinToString("+")} d=${angleDiff.toInt()}°"
        candidates += ScoredHop(NextHop(way, idx, outForward, label), ElectronicHorizon.PathCandidate(sameRefOrName, highwayRank(hw), angleDiff))
      }

      if (idx + 1 < way.points.size) evalDir(outForward = true, nextIdx = idx + 1)
      if (idx - 1 >= 0) evalDir(outForward = false, nextIdx = idx - 1)
    }

    val bestIdx = ElectronicHorizon.chooseMostProbable(curRank, candidates.map { it.cand }) ?: return null
    val best = candidates[bestIdx]
    val reason =
      if (candidates.size > 1) {
        "${best.hop.reason} (beat ${candidates.size - 1} fork)"
      } else {
        best.hop.reason
      }
    return best.hop.copy(reason = reason)
  }

  private fun sliceWorldPath(
    way: OsmWay,
    fromIdx: Int,
    forward: Boolean,
    takeBack: Boolean,
    maxMeters: Double,
  ): List<GeoPoint> {
    val step =
      when {
        forward && !takeBack -> 1
        forward && takeBack -> -1
        !forward && !takeBack -> -1
        else -> 1
      }
    val pts = mutableListOf<GeoPoint>()
    var i = fromIdx
    var dist = 0.0
    var prev: GeoPoint? = null
    while (i in way.points.indices) {
      val curr = way.points[i]
      if (prev != null) {
        dist += GeoMath.haversineMeters(prev, curr)
      }
      pts += curr
      if (dist >= maxMeters) break
      prev = curr
      i += step
    }
    return if (takeBack) pts.reversed() else pts
  }

  private fun buildPointFeature(
    index: Int,
    type: FeatureType,
    distance: Double,
    anchor: GeoPoint,
    nodeId: Long?,
    headingDeg: Double,
    incomingWorld: List<GeoPoint>,
    outgoingWorld: List<GeoPoint>,
    tags: OsmTags,
    isBridge: Boolean = false,
    isTunnel: Boolean = false,
    isFootbridge: Boolean = false,
    isCrosswalk: Boolean = false,
    source: GraphDataSource = GraphDataSource.OVERPASS,
    ruleId: String = "",
    confidence: Double = 1.0,
  ): RoadFeature {
    return RoadFeature(
      index = index,
      type = type,
      distanceMeters = distance,
      anchor = anchor,
      anchorNodeId = nodeId,
      incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(anchor, headingDeg, it) },
      incomingWorldPoints = incomingWorld,
      outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(anchor, headingDeg, it) },
      outgoingMainWorldPoints = outgoingWorld,
      branches = emptyList(),
      osmTags = tags,
      isBridge = isBridge,
      isTunnel = isTunnel,
      isFootbridge = isFootbridge,
      isCrosswalk = isCrosswalk,
      source = source,
      ruleId = ruleId,
      confidence = confidence,
    )
  }

  // =====================================================================
  // COMPOSITE ROAD FEATURE DETECTION (Corridor ahead: 800m Driving / 250m Walking)
  // =====================================================================

  private data class OverlapMeasurement(
    val lateralMeters: Double,
    val signedOffsetMeters: Double,
    val overlapMeters: Double,
    val undirectedBearingDiffDeg: Double,
    val oppositeDirectedDiffDeg: Double,
  )

  private data class CorridorPointWithDist(
    val point: GeoPoint,
    val nodeId: Long?,
    val distMeters: Double,
    val bearingDeg: Double,
    val way: OsmWay,
  )

  private fun buildCorridorTimeline(
    matched: RoadCandidate,
    tracedSegments: List<TracedSegment>,
  ): List<CorridorPointWithDist> {
    if (tracedSegments.isEmpty()) return emptyList()
    val list = ArrayList<CorridorPointWithDist>(tracedSegments.size + 1)
    val first = tracedSegments.first()
    list += CorridorPointWithDist(first.p1, first.nodeId1, first.cumDistAtP1, first.bearingDeg, first.way)
    for (seg in tracedSegments) {
      list += CorridorPointWithDist(seg.p2, seg.nodeId2, seg.cumDistAtP1 + seg.segLenMeters, seg.bearingDeg, seg.way)
    }
    return list
  }

  private fun highwayRank(highway: String?): Int =
    when (highway?.lowercase()?.trim()) {
      "motorway" -> 7
      "trunk" -> 6
      "primary" -> 5
      "secondary" -> 4
      "tertiary" -> 3
      "unclassified", "residential", "living_street", "road" -> 2
      "service" -> 1
      else -> 0
    }

  private val DIRECTIONAL_CARRIAGEWAY_SUFFIX_REGEX =
    Regex("(?:\\s+|\\s*[-/()]\\s*)(nb|sb|eb|wb|northbound|southbound|eastbound|westbound|north|south|east|west)\\)?$")

  private fun stripDirectionalCarriagewaySuffix(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase()
    val lastCh = lower[lower.length - 1]
    if (lastCh != 'b' && lastCh != 'd' && lastCh != 'h' && lastCh != 't' && lastCh != ')') {
      return lower
    }
    return lower.replace(DIRECTIONAL_CARRIAGEWAY_SUFFIX_REGEX, "").trim()
  }

  private fun hasAnyNameOrRef(tags: OsmTags): Boolean =
    !tags.ref.isNullOrBlank() ||
      !tags.name.isNullOrBlank() ||
      !tags.nameEn.isNullOrBlank() ||
      !tags.nameAr.isNullOrBlank()

  private fun normalizedMatchForDivided(rawA: String?, tagsB: OsmTags): Boolean {
    val normA = rawA?.let { stripDirectionalCarriagewaySuffix(it) }
    if (normA.isNullOrEmpty()) return false
    tagsB.name?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    tagsB.nameEn?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    tagsB.nameAr?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    return false
  }

  private fun sameRoadIdentityForDivided(tagsA: OsmTags, tagsB: OsmTags): Boolean {
    val hasAnyIdA = hasAnyNameOrRef(tagsA)
    val hasAnyIdB = hasAnyNameOrRef(tagsB)
    if (!hasAnyIdA && !hasAnyIdB) {
      val ha = tagsA.highway?.trim()
      val hb = tagsB.highway?.trim()
      return ha != null && hb != null && ha.equals(hb, ignoreCase = true)
    }
    if (!hasAnyIdA || !hasAnyIdB) return false
    val refA = tagsA.ref?.trim()
    val refB = tagsB.ref?.trim()
    if (!refA.isNullOrEmpty() && !refB.isNullOrEmpty() && refA.equals(refB, ignoreCase = true)) return true
    return normalizedMatchForDivided(tagsA.name, tagsB) ||
      normalizedMatchForDivided(tagsA.nameEn, tagsB) ||
      normalizedMatchForDivided(tagsA.nameAr, tagsB)
  }

  private fun directedWayPoints(way: OsmWay): List<GeoPoint>? {
    val ow = way.tags.effectiveOneway() ?: return null
    return when (ow) {
      "yes" -> way.points
      "-1" -> way.points.reversed()
      else -> null
    }
  }

  private fun corridorBasePoints(matched: RoadCandidate, tracedSegments: List<TracedSegment>): List<GeoPoint> {
    val pts = ArrayList<GeoPoint>(matched.way.points.size + tracedSegments.size)
    // Include matched way points before/around user so overlap on a divided road is measured properly
    if (matched.forwardAlongWay) {
      for (p in matched.way.points) {
        if (pts.isEmpty() || GeoMath.haversineMeters(pts.last(), p) > 0.5) pts += p
      }
    } else {
      for (p in matched.way.points.reversed()) {
        if (pts.isEmpty() || GeoMath.haversineMeters(pts.last(), p) > 0.5) pts += p
      }
    }
    var leftMatchedWay = false
    for (seg in tracedSegments) {
      if (seg.way.id != matched.way.id) leftMatchedWay = true
      if (leftMatchedWay) {
        if (pts.isEmpty() || GeoMath.haversineMeters(pts.last(), seg.p2) > 0.5) {
          pts += seg.p2
        }
      }
    }
    return pts
  }

  private fun cumulativeArcPositions(points: List<GeoPoint>): DoubleArray {
    val arc = DoubleArray(points.size)
    for (i in 1 until points.size) {
      arc[i] = arc[i - 1] + GeoMath.haversineMeters(points[i - 1], points[i])
    }
    return arc
  }

  private fun measureParallelOverlap(
    refPoints: List<GeoPoint>,
    candPoints: List<GeoPoint>,
    maxLateralMeters: Double,
  ): OverlapMeasurement? {
    if (refPoints.size < 2 || candPoints.size < 2) return null
    val refArc = cumulativeArcPositions(refPoints)
    val totalRefLen = refArc.last()
    if (totalRefLen < 5.0) return null

    var minArc = Double.MAX_VALUE
    var maxArc = -Double.MAX_VALUE
    var lateralSum = 0.0
    var signedSum = 0.0
    var validCount = 0
    var undirDiffSum = 0.0
    var oppDiffSum = 0.0

    for (i in candPoints.indices) {
      val pt = candPoints[i]
      val snap = GeoMath.snapToPolyline(pt, refPoints)
      val segIdx = snap.segmentIndex.coerceIn(0, refPoints.lastIndex - 1)
      val segLen = GeoMath.haversineMeters(refPoints[segIdx], refPoints[segIdx + 1]).coerceAtLeast(0.01)
      val distFromA = GeoMath.haversineMeters(refPoints[segIdx], snap.snappedPoint)
      val arcPos = refArc[segIdx] + distFromA.coerceAtMost(segLen)

      val refB = snap.segmentBearingDeg
      val candB =
        if (i < candPoints.lastIndex) GeoMath.bearingDeg(candPoints[i], candPoints[i + 1])
        else GeoMath.bearingDeg(candPoints[i - 1], candPoints[i])

      val diffSame = GeoMath.absAngleDiff(refB, candB)
      val diffOpp = GeoMath.absAngleDiff(refB, (candB + 180.0) % 360.0)
      val undirDiff = min(diffSame, diffOpp)

      if (snap.distanceMeters <= maxLateralMeters * 1.4) {
        val local = GeoMath.projectToHeadingFrame(snap.snappedPoint, refB, pt)
        val clampedAtStart = snap.segmentIndex == 0 && distFromA < 0.05 && local.yMeters < -1.0
        val clampedAtEnd = snap.segmentIndex == refPoints.lastIndex - 1 &&
          GeoMath.haversineMeters(snap.snappedPoint, refPoints.last()) < 0.05 &&
          local.yMeters > 1.0
        if (!clampedAtStart && !clampedAtEnd) {
          if (arcPos < minArc) minArc = arcPos
          if (arcPos > maxArc) maxArc = arcPos
          lateralSum += snap.distanceMeters
          signedSum += local.xMeters
          undirDiffSum += undirDiff
          oppDiffSum += diffOpp
          validCount++
        }
      }
    }

    // Also project refPoints onto candPoints so a longer/2-vertex cand way covers intermediate ref points
    for (j in refPoints.indices) {
      val rp = refPoints[j]
      val snap = GeoMath.snapToPolyline(rp, candPoints)
      val refB =
        if (j < refPoints.lastIndex) GeoMath.bearingDeg(refPoints[j], refPoints[j + 1])
        else GeoMath.bearingDeg(refPoints[j - 1], refPoints[j])
      val candSegIdx = snap.segmentIndex.coerceIn(0, candPoints.lastIndex - 1)
      val candB = GeoMath.bearingDeg(candPoints[candSegIdx], candPoints[candSegIdx + 1])
      val diffSame = GeoMath.absAngleDiff(refB, candB)
      val diffOpp = GeoMath.absAngleDiff(refB, (candB + 180.0) % 360.0)
      val undirDiff = min(diffSame, diffOpp)

      if (snap.distanceMeters <= maxLateralMeters * 1.4) {
        val localOnCand = GeoMath.projectToHeadingFrame(snap.snappedPoint, candB, rp)
        val clampedAtStart = candSegIdx == 0 &&
          GeoMath.haversineMeters(snap.snappedPoint, candPoints.first()) < 0.05 &&
          localOnCand.yMeters < -1.0
        val clampedAtEnd = candSegIdx == candPoints.lastIndex - 1 &&
          GeoMath.haversineMeters(snap.snappedPoint, candPoints.last()) < 0.05 &&
          localOnCand.yMeters > 1.0
        if (!clampedAtStart && !clampedAtEnd) {
          val arcPos = refArc[j]
          if (arcPos < minArc) minArc = arcPos
          if (arcPos > maxArc) maxArc = arcPos
          lateralSum += snap.distanceMeters
          val local = GeoMath.projectToHeadingFrame(rp, refB, snap.snappedPoint)
          signedSum += local.xMeters
          undirDiffSum += undirDiff
          oppDiffSum += diffOpp
          validCount++
        }
      }
    }

    if (validCount == 0) return null
    val overlap = (maxArc - minArc).coerceAtLeast(0.0)
    return OverlapMeasurement(
      lateralMeters = lateralSum / validCount,
      signedOffsetMeters = signedSum / validCount,
      overlapMeters = overlap,
      undirectedBearingDiffDeg = undirDiffSum / validCount,
      oppositeDirectedDiffDeg = oppDiffSum / validCount,
    )
  }

  private fun detectDividedRoadPartner(
    graph: RoadGraph,
    matched: RoadCandidate,
    tracedSegments: List<TracedSegment>,
    mode: TravelMode,
    spatialIndex: SpatialGraphIndex? = null,
  ): DividedRoadInfo? {
    val userWay = matched.way
    if (userWay.tags.effectiveOneway() !in ONEWAY_VALUES) return null
    val refPts = corridorBasePoints(matched, tracedSegments)
    if (refPts.size < 2) return null

    var rMinLat = 90.0
    var rMaxLat = -90.0
    var rMinLon = 180.0
    var rMaxLon = -180.0
    for (p in refPts) {
      if (p.lat < rMinLat) rMinLat = p.lat
      if (p.lat > rMaxLat) rMaxLat = p.lat
      if (p.lon < rMinLon) rMinLon = p.lon
      if (p.lon > rMaxLon) rMaxLon = p.lon
    }
    rMinLat -= 0.0012
    rMaxLat += 0.0012
    rMinLon -= 0.0015
    rMaxLon += 0.0015

    var bestInfo: DividedRoadInfo? = null
    // A partner must come within 60 * 1.4 m of refPts (measureParallelOverlap); 100 m on the padded box covers it.
    for (partner in waysInBox(graph, spatialIndex, rMinLat, rMaxLat, rMinLon, rMaxLon, 100.0)) {
      if (partner.id == userWay.id || partner.points.size < 2) continue
      if (partner.tags.effectiveOneway() !in ONEWAY_VALUES) continue
      val hw = partner.tags.highway?.lowercase() ?: continue
      if (hw == "service" || hw in LINK_HIGHWAYS) continue
      var wMinLat = 90.0
      var wMaxLat = -90.0
      var wMinLon = 180.0
      var wMaxLon = -180.0
      for (p in partner.points) {
        if (p.lat < wMinLat) wMinLat = p.lat
        if (p.lat > wMaxLat) wMaxLat = p.lat
        if (p.lon < wMinLon) wMinLon = p.lon
        if (p.lon > wMaxLon) wMaxLon = p.lon
      }
      if (wMaxLat < rMinLat || wMinLat > rMaxLat || wMaxLon < rMinLon || wMinLon > rMaxLon) continue
      if (!isRelevantForMode(partner, mode)) continue
      if (!sameRoadIdentityForDivided(userWay.tags, partner.tags)) continue
      val directedPts = directedWayPoints(partner) ?: continue
      val meas = measureParallelOverlap(refPts, directedPts, maxLateralMeters = 60.0) ?: continue
      if (meas.lateralMeters !in 3.0..60.0) continue
      if (meas.oppositeDirectedDiffDeg >= 20.0) continue
      // Check individual overlap OR aggregated overlap across connected same-identity partner ways
      var effectiveOverlap = meas.overlapMeters
      if (effectiveOverlap <= 100.0) {
        val partnerChain = collectConnectedSameIdentityOneway(graph, partner, mode)
        if (partnerChain.size > 1) {
          val chainPts = partnerChain.flatMap { directedWayPoints(it) ?: emptyList() }
          val chainMeas = measureParallelOverlap(refPts, chainPts, maxLateralMeters = 60.0)
          if (chainMeas != null && chainMeas.lateralMeters in 3.0..60.0 && chainMeas.oppositeDirectedDiffDeg < 20.0) {
            effectiveOverlap = chainMeas.overlapMeters
          }
        }
      }
      if (effectiveOverlap <= 100.0) continue

      if (bestInfo == null || meas.lateralMeters < bestInfo.separationMeters) {
        bestInfo =
          DividedRoadInfo(
            isDivided = true,
            separationMeters = meas.lateralMeters,
            partnerSideOffsetMeters = meas.signedOffsetMeters,
            partnerWayId = partner.id,
            ruleId = "composite_divided_road",
            confidence = 0.90,
          )
      }
    }
    return bestInfo
  }

  private fun collectConnectedSameIdentityOneway(
    graph: RoadGraph,
    seed: OsmWay,
    mode: TravelMode,
  ): List<OsmWay> {
    val result = mutableListOf(seed)
    val visited = hashSetOf(seed.id)
    val queue = ArrayDeque<OsmWay>()
    queue.addLast(seed)
    while (queue.isNotEmpty() && result.size < 10) {
      val curr = queue.removeFirst()
      for (endNid in listOfNotNull(curr.nodeIds.firstOrNull(), curr.nodeIds.lastOrNull())) {
        for (wId in graph.nodeToWays[endNid].orEmpty()) {
          if (wId in visited) continue
          val next = graph.ways[wId] ?: continue
          if (!isRelevantForMode(next, mode)) continue
          if (next.tags.effectiveOneway() !in ONEWAY_VALUES) continue
          if (!sameRoadIdentityForDivided(seed.tags, next.tags)) continue
          visited += wId
          result += next
          queue.addLast(next)
        }
      }
    }
    return result
  }

  private fun applyCompositeGrouping(
    graph: RoadGraph,
    matched: RoadCandidate,
    tracedSegments: List<TracedSegment>,
    fullTracedSegments: List<TracedSegment>,
    rawFeatures: List<RoadFeature>,
    dividedRoad: DividedRoadInfo?,
    compositeCorridorMeters: Double,
    maxStandaloneLookahead: Double,
    mode: TravelMode,
    unreachableLinkLogsOut: MutableList<String>,
    spatialIndex: SpatialGraphIndex? = null,
  ): List<RoadFeature> {
    val working = rawFeatures.toMutableList()
    val corridorTimeline = buildCorridorTimeline(matched, tracedSegments)
    val corridorNodeDist = HashMap<Long, CorridorPointWithDist>()
    for (cp in corridorTimeline) {
      val nid = cp.nodeId ?: continue
      if (cp.distMeters <= compositeCorridorMeters && !corridorNodeDist.containsKey(nid)) {
        corridorNodeDist[nid] = cp
      }
    }
    val corridorWayIds = tracedSegments.mapTo(HashSet()) { it.way.id }.apply { add(matched.way.id) }
    val refPts = corridorBasePoints(matched, tracedSegments)
    val replacedIndices = HashSet<Int>()
    // Connectors share a corridor node and frontage ways run within 40 * 1.4 m of refPts: all lie in refPts box + 250 m.
    val corridorWays = waysInBox(graph, spatialIndex, refPts, 250.0)

    // 1) MEDIAN_OPENING on divided roads ahead (connector <= 80m joining both carriageways on user's side)
    val addedComposites = mutableListOf<RoadFeature>()
    if (dividedRoad != null) {
      val partnerSeed = graph.ways[dividedRoad.partnerWayId]
      val partnerWays =
        if (partnerSeed != null) {
          collectConnectedSameIdentityOneway(graph, partnerSeed, mode)
        } else {
          emptyList()
        }
      val partnerNodeSet = partnerWays.flatMapTo(HashSet()) { it.nodeIds }
      val partnerWayIds = partnerWays.mapTo(HashSet()) { it.id }

      for (conn in corridorWays) {
        if (conn.id in corridorWayIds || conn.id in partnerWayIds) continue
        if (!isRelevantForMode(conn, mode)) continue
        if (conn.points.size < 2) continue
        val connLen = GeoMath.polylineLengthMeters(conn.points)
        if (connLen > 80.0) continue

        val sharedUserNids = conn.nodeIds.filter { it in corridorNodeDist }
        val sharedPartnerNids = conn.nodeIds.filter { it in partnerNodeSet }
        if (sharedUserNids.isEmpty() || sharedPartnerNids.isEmpty()) continue

        // Pick user corridor node ahead of user
        val userEntry =
          sharedUserNids
            .mapNotNull { corridorNodeDist[it] }
            .filter { it.distMeters in 1.0..compositeCorridorMeters }
            .minByOrNull { it.distMeters }
            ?: continue
        // A U_TURN already classified at this node (median connector) must not be downgraded to MEDIAN_OPENING.
        if (working.any { it.anchorNodeId == userEntry.nodeId && it.type == FeatureType.U_TURN }) continue

        val uIdx = conn.nodeIds.indexOf(userEntry.nodeId!!)
        val pNid = sharedPartnerNids.firstOrNull { it != userEntry.nodeId } ?: continue
        val pIdx = conn.nodeIds.indexOf(pNid)
        if (uIdx < 0 || pIdx < 0 || uIdx == pIdx) continue
        val forwardToPartner = pIdx > uIdx
        val status = evaluateBranchStatus(conn, outgoingForward = forwardToPartner, mode = mode)
        if (status == BranchStatus.BLOCKED) continue

        val connWorld = sliceWorldPath(conn, uIdx, forwardToPartner, takeBack = false, maxMeters = 80.0)
        if (connWorld.size < 2) continue
        val brng = GeoMath.bearingDeg(connWorld[0], connWorld[1])
        val signedDelta = GeoMath.signedAngleDelta(userEntry.bearingDeg, brng)
        val relDir =
          when {
            signedDelta < -15.0 -> RelativeDirection.LEFT
            signedDelta > 15.0 -> RelativeDirection.RIGHT
            else -> RelativeDirection.AHEAD
          }

        val incomingWorld =
          sliceWorldPath(
            userEntry.way,
            userEntry.way.nodeIds.indexOf(userEntry.nodeId).coerceAtLeast(0),
            matched.forwardAlongWay,
            takeBack = true,
            maxMeters = 55.0,
          )
        val outgoingWorld =
          sliceWorldPath(
            userEntry.way,
            userEntry.way.nodeIds.indexOf(userEntry.nodeId).coerceAtLeast(0),
            matched.forwardAlongWay,
            takeBack = false,
            maxMeters = 55.0,
          )
        val branch =
          RoadBranch(
            badgeId = "1A",
            wayId = conn.id,
            name = BilingualName.fromOsmTags(conn.tags),
            leadsTo = BilingualName.destinationFromOsmTags(conn.tags),
            distanceMeters = userEntry.distMeters,
            status = status,
            relativeDirection = relDir,
            bearingDeltaDeg = signedDelta,
            worldPoints = connWorld,
            localPoints = connWorld.map { GeoMath.projectToHeadingFrame(userEntry.point, userEntry.bearingDeg, it) },
            osmTags = conn.tags,
            departurePoint = userEntry.point,
          )

        addedComposites +=
          RoadFeature(
            index = 1,
            type = FeatureType.MEDIAN_OPENING,
            distanceMeters = userEntry.distMeters,
            anchor = userEntry.point,
            anchorNodeId = userEntry.nodeId,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(userEntry.point, userEntry.bearingDeg, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(userEntry.point, userEntry.bearingDeg, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = listOf(branch),
            osmTags = conn.tags,
            source = conn.source,
            ruleId = "composite_median_opening",
            confidence = 0.90,
            dualCarriagewayOffsetMeters = dividedRoad.partnerSideOffsetMeters,
          )

        // Replace overlapping U_TURN / T_JUNCTION / SERVICE_ROAD / OFF_RAMP / ON_RAMP at this node
        working.forEachIndexed { idx, feat ->
          if (feat.anchorNodeId == userEntry.nodeId &&
            feat.type in setOf(FeatureType.U_TURN, FeatureType.T_JUNCTION, FeatureType.SERVICE_ROAD, FeatureType.OFF_RAMP, FeatureType.ON_RAMP)
          ) {
            replacedIndices += idx
          }
        }
      }
    }

    // 2) FRONTAGE_ROAD: parallel service or lower-class way (<= 40m, < 15deg, overlap > 80m) with connector ahead
    var rMinLat = 90.0
    var rMaxLat = -90.0
    var rMinLon = 180.0
    var rMaxLon = -180.0
    for (p in refPts) {
      if (p.lat < rMinLat) rMinLat = p.lat
      if (p.lat > rMaxLat) rMaxLat = p.lat
      if (p.lon < rMinLon) rMinLon = p.lon
      if (p.lon > rMaxLon) rMaxLon = p.lon
    }
    rMinLat -= 0.0007
    rMaxLat += 0.0007
    rMinLon -= 0.0009
    rMaxLon += 0.0009

    val userMaxRank = highwayRank(matched.way.tags.highway)
    val frontageCandidates =
      corridorWays.filter { w ->
        if (w.id in corridorWayIds || w.points.size < 2) return@filter false
        val hw = w.tags.highway?.lowercase() ?: return@filter false
        if (hw in LINK_HIGHWAYS) return@filter false
        val isFrontageClass =
          if (hw == "service") {
            !(mode == TravelMode.DRIVING && w.tags.service?.lowercase() in IGNORED_DRIVING_SERVICES)
          } else {
            val r = highwayRank(hw)
            r in 1 until userMaxRank
          }
        if (!isFrontageClass) return@filter false
        var wMinLat = 90.0
        var wMaxLat = -90.0
        var wMinLon = 180.0
        var wMaxLon = -180.0
        for (p in w.points) {
          if (p.lat < wMinLat) wMinLat = p.lat
          if (p.lat > wMaxLat) wMaxLat = p.lat
          if (p.lon < wMinLon) wMinLon = p.lon
          if (p.lon > wMaxLon) wMaxLon = p.lon
        }
        if (wMaxLat < rMinLat || wMinLat > rMaxLat || wMaxLon < rMinLon || wMinLon > rMaxLon) {
          return@filter false
        }
        isRelevantForMode(w, mode)
      }

    val seenFrontageNodes = HashSet<Long>()
    for (par in frontageCandidates) {
      val meas = measureParallelOverlap(refPts, par.points, maxLateralMeters = 40.0) ?: continue
      if (meas.lateralMeters !in 2.0..40.0) continue
      if (meas.undirectedBearingDiffDeg >= 15.0) continue
      if (meas.overlapMeters <= 80.0) continue

      val parNodes = par.nodeIds.toHashSet()
      // Find connector ahead: either direct shared node or short connector way <= 80m linking corridor node to parNode
      var bestConnector: Triple<CorridorPointWithDist, OsmWay, List<GeoPoint>>? = null

      val directNode =
        par.nodeIds
          .mapNotNull { corridorNodeDist[it] }
          .filter { it.distMeters in 1.0..compositeCorridorMeters }
          .minByOrNull { it.distMeters }
      if (directNode != null) {
        val pIdx = par.nodeIds.indexOf(directNode.nodeId!!)
        val slice =
          if (pIdx + 1 < par.points.size) sliceWorldPath(par, pIdx, true, takeBack = false, maxMeters = 55.0)
          else sliceWorldPath(par, pIdx, false, takeBack = false, maxMeters = 55.0)
        bestConnector = Triple(directNode, par, slice)
      } else {
        for (conn in corridorWays) {
          if (conn.id == par.id || conn.id in corridorWayIds || conn.points.size < 2) continue
          if (!isRelevantForMode(conn, mode)) continue
          val connLen = GeoMath.polylineLengthMeters(conn.points)
          if (connLen > 80.0) continue
          val userEntry =
            conn.nodeIds
              .mapNotNull { corridorNodeDist[it] }
              .filter { it.distMeters in 1.0..compositeCorridorMeters }
              .minByOrNull { it.distMeters }
              ?: continue
          val touchesPar = conn.nodeIds.any { it in parNodes && it != userEntry.nodeId }
          if (!touchesPar) continue
          val uIdx = conn.nodeIds.indexOf(userEntry.nodeId!!)
          val pIdx = conn.nodeIds.indexOfFirst { it in parNodes && it != userEntry.nodeId }
          val fwd = pIdx > uIdx
          val slice = sliceWorldPath(conn, uIdx, fwd, takeBack = false, maxMeters = 60.0)
          if (bestConnector == null || userEntry.distMeters < bestConnector.first.distMeters) {
            bestConnector = Triple(userEntry, conn, slice)
          }
        }
      }

      if (bestConnector != null) {
        val (uEntry, connWay, connWorld) = bestConnector
        val uNid = uEntry.nodeId ?: continue
        if (!seenFrontageNodes.add(uNid)) continue
        if (addedComposites.any { it.type == FeatureType.MEDIAN_OPENING && it.anchorNodeId == uNid }) continue

        val side =
          if (meas.signedOffsetMeters < 0.0) RelativeDirection.LEFT else RelativeDirection.RIGHT
        val uIdx = uEntry.way.nodeIds.indexOf(uNid).coerceAtLeast(0)
        val incomingWorld = sliceWorldPath(uEntry.way, uIdx, matched.forwardAlongWay, takeBack = true, maxMeters = 55.0)
        val outgoingWorld = sliceWorldPath(uEntry.way, uIdx, matched.forwardAlongWay, takeBack = false, maxMeters = 55.0)

        val connFwd =
          if (connWorld.size >= 2) {
            val brng = GeoMath.bearingDeg(connWorld[0], connWorld[1])
            val signedDelta = GeoMath.signedAngleDelta(uEntry.bearingDeg, brng)
            val status =
              if (connWay.id == par.id) {
                val pIdx = par.nodeIds.indexOf(uNid)
                evaluateBranchStatus(par, pIdx + 1 < par.points.size, mode)
              } else {
                val cuIdx = connWay.nodeIds.indexOf(uNid)
                val cpIdx = connWay.nodeIds.indexOfFirst { it in parNodes && it != uNid }
                evaluateBranchStatus(connWay, cpIdx > cuIdx, mode)
              }
            RoadBranch(
              badgeId = "1A",
              wayId = par.id,
              name = BilingualName.fromOsmTags(par.tags), // Tagged only, never invented
              leadsTo = BilingualName.destinationFromOsmTags(par.tags),
              distanceMeters = uEntry.distMeters,
              status = status,
              relativeDirection = side,
              bearingDeltaDeg = signedDelta,
              worldPoints = connWorld,
              localPoints = connWorld.map { GeoMath.projectToHeadingFrame(uEntry.point, uEntry.bearingDeg, it) },
              osmTags = par.tags,
            )
          } else {
            null
          }

        addedComposites +=
          RoadFeature(
            index = 1,
            type = FeatureType.FRONTAGE_ROAD,
            distanceMeters = uEntry.distMeters,
            anchor = uEntry.point,
            anchorNodeId = uNid,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(uEntry.point, uEntry.bearingDeg, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(uEntry.point, uEntry.bearingDeg, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = listOfNotNull(connFwd),
            osmTags = par.tags,
            source = par.source,
            ruleId = "composite_frontage_road",
            confidence = 0.88,
            dualCarriagewayOffsetMeters = meas.signedOffsetMeters,
            frontageSide = side,
          )

        working.forEachIndexed { idx, feat ->
          if (feat.anchorNodeId == uNid &&
            feat.type in setOf(FeatureType.SERVICE_ROAD, FeatureType.T_JUNCTION)
          ) {
            replacedIndices += idx
          }
        }
      }
    }

    // 2b) DIVIDED ROAD FAR-SIDE SIDE STREETS across median (not dropped!)
    if (dividedRoad != null) {
      val partnerSeed = graph.ways[dividedRoad.partnerWayId]
      val partnerWays =
        if (partnerSeed != null) {
          collectConnectedSameIdentityOneway(graph, partnerSeed, mode)
        } else {
          emptyList()
        }
      val partnerWayIds = partnerWays.mapTo(HashSet()) { it.id }
      val partnerNodeSet = partnerWays.flatMapTo(HashSet()) { it.nodeIds }
      val turnaroundAheadDists =
        (
          addedComposites
            .filter { it.type == FeatureType.MEDIAN_OPENING }
            .map { it.distanceMeters } +
            working
              .filter { it.type == FeatureType.ROUNDABOUT || it.type == FeatureType.MINI_ROUNDABOUT }
              .map { it.distanceMeters }
          )
      val seenFarSideBranchKeys = HashSet<String>()
      val farSidePts = buildCorridorTimeline(matched, fullTracedSegments)
      val farSideSegs = fullTracedSegments.filter { it.cumDistAtP1 <= maxStandaloneLookahead }

      if (farSideSegs.isNotEmpty()) {
        for (pNid in partnerNodeSet) {
          val pNodePt = graph.nodes[pNid]?.point ?: continue
          val proj = projectPointOntoTracedSegments(pNodePt, farSideSegs, matched) ?: continue
          if (proj.distMeters !in 2.0..maxStandaloneLookahead) continue
          if (proj.lateralMeters > 75.0) continue

          val wayIdsAtPartner = graph.nodeToWays[pNid].orEmpty()
          for (wId in wayIdsAtPartner) {
            if (wId in corridorWayIds || wId in partnerWayIds) continue
            val sideWay = graph.ways[wId] ?: continue
            if (!isRelevantForMode(sideWay, mode)) continue
            val hw = sideWay.tags.highway?.lowercase()
            if (hw in LINK_HIGHWAYS) continue
            if (mode == TravelMode.DRIVING && hw == "service" && sideWay.tags.service?.lowercase() in IGNORED_DRIVING_SERVICES) {
              continue
            }
            // Skip median-opening connectors linking directly to user corridor
            if (GeoMath.polylineLengthMeters(sideWay.points) <= 85.0 &&
              sideWay.nodeIds.any { it in corridorNodeDist }
            ) {
              continue
            }

            val pIdx = sideWay.nodeIds.indexOf(pNid)
            if (pIdx < 0) continue
            val dirOptions = listOfNotNull(
              if (pIdx + 1 < sideWay.points.size) true else null,
              if (pIdx - 1 >= 0) false else null,
            )
            for (outFwd in dirOptions) {
              val slice = sliceWorldPath(sideWay, pIdx, outFwd, takeBack = false, maxMeters = 55.0)
              if (slice.size < 2) continue
              val outBearing = GeoMath.bearingDeg(slice[0], slice[1])
              val signedDelta = GeoMath.signedAngleDelta(proj.bearingDeg, outBearing)
              val onPartnerSide =
                (dividedRoad.partnerSideOffsetMeters < 0.0 && signedDelta < -20.0) ||
                  (dividedRoad.partnerSideOffsetMeters > 0.0 && signedDelta > 20.0)
              if (!onPartnerSide) continue

              val key = "${sideWay.id}_${outFwd}_${proj.distMeters.toInt() / 10}"
              if (!seenFarSideBranchKeys.add(key)) continue

              val rawStatus = evaluateBranchStatus(sideWay, outgoingForward = outFwd, mode = mode)
              val hasTurnaroundAhead = turnaroundAheadDists.any { it > proj.distMeters }
              val farStatus =
                when {
                  rawStatus == BranchStatus.BLOCKED -> BranchStatus.BLOCKED
                  hasTurnaroundAhead -> BranchStatus.UNVERIFIED
                  else -> BranchStatus.BLOCKED
                }
              val relDir =
                if (signedDelta < 0.0) RelativeDirection.LEFT else RelativeDirection.RIGHT
              val branchWorld = listOf(proj.point) + slice
              val branch =
                RoadBranch(
                  badgeId = "1A",
                  wayId = sideWay.id,
                  name = BilingualName.fromOsmTags(sideWay.tags),
                  leadsTo = BilingualName.destinationFromOsmTags(sideWay.tags),
                  distanceMeters = proj.distMeters,
                  status = farStatus,
                  relativeDirection = relDir,
                  bearingDeltaDeg = signedDelta,
                  worldPoints = branchWorld,
                  localPoints = branchWorld.map { GeoMath.projectToHeadingFrame(proj.point, proj.bearingDeg, it) },
                  osmTags = sideWay.tags,
                  isAcrossMedian = true,
                  departurePoint = proj.point,
                )

              val existingIdx =
                working.indexOfFirst { f ->
                  abs(f.distanceMeters - proj.distMeters) <= 10.0 &&
                    f.type in setOf(FeatureType.T_JUNCTION, FeatureType.Y_JUNCTION, FeatureType.FOUR_WAY)
                }
              if (existingIdx >= 0) {
                val existing = working[existingIdx]
                if (existing.branches.none { it.wayId == sideWay.id }) {
                  val reprojected =
                    branch.copy(
                      localPoints = branchWorld.map { GeoMath.projectToHeadingFrame(existing.anchor, proj.bearingDeg, it) },
                    )
                  working[existingIdx] = existing.copy(branches = existing.branches + reprojected)
                }
              } else {
                val incomingWorld = sliceWorldPath(proj.way, proj.segIdx, proj.forward, takeBack = true, maxMeters = 55.0)
                val outgoingWorld = sliceWorldPath(proj.way, proj.segIdx, proj.forward, takeBack = false, maxMeters = 55.0)
                addedComposites +=
                  RoadFeature(
                    index = 1,
                    type = FeatureType.T_JUNCTION,
                    distanceMeters = proj.distMeters,
                    anchor = proj.point,
                    anchorNodeId = null,
                    incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(proj.point, proj.bearingDeg, it) },
                    incomingWorldPoints = incomingWorld,
                    outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(proj.point, proj.bearingDeg, it) },
                    outgoingMainWorldPoints = outgoingWorld,
                    branches = listOf(branch),
                    osmTags = sideWay.tags,
                    source = sideWay.source,
                    ruleId = "divided_far_side_street",
                    confidence = 0.85,
                    dualCarriagewayOffsetMeters = dividedRoad.partnerSideOffsetMeters,
                  )
              }
            }
          }
        }
      }
    }

    // 3) STAGGERED_JUNCTION: two T-junctions within 80m (Driving) / 40m (Walking) on opposite sides, minor bearings <= 20deg collinear
    val maxStaggerMeters = if (mode == TravelMode.DRIVING) 80.0 else 40.0
    val tCandidates =
      working.mapIndexedNotNull { idx, feat ->
        if (idx in replacedIndices || feat.type != FeatureType.T_JUNCTION || feat.distanceMeters > compositeCorridorMeters) {
          null
        } else {
          idx to feat
        }
      }.sortedBy { it.second.distanceMeters }

    val usedStaggerIdx = HashSet<Int>()
    for (i in 0 until tCandidates.lastIndex) {
      val (idx1, f1) = tCandidates[i]
      if (idx1 in usedStaggerIdx) continue
      val b1 = findMinorSideBranch(f1) ?: continue

      for (j in i + 1 until tCandidates.size) {
        val (idx2, f2) = tCandidates[j]
        if (idx2 in usedStaggerIdx) continue
        val offset = f2.distanceMeters - f1.distanceMeters
        if (offset > maxStaggerMeters) break
        if (offset < 1.0) continue

        val b2 = findMinorSideBranch(f2) ?: continue
        val oppositeSides =
          (b1.relativeDirection == RelativeDirection.LEFT && b2.relativeDirection == RelativeDirection.RIGHT) ||
            (b1.relativeDirection == RelativeDirection.RIGHT && b2.relativeDirection == RelativeDirection.LEFT)
        if (!oppositeSides) continue

        if (b1.worldPoints.size < 2 || b2.worldPoints.size < 2) continue
        val bearing1 = GeoMath.bearingDeg(b1.worldPoints[0], b1.worldPoints[1])
        val bearing2 = GeoMath.bearingDeg(b2.worldPoints[0], b2.worldPoints[1])
        val collinearDiff = GeoMath.absAngleDiff(bearing1, (bearing2 + 180.0) % 360.0)
        if (collinearDiff > 20.0) continue

        // Merge into ONE STAGGERED_JUNCTION with 1A left, 1B right + offset distance
        usedStaggerIdx += idx1
        usedStaggerIdx += idx2
        replacedIndices += idx1
        replacedIndices += idx2

        val anchorHeading =
          if (f1.incomingWorldPoints.size >= 2) {
            GeoMath.bearingDeg(f1.incomingWorldPoints[f1.incomingWorldPoints.size - 2], f1.anchor)
          } else {
            GeoMath.bearingDeg(matched.snappedPoint, f1.anchor)
          }
        val combinedOutgoingWorld =
          if (f2.outgoingMainWorldPoints.isNotEmpty()) {
            listOf(f1.anchor, f2.anchor) + f2.outgoingMainWorldPoints
          } else {
            listOf(f1.anchor, f2.anchor, GeoMath.offsetPoint(f2.anchor, anchorHeading, 45.0))
          }
        val leftBranch = if (b1.relativeDirection == RelativeDirection.LEFT) b1 else b2
        val rightBranch = if (b1.relativeDirection == RelativeDirection.RIGHT) b1 else b2
        val reprojectedLeft =
          leftBranch.copy(
            badgeId = "1A",
            localPoints = leftBranch.worldPoints.map { GeoMath.projectToHeadingFrame(f1.anchor, anchorHeading, it) },
          )
        val reprojectedRight =
          rightBranch.copy(
            badgeId = "1B",
            localPoints = rightBranch.worldPoints.map { GeoMath.projectToHeadingFrame(f1.anchor, anchorHeading, it) },
          )

        addedComposites +=
          RoadFeature(
            index = 1,
            type = FeatureType.STAGGERED_JUNCTION,
            distanceMeters = f1.distanceMeters,
            anchor = f1.anchor,
            anchorNodeId = f1.anchorNodeId,
            incomingLocalPoints = f1.incomingWorldPoints.map { GeoMath.projectToHeadingFrame(f1.anchor, anchorHeading, it) },
            incomingWorldPoints = f1.incomingWorldPoints,
            outgoingMainLocalPoints = combinedOutgoingWorld.map { GeoMath.projectToHeadingFrame(f1.anchor, anchorHeading, it) },
            outgoingMainWorldPoints = combinedOutgoingWorld,
            branches = listOf(reprojectedLeft, reprojectedRight),
            osmTags = f1.osmTags,
            source = if (f1.source == GraphDataSource.OVERPASS || f2.source == GraphDataSource.OVERPASS) GraphDataSource.OVERPASS else f1.source,
            ruleId = "composite_staggered_junction",
            confidence = 0.90,
            staggerOffsetMeters = offset,
          )
        break
      }
    }

    // 4) INTERCHANGE grouping (Driving only, within 500m span in 800m corridor)
    if (mode == TravelMode.DRIVING) {
      val remainingAfterEarly =
        working.filterIndexed { idx, _ -> idx !in replacedIndices }
      val interchangeResults =
        groupInterchangesInCorridor(
          graph = graph,
          matched = matched,
          corridorTimeline = corridorTimeline,
          corridorWayIds = corridorWayIds,
          rawFeatures = remainingAfterEarly,
          compositeCorridorMeters = compositeCorridorMeters,
          maxStandaloneLookahead = maxStandaloneLookahead,
          unreachableLinkLogsOut = unreachableLinkLogsOut,
        )
      if (interchangeResults.isNotEmpty()) {
        val hiddenIds = interchangeResults.flatMapTo(HashSet()) { res -> res.second }
        val keptBase =
          remainingAfterEarly
            .filterNot { it.index in hiddenIds }
            .filter { it.distanceMeters <= maxStandaloneLookahead }
        return (keptBase + addedComposites.filter { it.distanceMeters <= compositeCorridorMeters } + interchangeResults.map { it.first })
      }
    }

    val finalBase =
      working
        .filterIndexed { idx, feat -> idx !in replacedIndices && feat.distanceMeters <= maxStandaloneLookahead }
    return finalBase + addedComposites.filter { it.distanceMeters <= compositeCorridorMeters }
  }

  /** Top feature (node tag or next junction) within 300 m along the strongest non-chosen branch of a junction. */
  private fun sideBranchFeature(graph: RoadGraph, feature: RoadFeature, mode: TravelMode): Pair<FeatureType, Double>? {
    val nodeId = feature.anchorNodeId ?: return null
    val br =
      feature.branches
        .filter { !it.isMainContinuation && it.status != BranchStatus.BLOCKED }
        .maxWithOrNull(compareBy<RoadBranch> { highwayRank(it.osmTags.highway) }.thenBy { -abs(it.bearingDeltaDeg) })
        ?: return null
    val way = graph.ways[br.wayId] ?: return null
    val idx = way.nodeIds.indexOf(nodeId)
    if (idx < 0 || way.points.size != way.nodeIds.size) return null
    val second = br.worldPoints.getOrNull(1) ?: return null
    val fwdPt = way.points.getOrNull(idx + 1)
    val backPt = way.points.getOrNull(idx - 1)
    val forward =
      when {
        fwdPt == null -> false
        backPt == null -> true
        else -> GeoMath.haversineMeters(second, fwdPt) <= GeoMath.haversineMeters(second, backPt)
      }
    val hits = ArrayList<Pair<FeatureType, Double>>()
    var dist = 0.0
    var i = idx
    while (true) {
      val next = if (forward) i + 1 else i - 1
      if (next !in way.points.indices) break
      dist += GeoMath.haversineMeters(way.points[i], way.points[next])
      if (dist > ElectronicHorizon.BRANCH_FEATURE_MAX_M) break
      i = next
      val nid = way.nodeIds[i]
      graph.nodes[nid]?.let { n -> classifyOverpassNodeTag(n.tags)?.let { hits += it.type to dist } }
      val others = graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }.count { it.id != way.id && isWayCountedAtNode(it, way.id, mode) }
      if (others > 0) hits += (if (others >= 2) FeatureType.FOUR_WAY else FeatureType.T_JUNCTION) to dist
    }
    return ElectronicHorizon.pickBranchFeature(hits)
  }

  private fun findMinorSideBranch(feature: RoadFeature): RoadBranch? {
    val sideBranches =
      feature.branches.filter { br ->
        (br.relativeDirection == RelativeDirection.LEFT || br.relativeDirection == RelativeDirection.RIGHT) &&
          abs(br.bearingDeltaDeg) > 35.0 &&
          br.osmTags.highway?.lowercase() !in LINK_HIGHWAYS
      }
    return if (sideBranches.size == 1) sideBranches.first() else null
  }

  private data class LogicalRamp(
    val primaryWay: OsmWay,
    val ways: List<OsmWay>,
    val points: List<GeoPoint>,
    val cumTurnDeg: Double,
    val radiusMeters: Double,
    val isLoop: Boolean,
    val isFlyover: Boolean,
    val corridorDistMeters: Double,
    val anchorOnCorridor: GeoPoint?,
    val entryBearingDeg: Double,
    val worldSliceFromCorridor: List<GeoPoint>,
    val branchStatus: BranchStatus,
  )

  private fun groupInterchangesInCorridor(
    graph: RoadGraph,
    matched: RoadCandidate,
    corridorTimeline: List<CorridorPointWithDist>,
    corridorWayIds: Set<Long>,
    rawFeatures: List<RoadFeature>,
    compositeCorridorMeters: Double,
    maxStandaloneLookahead: Double,
    unreachableLinkLogsOut: MutableList<String>,
  ): List<Pair<RoadFeature, Set<Int>>> {
    // Identify grade separations in the 800m corridor
    val gradeSepFeatures =
      rawFeatures.filter {
        it.distanceMeters <= compositeCorridorMeters &&
          it.type in setOf(FeatureType.BRIDGE, FeatureType.TUNNEL, FeatureType.OVERPASS_ABOVE, FeatureType.UNDERPASS_BELOW)
      }
    val gradeSepSegments =
      corridorTimeline.filter {
        it.distMeters <= compositeCorridorMeters &&
          (effectiveLayer(it.way.tags) != 0 ||
            (it.way.tags.bridge != null && it.way.tags.bridge != "no") ||
            (it.way.tags.tunnel != null && it.way.tags.tunnel != "no"))
      }

    if (gradeSepFeatures.isEmpty() && gradeSepSegments.isEmpty()) return emptyList()

    // Grade separation anchors sorted along corridor
    val gradeAnchors =
      buildList {
        gradeSepFeatures.forEach { add(it.distanceMeters to it.anchor) }
        if (gradeSepFeatures.isEmpty()) {
          gradeSepSegments.firstOrNull()?.let { add(it.distMeters to it.point) }
        }
      }.sortedBy { it.first }

    if (gradeAnchors.isEmpty()) return emptyList()

    // Cluster grade anchors within 350m
    val seedClusters = mutableListOf<MutableList<Pair<Double, GeoPoint>>>()
    for (ga in gradeAnchors) {
      val lastCluster = seedClusters.lastOrNull()
      if (lastCluster != null && ga.first - lastCluster.first().first <= 350.0) {
        lastCluster += ga
      } else {
        seedClusters += mutableListOf(ga)
      }
    }

    val linkWays = graph.ways.values.filter { it.tags.highway?.lowercase() in LINK_HIGHWAYS && it.points.size >= 2 }
    if (linkWays.size < 2) return emptyList()

    val results = mutableListOf<Pair<RoadFeature, Set<Int>>>()
    val consumedFeatureIndices = HashSet<Int>()
    val consumedLinkIds = HashSet<Long>()
    val corridorNodeDists = HashMap<Long, Double>()
    for (cp in corridorTimeline) {
      val nid = cp.nodeId ?: continue
      if (cp.distMeters <= 600.0 && !corridorNodeDists.containsKey(nid)) {
        corridorNodeDists[nid] = cp.distMeters
      }
    }

    for (clusterSeeds in seedClusters) {
      val centerDist = clusterSeeds.map { it.first }.average()
      val centerPt = clusterSeeds[clusterSeeds.size / 2].second
      val minSpanAllowed = (centerDist - 250.0).coerceAtLeast(0.0)
      val maxSpanAllowed = (centerDist + 250.0).coerceAtMost(min(compositeCorridorMeters, 600.0))

      val directSeedLinks =
        linkWays.filter { lw ->
          if (lw.id in consumedLinkIds) return@filter false
          val touchedDist =
            lw.nodeIds.mapNotNull { nid -> corridorNodeDists[nid] }.minOrNull()
              ?: return@filter false
          touchedDist in minSpanAllowed..maxSpanAllowed
        }

      // Strictly expand <= 3 *_link hops respecting oneway from/to directSeedLinks
      val reachableLinkIds =
        collectReachableLinkChainIds(
          graph = graph,
          directSeeds = directSeedLinks,
          corridorNodeDists = corridorNodeDists,
          consumedLinkIds = consumedLinkIds,
          maxHops = 3,
        )

      val clusterLinkWays = linkWays.filter { it.id in reachableLinkIds }

      // Log nearby *_link within 350m that are NOT reachable from user's path (distance, layer, direction)
      for (lw in linkWays) {
        if (lw.id in consumedLinkIds || lw.id in reachableLinkIds) continue
        val dToCenter = lw.points.minOf { GeoMath.haversineMeters(centerPt, it) }
        if (dToCenter <= 350.0) {
          val lLayer = TileEndpointPlanarizer.effectiveLayer(lw.tags)
          val lDir = lw.tags.effectiveOneway() ?: "twoway"
          unreachableLinkLogsOut +=
            "way=${lw.id} (${lw.tags.highway}) @${dToCenter.toInt()}m layer=$lLayer dir=$lDir: nearby, not reachable"
        }
      }

      if (clusterLinkWays.size < 2) continue

      // Build logical ramps strictly departing/joining main path within lookahead
      val allLogicalRamps =
        buildLogicalRamps(
          graph = graph,
          clusterLinks = clusterLinkWays,
          corridorTimeline = corridorTimeline,
          corridorWayIds = corridorWayIds,
          fallbackCenterPt = centerPt,
          fallbackDist = centerDist,
        )
      val logicalRamps =
        allLogicalRamps.filter { it.anchorOnCorridor != null && it.corridorDistMeters <= maxStandaloneLookahead }
      val distinctCorridorLinkIds =
        logicalRamps.flatMap { it.ways }.mapTo(HashSet()) { it.id }.count { wid ->
          graph.ways[wid]?.tags?.highway?.lowercase() in LINK_HIGHWAYS
        }
      if (logicalRamps.size < 2 || distinctCorridorLinkIds < 2) continue

      // Determine cluster corridor span
      val allDists =
        (clusterSeeds.map { it.first } + logicalRamps.map { it.corridorDistMeters })
          .filter { it <= compositeCorridorMeters }
      val clusterMinDist = (allDists.minOrNull() ?: centerDist).coerceAtLeast(0.0)
      val clusterMaxDist = (allDists.maxOrNull() ?: centerDist).coerceAtMost(compositeCorridorMeters)
      if (clusterMaxDist - clusterMinDist > 500.0) continue

      val crossingRoadWays =
        findInterchangeCrossingWays(
          graph = graph,
          gradeSepFeatures = gradeSepFeatures.filter { it.distanceMeters in (clusterMinDist - 40.0)..(clusterMaxDist + 40.0) },
          clusterLinks = clusterLinkWays,
          corridorWayIds = corridorWayIds,
          centerPt = centerPt,
        )

      val classified =
        classifyInterchangeCluster(
          graph = graph,
          ramps = logicalRamps,
          crossingRoadWays = crossingRoadWays,
          centerPt = centerPt,
        )

      val entryTimeline =
        corridorTimeline.minByOrNull { abs(it.distMeters - clusterMinDist) }
      val anchorPt = entryTimeline?.point ?: centerPt
      val anchorHeading =
        entryTimeline?.bearingDeg
          ?: GeoMath.bearingDeg(matched.snappedPoint, anchorPt)

      // Never hide junctions or bridges/tunnels/overpasses/underpasses — ONLY merge standalone OFF_RAMP / ON_RAMP / MERGE
      val hiddenRaw =
        rawFeatures.filter { feat ->
          feat.index !in consumedFeatureIndices &&
            feat.distanceMeters in (clusterMinDist - 20.0)..(clusterMaxDist + 20.0) &&
            feat.type in setOf(
              FeatureType.OFF_RAMP,
              FeatureType.ON_RAMP,
              FeatureType.MERGE,
            )
        }
      hiddenRaw.forEach { consumedFeatureIndices += it.index }
      clusterLinkWays.forEach { consumedLinkIds += it.id }

      val branches =
        logicalRamps.sortedBy { it.corridorDistMeters }.mapIndexed { bIdx, ramp ->
          val delta = GeoMath.signedAngleDelta(anchorHeading, ramp.entryBearingDeg)
          val relDir =
            when {
              delta < -18.0 -> RelativeDirection.LEFT
              delta > 18.0 -> RelativeDirection.RIGHT
              else -> RelativeDirection.AHEAD
            }
          RoadBranch(
            badgeId = "1${'A' + bIdx}",
            wayId = ramp.primaryWay.id,
            name = BilingualName.fromOsmTags(ramp.primaryWay.tags),
            leadsTo = BilingualName.destinationFromOsmTags(ramp.primaryWay.tags),
            distanceMeters = ramp.corridorDistMeters,
            status = ramp.branchStatus,
            relativeDirection = relDir,
            bearingDeltaDeg = delta,
            worldPoints = ramp.worldSliceFromCorridor,
            localPoints = ramp.worldSliceFromCorridor.map { GeoMath.projectToHeadingFrame(anchorPt, anchorHeading, it) },
            osmTags = ramp.primaryWay.tags,
            departurePoint = ramp.anchorOnCorridor,
          )
        }

      val incomingWorld =
        sliceWorldPath(
          entryTimeline?.way ?: matched.way,
          entryTimeline?.nodeId?.let { nid -> entryTimeline.way.nodeIds.indexOf(nid).coerceAtLeast(0) } ?: matched.segmentIndex,
          matched.forwardAlongWay,
          takeBack = true,
          maxMeters = 60.0,
        )
      val outgoingSpanM = (clusterMaxDist - clusterMinDist + 90.0).coerceIn(90.0, 300.0)
      val outgoingWorld =
        corridorTimeline
          .filter { it.distMeters in clusterMinDist..(clusterMinDist + outgoingSpanM) }
          .map { it.point }
          .ifEmpty {
            sliceWorldPath(
              entryTimeline?.way ?: matched.way,
              entryTimeline?.nodeId?.let { nid -> entryTimeline.way.nodeIds.indexOf(nid).coerceAtLeast(0) } ?: matched.segmentIndex,
              matched.forwardAlongWay,
              takeBack = false,
              maxMeters = 90.0,
            )
          }

      val crossingLocal =
        crossingRoadWays.firstOrNull()?.points?.map { GeoMath.projectToHeadingFrame(anchorPt, anchorHeading, it) }
          ?: emptyList()

      val interchangeFeature =
        RoadFeature(
          index = 1,
          type = classified.type,
          distanceMeters = clusterMinDist,
          rangeEndDistanceMeters = clusterMaxDist.takeIf { it > clusterMinDist + 5.0 },
          anchor = anchorPt,
          anchorNodeId = entryTimeline?.nodeId,
          incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(anchorPt, anchorHeading, it) },
          incomingWorldPoints = incomingWorld,
          outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(anchorPt, anchorHeading, it) },
          outgoingMainWorldPoints = outgoingWorld,
          branches = branches,
          osmTags = entryTimeline?.way?.tags ?: matched.way.tags,
          isBridge = gradeSepFeatures.any { it.distanceMeters in (clusterMinDist - 20.0)..(clusterMaxDist + 20.0) && (it.isBridge || it.type == FeatureType.BRIDGE) },
          isTunnel = gradeSepFeatures.any { it.distanceMeters in (clusterMinDist - 20.0)..(clusterMaxDist + 20.0) && (it.isTunnel || it.type == FeatureType.TUNNEL) },
          source =
            if (clusterLinkWays.any { it.source == GraphDataSource.OVERPASS }) GraphDataSource.OVERPASS
            else matched.way.source,
          ruleId = classified.ruleId,
          confidence = classified.confidence,
          crossingLocalPoints = crossingLocal,
          hiddenSubFeatures = hiddenRaw,
        )

      results += interchangeFeature to hiddenRaw.mapTo(HashSet()) { it.index }
    }

    return results
  }

  private fun collectReachableLinkChainIds(
    graph: RoadGraph,
    directSeeds: List<OsmWay>,
    corridorNodeDists: Map<Long, Double>,
    consumedLinkIds: Set<Long>,
    maxHops: Int = 3,
  ): Set<Long> {
    if (directSeeds.isEmpty()) return emptySet()
    val visited = HashSet<Long>()
    // Queue stores (way, hop, isExitFlow) — isExitFlow=true travels forward along oneway; false travels reverse along oneway
    val queue = ArrayDeque<Triple<OsmWay, Int, Boolean>>()

    for (seed in directSeeds) {
      val sharedNids = seed.nodeIds.filter { it in corridorNodeDists }
      var addedMode = false
      for (nid in sharedNids) {
        val idx = seed.nodeIds.indexOf(nid)
        if (idx < 0) continue
        val ow = seed.tags.effectiveOneway()
        val canLeaveFromCorridor =
          (idx + 1 < seed.points.size && ow != "-1") ||
            (idx - 1 >= 0 && ow != "yes")
        val canEnterCorridor =
          (idx - 1 >= 0 && ow != "-1") ||
            (idx + 1 < seed.points.size && ow != "yes")
        if (canLeaveFromCorridor) {
          visited += seed.id
          queue.addLast(Triple(seed, 0, true))
          addedMode = true
        }
        if (canEnterCorridor) {
          visited += seed.id
          queue.addLast(Triple(seed, 0, false))
          addedMode = true
        }
      }
      if (!addedMode && seed.id !in visited) {
        visited += seed.id
        queue.addLast(Triple(seed, 0, true))
      }
    }

    while (queue.isNotEmpty()) {
      val (curr, hop, exitFlow) = queue.removeFirst()
      if (hop >= maxHops) continue
      val ow = curr.tags.effectiveOneway()
      // Collect nodes reachable on curr in the traversal direction
      val reachableNodes =
        when {
          ow == null || ow == "no" -> curr.nodeIds
          exitFlow && ow == "yes" -> curr.nodeIds.drop(1)
          exitFlow && ow == "-1" -> curr.nodeIds.dropLast(1)
          !exitFlow && ow == "yes" -> curr.nodeIds.dropLast(1)
          !exitFlow && ow == "-1" -> curr.nodeIds.drop(1)
          else -> curr.nodeIds
        }

      for (nid in reachableNodes) {
        for (nextId in graph.nodeToWays[nid].orEmpty()) {
          if (nextId == curr.id || nextId in consumedLinkIds || nextId in visited) continue
          val nextWay = graph.ways[nextId] ?: continue
          if (nextWay.tags.highway?.lowercase() !in LINK_HIGHWAYS) continue
          val nIdx = nextWay.nodeIds.indexOf(nid)
          if (nIdx < 0) continue
          val nextOw = nextWay.tags.effectiveOneway()
          val validTransition =
            if (exitFlow) {
              (nIdx + 1 < nextWay.points.size && nextOw != "-1") ||
                (nIdx - 1 >= 0 && nextOw != "yes")
            } else {
              (nIdx - 1 >= 0 && nextOw != "-1") ||
                (nIdx + 1 < nextWay.points.size && nextOw != "yes")
            }
          if (validTransition) {
            visited += nextId
            queue.addLast(Triple(nextWay, hop + 1, exitFlow))
          }
        }
      }
    }
    return visited
  }

  private fun buildLogicalRamps(
    graph: RoadGraph,
    clusterLinks: List<OsmWay>,
    corridorTimeline: List<CorridorPointWithDist>,
    corridorWayIds: Set<Long>,
    fallbackCenterPt: GeoPoint,
    fallbackDist: Double,
  ): List<LogicalRamp> {
    val clusterIds = clusterLinks.mapTo(HashSet()) { it.id }
    val usedIds = HashSet<Long>()
    val ramps = mutableListOf<LogicalRamp>()

    for (seed in clusterLinks) {
      if (seed.id in usedIds) continue
      val chain = mutableListOf(seed)
      usedIds += seed.id

      // Extend through link-only joints
      fun extend(fromWay: OsmWay, atStart: Boolean) {
        var curr = fromWay
        var nodeId = if (atStart) curr.nodeIds.firstOrNull() else curr.nodeIds.lastOrNull()
        var guard = 0
        while (nodeId != null && guard++ < 6) {
          val incident = graph.nodeToWays[nodeId].orEmpty().mapNotNull { graph.ways[it] }
          val hasNonLink = incident.any { it.tags.highway?.lowercase() !in LINK_HIGHWAYS }
          if (hasNonLink) break
          val nextLink = incident.firstOrNull { it.id in clusterIds && it.id !in usedIds } ?: break
          usedIds += nextLink.id
          chain += nextLink
          nodeId = if (nextLink.nodeIds.firstOrNull() == nodeId) nextLink.nodeIds.lastOrNull() else nextLink.nodeIds.firstOrNull()
        }
      }

      extend(seed, atStart = true)
      extend(seed, atStart = false)

      // Order merged polyline points
      val pts = mergeChainPoints(chain)
      val (cumTurn, radius) = computeCumulativeTurnAndRadius(pts)
      val isLoop = cumTurn >= 200.0 && radius < 120.0
      val hasGradeStruct =
        chain.any { w ->
          (w.tags.bridge != null && w.tags.bridge != "no") ||
            (w.tags.tunnel != null && w.tags.tunnel != "no") ||
            effectiveLayer(w.tags) != 0
        }
      val isFlyover = !isLoop && hasGradeStruct && radius > 120.0

      // Find corridor anchor & distance
      var bestTimeline: CorridorPointWithDist? = null
      var bestAnchorWay = seed
      var bestNodeOnSeed = seed.nodeIds.firstOrNull()
      for (w in chain) {
        for (nid in w.nodeIds) {
          val cp = corridorTimeline.firstOrNull { it.nodeId == nid }
          if (cp != null && (bestTimeline == null || cp.distMeters < bestTimeline.distMeters)) {
            bestTimeline = cp
            bestAnchorWay = w
            bestNodeOnSeed = nid
          }
        }
      }

      val dist = bestTimeline?.distMeters ?: fallbackDist
      val worldSlice: List<GeoPoint>
      val status: BranchStatus
      val entryBearing: Double
      if (bestTimeline != null && bestNodeOnSeed != null) {
        val idx = bestAnchorWay.nodeIds.indexOf(bestNodeOnSeed).coerceAtLeast(0)
        val canFwd = idx + 1 < bestAnchorWay.points.size
        worldSlice = sliceWorldPath(bestAnchorWay, idx, canFwd, takeBack = false, maxMeters = 60.0)
        status = evaluateBranchStatus(bestAnchorWay, canFwd, TravelMode.DRIVING)
        entryBearing =
          if (worldSlice.size >= 2) GeoMath.bearingDeg(worldSlice[0], worldSlice[1])
          else bestTimeline.bearingDeg
      } else {
        worldSlice = pts.take(6)
        status = evaluateBranchStatus(seed, true, TravelMode.DRIVING)
        entryBearing =
          if (pts.size >= 2) GeoMath.bearingDeg(pts[0], pts[1])
          else GeoMath.bearingDeg(fallbackCenterPt, pts.first())
      }

      ramps +=
        LogicalRamp(
          primaryWay = bestAnchorWay,
          ways = chain,
          points = pts,
          cumTurnDeg = cumTurn,
          radiusMeters = radius,
          isLoop = isLoop,
          isFlyover = isFlyover,
          corridorDistMeters = dist,
          anchorOnCorridor = bestTimeline?.point,
          entryBearingDeg = entryBearing,
          worldSliceFromCorridor = worldSlice,
          branchStatus = status,
        )
    }
    return ramps
  }

  private fun mergeChainPoints(chain: List<OsmWay>): List<GeoPoint> {
    if (chain.size == 1) return chain.first().points
    val remaining = chain.toMutableList()
    val pts = remaining.removeAt(0).points.toMutableList()
    var progress = true
    while (remaining.isNotEmpty() && progress) {
      progress = false
      val it = remaining.iterator()
      while (it.hasNext()) {
        val next = it.next().points
        if (next.size < 2) {
          it.remove()
          continue
        }
        when {
          GeoMath.haversineMeters(pts.last(), next.first()) < 3.0 -> {
            pts.addAll(next.drop(1))
            it.remove()
            progress = true
          }
          GeoMath.haversineMeters(pts.last(), next.last()) < 3.0 -> {
            pts.addAll(next.reversed().drop(1))
            it.remove()
            progress = true
          }
          GeoMath.haversineMeters(pts.first(), next.last()) < 3.0 -> {
            val head = next.dropLast(1)
            pts.addAll(0, head)
            it.remove()
            progress = true
          }
          GeoMath.haversineMeters(pts.first(), next.first()) < 3.0 -> {
            val head = next.reversed().dropLast(1)
            pts.addAll(0, head)
            it.remove()
            progress = true
          }
        }
      }
    }
    return pts
  }

  private fun computeCumulativeTurnAndRadius(points: List<GeoPoint>): Pair<Double, Double> {
    if (points.size < 3) return 0.0 to 1_000.0
    var cumTurn = 0.0
    var signedTurn = 0.0
    var prevB: Double? = null
    for (i in 0 until points.lastIndex) {
      if (GeoMath.haversineMeters(points[i], points[i + 1]) < 1.0) continue
      val b = GeoMath.bearingDeg(points[i], points[i + 1])
      if (prevB != null) {
        val d = GeoMath.signedAngleDelta(prevB, b)
        cumTurn += abs(d)
        signedTurn += d
      }
      prevB = b
    }

    val totalLen = GeoMath.polylineLengthMeters(points)
    val arcRadius =
      if (cumTurn >= 5.0) {
        totalLen / Math.toRadians(cumTurn)
      } else {
        1_000.0
      }

    val radius =
      if (cumTurn >= 160.0) {
        val cLat = points.map { it.lat }.average()
        val cLon = points.map { it.lon }.average()
        val centroid = GeoPoint(cLat, cLon)
        val centroidRadius = points.map { GeoMath.haversineMeters(centroid, it) }.average()
        min(centroidRadius, arcRadius)
      } else {
        arcRadius
      }
    return cumTurn to radius
  }

  private fun findInterchangeCrossingWays(
    graph: RoadGraph,
    gradeSepFeatures: List<RoadFeature>,
    clusterLinks: List<OsmWay>,
    corridorWayIds: Set<Long>,
    centerPt: GeoPoint,
  ): List<OsmWay> {
    val clusterNodes = clusterLinks.flatMapTo(HashSet()) { it.nodeIds }
    val crossing = linkedSetOf<OsmWay>()
    for (nid in clusterNodes) {
      for (wId in graph.nodeToWays[nid].orEmpty()) {
        if (wId in corridorWayIds) continue
        val w = graph.ways[wId] ?: continue
        val hw = w.tags.highway?.lowercase() ?: continue
        if (hw in LINK_HIGHWAYS || hw in NON_DRIVING_HIGHWAYS) continue
        crossing += w
      }
    }
    if (crossing.isEmpty()) {
      gradeSepFeatures.forEach { feat ->
        feat.anchorNodeId?.let { aid -> graph.ways[aid]?.let { if (it.id !in corridorWayIds) crossing += it } }
      }
    }
    if (crossing.isEmpty()) {
      for (w in graph.ways.values) {
        if (w.id in corridorWayIds) continue
        val hw = w.tags.highway?.lowercase() ?: continue
        if (hw in LINK_HIGHWAYS || hw in NON_DRIVING_HIGHWAYS) continue
        if (w.points.any { GeoMath.haversineMeters(centerPt, it) < 120.0 }) {
          crossing += w
        }
      }
    }
    return crossing.toList()
  }

  private fun classifyInterchangeCluster(
    graph: RoadGraph,
    ramps: List<LogicalRamp>,
    crossingRoadWays: List<OsmWay>,
    centerPt: GeoPoint,
  ): ClassificationOutcome {
    if (ramps.size > 6) {
      return ClassificationOutcome(FeatureType.INTERCHANGE, "interchange_generic_large", 0.78)
    }
    val loopCount = ramps.count { it.isLoop }
    val nonLoopRamps = ramps.filter { !it.isLoop }
    val flyoverCount = ramps.count { it.isFlyover }

    // 1. CLOVERLEAF: >= 3 loop ramps (0.8 with 3, 0.9 with 4)
    if (loopCount >= 3) {
      val conf = if (loopCount >= 4) 0.90 else 0.80
      return ClassificationOutcome(FeatureType.CLOVERLEAF, "interchange_cloverleaf", conf)
    }

    // 2. DIAMOND: 4 ramps, no loops, each turning < 60deg and meeting crossing road at-grade on both sides
    if (ramps.size == 4 && loopCount == 0 && ramps.all { it.cumTurnDeg < 60.0 }) {
      val crossingWay = crossingRoadWays.firstOrNull()
      if (crossingWay != null && crossingWay.points.size >= 2) {
        val crossBearing = GeoMath.bearingDeg(crossingWay.points.first(), crossingWay.points.last())
        val crossingNodes = crossingRoadWays.flatMapTo(HashSet()) { it.nodeIds }
        var negSide = false
        var posSide = false
        for (ramp in ramps) {
          val rampNodeIds = ramp.ways.flatMapTo(HashSet()) { it.nodeIds }
          val shared = rampNodeIds.intersect(crossingNodes)
          for (sn in shared) {
            val pt = graph.nodes[sn]?.point ?: continue
            // At-grade check: same effective layer as a crossing way sharing node
            val crossSharing =
              crossingRoadWays.firstOrNull { sn in it.nodeIds } ?: continue
            val atGrade = effectiveLayer(ramp.primaryWay.tags) == effectiveLayer(crossSharing.tags) ||
              (ramp.primaryWay.tags.layer == null && crossSharing.tags.layer == null)
            if (!atGrade) continue
            val local = GeoMath.projectToHeadingFrame(centerPt, crossBearing, pt)
            if (local.yMeters < -12.0) negSide = true
            if (local.yMeters > 12.0) posSide = true
          }
        }
        if (negSide && posSide) {
          return ClassificationOutcome(FeatureType.DIAMOND, "interchange_diamond", 0.85)
        }
      }
    }

    // 3. TRUMPET: exactly 1 loop ramp, 2-3 other ramps, crossing road ends at the interchange
    if (loopCount == 1 && nonLoopRamps.size in 2..3) {
      val crossingEndsAtInterchange =
        if (crossingRoadWays.isEmpty()) {
          false
        } else {
          // Check if crossing road has a terminal endpoint inside/at the interchange OR only lies on one side
          val allCrossNodes = crossingRoadWays.flatMap { it.nodeIds }.distinct()
          val crossEndsAtCluster =
            allCrossNodes.any { nid ->
              val pt = graph.nodes[nid]?.point ?: return@any false
              if (GeoMath.haversineMeters(centerPt, pt) > 350.0) return@any false
              val inc = graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }
              val nonLinkInc = inc.count { it.tags.highway?.lowercase() !in LINK_HIGHWAYS }
              val linkInc = inc.count { it.tags.highway?.lowercase() in LINK_HIGHWAYS }
              nonLinkInc == 1 && linkInc >= 1
            }
          val crossPts = crossingRoadWays.flatMap { it.points }
          val refCrossBearing =
            crossingRoadWays.firstOrNull()?.let { GeoMath.bearingDeg(it.points.first(), it.points.last()) } ?: 0.0
          val yVals = crossPts.map { GeoMath.projectToHeadingFrame(centerPt, refCrossBearing, it).yMeters }
          val spansBothSides = (yVals.minOrNull() ?: 0.0) < -30.0 && (yVals.maxOrNull() ?: 0.0) > 30.0
          crossEndsAtCluster || !spansBothSides
        }
      if (crossingEndsAtInterchange) {
        return ClassificationOutcome(FeatureType.TRUMPET, "interchange_trumpet", 0.80)
      }
    }

    // 4. DIRECTIONAL: >= 2 flyover links (bridge/tunnel) with radius > 120m and no loops (conf 0.7 -> shown as generic)
    if (flyoverCount >= 2 && loopCount == 0) {
      return ClassificationOutcome(FeatureType.DIRECTIONAL, "interchange_directional", 0.70)
    }

    // 5. Generic INTERCHANGE
    return ClassificationOutcome(FeatureType.INTERCHANGE, "interchange_generic", 0.75)
  }

  private fun appendCompositeCensusHits(
    graph: RoadGraph,
    center: GeoPoint,
    mode: TravelMode,
    radiusMeters: Double,
    hits: MutableList<CensusHit>,
    addHit: (CensusHit) -> Unit,
    computeJumpBefore: (OsmWay, Int, Boolean, GeoPoint) -> Pair<GeoPoint, Double>,
  ) {
    // 1) STAGGERED_JUNCTION census from T_JUNCTION pairs in raw hits
    val tHits = hits.filter { it.type == FeatureType.T_JUNCTION }
    val maxStaggerM = if (mode == TravelMode.DRIVING) 80.0 else 40.0
    if (tHits.size >= 2) {
      val roadNodes = HashMap<Long, MutableList<OsmWay>>()
      for (w in graph.ways.values) {
        if (!isRelevantForMode(w, mode)) continue
        for (nid in w.nodeIds) roadNodes.getOrPut(nid) { mutableListOf() }.add(w)
      }
      val paired = HashSet<Int>()
      for (i in 0 until tHits.lastIndex) {
        if (i in paired) continue
        val h1 = tHits[i]
        for (j in i + 1 until tHits.size) {
          if (j in paired) continue
          val h2 = tHits[j]
          val distApart = GeoMath.haversineMeters(h1.anchor, h2.anchor)
          if (distApart !in 1.0..maxStaggerM) continue
          val mainBearing = GeoMath.bearingDeg(h1.anchor, h2.anchor)
          // Find minor branches at h1 & h2
          val w1Minor =
            graph.ways.values.firstOrNull { w ->
              isRelevantForMode(w, mode) &&
                w.points.size >= 2 &&
                GeoMath.haversineMeters(w.points.first(), h1.anchor) < 2.0 &&
                GeoMath.absAngleDiff(mainBearing, GeoMath.bearingDeg(w.points[0], w.points[1])) in 45.0..135.0
            } ?: continue
          val w2Minor =
            graph.ways.values.firstOrNull { w ->
              w.id != w1Minor.id &&
                isRelevantForMode(w, mode) &&
                w.points.size >= 2 &&
                GeoMath.haversineMeters(w.points.first(), h2.anchor) < 2.0 &&
                GeoMath.absAngleDiff(mainBearing, GeoMath.bearingDeg(w.points[0], w.points[1])) in 45.0..135.0
            } ?: continue
          val b1 = GeoMath.bearingDeg(w1Minor.points[0], w1Minor.points[1])
          val b2 = GeoMath.bearingDeg(w2Minor.points[0], w2Minor.points[1])
          val s1 = GeoMath.signedAngleDelta(mainBearing, b1)
          val s2 = GeoMath.signedAngleDelta(mainBearing, b2)
          if (s1 * s2 >= 0.0) continue
          if (GeoMath.absAngleDiff(b1, (b2 + 180.0) % 360.0) > 20.0) continue

          paired += i
          paired += j
          val jp = GeoMath.offsetPoint(h1.anchor, (mainBearing + 180.0) % 360.0, 150.0)
          addHit(
            CensusHit(
              FeatureType.STAGGERED_JUNCTION,
              h1.distFromCenter,
              h1.anchor,
              jp,
              mainBearing,
              "STAGGER_${i}_$j",
            ),
          )
          break
        }
      }
    }

    // 2) DIVIDED_ROAD & MEDIAN_OPENING census
    val onewayWays =
      graph.ways.values.filter { w ->
        w.points.size >= 2 &&
          w.tags.effectiveOneway() in ONEWAY_VALUES &&
          w.tags.highway?.lowercase() !in LINK_HIGHWAYS &&
          isRelevantForMode(w, mode) &&
          GeoMath.haversineMeters(center, w.points[w.points.size / 2]) <= radiusMeters + 300.0
      }
    val pairedDividedWays = HashSet<Long>()
    val partnerWayIds = HashSet<Long>()
    for (i in onewayWays.indices) {
      val w1 = onewayWays[i]
      if (w1.id in pairedDividedWays) continue
      val p1 = directedWayPoints(w1) ?: continue
      val mid1 = p1[p1.size / 2]
      for (j in i + 1 until onewayWays.size) {
        val w2 = onewayWays[j]
        val mid2 = w2.points[w2.points.size / 2]
        if (abs(mid1.lat - mid2.lat) > 0.015 || abs(GeoMath.unwrapLonDelta(mid1.lon - mid2.lon)) > 0.018) continue
        if (!sameRoadIdentityForDivided(w1.tags, w2.tags)) continue
        val p2 = directedWayPoints(w2) ?: continue
        val meas = measureParallelOverlap(p1, p2, maxLateralMeters = 60.0) ?: continue
        if (meas.lateralMeters in 3.0..60.0 && meas.oppositeDirectedDiffDeg < 20.0 && meas.overlapMeters > 100.0) {
          pairedDividedWays += w1.id
          pairedDividedWays += w2.id
          partnerWayIds += w1.id
          partnerWayIds += w2.id
          val mid = p1[p1.size / 2]
          val d = GeoMath.haversineMeters(center, mid)
          val (jp, hdg) = computeJumpBefore(w1, 0, true, w1.points.first())
          addHit(CensusHit(FeatureType.DIVIDED_ROAD, d, mid, jp, hdg, "DIV_${w1.id}_${w2.id}"))
          break
        }
      }
    }

    if (partnerWayIds.isNotEmpty()) {
      val partnerNodes =
        partnerWayIds.flatMapTo(HashSet()) { id -> graph.ways[id]?.nodeIds.orEmpty() }
      for (conn in graph.ways.values) {
        if (conn.id in partnerWayIds || conn.points.size < 2 || !isRelevantForMode(conn, mode)) continue
        if (GeoMath.polylineLengthMeters(conn.points) > 80.0) continue
        val sharedCount = conn.nodeIds.count { it in partnerNodes }
        if (sharedCount >= 2) {
          val anchor = conn.points.first()
          val d = GeoMath.haversineMeters(center, anchor)
          if (d <= radiusMeters) {
            val n0 = conn.nodeIds.firstOrNull()
            val hostWay = n0?.let { nid -> graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }.firstOrNull { it.id in partnerWayIds } } ?: conn
            val (jp, hdg) = computeJumpBefore(hostWay, 0, true, anchor)
            addHit(CensusHit(FeatureType.MEDIAN_OPENING, d, anchor, jp, hdg, "MED_${conn.id}"))
          }
        }
      }
    }

    // 3) FRONTAGE_ROAD census
    val mainHighways =
      graph.ways.values.filter { w ->
        w.points.size >= 2 &&
          isRelevantForMode(w, mode) &&
          highwayRank(w.tags.highway) >= 3 &&
          GeoMath.haversineMeters(center, w.points[w.points.size / 2]) <= radiusMeters + 300.0
      }
    for (par in graph.ways.values) {
      if (par.points.size < 2 || !isRelevantForMode(par, mode)) continue
      val hw = par.tags.highway?.lowercase() ?: continue
      if (hw in LINK_HIGHWAYS) continue
      val rPar = highwayRank(hw)
      if (hw == "service" && mode == TravelMode.DRIVING && par.tags.service?.lowercase() in IGNORED_DRIVING_SERVICES) continue
      val parNodes = par.nodeIds.toHashSet()
      val host =
        mainHighways.firstOrNull { mh ->
          mh.id != par.id &&
            (hw == "service" || rPar in 1 until highwayRank(mh.tags.highway)) &&
            measureParallelOverlap(mh.points, par.points, 40.0)?.let { m ->
              m.lateralMeters in 2.0..40.0 && m.undirectedBearingDiffDeg < 15.0 && m.overlapMeters > 80.0
            } == true &&
            (parNodes.any { it in mh.nodeIds } ||
              graph.ways.values.any { c ->
                c.id != par.id && c.id != mh.id && c.points.size >= 2 &&
                  GeoMath.polylineLengthMeters(c.points) <= 80.0 &&
                  c.nodeIds.any { it in parNodes } && c.nodeIds.any { it in mh.nodeIds }
              })
        }
      if (host != null) {
        val anchor = par.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(host, 0, true, host.points.first())
          addHit(CensusHit(FeatureType.FRONTAGE_ROAD, d, anchor, jp, hdg, "FR_${par.id}"))
        }
      }
    }

    // 4) INTERCHANGE cluster census (Driving)
    if (mode == TravelMode.DRIVING) {
      val linkWays = graph.ways.values.filter { it.tags.highway?.lowercase() in LINK_HIGHWAYS && it.points.size >= 2 }
      val gradeWays =
        graph.ways.values.filter { w ->
          w.points.size >= 2 &&
            (effectiveLayer(w.tags) != 0 || (w.tags.bridge != null && w.tags.bridge != "no") || (w.tags.tunnel != null && w.tags.tunnel != "no"))
        }
      val seenClusterKeys = HashSet<Long>()
      for (gw in gradeWays) {
        if (gw.id in seenClusterKeys) continue
        val gwMid = gw.points[gw.points.size / 2]
        val d = GeoMath.haversineMeters(center, gwMid)
        if (d > radiusMeters) continue
        val gwNodes = gw.nodeIds.associateWith { 0.0 }
        val directSeedLinks =
          linkWays.filter { lw -> lw.nodeIds.any { it in gwNodes } }
        val reachableIds =
          collectReachableLinkChainIds(
            graph = graph,
            directSeeds = directSeedLinks,
            corridorNodeDists = gwNodes,
            consumedLinkIds = emptySet(),
            maxHops = 3,
          )
        val nearbyLinks = linkWays.filter { it.id in reachableIds }
        if (nearbyLinks.size < 2) continue
        seenClusterKeys += gw.id
        val ramps =
          buildLogicalRamps(
            graph = graph,
            clusterLinks = nearbyLinks,
            corridorTimeline = emptyList(),
            corridorWayIds = hashSetOf(gw.id),
            fallbackCenterPt = gwMid,
            fallbackDist = d,
          )
        if (ramps.size < 2) continue
        val crossing =
          findInterchangeCrossingWays(
            graph = graph,
            gradeSepFeatures = emptyList(),
            clusterLinks = nearbyLinks,
            corridorWayIds = hashSetOf(gw.id),
            centerPt = gwMid,
          )
        val outcome = classifyInterchangeCluster(graph, ramps, crossing, gwMid)
        val effectiveType =
          if (outcome.type != FeatureType.INTERCHANGE && outcome.confidence < 0.8) FeatureType.INTERCHANGE else outcome.type
        val (jp, hdg) = computeJumpBefore(gw, 0, true, gw.points.first())
        addHit(CensusHit(effectiveType, d, gwMid, jp, hdg, "IC_${gw.id}"))
      }
    }
  }

  private data class ProjectedCorridorHit(
    val point: GeoPoint,
    val distMeters: Double,
    val lateralMeters: Double,
    val bearingDeg: Double,
    val way: OsmWay,
    val segIdx: Int,
    val forward: Boolean,
  )

  private fun projectPointOntoTracedSegments(
    target: GeoPoint,
    tracedSegments: List<TracedSegment>,
    matched: RoadCandidate,
  ): ProjectedCorridorHit? {
    var best: ProjectedCorridorHit? = null
    for (seg in tracedSegments) {
      val proj = GeoMath.projectPointOnSegment(target, seg.p1, seg.p2)
      if (best == null || proj.distanceMeters < best.lateralMeters) {
        best =
          ProjectedCorridorHit(
            point = proj.snappedPoint,
            distMeters = seg.cumDistAtP1 + seg.segLenMeters * proj.t,
            lateralMeters = proj.distanceMeters,
            bearingDeg = seg.bearingDeg,
            way = seg.way,
            segIdx = seg.idx1,
            forward = seg.forward,
          )
      }
    }
    return best
  }

  private data class RawCurveCandidate(
    val startSampleIdx: Int,
    val endSampleIdx: Int,
    val startDist: Double,
    val endDist: Double,
    val totalAngleDeg: Double,
    val minRadiusMeters: Double,
    val direction: RelativeDirection,
    val startPt: GeoPoint,
  )

  private fun detectPathCurves(
    matched: RoadCandidate,
    tracedSegments: List<TracedSegment>,
    maxLookahead: Double,
  ): List<RoadFeature> {
    if (tracedSegments.isEmpty()) return emptyList()
    val rawPts = ArrayList<GeoPoint>(tracedSegments.size + 1)
    rawPts += matched.snappedPoint
    for (seg in tracedSegments) {
      if (GeoMath.haversineMeters(rawPts.last(), seg.p2) > 0.3) {
        rawPts += seg.p2
      }
    }
    val curves = extractCurveFeaturesFromPoints(rawPts, source = matched.way.source, osmTags = matched.way.tags)
    return curves.filter { c ->
      if (c.distanceMeters > maxLookahead) return@filter false
      // Going around a square / roundabout is not a "sharp curve" (was "Curve 179°" on squares).
      val end = (c.curveEndDistanceMeters ?: (c.distanceMeters + 40.0)).coerceAtLeast(c.distanceMeters)
      tracedSegments.none { seg ->
        seg.cumDistAtP1 <= end && seg.cumDistAtP1 + seg.segLenMeters >= c.distanceMeters && isSquareOrRoundabout(seg.way.tags)
      }
    }
  }

  private val SQUARE_NAME_HINTS = listOf("square", "roundabout", "circle", "ميدان", "دوار", "دوران")

  internal fun isSquareOrRoundabout(tags: OsmTags): Boolean {
    if (tags.junction?.lowercase() in setOf("roundabout", "circular")) return true
    val names = listOfNotNull(tags.name, tags.nameEn, tags.nameAr).map { it.lowercase() }
    return names.any { n -> SQUARE_NAME_HINTS.any { it in n } }
  }

  private fun detectWayCurvesForCensus(way: OsmWay): List<RoadFeature> =
    extractCurveFeaturesFromPoints(way.points, source = way.source, osmTags = way.tags)

  private fun resamplePathEveryMeters(
    points: List<GeoPoint>,
    stepMeters: Double = 5.0,
  ): Pair<List<GeoPoint>, DoubleArray> {
    if (points.size < 2) return emptyList<GeoPoint>() to DoubleArray(0)
    val resampled = ArrayList<GeoPoint>()
    val dists = ArrayList<Double>()
    resampled += points.first()
    dists += 0.0

    var nextSampleDist = stepMeters
    var accum = 0.0
    for (i in 0 until points.lastIndex) {
      val a = points[i]
      val b = points[i + 1]
      val segLen = GeoMath.haversineMeters(a, b)
      if (segLen < 0.05) continue
      while (accum + segLen >= nextSampleDist) {
        val t = ((nextSampleDist - accum) / segLen).coerceIn(0.0, 1.0)
        resampled += GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
        dists += nextSampleDist
        nextSampleDist += stepMeters
      }
      accum += segLen
    }
    if (accum - dists.last() >= 1.5) {
      resampled += points.last()
      dists += accum
    }
    return resampled to dists.toDoubleArray()
  }

  private fun extractCurveFeaturesFromPoints(
    points: List<GeoPoint>,
    source: GraphDataSource,
    osmTags: OsmTags,
  ): List<RoadFeature> {
    val (samples, dists) = resamplePathEveryMeters(points, 5.0)
    if (samples.size < 4) return emptyList()

    val segCount = samples.size - 1
    val segBearings = DoubleArray(segCount) { i -> GeoMath.bearingDeg(samples[i], samples[i + 1]) }
    val stepTurns = DoubleArray(segCount)
    val cumHeading = DoubleArray(segCount)
    for (i in 1 until segCount) {
      val d = GeoMath.signedAngleDelta(segBearings[i - 1], segBearings[i])
      stepTurns[i] = d
      cumHeading[i] = cumHeading[i - 1] + d
    }

    // 40 m sliding window heading change centered around each vertex
    val windowHalfSteps = 4 // 4 * 5m back + 4 * 5m ahead = 40m window
    val windowDelta = DoubleArray(segCount) { i ->
      val wStart = (i - windowHalfSteps).coerceAtLeast(0)
      val wEnd = (i + windowHalfSteps).coerceAtMost(segCount - 1)
      cumHeading[wEnd] - cumHeading[wStart]
    }

    // Group continuous turning in one direction
    val rawRuns = mutableListOf<RawCurveCandidate>()
    var i = 1
    while (i < segCount) {
      val sign =
        when {
          stepTurns[i] <= -1.2 || (stepTurns[i] < -0.3 && windowDelta[i] <= -12.0) -> -1
          stepTurns[i] >= 1.2 || (stepTurns[i] > 0.3 && windowDelta[i] >= 12.0) -> 1
          else -> 0
        }
      if (sign == 0) {
        i++
        continue
      }
      val startV = i
      var endV = i
      var j = i + 1
      while (j < segCount) {
        val st = stepTurns[j]
        val matchesSign =
          (sign < 0 && (st <= -1.0 || (st <= 0.3 && windowDelta[j] <= -12.0))) ||
            (sign > 0 && (st >= 1.0 || (st >= -0.3 && windowDelta[j] >= 12.0)))
        if (!matchesSign) break
        endV = j
        j++
      }

      val preIdx = (startV - 1).coerceAtLeast(0)
      val postSampleIdx = (endV + 1).coerceAtMost(samples.lastIndex)
      val totalAngle = abs(cumHeading[endV] - cumHeading[preIdx])
      if (totalAngle >= 8.0) {
        val startD = dists[preIdx]
        val endD = dists[postSampleIdx]
        val minRad = computeCurveMinRadius(samples, preIdx, postSampleIdx, startD, endD, totalAngle)
        rawRuns +=
          RawCurveCandidate(
            startSampleIdx = preIdx,
            endSampleIdx = postSampleIdx,
            startDist = startD,
            endDist = endD,
            totalAngleDeg = totalAngle,
            minRadiusMeters = minRad,
            direction = if (sign < 0) RelativeDirection.LEFT else RelativeDirection.RIGHT,
            startPt = samples[preIdx],
          )
      }
      i = endV + 1
    }

    if (rawRuns.isEmpty()) return emptyList()

    // Merge curves of the same direction within 30 m
    val merged = mutableListOf<RawCurveCandidate>()
    for (run in rawRuns) {
      val prev = merged.lastOrNull()
      if (prev != null && prev.direction == run.direction && (run.startDist - prev.endDist) <= 30.0) {
        val preIdx = prev.startSampleIdx
        val endV = (run.endSampleIdx - 1).coerceIn(preIdx, segCount - 1)
        val totalAngle = abs(cumHeading[endV] - cumHeading[preIdx])
        val startD = dists[preIdx]
        val endD = dists[run.endSampleIdx]
        val minRad = computeCurveMinRadius(samples, preIdx, run.endSampleIdx, startD, endD, totalAngle)
        merged[merged.lastIndex] =
          RawCurveCandidate(
            startSampleIdx = preIdx,
            endSampleIdx = run.endSampleIdx,
            startDist = startD,
            endDist = endD,
            totalAngleDeg = totalAngle,
            minRadiusMeters = minRad,
            direction = prev.direction,
            startPt = samples[preIdx],
          )
      } else {
        merged += run
      }
    }

    // Filter to qualifying SHARP_CURVE (>=45° & R<=85m) and HAIRPIN (>=120°)
    val qualified =
      merged.filter { c ->
        c.totalAngleDeg >= 120.0 || (c.totalAngleDeg >= 45.0 && c.minRadiusMeters <= 85.0)
      }
    if (qualified.isEmpty()) return emptyList()

    // S-bend sequence (>= 3 alternating curves within 250 m) -> ONE WINDING_ROAD feature
    val result = mutableListOf<RoadFeature>()
    var idx = 0
    while (idx < qualified.size) {
      val run = mutableListOf(qualified[idx])
      var k = idx + 1
      while (k < qualified.size) {
        val prev = run.last()
        val next = qualified[k]
        if (next.direction != prev.direction && (next.startDist - prev.endDist) <= 250.0 &&
          (next.startDist - run.first().startDist) <= 250.0
        ) {
          run += next
          k++
        } else {
          break
        }
      }

      if (run.size >= 3) {
        val first = run.first()
        val last = run.last()
        val sharpest = run.maxBy { it.totalAngleDeg }
        val heading = segBearings[first.startSampleIdx.coerceIn(0, segCount - 1)]
        val inStart = (first.startSampleIdx - 8).coerceAtLeast(0)
        val incomingWorld = samples.subList(inStart, (first.startSampleIdx + 1).coerceAtMost(samples.size))
        val outgoingWorld = samples.subList(first.startSampleIdx, (last.endSampleIdx + 1).coerceAtMost(samples.size))
        result +=
          RoadFeature(
            index = 1,
            type = FeatureType.WINDING_ROAD,
            distanceMeters = first.startDist,
            curveEndDistanceMeters = last.endDist,
            anchor = first.startPt,
            anchorNodeId = null,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(first.startPt, heading, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(first.startPt, heading, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = emptyList(),
            osmTags = osmTags,
            curveAngleDeg = sharpest.totalAngleDeg,
            curveRadiusMeters = sharpest.minRadiusMeters,
            curveDirection = sharpest.direction,
            windingCurveCount = run.size,
            source = source,
            ruleId = "geom_winding_road",
            confidence = 0.90,
          )
        idx = k
      } else {
        val c = qualified[idx]
        val fType = if (c.totalAngleDeg >= 120.0) FeatureType.HAIRPIN else FeatureType.SHARP_CURVE
        val heading = segBearings[c.startSampleIdx.coerceIn(0, segCount - 1)]
        val inStart = (c.startSampleIdx - 8).coerceAtLeast(0)
        val incomingWorld = samples.subList(inStart, (c.startSampleIdx + 1).coerceAtMost(samples.size))
        val outgoingWorld = samples.subList(c.startSampleIdx, (c.endSampleIdx + 1).coerceAtMost(samples.size))
        result +=
          RoadFeature(
            index = 1,
            type = fType,
            distanceMeters = c.startDist,
            curveEndDistanceMeters = c.endDist,
            anchor = c.startPt,
            anchorNodeId = null,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(c.startPt, heading, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(c.startPt, heading, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = emptyList(),
            osmTags = osmTags,
            curveAngleDeg = c.totalAngleDeg,
            curveRadiusMeters = c.minRadiusMeters,
            curveDirection = c.direction,
            source = source,
            ruleId = if (fType == FeatureType.HAIRPIN) "geom_hairpin_curve" else "geom_sharp_curve",
            confidence = 0.92,
          )
        idx++
      }
    }
    return result
  }

  private fun computeCurveMinRadius(
    samples: List<GeoPoint>,
    startIdx: Int,
    endIdx: Int,
    startDist: Double,
    endDist: Double,
    totalAngleDeg: Double,
  ): Double {
    val arcLen = (endDist - startDist).coerceAtLeast(5.0)
    var minRadius = arcLen / Math.toRadians(totalAngleDeg.coerceAtLeast(1.0))
    val chordStep = if (endIdx - startIdx >= 4) 2 else 1
    for (j in (startIdx + chordStep)..(endIdx - chordStep)) {
      val (ang, rad) = GeoMath.turningAngleAndRadius(samples[j - chordStep], samples[j], samples[j + chordStep])
      if (ang >= 8.0 && rad < minRadius) {
        minRadius = rad
      }
    }
    return minRadius.coerceAtLeast(3.0)
  }
}
