package com.example

import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.LadderOrder
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.AheadTilePrefetchPlanner
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.domain.GeoMath
import com.example.domain.PassByStreetDetector
import com.example.domain.StreetLabelPlanner
import com.example.ui.components.RoadLadderBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FixPass4Test {
  private val origin = GeoPoint(30.0, 31.0)

  private fun feature(index: Int, dist: Double, name: String, side: RelativeDirection = RelativeDirection.RIGHT): RoadFeature {
    val anchor = GeoMath.offsetPoint(origin, 0.0, dist.coerceAtLeast(0.0))
    return RoadFeature(
      index = index,
      type = FeatureType.T_JUNCTION,
      distanceMeters = dist,
      anchor = anchor,
      anchorNodeId = 1000L + index,
      incomingLocalPoints = emptyList(),
      incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(),
      outgoingMainWorldPoints = emptyList(),
      branches =
        listOf(
          RoadBranch(
            badgeId = "${index}B",
            wayId = 500L + index,
            name = BilingualName(arabic = null, english = name, ref = null),
            leadsTo = null,
            distanceMeters = dist,
            status = BranchStatus.OPEN,
            relativeDirection = side,
            bearingDeltaDeg = if (side == RelativeDirection.LEFT) -90.0 else 90.0,
            worldPoints = emptyList(),
            localPoints = emptyList(),
            osmTags = OsmTags(highway = "residential"),
          ),
        ),
      osmTags = OsmTags(highway = "primary"),
    )
  }

  // F: entries at [-30, 0, 4, 55, 120] -> first row 55 m, ascending, no "0 m" stack
  @Test
  fun ladder_dropsPassedAndTinyRows_firstRowIsNearestUpcoming() {
    val dists = listOf(-30.0, 0.0, 4.0, 55.0, 120.0)
    val feats = dists.mapIndexed { i, d -> feature(i + 1, d, "St ${i + 1}") }
    val res =
      RoadLadderBuilder.buildLadder(
        features = feats,
        timelineEntries = emptyList(),
        selectedFeatureIndex = 1,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
      )
    val rowDists = res.rows.filterNot { it.isLoadingContinues }.map { it.distanceMeters }
    assertEquals(55.0, rowDists.first(), 0.01)
    assertEquals(listOf(55.0, 120.0), rowDists)
    assertEquals(rowDists.sorted(), rowDists)
    assertEquals(1, res.droppedPassed)
    assertEquals(2, res.sideMarks.size)
    assertTrue("Nearest row must be selected", res.rows.first().isSelected)
    assertFalse("No 0 m rows", rowDists.any { it < RoadLadderBuilder.SIDE_MARK_MAX_METERS })
    assertTrue(RoadLadderBuilder.healthLine(res).startsWith("Ladder: first=St 4 @55, rows=2, dropped(passed)=1, sideMarks=2"))
  }

  // F: slow road alongside (start behind, end ahead) = ONE row positioned by END distance
  @Test
  fun ladder_slowRoadAlongside_oneRowAtEndDistance() {
    fun slow(start: Double, end: Double, wayId: Long) =
      AheadTimelineEntry(
        featureIndex = null,
        type = FeatureType.FRONTAGE_ROAD,
        distanceMeters = start,
        title = BilingualName(null, "Service Rd", null),
        branchSummary = null,
        status = BranchStatus.OPEN,
        anchor = origin,
        primaryWayId = wayId,
        isPassByStreet = true,
        passBySide = RelativeDirection.RIGHT,
        isSlowRoadStretch = true,
        slowRoadEndDistMeters = end,
      )
    val res =
      RoadLadderBuilder.buildLadder(
        features = listOf(feature(1, 300.0, "Far St")),
        timelineEntries = listOf(slow(-40.0, 180.0, 77L), slow(-10.0, 200.0, 78L)),
        selectedFeatureIndex = 1,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
      )
    val slowRows = res.rows.filter { it.isSlowRoadStretch }
    assertEquals(1, slowRows.size)
    assertEquals(180.0, slowRows.first().distanceMeters, 0.01)
    assertEquals(180.0, res.rows.first().distanceMeters, 0.01)
    assertEquals(0, res.droppedPassed)
  }

  // F: passing a street removes it and the next becomes first
  @Test
  fun ladder_passingStreet_nextBecomesFirst() {
    val before = RoadLadderBuilder.buildLadder(listOf(feature(1, 20.0, "A"), feature(2, 90.0, "B")), emptyList(), 1, LadderOrder.NEAREST_AT_TOP)
    assertEquals(20.0, before.rows.first().distanceMeters, 0.01)
    val after = RoadLadderBuilder.buildLadder(listOf(feature(1, -3.0, "A"), feature(2, 67.0, "B")), emptyList(), 1, LadderOrder.NEAREST_AT_TOP)
    assertEquals(67.0, after.rows.first().distanceMeters, 0.01)
    assertEquals(1, after.rows.size)
  }

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun buildGraph(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    val wayMap = HashMap<Long, OsmWay>()
    for (w in ways) {
      wayMap[w.id] = w
      w.nodeIds.forEachIndexed { idx, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[idx]))
        val list = nodeToWays.getOrPut(nid) { mutableListOf() }
        if (w.id !in list) list += w.id
      }
    }
    return RoadGraph(
      nodes = nodes,
      ways = wayMap,
      nodeToWays = nodeToWays,
      fetchedAtMs = 1_000L,
      fromCache = false,
    )
  }

  // H-a: two perpendicular "Street X" 300 m apart -> two rows; 50 m apart but not same way/collinear -> still two
  @Test
  fun sameNameCrossStreets_notOverMerged() {
    val main =
      OsmWay(
        id = 1L,
        nodeIds = listOf(1L, 2L),
        points = listOf(pt(0.0, 0.0), pt(0.0, 1500.0)),
        tags = OsmTags(highway = "primary", nameEn = "Main Rd"),
      )
    fun cross(id: Long, north: Double) =
      OsmWay(
        id = id,
        nodeIds = listOf(id * 10, id * 10 + 1),
        points = listOf(pt(20.0, north), pt(140.0, north)),
        tags = OsmTags(highway = "residential", nameEn = "Street X"),
      )
    val graph = buildGraph(listOf(main, cross(3L, 300.0), cross(4L, 600.0), cross(5L, 650.0)))
    val matched =
      RoadCandidate(
        way = main,
        name = BilingualName(null, "Main Rd", null),
        confidence = 0.95,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(0.0, 10.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val res =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 15.0,
        configuredHorizonMeters = 1500.0,
      )
    val streetX = res.timelineEntries.filter { it.isPassByStreet && it.title.english == "Street X" }
    assertEquals("Each physical Street X must be kept (${streetX.map { it.distanceMeters.toInt() }})", 3, streetX.size)
    val rows = RoadLadderBuilder.buildLadder(res.features, res.timelineEntries, 1, LadderOrder.NEAREST_AT_TOP).rows
    val xRows = rows.count { r -> (r.leftBranches + r.rightBranches).any { it.name.english == "Street X" } }
    assertEquals(3, xRows)
    assertEquals(0, res.analysisHealth.mergedPairs)
  }

  @Test
  fun collinearSegmentsOfSameStreet_areMerged() {
    val a = OsmWay(10L, listOf(100L, 101L), listOf(pt(20.0, 300.0), pt(80.0, 300.0)), OsmTags(highway = "residential", nameEn = "Y"))
    val b = OsmWay(11L, listOf(102L, 103L), listOf(pt(85.0, 305.0), pt(160.0, 305.0)), OsmTags(highway = "residential", nameEn = "Y"))
    val far = OsmWay(12L, listOf(104L, 105L), listOf(pt(20.0, 400.0), pt(160.0, 400.0)), OsmTags(highway = "residential", nameEn = "Y"))
    assertTrue(PassByStreetDetector.areCollinearSameDirection(a, b, 25.0))
    assertFalse(PassByStreetDetector.areCollinearSameDirection(a, far, 25.0))
  }

  // H-c: prefetch planner returns border tile + tiles ahead along the last bearing
  @Test
  fun prefetchPlanner_plansTilesAhead() {
    val corridor = listOf(pt(0.0, 0.0), pt(0.0, 800.0))
    val keys = AheadTilePrefetchPlanner.keysAhead(corridor, loadedMeters = 800.0, requiredMeters = 3000.0)
    assertTrue(keys.isNotEmpty())
    assertEquals(AheadTilePrefetchPlanner.tileKey(pt(0.0, 800.0)), keys.first())
    assertTrue(keys.all { it.startsWith("14_") })
    assertTrue(AheadTilePrefetchPlanner.keysAhead(corridor, 3000.0, 3000.0).isEmpty())
  }

  // D (rev 2): collision -> previously shown / nearest wins, farther slides outward or is left out; no stacking
  @Test
  fun labelPlacer_noStacking_sidesRespected() {
    fun cand(id: String, y: Float, dist: Double, side: RelativeDirection = RelativeDirection.LEFT) =
      StreetLabelPlanner.ScreenCandidate(
        id = id, anchorX = 500f, anchorY = y, side = side,
        width = 200f, height = 60f, distanceMeters = dist, gapPx = 20f,
      )
    val res = StreetLabelPlanner.place(listOf(cand("a", 800f, 50.0), cand("b", 810f, 60.0), cand("c", 805f, 70.0), cand("r", 800f, 55.0, RelativeDirection.RIGHT)))
    val a = res.placements.first { it.id == "a" }
    assertEquals(0f, a.shiftedPx, 0.01f)
    assertTrue("Left label sits left of the anchor", a.left + a.width <= 500f)
    val r = res.placements.first { it.id == "r" }
    assertTrue("Right label sits right of the anchor", r.left >= 500f)
    assertTrue(res.hidden >= 1)
    // No two drawn signs overlap
    val ps = res.placements
    for (i in ps.indices) for (j in i + 1 until ps.size) {
      val p = ps[i]
      val q = ps[j]
      val overlap = p.left < q.left + q.width && q.left < p.left + p.width && p.top < q.top + q.height && q.top < p.top + p.height
      assertFalse("${p.id} overlaps ${q.id}", overlap)
    }
    assertTrue(ps.all { it.shiftedPx <= StreetLabelPlanner.MAX_LATERAL_SHIFT_PX })
  }

  // D (rev 2): a sign shown last frame keeps its slot even if a nearer new sign would collide
  @Test
  fun labelPlacer_previousLabelsKeepTheirSlot() {
    val old = StreetLabelPlanner.ScreenCandidate("old", 500f, 800f, RelativeDirection.LEFT, 200f, 60f, 120.0, 20f)
    val new = StreetLabelPlanner.ScreenCandidate("new", 500f, 805f, RelativeDirection.LEFT, 200f, 60f, 40.0, 20f)
    val res = StreetLabelPlanner.place(listOf(new, old), previousShift = mapOf("old" to 20f))
    val o = res.placements.first { it.id == "old" }
    assertEquals(20f, o.shiftedPx, 0.01f)
  }

  @Test
  fun labelPlanner_collect_onlyNearUpcoming_noMainRoad_onePerStreet() {
    val passed = feature(1, -30.0, "Passed St")
    val tooClose = feature(2, 4.0, "Too Close St")
    val ahead = feature(3, 200.0, "Ahead St")
    val far = feature(5, 900.0, "Far St")
    val main = ahead.copy(index = 4, anchorNodeId = 9999L, branches = ahead.branches.map { it.copy(wayId = 42L, isMainContinuation = true, name = BilingualName(null, "Main Rd", null)) })
    // Same street crossing on both sides of one junction -> one centered sign
    val cross = feature(6, 320.0, "Cross St", RelativeDirection.LEFT)
    val crossBoth = cross.copy(branches = cross.branches + cross.branches.map { it.copy(wayId = it.wayId + 1000L, relativeDirection = RelativeDirection.RIGHT) })
    val specs = StreetLabelPlanner.collect(listOf(passed, tooClose, ahead, main, far, crossBoth), emptyList())
    assertEquals(listOf(200.0, 320.0), specs.map { it.distanceMeters })
    assertFalse(specs.any { it.name?.english == "Main Rd" })
    assertEquals(RelativeDirection.AHEAD, specs.first { it.name?.english == "Cross St" }.side)
  }

  @Test
  fun labelPlanner_capsLabelCount() {
    val feats = (1..12).map { i -> feature(i, 20.0 + i * 40.0, "St $i") }
    val specs = StreetLabelPlanner.collect(feats, emptyList())
    assertEquals(StreetLabelPlanner.MAX_LABELS, specs.size)
    assertEquals(60.0, specs.first().distanceMeters, 0.01)
  }

  @Test
  fun mapLabelName_picksLanguage_stripsBidi_andHidesUnnamed() {
    val dokki = BilingualName(arabic = "\u2066شارع الدقي\u2069", english = "Al Dokki Street", ref = null)
    assertEquals("شارع الدقي", StreetLabelPlanner.mapLabelName(dokki, com.example.data.model.NameOrder.ARABIC_FIRST))
    assertEquals("Al Dokki Street", StreetLabelPlanner.mapLabelName(dokki, com.example.data.model.NameOrder.ENGLISH_FIRST))
    val unnamed = BilingualName(arabic = "شارع بلا اسم", english = "Unnamed street", ref = null)
    assertEquals(null, StreetLabelPlanner.mapLabelName(unnamed, com.example.data.model.NameOrder.ENGLISH_FIRST))
    val refOnly = BilingualName(arabic = null, english = null, ref = "R1")
    assertEquals("R1", StreetLabelPlanner.mapLabelName(refOnly, com.example.data.model.NameOrder.AUTO))
  }

  @Test
  fun mapLabelName_arabicFirstFallsBackToLocalNameThenEnglish() {
    val chuo = BilingualName(arabic = null, english = "Chuo-dori", ref = null, localPrimary = "中央通り")
    assertEquals("中央通り", StreetLabelPlanner.mapLabelName(chuo, com.example.data.model.NameOrder.ARABIC_FIRST))
    assertEquals("Chuo-dori", StreetLabelPlanner.mapLabelName(chuo, com.example.data.model.NameOrder.ENGLISH_FIRST))
    val enOnly = BilingualName(arabic = null, english = "Main Street", ref = null)
    assertEquals("Main Street", StreetLabelPlanner.mapLabelName(enOnly, com.example.data.model.NameOrder.ARABIC_FIRST))
  }

  @Test
  fun mapLabelName_slowRoadPlaceholderIsUnnamed() {
    val slow = BilingualName(arabic = "طريق بطيء", english = "Slow road", ref = null)
    assertEquals(null, StreetLabelPlanner.mapLabelName(slow, com.example.data.model.NameOrder.ENGLISH_FIRST))
  }

  @Test
  fun ladder_slowRoadAtItsEnd_isDropped() {
    val origin = GeoPoint(30.0, 31.0)
    val done =
      AheadTimelineEntry(
        featureIndex = null,
        type = FeatureType.FRONTAGE_ROAD,
        distanceMeters = -60.0,
        title = BilingualName(null, "Service Rd", null),
        branchSummary = null,
        status = BranchStatus.OPEN,
        anchor = origin,
        primaryWayId = 90L,
        isPassByStreet = true,
        passBySide = RelativeDirection.RIGHT,
        isSlowRoadStretch = true,
        slowRoadEndDistMeters = 0.0,
      )
    val res = RoadLadderBuilder.buildLadder(emptyList(), listOf(done), 1, LadderOrder.NEAREST_AT_TOP)
    assertTrue(res.rows.none { it.isSlowRoadStretch })
  }

  @Test
  fun squareOrRoundabout_detectedByJunctionOrName() {
    assertTrue(AheadGraphAnalyzer.isSquareOrRoundabout(OsmTags(highway = "primary", nameEn = "Al Mesaha Square")))
    assertTrue(AheadGraphAnalyzer.isSquareOrRoundabout(OsmTags(highway = "primary", nameAr = "ميدان المساحة")))
    assertTrue(AheadGraphAnalyzer.isSquareOrRoundabout(OsmTags(highway = "primary", junction = "roundabout")))
    assertFalse(AheadGraphAnalyzer.isSquareOrRoundabout(OsmTags(highway = "primary", nameEn = "Al Dokki Street")))
  }
}
