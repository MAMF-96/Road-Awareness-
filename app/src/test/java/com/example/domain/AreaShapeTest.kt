package com.example.domain

import com.example.data.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaShapeTest {
  private fun sq(x0: Double, y0: Double, x1: Double, y1: Double) =
    listOf(GeoPoint(y0, x0), GeoPoint(y0, x1), GeoPoint(y1, x1), GeoPoint(y1, x0))

  @Test
  fun polygonContains_convexAndConcave() {
    val square = PolygonArea(listOf(sq(0.0, 0.0, 1.0, 1.0)))
    assertTrue(square.contains(GeoPoint(0.5, 0.5)))
    assertFalse(square.contains(GeoPoint(1.5, 0.5)))
    assertFalse(square.contains(GeoPoint(0.5, -0.1)))
    // L shape: the notch at the top right is outside.
    val l =
      PolygonArea(
        listOf(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 2.0), GeoPoint(1.0, 2.0), GeoPoint(1.0, 1.0), GeoPoint(2.0, 1.0), GeoPoint(2.0, 0.0))),
      )
    assertTrue(l.contains(GeoPoint(1.5, 0.5)))
    assertFalse(l.contains(GeoPoint(1.5, 1.5)))
  }

  @Test
  fun polygonContains_holeAndMulti() {
    val holed = PolygonArea(listOf(sq(0.0, 0.0, 3.0, 3.0), sq(1.0, 1.0, 2.0, 2.0)))
    assertTrue(holed.contains(GeoPoint(0.5, 0.5)))
    assertFalse(holed.contains(GeoPoint(1.5, 1.5)))
    val multi = PolygonArea(listOf(sq(0.0, 0.0, 1.0, 1.0), sq(5.0, 5.0, 6.0, 6.0)))
    assertTrue(multi.contains(GeoPoint(5.5, 5.5)))
    assertFalse(multi.contains(GeoPoint(3.0, 3.0)))
  }

  @Test
  fun circleContainsAndBounds() {
    val c = CircleArea(GeoPoint(30.0, 31.0), 300.0)
    assertTrue(c.contains(GeoPoint(30.001, 31.0)))
    assertFalse(c.contains(GeoPoint(30.01, 31.0)))
    assertEquals(600.0, c.bounds.heightMeters, 2.0)
    assertEquals(600.0, c.bounds.widthMeters, 2.0)
  }

  @Test
  fun sizeCap() {
    val small = PolygonArea(listOf(sq(31.0, 30.0, 31.02, 30.02))) // ~2 km
    val big = PolygonArea(listOf(sq(31.0, 30.0, 31.05, 30.05))) // ~5 km
    assertTrue(AreaShapes.fits(small.bounds))
    // Zamalek island: ~3.9 km tall, ~1.3 km wide.
    assertTrue(AreaShapes.fits(PolygonArea(listOf(sq(31.2154, 30.0383, 31.2286, 30.0736))).bounds))
    assertFalse(AreaShapes.fits(big.bounds))
    assertTrue(AreaShapes.fits(CircleArea(GeoPoint(30.0, 31.0), 1500.0).bounds))
  }

  @Test
  fun nominatimClassification() {
    assertTrue(AreaShapes.isAreaPlace("way", "island", "Polygon"))
    assertTrue(AreaShapes.isAreaPlace("relation", "administrative", "MultiPolygon"))
    assertFalse(AreaShapes.isAreaPlace("way", "hotel", "Polygon"))
    assertFalse(AreaShapes.isAreaPlace("node", "suburb", "Point"))
    assertFalse(AreaShapes.isAreaPlace("way", "island", "LineString"))
    assertFalse(AreaShapes.isAreaPlace("node", "island", "Polygon"))
  }
}
