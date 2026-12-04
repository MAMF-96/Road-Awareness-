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
import com.example.domain.AnalyzerComposite.CompositeCacheKey
import com.example.domain.AnalyzerComposite.DRIVING_COMPOSITE_CORRIDOR_M
import com.example.domain.AnalyzerComposite.WALKING_COMPOSITE_CORRIDOR_M
import com.example.domain.AnalyzerComposite.applyCompositeGrouping
import com.example.domain.AnalyzerComposite.buildCellGroupKey
import com.example.domain.AnalyzerComposite.compositeAnalysisCache
import com.example.domain.AnalyzerComposite.compositeCacheLock
import com.example.domain.AnalyzerComposite.computeTaggedNodesHash
import com.example.domain.AnalyzerComposite.computeWaysSignatureHash
import com.example.domain.AnalyzerCurves.detectPathCurves
import com.example.domain.AnalyzerCycles.detectGeometricCyclesLocal
import com.example.domain.AnalyzerCycles.roundaboutCycleCache
import com.example.domain.AnalyzerDividedRoad.collectConnectedSameIdentityOneway
import com.example.domain.AnalyzerDividedRoad.detectDividedRoadPartner
import com.example.domain.AnalyzerDividedRoad.findContinuationWay
import com.example.domain.AnalyzerGeometry.waysInBox
import com.example.domain.AnalyzerJunctions.buildPointFeature
import com.example.domain.AnalyzerJunctions.classifyJunctionOrEndpoint
import com.example.domain.AnalyzerJunctions.classifyOverpassNodeTag
import com.example.domain.AnalyzerJunctions.extractOutgoingEdges
import com.example.domain.AnalyzerJunctions.isMinorJunctionOnArterial
import com.example.domain.AnalyzerJunctions.isNearUnloadedOrPendingTileBorder
import com.example.domain.AnalyzerJunctions.isWayCountedAtNode
import com.example.domain.AnalyzerJunctions.sideBranchFeature
import com.example.domain.AnalyzerRamps.detectGradeSeparatedCrossings
import com.example.domain.AnalyzerTags.WALKING_PATH_HIGHWAYS
import com.example.domain.AnalyzerTags.hasSameRefOrName
import com.example.domain.AnalyzerTags.isRoadWorksWay

object AheadGraphAnalyzer {
  fun clearCompositeCache() {
    synchronized(compositeCacheLock) {
      compositeAnalysisCache.clear()
      roundaboutCycleCache.clear()
    }
  }

  /** Fixed analysis horizon (about 3 km driving), never tied to speed. */
  fun computeLookaheadMeters(
    mode: TravelMode,
    configuredHorizonMeters: Double = AppConfig.DRIVING_DEFAULT_HORIZON_M,
  ): Double =
    if (mode == TravelMode.WALKING) AppConfig.WALKING_LOOKAHEAD_M else configuredHorizonMeters

  fun effectiveLayer(tags: OsmTags): Int = AnalyzerTags.effectiveLayer(tags = tags)

  internal data class TracedSegment(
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

  internal data class ClassificationOutcome(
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

  fun computeFeatureCensus(
    graph: RoadGraph,
    center: GeoPoint,
    mode: TravelMode,
    radiusMeters: Double = 1500.0,
  ): List<FeatureCensusEntry> = AnalyzerCensus.computeFeatureCensus(graph = graph, center = center, mode = mode, radiusMeters = radiusMeters)

  internal data class NextHop(
    val way: OsmWay,
    val nodeIndex: Int,
    val forward: Boolean,
    val reason: String = "",
  )

  internal fun isRelevantForMode(way: OsmWay, mode: TravelMode): Boolean = AnalyzerTags.isRelevantForMode(way = way, mode = mode)

  internal fun clusterSpeedBumps(sorted: List<RoadFeature>): List<RoadFeature> = AnalyzerJunctions.clusterSpeedBumps(sorted = sorted)

  fun evaluateBranchStatus(
    way: OsmWay,
    outgoingForward: Boolean,
    mode: TravelMode,
  ): BranchStatus = AnalyzerJunctions.evaluateBranchStatus(way = way, outgoingForward = outgoingForward, mode = mode)

  internal data class RampLeaf(
    val way: OsmWay,
    val points: List<GeoPoint>,
    val tags: OsmTags,
    val thenDirection: RelativeDirection,
  )

  internal data class ChainedRamp(val endNodeId: Long, val rampPoints: List<GeoPoint>, val leaves: List<RampLeaf>)

  internal fun chainedRampSplit(
    graph: RoadGraph,
    ramp: OsmWay,
    fromNodeId: Long,
    mode: TravelMode,
    incomingBearing: Double,
  ): ChainedRamp? = AnalyzerRamps.chainedRampSplit(graph = graph, ramp = ramp, fromNodeId = fromNodeId, mode = mode, incomingBearing = incomingBearing)

  internal fun isChainedRampPart(
    graph: RoadGraph,
    way: OsmWay,
    userWay: OsmWay,
    mode: TravelMode,
    travelBearingAt: (OsmWay, GeoPoint) -> Double?,
  ): Boolean = AnalyzerRamps.isChainedRampPart(graph = graph, way = way, userWay = userWay, mode = mode, travelBearingAt = travelBearingAt)

  internal fun flyoverUTurnChain(
    graph: RoadGraph,
    userWay: OsmWay,
    userBrg: Double,
    junctionNodeId: Long,
    first: OsmWay,
    mode: TravelMode,
  ): Set<Long>? = AnalyzerRamps.flyoverUTurnChain(graph = graph, userWay = userWay, userBrg = userBrg, junctionNodeId = junctionNodeId, first = first, mode = mode)

  internal fun isMedianUTurnConnector(
    graph: RoadGraph,
    connector: OsmWay,
    userWay: OsmWay,
    mode: TravelMode,
    junctionNodeId: Long? = null,
  ): Boolean = AnalyzerRamps.isMedianUTurnConnector(graph = graph, connector = connector, userWay = userWay, mode = mode, junctionNodeId = junctionNodeId)

  internal fun isSameNamedSquare(tagsA: OsmTags, tagsB: OsmTags): Boolean = AnalyzerTags.isSameNamedSquare(tagsA = tagsA, tagsB = tagsB)

  internal fun sliceWorldPath(
    way: OsmWay,
    fromIdx: Int,
    forward: Boolean,
    takeBack: Boolean,
    maxMeters: Double,
  ): List<GeoPoint> = AnalyzerDividedRoad.sliceWorldPath(way = way, fromIdx = fromIdx, forward = forward, takeBack = takeBack, maxMeters = maxMeters)

  internal fun sameRoadIdentityForDivided(tagsA: OsmTags, tagsB: OsmTags): Boolean = AnalyzerDividedRoad.sameRoadIdentityForDivided(tagsA = tagsA, tagsB = tagsB)

  internal fun findMinorSideBranch(feature: RoadFeature): RoadBranch? = AnalyzerJunctions.findMinorSideBranch(feature = feature)

  internal fun isSquareOrRoundabout(tags: OsmTags): Boolean = AnalyzerCurves.isSquareOrRoundabout(tags = tags)

}
