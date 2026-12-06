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
import com.example.domain.AheadGraphAnalyzer.TracedSegment
import com.example.domain.AnalyzerDividedRoad.CorridorPointWithDist
import com.example.domain.AnalyzerDividedRoad.buildCorridorTimeline
import com.example.domain.AnalyzerDividedRoad.collectConnectedSameIdentityOneway
import com.example.domain.AnalyzerDividedRoad.corridorBasePoints
import com.example.domain.AnalyzerDividedRoad.measureParallelOverlap
import com.example.domain.AnalyzerDividedRoad.projectPointOntoTracedSegments
import com.example.domain.AnalyzerDividedRoad.sliceWorldPath
import com.example.domain.AnalyzerGeometry.waysInBox
import com.example.domain.AnalyzerInterchanges.groupInterchangesInCorridor
import com.example.domain.AnalyzerJunctions.evaluateBranchStatus
import com.example.domain.AnalyzerJunctions.findMinorSideBranch
import com.example.domain.AnalyzerTags.IGNORED_DRIVING_SERVICES
import com.example.domain.AnalyzerTags.LINK_HIGHWAYS
import com.example.domain.AnalyzerTags.highwayRank
import com.example.domain.AnalyzerTags.isRelevantForMode

internal object AnalyzerComposite {
  internal const val DRIVING_COMPOSITE_CORRIDOR_M = 800.0
  internal const val WALKING_COMPOSITE_CORRIDOR_M = 250.0
  private const val MAX_COMPOSITE_CACHE_ENTRIES = 12

  internal data class CompositeCacheKey(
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

  internal val compositeCacheLock = Any()
  internal val compositeAnalysisCache =
    object : LinkedHashMap<CompositeCacheKey, AheadAnalysisResult>(MAX_COMPOSITE_CACHE_ENTRIES, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CompositeCacheKey, AheadAnalysisResult>?): Boolean =
        size > MAX_COMPOSITE_CACHE_ENTRIES
    }
  internal fun computeTaggedNodesHash(graph: RoadGraph): Int {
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

  internal fun computeWaysSignatureHash(graph: RoadGraph): Int {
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

  internal fun buildCellGroupKey(graph: RoadGraph, origin: GeoPoint): String {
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

  internal fun applyCompositeGrouping(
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

              // A far-side way that only flows INTO the opposite carriageway (no entry) is never usable from mine: not a branch.
              val hasTurnaroundAhead = turnaroundAheadDists.any { it > proj.distMeters }
              // Same for a oneway leaving the opposite carriageway when no U-turn ahead can ever reach it, and for unnamed service stubs.
              if (evaluateBranchStatus(sideWay, outgoingForward = outFwd, mode = mode) == BranchStatus.BLOCKED ||
                (!hasTurnaroundAhead && sideWay.tags.effectiveOneway() in setOf("yes", "-1")) ||
                (hw == "service" && !AnalyzerTags.hasAnyNameOrRef(sideWay.tags))
              ) {
                continue
              }
              val farStatus = if (hasTurnaroundAhead) BranchStatus.UNVERIFIED else BranchStatus.BLOCKED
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
}
