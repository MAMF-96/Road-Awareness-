package com.example.domain

import com.example.data.local.TripRecord
import com.example.data.local.TripSegment
import com.example.data.model.GeoPoint
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Turns location samples (map-matched point when available) into trips. Pure logic, no clock:
 * the caller passes the sample time, so the rules are testable.
 *
 * Rules: a trip starts on the first moving sample; it ends after [STATIONARY_END_MS] without
 * movement, on a position jump no car can make, or on [finish]. Trips shorter than
 * [MIN_TRIP_METERS] are dropped. A new street is committed only after [STREET_CONFIRM_METERS]
 * driven on it, so map-match flicker never creates entries; same-name ways stay one entry.
 *
 * Called from the pipeline and the analysis threads, so every public method is synchronized.
 */
class TripRecorder {
  private class Live(val startMs: Long, first: GeoPoint) {
    val points = ArrayList<GeoPoint>().apply { add(first) }
    var lastPointMs = startMs
    var lastSample = first
    var lastSampleMs = startMs
    var lastMovingMs = startMs
    var lastMovingPoint = first
    var distance = 0.0
    val closed = ArrayList<TripSegment>()
    var current: Road? = null
    var currentEnteredMs = 0L
    var currentDistAtEnter = 0.0
    var pending: Road? = null
    var pendingFirstMs = 0L
    var pendingDistAtStart = 0.0
  }

  private data class Road(val en: String?, val ar: String?)

  private var live: Live? = null

  /** True while a trip is being recorded. */
  @get:Synchronized
  val isRecording: Boolean
    get() = live != null

  /** Id of the trip being recorded, or null. */
  @get:Synchronized
  val liveTripId: Long?
    get() = live?.startMs

  /**
   * Feeds one sample. Returns a trip that just ended (long enough to keep), or null.
   * [nameEn]/[nameAr] are the matched road's names; both null means "no road match" (ignored).
   */
  @Synchronized
  fun onSample(nowMs: Long, point: GeoPoint, speedMps: Double, nameEn: String?, nameAr: String?): TripRecord? {
    if (!point.lat.isFinite() || !point.lon.isFinite()) return null
    val moving = speedMps >= MOVING_MPS
    var ended: TripRecord? = null
    val prev = live
    if (prev != null) {
      if (nowMs <= prev.lastSampleMs) return null // re-analysis of the same fix, or out of order
      val jumpStep = GeoMath.haversineMeters(prev.lastSample, point)
      val dtSec = (nowMs - prev.lastSampleMs) / 1000.0
      val jump = jumpStep > JUMP_MIN_METERS && jumpStep / dtSec > MAX_PLAUSIBLE_MPS
      if (nowMs - prev.lastMovingMs >= STATIONARY_END_MS || jump) ended = endLive()
    }
    val l = live
    if (l == null) {
      if (moving) {
        val started = Live(nowMs, point)
        live = started
        updateRoad(started, nowMs, nameEn, nameAr)
      }
      return ended
    }
    val step = GeoMath.haversineMeters(l.lastSample, point)
    l.lastSample = point
    l.lastSampleMs = nowMs
    if (moving) {
      l.distance += step
      l.lastMovingMs = nowMs
      l.lastMovingPoint = point
      val fromLast = GeoMath.haversineMeters(l.points.last(), point)
      if (fromLast >= SAMPLE_METERS || (nowMs - l.lastPointMs >= SAMPLE_MS && fromLast >= MIN_SAMPLE_METERS)) {
        l.points.add(point)
        l.lastPointMs = nowMs
        if (l.points.size >= MAX_RAW_POINTS) {
          val reduced = simplify(l.points, RAW_REDUCE_EPSILON_M)
          l.points.clear()
          l.points.addAll(reduced)
        }
      }
    }
    updateRoad(l, nowMs, nameEn, nameAr)
    return ended
  }

  /** Ends the current trip now (app closing). Returns it if long enough to keep. */
  @Synchronized
  fun finish(): TripRecord? = endLive()

  /** Drops the current trip without saving (recording turned off, history cleared/deleted). */
  @Synchronized
  fun discard() {
    live = null
  }

  /** The trip so far (for periodic checkpoints), or null if none / still too short. */
  @Synchronized
  fun snapshot(): TripRecord? = live?.let { build(it) }

  private fun endLive(): TripRecord? {
    val l = live ?: return null
    live = null
    return build(l)
  }

  private fun updateRoad(l: Live, nowMs: Long, nameEn: String?, nameAr: String?) {
    val en = nameEn?.trim()?.takeIf { it.isNotEmpty() }
    val ar = nameAr?.trim()?.takeIf { it.isNotEmpty() }
    if (en == null && ar == null) return
    val road = Road(en, ar)
    val cur = l.current
    if (cur == null) {
      l.current = road
      l.currentEnteredMs = nowMs
      l.currentDistAtEnter = l.distance
      return
    }
    if (sameRoad(cur, road)) {
      // Fill a language the first match lacked (tiles vs Overpass names).
      l.current = Road(cur.en ?: road.en, cur.ar ?: road.ar)
      l.pending = null
      return
    }
    val p = l.pending
    if (p == null || !sameRoad(p, road)) {
      l.pending = road
      l.pendingFirstMs = nowMs
      l.pendingDistAtStart = l.distance
      return
    }
    if (l.distance - l.pendingDistAtStart < STREET_CONFIRM_METERS) return
    l.closed.add(
      TripSegment(
        nameEn = cur.en,
        nameAr = cur.ar,
        enteredAtMs = l.currentEnteredMs,
        leftAtMs = l.pendingFirstMs,
        distanceMeters = (l.pendingDistAtStart - l.currentDistAtEnter).coerceAtLeast(0.0),
      ),
    )
    l.current = Road(p.en ?: road.en, p.ar ?: road.ar)
    l.currentEnteredMs = l.pendingFirstMs
    l.currentDistAtEnter = l.pendingDistAtStart
    l.pending = null
  }

  private fun build(l: Live): TripRecord? {
    if (l.distance < MIN_TRIP_METERS) return null
    val endMs = l.lastMovingMs
    val segments = ArrayList(l.closed)
    l.current?.let { cur ->
      segments.add(
        TripSegment(
          nameEn = cur.en,
          nameAr = cur.ar,
          enteredAtMs = l.currentEnteredMs,
          leftAtMs = endMs.coerceAtLeast(l.currentEnteredMs),
          distanceMeters = (l.distance - l.currentDistAtEnter).coerceAtLeast(0.0),
        ),
      )
    }
    val raw = ArrayList(l.points)
    if (GeoMath.haversineMeters(raw.last(), l.lastMovingPoint) >= 2.0) raw.add(l.lastMovingPoint)
    return TripRecord(
      id = l.startMs,
      startedAtMs = l.startMs,
      endedAtMs = endMs,
      distanceMeters = l.distance,
      segments = segments,
      points = simplifyToCap(raw),
    )
  }

  companion object {
    const val MOVING_MPS = 1.5
    const val STATIONARY_END_MS = 5 * 60_000L
    const val MIN_TRIP_METERS = 200.0
    const val STREET_CONFIRM_METERS = 40.0
    const val SAMPLE_METERS = 25.0
    const val SAMPLE_MS = 5_000L
    const val MIN_SAMPLE_METERS = 3.0
    const val JUMP_MIN_METERS = 300.0
    const val MAX_PLAUSIBLE_MPS = 90.0
    const val MAX_RAW_POINTS = 4_000
    const val RAW_REDUCE_EPSILON_M = 3.0
    const val SAVE_EPSILON_M = 6.0
    const val MAX_SAVED_POINTS = 1_000

    /** Same road if the Arabic or English names match (case-insensitive for English). */
    private fun sameRoad(a: Road, b: Road): Boolean =
      (a.ar != null && a.ar == b.ar) || (a.en != null && b.en != null && a.en.equals(b.en, ignoreCase = true))

    /** Douglas-Peucker with a growing tolerance until at most [MAX_SAVED_POINTS] remain. */
    fun simplifyToCap(points: List<GeoPoint>, maxPoints: Int = MAX_SAVED_POINTS): List<GeoPoint> {
      var eps = SAVE_EPSILON_M
      var out = simplify(points, eps)
      while (out.size > maxPoints && eps < 5_000.0) {
        eps *= 2.0
        out = simplify(points, eps)
      }
      return out
    }

    /**
     * Douglas-Peucker in local metres (equirectangular around the first point). Iterative (no deep
     * recursion on long trips); keeps the first and last points.
     */
    fun simplify(points: List<GeoPoint>, epsilonMeters: Double): List<GeoPoint> {
      if (points.size < 3) return points.toList()
      val ref = points.first()
      val kx = 111_412.84 * cos(Math.toRadians(ref.lat)).coerceAtLeast(1e-6)
      val ky = 111_132.92
      val xs = DoubleArray(points.size) { GeoMath.unwrapLonDelta(points[it].lon - ref.lon) * kx }
      val ys = DoubleArray(points.size) { (points[it].lat - ref.lat) * ky }
      val keep = BooleanArray(points.size)
      keep[0] = true
      keep[points.size - 1] = true
      val stack = ArrayDeque<Pair<Int, Int>>()
      stack.addLast(0 to points.size - 1)
      while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        if (b - a < 2) continue
        var maxD = -1.0
        var idx = -1
        for (i in a + 1 until b) {
          val d = segmentDistance(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b])
          if (d > maxD) {
            maxD = d
            idx = i
          }
        }
        if (maxD > epsilonMeters && idx > 0) {
          keep[idx] = true
          stack.addLast(a to idx)
          stack.addLast(idx to b)
        }
      }
      return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun segmentDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
      val dx = bx - ax
      val dy = by - ay
      val len2 = dx * dx + dy * dy
      val t = if (len2 < 1e-9) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
      return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
  }
}
