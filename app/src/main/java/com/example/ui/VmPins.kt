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

internal fun RoadAwarenessViewModel.openPinsSheetImpl(open: Boolean) {
  _uiState.update { it.copy(isPinsSheetOpen = open) }
  if (open && rawSavedPins.isNotEmpty()) {
    refreshSavedPinsDistances(force = false)
  }
}

internal fun RoadAwarenessViewModel.selectPinForCalloutImpl(pinId: Long?) {
  _uiState.update { it.copy(selectedPinId = pinId) }
}

internal fun RoadAwarenessViewModel.focusOnPinImpl(pin: SavedPin) {
  _uiState.update {
    it.copy(
      isPinsSheetOpen = false,
      isFollowingUser = false,
      focusedPin = pin,
      focusPinSignal = it.focusPinSignal + 1,
      selectedPinId = pin.id,
    )
  }
}

internal fun RoadAwarenessViewModel.togglePinSortOrderImpl() {
  _uiState.update {
    val next =
      if (it.pinSortOrder == PinSortOrder.NEAREST) PinSortOrder.NEWEST
      else PinSortOrder.NEAREST
    it.copy(pinSortOrder = next)
  }
  publishSavedPins()
}

internal fun RoadAwarenessViewModel.routeToPinImpl(pinId: Long, forceRecompute: Boolean) {
  if (!forceRecompute && _uiState.value.activeRoutePinId == pinId) {
    clearActiveRoute()
    return
  }
  val pin = _uiState.value.savedPins.firstOrNull { it.id == pinId } ?: return
  val origin = _uiState.value.location?.point ?: return
  val mode = _uiState.value.travelMode

  routeJob?.cancel()
  routeJob =
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          activeRoutePinId = pinId,
          isRoutingToFoundRoad = false,
          isLoadingRoute = true,
          explicitRoute = if (forceRecompute) it.explicitRoute else null,
        )
      }
      val route =
        routingService.computeRoute(
          origin = origin,
          destination = pin.point,
          mode = mode,
          includeGeometry = true,
        )
      val valid = route.takeIf { r -> r.isAvailable && r.polyline.isNotEmpty() }
      _uiState.update {
        it.copy(
          explicitRoute = valid,
          activeRoutePinId = if (valid != null) pinId else null,
          isLoadingRoute = false,
        )
      }
    }
}

internal fun RoadAwarenessViewModel.clearActiveRouteImpl() {
  routeJob?.cancel()
  _uiState.update {
    it.copy(
      activeRoutePinId = null,
      isRoutingToFoundRoad = false,
      explicitRoute = null,
      isLoadingRoute = false,
    )
  }
}

internal fun RoadAwarenessViewModel.removePinImpl(pinId: Long) {
  if (_uiState.value.activeRoutePinId == pinId) {
    clearActiveRoute()
  }
  _uiState.update {
    it.copy(selectedPinId = if (it.selectedPinId == pinId) null else it.selectedPinId)
  }
  viewModelScope.launch { savedPinRepository.removePin(pinId) }
}

internal fun RoadAwarenessViewModel.clearAllPinsImpl() {
  clearActiveRoute()
  _uiState.update {
    it.copy(
      selectedPinId = null,
      isPinsSheetOpen = false,
    )
  }
  viewModelScope.launch { savedPinRepository.clearAll() }
}

internal fun RoadAwarenessViewModel.publishSavedPins() {
  val sortOrder = _uiState.value.pinSortOrder
  val enriched =
    rawSavedPins.map { pin ->
      val cached = pinDistanceCache[pin.id]
      if (cached != null) {
        pin.copy(distanceMeters = cached.distanceMeters, distanceKind = cached.kind)
      } else {
        pin
      }
    }
  val sorted =
    when (sortOrder) {
      PinSortOrder.NEAREST ->
        enriched.sortedWith(
          compareBy<SavedPin> { it.distanceMeters ?: Double.MAX_VALUE }
            .thenByDescending { it.createdAtMs },
        )
      PinSortOrder.NEWEST -> enriched.sortedByDescending { it.createdAtMs }
    }
  _uiState.update { state ->
    val validSelected = state.selectedPinId?.takeIf { id -> sorted.any { it.id == id } }
    val validRoute = state.activeRoutePinId?.takeIf { id -> sorted.any { it.id == id } }
    state.copy(
      savedPins = sorted,
      selectedPinId = validSelected,
      activeRoutePinId = validRoute,
      explicitRoute = if (validRoute != null) state.explicitRoute else null,
    )
  }
}

internal fun RoadAwarenessViewModel.ensurePinsRefreshTicker() {
  if (pinsTickerJob?.isActive == true) return
  pinsTickerJob =
    viewModelScope.launch {
      while (rawSavedPins.isNotEmpty()) {
        delay(15_000L)
        if (rawSavedPins.isEmpty()) break
        refreshSavedPinsDistances(force = false)
      }
    }
}

internal fun RoadAwarenessViewModel.refreshSavedPinsDistances(force: Boolean) {
  val pins = rawSavedPins
  if (pins.isEmpty()) return
  val origin = _uiState.value.location?.point ?: return
  val mode = _uiState.value.travelMode
  val now = System.currentTimeMillis()
  val elapsed = now - lastPinsMatrixAtMs
  val moved = lastPinsMatrixOrigin?.let { GeoMath.haversineMeters(it, origin) } ?: Double.MAX_VALUE
  val modeChanged = lastPinsMatrixMode != mode
  val hasUnresolved = pins.any { !pinDistanceCache.containsKey(it.id) }

  if (!force && !hasUnresolved && !modeChanged && moved <= 50.0) {
    return
  }
  if (!force && elapsed < 3_000L && !modeChanged && !hasUnresolved) {
    return
  }

  pinsMatrixJob?.cancel()
  pinsMatrixJob =
    viewModelScope.launch {
      lastPinsMatrixOrigin = origin
      lastPinsMatrixMode = mode
      lastPinsMatrixAtMs = System.currentTimeMillis()
      val matrix = routingService.computeDistanceMatrix(origin, pins.map { it.point }, mode)
      pins.forEachIndexed { idx, pin ->
        val res = matrix.getOrNull(idx)
        if (res != null) {
          pinDistanceCache[pin.id] = res
        }
      }
      publishSavedPins()
    }
}
