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
import com.example.domain.AheadGraphAnalyzer.ClassificationOutcome
import com.example.domain.AheadGraphAnalyzer.evaluateBranchStatus
import com.example.domain.AnalyzerDividedRoad.CorridorPointWithDist
import com.example.domain.AnalyzerDividedRoad.sliceWorldPath
import com.example.domain.AnalyzerTags.LINK_HIGHWAYS
import com.example.domain.AnalyzerTags.NON_DRIVING_HIGHWAYS
import com.example.domain.AnalyzerTags.effectiveLayer

internal object AnalyzerInterchanges {
  internal data class LogicalRamp(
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

  internal fun groupInterchangesInCorridor(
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

  internal fun collectReachableLinkChainIds(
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

  internal fun buildLogicalRamps(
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

  internal fun findInterchangeCrossingWays(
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

  internal fun classifyInterchangeCluster(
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
}
