package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.GeoMath
import com.example.domain.MapMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM: traffic_calming nodes ahead on the matched way become SPEED_BUMP features. */
class SpeedBumpAheadTest {
  private val o = GeoPoint(30.0, 31.0)

  private fun north(m: Double) = GeoMath.offsetPoint(o, 0.0, m)

  /** North-running way with nodes 1..n at [at] metres; [tagged] maps node id to its tags. */
  private fun run(tagged: Map<Long, OsmTags>, startM: Double = 100.0): List<RoadFeature> {
    val at = listOf(0.0, 150.0, 300.0, 310.0, 500.0, 700.0)
    val ids = at.indices.map { it + 1L }
    val pts = at.map(::north)
    val way = OsmWay(1L, ids, pts, OsmTags(highway = "secondary", nameEn = "Test St"))
    val nodes = ids.indices.associate { ids[it] to OsmNode(ids[it], pts[it], tagged[ids[it]] ?: OsmTags()) }
    val g = RoadGraph(nodes, mapOf(1L to way), ids.associateWith { listOf(1L) }, 1L, false)
    val m = MapMatcher.match(g, north(startM), 0.0, TravelMode.DRIVING, null).primary!!
    AheadGraphAnalyzer.clearCompositeCache()
    return AheadGraphAnalyzer.analyzeAheadDetailed(g, m, TravelMode.DRIVING, 15.0).features
      .filter { it.type == FeatureType.SPEED_BUMP }
  }

  private val bump = OsmTags(trafficCalming = "bump")

  @Test fun bumpAhead_hasRightDistance() {
    val f = run(mapOf(3L to bump))
    assertEquals(1, f.size)
    assertEquals(200.0, f[0].distanceMeters, 5.0)
  }

  @Test fun bumpBehind_ignored() {
    assertTrue(run(mapOf(1L to bump, 2L to bump), startM = 200.0).isEmpty())
  }

  @Test fun nonCalmingNodes_ignored() {
    assertTrue(run(mapOf(3L to OsmTags(highway = "street_lamp"))).isEmpty())
  }

  @Test fun bumpsWithin25m_cluster() {
    val f = run(mapOf(3L to bump, 4L to bump))
    assertEquals(1, f.size)
    assertEquals(1, f[0].hiddenSubFeatures.size)
  }

  @Test fun bumpsFarApart_stayTwo() {
    assertEquals(2, run(mapOf(3L to bump, 5L to bump)).size)
  }
}
