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
  private fun block(side: Double, tags: (Int) -> OsmTags = { oneway }): List<OsmWay> {
    val c = listOf(pt(0.0, 0.0), pt(side, 0.0), pt(side, side), pt(0.0, side))
    val edges =
      (0 until 4).map { k ->
        val a = c[k]
        val b = c[(k + 1) % 4]
        val mid = GeoPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)
        OsmWay(300L + k, listOf(k + 1L, 100L + k, (k + 1) % 4 + 1L), listOf(a, mid, b), tags(k))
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

  /** Closed ring through [ring] points (4 oneway ways) with an outward 60 m leg at every [legEvery]th node. */
  private fun ringOf(idBase: Long, ring: List<GeoPoint>, legEvery: Int, tags: (Int) -> OsmTags = { oneway }): List<OsmWay> {
    val n = ring.size
    val c = GeoPoint(ring.sumOf { it.lat } / n, ring.sumOf { it.lon } / n)
    fun nid(i: Int) = idBase + (i % n)
    val cuts = (0..4).map { it * n / 4 }
    val ways = (0 until 4).map { k ->
      val idx = (cuts[k]..cuts[k + 1]).toList()
      OsmWay(idBase + 100 + k, idx.map(::nid), idx.map { ring[it % n] }, tags(k))
    }
    val legs = (0 until n step legEvery).map { i ->
      val d = GeoMath.bearingDeg(c, ring[i])
      OsmWay(idBase + 200 + i, listOf(nid(i), idBase + 50 + i), listOf(ring[i], GeoMath.offsetPoint(ring[i], d, 60.0)), street)
    }
    return ways + legs
  }

  private fun ringIdsOf(g: RoadGraph, idBase: Long) = g.ways.keys.filter { it in idBase + 100..idBase + 103 && RoundaboutResolver.isRingWay(g, g.ways.getValue(it)) }

  /** Real OSM way 28856797 (+ closing way 1571076548) of Midan El Mesaha, Dokki: ~210 x 40 m, untagged, residential oneway. */
  private val mesaha = listOf(
    30.0362715 to 31.2147775, 30.0363774 to 31.214768, 30.0364129 to 31.2147433, 30.0364412 to 31.2147003, 30.0364687 to 31.2145178, 30.0364449 to 31.2144573, 30.0363794 to 31.2143838, 30.0362731 to 31.2143482, 30.0357591 to 31.2142181, 30.035424 to 31.214096, 30.0353365 to 31.2140641, 30.0352431 to 31.21403, 30.0349832 to 31.2139352, 30.0348567 to 31.2139007, 30.0347786 to 31.213894, 30.0347003 to 31.2139275, 30.0346483 to 31.2139967, 30.034625 to 31.214084, 30.0346167 to 31.2141412, 30.0346173 to 31.2141805, 30.0346639 to 31.2142235, 30.034783 to 31.2142932, 30.0351408 to 31.2144187, 30.0354448 to 31.2145191, 30.0356549 to 31.2145953, 30.0359817 to 31.2146996, 30.0360731 to 31.2147271,
  ).map { GeoPoint(it.first, it.second) }

  @Test
  fun mesahaSquare_elongatedRealRing_isRoundabout() {
    val g = build(ringOf(1000L, mesaha, 3))
    assertEquals(4, ringIdsOf(g, 1000L).size)
  }

  @Test
  fun oval3to1_isRoundabout() {
    val ring = (0 until 24).map { pt(90.0 * cos(Math.toRadians(15.0 * it)), 30.0 * sin(Math.toRadians(15.0 * it))) }
    assertEquals(4, ringIdsOf(build(ringOf(1000L, ring, 3)), 1000L).size)
  }

  @Test
  fun roundedRectangle_isRoundabout() {
    val corners = listOf(50.0 to 20.0, -50.0 to 20.0, -50.0 to -20.0, 50.0 to -20.0)
    val ring = corners.flatMapIndexed { k, (cx, cy) ->
      listOf(0.0, 30.0, 60.0, 90.0).map { a -> pt(cx + 20.0 * cos(Math.toRadians(a + 90.0 * k)), cy + 20.0 * sin(Math.toRadians(a + 90.0 * k))) }
    }
    assertEquals(4, ringIdsOf(build(ringOf(1000L, ring, 1)), 1000L).size)
  }

  @Test
  fun hugeRing_overDiameterCap_isRejected() {
    val ring = (0 until 24).map { pt(200.0 * cos(Math.toRadians(15.0 * it)), 200.0 * sin(Math.toRadians(15.0 * it))) }
    assertTrue(ringIdsOf(build(ringOf(1000L, ring, 1)), 1000L).isEmpty())
  }

  /** Sharp-cornered rectangle w x h (m), 2 nodes per side. */
  private fun rect(w: Double, h: Double): List<GeoPoint> {
    val c = listOf(pt(0.0, 0.0), pt(w, 0.0), pt(w, h), pt(0.0, h))
    return (0 until 4).flatMap { k ->
      val a = c[k]; val b = c[(k + 1) % 4]
      listOf(a, GeoPoint((a.lat + b.lat) / 2, (a.lon + b.lon) / 2))
    }
  }

  private fun named(n: String?, en: String? = null) = OsmTags(name = n, nameEn = en, highway = "primary", oneway = "yes")

  // OSM has no closed Falaki ring (Al Falaky St pieces only) and Gomhoreya is an open 565 m oneway arc named
  // "ميدان الجمهوريه" (~356 m span); these rectangles use the same scale and names.
  @Test
  fun falakiRectangle_namedMidan_isRoundabout() {
    val g = build(ringOf(1000L, rect(180.0, 120.0), 2) { named("ميدان الفلكي") })
    assertEquals(4, ringIdsOf(g, 1000L).size)
  }

  @Test
  fun gomhoreyaLargeRectangle_namedSquareEn_isRoundabout() {
    val g = build(ringOf(1000L, rect(300.0, 200.0), 1) { named(null, "Al Gemhoureya Square") })
    assertEquals(4, ringIdsOf(g, 1000L).size)
  }

  @Test
  fun sameRectangle_unnamed_isRejected() {
    assertTrue(ringIdsOf(build(ringOf(1000L, rect(180.0, 120.0), 2)), 1000L).isEmpty())
  }

  @Test
  fun namedBlockLoop_fourDifferentStreets_isRejected() {
    val g = build(block(150.0) { named("شارع $it") })
    assertTrue(g.ways.values.none { RoundaboutResolver.isRingWay(g, it) })
  }

  @Test
  fun sharedNameBlockLoop_continuingAsThroughStreet_isRejected() {
    val loop = block(150.0) { named("شارع الهرم") }
    val through = OsmWay(900L, listOf(1L, 901L), listOf(pt(0.0, 0.0), pt(-100.0, -100.0)), named("شارع الهرم"))
    val g = build(loop + through)
    assertTrue(g.ways.values.none { RoundaboutResolver.isRingWay(g, it) && it.id in 300L..303L })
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
  fun taggedRoundaboutInGraph_doesNotDisableGeometryFallback() {
    val tagged = roundabout(2000L, 500.0, 0.0, ringTags = OsmTags(highway = "primary", junction = "roundabout"))
    val g = build(roundabout(1000L, 0.0, 0.0) + tagged)
    assertTrue(RoundaboutResolver.isRingWay(g, g.ways.getValue(2100L)))
    assertTrue(RoundaboutResolver.isRingWay(g, g.ways.getValue(1100L)))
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
