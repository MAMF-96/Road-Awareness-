package com.example.domain

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadFeature
import kotlin.math.abs

/** A U-turn the driver made where the map shows none (on this device only). */
data class LearnedUTurn(
  val lat: Double,
  val lon: Double,
  /** Direction of travel before the turn. */
  val approachBearingDeg: Double,
  val count: Int,
  val lastSeenMs: Long,
) {
  val point: GeoPoint get() = GeoPoint(lat, lon)
}

/** A detected maneuver: where it turned and the approach bearing. */
data class UTurnDetection(
  val point: GeoPoint,
  val approachBearingDeg: Double,
  /** First and last fix of the maneuver (default: the apex). */
  val start: GeoPoint = point,
  val end: GeoPoint = point,
)

/**
 * Finds U-turns in a stream of GPS fixes. Pure logic, no clock. Fixes slower than [MIN_SPEED_MPS]
 * (stopped, GPS jitter) reset the window. Fixes are thinned to >= [MIN_STEP_M] apart, then the last
 * [MAX_PATH_M] of path must turn 150-215 degrees one way, end on a straight tail, and come out
 * roughly antiparallel to the entry. A 90 degree turn or a roundabout loop never matches.
 * shortcut: no map check that the exit is the same/antiparallel road, only the track geometry; add if false positives show.
 */
class UTurnDetector {
  /** One thinned segment: start point, its bearing, its length. */
  private class Seg(val from: GeoPoint, val bearing: Double, val lengthM: Double)

  private val window = ArrayList<Seg>()
  private var last: GeoPoint? = null

  @Synchronized
  fun onFix(point: GeoPoint, speedMps: Double): UTurnDetection? {
    if (!point.lat.isFinite() || !point.lon.isFinite() || speedMps < MIN_SPEED_MPS) {
      window.clear()
      last = null
      return null
    }
    val prev = last
    if (prev == null) {
      last = point
      return null
    }
    val step = GeoMath.haversineMeters(prev, point)
    if (step > MAX_STEP_M) { // position jump
      window.clear()
      last = point
      return null
    }
    if (step < MIN_STEP_M) return null
    window.add(Seg(prev, GeoMath.bearingDeg(prev, point), step))
    last = point
    // Keep only the newest MAX_PATH_M of path.
    var path = 0.0
    var keepFrom = window.size
    while (keepFrom > 0 && path < MAX_PATH_M) path += window[--keepFrom].lengthM
    repeat(keepFrom) { window.removeAt(0) }
    val hit = evaluate(point)
    if (hit != null) window.clear()
    return hit
  }

  private fun evaluate(end: GeoPoint): UTurnDetection? {
    val n = window.size
    if (n < 3 || abs(GeoMath.signedAngleDelta(window[n - 2].bearing, window[n - 1].bearing)) > TAIL_MAX_DEG) return null
    // Latest start first: the tightest window around the turn.
    for (s in n - 3 downTo 0) {
      var pos = 0.0
      var neg = 0.0
      for (i in s until n - 1) {
        val d = GeoMath.signedAngleDelta(window[i].bearing, window[i + 1].bearing)
        if (d > 0) pos += d else neg -= d
      }
      val total = abs(pos - neg)
      if (total < MIN_TURN_DEG || total > MAX_TURN_DEG || minOf(pos, neg) > OPPOSITE_MAX_DEG) continue
      if (GeoMath.absAngleDiff(window[s].bearing, window[n - 1].bearing) < MIN_TURN_DEG) continue
      // Apex: where half of the turn is done.
      var acc = 0.0
      var apex = window[s].from
      for (i in s until n - 1) {
        acc += abs(GeoMath.signedAngleDelta(window[i].bearing, window[i + 1].bearing))
        if (acc >= total / 2) {
          apex = window[i + 1].from
          break
        }
      }
      return UTurnDetection(apex, window[s].bearing, window[s].from, end)
    }
    return null
  }

  companion object {
    const val MIN_SPEED_MPS = 2.0
    const val MIN_STEP_M = 6.0
    const val MAX_STEP_M = 150.0
    const val MAX_PATH_M = 150.0
    const val MIN_TURN_DEG = 150.0
    const val MAX_TURN_DEG = 215.0
    const val OPPOSITE_MAX_DEG = 30.0
    const val TAIL_MAX_DEG = 20.0
  }
}

object LearnedUTurns {
  const val RULE_ID = "learned_u_turn"

  /** Times a U-turn must be driven before it is shown. */
  const val MIN_CONFIRMATIONS = 1
  const val NEAR_KNOWN_M = 60.0
  const val CLUSTER_M = 40.0
  const val BEARING_TOL_DEG = 35.0
  const val MAX_STORED = 200
  const val ON_ROAD_M = 25.0
  const val MAX_AHEAD_M = 3_000.0

  /** Merges [d] into the list: same place (<= [CLUSTER_M]) and similar bearing bumps the count, else adds. */
  fun merge(list: List<LearnedUTurn>, d: UTurnDetection, nowMs: Long): List<LearnedUTurn> {
    val i =
      list.indexOfFirst {
        GeoMath.haversineMeters(it.point, d.point) <= CLUSTER_M &&
          GeoMath.absAngleDiff(it.approachBearingDeg, d.approachBearingDeg) <= BEARING_TOL_DEG
      }
    if (i < 0) {
      return (list + LearnedUTurn(d.point.lat, d.point.lon, d.approachBearingDeg, 1, nowMs))
        .sortedByDescending { it.lastSeenMs }
        .take(MAX_STORED)
    }
    return list.toMutableList().also { it[i] = it[i].copy(count = it[i].count + 1, lastSeenMs = nowMs) }
  }

  /** True when a map U-turn lies within [NEAR_KNOWN_M] of [p]. */
  fun isKnown(p: GeoPoint, knownUTurnAnchors: List<GeoPoint>): Boolean =
    knownUTurnAnchors.any { GeoMath.haversineMeters(it, p) <= NEAR_KNOWN_M }

  /**
   * Adds learned U-turns that lie on the [corridor] ahead of the user (within [ON_ROAD_M], same direction
   * of travel +-[BEARING_TOL_DEG]) and are not already covered by a map U-turn. Result sorted by distance.
   */
  fun inject(
    features: List<RoadFeature>,
    learned: List<LearnedUTurn>,
    corridor: List<GeoPoint>,
    minConfirmations: Int = MIN_CONFIRMATIONS,
  ): List<RoadFeature> {
    if (learned.isEmpty() || corridor.size < 2) return features
    val mapUTurns = features.filter { it.type == FeatureType.U_TURN }.map { it.anchor }
    val added = ArrayList<RoadFeature>()
    for (l in learned) {
      if (l.count < minConfirmations || isKnown(l.point, mapUTurns)) continue
      val snap = GeoMath.snapToPolyline(l.point, corridor)
      if (snap.distanceMeters > ON_ROAD_M || GeoMath.absAngleDiff(snap.segmentBearingDeg, l.approachBearingDeg) > BEARING_TOL_DEG) continue
      var along = GeoMath.haversineMeters(corridor[snap.segmentIndex], snap.snappedPoint)
      for (i in 0 until snap.segmentIndex) along += GeoMath.haversineMeters(corridor[i], corridor[i + 1])
      if (along > MAX_AHEAD_M) continue
      added +=
        RoadFeature(
          index = 0,
          type = FeatureType.U_TURN,
          distanceMeters = along,
          anchor = l.point, // stable across cycles (FeatureTracker keys on the anchor)
          anchorNodeId = null,
          incomingLocalPoints = emptyList(),
          incomingWorldPoints = emptyList(),
          outgoingMainLocalPoints = emptyList(),
          outgoingMainWorldPoints = emptyList(),
          branches = emptyList(),
          osmTags = OsmTags(),
          ruleId = RULE_ID,
          confidence = 0.7,
        )
    }
    if (added.isEmpty()) return features
    return (features + added).sortedBy { it.distanceMeters }.mapIndexed { i, f -> f.copy(index = i) }
  }
}

/**
 * Map checks run before a detection is stored: not on a roundabout ring, both ends on a road, and a
 * divided-road context (a K-turn in a two-way side street is not a U-turn spot).
 * [waysNear] returns ways around a point within a radius; [isRing] tells roundabout rings.
 */
object UTurnMapCheck {
  const val RING_NEAR_M = 30.0
  const val ON_ROAD_M = 20.0
  const val OPPOSITE_CARRIAGEWAY_M = 80.0
  const val ANTIPARALLEL_DEG = 150.0

  private class Hit(val way: OsmWay, val distM: Double, val travelBearing: Double)

  private fun oneway(w: OsmWay) = w.tags.effectiveOneway().takeIf { it == "yes" || it == "-1" }

  private fun hits(p: GeoPoint, radiusM: Double, waysNear: (GeoPoint, Double) -> List<OsmWay>): List<Hit> =
    waysNear(p, radiusM).mapNotNull { w ->
      if (w.points.size < 2) return@mapNotNull null
      val s = GeoMath.snapToPolyline(p, w.points)
      if (s.distanceMeters > radiusM) return@mapNotNull null
      val brg = if (w.tags.effectiveOneway() == "-1") (s.segmentBearingDeg + 180.0) % 360.0 else s.segmentBearingDeg
      Hit(w, s.distanceMeters, brg)
    }

  fun accept(
    d: UTurnDetection,
    waysNear: (GeoPoint, Double) -> List<OsmWay>,
    isRing: (OsmWay) -> Boolean,
  ): Boolean {
    // (a) roundabout ring near the maneuver
    if (listOf(d.start, d.point, d.end).any { p -> hits(p, RING_NEAR_M, waysNear).any { isRing(it.way) } }) return false
    // (b) both ends on a road (not a parking lot / fuel station)
    val startHit = hits(d.start, ON_ROAD_M, waysNear).minByOrNull { it.distM } ?: return false
    val endHit = hits(d.end, ON_ROAD_M, waysNear).minByOrNull { it.distM } ?: return false
    // (c) divided-road context
    val endOnOpposite = oneway(endHit.way) != null && GeoMath.absAngleDiff(endHit.travelBearing, d.approachBearingDeg) >= ANTIPARALLEL_DEG
    val startOneway = oneway(startHit.way) != null && GeoMath.absAngleDiff(startHit.travelBearing, d.approachBearingDeg) <= 60.0
    val partnerNearby =
      startOneway &&
        hits(d.start, OPPOSITE_CARRIAGEWAY_M, waysNear).any {
          it.way.id != startHit.way.id && oneway(it.way) != null &&
            GeoMath.absAngleDiff(it.travelBearing, d.approachBearingDeg) >= ANTIPARALLEL_DEG
        }
    return endOnOpposite || partnerNearby
  }
}
