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

internal fun RoadAwarenessViewModel.scheduleRefreshPipelineDiagnostics(snap: RoadGraphRepository.GraphSnapshot = roadGraphRepository.currentSnapshot()) {
  refreshPipelineDiagnostics(snap, force = false)
}

internal fun RoadAwarenessViewModel.refreshPipelineDiagnosticsImpl(snap: RoadGraphRepository.GraphSnapshot, force: Boolean) {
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

internal fun RoadAwarenessViewModel.computeAndPublishDiagnostics(snap: RoadGraphRepository.GraphSnapshot) {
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

internal fun arabicFeatureAnnouncement(feature: RoadFeature): String {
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
      FeatureType.ENTRY -> "دخلة"
      FeatureType.SLOW_ENTRY -> "دخلة بطيئة"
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
      FeatureType.FLYOVER_RAMP -> "طلعة كوبري"
      FeatureType.CLOVERLEAF -> "تقاطع ورقة برسيم"
      FeatureType.DIAMOND -> "تقاطع ماسي"
      FeatureType.TRUMPET -> "تقاطع بوق"
    }
  return "أمامك $typeAr على بعد $distMeters متر"
}
