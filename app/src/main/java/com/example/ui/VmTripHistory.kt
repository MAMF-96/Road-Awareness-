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

internal fun RoadAwarenessViewModel.setTripHistoryEnabledImpl(enabled: Boolean) {
  _uiState.update { it.copy(settings = it.settings.copy(tripHistoryEnabled = enabled)) }
  viewModelScope.launch { settingsRepo.setTripHistoryEnabled(enabled) }
  // Stop means stop: the part already checkpointed stays in the list, the rest is not kept.
  if (!enabled) {
    tripGen++
    tripRecorder.discard()
  }
}

internal fun RoadAwarenessViewModel.clearTripHistoryImpl() {
  tripGen++
  tripRecorder.discard()
  closeTripView(backToList = false)
  _uiState.update { it.copy(trips = emptyList()) }
  viewModelScope.launch(tripIo) { tripHistoryStore.clear() }
}

internal fun RoadAwarenessViewModel.deleteTripImpl(id: Long) {
  tripGen++
  if (tripRecorder.liveTripId == id) tripRecorder.discard()
  if (_uiState.value.viewedTrip?.id == id) closeTripView(backToList = true)
  _uiState.update { st -> st.copy(trips = st.trips.filter { it.id != id }) }
  viewModelScope.launch(tripIo) {
    val updated = tripHistoryStore.delete(id)
    _uiState.update { it.copy(trips = updated) }
  }
}

internal fun RoadAwarenessViewModel.openTripHistoryImpl(open: Boolean) {
  _uiState.update {
    it.copy(isTripHistoryOpen = open, isSettingsOpen = if (open) false else it.isSettingsOpen)
  }
}

/** Shows one trip on the map: pauses follow mode and fits the camera to the trail. */
internal fun RoadAwarenessViewModel.viewTripImpl(trip: com.example.data.local.TripRecord) {
  val st = _uiState.value
  if (st.viewedTrip == null) followBeforeTripView = st.isFollowingUser
  _uiState.update {
    it.copy(
      viewedTrip = trip,
      isTripHistoryOpen = false,
      isFollowingUser = false,
      isOverviewMode = false,
      tripFocusSignal = it.tripFocusSignal + 1,
    )
  }
  syncTrackingForegroundService()
}

/** Removes the trip from the map; restores follow mode if it was on before. */
internal fun RoadAwarenessViewModel.closeTripViewImpl(backToList: Boolean) {
  if (_uiState.value.viewedTrip == null) {
    if (backToList) openTripHistory(true)
    return
  }
  _uiState.update { it.copy(viewedTrip = null, isTripHistoryOpen = backToList) }
  if (followBeforeTripView) recenter()
}

/**
 * Feeds the trip recorder (only when the user enabled trip history). [matched] gives the snapped
 * point and street name; null means no road match (raw GPS point, street unchanged).
 */
internal fun RoadAwarenessViewModel.recordTripSample(snapshot: LocationSnapshot, matched: com.example.data.model.RoadCandidate?, useRawPoint: Boolean = false) {
  if (!_uiState.value.settings.tripHistoryEnabled) return
  val gen = tripGen
  val name = matched?.name
  val ar = name?.arabic
  val ended =
    tripRecorder.onSample(
      nowMs = snapshot.timestampMs,
      point = if (useRawPoint) snapshot.point else matched?.snappedPoint ?: snapshot.point,
      speedMps = snapshot.speedMps,
      nameEn = name?.english ?: name?.localPrimary?.takeIf { it != ar } ?: name?.ref,
      nameAr = ar,
    )
  if (ended != null && !_uiState.value.settings.homeAreaPromptDone) {
    _uiState.update { it.copy(showHomeAreaPrompt = true) }
  }
  val toSave =
    ended ?: run {
      if (snapshot.timestampMs - lastTripCheckpointMs < tripCheckpointMs) return@run null
      tripRecorder.snapshot()
    }
  if (toSave == null) return
  lastTripCheckpointMs = snapshot.timestampMs
  viewModelScope.launch(tripIo) {
    if (gen != tripGen) return@launch
    val updated = tripHistoryStore.upsert(toSave)
    _uiState.update { it.copy(trips = updated) }
  }
}
