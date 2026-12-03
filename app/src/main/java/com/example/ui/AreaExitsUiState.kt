package com.example.ui

import com.example.data.model.GeoPoint
import com.example.data.model.SearchPlaceResult
import com.example.domain.AreaAnalysis
import com.example.domain.AreaShape
import com.example.domain.AreaSpot
import com.example.domain.CircleArea
import com.example.domain.PolygonArea

enum class AreaExitsError { NO_DATA, NO_EXITS, TOO_BIG }

/** Area exits overlay state; null in [RoadHudUiState.areaExits] means the feature is closed. */
data class AreaExitsUiState(
  val center: GeoPoint,
  val radiusMeters: Int,
  /** Rings of the analysed polygon (searched area or drawn); null = circle of [radiusMeters] around [center]. */
  val polygon: List<List<GeoPoint>>? = null,
  val isLoading: Boolean = true,
  val error: AreaExitsError? = null,
  val analysis: AreaAnalysis? = null,
  val selectedExitId: Int? = null,
  /** Rank (1..3) of the tapped spot, shown with its "You'll leave via..." line. */
  val selectedSpotRank: Int? = null,
  val spots: List<AreaSpot> = emptyList(),
  /** Draw mode: vertices tapped so far; null when not drawing. */
  val drawPoints: List<GeoPoint>? = null,
  val searchResults: List<SearchPlaceResult> = emptyList(),
  val isSearching: Boolean = false,
  val searchFailed: Boolean = false,
) {
  val selectedSpot: AreaSpot? get() = spots.firstOrNull { it.rank == selectedSpotRank }

  val shape: AreaShape get() = polygon?.let { PolygonArea(it) } ?: CircleArea(center, radiusMeters.toDouble())

  companion object {
    val RADII = listOf(200, 400, 800, 1500)
  }
}
