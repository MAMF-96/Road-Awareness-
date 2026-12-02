package com.example.domain

import com.example.data.model.AheadAnalysisResult
import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The spatial index and snapshot version only make the analyzer cheaper: features must match the full-scan path. */
class AnalyzerSpatialIndexTest {
  private val lat0 = 30.0
  private val lon0 = 31.0
  private val dLat = 0.0012 // ~133 m blocks: too long to pass as roundabouts
  private val dLon = 0.0014
  private val side = 64 // 2 * 64 * 63 = 8,064 grid ways; larger graphs OOM the small CI test JVM heap
  private val mainCol = 32

  private fun gridId(i: Int, j: Int): Long = (i * side + j).toLong() + 1

  private fun buildGraph(): RoadGraph {
    val ways = LinkedHashMap<Long, OsmWay>()
    val nodes = LinkedHashMap<Long, OsmNode>()
    fun pt(i: Int, j: Int) = GeoPoint(lat0 + i * dLat, lon0 + j * dLon)
    fun add(id: Long, nodeIds: List<Long>, pts: List<GeoPoint>, tags: OsmTags) {
      ways[id] = OsmWay(id, nodeIds, pts, tags, GraphDataSource.TILES)
      nodeIds.forEachIndexed { k, nid -> nodes.putIfAbsent(nid, OsmNode(nid, pts[k])) }
    }
    var wayId = 1_000_000L
    val corniche = OsmTags(highway = "primary", nameEn = "Corniche", oneway = "yes")
    for (i in 0 until side) {
      for (j in 0 until side) {
        if (j + 1 < side) {
          add(wayId++, listOf(gridId(i, j), gridId(i, j + 1)), listOf(pt(i, j), pt(i, j + 1)), OsmTags(highway = "residential", nameEn = "Row $i"))
        }
        if (i + 1 < side) {
          val tags = if (j == mainCol) corniche else OsmTags(highway = "residential", nameEn = "Col $j")
          add(wayId++, listOf(gridId(i, j), gridId(i + 1, j)), listOf(pt(i, j), pt(i + 1, j)), tags)
        }
      }
    }
    // Opposite carriageway ~20 m west, southbound, with a median connector every 4 rows
    val partnerLon = lon0 + mainCol * dLon - 0.00021
    fun partnerId(i: Int) = 500_000L + i
    for (i in side - 1 downTo 1) {
      add(wayId++, listOf(partnerId(i), partnerId(i - 1)), listOf(GeoPoint(lat0 + i * dLat, partnerLon), GeoPoint(lat0 + (i - 1) * dLat, partnerLon)), corniche)
    }
    for (i in 0 until side step 4) {
      add(wayId++, listOf(gridId(i, mainCol), partnerId(i)), listOf(pt(i, mainCol), GeoPoint(lat0 + i * dLat, partnerLon)), OsmTags(highway = "unclassified"))
    }
    // Frontage service road ~29 m east over rows 10..20 with one connector at row 12
    val frontLon = lon0 + mainCol * dLon + 0.0003
    val frontIds = (10..20).map { 600_000L + it }
    add(wayId++, frontIds, (10..20).map { GeoPoint(lat0 + it * dLat, frontLon) }, OsmTags(highway = "service"))
    add(wayId++, listOf(gridId(12, mainCol), 600_012L), listOf(pt(12, mainCol), GeoPoint(lat0 + 12 * dLat, frontLon)), OsmTags(highway = "service"))

    val nodeToWays = HashMap<Long, MutableList<Long>>()
    for (w in ways.values) w.nodeIds.forEach { nodeToWays.getOrPut(it) { mutableListOf() }.add(w.id) }
    return RoadGraph(nodes, ways, nodeToWays, 1L, false, GraphDataSource.TILES)
  }

  @Test
  fun indexPathMatchesFullScanOnLargeGraph() {
    val graph = buildGraph()
    assertTrue(graph.ways.size in 8_000..8_200)
    val index = SpatialGraphIndex.build(graph, 7L)
    val startWay = graph.ways.values.first { it.nodeIds == listOf(gridId(8, mainCol), gridId(9, mainCol)) }
    val a = startWay.points[0]
    val b = startWay.points[1]
    val snapped = GeoPoint(a.lat + (b.lat - a.lat) * 0.3, a.lon)
    val matched = RoadCandidate(startWay, BilingualName.fromOsmTags(startWay.tags), 1.0, 0.0, 0.0, snapped, 0, true)

    fun run(withIndex: Boolean): AheadAnalysisResult {
      AheadGraphAnalyzer.clearCompositeCache()
      return AheadGraphAnalyzer.analyzeAheadDetailed(
        graph = graph,
        matched = matched,
        mode = TravelMode.DRIVING,
        speedMps = 15.0,
        budgetMs = 60_000L,
        spatialIndex = if (withIndex) index else null,
        graphVersion = if (withIndex) 7L else null,
      )
    }

    repeat(2) { run(false); run(true) } // JIT warm-up for both paths
    val full = run(false)
    val indexed = run(true)
    assertFalse("full-scan result truncated by budget", full.isPartialBudgetResult)
    assertFalse("index result truncated by budget", indexed.isPartialBudgetResult)
    assertNotNull("divided-road path must run", full.dividedRoad)
    assertTrue(full.features.isNotEmpty())
    assertEquals(full.dividedRoad, indexed.dividedRoad)
    assertEquals(full.features, indexed.features)

    val calls = 5
    val t0 = System.nanoTime()
    repeat(calls) { run(true) }
    val perCallMs = (System.nanoTime() - t0) / 1_000_000L / calls
    assertTrue("index path took $perCallMs ms per call", perCallMs < 2_000)
  }
}
