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

internal fun RoadAwarenessViewModel.saveTestSpotImpl(name: String, point: GeoPoint?, headingDeg: Double?, mode: TravelMode?) {
  if (!DevMode.isOn) return
  val pt = point ?: locationTracker.getBaseMockPoint() ?: return
  val hdg = ((headingDeg ?: locationTracker.getBaseMockHeadingDeg()) % 360.0 + 360.0) % 360.0
  val travelMode = mode ?: _uiState.value.travelMode
  val cleanName =
    name.trim().ifEmpty {
      String.format(Locale.US, "Spot %.4f, %.4f", pt.lat, pt.lon)
    }
  val newSpot =
    TestSpot(
      id = "spot_${System.currentTimeMillis()}_${_uiState.value.savedTestSpots.size}",
      name = cleanName,
      lat = pt.lat,
      lon = pt.lon,
      headingDeg = hdg,
      travelMode = travelMode,
      createdAtMs = System.currentTimeMillis(),
    )
  val updated = (listOf(newSpot) + _uiState.value.savedTestSpots).take(30)
  _uiState.update { it.copy(savedTestSpots = updated) }
  viewModelScope.launch { settingsRepo.setSavedTestSpots(updated) }
}

internal fun RoadAwarenessViewModel.saveCensusEntryAsSpotImpl(entry: FeatureCensusEntry, customName: String?) {
  if (!DevMode.isOn) return
  val label =
    customName?.trim()?.takeIf { it.isNotEmpty() }
      ?: "${entry.type.name.replace('_', ' ').lowercase(Locale.US)} (${entry.nearestDistanceMeters.toInt()}m)"
  saveTestSpot(
    name = label,
    point = entry.jumpPoint,
    headingDeg = entry.jumpHeadingDeg,
    mode = _uiState.value.travelMode,
  )
}

internal fun RoadAwarenessViewModel.loadTestSpotImpl(spot: TestSpot) {
  if (!DevMode.isOn) return
  pauseSimulateDrive()
  userTouchedInspectorOrMock = true
  selectedOffRoadWayId = null
  selectedOffRoadForwardOverride = null
  if (!_uiState.value.isMockModeActive) {
    _uiState.update { it.copy(isMockModeActive = true) }
    locationTracker.setMockMode(true)
    viewModelScope.launch { settingsRepo.setMockLocationEnabled(true) }
  }
  if (_uiState.value.travelMode != spot.travelMode) {
    _uiState.update { it.copy(travelMode = spot.travelMode, selectedFeatureIndex = 1) }
    viewModelScope.launch { settingsRepo.setTravelMode(spot.travelMode) }
  }
  val pt = GeoPoint(spot.lat, spot.lon)
  val heading = ((spot.headingDeg % 360.0) + 360.0) % 360.0
  synchronized(trackerLock) {
    featureTracker.reset()
    wayMatchHysteresis.reset()
  }
  previousMatchedWayId = null
  lastConfirmedRoadPoint = null
  synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.clear() }
  locationTracker.updateMockLocation(pt, heading)
  recordPositionSource("MOCK_SPOT(${spot.name.take(12)})")
  viewModelScope.launch { settingsRepo.setLastMockState(spot.lat, spot.lon, heading) }
  _uiState.update {
    it.copy(
      isFollowingUser = true,
      recenterSignal = it.recenterSignal + 1,
      simulationStatusMessage = null,
      lastConfirmedRoadName = null,
      tileFallbackRoad = null,
      roadNameSource = "none",
      hasConfirmedEmptyAhead = false,
    )
  }
  val snapshot =
    LocationSnapshot(
      point = pt,
      headingDeg = heading,
      speedMps = _uiState.value.mockSpeedKmh / 3.6,
      accuracyMeters = _uiState.value.mockAccuracyMeters,
      isMock = true,
      timestampMs = System.currentTimeMillis(),
      hasReliableHeading = true,
    )
  postLocationEvent(snapshot, forceFetch = true)
}

internal fun RoadAwarenessViewModel.deleteTestSpotImpl(spotId: String) {
  if (!DevMode.isOn) return
  val updated = _uiState.value.savedTestSpots.filterNot { it.id == spotId }
  _uiState.update { it.copy(savedTestSpots = updated) }
  viewModelScope.launch { settingsRepo.setSavedTestSpots(updated) }
}

internal fun RoadAwarenessViewModel.restoreDefaultTestSpotsImpl() {
  if (!DevMode.isOn) return
  val seeds =
    AppConfig.WORLDWIDE_SEED_TEST_SPOTS.map {
      TestSpot(
        id = it.id,
        name = it.name,
        lat = it.lat,
        lon = it.lon,
        headingDeg = it.headingDeg,
        travelMode = TravelMode.DRIVING,
        createdAtMs = 0L,
      )
    }
  val existing = _uiState.value.savedTestSpots
  val existingIds = existing.mapTo(HashSet()) { it.id }
  val restored = existing + seeds.filter { it.id !in existingIds }
  _uiState.update { it.copy(savedTestSpots = restored) }
  viewModelScope.launch { settingsRepo.setSavedTestSpots(restored) }
}
