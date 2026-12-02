package com.example

import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.LadderOrder
import com.example.domain.PassedStreetTracker
import com.example.ui.components.RoadLadderBranch
import com.example.ui.components.RoadLadderBuilder
import com.example.ui.components.RoadLadderRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassedStreetsLadderTest {
  private fun row(id: String, dist: Double) =
    RoadLadderRow(
      id = id,
      distanceMeters = dist,
      featureIndex = 1,
      featureType = FeatureType.T_JUNCTION,
      leftBranches =
        listOf(RoadLadderBranch(BilingualName(arabic = null, english = id, ref = null), false, false, null, BranchStatus.OPEN, null)),
      rightBranches = emptyList(),
      aheadBranch = null,
      centerName = null,
      isPassByStreet = false,
    )

  private fun passed(): List<RoadLadderRow> {
    val t = PassedStreetTracker()
    t.update(0.0, listOf(row("A", 100.0), row("B", 400.0)))
    return t.update(500.0, listOf(row("B2", 200.0)))
  }

  @Test
  fun tracker_keepsPassedWithin1km_andLabelsDistanceAgo() {
    val p = passed()
    assertEquals(2, p.size)
    assertEquals(400.0, p.first { it.id == "passed_A" }.passedMetersAgo!!, 0.01)
    val t = PassedStreetTracker()
    t.update(0.0, listOf(row("A", 100.0)))
    assertTrue(t.update(1200.0, emptyList()).isEmpty())
  }

  @Test
  fun off_hidesPassed_on_showsDimmedRowsAndNeverNextOrCounted() {
    val off = RoadLadderBuilder.buildLadder(emptyList(), emptyList(), 1, LadderOrder.NEAREST_AT_TOP)
    assertTrue(off.rows.isEmpty())
    val on = RoadLadderBuilder.buildLadder(emptyList(), emptyList(), 1, LadderOrder.NEAREST_AT_TOP, passedStreets = passed())
    assertEquals(2, on.rows.size)
    assertTrue(on.rows.all { it.passedMetersAgo != null && !it.isSelected })
    assertNotNull(on.rows.first().passedMetersAgo)
    assertEquals(0 to 0, RoadLadderBuilder.countLeftRight(on.rows))
  }
}
