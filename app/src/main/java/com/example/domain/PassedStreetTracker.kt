package com.example.domain

import com.example.ui.components.RoadLadderBuilder
import com.example.ui.components.RoadLadderRow

/**
 * Rolling list of side streets already passed (max [MAX_BEHIND_M] behind). The ladder drops rows once
 * they are behind the car, so remember each upcoming street row by absolute odometer position and
 * move it to "passed" when it leaves the ladder at or behind the car.
 */
class PassedStreetTracker {
  private class Seen(var absPos: Double, var row: RoadLadderRow)

  private val seen = LinkedHashMap<String, Seen>()
  private val passed = LinkedHashMap<String, Seen>()

  fun clear() {
    seen.clear()
    passed.clear()
  }

  /** [rows] = current ladder rows (nearest first or last, any order). Returns passed rows, oldest first, negative distance. */
  fun update(odometerMeters: Double, rows: List<RoadLadderRow>): List<RoadLadderRow> {
    val liveIds = HashSet<String>()
    for (r in rows) {
      if (r.isLoadingContinues || r.isSlowRoadStretch || r.passedMetersAgo != null) continue
      if (r.leftBranches.isEmpty() && r.rightBranches.isEmpty()) continue
      liveIds += r.id
      seen[r.id] = Seen(odometerMeters + r.distanceMeters, r)
    }
    val it = seen.entries.iterator()
    while (it.hasNext()) {
      val (id, s) = it.next()
      if (id in liveIds) continue
      if (s.absPos <= odometerMeters + RoadLadderBuilder.SIDE_MARK_MAX_METERS) {
        passed[id] = s
        it.remove()
      } else if (seen.size > MAX_SEEN) {
        it.remove() // shortcut: vanished-but-still-ahead rows are forgotten only past the cap
      }
    }
    passed.entries.removeAll { odometerMeters - it.value.absPos > MAX_BEHIND_M }
    seen.entries.removeAll { odometerMeters - it.value.absPos > MAX_BEHIND_M }
    return passed.values
      .map { s ->
        val ago = (odometerMeters - s.absPos).coerceAtLeast(0.0)
        s.row.copy(id = "passed_${s.row.id}", distanceMeters = -ago, passedMetersAgo = ago, isSelected = false)
      }
      .sortedBy { it.distanceMeters }
  }

  companion object {
    const val MAX_BEHIND_M = 1000.0
    private const val MAX_SEEN = 200
  }
}
