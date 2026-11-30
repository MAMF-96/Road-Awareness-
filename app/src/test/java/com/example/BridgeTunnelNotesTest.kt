package com.example

import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.LadderOrder
import com.example.data.model.OsmTags
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.ui.components.RoadLadderBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bridge / tunnel "no exit" detection in the ladder builder. Plain JVM. */
class BridgeTunnelNotesTest {
  private fun feat(index: Int, type: FeatureType, dist: Double, end: Double? = null, withBranch: Boolean = false) =
    RoadFeature(
      index = index,
      type = type,
      distanceMeters = dist,
      anchor = GeoPoint(30.0, 31.0),
      anchorNodeId = 100L + index,
      incomingLocalPoints = emptyList(),
      incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(),
      outgoingMainWorldPoints = emptyList(),
      branches =
        if (withBranch) {
          listOf(
            RoadBranch("${index}A", 900L + index, BilingualName(null, "Exit St", null), null, dist, BranchStatus.OPEN, RelativeDirection.RIGHT, 90.0, emptyList(), emptyList(), OsmTags(highway = "residential")),
          )
        } else {
          emptyList()
        },
      osmTags = OsmTags(highway = "primary", bridge = if (type == FeatureType.BRIDGE) "yes" else null),
      rangeEndDistanceMeters = end,
    )

  @Test
  fun bridgeWithoutExits_isFlagged() {
    val rows = RoadLadderBuilder.buildRows(listOf(feat(1, FeatureType.BRIDGE, 100.0, end = 950.0), feat(2, FeatureType.T_JUNCTION, 1200.0, withBranch = true)), emptyList(), 1, LadderOrder.NEAREST_AT_TOP)
    val bridge = rows.first { it.featureType == FeatureType.BRIDGE }
    assertTrue(bridge.noExitInSpan)
    assertEquals(950.0, bridge.spanEndMeters!!, 0.01)
    assertFalse(bridge.spanBeyondLoaded)
  }

  @Test
  fun bridgeWithExitInside_isNotFlagged() {
    val rows = RoadLadderBuilder.buildRows(listOf(feat(1, FeatureType.BRIDGE, 100.0, end = 950.0), feat(2, FeatureType.T_JUNCTION, 500.0, withBranch = true)), emptyList(), 1, LadderOrder.NEAREST_AT_TOP)
    assertFalse(rows.first { it.featureType == FeatureType.BRIDGE }.noExitInSpan)
  }

  @Test
  fun bridgePastLoadedData_saysLoadedRangeOnly() {
    val rows = RoadLadderBuilder.buildRows(listOf(feat(1, FeatureType.BRIDGE, 100.0, end = 2500.0), feat(2, FeatureType.T_JUNCTION, 50.0, withBranch = true)), emptyList(), 1, LadderOrder.NEAREST_AT_TOP, horizonStoppedAtUnloadedBorder = true)
    val bridge = rows.first { it.featureType == FeatureType.BRIDGE }
    assertTrue(bridge.noExitInSpan)
    assertTrue(bridge.spanBeyondLoaded)
  }
}
