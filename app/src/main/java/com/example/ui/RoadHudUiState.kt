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
