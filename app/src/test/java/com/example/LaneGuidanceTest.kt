package com.example

import com.example.data.model.Lane
import com.example.data.model.LaneArrow.*
import com.example.data.model.OsmTags
import com.example.data.model.RelativeDirection
import com.example.data.model.parseLanesFor
import com.example.data.model.parseTurnLanes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneGuidanceTest {
  @Test fun parsesMultiArrowLanes() {
    assertEquals(
      listOf(Lane(listOf(LEFT)), Lane(listOf(THROUGH)), Lane(listOf(THROUGH, RIGHT)), Lane(listOf(RIGHT))),
      parseTurnLanes("left|through|through;right|right"),
    )
  }

  @Test fun parsesSlightAndMerge() {
    assertEquals(listOf(Lane(listOf(SLIGHT_LEFT)), Lane(listOf(SLIGHT_RIGHT))), parseTurnLanes("slight_left|slight_right"))
    assertEquals(listOf(Lane(listOf(MERGE_LEFT)), Lane(listOf(REVERSE))), parseTurnLanes("merge_to_left|reverse"))
  }

  @Test fun emptyAndNoneParts() {
    assertEquals(listOf(Lane(listOf(LEFT)), Lane(listOf(NONE)), Lane(listOf(NONE))), parseTurnLanes("left||none"))
    assertTrue(parseTurnLanes(null).isEmpty())
    assertTrue(parseTurnLanes("").isEmpty())
    assertTrue(parseTurnLanes("none|none|").isEmpty())
  }

  @Test fun backwardUsesBackwardTag() {
    val t = OsmTags(turnLanesForward = "left|through", turnLanesBackward = "through|right")
    assertEquals(listOf(Lane(listOf(LEFT)), Lane(listOf(THROUGH))), parseLanesFor(t, forward = true))
    assertEquals(listOf(Lane(listOf(THROUGH)), Lane(listOf(RIGHT))), parseLanesFor(t, forward = false))
  }

  @Test fun plainTagOnlyOnOnewayInTravelDirection() {
    val oneway = OsmTags(turnLanes = "left|through", oneway = "yes")
    assertEquals(2, parseLanesFor(oneway, true).size)
    assertTrue(parseLanesFor(oneway, false).isEmpty())
    assertTrue(parseLanesFor(OsmTags(turnLanes = "left|through"), true).isEmpty())
    assertEquals(2, parseLanesFor(OsmTags(turnLanes = "left|through", oneway = "-1"), false).size)
  }

  private fun serving(lanes: List<Lane>, d: RelativeDirection) = lanes.indices.filter { lanes[it].serves(d) }

  @Test fun yForkMapsSlightArrows() {
    val l = parseTurnLanes("slight_left|slight_left|slight_right")
    assertEquals(listOf(0, 1), serving(l, RelativeDirection.LEFT))
    assertEquals(listOf(2), serving(l, RelativeDirection.RIGHT))
    assertTrue(serving(l, RelativeDirection.AHEAD).isEmpty())
  }

  @Test fun threeWayJunction() {
    val l = parseTurnLanes("left|through|through;right|right")
    assertEquals(listOf(0), serving(l, RelativeDirection.LEFT))
    assertEquals(listOf(1, 2), serving(l, RelativeDirection.AHEAD))
    assertEquals(listOf(2, 3), serving(l, RelativeDirection.RIGHT))
  }
}
