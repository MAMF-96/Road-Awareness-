package com.example

import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.GeoMath
import com.example.domain.RoundaboutResolver
import com.example.domain.RoundaboutTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM: squares drawn as an OPEN oneway arc (e.g. ميدان الجمهورية), 12 nodes 50 m apart heading east. */
class SquareArcOverviewTest {
  private val origin = GeoPoint(30.0, 31.0)
  private val mode = TravelMode.DRIVING

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun build(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) {
      w.nodeIds.forEachIndexed { i, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[i], OsmTags()))
        val l = n2w.getOrPut(nid) { mutableListOf() }
        if (w.id !in l) l += w.id
      }
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  private fun tags(name: String?, oneway: String? = "yes") = OsmTags(highway = "secondary", name = name, oneway = oneway)

  /** Arc in two ways (ids 1,2) nodes 10..15 and 15..21, then side legs at nodes 11,13,15,17,19 (ids 101..105). */
  private fun graph(arcName: String? = "ميدان الجمهوريه", oneway: String? = "yes", arcStep: Double = 50.0): RoadGraph {
    val ids = (10L..21L).toList()
    val pts = ids.indices.map { pt(it * arcStep, 0.0) }
    val a = OsmWay(1L, ids.subList(0, 6), pts.subList(0, 6), tags(arcName, oneway))
    val b = OsmWay(2L, ids.subList(5, 12), pts.subList(5, 12), tags(arcName, oneway))
    val legs =
      listOf(11L, 13L, 15L, 17L, 19L).mapIndexed { i, n ->
        val k = (n - 10).toInt()
        // leg i alternates north/south, plain two-way street
        val dir = if (i % 2 == 0) 80.0 else -80.0
        OsmWay(101L + i, listOf(n, 200L + i), listOf(pts[k], pt(k * arcStep, dir)), tags("Leg$i", null))
      }
    return build(listOf(a, b) + legs)
  }

  @Test
  fun openNamedArcResolvesWithOrderedExits() {
    val g = graph()
    val o = RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 10L)
    assertNotNull(o)
    o!!
    assertEquals("ميدان الجمهوريه", (o.name?.arabic ?: o.name?.localPrimary))
    assertEquals(setOf(1L, 2L), o.ringWayIds)
    assertEquals((10L..21L).toList(), o.ringNodeIds)
    assertEquals(listOf(101L, 102L, 103L, 104L, 105L), o.exits.map { it.wayId })
    assertEquals(listOf(1, 2, 3, 4, 5), o.exits.map { it.ordinal })
    assertEquals(listOf(11L, 13L, 15L, 17L, 19L), o.exits.map { it.ringNodeId })
    // label anchor = chain midpoint (550 m long -> 275 m east of start)
    assertEquals(275.0, GeoMath.haversineMeters(pt(0.0, 0.0), o.center), 2.0)
  }

  @Test
  fun arabicSpellingVariantsStillTrigger() {
    val g = graph(arcName = "ميدان الجمهورية")
    assertNotNull(RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 10L))
    assertNotNull(RoundaboutResolver.resolve(graph("Maidan Gomhoria"), graph("Maidan Gomhoria").ways.getValue(1L), mode, 10L))
  }

  @Test
  fun chainIsCappedAt800m() {
    val g = graph(arcStep = 100.0) // 1100 m chain
    val o = RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 10L)!!
    val len = o.ringPoints.zipWithNext().sumOf { (a, b) -> GeoMath.haversineMeters(a, b) }
    assertTrue("len=$len", len <= 800.0)
    assertTrue(o.exits.all { it.ringNodeId in o.ringNodeIds })
  }

  @Test
  fun twoWayStreetNamedMidanIsNotResolved() {
    val g = graph(oneway = "no")
    assertNull(RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 10L))
  }

  @Test
  fun ordinaryOnewayStreetIsNotResolved() {
    val g = graph(arcName = "Gomhoria Street")
    assertNull(RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 10L))
    assertTrue(!RoundaboutResolver.isRingWay(g, g.ways.getValue(2L)))
  }

  @Test
  fun trackerHoldsArcAcrossAlternatingSamples() {
    val g = graph()
    val t = RoundaboutTracker()
    val first = t.update(g, 1L, pt(10.0, 0.0), null, mode, 0L)
    assertNotNull(first)
    assertEquals(first!!.id, t.update(g, 101L, pt(60.0, 20.0), null, mode, 500L)?.id)
    assertEquals(first.id, t.update(g, 2L, pt(300.0, 0.0), null, mode, 1_000L)?.id)
    assertTrue(t.passedExits >= 2)
  }
}
