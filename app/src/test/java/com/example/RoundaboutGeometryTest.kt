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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Pure JVM: roundabout detection on tile-style graphs that carry no `junction` tag. */
class RoundaboutGeometryTest {
  private val origin = GeoPoint(30.0, 31.0)
  private val mode = TravelMode.DRIVING

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun build(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) w.nodeIds.forEachIndexed { i, nid ->
      nodes.putIfAbsent(nid, OsmNode(nid, w.points[i]))
      val l = n2w.getOrPut(nid) { mutableListOf() }
      if (w.id !in l) l += w.id
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  private val oneway = OsmTags(highway = "primary", oneway = "yes")
  private val street = OsmTags(highway = "secondary")

  /** 12-node counter-clockwise ring of radius [r] around ([cx],[cy]) in 4 oneway ways + a leg at every 3rd node. */
  private fun roundabout(idBase: Long, cx: Double, cy: Double, r: Double = 30.0, ringTags: OsmTags = oneway): List<OsmWay> {
    fun p(i: Int) = pt(cx + r * cos(Math.toRadians(30.0 * (i % 12))), cy + r * sin(Math.toRadians(30.0 * (i % 12))))
    fun nid(i: Int) = idBase + (i % 12)
    val ring = (0 until 4).map { k ->
      val idx = (0..3).map { 3 * k + it }
      OsmWay(idBase + 100 + k, idx.map(::nid), idx.map(::p), ringTags)
    }
    val legs = (0 until 4).map { k ->
      val i = 3 * k
      val out = pt(cx + (r + 60) * cos(Math.toRadians(30.0 * i)), cy + (r + 60) * sin(Math.toRadians(30.0 * i)))
      OsmWay(idBase + 200 + k, listOf(nid(i), idBase + 50 + k), listOf(p(i), out), street)
    }
    return ring + legs
  }

  /** Square city block [side] m with 4 corner streets, every edge oneway in the same turning direction. */
  private fun block(side: Double): List<OsmWay> {
    val c = listOf(pt(0.0, 0.0), pt(side, 0.0), pt(side, side), pt(0.0, side))
    val edges =
      (0 until 4).map { k ->
        val a = c[k]
        val b = c[(k + 1) % 4]
        val mid = GeoPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)
        OsmWay(300L + k, listOf(k + 1L, 100L + k, (k + 1) % 4 + 1L), listOf(a, mid, b), oneway)
      }
    val legs = (0 until 4).map { k -> OsmWay(400L + k, listOf(k + 1L, 500L + k), listOf(c[k], pt(-100.0 + 400.0 * (k % 2), -100.0 + 400.0 * (k / 2))), street) }
    return edges + legs
  }

  @Test
  fun untaggedOnewayRing_withFourLegs_resolvesAsRoundabout() {
    val g = build(roundabout(1000L, 0.0, 0.0))
    val seed = g.ways.getValue(1100L)
    assertTrue(RoundaboutResolver.isRingWay(g, seed))
    assertFalse(RoundaboutResolver.isRingWay(g, g.ways.getValue(1200L)))
    val o = RoundaboutResolver.resolve(g, seed, mode, entryNodeId = 1000L)!!
    assertEquals(setOf(1100L, 1101L, 1102L, 1103L), o.ringWayIds)
    assertEquals(12, o.ringNodeIds.size)
    assertEquals(3, o.exits.size) // 4 legs minus the two-way entry leg
  }

  @Test
  fun clockwiseRing_viaMinusOneOneway_resolves() {
    val g = build(roundabout(1000L, 0.0, 0.0, ringTags = OsmTags(highway = "primary", oneway = "-1")))
    // way drawn CCW but oneway=-1 => traffic CW; still a ring (cycle in the other direction)
    assertTrue(RoundaboutResolver.isRingWay(g, g.ways.getValue(1100L)))
  }

  @Test
  fun largeSquareOnewayBlockLoop_isNotARoundabout() {
    val g = build(block(150.0))
    assertTrue(g.ways.values.none { RoundaboutResolver.isRingWay(g, it) })
    assertNull(RoundaboutResolver.resolve(g, g.ways.getValue(300L), mode))
  }

  @Test
  fun ringWithTooFewLegs_isNotARoundabout() {
    val g = build(roundabout(1000L, 0.0, 0.0).filter { it.id != 1202L && it.id != 1203L })
    assertFalse(RoundaboutResolver.isRingWay(g, g.ways.getValue(1100L)))
  }

  @Test
  fun anyTaggedRoundaboutInGraph_disablesGeometryFallback() {
    val tagged = roundabout(2000L, 500.0, 0.0, ringTags = OsmTags(highway = "primary", junction = "roundabout"))
    val g = build(roundabout(1000L, 0.0, 0.0) + tagged)
    assertTrue(RoundaboutResolver.isRingWay(g, g.ways.getValue(2100L)))
    assertFalse(RoundaboutResolver.isRingWay(g, g.ways.getValue(1100L)))
    assertNotNull(RoundaboutResolver.resolve(g, g.ways.getValue(2100L), mode))
  }

  @Test
  fun tracker_holdsGeometryRingLikeTaggedOne() {
    val g = build(roundabout(1000L, 0.0, 0.0))
    val t = RoundaboutTracker()
    val inside = g.nodes.getValue(1000L).point
    assertNotNull(t.update(g, 1100L, inside, null, mode, 0L))
    // off the ring but within the hold window: same ring stays
    assertEquals(1100L, t.update(g, 1200L, pt(0.0, 200.0), null, mode, 1_000L)?.id)
    assertNull(t.update(g, 1200L, pt(0.0, 400.0), null, mode, 20_000L))
  }
}
