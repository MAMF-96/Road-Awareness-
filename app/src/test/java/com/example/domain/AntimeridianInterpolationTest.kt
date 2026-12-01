package com.example.domain

import com.example.data.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class AntimeridianInterpolationTest {
  @Test
  fun interpolatePointAcrossAntimeridianTakesShortWay() {
    val mid = RoadGeometryStepper.interpolatePoint(GeoPoint(0.0, 179.0), GeoPoint(0.0, -179.0), 0.5)
    assertEquals(180.0, Math.abs(mid.lon), 1e-9)
  }
}
