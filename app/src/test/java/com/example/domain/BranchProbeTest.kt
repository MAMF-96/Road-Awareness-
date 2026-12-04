package com.example.domain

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
import com.example.domain.BranchProbe.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchProbeTest {
  @org.junit.Before fun resetCache() = BranchProbe.clearCache()

  private val origin = GeoPoint(30.0, 31.0)

  private fun pt(x: Double, y: Double) = GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, y), 90.0, x)

  private val mainTags = OsmTags(highway = "primary", name = "Main")
  private val oppTags = OsmTags(highway = "primary", name = "Main", oneway = "yes")

  /** Node coords in metres; ways as (id, nodes, tags). */
  private class B(val t: BranchProbeTest) {
    val xy = HashMap<Long, Pair<Double, Double>>()
    val ways = ArrayList<OsmWay>()
    val nodeTags = HashMap<Long, OsmTags>()
    fun n(id: Long, x: Double, y: Double) = apply { xy[id] = x to y }
    fun w(id: Long, nodes: List<Long>, tags: OsmTags) = apply {
      ways += OsmWay(id, nodes, nodes.map { t.pt(xy[it]!!.first, xy[it]!!.second) }, tags)
    }
    fun build(): RoadGraph {
      val nodes = xy.mapValues { (id, p) -> OsmNode(id, t.pt(p.first, p.second), nodeTags[id] ?: OsmTags()) }
      val n2w = HashMap<Long, MutableList<Long>>()
      ways.forEach { w -> w.nodeIds.forEach { n2w.getOrPut(it) { mutableListOf() }.add(w.id) } }
      return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 0L, false)
    }
  }

  /** Main road way 1 west->east (nodes 1..4), junction node 2 at x=0; opposite carriageway way 5 at y=30 (nodes 4b,3b,2b). */
  private fun base(): B =
    B(this)
      .n(1, -500.0, 0.0).n(2, 0.0, 0.0).n(3, 300.0, 0.0).n(4, 1000.0, 0.0)
      .n(24, 1000.0, 30.0).n(23, 300.0, 30.0).n(22, 0.0, 30.0)
      .w(1, listOf(1, 2, 3, 4), mainTags)
      .w(5, listOf(24, 23, 22), oppTags)

  private val corridor =
    BranchProbe.Corridor(
      order = mapOf(1L to 0, 2L to 1, 3L to 2, 4L to 3),
      wayIds = setOf(1L),
      tags = mainTags,
    )

  private fun probe(g: RoadGraph, wayId: Long, forward: Boolean = true, c: BranchProbe.Corridor = corridor) =
    BranchProbe.probe(g, c, 2L, g.ways[wayId]!!, forward)

  @Test
  fun a_serviceRoadRejoiningAhead() {
    val g = base().n(20, 150.0, 25.0).w(10, listOf(2, 20, 3), OsmTags(highway = "service")).build()
    assertEquals(Outcome.RETURNS_AHEAD, probe(g, 10))
  }

  @Test
  fun a_rampThatRejoins_vs_realExit() {
    val g = base()
      .n(40, 150.0, 25.0).w(10, listOf(2, 40, 3), OsmTags(highway = "motorway_link", oneway = "yes"))
      .n(41, 100.0, 200.0).n(42, 100.0, 600.0).w(11, listOf(2, 41, 42), OsmTags(highway = "motorway_link", oneway = "yes"))
      .build()
    assertEquals(Outcome.RETURNS_AHEAD, probe(g, 10))
    assertEquals(Outcome.REAL_EXIT, probe(g, 11))
  }

  @Test
  fun a_plainResidentialLoopIsNotASlowRoad() {
    val g = base().n(20, 150.0, 25.0).w(10, listOf(2, 20, 3), OsmTags(highway = "residential")).build()
    assertNotEquals(Outcome.RETURNS_AHEAD, probe(g, 10))
  }

  @Test
  fun b_medianOpeningReachesOppositeCarriageway() {
    val g = base().n(21, 10.0, 15.0).w(11, listOf(2, 21, 22), OsmTags(highway = "primary", oneway = "yes")).build()
    assertEquals(Outcome.RETURNS_OPPOSITE, probe(g, 11))
  }

  @Test
  fun c_realExitLeadsAway() {
    val g = base().n(30, 0.0, 200.0).n(31, 0.0, 500.0).w(12, listOf(2, 30, 31), OsmTags(highway = "residential")).build()
    assertEquals(Outcome.REAL_EXIT, probe(g, 12))
  }

  @Test
  fun d_deadEndPrivateAndWrongWayAreNotDrivable() {
    val g = base()
      .n(50, 0.0, 100.0).w(13, listOf(2, 50), OsmTags(highway = "residential"))
      .n(51, 50.0, 100.0).w(14, listOf(2, 51), OsmTags(highway = "residential", access = "private"))
      .n(52, -50.0, 100.0).w(15, listOf(52, 2), OsmTags(highway = "residential", oneway = "yes"))
      .n(53, -80.0, 100.0).w(16, listOf(2, 53), OsmTags(highway = "residential", oneway = "-1"))
      .n(54, -100.0, 100.0).w(17, listOf(54, 2), OsmTags(highway = "residential", oneway = "-1"))
      .build()
    assertEquals(Outcome.DEAD_END, probe(g, 13))
    assertEquals(Outcome.ILLEGAL, probe(g, 14))
    assertEquals(Outcome.ILLEGAL, probe(g, 15, forward = false)) // oneway=yes towards the junction, entered backwards
    assertEquals(Outcome.ILLEGAL, probe(g, 16, forward = true)) // oneway=-1, entered along node order
    assertEquals(Outcome.DEAD_END, probe(g, 17, forward = false)) // oneway=-1 entered legally
  }

  @Test
  fun d_gateBlocksTheBranch() {
    val b = base().n(20, 150.0, 25.0).w(10, listOf(2, 20, 3), OsmTags(highway = "service"))
    b.nodeTags[20] = OsmTags(barrier = "gate")
    assertEquals(Outcome.DEAD_END, probe(b.build(), 10))
  }

  @Test
  fun cacheHit_runsSearchOncePerBranchAndDirection() {
    val g = base().n(30, 0.0, 200.0).n(31, 0.0, 500.0).w(12, listOf(2, 30, 31), OsmTags(highway = "residential")).build()
    val before = BranchProbe.searchesRun
    repeat(5) { probe(g, 12) }
    assertEquals(1, BranchProbe.searchesRun - before)
  }

  @Test
  fun budget_largeGridStopsWithinNodeBudgetAndIsInconclusive() {
    val n = 50
    val b = base()
    var id = 1000L
    fun gid(r: Int, c: Int) = 1000L + r * n + c
    for (r in 0 until n) for (c in 0 until n) b.n(gid(r, c), c * 5.0, 10.0 + r * 5.0)
    for (r in 0 until n) b.w(2000L + r, (0 until n).map { gid(r, it) }, OsmTags(highway = "residential"))
    for (c in 0 until n) b.w(3000L + c, (0 until n).map { gid(it, c) }, OsmTags(highway = "residential"))
    b.w(9, listOf(2, gid(0, 0)), OsmTags(highway = "residential"))
    val g = b.build()
    assertTrue(g.ways.values.sumOf { it.nodeIds.size - 1 } >= 4_900)
    assertEquals(Outcome.INCONCLUSIVE, probe(g, 9))
    assertTrue(BranchProbe.lastNodesVisited <= BranchProbe.MAX_NODES + 1)
  }

  // --- feature level ---

  private fun feat(type: FeatureType, vararg br: RoadBranch) =
    RoadFeature(
      index = 1, type = type, distanceMeters = 10.0, anchor = pt(0.0, 0.0), anchorNodeId = 2L,
      incomingLocalPoints = emptyList(), incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(), outgoingMainWorldPoints = emptyList(),
      branches = br.toList(), osmTags = mainTags,
    )

  private fun branch(g: RoadGraph, wayId: Long, status: BranchStatus = BranchStatus.OPEN) =
    RoadBranch(
      badgeId = "1A", wayId = wayId, name = BilingualName(null, null, null), leadsTo = null, distanceMeters = 10.0,
      status = status, relativeDirection = RelativeDirection.RIGHT, bearingDeltaDeg = 45.0,
      worldPoints = g.ways[wayId]!!.points, localPoints = emptyList(), osmTags = g.ways[wayId]!!.tags,
    )

  private fun refine(g: RoadGraph, f: RoadFeature) = BranchProbe.refine(g, f, f.branches, corridor)

  @Test
  fun feature_medianOpeningBecomesUTurn_rampRejoinBecomesService_realExitKept_wrongWayDropped() {
    val g = base()
      .n(21, 10.0, 15.0).w(11, listOf(2, 21, 22), OsmTags(highway = "primary", oneway = "yes"))
      .n(40, 150.0, 25.0).w(10, listOf(2, 40, 3), OsmTags(highway = "motorway_link", oneway = "yes"))
      .n(41, 100.0, 200.0).n(42, 100.0, 600.0).w(12, listOf(2, 41, 42), OsmTags(highway = "motorway_link", oneway = "yes"))
      .n(52, -50.0, 100.0).w(15, listOf(52, 2), OsmTags(highway = "residential", oneway = "yes"))
      .build()
    assertEquals(FeatureType.U_TURN, refine(g, feat(FeatureType.T_JUNCTION, branch(g, 11))).type)
    assertEquals(FeatureType.SERVICE_ROAD, refine(g, feat(FeatureType.OFF_RAMP, branch(g, 10))).type)
    val exit = refine(g, feat(FeatureType.OFF_RAMP, branch(g, 12)))
    assertEquals(FeatureType.OFF_RAMP, exit.type)
    assertEquals(1, exit.branches.size)
    assertTrue(refine(g, feat(FeatureType.T_JUNCTION, branch(g, 15))).branches.isEmpty())
    // BLOCKED branches are deliberately shown by the analyzer and are never probed
    assertEquals(1, refine(g, feat(FeatureType.T_JUNCTION, branch(g, 15, BranchStatus.BLOCKED))).branches.size)
  }

  @Test
  fun feature_deadEndRampIsKept() {
    val g = base().n(50, 0.0, 100.0).w(13, listOf(2, 50), OsmTags(highway = "motorway_link", oneway = "yes")).build()
    val r = refine(g, feat(FeatureType.OFF_RAMP, branch(g, 13)))
    assertEquals(FeatureType.OFF_RAMP, r.type)
    assertEquals(1, r.branches.size)
  }

  @Test
  fun feature_inconclusiveKeepsCurrentRule() {
    val b = base()
    for (r in 0 until 50) for (c in 0 until 50) b.n(1000L + r * 50 + c, c * 5.0, 10.0 + r * 5.0)
    for (r in 0 until 50) b.w(2000L + r, (0 until 50).map { 1000L + r * 50 + it }, OsmTags(highway = "residential"))
    for (c in 0 until 50) b.w(3000L + c, (0 until 50).map { 1000L + it * 50 + c }, OsmTags(highway = "residential"))
    b.w(9, listOf(2, 1000L), OsmTags(highway = "service"))
    val g = b.build()
    val r = refine(g, feat(FeatureType.SERVICE_ROAD, branch(g, 9)))
    assertEquals(FeatureType.SERVICE_ROAD, r.type)
    assertEquals(1, r.branches.size)
  }

  // --- stability across graph instances ---

  /** Service way 10 leaves node 2, curves out and rejoins node 3; [truncate] cuts the way at node 40 and makes x=100 the loaded edge. */
  private fun rejoinGraph(truncate: Boolean): RoadGraph {
    val b = base().n(40, 100.0, 25.0).n(41, 200.0, 25.0)
    if (truncate) b.w(10, listOf(2, 40), OsmTags(highway = "service")) else b.w(10, listOf(2, 40, 41, 3), OsmTags(highway = "service"))
    val g = b.build()
    if (!truncate) return g
    val p = pt(100.0, 25.0)
    return g.copy(loadedTiles = listOf(com.example.data.model.LoadedTileBounds(0, 0, 0, p.lat - 0.01, p.lon - 0.01, p.lat + 0.01, p.lon + 0.00001)))
  }

  @Test
  fun sameBranchOnTruncatedAndFullGraphGivesSameType() {
    val full = rejoinGraph(false)
    val cut = rejoinGraph(true)
    assertEquals(Outcome.INCONCLUSIVE, probe(cut, 10)) // frontier reached the loaded edge: not a dead end
    BranchProbe.clearCache()
    assertEquals(Outcome.RETURNS_AHEAD, probe(full, 10))
    assertEquals(Outcome.RETURNS_AHEAD, probe(cut, 10)) // stored conclusive verdict wins over the truncated graph
    assertEquals(FeatureType.SERVICE_ROAD, refine(cut, feat(FeatureType.T_JUNCTION, branch(cut, 10))).type)
    assertEquals(FeatureType.SERVICE_ROAD, refine(full, feat(FeatureType.T_JUNCTION, branch(full, 10))).type)
  }

  @Test
  fun inconclusiveNeverOverridesConclusive_andIsRetriedOnANewGraph() {
    val cut = rejoinGraph(true)
    assertEquals(Outcome.INCONCLUSIVE, probe(cut, 10))
    val before = BranchProbe.searchesRun
    probe(cut, 10)
    assertEquals(0, BranchProbe.searchesRun - before) // same graph: inconclusive reused
    assertEquals(Outcome.RETURNS_AHEAD, probe(rejoinGraph(false), 10)) // new graph retried, conclusive stored
    assertEquals(Outcome.RETURNS_AHEAD, probe(cut, 10))
  }
}
