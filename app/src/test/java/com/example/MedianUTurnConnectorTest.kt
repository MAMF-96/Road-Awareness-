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

/** Egypt field bug: median U-turn openings leave at ~90 deg, were shown as side streets and never as U_TURN. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MedianUTurnConnectorTest {
  private val origin = GeoPoint(30.0, 31.0)

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun graph(vararg ways: OsmWay): RoadGraph {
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

  private fun carriageways(nbTags: OsmTags, sbTags: OsmTags): List<OsmWay> =
    listOf(
      // northbound (user), junction node 2 at y=0
      OsmWay(1L, listOf(1L, 2L, 3L), listOf(pt(0.0, -150.0), pt(0.0, 0.0), pt(0.0, 400.0)), nbTags),
      // southbound, 20 m west; node 12 at y=0
      OsmWay(2L, listOf(13L, 12L, 11L), listOf(pt(-20.0, 400.0), pt(-20.0, 0.0), pt(-20.0, -150.0)), sbTags),
    )

  private val nb = OsmTags(highway = "primary", oneway = "yes", nameEn = "Ring Rd")
  private val sb = OsmTags(highway = "primary", oneway = "yes", nameEn = "Ring Rd")

  private fun types(g: RoadGraph): List<FeatureType> {
    val m = MapMatcher.match(g, pt(0.0, -120.0), 0.0, TravelMode.DRIVING, null).primary!!
    AheadGraphAnalyzer.clearCompositeCache()
    return AheadGraphAnalyzer.analyzeAheadDetailed(g, m, TravelMode.DRIVING, 15.0).features.map { it.type }
  }

  @Test
  fun connectorAt90DegToOppositeCarriageway_isUTurn() {
    val connector = OsmWay(3L, listOf(2L, 12L), listOf(pt(0.0, 0.0), pt(-20.0, 0.0)), OsmTags(highway = "residential"))
    val g = graph(*carriageways(nb, sb).toTypedArray(), connector)
    assertTrue(AheadGraphAnalyzer.isMedianUTurnConnector(g, connector, g.ways.getValue(1L), TravelMode.DRIVING))
    assertTrue(types(g).contains(FeatureType.U_TURN))
  }

  @Test
  fun connectorWorksWhenOnlyOneCarriagewayIsNamed() {
    val connector = OsmWay(3L, listOf(2L, 12L), listOf(pt(0.0, 0.0), pt(-20.0, 0.0)), OsmTags(highway = "residential"))
    val g = graph(*carriageways(nb, OsmTags(highway = "primary", oneway = "yes")).toTypedArray(), connector)
    assertTrue(AheadGraphAnalyzer.isMedianUTurnConnector(g, connector, g.ways.getValue(1L), TravelMode.DRIVING))
  }

  @Test
  fun ordinarySideStreetAt90Deg_isNotUTurn() {
    val side = OsmWay(3L, listOf(2L, 20L), listOf(pt(0.0, 0.0), pt(80.0, 0.0)), OsmTags(highway = "residential", nameEn = "Side St"))
    val g = graph(*carriageways(nb, sb).toTypedArray(), side)
    assertFalse(AheadGraphAnalyzer.isMedianUTurnConnector(g, side, g.ways.getValue(1L), TravelMode.DRIVING))
    assertFalse(types(g).contains(FeatureType.U_TURN))
  }

  @Test
  fun connectorEnteringFromOppositeCarriageway_isNotUTurnForThisDirection() {
    val wrongWay =
      OsmWay(3L, listOf(12L, 2L), listOf(pt(-20.0, 0.0), pt(0.0, 0.0)), OsmTags(highway = "residential", oneway = "yes"))
    val g = graph(*carriageways(nb, sb).toTypedArray(), wrongWay)
    assertFalse(AheadGraphAnalyzer.isMedianUTurnConnector(g, wrongWay, g.ways.getValue(1L), TravelMode.DRIVING))
    assertFalse(types(g).contains(FeatureType.U_TURN))
  }

  @Test
  fun medianConnectorIsNotReportedAsPassByStreet() {
    val connector = OsmWay(3L, listOf(2L, 12L), listOf(pt(0.0, 0.0), pt(-20.0, 0.0)), OsmTags(highway = "residential", nameEn = "Opening"))
    val g = graph(*carriageways(nb, sb).toTypedArray(), connector)
    val m = MapMatcher.match(g, pt(0.0, -120.0), 0.0, TravelMode.DRIVING, null).primary!!
    AheadGraphAnalyzer.clearCompositeCache()
    val res = AheadGraphAnalyzer.analyzeAheadDetailed(g, m, TravelMode.DRIVING, 15.0)
    assertEquals(emptyList<Long?>(), res.timelineEntries.filter { it.isPassByStreet && it.primaryWayId == 3L }.map { it.primaryWayId })
  }
}
