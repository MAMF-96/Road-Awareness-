package com.example

import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.LadderOrder
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.GeoMath
import com.example.ui.components.RoadLadderBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Device video: driving on "ميدان المساحة · Al Mesaha Square", the square's other ways showed as its own side streets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SquareRingSelfBranchTest {
  private val origin = GeoPoint(30.0, 31.0)
  private val squareEn = "Al Mesaha Square"
  private val squareTags = OsmTags(highway = "primary", nameAr = "ميدان المساحة", nameEn = squareEn, oneway = "yes")

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun way(id: Long, nodes: List<Pair<Long, GeoPoint>>, tags: OsmTags) =
    OsmWay(id = id, nodeIds = nodes.map { it.first }, points = nodes.map { it.second }, tags = tags)

  private fun buildGraph(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    for (w in ways) {
      w.nodeIds.forEachIndexed { idx, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[idx]))
        val list = nodeToWays.getOrPut(nid) { mutableListOf() }
        if (w.id !in list) list += w.id
      }
    }
    return RoadGraph(nodes = nodes, ways = ways.associateBy { it.id }, nodeToWays = nodeToWays, fetchedAtMs = 1_000L, fromCache = false)
  }

  private fun BilingualName.isSquare() = english == squareEn || arabic == "ميدان المساحة"

  @Test
  fun squareYouAreOn_isNeverItsOwnSideStreet_butFarSameNameStreetIsKept() {
    val a = 1L to pt(0.0, 0.0)
    val b = 2L to pt(80.0, 0.0)
    val c = 3L to pt(80.0, 40.0)
    val d = 4L to pt(0.0, 40.0)
    val s = 5L to pt(80.0, -40.0)
    val b2 = 6L to pt(95.0, 0.0)
    val e = 7L to pt(160.0, 0.0)
    val x = 8L to pt(700.0, 0.0)
    val f = 9L to pt(1000.0, 0.0)
    val farEnd = 10L to pt(700.0, 120.0)

    val s1 = way(1L, listOf(a, b), squareTags) // matched: south side of the square, eastbound
    val ring =
      listOf(
        way(2L, listOf(b, c), squareTags), // leaves left at B (was "L1 Al Mesaha Square")
        way(3L, listOf(c, d), squareTags), // parallel 40 m left (was "Via slow lane")
        way(4L, listOf(d, a), squareTags),
        way(5L, listOf(s, b), squareTags), // oneway into B (was "No entry")
      )
    val connector = way(6L, listOf(b, b2), OsmTags(highway = "primary")) // unnamed piece inside the square
    val s6 = way(7L, listOf(b2, e), squareTags) // back on the square: not "continues as Al Mesaha Square"
    val exit = way(8L, listOf(e, x, f), OsmTags(highway = "primary", nameEn = "Exit St"))
    val farSameName = way(9L, listOf(x, farEnd), OsmTags(highway = "residential", nameEn = squareEn))

    val graph = buildGraph(listOf(s1) + ring + listOf(connector, s6, exit, farSameName))
    val matched =
      RoadCandidate(
        way = s1,
        name = BilingualName("ميدان المساحة", squareEn, null),
        confidence = 0.95,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(10.0, 0.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val res =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 10.0,
        configuredHorizonMeters = 1500.0,
      )

    val nearSquareBranches = res.features.filter { it.distanceMeters < 300.0 }.flatMap { it.branches }.filter { it.name.isSquare() }
    assertTrue("Square ways near the user listed as branches: ${nearSquareBranches.map { it.wayId }}", nearSquareBranches.isEmpty())
    val nearSquarePassBy = res.timelineEntries.filter { it.isPassByStreet && it.distanceMeters < 300.0 && it.title.isSquare() }
    assertTrue("Square ways near the user listed as pass-by: ${nearSquarePassBy.map { it.primaryWayId }}", nearSquarePassBy.isEmpty())
    assertFalse(
      "Continues as the square you are on",
      res.features.any { it.continuesAsName?.isSquare() == true } || res.timelineEntries.any { it.continuesAsName?.isSquare() == true },
    )

    val rows = RoadLadderBuilder.buildLadder(res.features, res.timelineEntries, 1, LadderOrder.NEAREST_AT_TOP).rows
    val nearRows =
      rows.filter { r ->
        r.distanceMeters < 300.0 &&
          (r.centerName?.isSquare() == true || (r.leftBranches + r.rightBranches + listOfNotNull(r.aheadBranch)).any { it.name.isSquare() })
      }
    assertTrue("Ladder rows naming the square near the user: ${nearRows.map { it.id }}", nearRows.isEmpty())

    // A different street that happens to share the name, 700 m on along Exit St, is still a side street.
    val farKept =
      res.features.any { feat -> feat.distanceMeters > 500.0 && feat.branches.any { it.wayId == 9L } } ||
        res.timelineEntries.any { it.distanceMeters > 500.0 && it.primaryWayId == 9L }
    assertTrue("Far same-name street must stay", farKept)
  }
}
