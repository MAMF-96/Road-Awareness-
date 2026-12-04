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

internal fun RoadAwarenessViewModel.updateSearchQueryImpl(query: String) {
  _uiState.update { it.copy(searchQuery = query) }
  val trimmed = query.trim()
  if (trimmed.isEmpty()) {
    searchJob?.cancel()
    _uiState.update {
      it.copy(localFoundResults = emptyList(), searchResults = emptyList(), searchResultsOffline = false, isSearchingPlaces = false, searchFailed = false)
    }
    return
  }
  // Local index only while typing. Online (Nominatim) runs on the search key: its usage
  // policy forbids autocomplete on the public server.
  runLocalSearchNow(trimmed)
}

internal fun RoadAwarenessViewModel.setSearchScopeImpl(scope: SearchScope) {
  if (_uiState.value.searchScope == scope) return
  _uiState.update { it.copy(searchScope = scope) }
  val trimmed = _uiState.value.searchQuery.trim()
  if (trimmed.isNotEmpty()) {
    if (scope == SearchScope.ON_MY_ROAD) {
      searchJob?.cancel()
      _uiState.update { it.copy(isSearchingPlaces = false) }
      runLocalSearchNow(trimmed)
    } else {
      executeSearch()
    }
  }
}

internal fun RoadAwarenessViewModel.selectRecentSearchQueryImpl(query: String) {
  _uiState.update { it.copy(searchQuery = query) }
  executeSearch()
}

internal fun RoadAwarenessViewModel.runLocalSearchNow(query: String) {
  val snap = roadGraphRepository.currentSnapshot()
  val state = _uiState.value
  val matched = state.matchResult.primary ?: state.offRoadState.selectedCandidate?.candidate
  val locPt = state.location?.point
  val heading = state.location?.headingDeg
  val mode = state.travelMode
  val timeline = state.timelineEntries
  val crumbs = synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.toList() }

  searchJob?.cancel()
  // Spinner while the local index runs, so a slow search never shows "No matching places".
  _uiState.update { it.copy(isSearchingPlaces = true, searchFailed = false) }
  searchJob =
    viewModelScope.launch {
     try {
      val localHits =
        boundedLocalSearch {
          LocalRoadSearchIndex.searchLocal(
            query = query,
            graph = snap.graph,
            pois = snap.pois,
            matched = matched,
            locationPoint = locPt,
            headingDeg = heading,
            trailingBreadcrumbs = crumbs,
            mode = mode,
            timelineEntries = timeline,
          )
        }
      _uiState.update { it.copy(localFoundResults = localHits, isSearchingPlaces = false) }
     } finally {
      clearSpinnerIfCurrent()
     }
    }
}

/** Safety net: any exit of a search job (exception, cancel with no successor) turns the spinner off. */
internal suspend fun RoadAwarenessViewModel.clearSpinnerIfCurrent() {
  // A newer search replaced this job and owns the flag.
  if (searchJob === currentCoroutineContext()[Job] || searchJob?.isActive != true) {
    _uiState.update { it.copy(isSearchingPlaces = false) }
  }
}

/**
 * Local road search off the main thread with a hard time cap: on a big graph it could run for
 * many seconds and the sheet showed a spinner forever. Not a child of the caller, so the cap
 * is not held up by the CPU-bound search finishing.
 */
internal suspend fun RoadAwarenessViewModel.boundedLocalSearch(block: () -> List<FoundRoadMatch>): List<FoundRoadMatch> {
  val job = viewModelScope.async(Dispatchers.Default) { runCatching(block).getOrElse { Log.w("SearchData", "Local search failed: ${it.message}"); emptyList() } }
  return withTimeoutOrNull(LOCAL_SEARCH_TIMEOUT_MS) { job.await() }
    ?: run {
      job.cancel()
      Log.w("SearchData", "Local search took over ${LOCAL_SEARCH_TIMEOUT_MS} ms")
      emptyList()
    }
}

internal fun RoadAwarenessViewModel.executeSearchImpl() {
  val query = _uiState.value.searchQuery.trim()
  if (query.isEmpty()) return
  viewModelScope.launch { settingsRepo.addRecentSearch(query) }

  val stateSnapshot = _uiState.value
  val snap = roadGraphRepository.currentSnapshot()
  val matched = stateSnapshot.matchResult.primary ?: stateSnapshot.offRoadState.selectedCandidate?.candidate
  val activeOrigin = stateSnapshot.location?.point
  val activeHeading = stateSnapshot.location?.headingDeg
  val biasPoint = activeOrigin ?: GeoPoint(0.0, 0.0)
  val mode = stateSnapshot.travelMode
  val timeline = stateSnapshot.timelineEntries
  val crumbs = synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.toList() }

  searchJob?.cancel()
  _uiState.update { it.copy(isSearchingPlaces = true, searchFailed = false) }
  searchJob =
    viewModelScope.launch {
     try {
      val localHits =
        boundedLocalSearch {
          LocalRoadSearchIndex.searchLocal(
            query = query,
            graph = snap.graph,
            pois = snap.pois,
            matched = matched,
            locationPoint = activeOrigin,
            headingDeg = activeHeading,
            trailingBreadcrumbs = crumbs,
            mode = mode,
            timelineEntries = timeline,
          )
        }

      if (_uiState.value.searchScope == SearchScope.ON_MY_ROAD) {
        _uiState.update { it.copy(isSearchingPlaces = false, localFoundResults = localHits) }
        return@launch
      }

      _uiState.update {
        it.copy(isSearchingPlaces = true, searchResults = emptyList(), searchResultsOffline = false, localFoundResults = localHits)
      }
      val result = searchService.searchPlaces(query, biasPoint, limit = 8)
      if (result.isFailure) Log.w("SearchData", "Online search failed: ${result.exceptionOrNull()?.message}")
      // Online failed or found nothing: names from the downloaded offline areas (no network; never throws).
      val offline =
        if (result.getOrNull().isNullOrEmpty()) offlineNameSearch.search(query, activeOrigin, limit = 8) else emptyList()
      val choice = com.example.data.offline.search.OfflineNameSearch.chooseSearchResults(result, offline)
      if (choice.offline || choice.failed) {
        _uiState.update {
          it.copy(
            isSearchingPlaces = false,
            searchResults = choice.results,
            searchResultsOffline = choice.offline,
            searchFailed = choice.failed,
          )
        }
        return@launch
      }
      val places = choice.results
      if (activeOrigin == null) {
        _uiState.update {
          it.copy(
            isSearchingPlaces = false,
            searchResults = places.map { item -> item.copy(distanceMeters = null, distanceKind = DistanceKind.UNAVAILABLE) },
          )
        }
        return@launch
      }
      _uiState.update { it.copy(isSearchingPlaces = false, searchResults = places) }
      if (places.isEmpty()) return@launch

      // Compute road distances for all visible results in ONE Valhalla matrix request
      val matrix = routingService.computeDistanceMatrix(activeOrigin, places.map { it.point }, mode)
      _uiState.update { state ->
        state.copy(
          searchResults =
            state.searchResults.mapIndexed { idx, item ->
              val distRes = matrix.getOrNull(idx)
              if (distRes != null) {
                item.copy(
                  distanceMeters = distRes.distanceMeters,
                  distanceKind = distRes.kind,
                )
              } else {
                item.copy(distanceMeters = null, distanceKind = DistanceKind.UNAVAILABLE)
              }
            },
        )
      }
     } finally {
      clearSpinnerIfCurrent()
     }
    }
}

internal fun RoadAwarenessViewModel.selectFoundRoadMatchImpl(match: FoundRoadMatch) {
  if (_uiState.value.isRoutingToFoundRoad) {
    clearActiveRoute()
  }
  _uiState.update { state ->
    val nextIdx = match.matchedFeatureIndex ?: state.selectedFeatureIndex
    state.copy(
      activeFoundRoad = match,
      isSearchOpen = false,
      selectedPinId = null,
      selectedFeatureIndex = nextIdx,
    )
  }
  // Everywhere: a picked local hit is a chosen place like an online one, so it goes to Pins
  // (typing shows only local hits since online search moved to the search key).
  if (_uiState.value.searchScope == SearchScope.EVERYWHERE) {
    val place = match.toSearchPlaceResult()
    viewModelScope.launch { savedPinRepository.addOrUpdatePin(place) }
  }
}

internal fun RoadAwarenessViewModel.clearFoundRoadMatchImpl() {
  if (_uiState.value.isRoutingToFoundRoad) {
    clearActiveRoute()
  }
  _uiState.update { it.copy(activeFoundRoad = null) }
}

internal fun RoadAwarenessViewModel.focusOverviewOnFoundRoadImpl() {
  if (_uiState.value.activeFoundRoad == null) return
  toggleOverviewMode(true)
}

internal fun RoadAwarenessViewModel.toggleRouteToFoundRoadImpl() {
  if (_uiState.value.isRoutingToFoundRoad) {
    clearActiveRoute()
    return
  }
  val found = _uiState.value.activeFoundRoad ?: return
  val origin = _uiState.value.location?.point ?: return
  val mode = _uiState.value.travelMode

  routeJob?.cancel()
  routeJob =
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          activeRoutePinId = null,
          isRoutingToFoundRoad = true,
          isLoadingRoute = true,
          explicitRoute = null,
        )
      }
      val route =
        routingService.computeRoute(
          origin = origin,
          destination = found.entryPoint,
          mode = mode,
          includeGeometry = true,
        )
      val valid = route.takeIf { r -> r.isAvailable && r.polyline.isNotEmpty() }
      _uiState.update {
        it.copy(
          explicitRoute = valid,
          isRoutingToFoundRoad = valid != null,
          isLoadingRoute = false,
        )
      }
    }
}

internal fun RoadAwarenessViewModel.selectSearchPlaceImpl(place: SearchPlaceResult) {
  viewModelScope.launch {
    val saved = savedPinRepository.addOrUpdatePin(place)
    if (place.distanceKind != DistanceKind.LOADING) {
      pinDistanceCache[saved.id] =
        MatrixDistanceResult(
          distanceMeters = place.distanceMeters,
          kind = place.distanceKind,
        )
    }
    _uiState.update {
      it.copy(
        isSearchOpen = false,
        isFollowingUser = false,
        focusedPin = saved,
        focusPinSignal = it.focusPinSignal + 1,
        selectedPinId = null,
      )
    }
    publishSavedPins()
    if (place.distanceKind == DistanceKind.LOADING || place.distanceMeters == null) {
      refreshSavedPinsDistances(force = true)
    }
  }
}
