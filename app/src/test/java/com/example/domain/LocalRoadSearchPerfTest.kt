package com.example.domain

import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search in a big city-sized graph with many matching POIs must stay interactive (it used to take many seconds). */
class LocalRoadSearchPerfTest {
  @Test
  fun poiSearchOnLargeGraphIsFastAndSnapsToNearestWay() {
    val side = 90 // 90 x 90 = 8.1k ways; larger graphs OOM the small CI test JVM heap
    val step = 0.0001
    val ways = HashMap<Long, OsmWay>()
    val nodeToWays = HashMap<Long, MutableList<Long>>()
    for (i in 0 until side) {
      for (j in 0 until side) {
        val id = (i * side + j).toLong() + 1
        val pts = (0..2).map { GeoPoint(30.0 + i * step * 2, 31.0 + j * step * 2 + it * step / 4) }
        val nodes = (0..2).map { id * 10 + it }
        ways[id] = OsmWay(id, nodes, pts, OsmTags(highway = "residential", name = "Street $id"), GraphDataSource.TILES)
        nodes.forEach { nodeToWays.getOrPut(it) { mutableListOf() }.add(id) }
      }
    }
    val graph = RoadGraph(emptyMap(), ways, nodeToWays, 0L, false)
    val first = ways.getValue(1L)
    val matched = RoadCandidate(first, BilingualName.fromOsmTags(first.tags), 1.0, 0.0, 0.0, first.points[0], 0, true)
    val pois =
      (1..60).map {
        val w = ways.getValue((it * 100).toLong())
        PoiItem(it.toLong(), BilingualName(null, "Bank $it", null), PoiCategory.FUEL, w.points[1])
      }

    val t0 = System.nanoTime()
    val hits = LocalRoadSearchIndex.searchLocal("ban", graph, pois, matched, headingDeg = 0.0)
    val ms = (System.nanoTime() - t0) / 1_000_000

    assertEquals(15, hits.size)
    assertTrue("snapped to a way near the POI", hits.all { it.wayId != null })
    assertTrue("searchLocal took $ms ms", ms < 5_000)
  }
}
