package com.example.ui

import com.example.ui.RoadAwarenessViewModel.AnalysisOutput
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

internal fun RoadAwarenessViewModel.runAnalysis(snap: RoadGraphRepository.GraphSnapshot, snapshot: LocationSnapshot, mode: TravelMode, budgetMs: Long = 150L) {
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
