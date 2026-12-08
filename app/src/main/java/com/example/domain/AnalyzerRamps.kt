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
import com.example.domain.AheadGraphAnalyzer.ChainedRamp
import com.example.domain.AheadGraphAnalyzer.RampLeaf
import com.example.domain.AheadGraphAnalyzer.TracedSegment
import com.example.domain.AnalyzerDividedRoad.sameRoadIdentityForDivided
import com.example.domain.AnalyzerDividedRoad.sliceWorldPath
import com.example.domain.AnalyzerGeometry.directedBearingAtIndex
import com.example.domain.AnalyzerGeometry.segmentIntersection
import com.example.domain.AnalyzerJunctions.evaluateBranchStatus
import com.example.domain.AnalyzerTags.effectiveLayer
import com.example.domain.AnalyzerTags.hasAnyNameOrRef
import com.example.domain.AnalyzerTags.isGradeSeparatedWay
import com.example.domain.AnalyzerTags.isRelevantForMode

internal object AnalyzerRamps {
  internal fun detectGradeSeparatedCrossings(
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

  private val FLYOVER_RAMP_CLASSES = setOf("motorway", "trunk", "primary", "secondary", "tertiary")
  private const val FLYOVER_RAMP_MAX_M = 400.0

  /**
   * Flyover up-ramp: [first] leaves at-grade [userWay] at [junctionNodeId] and, over oneway road-class ways only, reaches a
   * bridge/layer>0 way within 400 m (the ramp itself is often untagged). Returns the chain ways (last one is the bridge), or null.
   */
  internal fun flyoverRampChain(graph: RoadGraph, userWay: OsmWay, junctionNodeId: Long, first: OsmWay, mode: TravelMode): List<OsmWay>? {
    if (isGradeSeparatedWay(userWay) || userWay.tags.layer?.trim()?.toIntOrNull()?.let { it < 0 } == true) return null
    // Tagged *_link ramps keep their OFF_RAMP/ON_RAMP classification; this is for untagged ramps drawn as a plain primary/trunk.
    if (first.tags.highway?.lowercase()?.endsWith("_link") != false) return null

    fun rampLike(w: OsmWay): Boolean =
      w.nodeIds.size == w.points.size && isRelevantForMode(w, mode) && w.tags.effectiveOneway().let { it == "yes" || it == "-1" } &&
        (w.tags.tunnel == null || w.tags.tunnel == "no") &&
        w.tags.highway?.lowercase()?.let { it in FLYOVER_RAMP_CLASSES || it.endsWith("_link") } == true

    fun dfs(way: OsmWay, fromId: Long, depth: Int, len: Double, path: List<OsmWay>): List<OsmWay>? {
      val i = way.nodeIds.indexOf(fromId)
      if (depth > 4 || i < 0 || !rampLike(way)) return null
      for (fwd in listOf(true, false)) {
        if ((fwd && i + 1 >= way.points.size) || (!fwd && i == 0)) continue
        if (evaluateBranchStatus(way, fwd, mode) == BranchStatus.BLOCKED) continue
        if (isGradeSeparatedWay(way)) return path + way
        val pts = if (fwd) way.points.subList(i, way.points.size) else way.points.subList(0, i + 1).reversed()
        val newLen = len + GeoMath.polylineLengthMeters(pts)
        if (newLen > FLYOVER_RAMP_MAX_M) continue
        val endId = if (fwd) way.nodeIds.last() else way.nodeIds.first()
        for (oid in graph.nodeToWays[endId].orEmpty()) {
          if (oid == userWay.id || oid == way.id || path.any { it.id == oid }) continue
          dfs(graph.ways[oid] ?: continue, endId, depth + 1, newLen, path + way)?.let { return it }
        }
      }
      return null
    }
    return dfs(first, junctionNodeId, 1, 0.0, emptyList())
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
}
