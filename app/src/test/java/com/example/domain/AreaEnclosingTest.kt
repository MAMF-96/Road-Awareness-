package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.remote.OverpassMapDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AreaEnclosingTest {
  private val c = GeoPoint(30.06, 31.22)

  /** Closed square ring, [m] meters from [c] to each edge. */
  private fun square(m: Double): List<GeoPoint> =
    listOf(45.0, 135.0, 225.0, 315.0).map { GeoMath.offsetPoint(c, it, m * Math.sqrt(2.0)) }.let { it + it.first() }

  private fun geom(r: List<GeoPoint>) = r.joinToString(",", "[", "]") { """{"lat":${it.lat},"lon":${it.lon}}""" }

  @Test
  fun smallestFittingPicksSmallestAndSkipsOversized() {
    val small = listOf(square(500.0))
    val mid = listOf(square(1_500.0))
    val huge = listOf(square(5_000.0)) // 10 km side > MAX_SIDE_M
    assertEquals(small, AreaShapes.smallestFitting(listOf(huge, mid, small)))
    assertEquals(mid, AreaShapes.smallestFitting(listOf(huge, mid)))
    assertNull(AreaShapes.smallestFitting(listOf(huge)))
    assertNull(AreaShapes.smallestFitting(emptyList()))
  }

  @Test
  fun pointFallbackRadiusIsCapped() {
    assertEquals(800, AreaShapes.pointRadius(1500))
    assertEquals(400, AreaShapes.pointRadius(400))
  }

  @Test
  fun parseKeepsOnlyQualifyingPlacesAndStitchesRelations() {
    val ring = square(400.0)
    val a = ring.subList(0, 3)
    val b = ring.subList(2, ring.size)
    val json =
      """{"elements":[
        {"type":"way","tags":{"place":"island"},"geometry":${geom(ring)}},
        {"type":"way","tags":{"place":"city"},"geometry":${geom(ring)}},
        {"type":"way","tags":{"boundary":"administrative","admin_level":"4"},"geometry":${geom(ring)}},
        {"type":"relation","tags":{"boundary":"administrative","admin_level":"8"},"members":[
          {"type":"way","role":"outer","geometry":${geom(a)}},
          {"type":"way","role":"outer","geometry":${geom(b.reversed())}}]},
        {"type":"relation","tags":{"place":"suburb"},"members":[{"type":"way","role":"outer","geometry":${geom(a)}}]}
      ]}"""
    val areas = OverpassMapDataSource.parseEnclosingAreas(json)
    assertEquals(2, areas.size) // island way + stitched admin 8; the open suburb relation is rejected
    assertTrue(areas.all { PolygonArea(it).contains(c) })
  }

  @Test
  fun spotsOutsideBoundaryBeyondToleranceAreDropped() {
    val shape = PolygonArea(listOf(square(500.0)))
    val inside = GeoMath.offsetPoint(c, 0.0, 100.0)
    val near = GeoMath.offsetPoint(c, 90.0, 600.0) // ~100 m outside the east edge
    val far = GeoMath.offsetPoint(c, 90.0, 900.0) // ~400 m outside
    assertEquals(0.0, AreaShapes.outsideMeters(shape, inside), 0.0)
    assertEquals(100.0, AreaShapes.outsideMeters(shape, near), 15.0)
    assertTrue(AreaShapes.outsideMeters(shape, far) > AreaShapes.SPOT_OUTSIDE_TOL_M)
    val exit = AreaExit(0, "x", OsmTags(), c, Compass8.N, 0.0, null, emptyList())
    fun cand(p: GeoPoint) = SpotCandidate(p, 0.0, doubleArrayOf(100.0))
    val spots = AreaAnalysis(shape, emptyList(), listOf(exit), listOf(cand(far), cand(near), cand(inside))).topSpots()
    assertEquals(2, spots.size)
    assertTrue(spots.none { it.point == far })
  }
}
