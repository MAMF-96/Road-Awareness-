package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.GeoMath
import com.example.domain.MapMatcher
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurveIgnoresMinorJunctionToggleTest {

  @Test
  fun sharpCurveUnder60Deg_isShownRegardlessOfShowMinorJunctions() {
    // Straight north, then a ~52 deg right-hand arc (R = 40 m), then straight.
    val p0 = GeoPoint(30.0000, 31.0000)
    val p1 = GeoMath.offsetPoint(p0, 0.0, 300.0)
    val r = 40.0
    val c = GeoMath.offsetPoint(p1, 90.0, r)
    val pts = mutableListOf(p0, p1)
    for (deg in 176 downTo 128 step 4) {
      val rad = Math.toRadians(deg.toDouble())
      pts += GeoPoint(
        c.lat + (r * sin(rad)) / 111_320.0,
        c.lon + (r * cos(rad)) / (111_320.0 * cos(Math.toRadians(c.lat))),
      )
    }
    pts += GeoMath.offsetPoint(pts.last(), 52.0, 300.0)
    val way = OsmWay(1L, pts.indices.map { 100L + it }, pts, OsmTags(highway = "primary", nameEn = "Bend Road"))
    val nodes = LinkedHashMap<Long, OsmNode>()
    way.nodeIds.forEachIndexed { i, nid -> nodes[nid] = OsmNode(nid, pts[i]) }
    val graph =
      RoadGraph(
        nodes = nodes,
        ways = mapOf(1L to way),
        nodeToWays = way.nodeIds.associateWith { listOf(1L) },
        fetchedAtMs = 1_000L,
        fromCache = false,
        source = GraphDataSource.TILES,
      )
    val matched = MapMatcher.match(graph, GeoMath.offsetPoint(p0, 0.0, 20.0), 0.0, TravelMode.DRIVING, null).primary!!

    AheadGraphAnalyzer.clearCompositeCache()
    val shown = AheadGraphAnalyzer.analyzeAheadDetailed(graph, matched, TravelMode.DRIVING, 15.0, showMinorJunctions = true)
    AheadGraphAnalyzer.clearCompositeCache()
    val hidden = AheadGraphAnalyzer.analyzeAheadDetailed(graph, matched, TravelMode.DRIVING, 15.0, showMinorJunctions = false)

    val curveOn = shown.features.firstOrNull { it.type == FeatureType.SHARP_CURVE }
    assertNotNull("Expected SHARP_CURVE with toggle ON, got ${shown.features.map { it.type }}", curveOn)
    // Must be under the old 60 deg cut-off, otherwise this test does not exercise the regression.
    assertTrue("Curve angle ${curveOn!!.curveAngleDeg} must be < 60", (curveOn.curveAngleDeg ?: 0.0) < 60.0)
    val curveOff = hidden.features.firstOrNull { it.type == FeatureType.SHARP_CURVE }
    assertNotNull("SHARP_CURVE must not be hidden by the minor-junctions toggle, got ${hidden.features.map { it.type }}", curveOff)
    assertEquals(curveOn.curveAngleDeg!!, curveOff!!.curveAngleDeg!!, 0.01)
    assertEquals(0, hidden.hiddenMinorCount)
    assertEquals(0, shown.hiddenMinorCount)
  }
}
