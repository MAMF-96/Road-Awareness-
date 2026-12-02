package com.example.domain

import com.example.data.model.FeatureType

/** Pure rules for the electronic horizon: most probable path (MPP) choice and side-branch feature pick. */
object ElectronicHorizon {
  /** Turns below this are "straight enough"; larger turns are used only when nothing straighter exists (T-junction). */
  const val STRAIGHT_LIMIT_DEG = 85.0
  const val MAX_TURN_DEG = 135.0
  const val BRANCH_FEATURE_MAX_M = 300.0

  data class PathCandidate(val sameRefOrName: Boolean, val classRank: Int, val turnAngleDeg: Double)

  /** Lower is better: same name/ref first, then same-or-higher class, then smallest turn. */
  fun penalty(c: PathCandidate, currentRank: Int): Double =
    (if (c.sameRefOrName) 0.0 else 1000.0) + (if (c.classRank >= currentRank) 0.0 else 500.0) + c.turnAngleDeg

  /** Index of the most probable continuation, or null when none turns less than [MAX_TURN_DEG]. */
  fun chooseMostProbable(currentRank: Int, candidates: List<PathCandidate>): Int? {
    val usable = candidates.withIndex().filter { it.value.turnAngleDeg < MAX_TURN_DEG }
    val straight = usable.filter { it.value.turnAngleDeg < STRAIGHT_LIMIT_DEG }
    // A sharp turn is followed only when the same road turns; at a plain T the left/right pick is a guess, so stop.
    return (straight.ifEmpty { usable.filter { it.value.sameRefOrName } }).minByOrNull { penalty(it.value, currentRank) }?.index
  }

  fun featureImportance(type: FeatureType): Int =
    when (type) {
      FeatureType.TOLL_PLAZA, FeatureType.CHECKPOINT, FeatureType.BARRIER -> 5
      FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT -> 4
      FeatureType.FOUR_WAY, FeatureType.MULTI_WAY, FeatureType.T_JUNCTION, FeatureType.Y_JUNCTION, FeatureType.FORK -> 3
      FeatureType.SPEED_BUMP -> 1
      else -> 2
    }

  /** Most important hit within [BRANCH_FEATURE_MAX_M]; ties go to the nearer one. */
  fun pickBranchFeature(hits: List<Pair<FeatureType, Double>>): Pair<FeatureType, Double>? =
    hits.filter { it.second <= BRANCH_FEATURE_MAX_M }
      .sortedWith(compareByDescending<Pair<FeatureType, Double>> { featureImportance(it.first) }.thenBy { it.second })
      .firstOrNull()
}
