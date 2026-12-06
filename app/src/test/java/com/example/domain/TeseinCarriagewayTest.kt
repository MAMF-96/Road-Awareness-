package com.example.domain

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.RoadFeature
import com.example.data.model.TravelMode
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Real OSM (New Cairo, Al Tesein Southern St at Mohamed Naguib Axis): divided road with same-name oneway side
 * carriageways and median crossings. Driving the westbound carriageway must never report entries/side streets that
 * only exist on the opposite carriageway or are same-name parallel/anti-parallel carriageways.
 */
class TeseinCarriagewayTest {
  companion object {
    private var cache: List<Pair<GeoPoint, RoadFeature>>? = null
    private lateinit var graph: com.example.data.model.RoadGraph
    private val route = listOf(45860479L, 1545639962L, 1545639963L, 1545639958L, 680724977L)

    @BeforeClass
    @JvmStatic
    fun load() {
      graph = AreaExitsZamalekTest.loadGraph("tesein_roads.tsv")
    }
  }

  private fun route(): List<GeoPoint> {
    val out = ArrayList<GeoPoint>()
    for (id in route.distinct()) {
      val w = graph.ways.getValue(id)
      val p = if (out.isNotEmpty() && GeoMath.haversineMeters(out.last(), w.points.first()) > 30.0) w.points.reversed() else w.points
      out += if (out.isEmpty()) p else p.drop(1)
    }
    return out
  }

  /** Features reported while driving the route from lon 31.484 westwards, sampled every 20 m. */
  private val driven get() = cache ?: drive().also { cache = it }

  private fun drive(): List<Pair<GeoPoint, RoadFeature>> {
    val r = route()
    val res = ArrayList<Pair<GeoPoint, RoadFeature>>()
    var acc = 0.0
    var next = 0.0
    for (i in 0 until r.size - 1) {
      val seg = GeoMath.haversineMeters(r[i], r[i + 1])
      val brg = GeoMath.bearingDeg(r[i], r[i + 1])
      while (next <= acc + seg) {
        val p = GeoMath.offsetPoint(r[i], brg, next - acc)
        if (p.lon <= 31.484) {
          val m = MapMatcher.match(graph, p, brg, TravelMode.DRIVING, null).primary
          if (m != null) {
            AheadGraphAnalyzer.clearCompositeCache()
            AheadGraphAnalyzer.analyzeAheadDetailed(graph, m, TravelMode.DRIVING, 15.0).features.forEach { res += p to it }
          }
        }
        next += 20.0
      }
      acc += seg
    }
    return res
  }

  private val acrossOnlyWays = setOf(930922979L, 885863137L, 1311506200L, 1179953586L, 1169594855L)

  @Test
  fun westboundSouthernCarriageway_hasNoBranchesOnlyReachableViaOppositeCarriageway() {
    val f = driven.map { it.second }
    assertTrue("drive produced no features", f.isNotEmpty())
    val bad = f.flatMap { it.branches }.filter { it.isAcrossMedian && it.status == com.example.data.model.BranchStatus.BLOCKED && (it.osmTags.highway == "service" || it.osmTags.effectiveOneway() == "yes") || it.wayId in acrossOnlyWays }
    assertTrue(bad.map { it.wayId to it.name.english }.toString(), bad.isEmpty())
  }

  @Test
  fun westboundSouthernCarriageway_neverReportsSameNameCarriagewayAsEntry() {
    val bad =
      driven.map { it.second }.filter { it.type == FeatureType.ENTRY || it.type == FeatureType.SLOW_ENTRY }
        .filter { ft -> ft.branches.any { AnalyzerDividedRoad.sameRoadIdentityForDivided(ft.osmTags, it.osmTags) && AnalyzerTags.hasAnyNameOrRef(it.osmTags) } }
    assertTrue(bad.map { it.anchor }.toString(), bad.isEmpty())
  }

  @Test
  fun westboundSouthernCarriageway_keepsRealSlipMerges() {
    assertTrue(driven.any { it.second.type == FeatureType.ENTRY })
  }
}
