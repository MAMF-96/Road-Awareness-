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

internal fun RoadAwarenessViewModel.startCorridorFetchImpl(snapshot: LocationSnapshot, mode: TravelMode, forceFetch: Boolean, debounceHeadingTurn: Boolean) {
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

internal fun RoadAwarenessViewModel.ensureStatusTimingTicker() {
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

internal fun RoadAwarenessViewModel.scheduleBackgroundRetry(mode: TravelMode) {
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

internal fun RoadAwarenessViewModel.isNetworkOnlineImpl(): Boolean {
  if (DebugNetworkSimulator.isOfflineBlocked() || _uiState.value.debugOffline) return false
  return runCatching {
    val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val net = cm?.activeNetwork ?: return@runCatching false
    val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }.getOrDefault(true)
}

/** Highway card POIs: only while on a highway, one fetch at a time, only when the touched cells change. */
internal fun RoadAwarenessViewModel.maybeLoadHighwayPois(wayHighway: String?, speedMps: Double, corridor: List<GeoPoint>) {
  if (!HighwayInfoCalculator.isHighway(wayHighway, speedMps) || corridor.size < 2) return
  val cells = com.example.data.remote.HighwayPoiSource.cellsOf(corridor)
  if (cells == highwayPoiCells || highwayPoiJob?.isActive == true) return
  highwayPoiCells = cells
  highwayPoiJob =
    viewModelScope.launch(Dispatchers.IO + backgroundErrorHandler) {
      highwayPois = highwayPoiSource.poisAlong(corridor)
    }
}

internal fun RoadAwarenessViewModel.enqueueMissingAheadTiles(missingKeys: Set<String>, snapshot: LocationSnapshot, mode: TravelMode, force: Boolean = false) {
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

internal fun RoadAwarenessViewModel.scheduleLazyCensusImpl(snap: RoadGraphRepository.GraphSnapshot) {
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

internal fun RoadAwarenessViewModel.rebuildDebugEdges(snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot()) {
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
