package com.example.domain

import com.example.data.model.FeatureType
import com.example.data.model.AheadAnalysisResult
import com.example.data.model.RoadFeature
import com.example.data.model.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Real OSM (New Cairo, Al Nasr St towards Al Andalos Sq): an unnamed oneway primary ramp (no bridge tag) forks LEFT off the
 * main carriageway and continues onto a layer=1 bridge. It is a flyover ramp, not a left turn, and must not borrow the
 * name of the road being driven.
 */
class NasrFlyoverRampTest {
  companion object {
    private lateinit var graph: com.example.data.model.RoadGraph
    private const val MAIN = 174829594L
    private const val RAMP = 1150464933L
    private const val SPLIT = 10702086997L

    @BeforeClass
    @JvmStatic
    fun load() {
      graph = AreaExitsZamalekTest.loadGraph("nasr_flyover_roads.tsv")
    }
  }

  /** Driver on the main carriageway [meters] before the ramp split, heading along the way. */
  private fun analyzeAt(meters: Double): AheadAnalysisResult {
    val w = graph.ways.getValue(MAIN)
    var k = w.nodeIds.indexOf(SPLIT)
    var left = meters
    while (k > 0 && GeoMath.haversineMeters(w.points[k - 1], w.points[k]) < left) { left -= GeoMath.haversineMeters(w.points[k - 1], w.points[k]); k-- }
    val p = GeoMath.offsetPoint(w.points[k], GeoMath.bearingDeg(w.points[k], w.points[k - 1]), left)
    val brg = GeoMath.bearingDeg(w.points[k - 1], w.points[k])
    val m = MapMatcher.match(graph, p, brg, TravelMode.DRIVING, null).primary
    assertNotNull("not matched", m)
    assertEquals(MAIN, m!!.way.id)
    AheadGraphAnalyzer.clearCompositeCache()
    return AheadGraphAnalyzer.analyzeAheadDetailed(graph, m, TravelMode.DRIVING, 15.0)
  }

  private fun featuresAt(meters: Double): List<RoadFeature> = analyzeAt(meters).features

  @Test
  fun leftRampOntoBridge_isFlyoverNotNamedAsMainRoad() {
    val f = featuresAt(150.0)
    val ft = f.firstOrNull { ft -> ft.branches.any { it.wayId == RAMP } }
    assertNotNull("no feature for the ramp: " + f.map { it.type to it.branches.map { b -> b.wayId } }, ft)
    assertTrue(ft!!.type.toString(), ft.type == FeatureType.FLYOVER_RAMP)
    val b = ft.branches.first { it.wayId == RAMP }
    assertTrue("ramp must not be named Al Nasr: " + b.name, b.name.english != "Al Nasr Street" && b.name.arabic != "شارع النصر")
    val title = analyzeAt(150.0).timelineEntries.first { it.featureIndex == ft.index }.title
    assertTrue("timeline title must not borrow the driven road's name: $title", title.english != "Al Nasr Street" && title.arabic != "شارع النصر")
  }

  @Test
  fun mainContinuation_isNotReportedAsTurn() {
    val f = featuresAt(150.0)
    val bad = f.filter { it.type == FeatureType.FLYOVER_RAMP }.flatMap { it.branches }.filter { it.wayId == MAIN }
    assertTrue(bad.toString(), bad.isEmpty())
  }
}
