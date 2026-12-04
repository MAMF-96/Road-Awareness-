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
import com.example.domain.AheadGraphAnalyzer.NextHop
import com.example.domain.AheadGraphAnalyzer.TracedSegment
import com.example.domain.AheadGraphAnalyzer.evaluateBranchStatus
import com.example.domain.AnalyzerGeometry.cumulativeArcPositions
import com.example.domain.AnalyzerGeometry.directedWayPoints
import com.example.domain.AnalyzerGeometry.waysInBox
import com.example.domain.AnalyzerTags.LINK_HIGHWAYS
import com.example.domain.AnalyzerTags.ONEWAY_VALUES
import com.example.domain.AnalyzerTags.hasAnyNameOrRef
import com.example.domain.AnalyzerTags.hasSameRefOrName
import com.example.domain.AnalyzerTags.highwayRank
import com.example.domain.AnalyzerTags.isRelevantForMode
import com.example.domain.AnalyzerTags.isRoadWorksWay
import com.example.domain.AnalyzerTags.stripDirectionalCarriagewaySuffix

internal object AnalyzerDividedRoad {
  internal fun findContinuationWay(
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

  internal fun sliceWorldPath(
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

  internal data class OverlapMeasurement(
    val lateralMeters: Double,
    val signedOffsetMeters: Double,
    val overlapMeters: Double,
    val undirectedBearingDiffDeg: Double,
    val oppositeDirectedDiffDeg: Double,
  )

  internal data class CorridorPointWithDist(
    val point: GeoPoint,
    val nodeId: Long?,
    val distMeters: Double,
    val bearingDeg: Double,
    val way: OsmWay,
  )

  internal fun buildCorridorTimeline(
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

  private fun normalizedMatchForDivided(rawA: String?, tagsB: OsmTags): Boolean {
    val normA = rawA?.let { stripDirectionalCarriagewaySuffix(it) }
    if (normA.isNullOrEmpty()) return false
    tagsB.name?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    tagsB.nameEn?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    tagsB.nameAr?.let { if (normA == stripDirectionalCarriagewaySuffix(it)) return true }
    return false
  }

  internal fun sameRoadIdentityForDivided(tagsA: OsmTags, tagsB: OsmTags): Boolean {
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

  internal fun corridorBasePoints(matched: RoadCandidate, tracedSegments: List<TracedSegment>): List<GeoPoint> {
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

  internal fun measureParallelOverlap(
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

  internal fun detectDividedRoadPartner(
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

  internal fun collectConnectedSameIdentityOneway(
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

  internal data class ProjectedCorridorHit(
    val point: GeoPoint,
    val distMeters: Double,
    val lateralMeters: Double,
    val bearingDeg: Double,
    val way: OsmWay,
    val segIdx: Int,
    val forward: Boolean,
  )

  internal fun projectPointOntoTracedSegments(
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
}
