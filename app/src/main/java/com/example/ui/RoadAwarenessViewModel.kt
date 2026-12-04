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

enum class InspectorSheetDetent {
  COLLAPSED,
  HALF,
  FULL,
}

data class RoadHudUiState(
  val hasLocationPermission: Boolean = false,
  val isGpsSearching: Boolean = true,
  val location: LocationSnapshot? = null,
  val travelMode: TravelMode = TravelMode.DRIVING,
  val settings: UserSettings = UserSettings(),
  val isLoadingGraph: Boolean = false,
  val hasConfirmedGraphData: Boolean = false,
  val isGraphErrorState: Boolean = false,
  val isDataStaleOver10s: Boolean = false,
  val isUpdatingStaleData: Boolean = false,
  val showOfflineChipAfter5s: Boolean = false,
  val showSlowDataChipAfter5s: Boolean = false,
  val isUsingBasicTileData: Boolean = false,
  val lastConfirmedRoadName: BilingualName? = null,
  val tileFallbackRoad: TileRoadHint? = null,
  val roadNameSource: String = "none",
  val needsMapFallbackWithin150m: Boolean = false,
  val mapFallbackTriggerTick: Long = 0L,
  // Inspector & log diagnostics ONLY (never shown in main header/panel)
  val loadingStallReason: String? = null,
  val isOfflineCached: Boolean = false,
  val networkError: String? = null,
  val mapStyleError: String? = null,
  val recentOverpassLogs: List<OverpassRequestLog> = emptyList(),
  val overpassTestResults: List<OverpassEndpointTestResult> = emptyList(),
  val isTestingOverpass: Boolean = false,
  val matchResult: MatchResult = MatchResult(null, null, false),
  val offRoadState: OffRoadState = OffRoadState(),
  val features: List<RoadFeature> = emptyList(),
  val timelineEntries: List<AheadTimelineEntry> = emptyList(),
  val corridorWorldPoints: List<GeoPoint> = emptyList(),
  val loadedCorridorMeters: Double = 0.0,
  val hiddenMinorCount: Int = 0,
  val landmarksAhead: List<LandmarkAheadItem> = emptyList(),
  val highwayInfo: HighwayInfo? = null,
  val tracedPathSegments: List<TracedPathSegment> = emptyList(),
  val hasConfirmedEmptyAhead: Boolean = false,
  val horizonStoppedAtUnloadedBorder: Boolean = false,
  val nearbyUnreachableLinks: List<String> = emptyList(),
  val bandDiagnostics: List<BandRoadDiagnostic> = emptyList(),
  val bandCounts: BandRelationCounts = BandRelationCounts(),
  val isReducedHorizon: Boolean = false,
  val isPartialBudgetResult: Boolean = false,
  val unsnappedCorridorEndpoints: Int = 0,
  val unsnappedCorridorSamples: List<String> = emptyList(),
  val analysisHealth: AnalysisHealthInfo = AnalysisHealthInfo(),
  val unnamedLabelAudits: List<UnnamedStreetLabelAudit> = emptyList(),
  val isLadderUpdatingState: Boolean = false,
  val showLadderLoadingSkeleton: Boolean = false,
  val isOverviewMode: Boolean = false,
  val overviewSignal: Int = 0,
  val featureCensus: List<FeatureCensusEntry> = emptyList(),
  val selectedFeatureIndex: Int = 1,
  val lookaheadMeters: Double = AppConfig.DRIVING_MIN_LOOKAHEAD_M,
  /** True only while ahead tiles are actually being fetched (Fix Pass 4 / H-c). */
  val isLoadingAhead: Boolean = false,
  /** Opt-in trip history: recorded trips, newest first. */
  val trips: List<com.example.data.local.TripRecord> = emptyList(),
  val isTripHistoryOpen: Boolean = false,
  /** Trip drawn on the map with its detail panel; null when none is open. */
  val viewedTrip: com.example.data.local.TripRecord? = null,
  /** Area exits analysis shown on the map and in its card; null when closed. */
  val areaExits: AreaExitsUiState? = null,
  /** Bumped to fit the camera to [viewedTrip]. */
  val tripFocusSignal: Int = 0,
  /** "2nd on the right": per-side street numbers (from the car, or from [countAnchorLabel]). */
  val sideOrdinals: List<com.example.domain.SideOrdinal> = emptyList(),
  /** Streets passed in the last 1 km (only filled when the Show passed streets setting is on). */
  val passedStreets: List<com.example.ui.components.RoadLadderRow> = emptyList(),
  /** Whole roundabout (ring, name, every exit), resolved once and held stable while on / near the ring. */
  val roundabout: com.example.domain.RoundaboutOverview? = null,
  val roundaboutPassedExits: Int = 0,
  /** Counting starts after this point (bridge, square, landmark); null = from the car. */
  val countAnchorLabel: String? = null,
  val isDividedRoad: Boolean = false,
  val dividedRoadSeparationMeters: Double? = null,
  val dividedRoadSideOffsetMeters: Double? = null,
  val dividedRoadRuleId: String? = null,
  val dividedRoadConfidence: Double = 0.0,
  val isFollowingUser: Boolean = true,
  val recenterSignal: Int = 0,
  // Secondary sheets
  val isSearchOpen: Boolean = false,
  val isPinsSheetOpen: Boolean = false,
  val isSettingsOpen: Boolean = false,
  /** First-run intro cards; opened once on first launch and from Settings "Show intro". */
  val isOnboardingOpen: Boolean = false,
  /** A trip just ended and the one-time "download home area" prompt is due. */
  val showHomeAreaPrompt: Boolean = false,
  val isWholeRoadOpen: Boolean = false,
  val isTuneCameraOpen: Boolean = false,
  val isInspectorOpen: Boolean = false,
  val autoLowQualityActive: Boolean = false,
  val lastExitSummary: String? = null,
  val inspectorDetent: InspectorSheetDetent = InspectorSheetDetent.COLLAPSED,
  val inspectorScrollToSpotsSignal: Int = 0,
  val isMockModeActive: Boolean = BuildConfig.DEBUG,
  val mockSpeedKmh: Double = 30.0,
  val mockAccuracyMeters: Float = 3.0f,
  val mockJitterEnabled: Boolean = false,
  val isSimulatingDrive: Boolean = false,
  val simulationStatusMessage: String? = null,
  val selectedSimulationBranchWayId: Long? = null,
  val savedTestSpots: List<TestSpot> = emptyList(),
  val ignoredLiveJumps: List<String> = emptyList(),
  val recentPositionSources: List<String> = emptyList(),
  val displayLocationPoint: GeoPoint? = null,
  val displayHeadingDeg: Double? = null,
  // Search, Saved Pins & Active Route
  val searchQuery: String = "",
  val searchScope: SearchScope = SearchScope.ON_MY_ROAD,
  val isSearchingPlaces: Boolean = false,
  /** Online search failed (network / HTTP): shown instead of "No matching places". */
  val searchFailed: Boolean = false,
  val searchResults: List<SearchPlaceResult> = emptyList(),
  /** [searchResults] come from the downloaded areas' offline index (online search failed or found nothing). */
  val searchResultsOffline: Boolean = false,
  val localFoundResults: List<FoundRoadMatch> = emptyList(),
  val activeFoundRoad: FoundRoadMatch? = null,
  val isRoutingToFoundRoad: Boolean = false,
  val savedPins: List<SavedPin> = emptyList(),
  val pinSortOrder: PinSortOrder = PinSortOrder.NEAREST,
  val selectedPinId: Long? = null,
  val activeRoutePinId: Long? = null,
  val focusedPin: SavedPin? = null,
  val focusPinSignal: Int = 0,
  val explicitRoute: RouteResult? = null,
  val isLoadingRoute: Boolean = false,
  // Cache stats
  val cachedCellCount: Int = 0,
  val cachedTileCount: Int = 0,
  val oldestCacheAgeMs: Long? = null,
  val memoryTileCount: Int = 0,
  val memoryHits: Long = 0L,
  val memoryMisses: Long = 0L,
  val memoryEvictions: Int = 0,
  val diskTileCount: Int = 0,
  val diskTileBytes: Long = 0L,
  // Pipeline diagnostics, failure stage, worldwide units & debug graph overlay
  val roadDataFailedStage: String? = null,
  val pipelineDiagnostics: PipelineDiagnostics = PipelineDiagnostics(),
  val effectiveUnitSystem: UnitSystem = UnitSystem.METRIC,
  val debugGraphEdges: List<DebugGraphEdge> = emptyList(),
  val currentActiveOverpassAgeMs: Long? = null,
  // Debug-only UI chip & network simulation flags
  val debugPoorGps: Boolean = false,
  val debugOffline: Boolean = false,
  val debugUncertain: Boolean = false,
  val debugBlockOverpass: Boolean = false,
  val debugBlockTiles: Boolean = false,
  val debugSlowNetwork: Boolean = false,
  val debugForceOverpassError: Int? = null,
) {
  val selectedFeature: RoadFeature?
    get() = features.firstOrNull { it.index == selectedFeatureIndex } ?: features.firstOrNull()

  val selectedPin: SavedPin?
    get() = selectedPinId?.let { id -> savedPins.firstOrNull { it.id == id } }

  val showSearchSpeedCaution: Boolean
    get() = (location?.speedMps ?: 0.0) * 3.6 > 8.0

  val hasAnyDebugOverride: Boolean
    get() =
      debugPoorGps ||
        debugOffline ||
        debugUncertain ||
        debugBlockOverpass ||
        debugBlockTiles ||
        debugSlowNetwork ||
        debugForceOverpassError != null

  val isEffectiveLowQuality: Boolean
    get() =
      when (settings.qualitySetting) {
        QualitySetting.HIGH -> false
        QualitySetting.LOW -> true
        QualitySetting.AUTO -> autoLowQualityActive || settings.performanceModeEnabled
      }
}

private const val LOCAL_SEARCH_TIMEOUT_MS = 5_000L

class RoadAwarenessViewModel(application: Application) : AndroidViewModel(application) {
  private val db = RoadAwarenessDatabase.getInstance(application)
  private val overpassDataSource = OverpassMapDataSource(db.corridorCacheDao())
  private val highwayPoiSource = com.example.data.remote.HighwayPoiSource(db.corridorCacheDao())
  @Volatile private var highwayPois: List<com.example.data.model.PoiItem> = emptyList()
  @Volatile private var highwayPoiCells: List<Pair<Int, Int>> = emptyList()
  private var highwayPoiJob: Job? = null
  // One TileRoadGraphSource per process (shared with offline-area downloads, so one codec owns the tile dirs).
  private val offlineRegions = com.example.data.offline.OfflineRegionManager.getInstance(application)
  private val tileDataSource: TileRoadGraphSource = offlineRegions.tileSource
  private val searchService: SearchService = NominatimSearchService()
  private val offlineNameSearch by lazy {
    com.example.data.offline.search.OfflineNameSearch(
      com.example.data.offline.search.OfflineSearchDatabase.getInstance(application).dao()
    )
  }
  private val routingService: RoutingService = ValhallaRoutingService()
  private val settingsRepo = SettingsRepository(application)
  private val savedPinRepository = SavedPinRepository(db.savedPinDao())
  private val locationTracker = LocationTracker(application)
  private val ttsAnnouncer = ArabicTtsAnnouncer(application)

  private val _uiState = MutableStateFlow(RoadHudUiState())
  val uiState: StateFlow<RoadHudUiState> = _uiState.asStateFlow()

  @OptIn(ExperimentalCoroutinesApi::class)
  private val pipelineDispatcher = Dispatchers.Default.limitedParallelism(1)
  private val locationChannel = Channel<Pair<LocationSnapshot, Boolean>>(Channel.CONFLATED)

  private val roadGraphRepository = RoadGraphRepository()
  @Volatile private var overpassFailedForArea: Boolean = false
  @Volatile private var tileFailedForArea: Boolean = false

  private var lastFetchCenter: GeoPoint? = null
  private var lastFetchHeading: Double? = null
  private var lastFetchMode: TravelMode? = null
  private var lastSavedLivePoint: GeoPoint? = null
  @Volatile private var previousMatchedWayId: Long? = null
  @Volatile private var selectedOffRoadWayId: Long? = null
  @Volatile private var selectedOffRoadForwardOverride: Boolean? = null

  private val pinDistanceCache = mutableMapOf<Long, MatrixDistanceResult>()
  @Volatile private var rawSavedPins: List<SavedPin> = emptyList()
  private var lastPinsMatrixOrigin: GeoPoint? = null
  private var lastPinsMatrixMode: TravelMode? = null
  private var lastPinsMatrixAtMs: Long = 0L

  private var tileFetchJob: Job? = null
  private var overpassFetchJob: Job? = null
  private var statusTimingJob: Job? = null
  private var retryFetchJob: Job? = null
  private var analyzeJob: Job? = null
  private val analyzeLock = Any()

  // A throw in analysis / tile / Overpass code must not kill the app on the road; log it and keep tracking.
  private val backgroundErrorHandler = CoroutineExceptionHandler { _, t ->
    Log.e("RoadPipeline", "Background job failed", t)
    CrashDiagnostics.recordNonFatal(getApplication(), t)
    // Don't leave a spinner up for a job that died; the next fix or fetch starts over.
    _uiState.update { it.copy(isLoadingGraph = false, isUpdatingStaleData = false, isLoadingAhead = false) }
  }

  /** Pipeline state (match/fetch/fallback fields) has one owner: the pipeline thread. Hop there from Main/IO/Default. */
  private fun postToPipeline(block: () -> Unit) {
    viewModelScope.launch(pipelineDispatcher + backgroundErrorHandler) { block() }
  }
  private var censusJob: Job? = null
  private var searchJob: Job? = null
  private var routeJob: Job? = null
  private var pinsMatrixJob: Job? = null
  private var liveMapIngestJob: Job? = null
  private var pinsTickerJob: Job? = null
  private var lastProcessedLivePoint: GeoPoint? = null
  private var diagnosticsJob: Job? = null
  @Volatile private var lastDiagnosticsRefreshMs: Long = 0L
  private var testOverpassJob: Job? = null
  private var simulateDriveJob: Job? = null
  private var jitterJob: Job? = null
  private var mockHeadingSaveJob: Job? = null
  private var mockSpeedSaveJob: Job? = null
  private var mockAccuracySaveJob: Job? = null
  private var initializedFromSettings = false
  private var userTouchedInspectorOrMock = false

  private var loadingOrFailureStartedMs: Long = 0L
  private var offlineStartedMs: Long = 0L
  @Volatile private var lastConfirmedRoadPoint: GeoPoint? = null
  private var overpassAutoRetryCount: Int = 0
  private var overpassAutoRetryCellKey: String? = null
  @Volatile private var lastMapFeaturesQueriedCount: Int = 0
  @Volatile private var lastFallbackTriggerPoint: GeoPoint? = null
  private val trailingBreadcrumbs = ArrayDeque<GeoPoint>()
  private var allTileLabelsVersion: Long = Long.MIN_VALUE
  private var allTileLabelsCache: List<TileNameLabelRecord> = emptyList()
  private val positionSourceFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
  @Volatile private var latestUnsnappedCount: Int = 0
  @Volatile private var latestUnsnappedSamples: List<String> = emptyList()
  private var aheadPrefetchJob: Job? = null
  @Volatile private var lastAheadPrefetchKeys: Set<String> = emptySet()
  @Volatile private var lastAheadPrefetchAtMs: Long = 0L

  private val trackerLock = Any()
  private val featureTracker = FeatureTracker()
  private val wayMatchHysteresis = WayMatchHysteresis(useHmm = true)
  @Volatile private var latestTrackerStats: String = "kept=0 add=0 drop=0(none) empty=0/2"
  @Volatile private var updatingStartedAtMs: Long = 0L
  @Volatile private var lastActiveMovementAtMs: Long = System.currentTimeMillis()

  internal fun currentGraphSnapshot(): RoadGraphRepository.GraphSnapshot =
    roadGraphRepository.currentSnapshot()

  private val sideOrdinalCounter = com.example.domain.SideOrdinalCounter()
  private val passedTracker = com.example.domain.PassedStreetTracker()
  private val roundaboutTracker = com.example.domain.RoundaboutTracker()
  // Written only on the pipeline thread; read from analysis (Default) and Main.
  @Volatile private var odometerMeters = 0.0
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

  private fun computeSideOrdinals(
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

  private val tripHistoryStore =
    com.example.data.local.TripHistoryStore(
      java.io.File(application.filesDir, com.example.data.local.TripHistoryStore.FILE_NAME),
    )

  private val tripRecorder = com.example.domain.TripRecorder()
  private val tripCheckpointMs = 60_000L

  /** One file, one writer: serial so a checkpoint never lands after a clear/delete. */
  private val tripIo = Dispatchers.IO.limitedParallelism(1)
  @Volatile private var lastTripCheckpointMs = 0L
  /** Bumped by clear / delete / recording off: a save queued before that must not bring a trail back. */
  @Volatile private var tripGen = 0
  private var followBeforeTripView = true

  // Learned U-turns: detected from the live fixes (independent of trip history), stored on this device only.
  private val learnedUTurnStore =
    com.example.data.local.LearnedUTurnStore(
      java.io.File(application.filesDir, com.example.data.local.LearnedUTurnStore.FILE_NAME),
    )
  private val uTurnDetector = com.example.domain.UTurnDetector()
  @Volatile private var learnedUTurns: List<com.example.domain.LearnedUTurn> = emptyList()
  /** Anchors of map U-turns seen ahead recently; a maneuver near one is not "new". */
  @Volatile private var recentMapUTurnAnchors: List<GeoPoint> = emptyList()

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

  init {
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

  private fun postLocationEvent(snapshot: LocationSnapshot, forceFetch: Boolean) {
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

  private fun syncTrackingForegroundService() {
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

  fun setInspectorDetent(detent: InspectorSheetDetent) {
    _uiState.update { it.copy(inspectorDetent = detent) }
    if (detent == InspectorSheetDetent.FULL) {
      refreshCacheCount()
      refreshPipelineDiagnostics(force = true)
      scheduleLazyCensus(roadGraphRepository.currentSnapshot())
    }
  }

  fun openInspectorToTestSpots() {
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

  fun toggleInspectorFromShortcut(): Boolean {
    if (!DevMode.isOn) return false
    val nextOpen = !_uiState.value.isInspectorOpen
    setInspectorOpen(open = nextOpen, openInHalf = nextOpen)
    return nextOpen
  }

  fun setMockModeEnabled(enabled: Boolean) {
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

  fun setDebugStatusFlags(
    poorGps: Boolean = _uiState.value.debugPoorGps,
    offline: Boolean = _uiState.value.debugOffline,
    uncertain: Boolean = _uiState.value.debugUncertain,
  ) {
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

  fun setDebugNetworkSimulation(
    blockOverpass: Boolean = _uiState.value.debugBlockOverpass,
    blockTiles: Boolean = _uiState.value.debugBlockTiles,
    slowNetwork: Boolean = _uiState.value.debugSlowNetwork,
    forceOverpassError: Int? = _uiState.value.debugForceOverpassError,
  ) {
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

  fun resetDebugOverrides() {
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

  fun testOverpass() {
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

  fun pingOverpass() {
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

  fun onMapTappedInInspector(point: GeoPoint) {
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

  fun onMockHeadingChanged(headingDeg: Double) {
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

  fun snapHeadingToMatchedRoad() {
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

  fun stepMockAlongRoad(deltaMeters: Double) {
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

  fun toggleSimulateDrive() {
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

  fun pauseSimulateDrive(reason: String? = null) {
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

  fun setMockSpeedKmh(speedKmh: Double) {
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

  fun setMockAccuracyMeters(accuracyMeters: Float) {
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

  fun setMockJitterEnabled(enabled: Boolean) {
    if (!DevMode.isOn) return
    userTouchedInspectorOrMock = true
    _uiState.update { it.copy(mockJitterEnabled = enabled) }
    locationTracker.setMockJitterEnabled(enabled)
    recordPositionSource(if (enabled) "MOCK_JITTER_ON" else "MOCK_JITTER_OFF")
    ensureJitterLoop()
    viewModelScope.launch { settingsRepo.setMockJitterEnabled(enabled) }
  }

  private fun ensureJitterLoop() {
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

  fun selectSimulationBranch(wayId: Long) {
    if (!DevMode.isOn || !_uiState.value.isMockModeActive) return
    _uiState.update { state ->
      val next = if (state.selectedSimulationBranchWayId == wayId) null else wayId
      state.copy(selectedSimulationBranchWayId = next)
    }
  }

  fun saveTestSpot(
    name: String,
    point: GeoPoint? = null,
    headingDeg: Double? = null,
    mode: TravelMode? = null,
  ) {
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

  fun saveCensusEntryAsSpot(entry: FeatureCensusEntry, customName: String? = null) {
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

  fun loadTestSpot(spot: TestSpot) {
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

  fun deleteTestSpot(spotId: String) {
    if (!DevMode.isOn) return
    val updated = _uiState.value.savedTestSpots.filterNot { it.id == spotId }
    _uiState.update { it.copy(savedTestSpots = updated) }
    viewModelScope.launch { settingsRepo.setSavedTestSpots(updated) }
  }

  fun restoreDefaultTestSpots() {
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

  fun setDeveloperOrientation(orientation: DeveloperOrientation) {
    if (!DevMode.isOn) return
    _uiState.update { it.copy(settings = it.settings.copy(developerOrientation = orientation)) }
    viewModelScope.launch { settingsRepo.setDeveloperOrientation(orientation) }
  }

  fun setLandscapePanelSide(side: LandscapePanelSide) {
    _uiState.update { it.copy(settings = it.settings.copy(landscapePanelSide = side)) }
    viewModelScope.launch { settingsRepo.setLandscapePanelSide(side) }
  }

  private fun recordPositionSource(source: String) {
    if (!(DevMode.isOn && _uiState.value.isInspectorOpen)) return
    val timeStr = synchronized(positionSourceFmt) { positionSourceFmt.format(Date()) }
    val entry = "$timeStr $source"
    _uiState.update { state ->
      state.copy(recentPositionSources = (listOf(entry) + state.recentPositionSources).take(5))
    }
  }

  fun jumpToCensusFeature(entry: FeatureCensusEntry) {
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
    _uiState.update { it.copy(settings = it.settings.copy(tripHistoryEnabled = enabled)) }
    viewModelScope.launch { settingsRepo.setTripHistoryEnabled(enabled) }
    // Stop means stop: the part already checkpointed stays in the list, the rest is not kept.
    if (!enabled) {
      tripGen++
      tripRecorder.discard()
    }
  }

  fun clearTripHistory() {
    tripGen++
    tripRecorder.discard()
    closeTripView(backToList = false)
    _uiState.update { it.copy(trips = emptyList()) }
    viewModelScope.launch(tripIo) { tripHistoryStore.clear() }
  }

  fun deleteTrip(id: Long) {
    tripGen++
    if (tripRecorder.liveTripId == id) tripRecorder.discard()
    if (_uiState.value.viewedTrip?.id == id) closeTripView(backToList = true)
    _uiState.update { st -> st.copy(trips = st.trips.filter { it.id != id }) }
    viewModelScope.launch(tripIo) {
      val updated = tripHistoryStore.delete(id)
      _uiState.update { it.copy(trips = updated) }
    }
  }

  fun openTripHistory(open: Boolean) {
    _uiState.update {
      it.copy(isTripHistoryOpen = open, isSettingsOpen = if (open) false else it.isSettingsOpen)
    }
  }

  /** Shows one trip on the map: pauses follow mode and fits the camera to the trail. */
  fun viewTrip(trip: com.example.data.local.TripRecord) {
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
  fun closeTripView(backToList: Boolean) {
    if (_uiState.value.viewedTrip == null) {
      if (backToList) openTripHistory(true)
      return
    }
    _uiState.update { it.copy(viewedTrip = null, isTripHistoryOpen = backToList) }
    if (followBeforeTripView) recenter()
  }

  private var areaJob: Job? = null
  private var areaSearchJob: Job? = null
  private var areaRunId = 0
  private var followBeforeArea = true

  private fun updateArea(f: AreaExitsUiState.() -> AreaExitsUiState) {
    _uiState.update { st -> st.areaExits?.let { st.copy(areaExits = it.f()) } ?: st }
  }

  /** Area exits around [center] (long-press) or the current location when null. */
  fun startAreaAnalysis(center: GeoPoint?) {
    if (_uiState.value.areaExits?.drawPoints != null) return // a long-press must not wipe a drawing
    val c = center ?: _uiState.value.location?.point ?: return
    runAreaAnalysis(c, _uiState.value.settings.areaExitsRadiusMeters, null)
  }

  /** Circle ([polygon] null) or polygon analysis; polygons come from a searched area or the drawn outline. */
  private fun runAreaAnalysis(center: GeoPoint, radius: Int, polygon: List<List<GeoPoint>>?) {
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

  fun setAreaRadius(meters: Int) {
    val area = _uiState.value.areaExits ?: return
    _uiState.update { it.copy(settings = it.settings.copy(areaExitsRadiusMeters = meters)) }
    viewModelScope.launch { settingsRepo.setAreaExitsRadius(meters) }
    if (meters != area.radiusMeters || area.polygon != null) runAreaAnalysis(area.center, meters, null)
  }

  /** Looks the area up by name with the app's search service (results keep their polygon when they are real areas). */
  fun searchAreaPlaces(query: String) {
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

  /** Analyzes inside the result's polygon when it is an area, else a circle of the selected radius around its point. */
  fun analyzeAreaPlace(place: SearchPlaceResult) {
    runAreaAnalysis(place.point, _uiState.value.settings.areaExitsRadiusMeters, place.areaRings.takeIf { it.isNotEmpty() })
  }

  fun startAreaDraw() {
    areaJob?.cancel()
    areaRunId++
    updateArea {
      copy(
        drawPoints = emptyList(), polygon = null, isLoading = false, error = null, analysis = null,
        spots = emptyList(), selectedExitId = null, selectedSpotRank = null,
      )
    }
  }

  fun addAreaDrawPoint(p: GeoPoint) = updateArea { drawPoints?.let { copy(drawPoints = it + p) } ?: this }

  fun undoAreaDrawPoint() = updateArea { drawPoints?.let { copy(drawPoints = it.dropLast(1)) } ?: this }

  fun clearAreaDraw() = updateArea { drawPoints?.let { copy(drawPoints = emptyList()) } ?: this }

  fun analyzeAreaDraw() {
    val pts = _uiState.value.areaExits?.drawPoints?.takeIf { it.size >= 3 } ?: return
    runAreaAnalysis(com.example.domain.PolygonArea(listOf(pts)).center, _uiState.value.settings.areaExitsRadiusMeters, listOf(pts))
  }

  /** Tap an exit to rank spots for it; tap it again to go back to the mean over all exits. */
  fun selectAreaExit(id: Int?) {
    _uiState.update { st ->
      val a = st.areaExits ?: return@update st
      val analysis = a.analysis ?: return@update st
      val sel = if (id == a.selectedExitId) null else id
      st.copy(areaExits = a.copy(selectedExitId = sel, selectedSpotRank = null, spots = analysis.topSpots(sel)))
    }
  }

  fun selectAreaSpot(rank: Int?) {
    _uiState.update { st -> st.areaExits?.let { st.copy(areaExits = it.copy(selectedSpotRank = rank)) } ?: st }
  }

  /** Closing also leaves draw mode. */
  fun closeArea() {
    areaJob?.cancel()
    areaSearchJob?.cancel()
    if (_uiState.value.areaExits == null) return
    _uiState.update { it.copy(areaExits = null) }
    if (followBeforeArea) recenter()
  }

  /**
   * Feeds the trip recorder (only when the user enabled trip history). [matched] gives the snapped
   * point and street name; null means no road match (raw GPS point, street unchanged).
   */
  private fun recordTripSample(
    snapshot: LocationSnapshot,
    matched: com.example.data.model.RoadCandidate?,
    useRawPoint: Boolean = false,
  ) {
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
    val nextZoomTrim = (zoomTrim ?: cur.chaseZoomTrim).coerceIn(-2.0, 1.0)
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

  private fun refreshCacheCount() {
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

  fun setSearchScope(scope: SearchScope) {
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

  fun selectRecentSearchQuery(query: String) {
    _uiState.update { it.copy(searchQuery = query) }
    executeSearch()
  }

  private fun runLocalSearchNow(query: String) {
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
  private suspend fun clearSpinnerIfCurrent() {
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
  private suspend fun boundedLocalSearch(block: () -> List<FoundRoadMatch>): List<FoundRoadMatch> {
    val job = viewModelScope.async(Dispatchers.Default) { runCatching(block).getOrElse { Log.w("SearchData", "Local search failed: ${it.message}"); emptyList() } }
    return withTimeoutOrNull(LOCAL_SEARCH_TIMEOUT_MS) { job.await() }
      ?: run {
        job.cancel()
        Log.w("SearchData", "Local search took over ${LOCAL_SEARCH_TIMEOUT_MS} ms")
        emptyList()
      }
  }

  fun executeSearch() {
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

  fun selectFoundRoadMatch(match: FoundRoadMatch) {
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

  fun clearFoundRoadMatch() {
    if (_uiState.value.isRoutingToFoundRoad) {
      clearActiveRoute()
    }
    _uiState.update { it.copy(activeFoundRoad = null) }
  }

  fun focusOverviewOnFoundRoad() {
    if (_uiState.value.activeFoundRoad == null) return
    toggleOverviewMode(true)
  }

  fun toggleRouteToFoundRoad() {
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

  fun selectSearchPlace(place: SearchPlaceResult) {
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

  fun openPinsSheet(open: Boolean) {
    _uiState.update { it.copy(isPinsSheetOpen = open) }
    if (open && rawSavedPins.isNotEmpty()) {
      refreshSavedPinsDistances(force = false)
    }
  }

  fun selectPinForCallout(pinId: Long?) {
    _uiState.update { it.copy(selectedPinId = pinId) }
  }

  fun focusOnPin(pin: SavedPin) {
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

  fun togglePinSortOrder() {
    _uiState.update {
      val next =
        if (it.pinSortOrder == PinSortOrder.NEAREST) PinSortOrder.NEWEST
        else PinSortOrder.NEAREST
      it.copy(pinSortOrder = next)
    }
    publishSavedPins()
  }

  fun routeToPin(pinId: Long, forceRecompute: Boolean = false) {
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

  fun clearActiveRoute() {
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

  fun removePin(pinId: Long) {
    if (_uiState.value.activeRoutePinId == pinId) {
      clearActiveRoute()
    }
    _uiState.update {
      it.copy(selectedPinId = if (it.selectedPinId == pinId) null else it.selectedPinId)
    }
    viewModelScope.launch { savedPinRepository.removePin(pinId) }
  }

  fun clearAllPins() {
    clearActiveRoute()
    _uiState.update {
      it.copy(
        selectedPinId = null,
        isPinsSheetOpen = false,
      )
    }
    viewModelScope.launch { savedPinRepository.clearAll() }
  }

  private fun publishSavedPins() {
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

  private fun ensurePinsRefreshTicker() {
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

  private fun refreshSavedPinsDistances(force: Boolean) {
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

  private fun hasEdgesWithinRadius(snap: RoadGraphRepository.GraphSnapshot, center: GeoPoint, radiusMeters: Double): Boolean =
    snap.index.queryWaysAround(center, radiusMeters).any { w ->
      w.points.size >= 2 && GeoMath.snapToPolyline(center, w.points).distanceMeters <= radiusMeters
    }

  private fun hasPrimaryEdgesWithinRadius(snap: RoadGraphRepository.GraphSnapshot, center: GeoPoint, radiusMeters: Double): Boolean =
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

  private fun startCorridorFetch(
    snapshot: LocationSnapshot,
    mode: TravelMode,
    forceFetch: Boolean,
    debounceHeadingTurn: Boolean,
  ) {
    lastFetchCenter = snapshot.point
    lastFetchHeading = snapshot.headingDeg
    lastFetchMode = mode

    retryFetchJob?.cancel()
    overpassFailedForArea = false
    tileFailedForArea = false
    val cellKey = OverpassMapDataSource.buildCellKey(snapshot.point, mode)
    if (cellKey != overpassAutoRetryCellKey) {
      overpassAutoRetryCellKey = cellKey
      overpassAutoRetryCount = 0
    }

    val now = System.currentTimeMillis()
    val horizonMeters = _uiState.value.lookaheadMeters
    val breadcrumbs = synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.toList() }
    val (_, reqTiles) =
      tileDataSource.computeRequiredTiles(snapshot.point, snapshot.headingDeg, mode, horizonMeters, breadcrumbs)
    val keepKeys = reqTiles.mapTo(HashSet()) { it.key }
    val preSnap = roadGraphRepository.updateKeepWindow(snapshot.point, horizonMeters, keepKeys)

    val alreadyInMemoryFreshKeys =
      if (forceFetch) {
        emptySet()
      } else {
        val fresh = HashSet<String>()
        for (tile in reqTiles) {
          val hitFresh = roadGraphRepository.isTileFreshInMemory(tile.key, AppConfig.DATA_UPDATING_STALE_AGE_MS, now)
          roadGraphRepository.recordMemoryCacheProbe(hitFresh)
          if (hitFresh) fresh += tile.key
        }
        fresh
      }

    val hadNearbyBefore = hasEdgesWithinRadius(preSnap, snapshot.point, 150.0)
    val oldestUnderUser = if (hadNearbyBefore) preSnap.oldestAgeUnderPoint(snapshot.point) else null
    val staleWhileValid =
      hadNearbyBefore &&
        oldestUnderUser != null &&
        oldestUnderUser > AppConfig.DATA_UPDATING_STALE_AGE_MS &&
        isNetworkOnline()

    if (loadingOrFailureStartedMs == 0L) loadingOrFailureStartedMs = now
    if (!isNetworkOnline() && offlineStartedMs == 0L) offlineStartedMs = now
    if (hadNearbyBefore && (staleWhileValid || forceFetch)) {
      if (updatingStartedAtMs == 0L) updatingStartedAtMs = now
    } else {
      updatingStartedAtMs = 0L
    }

    ensureStatusTimingTicker()

    val keepActiveOverpass = debounceHeadingTurn && !forceFetch && overpassFetchJob?.isActive == true

    tileFetchJob?.cancel()
    tileFetchJob =
      viewModelScope.launch(Dispatchers.IO + backgroundErrorHandler) {
        if (debounceHeadingTurn && roadGraphRepository.currentSnapshot().graph.ways.isNotEmpty()) {
          delay(220L)
        }
        _uiState.update {
          it.copy(
            isLoadingGraph = !hadNearbyBefore,
            isUpdatingStaleData = false,
            networkError = null,
            roadDataFailedStage = if (hadNearbyBefore) null else it.roadDataFailedStage,
          )
        }

        tileDataSource.fetchCorridorStreamWithWindow(
          center = snapshot.point,
          headingDeg = snapshot.headingDeg,
          mode = mode,
          horizonMeters = horizonMeters,
          alreadyInMemoryFreshKeys = alreadyInMemoryFreshKeys,
          trailingBreadcrumbs = breadcrumbs,
          forceRefresh = forceFetch,
        ).collect { res ->
          res.fold(
            onSuccess = { update ->
              tileFailedForArea = false
              val newSnap =
                if (update.decodedArtifacts.isNotEmpty()) {
                  roadGraphRepository.upsertDecodedArtifacts(update.decodedArtifacts)
                } else {
                  val key = update.tileKey ?: "batch_${System.currentTimeMillis()}"
                  val bounds =
                    update.graph.loadedTiles.firstOrNull()
                      ?: TileRoadGraphSource.computeTileBounds(
                        AppConfig.TILE_GRAPH_ZOOM,
                        TileRoadGraphSource.latLonToTile(snapshot.point.lat, snapshot.point.lon, AppConfig.TILE_GRAPH_ZOOM).first,
                        TileRoadGraphSource.latLonToTile(snapshot.point.lat, snapshot.point.lon, AppConfig.TILE_GRAPH_ZOOM).second,
                      )
                  roadGraphRepository.upsertTileGraph(
                    tileKey = key,
                    bounds = bounds,
                    tileGraph = update.graph,
                    fetchedAtMs = update.graph.fetchedAtMs,
                    isEmptyDecoded = update.emptyTileKeys.isNotEmpty(),
                    pois = update.pois,
                  )
                }

              val latestLoc = _uiState.value.location ?: snapshot
              val hasNearby = hasEdgesWithinRadius(newSnap, latestLoc.point, 150.0)
              val hasPrimaryNear150 = hasPrimaryEdgesWithinRadius(newSnap, latestLoc.point, 150.0)
              val basicOnly = newSnap.overpassCellCount == 0 && (overpassFailedForArea || _uiState.value.isLoadingGraph)
              val allTilesDone = !update.isPartialOrStale
              if (allTilesDone) {
                updatingStartedAtMs = 0L
              }
              _uiState.update {
                it.copy(
                  isLoadingGraph = if (allTilesDone && (hasNearby || hadNearbyBefore)) false else it.isLoadingGraph,
                  isUpdatingStaleData = if (allTilesDone) false else it.isUpdatingStaleData,
                  hasConfirmedGraphData = hasNearby || it.hasConfirmedGraphData,
                  isGraphErrorState = if (hasNearby) false else it.isGraphErrorState,
                  roadDataFailedStage = if (hasNearby) null else it.roadDataFailedStage,
                  isUsingBasicTileData = basicOnly,
                  isOfflineCached = newSnap.graph.fromCache && !isNetworkOnline(),
                  needsMapFallbackWithin150m = !hasPrimaryNear150,
                  // New tiles may now be rendered: retry the live-map read (MapLibreHudView spaces these >= 10 s).
                  mapFallbackTriggerTick = if (!hasPrimaryNear150) it.mapFallbackTriggerTick + 1 else it.mapFallbackTriggerTick,
                )
              }
              refreshCacheCount()
              postToPipeline {
                lastFallbackTriggerPoint = if (!hasPrimaryNear150) latestLoc.point else null
                // A fix processed while this hop was queued is newer than latestLoc.
                runAnalysis(newSnap, _uiState.value.location ?: latestLoc, mode)
              }
              rebuildDebugEdges(newSnap)
            },
            onFailure = { err ->
              tileFailedForArea = true
              updatingStartedAtMs = 0L
              Log.w("TileGraphData", "Tile road graph unavailable: ${err.message}")
              // No roads near us and tiles failed: show the failure instead of an empty HUD.
              val noRoadsHere = !hasEdgesWithinRadius(roadGraphRepository.currentSnapshot(), (_uiState.value.location ?: snapshot).point, 150.0)
              _uiState.update {
                it.copy(
                  isUpdatingStaleData = false,
                  isGraphErrorState = it.isGraphErrorState || noRoadsHere,
                  roadDataFailedStage = if (noRoadsHere) "tiles" else it.roadDataFailedStage,
                )
              }
              refreshPipelineDiagnostics()
            },
          )
        }

        val postSnap = roadGraphRepository.currentSnapshot()
        val latestPostLoc = _uiState.value.location ?: snapshot
        val postNearby = hasEdgesWithinRadius(postSnap, latestPostLoc.point, 150.0)
        val postPrimaryNear150 = hasPrimaryEdgesWithinRadius(postSnap, latestPostLoc.point, 150.0)
        if (!postPrimaryNear150) {
          postToPipeline { lastFallbackTriggerPoint = latestPostLoc.point }
        }
        updatingStartedAtMs = 0L
        _uiState.update {
          it.copy(
            isLoadingGraph = if (postNearby || hadNearbyBefore || tileFailedForArea) false else it.isLoadingGraph,
            isUpdatingStaleData = false,
            hasConfirmedGraphData = postNearby || it.hasConfirmedGraphData,
            needsMapFallbackWithin150m = !postPrimaryNear150,
            mapFallbackTriggerTick = if (!postPrimaryNear150) it.mapFallbackTriggerTick + 1 else it.mapFallbackTriggerTick,
          )
        }
        refreshCacheCount()
        refreshPipelineDiagnostics(postSnap)
      }

    if (!keepActiveOverpass) {
      overpassFetchJob?.cancel()
      overpassFetchJob =
        viewModelScope.launch(Dispatchers.IO + backgroundErrorHandler) {
          if (debounceHeadingTurn && roadGraphRepository.currentSnapshot().graph.ways.isNotEmpty()) {
            delay(280L)
          }
          overpassDataSource.fetchCorridorStream(
            center = snapshot.point,
            headingDeg = snapshot.headingDeg,
            mode = mode,
            forceRefresh = forceFetch,
          ).collect { result ->
            result.fold(
              onSuccess = { update ->
                overpassFailedForArea = false
                val cellKey = OverpassMapDataSource.buildCellKey(snapshot.point, mode)
                val newSnap =
                  roadGraphRepository.upsertOverpassCell(
                    cellKey = cellKey,
                    cellCenter = snapshot.point,
                    cellGraph = update.graph,
                    fetchedAtMs = update.graph.fetchedAtMs,
                    pois = update.pois,
                  )
                val freshComplete = !update.isPartialOrStale
                val online = isNetworkOnline()
                if (freshComplete) {
                  loadingOrFailureStartedMs = 0L
                  updatingStartedAtMs = 0L
                  statusTimingJob?.cancel()
                }
                if (online && update.isFromNetwork) {
                  offlineStartedMs = 0L
                }
                val latestLoc = _uiState.value.location ?: snapshot
                val hasPrimaryNear150 = hasPrimaryEdgesWithinRadius(newSnap, latestLoc.point, 150.0)
                _uiState.update {
                  it.copy(
                    isLoadingGraph = update.isPartialOrStale && !hadNearbyBefore,
                    isUpdatingStaleData = if (freshComplete) false else it.isUpdatingStaleData,
                    hasConfirmedGraphData = true,
                    isGraphErrorState = false,
                    roadDataFailedStage = null,
                    isUsingBasicTileData = false,
                    isDataStaleOver10s = if (freshComplete) false else it.isDataStaleOver10s,
                    showSlowDataChipAfter5s = if (freshComplete) false else it.showSlowDataChipAfter5s,
                    showOfflineChipAfter5s = if (online && update.isFromNetwork) false else it.showOfflineChipAfter5s,
                    loadingStallReason = if (freshComplete) null else it.loadingStallReason,
                    isOfflineCached = newSnap.graph.fromCache && !online,
                    networkError = null,
                    needsMapFallbackWithin150m = !hasPrimaryNear150,
                  )
                }
                refreshCacheCount()
                postToPipeline { runAnalysis(newSnap, _uiState.value.location ?: latestLoc, mode) }
                rebuildDebugEdges(newSnap)
              },
              onFailure = { err ->
                overpassFailedForArea = true
                val errMsg = err.message ?: "Network error"
                Log.w("OverpassData", "Corridor load failed: $errMsg")
                val online = isNetworkOnline()
                val stallReason =
                  if (!online) "Offline: no cached Overpass cells for this area"
                  else "Overpass request failed: $errMsg"
                if (loadingOrFailureStartedMs == 0L) {
                  loadingOrFailureStartedMs = System.currentTimeMillis()
                }
                if (!online && offlineStartedMs == 0L) {
                  offlineStartedMs = System.currentTimeMillis()
                }
                val snap = roadGraphRepository.currentSnapshot()
                refreshPipelineDiagnostics(snap)
                val latestPt = _uiState.value.location?.point ?: snapshot.point
                val hasNearbyEdges = hasEdgesWithinRadius(snap, latestPt, 150.0)
                val hasTileFallback = snap.tileEdgeCount > 0 && snap.overpassEdgeCount == 0 && hasNearbyEdges
                val failedStage =
                  if (!hasNearbyEdges) _uiState.value.pipelineDiagnostics.firstFailingStageName ?: "Overpass"
                  else null
                _uiState.update {
                  it.copy(
                    isLoadingGraph = false,
                    isUpdatingStaleData = false,
                    isGraphErrorState = !hasNearbyEdges,
                    roadDataFailedStage = failedStage,
                    isUsingBasicTileData = hasTileFallback,
                    loadingStallReason = stallReason,
                    isOfflineCached = !online || hasNearbyEdges,
                    networkError = errMsg,
                  )
                }
                ensureStatusTimingTicker()
                scheduleBackgroundRetry(mode)
              },
            )
          }
        }
    }
  }

  private fun ensureStatusTimingTicker() {
    if (statusTimingJob?.isActive == true) return
    statusTimingJob =
      viewModelScope.launch {
        while (true) {
          val state = _uiState.value
          if (!state.isLoadingGraph && !state.isGraphErrorState && !overpassFailedForArea && updatingStartedAtMs == 0L && isNetworkOnline()) {
            offlineStartedMs = 0L
            loadingOrFailureStartedMs = 0L
            _uiState.update {
              it.copy(
                showSlowDataChipAfter5s = false,
                showOfflineChipAfter5s = false,
                isDataStaleOver10s = false,
                isUpdatingStaleData = false,
                roadDataFailedStage = null,
                currentActiveOverpassAgeMs = null,
              )
            }
            break
          }

          val now = System.currentTimeMillis()
          val online = isNetworkOnline()
          if (!online && offlineStartedMs == 0L) {
            offlineStartedMs = now
          } else if (online) {
            offlineStartedMs = 0L
          }

          val loadOrFailElapsed =
            if (loadingOrFailureStartedMs > 0L) now - loadingOrFailureStartedMs else 0L
          val offlineElapsed =
            if (offlineStartedMs > 0L) now - offlineStartedMs else 0L
          val activeOverpassAge = overpassDataSource.currentActiveRequestAgeMs()

          val snap = roadGraphRepository.currentSnapshot()
          val curLocPt = state.location?.point
          val hasNearbyEdges = curLocPt != null && hasEdgesWithinRadius(snap, curLocPt, 150.0)
          val isEmptyArea = _uiState.value.pipelineDiagnostics.stages.any { it.isEmptyArea }
          val tileActive = tileFetchJob?.isActive == true
          val fetchStillActive = tileActive || overpassFetchJob?.isActive == true
          val updatingOver10s =
            updatingStartedAtMs > 0L &&
              fetchStillActive &&
              (now - updatingStartedAtMs) >= 10_000L
          val slowChip = tileActive && !hasNearbyEdges && !isEmptyArea && online && loadOrFailElapsed >= AppConfig.STATUS_CHIP_DELAY_MS
          val offlineChip = (!online && offlineElapsed >= AppConfig.STATUS_CHIP_DELAY_MS) || state.debugOffline
          val skeletonTimedOut = !hasNearbyEdges && !isEmptyArea && loadOrFailElapsed >= AppConfig.SKELETON_TIMEOUT_MS
          val staleOverThreshold =
            !hasNearbyEdges &&
              !isEmptyArea &&
              (state.isLoadingGraph || state.isGraphErrorState || overpassFailedForArea) &&
              loadOrFailElapsed >= AppConfig.STALE_FAILURE_THRESHOLD_MS

          val inspectorReason =
            when {
              !online -> "Offline: cached data only"
              state.networkError != null -> "Overpass request failed: ${state.networkError}"
              activeOverpassAge != null && activeOverpassAge >= AppConfig.LOADING_REASON_TIMEOUT_MS ->
                "Overpass request slow (>${activeOverpassAge / 1000L}s)"
              else -> state.loadingStallReason
            }

          if (skeletonTimedOut && state.roadDataFailedStage == null) {
            refreshPipelineDiagnostics(snap)
          }
          val failedStage =
            when {
              isEmptyArea -> null
              skeletonTimedOut || state.isGraphErrorState ->
                _uiState.value.pipelineDiagnostics.firstFailingStageName ?: state.roadDataFailedStage ?: "Overpass"
              else -> null
            }

          _uiState.update {
            it.copy(
              showSlowDataChipAfter5s = slowChip,
              showOfflineChipAfter5s = offlineChip,
              isDataStaleOver10s = staleOverThreshold || skeletonTimedOut,
              isUpdatingStaleData = updatingOver10s,
              isGraphErrorState = if (isEmptyArea) false else (it.isGraphErrorState || skeletonTimedOut),
              roadDataFailedStage = failedStage,
              loadingStallReason = inspectorReason,
              currentActiveOverpassAgeMs = activeOverpassAge,
            )
          }
          refreshPipelineDiagnostics(snap)
          delay(1_000L)
        }
      }
  }

  private fun scheduleBackgroundRetry(mode: TravelMode) {
    if (retryFetchJob?.isActive == true) return
    val loc = _uiState.value.location ?: return
    val hasNearby = hasEdgesWithinRadius(roadGraphRepository.currentSnapshot(), loc.point, 150.0)
    if (hasNearby && overpassAutoRetryCount >= AppConfig.OVERPASS_MAX_RETRIES) return
    retryFetchJob =
      viewModelScope.launch(pipelineDispatcher + backgroundErrorHandler) {
        delay(6_000L)
        val latestLoc = _uiState.value.location ?: return@launch
        val snap = roadGraphRepository.currentSnapshot()
        val nearbyNow = hasEdgesWithinRadius(snap, latestLoc.point, 150.0)
        if (nearbyNow && overpassAutoRetryCount >= AppConfig.OVERPASS_MAX_RETRIES) return@launch
        if (_uiState.value.isGraphErrorState || (overpassFailedForArea && overpassAutoRetryCount < AppConfig.OVERPASS_MAX_RETRIES) || !_uiState.value.hasConfirmedGraphData) {
          overpassAutoRetryCount++
          startCorridorFetch(latestLoc, mode, forceFetch = false, debounceHeadingTurn = false)
        }
      }
  }

  private fun isNetworkOnline(): Boolean {
    if (DebugNetworkSimulator.isOfflineBlocked() || _uiState.value.debugOffline) return false
    return runCatching {
      val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      val net = cm?.activeNetwork ?: return@runCatching false
      val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
  }

  private fun runAnalysis(
    snap: RoadGraphRepository.GraphSnapshot,
    snapshot: LocationSnapshot,
    mode: TravelMode,
    budgetMs: Long = 150L,
  ) {
    val selWayId = selectedOffRoadWayId
    val selFwdOverride = selectedOffRoadForwardOverride
    val currentSettings = _uiState.value.settings
    val activeFoundSnapshot = _uiState.value.activeFoundRoad
    val crumbsSnapshot = synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.toList() }
    val graph = snap.graph

    val job =
      viewModelScope.launch(Dispatchers.Default + backgroundErrorHandler, start = CoroutineStart.LAZY) {
        val output =
          run {
            val m =
              synchronized(trackerLock) {
                MapMatcher.match(
                  graph = graph,
                  position = snapshot.point,
                  headingDeg = snapshot.headingDeg,
                  mode = mode,
                  previousWayId = previousMatchedWayId,
                  accuracyMeters = snapshot.accuracyMeters,
                  speedMps = snapshot.speedMps,
                  spatialIndex = snap.index,
                  graphVersion = snap.version,
                  sourceLabel = snap.sourceLabel,
                  hysteresis = wayMatchHysteresis,
                )
              }

            val nowAnalysisMs = System.currentTimeMillis()
            if (m.primary != null) {
              previousMatchedWayId = m.primary.way.id
              selectedOffRoadWayId = null
              selectedOffRoadForwardOverride = null
              val allTileLabels =
                if (allTileLabelsVersion == snap.version) {
                  allTileLabelsCache
                } else {
                  snap.labelsByTile.values.flatten().also {
                    allTileLabelsCache = it
                    allTileLabelsVersion = snap.version
                  }
                }
              val res =
                AheadGraphAnalyzer.analyzeAheadDetailed(
                  graph = graph,
                  matched = m.primary,
                  mode = mode,
                  speedMps = snapshot.speedMps,
                  showMinorJunctions = currentSettings.showMinorJunctions,
                  pois = snap.pois,
                  landmarksEnabled = currentSettings.landmarksAheadEnabled,
                  budgetMs = budgetMs,
                  shouldAbort = { !isActive },
                  tileLabels = allTileLabels,
                  spatialIndex = snap.index,
                  graphVersion = snap.version,
                  onChunkPublished = { chunkRes ->
                    if (isActive &&
                      chunkRes.analysisHealth.chunkCountPublished <= 2 &&
                      (chunkRes.features.isNotEmpty() || chunkRes.timelineEntries.isNotEmpty())
                    ) {
                      _uiState.update { st ->
                        // Early (unstabilized) chunks only fill an empty screen or a new road. Publishing
                        // them every cycle made the ladder/HUD flip between chunk and tracked results.
                        val sameRoad = st.matchResult?.primary?.way?.id == m.primary.way.id
                        val hasShownData = st.features.isNotEmpty() || st.timelineEntries.isNotEmpty()
                        if (sameRoad && hasShownData) return@update st
                        st.copy(
                          matchResult = m,
                          features = chunkRes.features,
                          timelineEntries = chunkRes.timelineEntries,
                          corridorWorldPoints = chunkRes.corridorWorldPoints.takeIf { it.size >= 2 } ?: st.corridorWorldPoints,
                          loadedCorridorMeters = chunkRes.loadedCorridorMeters,
                          bandDiagnostics = chunkRes.bandDiagnostics,
                          bandCounts = chunkRes.bandCounts,
                          analysisHealth = chunkRes.analysisHealth,
                          isLadderUpdatingState = false,
                          showLadderLoadingSkeleton = false,
                        )
                      }
                    }
                  },
                )
              val tracedIds =
                HashSet<Long>(res.tracedPathSegments.size + 1).apply {
                  add(m.primary.way.id)
                  res.tracedPathSegments.forEach { add(it.wayId) }
                }
              val hasSegments = res.analysisHealth.tracedSegmentsCount > 0 || res.corridorWorldPoints.size >= 2
              // Remember map U-turns (so a maneuver there is not "learned") and add learned ones ahead.
              recentMapUTurnAnchors =
                (res.features.filter { it.type == FeatureType.U_TURN }.map { it.anchor } + recentMapUTurnAnchors).take(30)
              val learnedAwareFeatures =
                com.example.domain.LearnedUTurns.inject(res.features, learnedUTurns, res.corridorWorldPoints)
              val reconciled =
                synchronized(trackerLock) {
                  featureTracker.reconcile(
                    nowMs = nowAnalysisMs,
                    matchedWayId = m.primary.way.id,
                    isOffRoadUnselected = false,
                    tracedWayIds = tracedIds,
                    corridorWorldPoints = res.corridorWorldPoints,
                    userPosition = snapshot.point,
                    newFeatures = learnedAwareFeatures,
                    newTimelineEntries = res.timelineEntries,
                    newLandmarks = res.landmarksAhead,
                    loadedCorridorMeters = res.loadedCorridorMeters,
                    configuredHorizonMeters = AppConfig.DRIVING_DEFAULT_HORIZON_M,
                    isPartialBudgetResult = res.isPartialBudgetResult,
                    horizonStoppedAtUnloadedBorder = res.horizonStoppedAtUnloadedBorder,
                    loadedCorridorHasSegments = hasSegments,
                  )
                }
              val finalHealth =
                res.analysisHealth.copy(
                  trackerKept = reconciled.trackerKept,
                  trackerAdded = reconciled.trackerAdded,
                  trackerDropped = reconciled.trackerDropped,
                  trackerDropReason = reconciled.dropReason,
                  consecutiveNoCorridor = reconciled.consecutiveNoCorridorCount,
                )
              latestTrackerStats = reconciled.statsSummary
              val (unsnappedCount, unsnappedSamples) =
                if (DevMode.isOn && _uiState.value.isInspectorOpen && res.corridorWorldPoints.size >= 2) {
                  TileEndpointPlanarizer.measureUnsnappedNearCorridor(graph, res.corridorWorldPoints, 30.0)
                } else {
                  0 to emptyList()
                }
              latestUnsnappedCount = unsnappedCount
              latestUnsnappedSamples = unsnappedSamples
              val offState =
                OffRoadState(
                  isOffRoad = false,
                  matchRadiusMeters = m.matchRadiusMeters,
                  searchRadiusMeters = m.matchRadiusMeters,
                )
              val updatedFound =
                activeFoundSnapshot?.let { found ->
                  LocalRoadSearchIndex.refreshFoundMatch(
                    existing = found,
                    graph = graph,
                    pois = snap.pois,
                    matched = m.primary,
                    locationPoint = snapshot.point,
                    headingDeg = snapshot.headingDeg,
                    trailingBreadcrumbs = crumbsSnapshot,
                    mode = mode,
                    timelineEntries = reconciled.timelineEntries,
                  )
                }
              AnalysisOutput(
                match = m,
                offRoad = offState,
                features = reconciled.features,
                census = emptyList(),
                dividedRoad = res.dividedRoad,
                detailed = res,
                refreshedFound = updatedFound,
                unsnappedCorridorEndpoints = unsnappedCount,
                unsnappedCorridorSamples = unsnappedSamples,
                reconciledTimeline = reconciled.timelineEntries,
                reconciledLandmarks = reconciled.landmarksAhead,
                hasConfirmedEmptyAhead = reconciled.hasConfirmedEmptyAhead,
                analysisHealth = finalHealth,
                isLadderUpdatingState = reconciled.isUpdatingState,
                showLadderLoadingSkeleton = reconciled.showLoadingSkeleton,
              )
            } else {
              previousMatchedWayId = null
              val accStr = snapshot.accuracyMeters?.let { String.format(Locale.US, "GPS ±%.0fm", it) } ?: "GPS"
              val reason =
                String.format(
                  Locale.US,
                  "No road within %.0f m (%s); searched %.0f m",
                  m.matchRadiusMeters,
                  accStr,
                  m.offRoadSearchRadiusMeters,
                )

              val matchedCand =
                selWayId?.let { targetId ->
                  m.offRoadCandidates.firstOrNull { it.candidate.way.id == targetId }
                }

              if (matchedCand != null) {
                val resolved =
                  MapMatcher.resolveOffRoadSelection(
                    graph = graph,
                    candidate = matchedCand,
                    headingDeg = snapshot.headingDeg,
                    hasReliableHeading = snapshot.hasReliableHeading,
                    mode = mode,
                    speedMps = snapshot.speedMps,
                    explicitForwardAlongWay = selFwdOverride,
                  )
                val offState =
                  OffRoadState(
                    isOffRoad = true,
                    matchRadiusMeters = m.matchRadiusMeters,
                    searchRadiusMeters = m.offRoadSearchRadiusMeters,
                    reason = reason,
                    candidates = m.offRoadCandidates,
                    selectedCandidate = resolved.selectedCandidate,
                    needsDirectionChoice = resolved.needsDirectionChoice,
                    directionGroups = resolved.directionGroups,
                    chosenForwardAlongWay = resolved.activeForwardAlongWay,
                  )
                val updatedFound =
                  activeFoundSnapshot?.let { found ->
                    LocalRoadSearchIndex.refreshFoundMatch(
                      existing = found,
                      graph = graph,
                      pois = snap.pois,
                      matched = resolved.selectedCandidate?.candidate,
                      locationPoint = snapshot.point,
                      headingDeg = snapshot.headingDeg,
                      trailingBreadcrumbs = crumbsSnapshot,
                      mode = mode,
                      timelineEntries = emptyList(),
                    )
                  }
                AnalysisOutput(
                  match = m,
                  offRoad = offState,
                  features = resolved.activeFeatures,
                  census = emptyList(),
                  refreshedFound = updatedFound,
                  hasConfirmedEmptyAhead = resolved.activeFeatures.isEmpty(),
                )
              } else {
                selectedOffRoadWayId = null
                selectedOffRoadForwardOverride = null
                    val offReconciled =
                  synchronized(trackerLock) {
                    featureTracker.reconcile(
                      nowMs = nowAnalysisMs,
                      matchedWayId = null,
                      isOffRoadUnselected = true,
                      tracedWayIds = emptySet(),
                      corridorWorldPoints = emptyList(),
                      userPosition = snapshot.point,
                      newFeatures = emptyList(),
                      newTimelineEntries = emptyList(),
                      newLandmarks = emptyList(),
                      loadedCorridorMeters = 0.0,
                      configuredHorizonMeters = AppConfig.DRIVING_DEFAULT_HORIZON_M,
                      isPartialBudgetResult = false,
                      horizonStoppedAtUnloadedBorder = false,
                      loadedCorridorHasSegments = false,
                    )
                  }
                latestTrackerStats = offReconciled.statsSummary
                val offState =
                  OffRoadState(
                    isOffRoad = true,
                    matchRadiusMeters = m.matchRadiusMeters,
                    searchRadiusMeters = m.offRoadSearchRadiusMeters,
                    reason = reason,
                    candidates = m.offRoadCandidates,
                  )
                val updatedFound =
                  activeFoundSnapshot?.let { found ->
                    LocalRoadSearchIndex.refreshFoundMatch(
                      existing = found,
                      graph = graph,
                      pois = snap.pois,
                      matched = null,
                      locationPoint = snapshot.point,
                      headingDeg = snapshot.headingDeg,
                      trailingBreadcrumbs = crumbsSnapshot,
                      mode = mode,
                      timelineEntries = emptyList(),
                    )
                  }
                AnalysisOutput(
                  match = m,
                  offRoad = offState,
                  features = offReconciled.features,
                  census = emptyList(),
                  refreshedFound = updatedFound,
                  reconciledTimeline = offReconciled.timelineEntries,
                  hasConfirmedEmptyAhead = offReconciled.hasConfirmedEmptyAhead,
                  analysisHealth =
                    AnalysisHealthInfo(
                      matchedWayId = null,
                      matchedWayInGraph = false,
                      trackerKept = offReconciled.trackerKept,
                      trackerAdded = offReconciled.trackerAdded,
                      trackerDropped = offReconciled.trackerDropped,
                      trackerDropReason = offReconciled.dropReason,
                      consecutiveNoCorridor = offReconciled.consecutiveNoCorridorCount,
                      emptyCorridorReason = EmptyCorridorReason.MATCHED_WAY_MISSING,
                    ),
                  isLadderUpdatingState = offReconciled.isUpdatingState,
                  showLadderLoadingSkeleton = offReconciled.showLoadingSkeleton,
                )
              }
            }
          }

        val match = output.match
        val offRoad = output.offRoad
        val rawFeatures = output.features
        val roundabout =
          roundaboutTracker.update(
            snap.graph,
            match.primary?.way?.id,
            snapshot.point,
            rawFeatures.firstOrNull { it.type == FeatureType.ROUNDABOUT }?.anchorNodeId,
            mode,
            System.currentTimeMillis(),
          )
        val roundaboutPassed = roundaboutTracker.passedExits
        // The stable overview replaces per-exit roundabout rows/labels of the same ring.
        val droppedRb =
          if (roundabout == null) emptySet<Int>()
          else rawFeatures.filter {
            (it.type == FeatureType.ROUNDABOUT || it.type == FeatureType.MINI_ROUNDABOUT) &&
              it.anchorNodeId != null && roundabout.ringNodeIds.contains(it.anchorNodeId)
          }.mapTo(HashSet()) { it.index }
        val features = if (droppedRb.isEmpty()) rawFeatures else rawFeatures.filter { it.index !in droppedRb }
        val shownTimeline =
          (output.reconciledTimeline ?: output.detailed?.timelineEntries ?: emptyList())
            .let { tl -> if (droppedRb.isEmpty()) tl else tl.filter { e -> e.featureIndex?.let { it in droppedRb } != true } }
        val sideOrdinals = computeSideOrdinals(features, shownTimeline)
        val countAnchorLabel = synchronized(sideOrdinalCounter) { sideOrdinalCounter.anchor?.label }
        val dividedRoad = output.dividedRoad
        val detailed = output.detailed
        val refreshedFound = output.refreshedFound

        // Side effects stay out of the update lambda: it can be retried under contention.
        val movedFromConfirmed =
          lastConfirmedRoadPoint?.let { GeoMath.haversineMeters(it, snapshot.point) } ?: Double.MAX_VALUE
        val freshConfirmedName =
          when {
            match.primary != null && match.primary.name.hasAny -> match.primary.name
            offRoad.selectedCandidate?.candidate?.name?.hasAny == true -> offRoad.selectedCandidate.candidate.name
            else -> null
          }
        val dropConfirmedName = freshConfirmedName == null && movedFromConfirmed > 300.0
        if (freshConfirmedName != null) {
          lastConfirmedRoadPoint = snapshot.point
        } else if (dropConfirmedName) {
          lastConfirmedRoadPoint = null
        }


        _uiState.update { state ->
          val keptIndex =
            if (features.any { it.index == state.selectedFeatureIndex }) state.selectedFeatureIndex
            else features.firstOrNull()?.index ?: 1
          val confirmedName = freshConfirmedName ?: if (dropConfirmedName) null else state.lastConfirmedRoadName
          val activeWay = match.primary?.way ?: offRoad.selectedCandidate?.candidate?.way
          val source =
            when {
              activeWay?.source == GraphDataSource.TILES -> "tiles"
              activeWay?.source == GraphDataSource.MAP -> "map"
              activeWay?.source == GraphDataSource.OVERPASS -> "overpass"
              snap.mapFallbackUsed -> "map"
              snap.tileEdgeCount > 0 && snap.overpassEdgeCount > 0 -> "merged"
              snap.tileEdgeCount > 0 -> "tiles"
              snap.overpassEdgeCount > 0 -> "overpass"
              confirmedName != null -> "cached"
              else -> "none"
            }
          val preservedCorridor =
            if (output.showLadderLoadingSkeleton) emptyList()
            else detailed?.corridorWorldPoints?.takeIf { it.size >= 2 } ?: state.corridorWorldPoints
          state.copy(
            matchResult = match,
            offRoadState = offRoad,
            features = features,
            timelineEntries = shownTimeline,
            sideOrdinals = sideOrdinals,
            roundabout = roundabout,
            roundaboutPassedExits = roundaboutPassed,
            passedStreets =
              if (_uiState.value.settings.showPassedStreets) {
                passedTracker.update(
                  odometerMeters,
                  com.example.ui.components.RoadLadderBuilder.buildLadder(
                    features = features,
                    timelineEntries = shownTimeline,
                    selectedFeatureIndex = 1,
                    ladderOrder = com.example.data.model.LadderOrder.NEAREST_AT_TOP,
                  ).rows,
                )
              } else {
                emptyList()
              },
            countAnchorLabel = countAnchorLabel,
            corridorWorldPoints = preservedCorridor,
            loadedCorridorMeters = detailed?.loadedCorridorMeters ?: 0.0,
            highwayInfo =
              if (HighwayInfoCalculator.isHighway(match.primary?.way?.tags?.highway, snapshot.speedMps)) {
                HighwayInfoCalculator.compute(preservedCorridor, snap.pois + highwayPois, features).takeUnless { it.isEmpty }
              } else {
                null
              },
            hiddenMinorCount = detailed?.hiddenMinorCount ?: 0,
            landmarksAhead = output.reconciledLandmarks ?: detailed?.landmarksAhead ?: emptyList(),
            tracedPathSegments = detailed?.tracedPathSegments ?: emptyList(),
            hasConfirmedEmptyAhead = output.hasConfirmedEmptyAhead,
            horizonStoppedAtUnloadedBorder = detailed?.horizonStoppedAtUnloadedBorder ?: false,
            nearbyUnreachableLinks = detailed?.nearbyUnreachableLinks ?: emptyList(),
            bandDiagnostics = detailed?.bandDiagnostics ?: emptyList(),
            bandCounts = detailed?.bandCounts ?: BandRelationCounts(),
            isReducedHorizon = detailed?.isReducedHorizon ?: (snap.graph.ways.size > 8_000),
            isPartialBudgetResult = detailed?.isPartialBudgetResult ?: false,
            unsnappedCorridorEndpoints = output.unsnappedCorridorEndpoints,
            unsnappedCorridorSamples = output.unsnappedCorridorSamples,
            analysisHealth = output.analysisHealth,
            unnamedLabelAudits = detailed?.unnamedLabelAudits ?: emptyList(),
            isLadderUpdatingState = output.isLadderUpdatingState,
            showLadderLoadingSkeleton = output.showLadderLoadingSkeleton,
            activeFoundRoad = if (state.activeFoundRoad != null) refreshedFound else null,
            selectedFeatureIndex = keptIndex,
            lastConfirmedRoadName = confirmedName,
            roadNameSource = source,
            tileFallbackRoad = if (match.primary != null) null else state.tileFallbackRoad,
            isDividedRoad = dividedRoad?.isDivided == true,
            dividedRoadSeparationMeters = dividedRoad?.separationMeters,
            dividedRoadSideOffsetMeters = dividedRoad?.partnerSideOffsetMeters,
            dividedRoadRuleId = dividedRoad?.ruleId,
            dividedRoadConfidence = dividedRoad?.confidence ?: 0.0,
          )
        }
        maybeLoadHighwayPois(match.primary?.way?.tags?.highway, snapshot.speedMps, _uiState.value.corridorWorldPoints)
        refreshPipelineDiagnostics(snap)
        rebuildDebugEdges(snap)
        scheduleLazyCensus(snap)

        if (_uiState.value.settings.arabicTtsEnabled && features.isNotEmpty()) {
          // Bumps are only worth speaking when close; farther ones wait for the 150 m mark.
          val bump = features.firstOrNull { it.type == FeatureType.SPEED_BUMP && it.distanceMeters <= 150.0 }
          val first = features.firstOrNull { it.type != FeatureType.SPEED_BUMP }
          if (bump != null) {
            val n = 1 + bump.hiddenSubFeatures.size
            val what = when (n) { 1 -> "مطب"; 2 -> "مطبان"; else -> "$n مطبات" }
            ttsAnnouncer.speakIfNew("BUMP_${bump.anchorNodeId}", "$what بعد ${bump.distanceMeters.toInt()} متر")
          } else if (first != null) {
            ttsAnnouncer.speakIfNew("${first.effectiveDisplayType()}_${first.anchorNodeId}", arabicFeatureAnnouncement(first))
          }
        }
        if (detailed?.horizonStoppedAtUnloadedBorder == true && detailed.loadingAheadTileKeys.isNotEmpty()) {
          // Reached an unloaded tile border: request the next tiles immediately.
          enqueueMissingAheadTiles(detailed.loadingAheadTileKeys.toSet(), snapshot, mode, force = true)
        } else if (detailed != null) {
          // Continuous prefetch along the traced path up to ~3 km ahead.
          val required = minOf(_uiState.value.lookaheadMeters, AppConfig.AHEAD_PREFETCH_MAX_M)
          if (detailed.loadedCorridorMeters + 50.0 < required && detailed.corridorWorldPoints.size >= 2) {
            val keys =
              AheadTilePrefetchPlanner.keysAhead(
                corridor = detailed.corridorWorldPoints,
                loadedMeters = detailed.loadedCorridorMeters,
                requiredMeters = required,
              )
            enqueueMissingAheadTiles(keys, snapshot, mode)
          }
        }
        if (detailed?.isPartialBudgetResult == true && budgetMs <= 160L && isActive) {
          delay(25L)
          val self = coroutineContext[Job]
          // Skip if a newer analysis started while this hop was queued: the rerun would publish an old fix.
          postToPipeline { if (analyzeJob === self) runAnalysis(snap, snapshot, mode, budgetMs = 600L) }
        }
      }
    // runAnalysis is called from several dispatchers: swap under a lock so no job escapes cancellation.
    synchronized(analyzeLock) {
      analyzeJob?.cancel()
      analyzeJob = job
    }
    job.start()
  }

  /** Highway card POIs: only while on a highway, one fetch at a time, only when the touched cells change. */
  private fun maybeLoadHighwayPois(wayHighway: String?, speedMps: Double, corridor: List<GeoPoint>) {
    if (!HighwayInfoCalculator.isHighway(wayHighway, speedMps) || corridor.size < 2) return
    val cells = com.example.data.remote.HighwayPoiSource.cellsOf(corridor)
    if (cells == highwayPoiCells || highwayPoiJob?.isActive == true) return
    highwayPoiCells = cells
    highwayPoiJob =
      viewModelScope.launch(Dispatchers.IO + backgroundErrorHandler) {
        highwayPois = highwayPoiSource.poisAlong(corridor)
      }
  }

  private fun enqueueMissingAheadTiles(
    missingKeys: Set<String>,
    snapshot: LocationSnapshot,
    mode: TravelMode,
    force: Boolean = false,
  ) {
    if (missingKeys.isEmpty()) return
    val now = System.currentTimeMillis()
    if (!force && missingKeys == lastAheadPrefetchKeys && (now - lastAheadPrefetchAtMs) < 5_000L) return
    // Only skip while a job for the same keys is already running; new border keys start right away.
    if (aheadPrefetchJob?.isActive == true && lastAheadPrefetchKeys.containsAll(missingKeys)) return
    lastAheadPrefetchKeys = missingKeys
    lastAheadPrefetchAtMs = now
    aheadPrefetchJob =
      viewModelScope.launch(Dispatchers.Default + backgroundErrorHandler) {
        val uncached =
          missingKeys.filterNot { key ->
            roadGraphRepository.isTileFreshInMemory(key, AppConfig.DATA_UPDATING_STALE_AGE_MS, now)
          }.toSet()
        if (uncached.isEmpty()) return@launch
        _uiState.update { it.copy(isLoadingAhead = true) }
        val artifacts =
          try {
            tileDataSource.fetchMissingTileKeys(uncached, mode)
          } finally {
            _uiState.update { it.copy(isLoadingAhead = false) }
          }
        if (artifacts.isNotEmpty()) {
          val updatedSnap = roadGraphRepository.upsertDecodedArtifacts(artifacts)
          postToPipeline { runAnalysis(updatedSnap, _uiState.value.location ?: snapshot, _uiState.value.travelMode) }
          rebuildDebugEdges(updatedSnap)
        }
      }
  }

  private fun scheduleLazyCensus(snap: RoadGraphRepository.GraphSnapshot) {
    if (!DevMode.isOn) return
    val state = _uiState.value
    if (!state.isInspectorOpen || state.inspectorDetent != InspectorSheetDetent.FULL) return
    val loc = state.location ?: return
    val mode = state.travelMode
    censusJob?.cancel()
    censusJob =
      viewModelScope.launch {
        val census =
          withContext(Dispatchers.Default) {
            AheadGraphAnalyzer.computeFeatureCensus(snap.graph, loc.point, mode, 1500.0)
          }
        _uiState.update { it.copy(featureCensus = census) }
      }
  }

  private fun rebuildDebugEdges(snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot()) {
    if (!DevMode.isOn || !_uiState.value.settings.showGraphEdges) {
      if (_uiState.value.debugGraphEdges.isNotEmpty()) {
        _uiState.update { it.copy(debugGraphEdges = emptyList()) }
      }
      return
    }
    viewModelScope.launch(Dispatchers.Default) {
      val center = _uiState.value.location?.point
      val waysToShow =
        if (center != null) snap.index.queryWaysAround(center, 1_800.0)
        else snap.graph.ways.values
      val edges = ArrayList<DebugGraphEdge>(256)
      val matchedId = _uiState.value.matchResult.primary?.way?.id
        ?: _uiState.value.offRoadState.selectedCandidate?.candidate?.way?.id

      var tileCount = 0
      var ovpCount = 0
      for (way in waysToShow) {
        if (way.points.size < 2) continue
        if (way.id == matchedId) continue
        when (way.source) {
          GraphDataSource.OVERPASS -> if (ovpCount < 180) {
            edges += DebugGraphEdge(way.id, way.points, DebugEdgeCategory.OVERPASS)
            ovpCount++
          }
          else -> if (tileCount < 180) {
            edges += DebugGraphEdge(way.id, way.points, DebugEdgeCategory.TILE)
            tileCount++
          }
        }
        if (tileCount >= 180 && ovpCount >= 180) break
      }
      if (matchedId != null) {
        snap.graph.ways[matchedId]?.takeIf { it.points.size >= 2 }?.let { matchedWay ->
          edges += DebugGraphEdge(matchedWay.id, matchedWay.points, DebugEdgeCategory.MATCHED)
        }
      }
      _uiState.update { it.copy(debugGraphEdges = edges) }
    }
  }

  private fun scheduleRefreshPipelineDiagnostics(snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot()) {
    refreshPipelineDiagnostics(snap, force = false)
  }

  private fun refreshPipelineDiagnostics(
    snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot(),
    force: Boolean = false,
  ) {
    if (!_uiState.value.isInspectorOpen) return
    val now = System.currentTimeMillis()
    if (!force && (now - lastDiagnosticsRefreshMs) < 2_000L) return
    if (force) {
      diagnosticsJob?.cancel()
    } else if (diagnosticsJob?.isActive == true) {
      return
    }
    lastDiagnosticsRefreshMs = now
    diagnosticsJob =
      viewModelScope.launch(pipelineDispatcher) {
        computeAndPublishDiagnostics(snap)
      }
  }

  private fun computeAndPublishDiagnostics(snap: RoadGraphRepository.GraphSnapshot) {
    if (!_uiState.value.isInspectorOpen) return
    val state = _uiState.value
    val loc = state.location
    val pt = loc?.point
    val urlInfo = tileDataSource.tileUrlInfo.value
    val fetchInfo = tileDataSource.tileFetchInfo.value
    val decodeInfo = tileDataSource.mvtDecodeInfo.value
    val ovpStats = overpassDataSource.endpointStats()
    val stats60s = overpassDataSource.loaderStats60s()
    val activeOvpAge = overpassDataSource.currentActiveRequestAgeMs()
    val g = snap.graph

    val localStats = if (pt != null) snap.index.computeLocalStats(pt) else null
    val edges150 = localStats?.edges150 ?: 0
    val edges500 = localStats?.edges500 ?: 0
    val nodes500 = localStats?.nodes500 ?: 0
    val edges1500 = localStats?.edges1500 ?: 0
    val nodes1500 = localStats?.nodes1500 ?: 0
    val nearestHit = localStats?.nearest
    val nearestDist = nearestHit?.distanceMeters ?: Double.MAX_VALUE
    val nearestWay = nearestHit?.way
    val nearestName =
      nearestWay?.let { w ->
        val bn = BilingualName.fromOsmTags(w.tags)
        bn.primaryText ?: bn.ref ?: "unnamed"
      } ?: "none"
    val nearestClass = nearestWay?.tags?.highway ?: "-"

    val tileBoundsStr =
      g.loadedTiles.takeIf { it.isNotEmpty() }?.let { tiles ->
        val minLat = tiles.minOf { it.south }
        val maxLat = tiles.maxOf { it.north }
        val minLon = tiles.minOf { it.west }
        val maxLon = tiles.maxOf { it.east }
        String.format(Locale.US, "[%.3f..%.3f, %.3f..%.3f]", minLat, maxLat, minLon, maxLon)
      } ?: "none"

    val nearestStr =
      if (nearestHit != null) {
        String.format(Locale.US, "nearest=%.0fm(%s/%s)", nearestDist, nearestName.take(18), nearestClass)
      } else {
        "nearest=none"
      }

    val centerTileKey =
      pt?.let {
        val (cx, cy) = TileRoadGraphSource.latLonToTile(it.lat, it.lon, AppConfig.TILE_GRAPH_ZOOM)
        "${AppConfig.TILE_GRAPH_ZOOM}_${cx}_${cy}"
      }
    val isEmptyArea =
      centerTileKey != null && snap.isCenterTileDecodedEmpty(centerTileKey) && edges1500 == 0

    val nearbyLabels =
      if (pt != null && nearestWay != null) {
        TileRoadGraphSource.inspectLabelsNearWay(nearestWay, snap.allLabelsNear(pt), radiusMeters = 20.0)
      } else {
        emptyList()
      }

    val stageA =
      PipelineStageLine(
        stageId = "a",
        label = "Tile URL",
        ok = urlInfo.ok,
        summary = "${urlInfo.howResolved} ${urlInfo.scheme} ${urlInfo.template.take(44)}",
        elapsedMs = if (urlInfo.fetchedAtMs > 0L) ((System.currentTimeMillis() - urlInfo.fetchedAtMs) / 1000L).coerceAtLeast(0L) else null,
        reason = urlInfo.reason,
      )
    val stageB =
      PipelineStageLine(
        stageId = "b",
        label = "Tile fetch",
        ok = fetchInfo.ok,
        summary = "z14 ${fetchInfo.centerTileKey} ${fetchInfo.okCount}/${fetchInfo.requestedCount} c=${fetchInfo.cacheHitCount} n=${fetchInfo.netHitCount} ${fetchInfo.totalBytes / 1024L}KB http=${fetchInfo.lastHttpStatus} enc=${fetchInfo.contentEncoding}",
        elapsedMs = fetchInfo.durationMs.takeIf { it > 0L },
        reason = fetchInfo.reason,
      )
    val timingPart = decodeInfo.timingBreakdown.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
    val stageC =
      PipelineStageLine(
        stageId = "c",
        label = "MVT decode",
        ok = decodeInfo.ok || isEmptyArea,
        summary = "tiles=${decodeInfo.tileCount} ext=${decodeInfo.extent} layers=[${decodeInfo.layersSummary}] ${decodeInfo.sampleCoords.take(36)}$timingPart",
        elapsedMs = decodeInfo.durationMs.takeIf { it > 0L },
        reason = decodeInfo.errorReason,
        isEmptyArea = isEmptyArea,
      )
    val graphIntegrityOk = snap.idCollisions == 0 && snap.danglingNodeRefs == 0
    val graphOk = edges1500 > 0 && graphIntegrityOk
    val avgPerTileStr = String.format(Locale.US, "%.1f", snap.waysPerTileAvg)
    val stageD =
      PipelineStageLine(
        stageId = "d",
        label = "Graph build",
        ok = graphOk || (isEmptyArea && graphIntegrityOk),
        summary = "v${snap.version} ways=${g.ways.size} tile=${snap.waysPerTileMin}/$avgPerTileStr/${snap.waysPerTileMax} col=${snap.idCollisions} dang=${snap.danglingNodeRefs} border=${snap.borderStitchStats.totalBorderEndpoints}/${snap.borderStitchStats.connectedBorderEndpoints}/${snap.borderStitchStats.unconnectedBorderEndpoints} 150m:${edges150}e 500m:${nodes500}n/${edges500}e 1.5km:${edges1500}e bbox=$tileBoundsStr $nearestStr",
        reason = when {
          !graphIntegrityOk -> "col=${snap.idCollisions} dang=${snap.danglingNodeRefs}"
          isEmptyArea -> "empty area"
          edges1500 == 0 && tileFailedForArea -> "no decoded edges near user"
          else -> null
        },
        isEmptyArea = isEmptyArea,
      )
    val ovpOk = snap.overpassEdgeCount > 0 && !overpassFailedForArea
    val ovpSummary =
      ovpStats.joinToString(" | ") { st ->
        "${st.host.substringBefore('.')}:${st.lastStatus}/${st.durationMs}ms/${st.cellMeters}m/+${st.edgesAdded}"
      }
    val stageE =
      PipelineStageLine(
        stageId = "e",
        label = "Overpass",
        ok = ovpOk,
        summary = ovpSummary.ifBlank { "no attempts" },
        reason = if (!ovpOk) state.networkError else null,
      )
    val match = state.matchResult
    val matchOk = match.primary != null
    val matchDiag = match.diagnostics
    val matchSummary =
      when {
        match.primary != null ->
          String.format(
            Locale.US,
            "v%d(%s) idx=%d r=%.0fm off=%.1fm conf=%.2f way=%d cands=%d %s",
            matchDiag.graphVersionRead,
            matchDiag.sourceRead,
            matchDiag.indexEdgeCount,
            match.matchRadiusMeters,
            match.primary.lateralOffsetMeters,
            match.primary.confidence,
            match.primary.way.id,
            match.offRoadCandidates.size,
            matchDiag.toFilterSummary(),
          )
        loc == null -> "no GPS fix"
        else ->
          String.format(
            Locale.US,
            "v%d(%s) idx=%d r=%.0fm/%s cands=%d %s",
            matchDiag.graphVersionRead,
            matchDiag.sourceRead,
            matchDiag.indexEdgeCount,
            match.matchRadiusMeters,
            loc.accuracyMeters?.let { "±${it.toInt()}m" } ?: "acc--",
            state.offRoadState.candidates.size,
            matchDiag.toFilterSummary(),
          )
      }
    val stageF =
      PipelineStageLine(
        stageId = "f",
        label = "Map matching",
        ok = matchOk,
        summary = matchSummary,
        elapsedMs = matchDiag.matchDurationMs.takeIf { it > 0L },
        reason = if (!matchOk) state.offRoadState.reason else null,
      )
    val stageG =
      PipelineStageLine(
        stageId = "g",
        label = "Loader 60s",
        ok = true,
        summary = "start=${stats60s.started60s} done=${stats60s.completed60s} cancel=${stats60s.cancelled60s} act=${activeOvpAge?.let { "${it / 1000L}s" } ?: "-"}",
      )
    val hemiLat = pt?.let { if (it.lat >= 0.0) "N" else "S" } ?: "-"
    val hemiLon = pt?.let { if (it.lon >= 0.0) "E" else "W" } ?: "-"
    val script = GeoMath.detectLocaleScript()
    val amFlag = if (pt != null && kotlin.math.abs(pt.lon) > 179.0) " AM!" else ""
    val posTag = pt?.let { String.format(Locale.US, "%.4f%s,%.4f%s%s", kotlin.math.abs(it.lat), hemiLat, kotlin.math.abs(it.lon), hemiLon, amFlag) } ?: "no-fix"
    val devLocale = Locale.getDefault().toLanguageTag()
    val stageH =
      PipelineStageLine(
        stageId = "h",
        label = "Region",
        ok = true,
        summary = "$posTag script=$script units=${state.effectiveUnitSystem.name} ($devLocale)",
      )
    val stageI =
      PipelineStageLine(
        stageId = "i",
        label = "Map fallback",
        ok = true,
        summary = "used=${if (snap.mapFallbackUsed) "yes" else "no"} ways=${snap.mapFallbackWaysAdded} queried=$lastMapFeaturesQueriedCount",
      )

    val stages = listOf(stageA, stageB, stageC, stageD, stageE, stageF, stageG, stageH, stageI)
    // Stage e (Overpass) must never make overall tile-backed graph red when stage d already succeeded
    val firstFailing =
      if (graphOk || (isEmptyArea && graphIntegrityOk)) {
        null
      } else {
        listOf(stageA, stageB, stageC, stageD).firstOrNull { !it.ok && !it.isEmptyArea }?.label
      }

    val isInconsistent =
      pt != null &&
        edges1500 > 0 &&
        nearestHit != null &&
        nearestDist <= match.matchRadiusMeters &&
        match.primary == null &&
        matchDiag.graphVersionRead == snap.version
    val inconsistentBanner =
      if (isInconsistent) {
        String.format(
          Locale.US,
          "Inconsistent match: d=%.1fm<=%.0fm nearest=%s way=%d %s",
          nearestDist,
          match.matchRadiusMeters,
          nearestName,
          nearestWay?.id ?: 0L,
          matchDiag.toFilterSummary(),
        )
      } else {
        null
      }

    val watchdog = MainThreadWatchdog.snapshot()
    val pStats =
      snap.planarizeStats.copy(
        unsnappedCorridorEndpoints = latestUnsnappedCount,
        unsnappedSamples = latestUnsnappedSamples,
      )
    val reducedFlag = state.isReducedHorizon || g.ways.size > 8_000
    val rollingSummary =
      "mem=${snap.memoryTileCount}/${AppConfig.MAX_MEMORY_TILES} hit=${snap.memoryHits}/miss=${snap.memoryMisses} ev=${snap.evictions} trail=${synchronized(trailingBreadcrumbs) { trailingBreadcrumbs.size }} lockWait=${String.format(Locale.US, "%.2f", watchdog.repoLockMaxWaitMs)}ms lockHold=${String.format(Locale.US, "%.2f", watchdog.repoLockMaxHoldMs)}ms"
    val horizonSummary =
      "horizon=${state.lookaheadMeters.toInt()}m loaded=${state.loadedCorridorMeters.toInt()}m timeline=${state.timelineEntries.size} lm=${state.landmarksAhead.size} hiddenMinor=${state.hiddenMinorCount}${if (reducedFlag) " · reduced horizon" else ""}${if (state.horizonStoppedAtUnloadedBorder) " · road continues (loading)" else ""}"

    _uiState.update {
      it.copy(
        currentActiveOverpassAgeMs = activeOvpAge,
        pipelineDiagnostics =
          PipelineDiagnostics(
            tileUrl = urlInfo,
            tileFetch = fetchInfo,
            mvtDecode = decodeInfo,
            stages = stages,
            firstFailingStageName = firstFailing,
            isInconsistentMatch = isInconsistent,
            inconsistentBannerText = inconsistentBanner,
            nearestEdgeSummary = nearestStr,
            nearbyTileLabels = nearbyLabels,
            graphVersion = snap.version,
            rollingWindowSummary = rollingSummary,
            horizonStatsSummary = horizonSummary,
            idCollisions = snap.idCollisions,
            danglingNodeRefs = snap.danglingNodeRefs,
            borderStitchStats = snap.borderStitchStats,
            isReducedHorizon = reducedFlag,
            watchdogBlockedCount = watchdog.blockedCount,
            watchdogMaxBlockMs = watchdog.maxBlockMs,
            watchdogTopOffenders = watchdog.topOffenders,
            repoLockMaxWaitMs = watchdog.repoLockMaxWaitMs,
            repoLockMaxHoldMs = watchdog.repoLockMaxHoldMs,
            planarizeStats = pStats,
            trackerStatsSummary = latestTrackerStats,
            analysisHealth = it.analysisHealth,
            unnamedLabelAudits = it.unnamedLabelAudits,
          ),
      )
    }
  }

  private data class AnalysisOutput(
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

  private fun arabicFeatureAnnouncement(feature: RoadFeature): String {
    val distMeters = feature.distanceMeters.toInt()
    val typeAr =
      when (feature.effectiveDisplayType()) {
        FeatureType.FOUR_WAY -> "تقاطع رباعي"
        FeatureType.MULTI_WAY -> "تقاطع متعدد"
        FeatureType.T_JUNCTION -> "تقاطع"
        FeatureType.Y_JUNCTION -> "تفرع"
        FeatureType.ROUNDABOUT -> "دوار"
        FeatureType.MINI_ROUNDABOUT -> "دوار صغير"
        FeatureType.FORK -> "تفرع طريق"
        FeatureType.MERGE -> "اندماج طريق"
        FeatureType.ON_RAMP -> "منحدر دخول"
        FeatureType.OFF_RAMP -> "مخرج منحدر"
        FeatureType.BRIDGE -> "جسر"
        FeatureType.TUNNEL -> "نفق"
        FeatureType.OVERPASS_ABOVE -> "جسر علوي"
        FeatureType.UNDERPASS_BELOW -> "معبر سفلي"
        FeatureType.U_TURN -> "التفاف للخلف"
        FeatureType.DEAD_END -> "طريق مسدود"
        FeatureType.CUL_DE_SAC -> "نهاية دائرية"
        FeatureType.SERVICE_ROAD -> "طريق خدمة"
        FeatureType.SHARP_CURVE -> "منعطف حاد"
        FeatureType.HAIRPIN -> "منعطف دبوسي حاد"
        FeatureType.WINDING_ROAD -> "طريق متعرج"
        FeatureType.FOOTPATH -> "ممر مشاة"
        FeatureType.CROSSWALK -> "معبر مشاة"
        FeatureType.FOOTBRIDGE -> "جسر مشاة"
        FeatureType.TOLL_PLAZA -> "بوابة رسوم"
        FeatureType.CHECKPOINT -> "نقطة تفتيش"
        FeatureType.BARRIER -> "حاجز طريق"
        FeatureType.ROAD_WORKS -> "أعمال طريق"
        FeatureType.STAGGERED_JUNCTION -> "تقاطع متدرج"
        FeatureType.DIVIDED_ROAD -> "طريق مفصول"
        FeatureType.MEDIAN_OPENING -> "فتحة دوران بالجزيرة"
        FeatureType.FRONTAGE_ROAD -> "طريق خدمة موازٍ"
        FeatureType.INTERCHANGE, FeatureType.DIRECTIONAL -> "تقاطع حُر"
        FeatureType.SPEED_BUMP -> "مطب"
        FeatureType.CLOVERLEAF -> "تقاطع ورقة برسيم"
        FeatureType.DIAMOND -> "تقاطع ماسي"
        FeatureType.TRUMPET -> "تقاطع بوق"
      }
    return "أمامك $typeAr على بعد $distMeters متر"
  }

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
