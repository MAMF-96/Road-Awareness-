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
import com.example.domain.AheadGraphAnalyzer.NextHop
import com.example.domain.AnalyzerCycles.RoundaboutCycleInfo
import com.example.domain.AnalyzerDividedRoad.sameRoadIdentityForDivided
import com.example.domain.AnalyzerDividedRoad.sliceWorldPath
import com.example.domain.AnalyzerGeometry.isTerminalLoopUnder25m
import com.example.domain.AnalyzerRamps.chainedRampSplit
import com.example.domain.AnalyzerRamps.flyoverRampChain
import com.example.domain.AnalyzerRamps.flyoverUTurnChain
import com.example.domain.AnalyzerRamps.isMedianUTurnConnector
import com.example.domain.AnalyzerTags.BARRIER_BLOCKING_TYPES
import com.example.domain.AnalyzerTags.BUMP_CLUSTER_M
import com.example.domain.AnalyzerTags.CHECKPOINT_BARRIER_TYPES
import com.example.domain.AnalyzerTags.IGNORED_DRIVING_SERVICES
import com.example.domain.AnalyzerTags.LINK_HIGHWAYS
import com.example.domain.AnalyzerTags.SPEED_BUMP_VALUES
import com.example.domain.AnalyzerTags.WALKING_PATH_HIGHWAYS
import com.example.domain.AnalyzerTags.hasSameRefOrName
import com.example.domain.AnalyzerTags.highwayRank
import com.example.domain.AnalyzerTags.isRelevantForMode
import com.example.domain.AnalyzerTags.isRoadWorksWay

internal object AnalyzerJunctions {
  internal fun isMinorJunctionOnArterial(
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

  internal data class RawEdge(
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

  internal fun isWayCountedAtNode(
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

  internal fun classifyOverpassNodeTag(tags: OsmTags): ClassificationOutcome? {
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

  internal fun extractOutgoingEdges(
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

  internal fun classifyJunctionOrEndpoint(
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
      // Traffic flowing INTO this node from behind is a slip merging in (entry), never the opposite carriageway.
      if (edge.status == BranchStatus.BLOCKED) return false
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

    val rampChain =
      if (flyoverEdge != null || hasOsmRoundabout || geomCycleId != null || branchEdges.size != 1 || branchEdges[0].way.id == incomingWay.id) {
        null
      } else {
        flyoverRampChain(graph, incomingWay, junctionNodeId, branchEdges[0].way, mode)
      }

    val outcome =
      (if (flyoverEdge != null) ClassificationOutcome(FeatureType.U_TURN, "flyover_u_turn", 0.9) else null)
        ?: (if (rampChain != null) ClassificationOutcome(FeatureType.FLYOVER_RAMP, "flyover_ramp", 0.9) else null) ?: classifyFeatureOutcome(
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
            leadsTo = BilingualName.destinationFromOsmTags(edge.way.tags)
              ?: rampChain?.firstNotNullOfOrNull { w -> BilingualName.fromOsmTags(w.tags).primaryText },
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

  internal fun isNearUnloadedOrPendingTileBorder(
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

  internal fun buildPointFeature(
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

  /** Top feature (node tag or next junction) within 300 m along the strongest non-chosen branch of a junction. */
  internal fun sideBranchFeature(graph: RoadGraph, feature: RoadFeature, mode: TravelMode): Pair<FeatureType, Double>? {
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

  internal fun findMinorSideBranch(feature: RoadFeature): RoadBranch? {
    val sideBranches =
      feature.branches.filter { br ->
        (br.relativeDirection == RelativeDirection.LEFT || br.relativeDirection == RelativeDirection.RIGHT) &&
          abs(br.bearingDeltaDeg) > 35.0 &&
          br.osmTags.highway?.lowercase() !in LINK_HIGHWAYS
      }
    return if (sideBranches.size == 1) sideBranches.first() else null
  }
}
