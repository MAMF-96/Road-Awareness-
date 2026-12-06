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

internal const val LOCAL_SEARCH_TIMEOUT_MS = 5_000L

class RoadAwarenessViewModel(application: Application) : AndroidViewModel(application) {
  private val db = RoadAwarenessDatabase.getInstance(application)
  internal val overpassDataSource = OverpassMapDataSource(db.corridorCacheDao())
  internal val highwayPoiSource = com.example.data.remote.HighwayPoiSource(db.corridorCacheDao())
  @Volatile internal var highwayPois: List<com.example.data.model.PoiItem> = emptyList()
  @Volatile internal var highwayPoiCells: List<Pair<Int, Int>> = emptyList()
  internal var highwayPoiJob: Job? = null
  // One TileRoadGraphSource per process (shared with offline-area downloads, so one codec owns the tile dirs).
  private val offlineRegions = com.example.data.offline.OfflineRegionManager.getInstance(application)
  internal val tileDataSource: TileRoadGraphSource = offlineRegions.tileSource
  internal val searchService: SearchService = NominatimSearchService()
  internal val offlineNameSearch by lazy {
    com.example.data.offline.search.OfflineNameSearch(
      com.example.data.offline.search.OfflineSearchDatabase.getInstance(application).dao()
    )
  }
  internal val routingService: RoutingService = ValhallaRoutingService()
  internal val settingsRepo = SettingsRepository(application)
  internal val savedPinRepository = SavedPinRepository(db.savedPinDao())
  internal val locationTracker = LocationTracker(application)
  internal val ttsAnnouncer = ArabicTtsAnnouncer(application)

  internal val _uiState = MutableStateFlow(RoadHudUiState())
  val uiState: StateFlow<RoadHudUiState> = _uiState.asStateFlow()

  @OptIn(ExperimentalCoroutinesApi::class)
  internal val pipelineDispatcher = Dispatchers.Default.limitedParallelism(1)
  private val locationChannel = Channel<Pair<LocationSnapshot, Boolean>>(Channel.CONFLATED)

  internal val roadGraphRepository = RoadGraphRepository()
  @Volatile internal var overpassFailedForArea: Boolean = false
  @Volatile internal var tileFailedForArea: Boolean = false

  internal var lastFetchCenter: GeoPoint? = null
  internal var lastFetchHeading: Double? = null
  internal var lastFetchMode: TravelMode? = null
  private var lastSavedLivePoint: GeoPoint? = null
  @Volatile internal var previousMatchedWayId: Long? = null
  @Volatile internal var selectedOffRoadWayId: Long? = null
  @Volatile internal var selectedOffRoadForwardOverride: Boolean? = null

  internal val pinDistanceCache = mutableMapOf<Long, MatrixDistanceResult>()
  @Volatile internal var rawSavedPins: List<SavedPin> = emptyList()
  internal var lastPinsMatrixOrigin: GeoPoint? = null
  internal var lastPinsMatrixMode: TravelMode? = null
  internal var lastPinsMatrixAtMs: Long = 0L

  internal var tileFetchJob: Job? = null
  internal var overpassFetchJob: Job? = null
  internal var statusTimingJob: Job? = null
  internal var retryFetchJob: Job? = null
  internal var analyzeJob: Job? = null
  internal val analyzeLock = Any()

  // A throw in analysis / tile / Overpass code must not kill the app on the road; log it and keep tracking.
  internal val backgroundErrorHandler = CoroutineExceptionHandler { _, t ->
    Log.e("RoadPipeline", "Background job failed", t)
    CrashDiagnostics.recordNonFatal(getApplication(), t)
    // Don't leave a spinner up for a job that died; the next fix or fetch starts over.
    _uiState.update { it.copy(isLoadingGraph = false, isUpdatingStaleData = false, isLoadingAhead = false) }
  }

  /** Pipeline state (match/fetch/fallback fields) has one owner: the pipeline thread. Hop there from Main/IO/Default. */
  internal fun postToPipeline(block: () -> Unit) {
    viewModelScope.launch(pipelineDispatcher + backgroundErrorHandler) { block() }
  }
  internal var censusJob: Job? = null
  internal var searchJob: Job? = null
  internal var routeJob: Job? = null
  internal var pinsMatrixJob: Job? = null
  private var liveMapIngestJob: Job? = null
  internal var pinsTickerJob: Job? = null
  private var lastProcessedLivePoint: GeoPoint? = null
  internal var diagnosticsJob: Job? = null
  @Volatile internal var lastDiagnosticsRefreshMs: Long = 0L
  internal var testOverpassJob: Job? = null
  internal var simulateDriveJob: Job? = null
  internal var jitterJob: Job? = null
  internal var mockHeadingSaveJob: Job? = null
  internal var mockSpeedSaveJob: Job? = null
  internal var mockAccuracySaveJob: Job? = null
  private var initializedFromSettings = false
  internal var userTouchedInspectorOrMock = false

  internal var loadingOrFailureStartedMs: Long = 0L
  internal var offlineStartedMs: Long = 0L
  @Volatile internal var lastConfirmedRoadPoint: GeoPoint? = null
  internal var overpassAutoRetryCount: Int = 0
  internal var overpassAutoRetryCellKey: String? = null
  @Volatile internal var lastMapFeaturesQueriedCount: Int = 0
  @Volatile internal var lastFallbackTriggerPoint: GeoPoint? = null
  internal val trailingBreadcrumbs = ArrayDeque<GeoPoint>()
  internal var allTileLabelsVersion: Long = Long.MIN_VALUE
  internal var allTileLabelsCache: List<TileNameLabelRecord> = emptyList()
  private val positionSourceFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
  @Volatile internal var latestUnsnappedCount: Int = 0
  @Volatile internal var latestUnsnappedSamples: List<String> = emptyList()
  internal var aheadPrefetchJob: Job? = null
  @Volatile internal var lastAheadPrefetchKeys: Set<String> = emptySet()
  @Volatile internal var lastAheadPrefetchAtMs: Long = 0L

  internal val trackerLock = Any()
  internal val featureTracker = FeatureTracker()
  internal val wayMatchHysteresis = WayMatchHysteresis(useHmm = true)
  @Volatile internal var latestTrackerStats: String = "kept=0 add=0 drop=0(none) empty=0/2"
  @Volatile internal var updatingStartedAtMs: Long = 0L
  @Volatile private var lastActiveMovementAtMs: Long = System.currentTimeMillis()

  internal fun currentGraphSnapshot(): RoadGraphRepository.GraphSnapshot =
    roadGraphRepository.currentSnapshot()

  internal val sideOrdinalCounter = com.example.domain.SideOrdinalCounter()
  internal val passedTracker = com.example.domain.PassedStreetTracker()
  internal val roundaboutTracker = com.example.domain.RoundaboutTracker()
  // Written only on the pipeline thread; read from analysis (Default) and Main.
  @Volatile internal var odometerMeters = 0.0
  private var lastOdometerPoint: GeoPoint? = null

  private fun sideStreetsOf(
    features: List<com.example.data.model.RoadFeature>,
    timeline: List<com.example.data.model.AheadTimelineEntry>,
  ): List<com.example.domain.SideStreet> {
    val rows =
      com.example.ui.components.RoadLadderBuilder.buildLadder(
        features = features,
        timelineEntries = timeline,
        selectedFeatureIndex = 1,
        ladderOrder = com.example.data.model.LadderOrder.NEAREST_AT_TOP,
      ).rows
    return buildList {
      for (row in rows) {
        if (row.isLoadingContinues || row.isSlowRoadStretch) continue
        row.leftBranches.forEach {
          add(com.example.domain.SideStreet(RelativeDirection.LEFT, row.distanceMeters, com.example.domain.SideOrdinalCounter.nameKey(it.name), it.passByRelation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP))
        }
        row.rightBranches.forEach {
          add(com.example.domain.SideStreet(RelativeDirection.RIGHT, row.distanceMeters, com.example.domain.SideOrdinalCounter.nameKey(it.name), it.passByRelation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP))
        }
      }
    }
  }

  internal fun computeSideOrdinals(
    features: List<com.example.data.model.RoadFeature>,
    timeline: List<com.example.data.model.AheadTimelineEntry>,
  ): List<com.example.domain.SideOrdinal> =
    synchronized(sideOrdinalCounter) {
      sideOrdinalCounter.includeSlowLane = _uiState.value.settings.countSlowLaneStreets
      sideOrdinalCounter.update(odometerMeters, sideStreetsOf(features, timeline))
    }

  /** Whole-road header toggle: count streets reached only via the slow lane, or skip them. */
  fun setCountSlowLaneStreets(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(countSlowLaneStreets = enabled)) }
    viewModelScope.launch { settingsRepo.setCountSlowLaneStreets(enabled) }
    val st = _uiState.value
    val ordinals = computeSideOrdinals(st.features, st.timelineEntries)
    _uiState.update { it.copy(sideOrdinals = ordinals) }
  }

  /** Long-press on a ladder row: count streets from this point ("2nd right after the bridge"). */
  fun setCountAnchor(label: String, distanceAheadMeters: Double) {
    val st = _uiState.value
    val ordinals =
      synchronized(sideOrdinalCounter) {
        sideOrdinalCounter.setAnchor(label, odometerMeters, distanceAheadMeters)
        sideOrdinalCounter.update(odometerMeters, sideStreetsOf(st.features, st.timelineEntries))
      }
    _uiState.update { it.copy(countAnchorLabel = label, sideOrdinals = ordinals) }
  }

  fun clearCountAnchor() {
    val st = _uiState.value
    val ordinals =
      synchronized(sideOrdinalCounter) {
        sideOrdinalCounter.clear()
        sideOrdinalCounter.update(odometerMeters, sideStreetsOf(st.features, st.timelineEntries))
      }
    _uiState.update { it.copy(countAnchorLabel = null, sideOrdinals = ordinals) }
  }

  internal val tripHistoryStore =
    com.example.data.local.TripHistoryStore(
      java.io.File(application.filesDir, com.example.data.local.TripHistoryStore.FILE_NAME),
    )

  internal val tripRecorder = com.example.domain.TripRecorder()
  internal val tripCheckpointMs = 60_000L

  /** One file, one writer: serial so a checkpoint never lands after a clear/delete. */
  internal val tripIo = Dispatchers.IO.limitedParallelism(1)
  @Volatile internal var lastTripCheckpointMs = 0L
  /** Bumped by clear / delete / recording off: a save queued before that must not bring a trail back. */
  @Volatile internal var tripGen = 0
  internal var followBeforeTripView = true

  // Learned U-turns: detected from the live fixes (independent of trip history), stored on this device only.
  private val learnedUTurnStore =
    com.example.data.local.LearnedUTurnStore(
      java.io.File(application.filesDir, com.example.data.local.LearnedUTurnStore.FILE_NAME),
    )
  private val uTurnDetector = com.example.domain.UTurnDetector()
  @Volatile internal var learnedUTurns: List<com.example.domain.LearnedUTurn> = emptyList()
  /** Anchors of map U-turns seen ahead recently; a maneuver near one is not "new". */
  @Volatile internal var recentMapUTurnAnchors: List<GeoPoint> = emptyList()

  /** Feeds the detector; a U-turn away from every known map U-turn is merged into the store. */
  private fun learnUTurn(snapshot: LocationSnapshot) {
    val hit = uTurnDetector.onFix(snapshot.point, snapshot.speedMps) ?: return
    if (com.example.domain.LearnedUTurns.isKnown(hit.point, recentMapUTurnAnchors)) return
    // No map loaded: the ring / on-road / divided-road checks cannot run, so learn nothing.
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isEmpty()) return
    val ok =
      com.example.domain.UTurnMapCheck.accept(
        hit,
        waysNear = { p, r -> snap.index.queryWaysAround(p, r) },
        isRing = { com.example.domain.RoundaboutResolver.isRingWay(snap.graph, it) },
      )
    if (!ok) return
    viewModelScope.launch(tripIo) {
      learnedUTurns =
        learnedUTurnStore.save(
          com.example.domain.LearnedUTurns.merge(learnedUTurnStore.load(), hit, snapshot.timestampMs),
        )
    }
  }

  fun clearLearnedUTurns() {
    learnedUTurns = emptyList()
    viewModelScope.launch(tripIo) { learnedUTurnStore.clear() }
  }

  // Junction labels: user-corrected feature types + local map geometry, JSONL on this device only.
  private val junctionLabelStore =
    com.example.data.local.JunctionLabelStore(
      java.io.File(application.filesDir, com.example.data.local.JunctionLabelStore.FILE_NAME),
    )
  private val _junctionLabelCount = MutableStateFlow(0)
  val junctionLabelCount: StateFlow<Int> = _junctionLabelCount.asStateFlow()

  fun labelJunction(feature: com.example.data.model.RoadFeature, label: String) {
    val snap = roadGraphRepository.currentSnapshot()
    val inc = feature.incomingWorldPoints
    val heading = if (inc.size >= 2) GeoMath.bearingDeg(inc[inc.size - 2], inc.last()) else null
    val main = feature.branches.firstOrNull { it.isMainContinuation }?.wayId
    val other = feature.branches.firstOrNull { !it.isMainContinuation }?.wayId
    val rec =
      com.example.data.local.JunctionLabelStore.record(
        nowMs = System.currentTimeMillis(),
        anchor = feature.anchor,
        headingDeg = heading,
        anchorNodeId = feature.anchorNodeId,
        currentWayId = main,
        branchWayId = other,
        predicted = feature.type.name,
        label = if (label == "CONFIRM") feature.type.name else label,
        ways = snap.index.queryWaysAround(feature.anchor, com.example.data.local.JunctionLabelStore.RADIUS_M),
      )
    viewModelScope.launch(tripIo) {
      junctionLabelStore.append(rec)
      _junctionLabelCount.value = junctionLabelStore.count()
    }
  }

  fun clearJunctionLabels() {
    viewModelScope.launch(tripIo) {
      junctionLabelStore.clear()
      _junctionLabelCount.value = 0
    }
  }

  init {
    viewModelScope.launch(tripIo) { _junctionLabelCount.value = junctionLabelStore.count() }
    viewModelScope.launch(tripIo) { learnedUTurns = learnedUTurnStore.load() }
    viewModelScope.launch(Dispatchers.IO) {
      val summary = CrashDiagnostics.readLastExitSummary(getApplication())
      _uiState.update { it.copy(lastExitSummary = summary) }
    }
    viewModelScope.launch(tripIo) {
      val history = tripHistoryStore.load()
      _uiState.update { it.copy(trips = history) }
    }
    viewModelScope.launch {
      TrackingForegroundService.stopRequests.collect {
        setBackgroundTrackingWhileDriving(false)
      }
    }
    viewModelScope.launch(pipelineDispatcher) {
      for ((locSnap, force) in locationChannel) {
        try {
          onLocationUpdated(locSnap, force)
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (t: Throwable) {
          backgroundErrorHandler.handleException(coroutineContext, t)
        }
      }
    }
    if (DevMode.isOn) {
      viewModelScope.launch {
        settingsRepo.seedTestSpotsOnceIfNeeded(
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
          },
        )
      }
    }

    viewModelScope.launch {
      settingsRepo.settingsFlow.collect { prefs ->
        val app = getApplication<Application>()
        com.example.data.remote.MapServiceRuntime.update(
          app,
          prefs.mapService,
          prefs.protomapsApiKey,
          if (prefs.protomapsFileName != null) com.example.data.remote.ProtomapsConfig.importFile(app.filesDir) else null,
        )
        val modeChanged = _uiState.value.travelMode != prefs.travelMode
        val showEdgesChanged = _uiState.value.settings.showGraphEdges != prefs.showGraphEdges
        val shouldApplyInit = !initializedFromSettings
        initializedFromSettings = true

        if (shouldApplyInit) {
          if (prefs.lastLiveLat != null && prefs.lastLiveLon != null) {
            val savedLive = GeoPoint(prefs.lastLiveLat, prefs.lastLiveLon)
            lastSavedLivePoint = savedLive
            locationTracker.restoreLastLivePoint(savedLive)
          }
          if (DevMode.isOn && !userTouchedInspectorOrMock) {
            val savedMockPt =
              if (prefs.lastMockLat != null && prefs.lastMockLon != null) {
                GeoPoint(prefs.lastMockLat, prefs.lastMockLon)
              } else {
                null
              }
            locationTracker.restoreMockState(
              point = savedMockPt,
              headingDeg = prefs.lastMockHeadingDeg,
              speedKmh = prefs.mockSpeedKmh,
              accuracyMeters = prefs.mockAccuracyMeters,
              jitterEnabled = prefs.mockJitterEnabled,
              enabled = prefs.mockLocationEnabled,
            )
            if (prefs.mockLocationEnabled && savedMockPt != null) {
              recordPositionSource("MOCK_RESTORE")
            }
          }
        }

        val resolvedUnits = GeoMath.resolveEffectiveUnitSystem(prefs.unitPreference)
        _uiState.update { state ->
          state.copy(
            settings = prefs,
            isOnboardingOpen = if (shouldApplyInit) !prefs.onboardingDone else state.isOnboardingOpen,
            travelMode = prefs.travelMode,
            effectiveUnitSystem = resolvedUnits,
            isInspectorOpen =
              if (!DevMode.isOn) false
              else if (shouldApplyInit && !userTouchedInspectorOrMock) prefs.showGraphInspector
              else state.isInspectorOpen,
            isMockModeActive =
              if (!DevMode.isOn) false
              else if (shouldApplyInit && !userTouchedInspectorOrMock) prefs.mockLocationEnabled
              else state.isMockModeActive,
            mockSpeedKmh =
              if (shouldApplyInit && !userTouchedInspectorOrMock) prefs.mockSpeedKmh else state.mockSpeedKmh,
            mockAccuracyMeters =
              if (shouldApplyInit && !userTouchedInspectorOrMock) prefs.mockAccuracyMeters
              else state.mockAccuracyMeters,
            mockJitterEnabled =
              if (!DevMode.isOn) false
              else if (shouldApplyInit && !userTouchedInspectorOrMock) prefs.mockJitterEnabled
              else state.mockJitterEnabled,
            savedTestSpots = if (DevMode.isOn) prefs.savedTestSpots else emptyList(),
          )
        }
        if (shouldApplyInit && DevMode.isOn) {
          ensureJitterLoop()
        }
        if (showEdgesChanged || shouldApplyInit) {
          rebuildDebugEdges()
        }
        if (!prefs.arabicTtsEnabled) {
          ttsAnnouncer.stop()
        }
        if (modeChanged) {
          lastFetchMode = prefs.travelMode
          val loc = _uiState.value.location
          if (loc != null) {
            val snap = roadGraphRepository.currentSnapshot()
            if (snap.graph.ways.isNotEmpty()) {
              postToPipeline { runAnalysis(snap, loc, prefs.travelMode) }
            } else {
              postLocationEvent(loc, forceFetch = false)
            }
          }
        }
        scheduleRefreshPipelineDiagnostics()
      }
    }

    viewModelScope.launch {
      locationTracker.isGpsSearching.collect { searching ->
        _uiState.update { it.copy(isGpsSearching = searching) }
      }
    }

    viewModelScope.launch {
      locationTracker.ignoredLiveJumps.collect { jumps ->
        _uiState.update { it.copy(ignoredLiveJumps = jumps) }
      }
    }

    viewModelScope.launch {
      locationTracker.liveSourceEvents.collect { sourceTag ->
        recordPositionSource(sourceTag)
      }
    }

    viewModelScope.launch {
      locationTracker.locationFlow.collect { snapshot ->
        if (snapshot != null) {
          // Arrow + camera move on every fix, even while the pipeline thread is busy with a rebuild or prefetch.
          _uiState.update { it.copy(location = snapshot) }
          val last = lastProcessedLivePoint
          if (!snapshot.isMock && last != null && GeoMath.haversineMeters(last, snapshot.point) < 1.0) {
            // Compass-only update while stationary: heading is applied above; skip the analysis pipeline.
            syncTrackingForegroundService()
          } else {
            lastProcessedLivePoint = snapshot.point
            postLocationEvent(snapshot, forceFetch = false)
          }
        } else {
          lastProcessedLivePoint = null
          _uiState.update { it.copy(location = null) }
        }
      }
    }

    viewModelScope.launch {
      combine(overpassDataSource.requestLogs, tileDataSource.requestLogs) { ovLogs, tileLogs ->
        (ovLogs + tileLogs).sortedByDescending { it.timestampMs }.take(12)
      }.collect { mergedLogs ->
        _uiState.update { it.copy(recentOverpassLogs = mergedLogs) }
      }
    }

    viewModelScope.launch {
      combine(
        tileDataSource.tileUrlInfo,
        tileDataSource.tileFetchInfo,
        tileDataSource.mvtDecodeInfo,
      ) { u, f, d -> Triple(u, f, d) }.collect {
        scheduleRefreshPipelineDiagnostics()
      }
    }

    viewModelScope.launch {
      savedPinRepository.allPins.collect { persisted ->
        rawSavedPins = persisted
        val activeIds = persisted.mapTo(HashSet()) { it.id }
        pinDistanceCache.keys.retainAll(activeIds)
        publishSavedPins()
        if (persisted.isNotEmpty()) {
          val missingAny = persisted.any { !pinDistanceCache.containsKey(it.id) }
          if (missingAny) {
            refreshSavedPinsDistances(force = true)
          }
          ensurePinsRefreshTicker()
        } else {
          pinsTickerJob?.cancel()
          pinsMatrixJob?.cancel()
        }
      }
    }

    refreshCacheCount()
    scheduleRefreshPipelineDiagnostics()
  }

  internal fun postLocationEvent(snapshot: LocationSnapshot, forceFetch: Boolean) {
    locationChannel.trySend(snapshot to forceFetch)
  }

  fun onPermissionResult(granted: Boolean) {
    _uiState.update { it.copy(hasLocationPermission = granted) }
    if (granted) {
      locationTracker.startTracking()
      syncTrackingForegroundService()
    }
  }

  fun onAppResumed() {
    // Re-check: the user may have granted or revoked location in system Settings while away.
    val app = getApplication<Application>()
    val granted =
      listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION).any {
        androidx.core.content.ContextCompat.checkSelfPermission(app, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
      }
    if (granted != _uiState.value.hasLocationPermission) _uiState.update { it.copy(hasLocationPermission = granted) }
    if (granted) locationTracker.startTracking() else locationTracker.stopTracking()
    syncTrackingForegroundService()
    if (rawSavedPins.isNotEmpty()) ensurePinsRefreshTicker()
  }

  fun onAppStopped() {
    pinsTickerJob?.cancel()
    // No foreground service to keep GPS alive: stop live updates while hidden (onAppResumed restarts).
    if (!shouldRunTrackingService()) locationTracker.stopTracking()
  }

  private fun shouldRunTrackingService(): Boolean {
    val st = _uiState.value
    val speedMps = st.location?.speedMps ?: 0.0
    val isActiveMoving = speedMps >= 1.5 || st.isSimulatingDrive
    val idleStop =
      TrackingServicePolicy.shouldAutoStopIdle(
        nowMs = System.currentTimeMillis(),
        idleSinceMs = if (isActiveMoving) null else lastActiveMovementAtMs,
        isDriving = st.travelMode == TravelMode.DRIVING,
        isFollowingUser = st.isFollowingUser,
        isCharging = LocationTracker.isCharging(getApplication()),
      )
    return !idleStop &&
      TrackingServicePolicy.shouldRunInBackground(
        hasLocationPermission = st.hasLocationPermission,
        isMockMode = st.isMockModeActive,
        backgroundTrackingWhileDriving = st.settings.backgroundTrackingWhileDriving,
        travelMode = st.travelMode,
      )
  }

  internal fun syncTrackingForegroundService() {
    val st = _uiState.value
    TrackingForegroundService.sync(
      context = getApplication(),
      shouldRun = shouldRunTrackingService(),
      isDriving = st.travelMode == TravelMode.DRIVING,
      isFollowingUser = st.isFollowingUser,
    )
  }

  fun setTravelMode(mode: TravelMode) {
    if (_uiState.value.travelMode == mode) return
    lastFetchMode = mode
    val loc = _uiState.value.location
    val newLookahead = AheadGraphAnalyzer.computeLookaheadMeters(mode)
    _uiState.update {
      it.copy(
        travelMode = mode,
        selectedFeatureIndex = 1,
        lookaheadMeters = newLookahead,
      )
    }
    syncTrackingForegroundService()
    viewModelScope.launch { settingsRepo.setTravelMode(mode) }
    if (loc != null) {
      val snap = roadGraphRepository.currentSnapshot()
      if (snap.graph.ways.isNotEmpty()) {
        postToPipeline { runAnalysis(snap, loc, mode) }
      } else {
        postLocationEvent(loc, forceFetch = false)
      }
    }
    if (rawSavedPins.isNotEmpty()) {
      refreshSavedPinsDistances(force = true)
    }
    _uiState.value.activeRoutePinId?.let { activeId ->
      routeToPin(activeId, forceRecompute = true)
    }
  }

  fun selectFeature(featureIndex: Int) {
    _uiState.update { it.copy(selectedFeatureIndex = featureIndex) }
  }

  fun selectOffRoadCandidate(wayId: Long) {
    selectedOffRoadWayId = wayId
    selectedOffRoadForwardOverride = null
    synchronized(trackerLock) {
      featureTracker.reset()
      wayMatchHysteresis.reset()
    }
    _uiState.update { it.copy(selectedFeatureIndex = 1) }
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isEmpty()) return
    val loc = _uiState.value.location ?: return
    postToPipeline { runAnalysis(snap, loc, _uiState.value.travelMode) }
  }

  fun selectOffRoadDirection(forwardAlongWay: Boolean) {
    if (selectedOffRoadWayId == null) return
    selectedOffRoadForwardOverride = forwardAlongWay
    synchronized(trackerLock) {
      featureTracker.reset()
    }
    _uiState.update { it.copy(selectedFeatureIndex = 1) }
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isEmpty()) return
    val loc = _uiState.value.location ?: return
    postToPipeline { runAnalysis(snap, loc, _uiState.value.travelMode) }
  }

  fun clearOffRoadSelection() {
    selectedOffRoadWayId = null
    selectedOffRoadForwardOverride = null
    synchronized(trackerLock) {
      featureTracker.reset()
    }
    _uiState.update { it.copy(selectedFeatureIndex = 1) }
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isEmpty()) return
    val loc = _uiState.value.location ?: return
    postToPipeline { runAnalysis(snap, loc, _uiState.value.travelMode) }
  }

  fun onTileRoadHintChanged(hint: TileRoadHint?) {
    if (_uiState.value.tileFallbackRoad != hint) {
      _uiState.update { it.copy(tileFallbackRoad = hint) }
    }
  }

  fun reportMapStyleError(error: String?) {
    if (_uiState.value.mapStyleError != error) {
      _uiState.update { it.copy(mapStyleError = error) }
    }
  }

  fun onUserPannedMap() {
    if (_uiState.value.isFollowingUser || _uiState.value.isOverviewMode) {
      _uiState.update { it.copy(isFollowingUser = false, isOverviewMode = false) }
      syncTrackingForegroundService()
    }
  }

  fun recenter() {
    _uiState.update {
      it.copy(
        isFollowingUser = true,
        isOverviewMode = false,
        recenterSignal = it.recenterSignal + 1,
      )
    }
    syncTrackingForegroundService()
  }

  fun toggleOverviewMode(enabled: Boolean? = null) {
    val next = enabled ?: !_uiState.value.isOverviewMode
    _uiState.update {
      it.copy(
        isOverviewMode = next,
        isFollowingUser = if (next) false else true,
        overviewSignal = if (next) it.overviewSignal + 1 else it.overviewSignal,
        recenterSignal = if (!next) it.recenterSignal + 1 else it.recenterSignal,
      )
    }
    syncTrackingForegroundService()
  }

  fun openSearch(open: Boolean) {
    _uiState.update { it.copy(isSearchOpen = open) }
  }

  fun openOnboarding(open: Boolean) {
    _uiState.update { it.copy(isOnboardingOpen = open, isSettingsOpen = if (open) false else it.isSettingsOpen) }
    if (!open) viewModelScope.launch { settingsRepo.setOnboardingDone(true) }
  }

  /** Marks the one-time home-area prompt as handled (shown or dismissed). */
  fun dismissHomeAreaPrompt() {
    _uiState.update { it.copy(showHomeAreaPrompt = false) }
    viewModelScope.launch { settingsRepo.setHomeAreaPromptDone(true) }
  }

  fun openSettings(open: Boolean) {
    if (open) refreshCacheCount()
    _uiState.update { it.copy(isSettingsOpen = open) }
  }

  fun openWholeRoad(open: Boolean) {
    _uiState.update {
      it.copy(
        isWholeRoadOpen = open,
        isSettingsOpen = if (open) false else it.isSettingsOpen,
      )
    }
  }

  fun updateDisplayContext(screenWidthDp: Int, isCarOrTvMode: Boolean) {
    _uiState.update { state ->
      if (!state.settings.ladderTextSizeCustomized && (screenWidthDp >= 800 || isCarOrTvMode)) {
        if (state.settings.ladderTextSize != LadderTextSize.EXTRA_LARGE) {
          state.copy(settings = state.settings.copy(ladderTextSize = LadderTextSize.EXTRA_LARGE))
        } else {
          state
        }
      } else {
        state
      }
    }
  }

  fun openTuneCamera(open: Boolean) {
    _uiState.update {
      it.copy(
        isTuneCameraOpen = open,
        isSettingsOpen = if (open) false else it.isSettingsOpen,
        isFollowingUser = if (open) true else it.isFollowingUser,
        isOverviewMode = if (open) false else it.isOverviewMode,
      )
    }
  }

  fun setInspectorOpen(open: Boolean, openInHalf: Boolean = false) {
    setInspectorOpenImpl(open, openInHalf)
  }

  fun setInspectorDetent(detent: InspectorSheetDetent) {
    setInspectorDetentImpl(detent)
  }

  fun openInspectorToTestSpots() {
    openInspectorToTestSpotsImpl()
  }

  fun toggleInspectorFromShortcut(): Boolean = toggleInspectorFromShortcutImpl()

  fun setMockModeEnabled(enabled: Boolean) {
    setMockModeEnabledImpl(enabled)
  }

  fun setDebugStatusFlags(
    poorGps: Boolean = _uiState.value.debugPoorGps,
    offline: Boolean = _uiState.value.debugOffline,
    uncertain: Boolean = _uiState.value.debugUncertain,
  ) {
    setDebugStatusFlagsImpl(poorGps, offline, uncertain)
  }

  fun setDebugNetworkSimulation(
    blockOverpass: Boolean = _uiState.value.debugBlockOverpass,
    blockTiles: Boolean = _uiState.value.debugBlockTiles,
    slowNetwork: Boolean = _uiState.value.debugSlowNetwork,
    forceOverpassError: Int? = _uiState.value.debugForceOverpassError,
  ) {
    setDebugNetworkSimulationImpl(blockOverpass, blockTiles, slowNetwork, forceOverpassError)
  }

  fun resetDebugOverrides() {
    resetDebugOverridesImpl()
  }

  fun testOverpass() {
    testOverpassImpl()
  }

  fun pingOverpass() {
    pingOverpassImpl()
  }

  fun onMapTappedInInspector(point: GeoPoint) {
    onMapTappedInInspectorImpl(point)
  }

  fun onMockHeadingChanged(headingDeg: Double) {
    onMockHeadingChangedImpl(headingDeg)
  }

  fun snapHeadingToMatchedRoad() {
    snapHeadingToMatchedRoadImpl()
  }

  fun stepMockAlongRoad(deltaMeters: Double) {
    stepMockAlongRoadImpl(deltaMeters)
  }

  fun toggleSimulateDrive() {
    toggleSimulateDriveImpl()
  }

  fun pauseSimulateDrive(reason: String? = null) {
    pauseSimulateDriveImpl(reason)
  }

  fun setMockSpeedKmh(speedKmh: Double) {
    setMockSpeedKmhImpl(speedKmh)
  }

  fun setMockAccuracyMeters(accuracyMeters: Float) {
    setMockAccuracyMetersImpl(accuracyMeters)
  }

  fun setMockJitterEnabled(enabled: Boolean) {
    setMockJitterEnabledImpl(enabled)
  }

  fun selectSimulationBranch(wayId: Long) {
    selectSimulationBranchImpl(wayId)
  }

  fun saveTestSpot(
    name: String,
    point: GeoPoint? = null,
    headingDeg: Double? = null,
    mode: TravelMode? = null,
  ) {
    saveTestSpotImpl(name, point, headingDeg, mode)
  }

  fun saveCensusEntryAsSpot(entry: FeatureCensusEntry, customName: String? = null) {
    saveCensusEntryAsSpotImpl(entry, customName)
  }

  fun loadTestSpot(spot: TestSpot) {
    loadTestSpotImpl(spot)
  }

  fun deleteTestSpot(spotId: String) {
    deleteTestSpotImpl(spotId)
  }

  fun restoreDefaultTestSpots() {
    restoreDefaultTestSpotsImpl()
  }

  fun setDeveloperOrientation(orientation: DeveloperOrientation) {
    setDeveloperOrientationImpl(orientation)
  }

  fun setLandscapePanelSide(side: LandscapePanelSide) {
    setLandscapePanelSideImpl(side)
  }

  internal fun recordPositionSource(source: String) {
    if (!(DevMode.isOn && _uiState.value.isInspectorOpen)) return
    val timeStr = synchronized(positionSourceFmt) { positionSourceFmt.format(Date()) }
    val entry = "$timeStr $source"
    _uiState.update { state ->
      state.copy(recentPositionSources = (listOf(entry) + state.recentPositionSources).take(5))
    }
  }

  fun jumpToCensusFeature(entry: FeatureCensusEntry) {
    jumpToCensusFeatureImpl(entry)
  }

  fun setThemePreference(pref: ThemePreference) {
    viewModelScope.launch { settingsRepo.setTheme(pref) }
  }

  fun setPanelStyle(style: PanelStyle) {
    viewModelScope.launch { settingsRepo.setPanelStyle(style) }
  }

  fun setUnitPreference(pref: UnitPreference) {
    val resolved = GeoMath.resolveEffectiveUnitSystem(pref)
    _uiState.update {
      it.copy(
        settings = it.settings.copy(unitPreference = pref),
        effectiveUnitSystem = resolved,
      )
    }
    viewModelScope.launch { settingsRepo.setUnitPreference(pref) }
    refreshPipelineDiagnostics()
  }

  fun setShowPassedStreets(enabled: Boolean) {
    if (!enabled) passedTracker.clear()
    _uiState.update { it.copy(settings = it.settings.copy(showPassedStreets = enabled), passedStreets = if (enabled) it.passedStreets else emptyList()) }
    viewModelScope.launch { settingsRepo.setShowPassedStreets(enabled) }
  }

  fun setShowMinorJunctions(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(showMinorJunctions = enabled)) }
    viewModelScope.launch { settingsRepo.setShowMinorJunctions(enabled) }
    val loc = _uiState.value.location ?: return
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isNotEmpty()) postToPipeline { runAnalysis(snap, loc, _uiState.value.travelMode) }
  }

  fun setLandmarksAheadEnabled(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(landmarksAheadEnabled = enabled)) }
    viewModelScope.launch { settingsRepo.setLandmarksAheadEnabled(enabled) }
    val loc = _uiState.value.location ?: return
    val snap = roadGraphRepository.currentSnapshot()
    if (snap.graph.ways.isNotEmpty()) postToPipeline { runAnalysis(snap, loc, _uiState.value.travelMode) }
  }

  fun setStreetDisplayMode(mode: com.example.data.model.StreetDisplayMode) {
    _uiState.update { it.copy(settings = it.settings.copy(streetDisplayMode = mode)) }
    viewModelScope.launch { settingsRepo.setStreetDisplayMode(mode) }
  }

  fun setShowSchematic(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(showSchematicOverride = enabled)) }
    viewModelScope.launch { settingsRepo.setShowSchematic(enabled) }
  }

  fun setMapService(service: com.example.data.model.MapService) {
    viewModelScope.launch { settingsRepo.setMapService(service) }
  }

  fun setProtomapsApiKey(key: String) {
    viewModelScope.launch { settingsRepo.setProtomapsApiKey(key.trim()) }
  }

  /** Copies the picked .pmtiles into app files (checks the "PMTiles" magic) and records its display name. */
  fun importPmtiles(uri: android.net.Uri) {
    val app = getApplication<Application>()
    viewModelScope.launch {
      runCatching {
        withContext(Dispatchers.IO) {
          val name =
            app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
              ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "map.pmtiles"
          val dest = com.example.data.remote.ProtomapsConfig.importFile(app.filesDir)
          dest.parentFile?.mkdirs()
          val tmp = java.io.File(dest.parentFile, "import.tmp")
          (app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open file")).use { input ->
            tmp.outputStream().use { input.copyTo(it) }
          }
          val magic = tmp.inputStream().use { ins -> ByteArray(7).also { ins.read(it) }.toString(Charsets.US_ASCII) }
          if (magic != "PMTiles") {
            tmp.delete()
            throw java.io.IOException("not a .pmtiles file")
          }
          if (!tmp.renameTo(dest)) {
            dest.delete()
            if (!tmp.renameTo(dest)) throw java.io.IOException("could not store file")
          }
          name
        }
      }.onSuccess { name -> settingsRepo.setProtomapsFileName(name) }
        .onFailure { CrashDiagnostics.recordNonFatal(app, it) }
    }
  }

  fun removePmtiles() {
    val app = getApplication<Application>()
    viewModelScope.launch {
      withContext(Dispatchers.IO) { runCatching { com.example.data.remote.ProtomapsConfig.importFile(app.filesDir).delete() } }
      settingsRepo.setProtomapsFileName(null)
    }
  }

  fun setTripHistoryEnabled(enabled: Boolean) {
    setTripHistoryEnabledImpl(enabled)
  }

  fun clearTripHistory() {
    clearTripHistoryImpl()
  }

  fun deleteTrip(id: Long) {
    deleteTripImpl(id)
  }

  fun openTripHistory(open: Boolean) {
    openTripHistoryImpl(open)
  }

  /** Shows one trip on the map: pauses follow mode and fits the camera to the trail. */
  fun viewTrip(trip: com.example.data.local.TripRecord) {
    viewTripImpl(trip)
  }

  /** Removes the trip from the map; restores follow mode if it was on before. */
  fun closeTripView(backToList: Boolean) {
    closeTripViewImpl(backToList)
  }

  internal var areaJob: Job? = null
  internal var areaSearchJob: Job? = null
  internal var areaRunId = 0
  internal var followBeforeArea = true

  /** Area exits around [center] (long-press) or the current location when null. */
  fun startAreaAnalysis(center: GeoPoint?) {
    startAreaAnalysisImpl(center)
  }

  fun setAreaRadius(meters: Int) {
    setAreaRadiusImpl(meters)
  }

  /** Looks the area up by name with the app's search service (results keep their polygon when they are real areas). */
  fun searchAreaPlaces(query: String) {
    searchAreaPlacesImpl(query)
  }

  /** Analyzes inside the result's polygon when it is an area, else a circle of the selected radius around its point. */
  fun analyzeAreaPlace(place: SearchPlaceResult) {
    analyzeAreaPlaceImpl(place)
  }

  fun startAreaDraw() {
    startAreaDrawImpl()
  }

  fun addAreaDrawPoint(p: GeoPoint) = updateArea { drawPoints?.let { copy(drawPoints = it + p) } ?: this }

  fun undoAreaDrawPoint() = updateArea { drawPoints?.let { copy(drawPoints = it.dropLast(1)) } ?: this }

  fun clearAreaDraw() = updateArea { drawPoints?.let { copy(drawPoints = emptyList()) } ?: this }

  fun analyzeAreaDraw() {
    analyzeAreaDrawImpl()
  }

  /** Tap an exit to rank spots for it; tap it again to go back to the mean over all exits. */
  fun selectAreaExit(id: Int?) {
    selectAreaExitImpl(id)
  }

  fun selectAreaSpot(rank: Int?) {
    selectAreaSpotImpl(rank)
  }

  /** Closing also leaves draw mode. */
  fun closeArea() {
    closeAreaImpl()
  }

  fun setLadderOrder(order: LadderOrder) {
    _uiState.update { it.copy(settings = it.settings.copy(ladderOrder = order)) }
    viewModelScope.launch { settingsRepo.setLadderOrder(order) }
  }

  fun setChaseCameraEnabled(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(chaseCameraEnabled = enabled)) }
    viewModelScope.launch { settingsRepo.setChaseCameraEnabled(enabled) }
  }

  fun setChaseCameraDistance(distance: ChaseCameraDistance) {
    _uiState.update { it.copy(settings = it.settings.copy(chaseCameraDistance = distance)) }
    viewModelScope.launch { settingsRepo.setChaseCameraDistance(distance) }
  }

  fun setPerformanceModeEnabled(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(performanceModeEnabled = enabled)) }
    viewModelScope.launch { settingsRepo.setPerformanceModeEnabled(enabled) }
  }

  fun setKeepScreenOn(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(keepScreenOn = enabled)) }
    viewModelScope.launch { settingsRepo.setKeepScreenOn(enabled) }
  }

  fun setBackgroundTrackingWhileDriving(enabled: Boolean) {
    _uiState.update { it.copy(settings = it.settings.copy(backgroundTrackingWhileDriving = enabled)) }
    viewModelScope.launch { settingsRepo.setBackgroundTrackingWhileDriving(enabled) }
    syncTrackingForegroundService()
  }

  fun setLadderTextSize(size: LadderTextSize) {
    _uiState.update { it.copy(settings = it.settings.copy(ladderTextSize = size, ladderTextSizeCustomized = true)) }
    viewModelScope.launch { settingsRepo.setLadderTextSize(size) }
  }

  fun setNameOrder(order: NameOrder) {
    _uiState.update { it.copy(settings = it.settings.copy(nameOrder = order)) }
    viewModelScope.launch { settingsRepo.setNameOrder(order) }
  }

  fun setShowDataSourceChips(enabled: Boolean) {
    if (!DevMode.isOn) return
    _uiState.update { it.copy(settings = it.settings.copy(showDataSourceChips = enabled)) }
    viewModelScope.launch { settingsRepo.setShowDataSourceChips(enabled) }
  }

  fun setQualitySetting(setting: QualitySetting) {
    _uiState.update { it.copy(settings = it.settings.copy(qualitySetting = setting)) }
    viewModelScope.launch { settingsRepo.setQualitySetting(setting) }
  }

  fun updateAutoLowQuality(low: Boolean) {
    if (_uiState.value.autoLowQualityActive != low) {
      _uiState.update { it.copy(autoLowQualityActive = low) }
    }
  }

  fun updateChaseCameraTuning(
    zoomTrim: Double? = null,
    tiltOverrideDeg: Double? = null,
    vehiclePosFraction: Double? = null,
    curveLeanPercent: Int? = null,
    clearTiltOverride: Boolean = false,
    clearVehiclePos: Boolean = false,
  ) {
    val cur = _uiState.value.settings
    val nextZoomTrim = (zoomTrim ?: cur.chaseZoomTrim).coerceIn(-3.0, 3.0)
    val nextTilt =
      when {
        clearTiltOverride -> null
        tiltOverrideDeg != null -> tiltOverrideDeg.coerceIn(40.0, 75.0)
        else -> cur.chaseTiltOverrideDeg
      }
    val nextPos =
      when {
        clearVehiclePos -> null
        vehiclePosFraction != null -> vehiclePosFraction.coerceIn(0.65, 0.90)
        else -> cur.chaseVehiclePosFraction
      }
    val nextLean = (curveLeanPercent ?: cur.chaseCurveLeanPercent).coerceIn(0, 100)
    _uiState.update {
      it.copy(
        settings =
          it.settings.copy(
            chaseZoomTrim = nextZoomTrim,
            chaseTiltOverrideDeg = nextTilt,
            chaseVehiclePosFraction = nextPos,
            chaseCurveLeanPercent = nextLean,
          ),
      )
    }
    viewModelScope.launch {
      settingsRepo.setChaseCameraTuning(
        zoomTrim = nextZoomTrim,
        tiltOverrideDeg = nextTilt,
        vehiclePosFraction = nextPos,
        curveLeanPercent = nextLean,
      )
    }
  }

  fun resetChaseCameraTuning() {
    _uiState.update {
      it.copy(
        settings =
          it.settings.copy(
            chaseCameraDistance = ChaseCameraDistance.CLOSE,
            chaseZoomTrim = 0.0,
            chaseTiltOverrideDeg = null,
            chaseVehiclePosFraction = null,
            chaseCurveLeanPercent = 100,
          ),
      )
    }
    viewModelScope.launch { settingsRepo.resetChaseCameraTuning() }
  }

  fun setShowGraphEdges(enabled: Boolean) {
    if (!DevMode.isOn) return
    _uiState.update { it.copy(settings = it.settings.copy(showGraphEdges = enabled)) }
    rebuildDebugEdges()
    viewModelScope.launch { settingsRepo.setShowGraphEdges(enabled) }
  }

  fun setArabicTtsEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setArabicTtsEnabled(enabled) }
  }

  fun setExperimentalBlurEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setExperimentalBlurEnabled(enabled) }
  }

  fun setReduceTransparencyEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setReduceTransparencyEnabled(enabled) }
  }

  fun retryRoadData() {
    val loc = _uiState.value.location ?: return
    viewModelScope.launch(pipelineDispatcher) {
      overpassAutoRetryCount = 0
      startCorridorFetch(loc, _uiState.value.travelMode, forceFetch = true, debounceHeadingTurn = false)
    }
  }

  fun reloadAllRoadData() {
    viewModelScope.launch(pipelineDispatcher) {
      tileFetchJob?.cancel()
      overpassFetchJob?.cancel()
      retryFetchJob?.cancel()
      overpassDataSource.cancelAllActiveRequests()
      overpassDataSource.clearCache()
      tileDataSource.forceInvalidateTileJsonAndClearCache()
      AheadGraphAnalyzer.clearCompositeCache()
      roadGraphRepository.clear()
      overpassFailedForArea = false
      tileFailedForArea = false
      overpassAutoRetryCount = 0
      overpassAutoRetryCellKey = null
      updatingStartedAtMs = 0L
      synchronized(trackerLock) {
        featureTracker.reset()
        wayMatchHysteresis.reset()
      }
      previousMatchedWayId = null
      selectedOffRoadWayId = null
      selectedOffRoadForwardOverride = null
      lastConfirmedRoadPoint = null
      lastMapFeaturesQueriedCount = 0
      lastFallbackTriggerPoint = null
      synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.clear() }
      loadingOrFailureStartedMs = System.currentTimeMillis()
      _uiState.update {
        it.copy(
          isLoadingGraph = true,
          hasConfirmedGraphData = false,
          hasConfirmedEmptyAhead = false,
          isGraphErrorState = false,
          isDataStaleOver10s = false,
          isUpdatingStaleData = false,
          isUsingBasicTileData = false,
          roadDataFailedStage = null,
          networkError = null,
          loadingStallReason = null,
          lastConfirmedRoadName = null,
          tileFallbackRoad = null,
          matchResult = MatchResult(null, null, false),
          offRoadState = OffRoadState(),
          features = emptyList(),
          timelineEntries = emptyList(),
          landmarksAhead = emptyList(),
          featureCensus = emptyList(),
          debugGraphEdges = emptyList(),
          isDividedRoad = false,
          dividedRoadSeparationMeters = null,
          dividedRoadSideOffsetMeters = null,
          dividedRoadRuleId = null,
          dividedRoadConfidence = 0.0,
          roadNameSource = "none",
          needsMapFallbackWithin150m = false,
        )
      }
      refreshCacheCount()
      refreshPipelineDiagnostics()
      _uiState.value.location?.let { loc ->
        startCorridorFetch(loc, _uiState.value.travelMode, forceFetch = true, debounceHeadingTurn = false)
      }
    }
  }

  fun clearCache() {
    viewModelScope.launch(pipelineDispatcher) {
      overpassDataSource.cancelAllActiveRequests()
      overpassDataSource.clearCache()
      tileDataSource.clearCache()
      AheadGraphAnalyzer.clearCompositeCache()
      roadGraphRepository.clear()
      overpassFailedForArea = false
      tileFailedForArea = false
      overpassAutoRetryCount = 0
      overpassAutoRetryCellKey = null
      updatingStartedAtMs = 0L
      synchronized(trackerLock) {
        featureTracker.reset()
        wayMatchHysteresis.reset()
      }
      previousMatchedWayId = null
      selectedOffRoadWayId = null
      selectedOffRoadForwardOverride = null
      lastConfirmedRoadPoint = null
      lastMapFeaturesQueriedCount = 0
      lastFallbackTriggerPoint = null
      synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.clear() }
      _uiState.update {
        it.copy(
          hasConfirmedGraphData = false,
          hasConfirmedEmptyAhead = false,
          isUpdatingStaleData = false,
          isUsingBasicTileData = false,
          roadDataFailedStage = null,
          lastConfirmedRoadName = null,
          tileFallbackRoad = null,
          matchResult = MatchResult(null, null, false),
          offRoadState = OffRoadState(),
          features = emptyList(),
          timelineEntries = emptyList(),
          landmarksAhead = emptyList(),
          featureCensus = emptyList(),
          debugGraphEdges = emptyList(),
          isDividedRoad = false,
          dividedRoadSeparationMeters = null,
          dividedRoadSideOffsetMeters = null,
          dividedRoadRuleId = null,
          dividedRoadConfidence = 0.0,
          roadNameSource = "none",
          needsMapFallbackWithin150m = false,
        )
      }
      refreshCacheCount()
      refreshPipelineDiagnostics()
      _uiState.value.location?.let { loc ->
        startCorridorFetch(loc, _uiState.value.travelMode, forceFetch = false, debounceHeadingTurn = false)
      }
    }
  }

  internal fun refreshCacheCount() {
    viewModelScope.launch(Dispatchers.IO) {
      val cells = overpassDataSource.getCachedCellCount()
      val tiles = tileDataSource.getCachedCellCount()
      val oldestCell = overpassDataSource.getOldestFetchedAtMs()
      val oldestTile = tileDataSource.getOldestFetchedAtMs()
      val oldestTs = listOfNotNull(oldestCell, oldestTile).minOrNull()
      val ageMs = oldestTs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) }
      val snap = roadGraphRepository.currentSnapshot()
      val disk = tileDataSource.diskStats()
      _uiState.update {
        it.copy(
          cachedCellCount = cells,
          cachedTileCount = tiles,
          oldestCacheAgeMs = ageMs,
          memoryTileCount = snap.memoryTileCount,
          memoryHits = snap.memoryHits,
          memoryMisses = snap.memoryMisses,
          memoryEvictions = snap.evictions,
          diskTileCount = disk.fileCount,
          diskTileBytes = disk.totalBytes,
        )
      }
    }
  }

  fun updateSearchQuery(query: String) {
    updateSearchQueryImpl(query)
  }

  fun setSearchScope(scope: SearchScope) {
    setSearchScopeImpl(scope)
  }

  fun selectRecentSearchQuery(query: String) {
    selectRecentSearchQueryImpl(query)
  }

  fun executeSearch() {
    executeSearchImpl()
  }

  fun selectFoundRoadMatch(match: FoundRoadMatch) {
    selectFoundRoadMatchImpl(match)
  }

  fun clearFoundRoadMatch() {
    clearFoundRoadMatchImpl()
  }

  fun focusOverviewOnFoundRoad() {
    focusOverviewOnFoundRoadImpl()
  }

  fun toggleRouteToFoundRoad() {
    toggleRouteToFoundRoadImpl()
  }

  fun selectSearchPlace(place: SearchPlaceResult) {
    selectSearchPlaceImpl(place)
  }

  fun openPinsSheet(open: Boolean) {
    openPinsSheetImpl(open)
  }

  fun selectPinForCallout(pinId: Long?) {
    selectPinForCalloutImpl(pinId)
  }

  fun focusOnPin(pin: SavedPin) {
    focusOnPinImpl(pin)
  }

  fun togglePinSortOrder() {
    togglePinSortOrderImpl()
  }

  fun routeToPin(pinId: Long, forceRecompute: Boolean = false) {
    routeToPinImpl(pinId, forceRecompute)
  }

  fun clearActiveRoute() {
    clearActiveRouteImpl()
  }

  fun removePin(pinId: Long) {
    removePinImpl(pinId)
  }

  fun clearAllPins() {
    clearAllPinsImpl()
  }

  fun ingestLiveMapVectorFeatures(
    features: List<LiveMapVectorFeature>,
    queriedCount: Int = features.size,
  ) {
    lastMapFeaturesQueriedCount = queriedCount.coerceAtLeast(features.size)
    if (features.isEmpty()) {
      refreshPipelineDiagnostics()
      return
    }
    val loc = _uiState.value.location ?: return
    val mode = _uiState.value.travelMode
    val currentSnap = roadGraphRepository.currentSnapshot()
    if (hasPrimaryEdgesWithinRadius(currentSnap, loc.point, 150.0)) return

    liveMapIngestJob?.cancel()
    liveMapIngestJob =
      viewModelScope.launch(Dispatchers.Default + backgroundErrorHandler) {
        val mapGraph = TileRoadGraphSource.buildRoadGraphFromLiveFeatures(features, mode)
        if (mapGraph.ways.isEmpty()) {
          refreshPipelineDiagnostics()
          return@launch
        }
      val snap = roadGraphRepository.setMapFallbackGraph(mapGraph, evalCenter = loc.point)
      val hasAnyNearby = hasEdgesWithinRadius(snap, loc.point, 150.0)
      val basicOnly = snap.overpassCellCount == 0
      _uiState.update {
        it.copy(
          hasConfirmedGraphData = hasAnyNearby || snap.mapFallbackUsed || it.hasConfirmedGraphData,
          isGraphErrorState = if (hasAnyNearby || snap.mapFallbackUsed) false else it.isGraphErrorState,
          roadDataFailedStage = if (hasAnyNearby || snap.mapFallbackUsed) null else it.roadDataFailedStage,
          isUsingBasicTileData = basicOnly,
          isOfflineCached = snap.graph.fromCache && !isNetworkOnline(),
          needsMapFallbackWithin150m = !snap.hasPrimaryEdgeWithin150m,
          roadNameSource = if (snap.mapFallbackUsed && it.roadNameSource == "none") "map" else it.roadNameSource,
        )
      }
      postToPipeline {
        lastFallbackTriggerPoint = loc.point
        runAnalysis(snap, loc, mode)
      }
      rebuildDebugEdges(snap)
    }
  }

  internal fun hasEdgesWithinRadius(snap: RoadGraphRepository.GraphSnapshot, center: GeoPoint, radiusMeters: Double): Boolean =
    snap.index.queryWaysAround(center, radiusMeters).any { w ->
      w.points.size >= 2 && GeoMath.snapToPolyline(center, w.points).distanceMeters <= radiusMeters
    }

  internal fun hasPrimaryEdgesWithinRadius(snap: RoadGraphRepository.GraphSnapshot, center: GeoPoint, radiusMeters: Double): Boolean =
    snap.index.queryWaysAround(center, radiusMeters).any { w ->
      w.source != GraphDataSource.MAP &&
        w.points.size >= 2 &&
        GeoMath.snapToPolyline(center, w.points).distanceMeters <= radiusMeters
    }

  // Read from Main/IO/Default (runAnalysis callers) while the pipeline thread writes: guard every access.
  private fun recordTrailingBreadcrumb(point: GeoPoint) {
    synchronized(trailingBreadcrumbs) { recordTrailingBreadcrumbLocked(point) }
  }

  private fun recordTrailingBreadcrumbLocked(point: GeoPoint) {
    val last = trailingBreadcrumbs.lastOrNull()
    if (last != null) {
      val jumpDist = GeoMath.haversineMeters(last, point)
      if (jumpDist > 500.0) {
        trailingBreadcrumbs.clear()
      } else if (jumpDist < 80.0) {
        return
      }
    }
    trailingBreadcrumbs.addLast(point)
    while (trailingBreadcrumbs.size > 30 ||
      (trailingBreadcrumbs.size > 1 && GeoMath.haversineMeters(trailingBreadcrumbs.first(), point) > 2_200.0)
    ) {
      trailingBreadcrumbs.removeFirst()
    }
  }

  private fun onLocationUpdated(snapshot: LocationSnapshot, forceFetch: Boolean) {
    // Odometer for side-street counting (ignore GPS/teleport jumps).
    lastOdometerPoint?.let { prev ->
      val step = GeoMath.haversineMeters(prev, snapshot.point)
      if (step < 150.0) odometerMeters += step
    }
    lastOdometerPoint = snapshot.point
    val mode = _uiState.value.travelMode
    val lookahead = AheadGraphAnalyzer.computeLookaheadMeters(mode)
    recordTrailingBreadcrumb(snapshot.point)
    if (snapshot.speedMps >= 1.5 || _uiState.value.isSimulatingDrive || forceFetch) {
      lastActiveMovementAtMs = System.currentTimeMillis()
    }

    if (!snapshot.isMock) {
      val savedDist = lastSavedLivePoint?.let { GeoMath.haversineMeters(it, snapshot.point) } ?: Double.MAX_VALUE
      if (savedDist >= 100.0) {
        lastSavedLivePoint = snapshot.point
        viewModelScope.launch { settingsRepo.setLastLivePoint(snapshot.point.lat, snapshot.point.lon) }
      }
    }

    val rawSnap = roadGraphRepository.currentSnapshot()
    val reevaluatedSnap = roadGraphRepository.reevaluateFallbackForPosition(snapshot.point, minMoveMeters = 50.0)
    val curSnap = reevaluatedSnap ?: rawSnap
    val primaryNear150 = hasPrimaryEdgesWithinRadius(curSnap, snapshot.point, 150.0)
    val movedFromFallbackTrigger =
      lastFallbackTriggerPoint?.let { GeoMath.haversineMeters(it, snapshot.point) } ?: Double.MAX_VALUE
    val shouldBumpFallback = !primaryNear150 && movedFromFallbackTrigger >= 50.0
    if (shouldBumpFallback) {
      lastFallbackTriggerPoint = snapshot.point
    } else if (primaryNear150) {
      lastFallbackTriggerPoint = null
    }
    val deadReckoned =
      synchronized(trackerLock) {
        featureTracker.deadReckon(snapshot.point, previousMatchedWayId)
      }
    _uiState.update {
      val shown = it.location
      it.copy(
        // The collector may already show a newer fix; never step the arrow back to this one.
        location =
          if (shown != null && shown.isMock == snapshot.isMock && shown.timestampMs > snapshot.timestampMs) shown else snapshot,
        lookaheadMeters = lookahead,
        needsMapFallbackWithin150m = !primaryNear150,
        mapFallbackTriggerTick = if (shouldBumpFallback) it.mapFallbackTriggerTick + 1 else it.mapFallbackTriggerTick,
        features = deadReckoned?.features ?: it.features,
        timelineEntries =
          if (deadReckoned != null && deadReckoned.timelineEntries.isNotEmpty()) deadReckoned.timelineEntries
          else it.timelineEntries,
      )
    }
    syncTrackingForegroundService()

    if (curSnap.graph.ways.isNotEmpty()) {
      runAnalysis(curSnap, snapshot, mode)
    } else {
      refreshPipelineDiagnostics(curSnap)
    }
    learnUTurn(snapshot)
    // Recorded per fix (runAnalysis can be cancelled by the next fix before it reaches the end).
    recordTripSample(
      snapshot,
      if (curSnap.graph.ways.isNotEmpty()) _uiState.value.matchResult?.primary else null,
      useRawPoint = true,
    )

    if (rawSavedPins.isNotEmpty()) {
      val movedFromMatrix = lastPinsMatrixOrigin?.let { GeoMath.haversineMeters(it, snapshot.point) } ?: Double.MAX_VALUE
      if (movedFromMatrix > 50.0) {
        refreshSavedPinsDistances(force = false)
      }
    }

    val movedDist = lastFetchCenter?.let { GeoMath.haversineMeters(it, snapshot.point) } ?: Double.MAX_VALUE
    val headingDelta = lastFetchHeading?.let { GeoMath.absAngleDiff(it, snapshot.headingDeg) } ?: Double.MAX_VALUE
    val isFirstFetch =
      lastFetchCenter == null ||
        (curSnap.graph.ways.isEmpty() && curSnap.memoryTileCount == 0 && curSnap.overpassCellCount == 0)
    val isHeadingOnlyTurn = !forceFetch && movedDist < 30.0
    val shouldSkipCancelInitialFetch =
      isHeadingOnlyTurn &&
        curSnap.graph.ways.isEmpty() &&
        (tileFetchJob?.isActive == true || overpassFetchJob?.isActive == true)

    if (!shouldSkipCancelInitialFetch &&
      (forceFetch || isFirstFetch || movedDist >= AppConfig.REFETCH_DISTANCE_METERS || headingDelta >= AppConfig.REFETCH_HEADING_DELTA_DEG)
    ) {
      // Never wipe active graph on movement; updateKeepWindow handles rolling eviction cleanly.
      startCorridorFetch(snapshot, mode, forceFetch, isHeadingOnlyTurn)
    }
  }

  internal fun startCorridorFetch(
    snapshot: LocationSnapshot,
    mode: TravelMode,
    forceFetch: Boolean,
    debounceHeadingTurn: Boolean,
  ) {
    startCorridorFetchImpl(snapshot, mode, forceFetch, debounceHeadingTurn)
  }

  internal fun isNetworkOnline(): Boolean = isNetworkOnlineImpl()

  internal fun scheduleLazyCensus(snap: RoadGraphRepository.GraphSnapshot) {
    scheduleLazyCensusImpl(snap)
  }

  internal fun refreshPipelineDiagnostics(
    snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot(),
    force: Boolean = false,
  ) {
    refreshPipelineDiagnosticsImpl(snap, force)
  }

  internal data class AnalysisOutput(
    val match: MatchResult,
    val offRoad: OffRoadState,
    val features: List<RoadFeature>,
    val census: List<FeatureCensusEntry>,
    val dividedRoad: DividedRoadInfo? = null,
    val detailed: AheadAnalysisResult? = null,
    val refreshedFound: FoundRoadMatch? = null,
    val unsnappedCorridorEndpoints: Int = 0,
    val unsnappedCorridorSamples: List<String> = emptyList(),
    val reconciledTimeline: List<AheadTimelineEntry>? = null,
    val reconciledLandmarks: List<LandmarkAheadItem>? = null,
    val hasConfirmedEmptyAhead: Boolean = false,
    val analysisHealth: AnalysisHealthInfo = AnalysisHealthInfo(),
    val isLadderUpdatingState: Boolean = false,
    val showLadderLoadingSkeleton: Boolean = false,
  )


  override fun onCleared() {
    super.onCleared()
    simulateDriveJob?.cancel()
    jitterJob?.cancel()
    tileFetchJob?.cancel()
    overpassFetchJob?.cancel()
    overpassDataSource.cancelAllActiveRequests()
    locationTracker.shutdown()
    ttsAnnouncer.shutdown()
    // viewModelScope is cancelled here: save the trip in progress on a standalone IO scope.
    tripRecorder.finish()?.let { trip ->
      kotlinx.coroutines.CoroutineScope(tripIo).launch { tripHistoryStore.upsert(trip) }
    }
    // Nothing collects location once the VM is gone: stop the foreground service too.
    TrackingForegroundService.sync(getApplication(), false, false, false)
  }
}
