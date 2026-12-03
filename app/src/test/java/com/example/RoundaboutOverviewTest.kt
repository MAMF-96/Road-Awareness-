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
import kotlin.math.cos
import kotlin.math.sin

/** Pure JVM: a 6-node ring split across 3 ways (A: R0-R2, B: R2-R4, C: R4-R0), counter-clockwise. */
class RoundaboutOverviewTest {
  private val origin = GeoPoint(30.0, 31.0)
  private val mode = TravelMode.DRIVING

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun ringPt(i: Int, r: Double = 30.0): GeoPoint {
    val a = Math.toRadians(60.0 * i)
    return pt(r * cos(a), r * sin(a))
  }

  private fun build(ways: List<OsmWay>, nodeTags: Map<Long, OsmTags> = emptyMap()): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) {
      w.nodeIds.forEachIndexed { i, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[i], nodeTags[nid] ?: OsmTags()))
        val l = n2w.getOrPut(nid) { mutableListOf() }
        if (w.id !in l) l += w.id
      }
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  private fun ring(a: OsmTags = ringTags(), b: OsmTags = ringTags(), c: OsmTags = ringTags()) =
    listOf(
      OsmWay(1L, listOf(10L, 11L, 12L), listOf(ringPt(0), ringPt(1), ringPt(2)), a),
      OsmWay(2L, listOf(12L, 13L, 14L), listOf(ringPt(2), ringPt(3), ringPt(4)), b),
      OsmWay(3L, listOf(14L, 15L, 10L), listOf(ringPt(4), ringPt(5), ringPt(0)), c),
    )

  private fun ringTags(name: String? = null) = OsmTags(highway = "primary", junction = "roundabout", name = name)

  /** Straight leg leaving ring node [ringIdx] outward; [forward] = way drawn from ring node outward. */
  private fun leg(id: Long, ringNode: Long, ringIdx: Int, outerNode: Long, tags: OsmTags, forward: Boolean = true): OsmWay {
    val inner = ringPt(ringIdx)
    val outer = ringPt(ringIdx, 90.0)
    return if (forward) OsmWay(id, listOf(ringNode, outerNode), listOf(inner, outer), tags)
    else OsmWay(id, listOf(outerNode, ringNode), listOf(outer, inner), tags)
  }

  private fun street(name: String?, oneway: String? = null) = OsmTags(highway = "secondary", name = name, oneway = oneway)

  private fun fullGraph(): RoadGraph =
    build(
      ring() +
        leg(100L, 10L, 0, 200L, street("Entry")) + // two-way entry leg at R0: not an exit
        leg(101L, 11L, 1, 201L, street("Alpha")) + // two-way exit
        leg(102L, 12L, 2, 202L, street("Inbound", "yes"), forward = false) + // inbound only: excluded
        leg(103L, 13L, 3, 203L, street("Bravo", "yes")) + // outbound oneway
        leg(104L, 15L, 5, 205L, street(null)) + // unnamed: follows to the next way
        OsmWay(105L, listOf(205L, 206L), listOf(ringPt(5, 90.0), ringPt(5, 130.0)), street("Charlie")),
    )

  private fun resolve(g: RoadGraph, seedId: Long = 1L) =
    RoundaboutResolver.resolve(g, g.ways.getValue(seedId), mode, entryNodeId = 10L)!!

  @Test
  fun splitRing_resolvesToOneRingWithAllExitsInDrivingOrder() {
    val o = resolve(fullGraph())
    assertEquals(setOf(1L, 2L, 3L), o.ringWayIds)
    assertEquals(1L, o.id)
    assertEquals(listOf(10L, 11L, 12L, 13L, 14L, 15L), o.ringNodeIds)
    assertEquals(listOf(101L, 103L, 104L), o.exits.map { it.wayId })
    assertEquals(listOf(1, 2, 3), o.exits.map { it.ordinal })
  }

  @Test
  fun sameRingFromAnySeedWay() {
    val g = fullGraph()
    assertEquals(resolve(g, 1L), resolve(g, 3L))
  }

  @Test
  fun exitOrdinalsAreRelativeToEntry() {
    val g = fullGraph()
    // Enter at R3: counting runs R4, R5, R0, R1, R2, then the entry node's own exits last.
    val o = RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryNodeId = 13L)!!
    assertEquals(listOf(104L, 100L, 101L, 103L), o.exits.map { it.wayId })
  }

  @Test
  fun entryPointPicksNearestRingNode() {
    val g = fullGraph()
    val o = RoundaboutResolver.resolve(g, g.ways.getValue(1L), mode, entryPoint = ringPt(3, 60.0))!!
    assertEquals(13L, o.entryNodeId)
  }

  @Test
  fun inboundOnlyLegIsNotAnExit_andNamesResolve() {
    val o = resolve(fullGraph())
    assertTrue(o.exits.none { it.wayId == 102L })
    assertEquals("Alpha", o.exits[0].name?.primaryText)
    assertEquals("Charlie", o.exits[2].name?.primaryText) // followed past the unnamed leg
  }

  @Test
  fun nonDrivableLegIsNotAnExit() {
    val g = build(ring() + leg(110L, 11L, 1, 210L, OsmTags(highway = "footway", name = "Path")))
    assertTrue(resolve(g).exits.isEmpty())
  }

  @Test
  fun roundaboutName_ringWay_thenNode_thenMostCommon_thenNull() {
    assertEquals("Midan A", resolve(build(ring(a = ringTags("Midan A")))).name?.primaryText)
    val node = build(ring(), nodeTags = mapOf(12L to OsmTags(name = "Midan Node")))
    assertEquals("Midan Node", resolve(node).name?.primaryText)
    val common = build(ring(b = ringTags("Midan X"), c = ringTags("Midan X")))
    assertEquals("Midan X", resolve(common).name?.primaryText)
    assertNull(resolve(build(ring())).name)
  }

  @Test
  fun nonRingSeedResolvesToNull() {
    val g = fullGraph()
    assertNull(RoundaboutResolver.resolve(g, g.ways.getValue(101L), mode))
  }

  @Test
  fun tracker_staysStableWhileMatchFlipsOnAndOffRing() {
    val g = fullGraph()
    val t = RoundaboutTracker()
    val first = t.update(g, 1L, ringPt(1), null, mode, 0L)
    assertNotNull(first)
    // map-match flips between ring ways and the entry leg every 500 ms for 10 s
    for (i in 1..20) {
      val wayId = if (i % 2 == 0) 2L else 100L
      val r = t.update(g, wayId, ringPt(2, 40.0), null, mode, i * 500L)
      assertEquals(first, r)
    }
  }

  @Test
  fun tracker_holdsAfterLeavingThenResetsWhenClearlyOff() {
    val g = fullGraph()
    val t = RoundaboutTracker(holdMs = 4_000L, holdMeters = 30.0)
    t.update(g, 1L, ringPt(1), null, mode, 0L)
    // off ring, 200 m away, within hold time: still kept
    assertNotNull(t.update(g, 105L, ringPt(5, 230.0), null, mode, 2_000L))
    // beyond hold time and distance: reset
    assertNull(t.update(g, 105L, ringPt(5, 230.0), null, mode, 6_500L))
  }

  @Test
  fun tracker_resolvesFromAheadAnchorBeforeEntering() {
    val g = fullGraph()
    val t = RoundaboutTracker()
    val o = t.update(g, 100L, ringPt(0, 150.0), 10L, mode, 0L)
    assertNotNull(o)
    assertEquals(10L, o!!.entryNodeId)
    assertEquals(3, o.exits.size)
  }

  @Test
  fun tracker_countsPassedExitsMonotonically() {
    val g = fullGraph()
    val t = RoundaboutTracker()
    t.update(g, 100L, ringPt(0, 150.0), 10L, mode, 0L)
    t.update(g, 1L, ringPt(1), null, mode, 1_000L)
    t.update(g, 2L, ringPt(4), null, mode, 2_000L) // past Alpha(R1) and Bravo(R3)
    assertEquals(2, t.passedExits)
    t.update(g, 1L, ringPt(1), null, mode, 3_000L) // flip back: never decreases
    assertEquals(2, t.passedExits)
  }
}
