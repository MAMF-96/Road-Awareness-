package com.example.ui

import com.example.util.DevMode
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.config.AppConfig
import com.example.data.interfaces.MatrixDistanceResult
import com.example.data.interfaces.RouteResult
import com.example.data.interfaces.RoutingService
import com.example.data.interfaces.SearchService
import com.example.data.local.RoadAwarenessDatabase
import com.example.data.local.SavedPinRepository
import com.example.data.local.SettingsRepository
import com.example.data.local.UserSettings
import com.example.data.model.AheadAnalysisResult
import com.example.data.model.TileNameLabelRecord
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.AnalysisHealthInfo
import com.example.data.model.BandRelationCounts
import com.example.data.model.BandRoadDiagnostic
import com.example.data.model.BilingualName
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DebugEdgeCategory
import com.example.data.model.DebugGraphEdge
import com.example.data.model.DeveloperOrientation
import com.example.data.model.DistanceKind
import com.example.data.model.DividedRoadInfo
import com.example.data.model.EmptyCorridorReason
import com.example.data.model.EntryLegalityStatus
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.FoundRoadMatch
import com.example.data.model.FoundRoadRelation
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandmarkAheadItem
import com.example.data.model.LandscapePanelSide
import com.example.data.model.LiveMapVectorFeature
import com.example.data.model.LocationSnapshot
import com.example.data.model.MatchResult
import com.example.data.model.NameOrder
import com.example.data.model.OffRoadState
import com.example.data.model.OsmTags
import com.example.data.model.OverpassEndpointTestResult
import com.example.data.model.OverpassRequestLog
import com.example.data.model.PanelStyle
import com.example.data.model.PinSortOrder
import com.example.data.model.PipelineDiagnostics
import com.example.data.model.PipelineStageLine
import com.example.data.model.PlanarizeStats
import com.example.data.model.QualitySetting
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.SavedPin
import com.example.data.model.SearchPlaceResult
import com.example.data.model.SearchScope
import com.example.data.model.toSearchPlaceResult
import com.example.data.model.TestSpot
import com.example.data.model.ThemePreference
import com.example.data.model.TileRoadHint
import com.example.data.model.TracedPathSegment
import com.example.data.model.TravelMode
import com.example.data.model.UnitPreference
import com.example.data.model.UnitSystem
import com.example.data.model.UnnamedStreetLabelAudit
import com.example.data.remote.DebugNetworkSimulator
import com.example.data.remote.NominatimSearchService
import com.example.data.remote.OverpassMapDataSource
import com.example.data.remote.TileRoadGraphSource
import com.example.data.remote.ValhallaRoutingService
import com.example.data.repository.RoadGraphRepository
import com.example.domain.AheadGraphAnalyzer
import com.example.domain.AheadTilePrefetchPlanner
import com.example.domain.ArabicTtsAnnouncer
import com.example.domain.FeatureTracker
import com.example.domain.GeoMath
import com.example.domain.HighwayInfo
import com.example.domain.HighwayInfoCalculator
import com.example.domain.LocalRoadSearchIndex
import com.example.domain.MapMatcher
import com.example.domain.RoadGeometryStepper
import com.example.domain.TileEndpointPlanarizer
import com.example.domain.WayMatchHysteresis
import com.example.location.LocationTracker
import com.example.location.TrackingForegroundService
import com.example.location.TrackingServicePolicy
import com.example.util.CrashDiagnostics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun RoadAwarenessViewModel.updateArea(f: AreaExitsUiState.() -> AreaExitsUiState) {
  _uiState.update { st -> st.areaExits?.let { st.copy(areaExits = it.f()) } ?: st }
}

/** Area exits around [center] (long-press) or the current location when null. */
internal fun RoadAwarenessViewModel.startAreaAnalysisImpl(center: GeoPoint?) {
  if (_uiState.value.areaExits?.drawPoints != null) return // a long-press must not wipe a drawing
  val c = center ?: _uiState.value.location?.point ?: return
  runAreaAnalysis(c, _uiState.value.settings.areaExitsRadiusMeters, null)
}

/** Circle ([polygon] null) or polygon analysis; polygons come from a searched area or the drawn outline. */
internal fun RoadAwarenessViewModel.runAreaAnalysis(center: GeoPoint, radius: Int, polygon: List<List<GeoPoint>>?) {
  areaJob?.cancel()
  val run = ++areaRunId
  val prev = _uiState.value.areaExits
  if (prev == null) followBeforeArea = _uiState.value.isFollowingUser
  val shape: com.example.domain.AreaShape = polygon?.let { com.example.domain.PolygonArea(it) } ?: com.example.domain.CircleArea(center, radius.toDouble())
  val fits = com.example.domain.AreaShapes.fits(shape.bounds)
  val fresh =
    AreaExitsUiState(
      center, radius, polygon,
      isLoading = fits,
      error = if (fits) null else AreaExitsError.TOO_BIG,
    )
  _uiState.update { it.copy(areaExits = fresh, isFollowingUser = false, isOverviewMode = false) }
  if (!fits) return
  areaJob =
    viewModelScope.launch {
      val result =
        try {
          withContext(Dispatchers.Default) {
            overpassDataSource.fetchAreaGraph(shape).map { com.example.domain.AreaExitsAnalyzer.analyze(it, shape) }
          }
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (t: Throwable) {
          Result.failure(t)
        }
      val analysis = result.getOrNull()
      _uiState.update { st ->
        val cur = st.areaExits
        if (cur == null || run != areaRunId) return@update st
        st.copy(
          areaExits =
            when {
              analysis == null -> cur.copy(isLoading = false, error = AreaExitsError.NO_DATA)
              analysis.exits.isEmpty() -> cur.copy(isLoading = false, error = AreaExitsError.NO_EXITS, analysis = analysis)
              else -> cur.copy(isLoading = false, analysis = analysis, spots = analysis.topSpots(null))
            },
        )
      }
    }
}

internal fun RoadAwarenessViewModel.setAreaRadiusImpl(meters: Int) {
  val area = _uiState.value.areaExits ?: return
  _uiState.update { it.copy(settings = it.settings.copy(areaExitsRadiusMeters = meters)) }
  viewModelScope.launch { settingsRepo.setAreaExitsRadius(meters) }
  if (meters != area.radiusMeters || area.polygon != null) runAreaAnalysis(area.center, meters, null)
}

/** Looks the area up by name with the app's search service (results keep their polygon when they are real areas). */
internal fun RoadAwarenessViewModel.searchAreaPlacesImpl(query: String) {
  areaSearchJob?.cancel()
  val area = _uiState.value.areaExits ?: return
  val q = query.trim()
  if (q.isEmpty()) {
    updateArea { copy(searchResults = emptyList(), isSearching = false, searchFailed = false) }
    return
  }
  updateArea { copy(isSearching = true, searchFailed = false) }
  areaSearchJob =
    viewModelScope.launch {
      val r = searchService.searchPlaces(q, area.center, limit = 8)
      ensureActive() // searchPlaces turns cancellation into a failure result
      updateArea { copy(isSearching = false, searchFailed = r.isFailure, searchResults = r.getOrNull().orEmpty()) }
    }
}

/** Analyzes inside the result's polygon when it is an area; else inside the smallest enclosing area of its point, else a small circle. */
internal fun RoadAwarenessViewModel.analyzeAreaPlaceImpl(place: SearchPlaceResult) {
  val radius = _uiState.value.settings.areaExitsRadiusMeters
  if (place.isArea) return runAreaAnalysis(place.point, radius, place.areaRings)
  areaJob?.cancel()
  areaRunId++
  updateArea { copy(isLoading = true, error = null, analysis = null, spots = emptyList(), selectedExitId = null, selectedSpotRank = null) }
  areaJob =
    viewModelScope.launch {
      val ring = overpassDataSource.fetchEnclosingArea(place.point)
      ensureActive()
      if (ring != null) runAreaAnalysis(com.example.domain.PolygonArea(ring).center, radius, ring)
      else runAreaAnalysis(place.point, com.example.domain.AreaShapes.pointRadius(radius), null)
    }
}

internal fun RoadAwarenessViewModel.startAreaDrawImpl() {
  areaJob?.cancel()
  areaRunId++
  updateArea {
    copy(
      drawPoints = emptyList(), polygon = null, isLoading = false, error = null, analysis = null,
      spots = emptyList(), selectedExitId = null, selectedSpotRank = null,
    )
  }
}

internal fun RoadAwarenessViewModel.analyzeAreaDrawImpl() {
  val pts = _uiState.value.areaExits?.drawPoints?.takeIf { it.size >= 3 } ?: return
  runAreaAnalysis(com.example.domain.PolygonArea(listOf(pts)).center, _uiState.value.settings.areaExitsRadiusMeters, listOf(pts))
}

/** Tap an exit to rank spots for it; tap it again to go back to the mean over all exits. */
internal fun RoadAwarenessViewModel.selectAreaExitImpl(id: Int?) {
  _uiState.update { st ->
    val a = st.areaExits ?: return@update st
    val analysis = a.analysis ?: return@update st
    val sel = if (id == a.selectedExitId) null else id
    st.copy(areaExits = a.copy(selectedExitId = sel, selectedSpotRank = null, spots = analysis.topSpots(sel)))
  }
}

internal fun RoadAwarenessViewModel.selectAreaSpotImpl(rank: Int?) {
  _uiState.update { st -> st.areaExits?.let { st.copy(areaExits = it.copy(selectedSpotRank = rank)) } ?: st }
}

/** Closing also leaves draw mode. */
internal fun RoadAwarenessViewModel.closeAreaImpl() {
  areaJob?.cancel()
  areaSearchJob?.cancel()
  if (_uiState.value.areaExits == null) return
  _uiState.update { it.copy(areaExits = null) }
  if (followBeforeArea) recenter()
}
