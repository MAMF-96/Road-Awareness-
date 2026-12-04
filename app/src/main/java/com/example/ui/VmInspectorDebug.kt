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

internal fun RoadAwarenessViewModel.setInspectorOpenImpl(open: Boolean, openInHalf: Boolean) {
  if (!DevMode.isOn) return
  userTouchedInspectorOrMock = true
  _uiState.update {
    it.copy(
      isInspectorOpen = open,
      inspectorDetent =
        when {
          !open -> InspectorSheetDetent.COLLAPSED
          openInHalf -> InspectorSheetDetent.HALF
          else -> InspectorSheetDetent.HALF
        },
    )
  }
  if (open) {
    refreshCacheCount()
    refreshPipelineDiagnostics(force = true)
  }
  viewModelScope.launch { settingsRepo.setShowGraphInspector(open) }
}

internal fun RoadAwarenessViewModel.setInspectorDetentImpl(detent: InspectorSheetDetent) {
  _uiState.update { it.copy(inspectorDetent = detent) }
  if (detent == InspectorSheetDetent.FULL) {
    refreshCacheCount()
    refreshPipelineDiagnostics(force = true)
    scheduleLazyCensus(roadGraphRepository.currentSnapshot())
  }
}

internal fun RoadAwarenessViewModel.openInspectorToTestSpotsImpl() {
  if (!DevMode.isOn) return
  userTouchedInspectorOrMock = true
  _uiState.update {
    it.copy(
      isInspectorOpen = true,
      inspectorDetent = InspectorSheetDetent.FULL,
      inspectorScrollToSpotsSignal = it.inspectorScrollToSpotsSignal + 1,
    )
  }
  refreshCacheCount()
  refreshPipelineDiagnostics(force = true)
  viewModelScope.launch { settingsRepo.setShowGraphInspector(true) }
}

internal fun RoadAwarenessViewModel.toggleInspectorFromShortcutImpl(): Boolean {
  if (!DevMode.isOn) return false
  val nextOpen = !_uiState.value.isInspectorOpen
  setInspectorOpen(open = nextOpen, openInHalf = nextOpen)
  return nextOpen
}

internal fun RoadAwarenessViewModel.setDebugStatusFlagsImpl(poorGps: Boolean, offline: Boolean, uncertain: Boolean) {
  if (!DevMode.isOn) return
  val prevOffline = _uiState.value.debugOffline
  DebugNetworkSimulator.setOffline(offline)
  _uiState.update {
    it.copy(
      debugPoorGps = poorGps,
      debugOffline = offline,
      debugUncertain = uncertain,
      showOfflineChipAfter5s = if (offline) true else it.showOfflineChipAfter5s,
      isOfflineCached = if (offline && roadGraphRepository.currentSnapshot().graph.ways.isNotEmpty()) true else if (!offline && isNetworkOnline()) false else it.isOfflineCached,
    )
  }
  if (prevOffline != offline) {
    _uiState.value.location?.let { loc ->
      viewModelScope.launch(pipelineDispatcher) {
        startCorridorFetch(loc, _uiState.value.travelMode, forceFetch = false, debounceHeadingTurn = false)
      }
    }
  }
}

internal fun RoadAwarenessViewModel.setDebugNetworkSimulationImpl(blockOverpass: Boolean, blockTiles: Boolean, slowNetwork: Boolean, forceOverpassError: Int?) {
  if (!DevMode.isOn) return
  DebugNetworkSimulator.setBlockOverpass(blockOverpass)
  DebugNetworkSimulator.setBlockTiles(blockTiles)
  DebugNetworkSimulator.setSlowNetwork(slowNetwork)
  DebugNetworkSimulator.setForceOverpassError(forceOverpassError)
  _uiState.update {
    it.copy(
      debugBlockOverpass = blockOverpass,
      debugBlockTiles = blockTiles,
      debugSlowNetwork = slowNetwork,
      debugForceOverpassError = forceOverpassError,
    )
  }
}

internal fun RoadAwarenessViewModel.resetDebugOverridesImpl() {
  if (!DevMode.isOn) return
  val wasOfflineOrBlocked =
    _uiState.value.debugOffline ||
      _uiState.value.debugBlockOverpass ||
      _uiState.value.debugBlockTiles ||
      _uiState.value.debugForceOverpassError != null
  DebugNetworkSimulator.reset()
  _uiState.update {
    it.copy(
      debugPoorGps = false,
      debugOffline = false,
      debugUncertain = false,
      debugBlockOverpass = false,
      debugBlockTiles = false,
      debugSlowNetwork = false,
      debugForceOverpassError = null,
      showOfflineChipAfter5s = false,
    )
  }
  if (wasOfflineOrBlocked) {
    _uiState.value.location?.let { loc ->
      viewModelScope.launch(pipelineDispatcher) {
        startCorridorFetch(loc, _uiState.value.travelMode, forceFetch = false, debounceHeadingTurn = false)
      }
    }
  }
}

internal fun RoadAwarenessViewModel.testOverpassImpl() {
  if (!DevMode.isOn || testOverpassJob?.isActive == true) return
  val center =
    _uiState.value.location?.point
      ?: if (_uiState.value.isMockModeActive) locationTracker.getBaseMockPoint() else null
  if (center == null) return
  val mode = _uiState.value.travelMode
  testOverpassJob =
    viewModelScope.launch {
      _uiState.update { it.copy(isTestingOverpass = true) }
      val results =
        try {
          overpassDataSource.testAllEndpoints(center, mode)
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (t: Throwable) {
          Log.w("Overpass", "Debug endpoint check failed", t)
          emptyList()
        }
      _uiState.update {
        it.copy(
          isTestingOverpass = false,
          overpassTestResults = results,
        )
      }
      refreshPipelineDiagnostics()
    }
}

internal fun RoadAwarenessViewModel.pingOverpassImpl() {
  if (!DevMode.isOn || testOverpassJob?.isActive == true) return
  val center =
    _uiState.value.location?.point
      ?: if (_uiState.value.isMockModeActive) locationTracker.getBaseMockPoint() else null
  if (center == null) return
  testOverpassJob =
    viewModelScope.launch {
      _uiState.update { it.copy(isTestingOverpass = true) }
      val results =
        try {
          overpassDataSource.pingAllEndpoints(center)
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (t: Throwable) {
          Log.w("Overpass", "Debug endpoint check failed", t)
          emptyList()
        }
      _uiState.update {
        it.copy(
          isTestingOverpass = false,
          overpassTestResults = results,
        )
      }
      refreshPipelineDiagnostics()
    }
}

internal fun RoadAwarenessViewModel.onMapTappedInInspectorImpl(point: GeoPoint) {
  if (!DevMode.isOn || !_uiState.value.isMockModeActive) return
  pauseSimulateDrive()
  userTouchedInspectorOrMock = true
  synchronized(trackerLock) {
    featureTracker.reset()
    wayMatchHysteresis.reset()
  }
  previousMatchedWayId = null
  lastConfirmedRoadPoint = null
  synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.clear() }
  _uiState.update {
    it.copy(
      lastConfirmedRoadName = null,
      tileFallbackRoad = null,
      roadNameSource = "none",
      hasConfirmedEmptyAhead = false,
    )
  }
  val heading = locationTracker.getBaseMockHeadingDeg()
  locationTracker.updateMockLocation(point, heading)
  recordPositionSource("MOCK_TAP")
  viewModelScope.launch { settingsRepo.setLastMockState(point.lat, point.lon, heading) }
  val snapshot =
    LocationSnapshot(
      point = point,
      headingDeg = heading,
      speedMps = _uiState.value.mockSpeedKmh / 3.6,
      accuracyMeters = _uiState.value.mockAccuracyMeters,
      isMock = true,
      timestampMs = System.currentTimeMillis(),
      hasReliableHeading = true,
    )
  postLocationEvent(snapshot, forceFetch = true)
}

internal fun RoadAwarenessViewModel.setDeveloperOrientationImpl(orientation: DeveloperOrientation) {
  if (!DevMode.isOn) return
  _uiState.update { it.copy(settings = it.settings.copy(developerOrientation = orientation)) }
  viewModelScope.launch { settingsRepo.setDeveloperOrientation(orientation) }
}

internal fun RoadAwarenessViewModel.setLandscapePanelSideImpl(side: LandscapePanelSide) {
  _uiState.update { it.copy(settings = it.settings.copy(landscapePanelSide = side)) }
  viewModelScope.launch { settingsRepo.setLandscapePanelSide(side) }
}

internal fun RoadAwarenessViewModel.jumpToCensusFeatureImpl(entry: FeatureCensusEntry) {
  if (!DevMode.isOn) return
  pauseSimulateDrive()
  userTouchedInspectorOrMock = true
  selectedOffRoadWayId = null
  selectedOffRoadForwardOverride = null
  if (!_uiState.value.isMockModeActive) {
    setMockModeEnabled(true)
  }
  synchronized(trackerLock) {
    featureTracker.reset()
    wayMatchHysteresis.reset()
  }
  previousMatchedWayId = null
  lastConfirmedRoadPoint = null
  synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.clear() }
  _uiState.update {
    it.copy(
      lastConfirmedRoadName = null,
      tileFallbackRoad = null,
      roadNameSource = "none",
      hasConfirmedEmptyAhead = false,
    )
  }
  locationTracker.updateMockLocation(entry.jumpPoint, entry.jumpHeadingDeg)
  recordPositionSource("MOCK_JUMP")
  viewModelScope.launch {
    settingsRepo.setLastMockState(entry.jumpPoint.lat, entry.jumpPoint.lon, entry.jumpHeadingDeg)
  }
  _uiState.update { it.copy(isFollowingUser = true, recenterSignal = it.recenterSignal + 1) }
}
