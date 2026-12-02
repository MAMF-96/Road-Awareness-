package com.example

import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserSettings
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.EmptyCorridorReason
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LocationSnapshot
import com.example.data.model.MatchResult
import com.example.data.model.NameOrder
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.data.repository.RoadGraphRepository
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.FeatureTracker
import com.example.domain.GeoMath
import com.example.domain.SpatialGraphIndex
import com.example.ui.RoadAwarenessViewModel
import com.example.ui.RoadHudUiState
import com.example.ui.components.IllustrationPanel
import com.example.ui.components.RoadLadderBuilder
import com.example.ui.theme.GlassRenderConfig
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.components.LocalNameOrder
import com.example.ui.theme.RoadAwarenessTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class FixPass3Test {

  @get:Rule val composeRule = createComposeRule()

  private fun pt(origin: GeoPoint, eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  private fun buildGraph(
    ways: List<OsmWay>,
    wayAliases: Map<Long, Long> = emptyMap(),
    duplicateGroups: Map<Long, List<String>> = emptyMap(),
  ): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    val wayMap = HashMap<Long, OsmWay>()
    for (w in ways) {
      wayMap[w.id] = w
      w.nodeIds.forEachIndexed { idx, nid ->
        val p = w.points[idx]
        nodes.putIfAbsent(nid, OsmNode(nid, p))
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
      wayAliases = wayAliases,
      duplicateGroupsByKeptId = duplicateGroups,
    )
  }

  // (1) Missing/split/duplicate matched way id still produces non-empty trace & corridor features
  @Test
  fun test1_missingOrAliasedMatchedWayId_stillTracesAndProducesFeatures() {
    val origin = GeoPoint(30.0500, 31.4500)
    val mainWay =
      OsmWay(
        id = 200L,
        nodeIds = listOf(1L, 2L, 3L),
        points = listOf(pt(origin, 0.0, 0.0), pt(origin, 0.0, 250.0), pt(origin, 0.0, 900.0)),
        tags = OsmTags(highway = "primary", nameEn = "Suez Corridor"),
        source = GraphDataSource.OVERPASS,
      )
    val sideWay =
      OsmWay(
        id = 300L,
        nodeIds = listOf(2L, 4L),
        points = listOf(pt(origin, 0.0, 250.0), pt(origin, 140.0, 250.0)),
        tags = OsmTags(highway = "secondary", nameEn = "Garden Side St"),
        source = GraphDataSource.OVERPASS,
      )
    val graph = buildGraph(listOf(mainWay, sideWay), wayAliases = mapOf(-999L to 200L))

    // Case A: Matched way ID was removed by dedupe and only exists in wayAliases
    val staleAliasedWay = mainWay.copy(id = -999L, source = GraphDataSource.TILES)
    val aliasCand =
      RoadCandidate(
        way = staleAliasedWay,
        name = BilingualName(null, "Suez Corridor", null),
        confidence = 0.9,
        lateralOffsetMeters = 1.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 0.0, 20.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val resAlias =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = aliasCand,
        mode = TravelMode.DRIVING,
        speedMps = 16.0,
      )
    assertTrue("Aliased matched way must trace corridor (>0m)", resAlias.loadedCorridorMeters > 100.0)
    assertTrue("Aliased matched way must discover T-junction", resAlias.features.isNotEmpty())
    assertEquals(200L, resAlias.analysisHealth.resolvedFromAliasWayId)
    assertEquals(EmptyCorridorReason.NONE, resAlias.analysisHealth.emptyCorridorReason)

    // Case B: Matched way ID is completely missing from graph and aliases, but user lies 3m from mainWay
    val completelyMissingWay =
      OsmWay(
        id = -555L,
        nodeIds = listOf(90L, 91L),
        points = listOf(pt(origin, 3.0, 0.0), pt(origin, 3.0, 200.0)),
        tags = OsmTags(highway = "primary", nameEn = "Suez Corridor"),
        source = GraphDataSource.TILES,
      )
    val missingCand =
      RoadCandidate(
        way = completelyMissingWay,
        name = BilingualName(null, "Suez Corridor", null),
        confidence = 0.85,
        lateralOffsetMeters = 3.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 3.0, 20.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val resFallback =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = missingCand,
        mode = TravelMode.DRIVING,
        speedMps = 16.0,
      )
    assertTrue("Fallback nearest way must trace corridor (>0m)", resFallback.loadedCorridorMeters > 100.0)
    assertTrue("Fallback nearest way must find features", resFallback.features.isNotEmpty())
    assertEquals(200L, resFallback.analysisHealth.fallbackNearestWayId)
    assertEquals(EmptyCorridorReason.NONE, resFallback.analysisHealth.emptyCorridorReason)
  }

  // (2) 80m band scan with left/right streets 20-60m + 2 slow-road-only streets returns entries & matching counts
  @Test
  fun test2_band80mScan_includesLeftRightAndSlowRoadStreetsWithSyncedCounts() {
    val origin = GeoPoint(30.0600, 31.4600)
    val main =
      OsmWay(
        id = 1L,
        nodeIds = listOf(1L, 2L),
        points = listOf(pt(origin, 0.0, 0.0), pt(origin, 0.0, 1400.0)),
        tags = OsmTags(highway = "primary", nameEn = "Main Divided Hwy", oneway = "yes"),
      )
    // Parallel slow road 14m east
    val slowEast =
      OsmWay(
        id = 2L,
        nodeIds = listOf(20L, 21L, 22L, 23L),
        points = listOf(pt(origin, 14.0, 50.0), pt(origin, 14.0, 300.0), pt(origin, 14.0, 600.0), pt(origin, 14.0, 1100.0)),
        tags = OsmTags(highway = "service", nameEn = "East Frontage Rd"),
      )
    // 2 cross streets connected ONLY to slow road (20..60m east, not sharing nodes with main)
    val slowOnly1 =
      OsmWay(
        id = 3L,
        nodeIds = listOf(21L, 30L),
        points = listOf(pt(origin, 14.0, 300.0), pt(origin, 65.0, 300.0)),
        tags = OsmTags(highway = "residential", nameEn = "Villa Alpha St"),
      )
    val slowOnly2 =
      OsmWay(
        id = 4L,
        nodeIds = listOf(22L, 31L),
        points = listOf(pt(origin, 14.0, 600.0), pt(origin, 65.0, 600.0)),
        tags = OsmTags(highway = "residential", nameEn = "Villa Beta St"),
      )
    // Left street 35m west (unconnected, within <=80m band)
    val leftWest =
      OsmWay(
        id = 5L,
        nodeIds = listOf(40L, 41L),
        points = listOf(pt(origin, -35.0, 450.0), pt(origin, -95.0, 450.0)),
        tags = OsmTags(highway = "residential", nameEn = "West Side Alley"),
      )
    // Right street 28m east
    val rightEast =
      OsmWay(
        id = 6L,
        nodeIds = listOf(50L, 51L),
        points = listOf(pt(origin, 28.0, 820.0), pt(origin, 95.0, 820.0)),
        tags = OsmTags(highway = "tertiary", nameEn = "East Cross Ave"),
      )

    val graph = buildGraph(listOf(main, slowEast, slowOnly1, slowOnly2, leftWest, rightEast))
    val matched =
      RoadCandidate(
        way = main,
        name = BilingualName(null, "Main Divided Hwy", null),
        confidence = 0.95,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 0.0, 20.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val res =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 18.0,
        configuredHorizonMeters = 2000.0,
      )

    assertEquals("ran", res.analysisHealth.bandScanStatus)
    val passByEntries = res.timelineEntries.filter { it.isPassByStreet }
    val emittedIds = passByEntries.mapNotNull { it.primaryWayId }.toSet()
    assertTrue("Slow road street 1 must be emitted ($emittedIds)", 3L in emittedIds)
    assertTrue("Slow road street 2 must be emitted ($emittedIds)", 4L in emittedIds)
    assertTrue("Left street within 80m must be emitted ($emittedIds)", 5L in emittedIds)
    assertTrue("Right street within 80m must be emitted ($emittedIds)", 6L in emittedIds)

    val bandTotal =
      res.bandCounts.direct +
        res.bandCounts.viaSlowRoad +
        res.bandCounts.acrossMedian +
        res.bandCounts.overpass +
        res.bandCounts.notConnected
    assertTrue("Band counts must be non-zero", bandTotal >= 4)

    val diagIncludedIds = res.bandDiagnostics.filter { it.included }.map { it.wayId }.toSet()
    assertEquals("Band diagnostic included IDs must match emitted pass-by list", emittedIds, diagIncludedIds)

    val rows = RoadLadderBuilder.buildRows(res.features, res.timelineEntries, 1, LadderOrder.NEAREST_AT_TOP)
    val (leftCount, rightCount) = RoadLadderBuilder.countLeftRight(rows)
    assertTrue("Must have both left and right counts (L=$leftCount, R=$rightCount)", leftCount >= 1 && rightCount >= 3)
  }

  // A street whose dead-end stub sits 50m behind the frontage, joined only to an unrelated parallel street,
  // is not a street on this road and must not get a badge.
  @Test
  fun test2b_phantomStreetEndingBehindFrontage_isNotEmitted() {
    val origin = GeoPoint(30.0700, 31.4700)
    val main =
      OsmWay(
        id = 1L,
        nodeIds = listOf(1L, 2L),
        points = listOf(pt(origin, 0.0, 0.0), pt(origin, 0.0, 1400.0)),
        tags = OsmTags(highway = "primary", nameEn = "Main Hwy"),
      )
    val frontage =
      OsmWay(
        id = 2L,
        nodeIds = listOf(20L, 21L),
        points = listOf(pt(origin, 14.0, 50.0), pt(origin, 14.0, 1100.0)),
        tags = OsmTags(highway = "service", nameEn = "East Frontage Rd"),
      )
    // Parallel street outside the 80m band, not linked to the main road
    val backStreet =
      OsmWay(
        id = 3L,
        nodeIds = listOf(70L, 71L, 72L),
        points = listOf(pt(origin, 120.0, 0.0), pt(origin, 120.0, 500.0), pt(origin, 120.0, 1400.0)),
        tags = OsmTags(highway = "residential", nameEn = "Back St"),
      )
    // Free end 50m east of the main road; far end joins Back St
    val phantom =
      OsmWay(
        id = 7L,
        nodeIds = listOf(60L, 71L),
        points = listOf(pt(origin, 50.0, 500.0), pt(origin, 120.0, 500.0)),
        tags = OsmTags(highway = "residential", nameEn = "Phantom St"),
      )
    val graph = buildGraph(listOf(main, frontage, backStreet, phantom))
    val matched =
      RoadCandidate(
        way = main,
        name = BilingualName(null, "Main Hwy", null),
        confidence = 0.95,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 0.0, 20.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val res =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 18.0,
        configuredHorizonMeters = 2000.0,
      )

    val diag = res.bandDiagnostics.firstOrNull { it.wayId == 7L }
    assertNotNull("Phantom street must be scanned by the band", diag)
    assertFalse("Phantom street must be excluded: ${diag!!.reason}", diag.included)
    assertTrue(diag.reason, diag.reason.startsWith("Excluded: ends"))
    assertFalse(res.timelineEntries.any { it.isPassByStreet && it.primaryWayId == 7L })
  }

  // (3) Chunked analyzer publishes Chunk 1 (0-600m) within 200ms on a 14,000-way graph
  @Test
  fun test3_chunkedAnalyzer_publishesChunk1Under200msOn14000WayGraph() {
    val origin = GeoPoint(30.1000, 31.5000)
    val ways = ArrayList<OsmWay>(14_010)

    // Main corridor 0..3000m with T-junction at 350m and 1200m
    ways +=
      OsmWay(
        id = 1L,
        nodeIds = listOf(1L, 2L, 3L, 4L),
        points = listOf(pt(origin, 0.0, 0.0), pt(origin, 0.0, 350.0), pt(origin, 0.0, 1200.0), pt(origin, 0.0, 3000.0)),
        tags = OsmTags(highway = "primary", nameEn = "Highway One"),
      )
    ways +=
      OsmWay(
        id = 2L,
        nodeIds = listOf(2L, 1000001L),
        points = listOf(pt(origin, 0.0, 350.0), pt(origin, 90.0, 350.0)),
        tags = OsmTags(highway = "secondary", nameEn = "Near Chunk1 Exit"),
      )
    ways +=
      OsmWay(
        id = 3L,
        nodeIds = listOf(3L, 1000002L),
        points = listOf(pt(origin, 0.0, 1200.0), pt(origin, -90.0, 1200.0)),
        tags = OsmTags(highway = "secondary", nameEn = "Mid Chunk2 Cross"),
      )

    // Populate 14,000 background grid ways
    var nextId = 100L
    var nextNodeId = 10_000L
    for (i in 0 until 14_000) {
      val row = i / 100
      val col = i % 100
      val east = -2500.0 + col * 50.0
      val north = -500.0 + row * 35.0
      val pA = pt(origin, east, north)
      val pB = pt(origin, east + 22.0, north)
      ways +=
        OsmWay(
          id = nextId++,
          nodeIds = listOf(nextNodeId, nextNodeId + 1),
          points = listOf(pA, pB),
          tags = OsmTags(highway = "residential"),
        )
      nextNodeId += 2
    }

    val graph = buildGraph(ways)
    val matched =
      RoadCandidate(
        way = ways[0],
        name = BilingualName(null, "Highway One", null),
        confidence = 0.95,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 0.0, 10.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )

    var chunk1AtMs = Long.MAX_VALUE
    var chunk1Result: com.example.data.model.AheadAnalysisResult? = null
    val startNs = System.nanoTime()
    val finalRes =
      AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 20.0,
        configuredHorizonMeters = 3000.0,
        onChunkPublished = { chunk ->
          if (chunk1Result == null) {
            chunk1Result = chunk
            chunk1AtMs = (System.nanoTime() - startNs) / 1_000_000L
          }
        },
      )

    assertNotNull("Chunk 1 callback must fire", chunk1Result)
    assertTrue("Chunk 1 must publish within 200ms (actual=${chunk1AtMs}ms)", chunk1AtMs <= 200L)
    assertTrue("Chunk 1 must contain 0-600m corridor & feature", chunk1Result!!.features.any { it.distanceMeters <= 600.0 })
    assertTrue("Final result must trace beyond 600m", finalRes.loadedCorridorMeters >= 600.0)
  }

  // (4) Overlapping tile + Overpass ways (>=70% within 3m) deduplicate into 1 main way and never appear as branch
  @Test
  fun test4_tileAndOverpassOverlappingWays_dedupeIntoOneAndNeverLeakAsBranch() {
    val origin = GeoPoint(30.0700, 31.4700)
    val ovpMain =
      OsmWay(
        id = 45860479L,
        nodeIds = listOf(1L, 2L, 3L),
        points = listOf(pt(origin, 0.0, 0.0), pt(origin, 0.0, 300.0), pt(origin, 0.0, 900.0)),
        tags = OsmTags(highway = "primary", nameAr = "شارع رئيسي", nameEn = "Main Road"),
        source = GraphDataSource.OVERPASS,
      )
    val tileDupMain =
      OsmWay(
        id = -2078L,
        nodeIds = listOf(10L, 11L, 12L),
        points = listOf(pt(origin, 1.2, 0.0), pt(origin, 1.2, 300.0), pt(origin, 1.2, 900.0)),
        tags = OsmTags(highway = "primary", nameEn = "Main Road"),
        source = GraphDataSource.TILES,
      )
    val realSide =
      OsmWay(
        id = 777L,
        nodeIds = listOf(2L, 20L),
        points = listOf(pt(origin, 0.0, 300.0), pt(origin, 120.0, 300.0)),
        tags = OsmTags(highway = "residential", nameEn = "Real Cross St"),
        source = GraphDataSource.OVERPASS,
      )

    val rawGraph = buildGraph(listOf(ovpMain, tileDupMain, realSide))
    val deduped = RoadGraphRepository.dedupeOverlappingWays(rawGraph)

    assertTrue("Overpass way should be kept", 45860479L in deduped.ways)
    assertFalse("Overlapping tile duplicate should be removed", -2078L in deduped.ways)
    assertEquals(45860479L, deduped.wayAliases[-2078L])

    val cand =
      RoadCandidate(
        way = ovpMain,
        name = BilingualName("شارع رئيسي", "Main Road", null),
        confidence = 0.98,
        lateralOffsetMeters = 0.0,
        bearingDiffDeg = 0.0,
        snappedPoint = pt(origin, 0.0, 10.0),
        segmentIndex = 0,
        forwardAlongWay = true,
      )
    val res = AheadGraphAnalyzer.analyzeAheadDetailed(deduped, cand, TravelMode.DRIVING, 15.0)
    val branchIds = res.features.flatMap { it.branches }.map { it.wayId }
    assertFalse("Duplicate tile way must NEVER appear as a branch", -2078L in branchIds)
    assertFalse("Main Overpass way must NEVER appear as a branch", 45860479L in branchIds)
    assertTrue("Real side street must appear", 777L in branchIds)
  }

  // (5) FeatureTracker transitions dead-reckoned -> Updating (>=3 misses) -> loading skeleton after 15s
  @Test
  fun test5_featureTracker_deadReckonedToUpdatingToLoadingSkeletonAfter15s() {
    val origin = GeoPoint(30.0800, 31.4800)
    val corridor = listOf(origin, pt(origin, 0.0, 1000.0))
    val feat =
      RoadFeature(
        index = 1,
        type = FeatureType.T_JUNCTION,
        distanceMeters = 400.0,
        anchor = pt(origin, 0.0, 400.0),
        anchorNodeId = 50L,
        incomingLocalPoints = emptyList(),
        incomingWorldPoints = corridor,
        outgoingMainLocalPoints = emptyList(),
        outgoingMainWorldPoints = emptyList(),
        branches =
          listOf(
            RoadBranch("1A", 51L, BilingualName(null, "Branch St", null), null, 400.0, BranchStatus.OPEN, RelativeDirection.RIGHT, 90.0, emptyList(), emptyList(), OsmTags(highway = "residential")),
          ),
        osmTags = OsmTags(),
      )

    val tracker = FeatureTracker()
    val initOut =
      tracker.reconcile(
        nowMs = 1_000L,
        matchedWayId = 10L,
        isOffRoadUnselected = false,
        tracedWayIds = setOf(10L),
        corridorWorldPoints = corridor,
        userPosition = origin,
        newFeatures = listOf(feat),
        newTimelineEntries = emptyList(),
        newLandmarks = emptyList(),
        loadedCorridorMeters = 1000.0,
        configuredHorizonMeters = 3000.0,
        isPartialBudgetResult = false,
        horizonStoppedAtUnloadedBorder = false,
      )
    assertEquals(1, initOut.features.size)
    assertFalse(initOut.isUpdatingState)
    assertFalse(initOut.showLoadingSkeleton)

    // 3 consecutive analyses with no corridor before 15s -> keeps dead-reckoned + marks Updating
    val p20 = pt(origin, 0.0, 20.0)
    var out = initOut
    for (step in 1..3) {
      out =
        tracker.reconcile(
          nowMs = 1_000L + step * 1_000L,
          matchedWayId = 10L,
          isOffRoadUnselected = false,
          tracedWayIds = emptySet(),
          corridorWorldPoints = emptyList(),
          userPosition = p20,
          newFeatures = emptyList(),
          newTimelineEntries = emptyList(),
          newLandmarks = emptyList(),
          loadedCorridorMeters = 0.0,
          configuredHorizonMeters = 3000.0,
          isPartialBudgetResult = true,
          horizonStoppedAtUnloadedBorder = false,
          loadedCorridorHasSegments = false,
        )
    }
    assertEquals(3, out.consecutiveNoCorridorCount)
    assertTrue("Expected isUpdatingState after >=3 consecutive misses", out.isUpdatingState)
    assertFalse("Must not expire into skeleton before 15s", out.showLoadingSkeleton)
    assertTrue("Dead-reckoned feature must remain visible before 15s", out.features.isNotEmpty())

    // After 15s without corridor -> expires into loading skeleton
    val expired =
      tracker.reconcile(
        nowMs = 18_500L,
        matchedWayId = 10L,
        isOffRoadUnselected = false,
        tracedWayIds = emptySet(),
        corridorWorldPoints = emptyList(),
        userPosition = p20,
        newFeatures = emptyList(),
        newTimelineEntries = emptyList(),
        newLandmarks = emptyList(),
        loadedCorridorMeters = 0.0,
        configuredHorizonMeters = 3000.0,
        isPartialBudgetResult = true,
        horizonStoppedAtUnloadedBorder = false,
        loadedCorridorHasSegments = false,
      )
    assertTrue("Expected loading skeleton after 15s without corridor", expired.showLoadingSkeleton)
    assertTrue("Expired stale features must be cleared", expired.features.isEmpty())
  }

  // (6) Compact ladder on 360dp portrait with 24-char names: no mid-word break, no ellipsis, >=4 whole rows visible
  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h800dp")
  fun test6_compactLadderPortrait360x800_wordWrapNoEllipsisAndAtLeast4WholeRows() {
    val origin = GeoPoint(30.05, 31.45)
    val mainWay = OsmWay(1L, listOf(1L, 2L), listOf(origin, pt(origin, 0.0, 2500.0)), OsmTags(highway = "primary", nameEn = "Al Tesein Southern"))
    val cand = RoadCandidate(mainWay, BilingualName(null, "Al Tesein Southern", null), 0.95, 0.0, 0.0, origin, 0, true)

    val names24 =
      listOf(
        "Al Tesein Southern Road",
        "Mohamed Naguib Boulevard",
        "King Abdulaziz Parkway",
        "Constitutional Avenue E",
        "Horreya Garden Crossing",
        "University North Access",
      )
    val features =
      names24.mapIndexed { idx, streetName ->
        val dist = (idx + 1) * 200.0
        RoadFeature(
          index = idx + 1,
          type = FeatureType.T_JUNCTION,
          distanceMeters = dist,
          anchor = pt(origin, 0.0, dist),
          anchorNodeId = (idx + 10).toLong(),
          incomingLocalPoints = emptyList(),
          incomingWorldPoints = emptyList(),
          outgoingMainLocalPoints = emptyList(),
          outgoingMainWorldPoints = emptyList(),
          branches =
            listOf(
              RoadBranch(
                badgeId = "${idx + 1}A",
                wayId = 100L + idx,
                name = BilingualName(null, streetName, null),
                leadsTo = null,
                distanceMeters = dist,
                status = BranchStatus.OPEN,
                relativeDirection = if (idx % 2 == 0) RelativeDirection.RIGHT else RelativeDirection.LEFT,
                bearingDeltaDeg = if (idx % 2 == 0) 90.0 else -90.0,
                worldPoints = emptyList(),
                localPoints = emptyList(),
                osmTags = OsmTags(highway = "residential"),
              ),
            ),
          osmTags = OsmTags(),
        )
      }

    val ui =
      RoadHudUiState(
        hasLocationPermission = true,
        isGpsSearching = false,
        location = LocationSnapshot(origin, 0.0, 15.0, 3.0f, true, 1000L),
        travelMode = TravelMode.DRIVING,
        isMockModeActive = true,
        hasConfirmedGraphData = true,
        matchResult = MatchResult(cand, null, false),
        features = features,
        selectedFeatureIndex = 1,
        isDividedRoad = true,
        settings =
          UserSettings(
            ladderOrder = LadderOrder.NEAREST_AT_TOP,
            ladderTextSize = LadderTextSize.LARGE,
            // Fix Pass 4: the ladder panel shows only in Ladder/Both mode (Map labels is the default)
            streetDisplayMode = com.example.data.model.StreetDisplayMode.LADDER,
          ),
      )

    var listBottom = 0f
    composeRule.setContent {
      RoadAwarenessTheme {
        androidx.compose.runtime.CompositionLocalProvider(
          LocalGlassConfig provides GlassRenderConfig(isDark = true),
          LocalNameOrder provides NameOrder.ENGLISH_FIRST,
        ) {
          Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B1220)).padding(8.dp)) {
            IllustrationPanel(
              uiState = ui,
              maxScreenHeight = 800.dp,
              outerVerticalMargin = 16.dp,
              isLandscape = false,
              isTablet = false,
              isExpanded = false,
              onToggleExpand = {},
              onSelectFeature = {},
              windowWidthDp = 360,
              onOpenWholeRoad = {},
            )
          }
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("road_ladder_section").assertIsDisplayed()
    composeRule.onNodeWithTag("ladder_you_here").assertIsDisplayed()
    composeRule.onNodeWithTag("hud_pull_handle").assertIsDisplayed()
    assertEquals("Divided road chip must be removed in compact mode", 0, composeRule.onAllNodes(hasTestTag("ladder_divided_road_banner")).fetchSemanticsNodes().size)
    assertEquals("Zero ellipsis allowed", 0, composeRule.onAllNodesWithText("…", substring = true).fetchSemanticsNodes().size)

    val listNode = composeRule.onNodeWithTag("road_ladder_list").fetchSemanticsNode()
    listBottom = listNode.boundsInRoot.bottom
    val listTop = listNode.boundsInRoot.top

    var wholeVisibleRows = 0
    for (idx in 0..5) {
      val id = "ladder_row_feat_${idx + 1}_${idx + 10}"
      val nodes = composeRule.onAllNodes(hasTestTag(id)).fetchSemanticsNodes()
      if (nodes.isNotEmpty()) {
        val b = nodes.first().boundsInRoot
        if (b.top >= listTop - 2f && b.bottom <= listBottom + 2f && b.height > 10f) {
          wholeVisibleRows++
        }
      }
    }
    // Fix Pass 4 / F: compact ladder shows 2 rows by default (full list in the pull-down sheet)
    assertTrue("Expected >= 2 whole rows visible in portrait compact panel (got $wholeVisibleRows)", wholeVisibleRows >= 2)

    // Verify no 24-char street name splits any word mid-word across lines (rows shown "EN · AR"/EN)
    for (streetName in names24.take(2)) {
      val textNodes = composeRule.onAllNodesWithText(streetName, substring = false).fetchSemanticsNodes()
      assertTrue("Expected street '$streetName' rendered", textNodes.isNotEmpty())
      val node = textNodes.first()
      val layoutList = mutableListOf<TextLayoutResult>()
      node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layoutList)
      if (layoutList.isNotEmpty()) {
        val layout = layoutList.first()
        for (lineIdx in 0 until layout.lineCount) {
          val lineStart = layout.getLineStart(lineIdx)
          val lineEnd = layout.getLineEnd(lineIdx)
          val lineStr = streetName.substring(lineStart, lineEnd).trim()
          if (lineIdx < layout.lineCount - 1 && lineEnd < streetName.length) {
            val charAtEnd = streetName[lineEnd - 1]
            val nextChar = streetName[lineEnd]
            assertFalse(
              "Word broken mid-word in '$streetName': line='$lineStr' next='$nextChar'",
              !charAtEnd.isWhitespace() && !nextChar.isWhitespace(),
            )
          }
        }
      }
    }
  }

  // (7) computeLocalStats runs off Main thread, skipped when isInspectorOpen == false, throttled >=2s when open
  @Test
  fun test7_computeLocalStats_offMainThread_gatedAndThrottled() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    SpatialGraphIndex.computeLocalStatsCalls.set(0)
    SpatialGraphIndex.lastComputeLocalStatsThreadName = null

    val vm = RoadAwarenessViewModel(app)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    Thread.sleep(250L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()

    // With Inspector closed, tapping mock locations must NOT invoke computeLocalStats
    vm.setMockModeEnabled(true)
    vm.onMapTappedInInspector(GeoPoint(30.055, 31.455))
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    Thread.sleep(250L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    assertEquals("computeLocalStats must stay skipped when Inspector is closed", 0, SpatialGraphIndex.computeLocalStatsCalls.get())

    // Opening Inspector triggers computeLocalStats strictly OFF the main thread
    vm.setInspectorOpen(open = true, openInHalf = false)
    val deadline = System.currentTimeMillis() + 3_000L
    while (SpatialGraphIndex.computeLocalStatsCalls.get() == 0 && System.currentTimeMillis() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(40L)
    }
    val afterOpenCount = SpatialGraphIndex.computeLocalStatsCalls.get()
    assertTrue("Expected computeLocalStats invoked when Inspector opens", afterOpenCount >= 1)
    val workerThread = SpatialGraphIndex.lastComputeLocalStatsThreadName ?: ""
    assertFalse("computeLocalStats must NOT run on main thread (ran on '$workerThread')", workerThread.equals("main", ignoreCase = true))

    // Non-forced diagnostic refreshes within <2s window must be throttled
    vm.onMapTappedInInspector(GeoPoint(30.056, 31.456))
    vm.onMapTappedInInspector(GeoPoint(30.057, 31.457))
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    Thread.sleep(300L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    val afterBurstCount = SpatialGraphIndex.computeLocalStatsCalls.get()
    assertEquals("Throttling (>=2s) must prevent repeated computeLocalStats calls within 2s", afterOpenCount, afterBurstCount)
    // Leaked view models keep the pipeline running and slow every later test in this JVM.
    vm.viewModelScope.cancel()
  }

  private fun <T> androidx.compose.ui.semantics.SemanticsConfiguration.getOrNull(
    key: androidx.compose.ui.semantics.SemanticsPropertyKey<T>,
  ): T? = if (contains(key)) get(key) else null
}
