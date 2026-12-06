package com.example

import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.BranchProbe
import com.example.domain.FeatureTracker
import com.example.domain.GeoMath
import com.example.domain.JunctionShape
import com.example.domain.MapMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Untagged Egyptian slips / U-turns / entries are classified from geometry; real tags still win. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JunctionShapeTest {
  @Before fun reset() = BranchProbe.clearCache()

  private val origin = GeoPoint(30.0, 31.0)

  private fun pt(x: Double, y: Double) = GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, y), 90.0, x)

  private val main = OsmTags(highway = "primary", name = "Main")
  private val mainOneway = OsmTags(highway = "primary", name = "Main", oneway = "yes")
  private val plain = OsmTags(highway = "residential")

  private fun way(id: Long, tags: OsmTags, vararg n: Triple<Long, Double, Double>) =
    OsmWay(id, n.map { it.first }, n.map { pt(it.second, it.third) }, tags)

  private fun n(id: Long, x: Double, y: Double) = Triple(id, x, y)

  private fun build(vararg ways: OsmWay): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) w.nodeIds.forEachIndexed { i, id ->
      nodes.putIfAbsent(id, OsmNode(id, w.points[i]))
      n2w.getOrPut(id) { mutableListOf() }.let { if (w.id !in it) it += w.id }
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  // Main road runs north: nodes 1(0,-300) 0(0,-120) 2(0,0) 3(0,150) 4(0,300); the junction is node 2.
  private fun mainWay(tags: OsmTags = main) = way(1, tags, n(1, 0.0, -300.0), n(0, 0.0, -120.0), n(2, 0.0, 0.0), n(3, 0.0, 150.0), n(4, 0.0, 300.0))

  private val mainPts = listOf(pt(0.0, -60.0), pt(0.0, 0.0), pt(0.0, 150.0), pt(0.0, 300.0))
  private val corridor = BranchProbe.Corridor(mapOf(1L to 0, 0L to 1, 2L to 2, 3L to 3, 4L to 4), setOf(1L), main)

  private fun feat(g: RoadGraph, type: FeatureType, wayId: Long, status: BranchStatus = BranchStatus.OPEN): RoadFeature {
    val w = g.ways[wayId]!!
    val i = w.nodeIds.indexOf(2L)
    val pts = if (i == 0) w.points else if (i == w.points.lastIndex) w.points.reversed() else w.points.drop(i)
    val br =
      RoadBranch(
        badgeId = "1A", wayId = wayId, name = BilingualName(null, null, null), leadsTo = null, distanceMeters = 100.0,
        status = status, relativeDirection = RelativeDirection.RIGHT,
        bearingDeltaDeg = GeoMath.signedAngleDelta(0.0, GeoMath.bearingDeg(pts[0], pts[1])),
        worldPoints = pts, localPoints = emptyList(), osmTags = w.tags,
      )
    return RoadFeature(
      index = 1, type = type, distanceMeters = 100.0, anchor = pt(0.0, 0.0), anchorNodeId = 2L,
      incomingLocalPoints = emptyList(), incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(), outgoingMainWorldPoints = emptyList(),
      branches = listOf(br), osmTags = main,
    )
  }

  private fun shape(g: RoadGraph, type: FeatureType, wayId: Long, status: BranchStatus = BranchStatus.OPEN) =
    JunctionShape.refine(g, feat(g, type, wayId, status), corridor, mainPts)

  @Test
  fun untaggedUTurnLoopOnDividedRoad_isUTurn() {
    val arc = (0..4).map { k -> Math.toRadians(45.0 * k).let { n(20L + k, -15.0 + 15.0 * Math.cos(it), 10.0 + 15.0 * Math.sin(it)) } }
    val loop = way(10, plain, n(2, 0.0, 0.0), *arc.toTypedArray(), n(22, -30.0, 0.0))
    val opp = way(5, mainOneway, n(24, -30.0, 300.0), n(22, -30.0, 0.0), n(23, -30.0, -300.0))
    val g = build(mainWay(mainOneway), loop, opp)
    assertEquals(FeatureType.U_TURN, shape(g, FeatureType.T_JUNCTION, 10).type)
  }

  @Test
  fun untaggedParallelSlipRejoiningAhead_isSlowExit() {
    val slip = way(10, plain, n(2, 0.0, 0.0), n(40, 15.0, 12.0), n(41, 18.0, 40.0), n(42, 18.0, 100.0), n(43, 15.0, 130.0), n(3, 0.0, 150.0))
    val g = build(mainWay(), slip)
    assertEquals(FeatureType.SERVICE_ROAD, shape(g, FeatureType.T_JUNCTION, 10).type)
  }

  @Test
  fun untaggedParallelSlipMergingIn_isSlowEntry() {
    val slip = way(20, OsmTags(highway = "residential", oneway = "yes"), n(0, 0.0, -120.0), n(50, 15.0, -108.0), n(51, 18.0, -80.0), n(52, 18.0, -30.0), n(53, 8.0, -10.0), n(2, 0.0, 0.0))
    val g = build(mainWay(), slip)
    val r = shape(g, FeatureType.T_JUNCTION, 20, BranchStatus.BLOCKED)
    assertEquals(FeatureType.SLOW_ENTRY, r.type)
  }

  @Test
  fun sameNameOnewayParallelSideCarriageway_isHiddenNotEntry() {
    val side = way(21, mainOneway, n(0, 0.0, -120.0), n(50, 15.0, -108.0), n(51, 18.0, -90.0), n(52, 18.0, -20.0), n(53, 8.0, -8.0), n(2, 0.0, 0.0))
    val r = shape(build(mainWay(), side), FeatureType.T_JUNCTION, 21, BranchStatus.BLOCKED)
    assertTrue(r.branches.isEmpty())
  }

  @Test
  fun sameNameOnewayMeetingHeadOnAtMedianCrossing_isHiddenNotEntry() {
    val opp = way(22, mainOneway, n(60, 70.0, 40.0), n(2, 0.0, 0.0))
    val r = shape(build(mainWay(), opp), FeatureType.T_JUNCTION, 22, BranchStatus.BLOCKED)
    assertTrue(r.branches.isEmpty())
  }

  @Test
  fun sameNameShallowSlipMergingFromBehind_staysEntry() {
    val slip = way(23, mainOneway, n(60, 30.0, -60.0), n(2, 0.0, 0.0))
    assertEquals(FeatureType.ENTRY, shape(build(mainWay(), slip), FeatureType.T_JUNCTION, 23, BranchStatus.BLOCKED).type)
  }

  @Test
  fun onewaySideStreetPointingIntoRoad_isEntry() {
    val side = way(30, OsmTags(highway = "residential", oneway = "yes"), n(60, 60.0, -60.0), n(2, 0.0, 0.0))
    val g = build(mainWay(), side)
    assertEquals(FeatureType.ENTRY, shape(g, FeatureType.T_JUNCTION, 30, BranchStatus.BLOCKED).type)
  }

  @Test
  fun twoWaySideStreet_staysJunction() {
    val side = way(31, plain, n(2, 0.0, 0.0), n(61, 60.0, 0.0), n(62, 200.0, 0.0))
    val g = build(mainWay(), side)
    assertEquals(FeatureType.T_JUNCTION, shape(g, FeatureType.T_JUNCTION, 31).type)
    assertEquals(FeatureType.T_JUNCTION, shape(g, FeatureType.Y_JUNCTION, 31).type) // geometry says T (90 deg crossing)
  }

  @Test
  fun shallowForkOfSimilarClass_isYJunction() {
    val fork = way(40, OsmTags(highway = "primary", name = "Other"), n(2, 0.0, 0.0), n(70, 20.0, 60.0), n(71, 50.0, 150.0), n(72, 70.0, 300.0))
    val g = build(mainWay(), fork)
    assertEquals(FeatureType.Y_JUNCTION, shape(g, FeatureType.T_JUNCTION, 40).type)
  }

  @Test
  fun taggedLinkStillWins() {
    val exit = way(10, OsmTags(highway = "motorway_link", oneway = "yes"), n(2, 0.0, 0.0), n(40, 15.0, 12.0), n(41, 18.0, 40.0), n(42, 18.0, 100.0), n(43, 15.0, 130.0), n(3, 0.0, 150.0))
    val entry = way(20, OsmTags(highway = "motorway_link", oneway = "yes"), n(60, 60.0, -60.0), n(2, 0.0, 0.0))
    val g = build(mainWay(), exit, entry)
    assertEquals(FeatureType.OFF_RAMP, shape(g, FeatureType.OFF_RAMP, 10).type)
    assertEquals(FeatureType.ON_RAMP, shape(g, FeatureType.ON_RAMP, 20, BranchStatus.BLOCKED).type)
  }

  @Test
  fun entryKeepsStableKeyAcrossGraphExtents() {
    val g = build(mainWay(), way(30, OsmTags(highway = "residential", oneway = "yes"), n(60, 60.0, -60.0), n(2, 0.0, 0.0)))
    val a = shape(g, FeatureType.T_JUNCTION, 30, BranchStatus.BLOCKED)
    val b = a.copy(incomingWorldPoints = listOf(pt(0.0, -30.0), pt(0.0, 0.0)), distanceMeters = 96.0, index = 3)
    assertEquals(FeatureType.ENTRY, a.type)
    assertEquals(FeatureTracker.stableKey(a), FeatureTracker.stableKey(b))
  }

  // --- full pipeline: the entry must reach the feature list at all ---

  private fun analyze(g: RoadGraph) =
    MapMatcher.match(g, pt(0.0, -150.0), 0.0, TravelMode.DRIVING, null).primary!!.let {
      AheadGraphAnalyzer.clearCompositeCache()
      AheadGraphAnalyzer.analyzeAheadDetailed(g, it, TravelMode.DRIVING, 25.0)
    }

  @Test
  fun pipeline_slipMergingIntoDividedRoadAtShallowAngle_isReportedAsEntry() {
    val dividedMain = OsmTags(highway = "trunk", oneway = "yes", name = "Desert Rd")
    val slip = way(30, OsmTags(highway = "trunk", oneway = "yes", name = "Desert Rd"), n(60, 30.0, -60.0), n(2, 0.0, 0.0))
    val res = analyze(build(mainWay(dividedMain), slip))
    val f = res.features.firstOrNull { it.anchorNodeId == 2L }
    assertNotNull(res.features.toString(), f)
    assertEquals(FeatureType.ENTRY, f!!.type)
    assertTrue(f.branches.any { it.wayId == 30L })
  }

  @Test
  fun pipeline_twoWaySideStreet_isJunctionNotEntry() {
    val res = analyze(build(mainWay(), way(31, plain, n(2, 0.0, 0.0), n(61, 60.0, 0.0), n(62, 200.0, 0.0))))
    val f = res.features.firstOrNull { it.anchorNodeId == 2L }
    assertNotNull(f)
    assertTrue(f!!.type != FeatureType.ENTRY && f.type != FeatureType.SLOW_ENTRY)
  }
}
