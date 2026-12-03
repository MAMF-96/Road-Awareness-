package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import kotlin.math.cos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaExitsAnalyzerTest {
  private val center = GeoPoint(30.0, 31.0)
  private val radius = 300.0

  /** Point [x] m east and [y] m north of the centre. */
  private fun p(x: Double, y: Double) =
    GeoPoint(30.0 + y / 111_320.0, 31.0 + x / (111_320.0 * cos(Math.toRadians(30.0))))

  private fun way(id: Long, ids: List<Long>, pts: List<GeoPoint>, tags: OsmTags) = OsmWay(id, ids, pts, tags)

  private fun graph(vararg ways: OsmWay): RoadGraph {
    val nodes = ways.flatMap { w -> w.nodeIds.zip(w.points) }.associate { (id, pt) -> id to OsmNode(id, pt) }
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) for (n in w.nodeIds.distinct()) n2w.getOrPut(n) { mutableListOf() }.add(w.id)
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 0L, false)
  }

  /**
   * Main (tertiary, N-S at x=250) crosses Side (residential, E-W at y=0, from outside the circle in the west to Main).
   * Stub is a dead end north of Side; Br is a bridge with no shared nodes.
   */
  private fun scene(sideOneway: String? = null): RoadGraph =
    graph(
      way(1, listOf(6, 5, 7), listOf(p(250.0, -400.0), p(250.0, 0.0), p(250.0, 400.0)), OsmTags(name = "Main", highway = "tertiary")),
      way(
        2,
        listOf(1, 2, 3, 4, 5),
        listOf(p(-400.0, 0.0), p(-150.0, 0.0), p(0.0, 0.0), p(150.0, 0.0), p(250.0, 0.0)),
        OsmTags(name = "Side", highway = "residential", oneway = sideOneway),
      ),
      way(3, listOf(3, 8, 9), listOf(p(0.0, 0.0), p(0.0, 100.0), p(0.0, 200.0)), OsmTags(name = "Stub", highway = "residential")),
      way(
        4,
        listOf(20, 21, 22),
        listOf(p(-100.0, -200.0), p(50.0, -200.0), p(200.0, -200.0)),
        OsmTags(name = "Br", highway = "residential", bridge = "yes"),
      ),
    )

  private fun analyze(g: RoadGraph) = runBlocking { AreaExitsAnalyzer.analyze(g, center, radius) }

  @Test
  fun exitsAreDeduped_andMainRoadFound() {
    val a = analyze(scene())
    assertEquals(listOf<String?>("Main"), a.mainRoads.map { it.tags.name })
    assertEquals(RoadAxis.N_S, a.mainRoads[0].axis)
    val keys = a.exits.map { it.tags.name to it.direction }.toSet()
    assertEquals(setOf("Main" to Compass8.NE, "Main" to Compass8.SE, "Side" to Compass8.W, "Side" to Compass8.E), keys)
    assertEquals("Main", a.exits.first { it.tags.name == "Side" && it.direction == Compass8.E }.leadsTo?.tags?.name)
  }

  @Test
  fun onewayInboundStreetHasNoOutwardExit() {
    val a = analyze(scene(sideOneway = "yes"))
    val keys = a.exits.map { it.tags.name to it.direction }.toSet()
    assertFalse(keys.contains("Side" to Compass8.W))
    assertTrue(keys.contains("Side" to Compass8.E))
  }

  @Test
  fun spotsAvoidJunctionsAndBridges() {
    val a = analyze(scene())
    assertTrue(a.candidates.isNotEmpty())
    val junctions = listOf(p(0.0, 0.0), p(250.0, 0.0))
    for (c in a.candidates) {
      for (j in junctions) assertTrue(GeoMath.haversineMeters(c.point, j) >= 19.0)
      // Bridge Br (y=-200 m, x=-100..200) shares no nodes and must never host a spot.
      for (x in -100..200 step 5) assertTrue(GeoMath.haversineMeters(c.point, p(x.toDouble(), -200.0)) > 10.0)
    }
  }

  @Test
  fun rankingPrefersShorterDrive_andSpotsAreSpaced() {
    val a = analyze(scene())
    val spots = a.topSpots(null)
    assertTrue(spots.isNotEmpty() && spots.size <= 3)
    assertEquals(spots.map { it.scoreMeters }.sorted(), spots.map { it.scoreMeters })
    for (i in spots.indices) for (j in i + 1 until spots.size) {
      assertTrue(GeoMath.haversineMeters(spots[i].point, spots[j].point) >= AreaAnalysis.MIN_SPOT_SPACING_M)
    }
    // Brute force: no candidate beats the winner's mean drive distance.
    val best =
      a.candidates.mapNotNull { c ->
        val d = c.driveToExit.filter { it.isFinite() }
        if (d.isEmpty()) null else d.average()
      }.min()
    assertEquals(best, spots[0].scoreMeters, 1e-6)
  }

  @Test
  fun selectedExitReRanksSpots() {
    val a = analyze(scene())
    val west = a.exits.first { it.tags.name == "Side" && it.direction == Compass8.W }
    val east = a.exits.first { it.tags.name == "Side" && it.direction == Compass8.E }
    val toWest = a.topSpots(west.id)
    val toEast = a.topSpots(east.id)
    assertTrue(toWest[0].point.lon < toEast[0].point.lon)
    assertTrue(toWest.all { it.exit.id == west.id })
    // The winner for an exit is the candidate with the shortest drive to it.
    val idx = a.exits.indexOf(west)
    assertEquals(a.candidates.minOf { it.driveToExit[idx] }, toWest[0].driveMeters, 1e-6)
  }

  private fun square(h: Double) = PolygonArea(listOf(listOf(p(-h, -h), p(h, -h), p(h, h), p(-h, h))))

  private fun analyzeIn(g: RoadGraph, shape: AreaShape) = runBlocking { AreaExitsAnalyzer.analyze(g, shape) }

  @Test
  fun polygonExitsAreBoundaryCrossingsOnly() {
    val a = analyzeIn(scene(), square(300.0))
    val keys = a.exits.map { it.tags.name to it.direction }.toSet()
    assertEquals(setOf("Side" to Compass8.W, "Main" to Compass8.NE, "Main" to Compass8.SE), keys)
  }

  @Test
  fun bridgeIsAnExitButNeverASpot() {
    val g =
      graph(
        way(1, listOf(60, 41), listOf(p(-500.0, -100.0), p(100.0, -100.0)), OsmTags(name = "Inner", highway = "residential")),
        way(
          2,
          listOf(41, 42, 43),
          listOf(p(100.0, -100.0), p(100.0, -250.0), p(100.0, -500.0)),
          OsmTags(name = "Br", highway = "residential", bridge = "yes"),
        ),
      )
    val a = analyzeIn(g, square(300.0))
    assertTrue(a.exits.any { it.tags.name == "Br" })
    assertTrue(a.candidates.isNotEmpty())
    for (c in a.candidates) for (y in -250..-130 step 5) assertTrue(GeoMath.haversineMeters(c.point, p(100.0, y.toDouble())) > 10.0)
  }

  @Test
  fun deadEndStreetHostsNoSpotAndIsFlagged() {
    val a = analyze(scene())
    // Stub (x=0, y=0..200) ends inside the circle.
    for (c in a.candidates) for (y in 30..200 step 5) assertTrue(GeoMath.haversineMeters(c.point, p(0.0, y.toDouble())) > 10.0)
    assertTrue(a.deadEnds.flatten().any { GeoMath.haversineMeters(it, p(0.0, 150.0)) < 60.0 })
  }

  /** [scene] plus a southern street from the Side/Stub junction, so the west part stays connected to the outside without Main. */
  private fun sceneWithLoop(): RoadGraph =
    scene().let { it.copy(ways = it.ways + (5L to way(5, listOf(3, 30), listOf(p(0.0, 0.0), p(0.0, -400.0)), OsmTags(name = "Loop", highway = "residential")))) }

  @Test
  fun gateCutsRouteAndSpotsBehindItCannotReachOutside() {
    val open = analyze(sceneWithLoop())
    val gated = sceneWithLoop().let { it.copy(nodes = it.nodes + (4L to OsmNode(4L, p(150.0, 0.0), OsmTags(barrier = "gate")))) }
    val g = analyze(gated)
    val mainIdx = open.exits.indexOfFirst { it.tags.name == "Main" }
    assertTrue(open.candidates.any { it.point.lon < p(100.0, 0.0).lon && it.driveToExit[mainIdx].isFinite() })
    val gMain = g.exits.indexOfFirst { it.tags.name == "Main" }
    val west = g.candidates.filter { it.point.lon < p(140.0, 0.0).lon }
    assertTrue(west.isNotEmpty())
    for (c in west) assertFalse(c.driveToExit[gMain].isFinite())
    // An open gate (access=yes) does not block.
    val openGate = sceneWithLoop().let { it.copy(nodes = it.nodes + (4L to OsmNode(4L, p(150.0, 0.0), OsmTags(barrier = "gate", access = "yes")))) }
    val og = analyze(openGate)
    val ogMain = og.exits.indexOfFirst { it.tags.name == "Main" }
    assertTrue(og.candidates.any { it.point.lon < p(100.0, 0.0).lon && it.driveToExit[ogMain].isFinite() })
  }

  @Test
  fun parkingHeadingFacesTheWayToTheExit() {
    val a = analyze(scene())
    val west = a.exits.first { it.tags.name == "Side" && it.direction == Compass8.W }
    val east = a.exits.first { it.tags.name == "Side" && it.direction == Compass8.E }
    assertEquals(270.0, a.topSpots(west.id)[0].headingDeg, 1.0)
    assertEquals(90.0, a.topSpots(east.id)[0].headingDeg, 1.0)
    // One-way eastbound street: the only legal way to face is east.
    val oneWay = analyze(scene(sideOneway = "yes")).candidates.filter { kotlin.math.abs(it.point.lat - 30.0) < 1e-6 }
    assertTrue(oneWay.isNotEmpty())
    for (c in oneWay) assertEquals(90.0, c.headingTo(0), 1.0)
  }

  /** Divided primary road (N northbound x=0, S southbound x=20) with a side street joining N; no crossover inside the circle. */
  private fun divided(): RoadGraph =
    graph(
      way(1, listOf(101, 102, 103, 104), listOf(p(0.0, -400.0), p(0.0, 0.0), p(0.0, 100.0), p(0.0, 400.0)), OsmTags(name = "N", highway = "primary", oneway = "yes")),
      way(2, listOf(111, 112, 113, 114), listOf(p(20.0, 400.0), p(20.0, 100.0), p(20.0, 0.0), p(20.0, -400.0)), OsmTags(name = "S", highway = "primary", oneway = "yes")),
      way(3, listOf(121, 103), listOf(p(-400.0, 100.0), p(0.0, 100.0)), OsmTags(name = "Side", highway = "residential")),
    )

  @Test
  fun uTurnIsFlaggedOnlyForExitOnTheOppositeCarriageway() {
    val a = analyze(divided())
    val s = a.exits.first { it.tags.name == "S" }
    assertTrue(s.needsUTurn)
    assertTrue(GeoMath.haversineMeters(s.uTurnPoint!!, p(0.0, 400.0)) < 10.0)
    for (e in a.exits.filter { it.tags.name != "S" }) {
      assertFalse(e.needsUTurn)
      assertTrue(e.uTurnPoint == null)
    }
  }
}
