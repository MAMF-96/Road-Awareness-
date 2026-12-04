package com.example.ui

import com.example.data.model.GeoPoint
import com.example.data.model.SearchPlaceResult
import com.example.domain.AreaAnalysis
import com.example.domain.AreaShape
import com.example.domain.AreaSpot
import com.example.domain.CircleArea
import com.example.domain.PolygonArea

enum class AreaExitsError { NO_DATA, NO_EXITS, TOO_BIG }

/** Bottom-sheet detents of the area card: summary row, list + spots, everything. */
enum class AreaSheetDetent(val portraitFraction: Float, val landscapeFraction: Float) {
  COLLAPSED(0f, 0f),
  HALF(0.45f, 0.70f),
  EXPANDED(0.85f, 0.90f),
  ;

  fun up(): AreaSheetDetent = entries[(ordinal + 1).coerceAtMost(entries.size - 1)]

  fun down(): AreaSheetDetent = entries[(ordinal - 1).coerceAtLeast(0)]

  /** A tapped exit/spot never leaves the sheet collapsed over the item it just selected. */
  fun onSelection(): AreaSheetDetent = if (this == COLLAPSED) HALF else this
}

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
  /** Detent the sheet snaps to when this changes: collapse once results are in, else show the chooser. */
  val defaultDetent: AreaSheetDetent
    get() = if (analysis != null && !isLoading && error == null && drawPoints == null) AreaSheetDetent.COLLAPSED else AreaSheetDetent.HALF

  val selectedSpot: AreaSpot? get() = spots.firstOrNull { it.rank == selectedSpotRank }

  val shape: AreaShape get() = polygon?.let { PolygonArea(it) } ?: CircleArea(center, radiusMeters.toDouble())

  companion object {
    val RADII = listOf(200, 400, 800, 1500)
  }
}
