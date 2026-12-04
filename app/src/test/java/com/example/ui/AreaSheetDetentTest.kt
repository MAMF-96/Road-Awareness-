package com.example.ui

import com.example.data.model.GeoPoint
import com.example.domain.AreaAnalysis
import com.example.domain.CircleArea
import org.junit.Assert.assertEquals
import org.junit.Test

class AreaSheetDetentTest {
  private val center = GeoPoint(0.0, 0.0)
  private val base = AreaExitsUiState(center = center, radiusMeters = 400)
  private val result =
    AreaAnalysis(CircleArea(center, 400.0), emptyList(), emptyList(), emptyList())

  @Test
  fun choosingAreaIsHalf() {
    assertEquals(AreaSheetDetent.HALF, base.defaultDetent)
    assertEquals(AreaSheetDetent.HALF, base.copy(isLoading = false, drawPoints = emptyList()).defaultDetent)
  }

  @Test
  fun resultsCollapse() {
    assertEquals(AreaSheetDetent.COLLAPSED, base.copy(isLoading = false, analysis = result).defaultDetent)
  }

  @Test
  fun errorStaysHalf() {
    assertEquals(AreaSheetDetent.HALF, base.copy(isLoading = false, error = AreaExitsError.NO_EXITS).defaultDetent)
  }

  @Test
  fun detentsClampAndSelectionLeavesCollapsed() {
    assertEquals(AreaSheetDetent.COLLAPSED, AreaSheetDetent.COLLAPSED.down())
    assertEquals(AreaSheetDetent.EXPANDED, AreaSheetDetent.EXPANDED.up())
    assertEquals(AreaSheetDetent.HALF, AreaSheetDetent.COLLAPSED.onSelection())
    assertEquals(AreaSheetDetent.EXPANDED, AreaSheetDetent.EXPANDED.onSelection())
  }
}
