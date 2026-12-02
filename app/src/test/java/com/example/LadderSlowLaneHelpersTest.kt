package com.example

import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.PassByRelation
import com.example.ui.components.BlockedReason
import com.example.ui.components.RoadLadderBranch
import com.example.ui.components.RoadLadderRow
import com.example.ui.components.blockedReasonOf
import com.example.ui.components.slowLaneEntryMeters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LadderSlowLaneHelpersTest {
  private val viaBranch =
    RoadLadderBranch(BilingualName(null, null, null), true, false, null, BranchStatus.OPEN, null, PassByRelation.VIA_FRONTAGE_OR_RAMP)

  private fun row(id: String, d: Double, slow: Boolean = false, end: Double? = null, via: Boolean = false) =
    RoadLadderRow(
      id = id, distanceMeters = d, featureIndex = null, featureType = FeatureType.T_JUNCTION,
      leftBranches = emptyList(), rightBranches = if (via) listOf(viaBranch) else emptyList(), aheadBranch = null,
      centerName = null, isPassByStreet = true, isSlowRoadStretch = slow, slowRoadEndDistMeters = end,
    )

  @Test
  fun entryIsStretchStart() {
    val rows = listOf(row("s", 400.0, slow = true, end = 900.0), row("v", 600.0, via = true))
    assertEquals(400.0, slowLaneEntryMeters(rows[1], rows)!!, 0.0)
  }

  @Test
  fun noEntryWhenAlreadyOnSlowLaneOrNotVia() {
    val rows = listOf(row("s", -20.0, slow = true, end = 900.0), row("v", 600.0, via = true), row("n", 650.0))
    assertNull(slowLaneEntryMeters(rows[1], rows))
    assertNull(slowLaneEntryMeters(rows[2], rows))
  }

  @Test
  fun blockedReasons() {
    assertEquals(BlockedReason.ACROSS_MEDIAN, blockedReasonOf(true, "no"))
    assertEquals(BlockedReason.NO_ACCESS, blockedReasonOf(false, "private"))
    assertEquals(BlockedReason.ONE_WAY, blockedReasonOf(false, null))
  }
}
