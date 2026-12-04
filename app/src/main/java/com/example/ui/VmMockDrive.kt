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

internal fun RoadAwarenessViewModel.setMockModeEnabledImpl(enabled: Boolean) {
  if (!DevMode.isOn) return
  userTouchedInspectorOrMock = true
  if (!enabled) {
    pauseSimulateDrive()
  }
  _uiState.update {
    it.copy(
      isMockModeActive = enabled,
      simulationStatusMessage = if (!enabled) null else it.simulationStatusMessage,
    )
  }
  locationTracker.setMockMode(enabled)
  recordPositionSource(if (enabled) "MOCK_ENABLED" else "LIVE_ENABLED")
  ensureJitterLoop()
  viewModelScope.launch { settingsRepo.setMockLocationEnabled(enabled) }
}

internal fun RoadAwarenessViewModel.onMockHeadingChangedImpl(headingDeg: Double) {
  if (!DevMode.isOn) return
  pauseSimulateDrive()
  userTouchedInspectorOrMock = true
  val wasMock = _uiState.value.isMockModeActive
  if (!wasMock) {
    _uiState.update { it.copy(isMockModeActive = true) }
    viewModelScope.launch { settingsRepo.setMockLocationEnabled(true) }
  }
  locationTracker.updateMockHeading(headingDeg, enforceMock = true)
  recordPositionSource("MOCK_HEADING")
  ensureJitterLoop()
  mockHeadingSaveJob?.cancel()
  mockHeadingSaveJob = viewModelScope.launch {
    delay(180L)
    settingsRepo.setLastMockHeading(headingDeg)
  }
}

internal fun RoadAwarenessViewModel.snapHeadingToMatchedRoadImpl() {
  if (!DevMode.isOn) return
  val primary =
    _uiState.value.matchResult.primary
      ?: _uiState.value.offRoadState.selectedCandidate?.candidate
      ?: return
  val pts = primary.way.points
  if (pts.size < 2) return
  val idx = primary.segmentIndex.coerceIn(0, pts.lastIndex - 1)
  val rawBearing = GeoMath.bearingDeg(pts[idx], pts[idx + 1])
  val aligned = if (primary.forwardAlongWay) rawBearing else (rawBearing + 180.0) % 360.0
  onMockHeadingChanged(aligned)
}

internal fun RoadAwarenessViewModel.stepMockAlongRoadImpl(deltaMeters: Double) {
  if (!DevMode.isOn) return
  pauseSimulateDrive()
  userTouchedInspectorOrMock = true
  if (!_uiState.value.isMockModeActive) {
    setMockModeEnabled(true)
  }
  val basePt = locationTracker.getBaseMockPoint() ?: return
  val baseHdg = locationTracker.getBaseMockHeadingDeg()
  val mode = _uiState.value.travelMode
  val matchedPrimary = _uiState.value.matchResult.primary
  val prefBranch = _uiState.value.selectedSimulationBranchWayId
  viewModelScope.launch(pipelineDispatcher) {
    val res =
      RoadGeometryStepper.stepAlongRoad(
        graph = roadGraphRepository.currentSnapshot().graph,
        matched = matchedPrimary,
        currentPoint = basePt,
        currentHeadingDeg = baseHdg,
        deltaMeters = deltaMeters,
        mode = mode,
        preferredBranchWayId = prefBranch,
      )
    _uiState.update {
      it.copy(
        selectedSimulationBranchWayId = if (res.consumedPreferredBranch) null else it.selectedSimulationBranchWayId,
        simulationStatusMessage = if (res.hitDeadEnd && deltaMeters > 0.0) "Stopped at dead end" else null,
      )
    }
    locationTracker.updateMockLocation(res.point, res.headingDeg)
    recordPositionSource("MOCK_STEP(${deltaMeters.toInt()}m)")
    settingsRepo.setLastMockState(res.point.lat, res.point.lon, res.headingDeg)
  }
}

internal fun RoadAwarenessViewModel.toggleSimulateDriveImpl() {
  if (!DevMode.isOn) return
  if (_uiState.value.isSimulatingDrive) {
    pauseSimulateDrive()
    return
  }
  userTouchedInspectorOrMock = true
  if (!_uiState.value.isMockModeActive) {
    setMockModeEnabled(true)
  }
  val initialMockPt = locationTracker.getBaseMockPoint() ?: return
  jitterJob?.cancel()
  jitterJob = null
  _uiState.update {
    it.copy(
      isSimulatingDrive = true,
      simulationStatusMessage = null,
      displayLocationPoint = initialMockPt,
      displayHeadingDeg = locationTracker.getBaseMockHeadingDeg(),
    )
  }
  simulateDriveJob?.cancel()
  simulateDriveJob =
    viewModelScope.launch(Dispatchers.Default) {
      while (isActive && _uiState.value.isSimulatingDrive && _uiState.value.isMockModeActive) {
        val speedKmh = _uiState.value.mockSpeedKmh
        if (speedKmh <= 0.1) {
          delay(250L)
          continue
        }
        val speedMps = speedKmh / 3.6
        val mode = _uiState.value.travelMode
        val startPt = locationTracker.getBaseMockPoint() ?: break
        val startHdg = locationTracker.getBaseMockHeadingDeg()
        val prefWayId = _uiState.value.selectedSimulationBranchWayId
        val stepRes =
          RoadGeometryStepper.stepAlongRoad(
            graph = roadGraphRepository.currentSnapshot().graph,
            matched = _uiState.value.matchResult.primary,
            currentPoint = startPt,
            currentHeadingDeg = startHdg,
            deltaMeters = speedMps * 1.0,
            mode = mode,
            preferredBranchWayId = prefWayId,
          )

        if (stepRes.hitDeadEnd && stepRes.movedMeters < 0.05) {
          _uiState.update {
            it.copy(
              isSimulatingDrive = false,
              simulationStatusMessage = "Stopped at dead end",
              displayLocationPoint = null,
              displayHeadingDeg = null,
            )
          }
          ensureJitterLoop()
          break
        }

        val frames = 20
        for (frame in 1 until frames) {
          delay(50L)
          if (!isActive || !_uiState.value.isSimulatingDrive) break
          val frac = frame.toDouble() / frames.toDouble()
          val interpPt = RoadGeometryStepper.interpolatePoint(startPt, stepRes.point, frac)
          val interpHdg = RoadGeometryStepper.interpolateHeadingDeg(startHdg, stepRes.headingDeg, frac)
          _uiState.update {
            it.copy(
              displayLocationPoint = interpPt,
              displayHeadingDeg = interpHdg,
            )
          }
        }
        if (!isActive || !_uiState.value.isSimulatingDrive) break
        delay(50L)

        _uiState.update {
          it.copy(
            displayLocationPoint = null,
            displayHeadingDeg = null,
            selectedSimulationBranchWayId =
              if (stepRes.consumedPreferredBranch) null else it.selectedSimulationBranchWayId,
            simulationStatusMessage = if (stepRes.hitDeadEnd) "Stopped at dead end" else null,
          )
        }
        locationTracker.updateMockLocation(stepRes.point, stepRes.headingDeg)
        recordPositionSource("MOCK_SIM")
        viewModelScope.launch {
          settingsRepo.setLastMockState(stepRes.point.lat, stepRes.point.lon, stepRes.headingDeg)
        }
        if (stepRes.hitDeadEnd) {
          _uiState.update { it.copy(isSimulatingDrive = false) }
          ensureJitterLoop()
          break
        }
      }
    }
}

internal fun RoadAwarenessViewModel.pauseSimulateDriveImpl(reason: String?) {
  val wasSimulating = _uiState.value.isSimulatingDrive || simulateDriveJob?.isActive == true
  val midPt = _uiState.value.displayLocationPoint
  val midHdg = _uiState.value.displayHeadingDeg
  simulateDriveJob?.cancel()
  simulateDriveJob = null
  if (wasSimulating) {
    _uiState.update {
      it.copy(
        isSimulatingDrive = false,
        displayLocationPoint = null,
        displayHeadingDeg = null,
        simulationStatusMessage = reason ?: it.simulationStatusMessage,
      )
    }
    if (midPt != null && _uiState.value.isMockModeActive) {
      val hdg = midHdg ?: locationTracker.getBaseMockHeadingDeg()
      locationTracker.updateMockLocation(midPt, hdg)
      viewModelScope.launch { settingsRepo.setLastMockState(midPt.lat, midPt.lon, hdg) }
    }
    ensureJitterLoop()
  }
}

internal fun RoadAwarenessViewModel.setMockSpeedKmhImpl(speedKmh: Double) {
  if (!DevMode.isOn) return
  val clamped = speedKmh.coerceIn(0.0, 120.0)
  userTouchedInspectorOrMock = true
  _uiState.update { it.copy(mockSpeedKmh = clamped) }
  locationTracker.setMockSpeedKmh(clamped)
  mockSpeedSaveJob?.cancel()
  mockSpeedSaveJob = viewModelScope.launch {
    delay(180L)
    settingsRepo.setMockSpeedKmh(clamped)
  }
}

internal fun RoadAwarenessViewModel.setMockAccuracyMetersImpl(accuracyMeters: Float) {
  if (!DevMode.isOn) return
  val clamped = accuracyMeters.coerceIn(3.0f, 50.0f)
  userTouchedInspectorOrMock = true
  _uiState.update { it.copy(mockAccuracyMeters = clamped) }
  locationTracker.setMockAccuracyMeters(clamped)
  mockAccuracySaveJob?.cancel()
  mockAccuracySaveJob = viewModelScope.launch {
    delay(180L)
    settingsRepo.setMockAccuracyMeters(clamped)
  }
}

internal fun RoadAwarenessViewModel.setMockJitterEnabledImpl(enabled: Boolean) {
  if (!DevMode.isOn) return
  userTouchedInspectorOrMock = true
  _uiState.update { it.copy(mockJitterEnabled = enabled) }
  locationTracker.setMockJitterEnabled(enabled)
  recordPositionSource(if (enabled) "MOCK_JITTER_ON" else "MOCK_JITTER_OFF")
  ensureJitterLoop()
  viewModelScope.launch { settingsRepo.setMockJitterEnabled(enabled) }
}

internal fun RoadAwarenessViewModel.ensureJitterLoop() {
  jitterJob?.cancel()
  jitterJob = null
  if (!DevMode.isOn) return
  val st = _uiState.value
  if (st.isMockModeActive && st.mockJitterEnabled && !st.isSimulatingDrive) {
    jitterJob =
      viewModelScope.launch {
        while (isActive) {
          delay(1_000L)
          val cur = _uiState.value
          if (!cur.isMockModeActive || !cur.mockJitterEnabled || cur.isSimulatingDrive) break
          locationTracker.refreshJitterSnapshot()
          recordPositionSource("MOCK_JITTER")
        }
      }
  }
}

internal fun RoadAwarenessViewModel.selectSimulationBranchImpl(wayId: Long) {
  if (!DevMode.isOn || !_uiState.value.isMockModeActive) return
  _uiState.update { state ->
    val next = if (state.selectedSimulationBranchWayId == wayId) null else wayId
    state.copy(selectedSimulationBranchWayId = next)
  }
}
