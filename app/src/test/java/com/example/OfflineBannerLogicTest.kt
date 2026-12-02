package com.example

import com.example.data.model.GeoPoint
import com.example.data.offline.OfflineAreaMath
import com.example.data.offline.OfflineRegion
import com.example.data.offline.OfflineRegionStatus
import com.example.data.remote.GeoBbox
import com.example.ui.components.OfflineBanner
import com.example.ui.components.offlineBannerFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBannerLogicTest {
  private fun region(bbox: GeoBbox, status: OfflineRegionStatus = OfflineRegionStatus.COMPLETE) =
    OfflineRegion(
      id = "r", name = "", centerLat = 0.0, centerLon = 0.0, radiusKm = 10, bbox = bbox,
      tileKeys = emptyList(), graphTilesDone = 0, graphBytes = 0L, mapRegionIds = emptyList(),
      mapBytes = 0L, mapComplete = true, tileUrlTemplate = null, status = status, createdAtMs = 0L,
    )

  @Test
  fun insideAndOutsideRegion() {
    val r = region(GeoBbox(9.9, 19.9, 10.1, 20.1))
    assertTrue(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(10.0, 20.0)))
    assertFalse(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(11.0, 20.0)))
    assertFalse(OfflineAreaMath.isInsideDownloaded(listOf(r), null))
    assertFalse(OfflineAreaMath.isInsideDownloaded(emptyList(), GeoPoint(10.0, 20.0)))
  }

  @Test
  fun incompleteRegionDoesNotCount() {
    val r = region(GeoBbox(9.9, 19.9, 10.1, 20.1), OfflineRegionStatus.DOWNLOADING)
    assertFalse(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(10.0, 20.0)))
  }

  @Test
  fun antimeridianBox() {
    val r = region(GeoBbox(-1.0, 179.5, 1.0, -179.5))
    assertTrue(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(0.0, 179.8)))
    assertTrue(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(0.0, -179.8)))
    assertFalse(OfflineAreaMath.isInsideDownloaded(listOf(r), GeoPoint(0.0, 0.0)))
  }

  @Test
  fun bannerChoice() {
    assertEquals(OfflineBanner.FROM_DOWNLOADED_MAP, offlineBannerFor(true))
    assertEquals(OfflineBanner.DOWNLOAD_THIS_AREA, offlineBannerFor(false))
  }
}
