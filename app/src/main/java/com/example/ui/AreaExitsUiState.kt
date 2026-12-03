package com.example.ui

import com.example.data.model.GeoPoint
import com.example.domain.AreaAnalysis
import com.example.domain.AreaSpot

enum class AreaExitsError { NO_DATA, NO_EXITS }

/** Area exits overlay state; null in [RoadHudUiState.areaExits] means the feature is closed. */
data class AreaExitsUiState(
  val center: GeoPoint,
  val radiusMeters: Int,
  val isLoading: Boolean = true,
  val error: AreaExitsError? = null,
  val analysis: AreaAnalysis? = null,
  val selectedExitId: Int? = null,
  /** Rank (1..3) of the tapped spot, shown with its "You'll leave via..." line. */
  val selectedSpotRank: Int? = null,
  val spots: List<AreaSpot> = emptyList(),
) {
  val selectedSpot: AreaSpot? get() = spots.firstOrNull { it.rank == selectedSpotRank }

  companion object {
    val RADII = listOf(200, 400, 800, 1500)
  }
}
