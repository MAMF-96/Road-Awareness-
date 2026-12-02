package com.example.domain

import com.example.data.model.BilingualName
import com.example.data.model.RelativeDirection
import kotlin.math.abs

/** One side street ahead (input to the counter). */
data class SideStreet(
  val side: RelativeDirection,
  val distanceMeters: Double,
  val nameKey: String,
  /** Reachable only through the slow lane (frontage road). */
  val viaSlowLane: Boolean = false,
)

/** "2nd street on the right": the ordinal of a side street, counted per side. */
data class SideOrdinal(
  val side: RelativeDirection,
  val distanceMeters: Double,
  val nameKey: String,
  val ordinal: Int,
)

/**
 * Counts side streets per side, the way a friend gives directions ("the second street on your right").
 *
 * - Without an anchor: counted from the car (nearest upcoming right street = R1).
 * - With an anchor (a bridge, square, landmark the user picked): counted from that point, and the count
 *   keeps the streets already passed after it, so "the 2nd right after the bridge" stays R2 while driving.
 *
 * Positions are absolute along-road meters (odometer + distance ahead), which stay stable between updates.
 */
class SideOrdinalCounter {
  data class Anchor(val label: String, val absMeters: Double)

  var anchor: Anchor? = null
    private set

  /** False: slow-lane-only streets are not counted (ordinals recompute on the next update). */
  var includeSlowLane: Boolean = true

  private val passedLeft = HashSet<Long>()
  private val passedRight = HashSet<Long>()
  private var lastEligible: List<Pair<SideStreet, Double>> = emptyList()

  fun setAnchor(label: String, odometerMeters: Double, distanceAheadMeters: Double) {
    anchor = Anchor(label, odometerMeters + distanceAheadMeters)
    passedLeft.clear()
    passedRight.clear()
    lastEligible = emptyList()
  }

  fun clear() {
    anchor = null
    passedLeft.clear()
    passedRight.clear()
    lastEligible = emptyList()
  }

  fun update(odometerMeters: Double, streets: List<SideStreet>): List<SideOrdinal> {
    val sideStreets =
      streets.filter { (it.side == RelativeDirection.LEFT || it.side == RelativeDirection.RIGHT) && it.distanceMeters > 0.0 &&
          (includeSlowLane || !it.viaSlowLane) }
    val a = anchor
    if (a == null) {
      return sideStreets
        .groupBy { it.side }
        .flatMap { (_, list) ->
          list.sortedBy { it.distanceMeters }.mapIndexed { i, s -> SideOrdinal(s.side, s.distanceMeters, s.nameKey, i + 1) }
        }
    }
    // Stop counting once the anchor is far behind (the directions no longer refer to it).
    if (odometerMeters - a.absMeters > AUTO_CLEAR_BEHIND_M) {
      clear()
      return update(odometerMeters, streets)
    }
    val eligible =
      sideStreets
        .map { it to (odometerMeters + it.distanceMeters) }
        .filter { (_, absM) -> absM > a.absMeters + ANCHOR_EPS_M }
    // A street seen after the anchor that is gone now, and was close when last seen, was passed.
    for ((prev, prevAbs) in lastEligible) {
      val stillThere =
        eligible.any { (cur, curAbs) -> cur.side == prev.side && cur.nameKey == prev.nameKey && abs(curAbs - prevAbs) <= SAME_STREET_M }
      if (!stillThere && prevAbs - odometerMeters < PASSED_NEAR_M) {
        val key = cellKey(prevAbs)
        if (prev.side == RelativeDirection.LEFT) passedLeft += key else passedRight += key
      }
    }
    lastEligible = eligible
    return eligible
      .groupBy { it.first.side }
      .flatMap { (side, list) ->
        val passed = if (side == RelativeDirection.LEFT) passedLeft.size else passedRight.size
        list.sortedBy { it.second }.mapIndexed { i, (s, _) -> SideOrdinal(s.side, s.distanceMeters, s.nameKey, passed + i + 1) }
      }
  }

  private fun cellKey(absMeters: Double): Long = (absMeters / SAME_STREET_M).toLong()

  companion object {
    const val SAME_STREET_M = 30.0
    const val PASSED_NEAR_M = 45.0
    const val ANCHOR_EPS_M = 3.0
    const val AUTO_CLEAR_BEHIND_M = 3_000.0

    fun nameKey(name: BilingualName?): String =
      (name?.english ?: name?.arabic ?: name?.ref ?: "").trim().lowercase()
  }
}

/** Ordinal of a street on [side] near [distanceMeters] with this name, or null. */
fun List<SideOrdinal>.ordinalFor(side: RelativeDirection, name: BilingualName?, distanceMeters: Double): Int? {
  val key = SideOrdinalCounter.nameKey(name)
  return firstOrNull { it.side == side && it.nameKey == key && abs(it.distanceMeters - distanceMeters) <= 25.0 }?.ordinal
}
