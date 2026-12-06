package com.example.domain

import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import kotlin.math.abs

/**
 * Geometry-only classifier for the single side branch of a junction ("see the shape like a human").
 * Egypt OSM rarely tags U-turns / slips / entries, so the shape of the branch decides when no real tag does.
 * Real tags (`*_link`, `junction=*`, `highway=service`) always win and skip this classifier. Pure and deterministic.
 */
internal object JunctionShape {
  // Tunable thresholds (degrees / metres).
  const val U_TURN_MIN_DEG = 150.0
  const val U_TURN_MAX_DEG = 210.0
  const val U_TURN_END_MAX_M = 60.0 // a loop that ends this close to the road has reversed onto it / its partner carriageway
  const val PAR_OFFSET_MIN_M = 8.0
  const val PAR_OFFSET_MAX_M = 40.0
  const val PAR_HEADING_DEG = 25.0
  const val SLOW_EXIT_RUN_M = 60.0
  const val SLOW_ENTRY_RUN_M = 40.0 // the incoming window is only ~60 m long, so entries need a shorter run than exits
  const val REJOIN_END_M = 15.0
  const val FORK_MIN_DEG = 10.0
  const val FORK_MAX_DEG = 35.0
  const val FORK_DIVERGE_M = 15.0
  const val T_MIN_DEG = 60.0
  const val T_MAX_DEG = 120.0
  const val ENTRY_MIN_DEPARTURE_DEG = 30.0 // below this the "inbound" way would be head-on traffic (opposite carriageway)
  const val SAME_ROAD_ENTRY_MIN_DEPARTURE_DEG = 120.0 // same-name inbound must flow in my travel direction at the merge
  const val PATH_M = 300.0

  private val SHAPED = setOf(FeatureType.T_JUNCTION, FeatureType.Y_JUNCTION, FeatureType.FORK, FeatureType.MERGE, FeatureType.U_TURN, FeatureType.SERVICE_ROAD)

  class Shape(
    val departureDeg: Double,
    /** Signed heading change along the branch, starting from its departure direction. */
    val turningDeg: Double,
    val maxOffsetM: Double,
    val meanOffsetM: Double,
    val parallelRunM: Double,
    val lengthM: Double,
    val endOffsetM: Double,
  )

  fun measure(path: List<GeoPoint>, main: List<GeoPoint>, departureDeg: Double): Shape {
    var len = 0.0
    var turning = 0.0
    var par = 0.0
    var offSum = 0.0
    var maxOff = 0.0
    var prevB: Double? = null
    for (k in 0 until path.lastIndex) {
      val a = path[k]
      val b = path[k + 1]
      val d = GeoMath.haversineMeters(a, b)
      if (d < 0.5) continue
      val brg = GeoMath.bearingDeg(a, b)
      prevB?.let { turning += GeoMath.signedAngleDelta(it, brg) }
      prevB = brg
      val mid = GeoPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)
      val snap = GeoMath.snapToPolyline(mid, main)
      val off = snap.distanceMeters
      len += d
      offSum += off * d
      maxOff = maxOf(maxOff, off)
      val diff = abs(GeoMath.signedAngleDelta(snap.segmentBearingDeg, brg)).let { minOf(it, 180.0 - it) }
      if (off in PAR_OFFSET_MIN_M..PAR_OFFSET_MAX_M && diff <= PAR_HEADING_DEG) par += d
    }
    val end = path.lastOrNull()?.let { GeoMath.snapToPolyline(it, main).distanceMeters } ?: 0.0
    return Shape(departureDeg, turning, maxOff, if (len > 0) offSum / len else 0.0, par, len, end)
  }

  /** Branch polyline leaving [node] along [wayId], following the way direction nearest to [towards] (the branch's 2nd point). */
  private fun pathFrom(graph: RoadGraph, wayId: Long, node: Long, towards: GeoPoint?): Pair<List<GeoPoint>, Boolean>? {
    val w = graph.ways[wayId] ?: return null
    val i = w.nodeIds.indexOf(node)
    if (i < 0 || w.points.size != w.nodeIds.size) return null
    val fwdOk = i + 1 < w.points.size
    val backOk = i > 0
    val fwd =
      when {
        fwdOk && backOk && towards != null -> GeoMath.haversineMeters(w.points[i + 1], towards) <= GeoMath.haversineMeters(w.points[i - 1], towards)
        fwdOk -> true
        backOk -> false
        else -> return null
      }
    val out = arrayListOf(w.points[i])
    var k = i
    var dist = 0.0
    while (dist < PATH_M) {
      val n = if (fwd) k + 1 else k - 1
      if (n !in w.points.indices) break
      dist += GeoMath.haversineMeters(w.points[k], w.points[n])
      out += w.points[n]
      k = n
    }
    return out to fwd
  }

  /**
   * Reclassifies a one-branch junction by shape. [main] is the driven road polyline around the anchor (behind + ahead).
   * Order: inbound (entry) -> U-turn -> slow exit -> fork -> T. Anything else keeps the existing type.
   */
  fun refine(graph: RoadGraph, feat: RoadFeature, c: BranchProbe.Corridor, main: List<GeoPoint>): RoadFeature {
    val node = feat.anchorNodeId ?: return feat
    val br = feat.branches.singleOrNull() ?: return feat
    if (feat.type !in SHAPED || br.isMainContinuation || main.size < 2) return feat
    val way = graph.ways[br.wayId] ?: return feat
    val hw = way.tags.highway?.lowercase()
    if (hw?.endsWith("_link") == true || hw == "service" || way.tags.junction != null || feat.ruleId.startsWith("flyover")) return feat
    val (path, fwd) = pathFrom(graph, br.wayId, node, br.worldPoints.getOrNull(1)) ?: return feat
    val s = measure(path, main, br.bearingDeltaDeg)
    val dep = abs(s.departureDeg)
    val oneway = way.tags.effectiveOneway()
    val inbound = br.status == BranchStatus.BLOCKED && ((oneway == "yes" && !fwd) || (oneway == "-1" && fwd))

    fun to(t: FeatureType) = if (t == feat.type) feat else feat.copy(type = t, ruleId = "shape_${t.name.lowercase()}", confidence = 0.8)

    if (inbound) {
      if (dep < ENTRY_MIN_DEPARTURE_DEG) return feat
      // A same-road oneway that runs alongside (or meets me head-on) is a carriageway, not a slip merging in: hide it.
      if (AnalyzerTags.hasAnyNameOrRef(way.tags) && AnalyzerDividedRoad.sameRoadIdentityForDivided(feat.osmTags, way.tags) &&
        (dep < SAME_ROAD_ENTRY_MIN_DEPARTURE_DEG || s.parallelRunM >= SLOW_ENTRY_RUN_M)
      ) {
        return feat.copy(branches = emptyList())
      }
      return to(if (s.parallelRunM >= SLOW_ENTRY_RUN_M) FeatureType.SLOW_ENTRY else FeatureType.ENTRY)
    }
    if (br.status == BranchStatus.BLOCKED) return feat
    val probe = BranchProbe.probe(graph, c, node, way, fwd)
    if (abs(s.turningDeg) in U_TURN_MIN_DEG..U_TURN_MAX_DEG &&
      (probe == BranchProbe.Outcome.RETURNS_OPPOSITE || s.endOffsetM <= U_TURN_END_MAX_M)
    ) {
      return to(FeatureType.U_TURN)
    }
    val rejoins = probe == BranchProbe.Outcome.RETURNS_AHEAD || (s.endOffsetM <= REJOIN_END_M && s.lengthM >= SLOW_EXIT_RUN_M)
    if (s.parallelRunM >= SLOW_EXIT_RUN_M && rejoins) return to(FeatureType.SERVICE_ROAD)
    val sameClass = abs(AnalyzerTags.highwayRank(hw) - AnalyzerTags.highwayRank(feat.osmTags.highway)) <= 1
    if (dep in FORK_MIN_DEG..FORK_MAX_DEG && abs(s.turningDeg) < 45.0 && sameClass && s.maxOffsetM >= FORK_DIVERGE_M && !rejoins) {
      return if (feat.type == FeatureType.FORK) feat else to(FeatureType.Y_JUNCTION)
    }
    // Only fork-like labels are corrected to T; U_TURN / SERVICE_ROAD at 90 deg come from median-connector / service rules.
    if (dep in T_MIN_DEG..T_MAX_DEG && !rejoins && feat.type in setOf(FeatureType.Y_JUNCTION, FeatureType.FORK, FeatureType.MERGE)) return to(FeatureType.T_JUNCTION)
    return feat
  }
}
