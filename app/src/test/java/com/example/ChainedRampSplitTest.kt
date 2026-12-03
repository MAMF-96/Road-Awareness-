package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.GeoMath
import com.example.domain.MapMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Al-Azhar tunnel east portal: ramp (primary, no _link) splits again 70 m on; must read as ONE decision. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChainedRampSplitTest {
  private val j = GeoPoint(30.0460, 31.2680)

  private fun off(p: GeoPoint, brg: Double, m: Double) = GeoMath.offsetPoint(p, brg, m)

  private fun build(ways: List<OsmWay>): RoadGraph {
    val nodes = HashMap<Long, OsmNode>()
    val n2w = HashMap<Long, MutableList<Long>>()
    for (w in ways) {
      w.nodeIds.forEachIndexed { i, nid ->
        nodes.putIfAbsent(nid, OsmNode(nid, w.points[i]))
        val l = n2w.getOrPut(nid) { mutableListOf() }
        if (w.id !in l) l += w.id
      }
    }
    return RoadGraph(nodes, ways.associateBy { it.id }, n2w, 1_000L, false)
  }

  private fun scene(rampBearing: Double = 262.0, rampHighway: String = "primary"): RoadGraph {
    val start = off(j, 36.0, 200.0)
    val end = off(j, 217.0, 500.0)
    val r = off(j, rampBearing, 70.0)
    val tunnelNode = off(r, 217.0, 90.0)
    val jaafariEnd = off(r, 250.0, 150.0)
    return build(
      listOf(
        OsmWay(306172938L, listOf(1L, 3110176900L, 3L), listOf(start, j, end), OsmTags(highway = "trunk", oneway = "yes", nameEn = "Salah Salem")),
        OsmWay(53337148L, listOf(3110176900L, 695612138L), listOf(j, r), OsmTags(highway = rampHighway, oneway = "yes", nameAr = "نفق الازهر")),
        OsmWay(895244194L, listOf(695612138L, 6622681629L), listOf(r, tunnelNode), OsmTags(highway = "primary", oneway = "yes", nameAr = "نفق الازهر")),
        OsmWay(935438191L, listOf(695612138L, 50L), listOf(r, jaafariEnd), OsmTags(highway = "primary", oneway = "yes", nameAr = "شارع صالح الجعفري")),
        OsmWay(
          150994815L,
          listOf(6622681629L, 60L),
          listOf(tunnelNode, off(tunnelNode, 217.0, 300.0)),
          OsmTags(highway = "primary", oneway = "yes", tunnel = "yes", layer = "-1", nameAr = "نفق الازهر"),
        ),
      ),
    )
  }

  @Test
  fun chainedRampSplit_isOneForkWithAllLeafOptions() {
    val g = scene()
    val m = MapMatcher.match(g, off(j, 36.0, 100.0), 216.0, TravelMode.DRIVING, null).primary!!
    AheadGraphAnalyzer.clearCompositeCache()
    val res = AheadGraphAnalyzer.analyzeAheadDetailed(g, m, TravelMode.DRIVING, 15.0)

    val atJ = res.features.filter { it.anchorNodeId == 3110176900L }
    assertEquals(1, atJ.size)
    val f = atJ[0]
    assertTrue("got ${f.type}", f.type == FeatureType.FORK || f.type == FeatureType.Y_JUNCTION)
    assertEquals(setOf(895244194L, 935438191L), f.branches.map { it.wayId }.toSet())
    assertTrue(f.outgoingMainWorldPoints.isNotEmpty()) // Salah Salem straight
    val tunnel = f.branches.first { it.wayId == 895244194L }
    assertNotNull(tunnel.osmTags.tunnel)
    assertNull(f.branches.first { it.wayId == 935438191L }.osmTags.tunnel)
    assertEquals(RelativeDirection.RIGHT, tunnel.relativeDirection)
    assertEquals(RelativeDirection.LEFT, tunnel.thenDirection)

    val ramp = setOf(53337148L, 895244194L, 935438191L)
    assertTrue(res.timelineEntries.none { it.isPassByStreet && it.primaryWayId in ramp })
    assertTrue(res.features.none { it.anchorNodeId == 695612138L })
  }

  @Test
  fun shortOnewayTertiaryAt90Deg_thatSplits_staysAPassByStreet() {
    val g = scene(rampBearing = 306.0, rampHighway = "tertiary")
    val m = MapMatcher.match(g, off(j, 36.0, 100.0), 216.0, TravelMode.DRIVING, null).primary!!
    AheadGraphAnalyzer.clearCompositeCache()
    val res = AheadGraphAnalyzer.analyzeAheadDetailed(g, m, TravelMode.DRIVING, 15.0)
    assertTrue(
      "side street must stay visible",
      res.timelineEntries.any { it.isPassByStreet && it.primaryWayId == 53337148L } ||
        res.features.any { f -> f.branches.any { it.wayId == 53337148L } },
    )
  }
}
