package com.example

import com.example.data.model.ChaseCameraDistance
import com.example.data.model.GeoPoint
import com.example.data.model.TravelMode
import com.example.ui.ChaseCameraSmoother
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowZoomTrimLegacyTest {
  private fun legacyZoom(speed: Double, trim: Double, mode: TravelMode = TravelMode.DRIVING) =
    ChaseCameraSmoother()
      .update(
        nowMs = 1_000L,
        chaseCameraEnabled = false,
        distancePreset = ChaseCameraDistance.NORMAL,
        travelMode = mode,
        isLandscape = false,
        gpsHeadingDeg = 0.0,
        speedMps = speed,
        userPoint = GeoPoint(30.0, 31.0),
        isMatchedToRoad = true,
        corridorWorldPoints = emptyList(),
        zoomTrim = trim,
      ).zoom

  @Test fun trimZeroKeepsLegacySteps() {
    assertEquals(17.5, legacyZoom(5.0, 0.0), 1e-9)
    assertEquals(17.0, legacyZoom(15.0, 0.0), 1e-9)
    assertEquals(16.3, legacyZoom(25.0, 0.0), 1e-9)
  }

  @Test fun trimShiftsLegacyZoom() {
    assertEquals(18.0, legacyZoom(5.0, 0.5), 1e-9)
    assertEquals(15.0, legacyZoom(15.0, -2.0), 1e-9)
  }

  @Test fun legacyZoomClamped() {
    assertEquals(21.0, legacyZoom(5.0, 10.0), 1e-9)
    assertEquals(13.0, legacyZoom(25.0, -10.0), 1e-9)
  }
}
