package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.GeoMath
import com.example.domain.MapMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Egyptian desert highways: the U-turn is a ramp that crosses the road on a bridge and lands on the opposite carriageway. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FlyoverUTurnTest {
  private val origin = GeoPoint(30.0, 31.0)

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun build(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) {
      w.nodeIds.forEachIndexed { i, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[i]))
        val l = n2w.getOrPut(nid) { mutableListOf() }
        if (w.id !in l) l += w.id
      }
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  private val hw = OsmTags(highway = "trunk", oneway = "yes", nameEn = "Desert Rd")

  /** Northbound user carriageway x=0 (junction node 2 at y=0), southbound x=-30 with landing node 22 at y=200. */
  private fun highway(): List<OsmWay> =
    listOf(
      OsmWay(1L, listOf(1L, 2L, 3L), listOf(pt(0.0, -300.0), pt(0.0, 0.0), pt(0.0, 1000.0)), hw),
      OsmWay(2L, listOf(21L, 22L, 23L), listOf(pt(-30.0, 1000.0), pt(-30.0, 200.0), pt(-30.0, -300.0)), hw),
    )

  private fun analyze(g: RoadGraph) =
    MapMatcher.match(g, pt(0.0, -150.0), 0.0, TravelMode.DRIVING, null).primary!!.let {
      AheadGraphAnalyzer.clearCompositeCache()
      AheadGraphAnalyzer.analyzeAheadDetailed(g, it, TravelMode.DRIVING, 25.0)
    }

  @Test
  fun rightExitRampOverBridgeLandingOnOppositeCarriageway_isFlyoverUTurn() {
    val ramp1 = OsmWay(10L, listOf(2L, 30L), listOf(pt(0.0, 0.0), pt(40.0, 60.0)), OsmTags(highway = "trunk_link", oneway = "yes"))
    val bridge =
      OsmWay(11L, listOf(30L, 22L), listOf(pt(40.0, 60.0), pt(-30.0, 200.0)), OsmTags(highway = "trunk_link", oneway = "yes", bridge = "yes", layer = "1"))
    val res = analyze(build(highway() + ramp1 + bridge))
    val f = res.features.firstOrNull { it.anchorNodeId == 2L }
    assertEquals(FeatureType.U_TURN, f?.type)
    assertEquals("flyover_u_turn", f?.ruleId)
    assertFalse(res.features.any { it.type == FeatureType.OFF_RAMP })
    assertTrue(res.timelineEntries.none { it.isPassByStreet && it.primaryWayId in setOf(10L, 11L) })
  }

  @Test
  fun rampLeavingToAnotherRoad_staysOffRamp() {
    val ramp1 = OsmWay(10L, listOf(2L, 30L), listOf(pt(0.0, 0.0), pt(40.0, 60.0)), OsmTags(highway = "trunk_link", oneway = "yes"))
    val bridge =
      OsmWay(11L, listOf(30L, 40L), listOf(pt(40.0, 60.0), pt(300.0, 200.0)), OsmTags(highway = "trunk_link", oneway = "yes", bridge = "yes", layer = "1"))
    val other = OsmWay(12L, listOf(40L, 41L), listOf(pt(300.0, 200.0), pt(600.0, 200.0)), OsmTags(highway = "primary", nameEn = "Other Rd"))
    val res = analyze(build(highway() + ramp1 + bridge + other))
    assertTrue(res.features.none { it.ruleId == "flyover_u_turn" })
    assertTrue(res.features.any { it.anchorNodeId == 2L && it.type == FeatureType.OFF_RAMP })
  }
}
