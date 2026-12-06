package com.example.ui.components

import com.example.util.DevMode
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.R
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DeveloperOrientation
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandscapePanelSide
import com.example.data.model.NameOrder
import com.example.data.model.PanelStyle
import com.example.data.model.QualitySetting
import com.example.data.model.RelativeDirection
import com.example.data.model.TestSpot
import com.example.data.model.ThemePreference
import com.example.data.model.TravelMode
import com.example.data.model.UnitPreference
import com.example.domain.GeoMath
import com.example.ui.InspectorSheetDetent
import com.example.ui.RoadHudUiState
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.LocalRoadColors
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal fun buildSingleStatusSummary(
  uiState: RoadHudUiState,
  currentRoadLabel: String,
  diagnosticReason: String?,
): String {
  val primary = uiState.matchResult.primary
  val offRoad = uiState.offRoadState
  val selectedOffRoad = offRoad.selectedCandidate
  val matchStr =
    when {
      primary != null ->
        String.format(
          Locale.US,
          "%s · conf %.2f · %.0f m",
          currentRoadLabel,
          primary.confidence,
          primary.lateralOffsetMeters,
        )
      selectedOffRoad != null ->
        String.format(
          Locale.US,
          "OFF-ROAD sel %s (%s) · r=%.0f/%.0fm",
          selectedOffRoad.badgeId,
          displayNameOrRef(selectedOffRoad.candidate.name),
          offRoad.matchRadiusMeters,
          offRoad.searchRadiusMeters,
        )
      offRoad.isOffRoad ->
        String.format(
          Locale.US,
          "OFF-ROAD · r=%.0fm/%.0fm · %d cands",
          offRoad.matchRadiusMeters,
          offRoad.searchRadiusMeters,
          offRoad.candidates.size,
        )
      else -> "unknown · conf 0.00 · -- m"
    }
  return if (diagnosticReason != null) "$matchStr | $diagnosticReason" else matchStr
}

internal fun computeDiagnosticReason(uiState: RoadHudUiState): String? =
  when {
    uiState.mapStyleError != null -> uiState.mapStyleError
    uiState.loadingStallReason != null -> uiState.loadingStallReason
    uiState.networkError != null -> "Overpass request failed: ${uiState.networkError}"
    uiState.isUsingBasicTileData -> "Using z14 tile graph only (Overpass unavailable)"
    uiState.location == null -> "No GPS fix"
    else -> null
  }

internal fun formatCacheStatsText(uiState: RoadHudUiState): String {
  val ageStr = formatAgeShort(uiState.oldestCacheAgeMs)
  val diskMb = uiState.diskTileBytes / (1024.0 * 1024.0)
  return String.format(
    Locale.US,
    "Cache: %d cells · %d tiles (mem=%d h=%d/m=%d ev=%d disk=%d/%.1fMB) · oldest %s",
    uiState.cachedCellCount,
    uiState.cachedTileCount,
    uiState.memoryTileCount,
    uiState.memoryHits,
    uiState.memoryMisses,
    uiState.memoryEvictions,
    uiState.diskTileCount,
    diskMb,
    ageStr,
  )
}

internal fun formatAgeShort(ageMs: Long?): String {
  if (ageMs == null) return "none"
  val totalSec = (ageMs / 1000L).coerceAtLeast(0L)
  return when {
    totalSec < 60L -> "${totalSec}s"
    totalSec < 3600L -> "${totalSec / 60L}m"
    totalSec < 86_400L -> "${totalSec / 3600L}h"
    else -> "${totalSec / 86_400L}d"
  }
}

internal fun extractHost(url: String): String =
  runCatching { URI(url).host ?: url }.getOrDefault(url)

internal fun displayNameOrRef(name: BilingualName, fallback: String = "unknown"): String {
  val prim = name.primaryText?.takeIf { it.isNotBlank() }
  val en = name.english?.takeIf { it.isNotBlank() }
  val ar = name.arabic?.takeIf { it.isNotBlank() }
  val ref = name.ref?.takeIf { it.isNotBlank() }
  return prim ?: en ?: ar ?: ref ?: fallback
}

internal fun shortFeatureTypeName(type: FeatureType): String =
  when (type) {
    FeatureType.FOUR_WAY -> "4-Way"
    FeatureType.MULTI_WAY -> "5-Way+"
    FeatureType.T_JUNCTION -> "T-Junction"
    FeatureType.Y_JUNCTION -> "Y-Junction"
    FeatureType.ROUNDABOUT -> "Roundabout"
    FeatureType.MINI_ROUNDABOUT -> "Mini Roundabout"
    FeatureType.FORK -> "Fork"
    FeatureType.MERGE -> "Merge"
    FeatureType.ENTRY -> "Entry"
    FeatureType.SLOW_ENTRY -> "Slow-lane entry"
    FeatureType.ON_RAMP -> "On-Ramp"
    FeatureType.OFF_RAMP -> "Off-Ramp"
    FeatureType.BRIDGE -> "Bridge"
    FeatureType.TUNNEL -> "Tunnel"
    FeatureType.OVERPASS_ABOVE -> "Overpass Above"
    FeatureType.UNDERPASS_BELOW -> "Underpass Below"
    FeatureType.U_TURN -> "U-Turn"
    FeatureType.DEAD_END -> "Dead End"
    FeatureType.CUL_DE_SAC -> "Cul-de-Sac"
    FeatureType.SERVICE_ROAD -> "Service Rd"
    FeatureType.SHARP_CURVE -> "Sharp Curve"
    FeatureType.HAIRPIN -> "Hairpin"
    FeatureType.WINDING_ROAD -> "Winding Rd"
    FeatureType.FOOTPATH -> "Footpath"
    FeatureType.CROSSWALK -> "Crosswalk"
    FeatureType.FOOTBRIDGE -> "Footbridge"
    FeatureType.TOLL_PLAZA -> "Toll Plaza"
    FeatureType.CHECKPOINT -> "Checkpoint"
    FeatureType.BARRIER -> "Barrier"
    FeatureType.ROAD_WORKS -> "Road Works"
    FeatureType.STAGGERED_JUNCTION -> "Staggered"
    FeatureType.DIVIDED_ROAD -> "Divided Road"
    FeatureType.MEDIAN_OPENING -> "Median Opening"
    FeatureType.FRONTAGE_ROAD -> "Frontage Road"
    FeatureType.INTERCHANGE -> "Interchange"
    FeatureType.CLOVERLEAF -> "Cloverleaf"
    FeatureType.DIAMOND -> "Diamond"
    FeatureType.TRUMPET -> "Trumpet"
    FeatureType.DIRECTIONAL -> "Directional IC"
    FeatureType.SPEED_BUMP -> "Speed bump"
  }

internal fun shortDirName(dir: RelativeDirection): String =
  when (dir) {
    RelativeDirection.LEFT -> "Left"
    RelativeDirection.RIGHT -> "Right"
    RelativeDirection.AHEAD -> "Ahead"
  }

internal fun shortStatusWord(status: BranchStatus): String =
  when (status) {
    BranchStatus.OPEN -> "Open"
    BranchStatus.BLOCKED -> "Blocked"
    BranchStatus.UNVERIFIED -> "Unverified"
  }

internal fun expectsMultipleBranches(type: FeatureType): Boolean =
  when (type) {
    FeatureType.FOUR_WAY,
    FeatureType.MULTI_WAY,
    FeatureType.T_JUNCTION,
    FeatureType.Y_JUNCTION,
    FeatureType.ROUNDABOUT,
    FeatureType.FORK,
    FeatureType.MERGE,
    FeatureType.ENTRY,
    FeatureType.SLOW_ENTRY,
    FeatureType.STAGGERED_JUNCTION,
    FeatureType.INTERCHANGE,
    FeatureType.CLOVERLEAF,
    FeatureType.DIAMOND,
    FeatureType.TRUMPET,
    FeatureType.DIRECTIONAL -> true
    else -> false
  }

internal fun buildInspectorPlainText(uiState: RoadHudUiState): String {
  val lines = mutableListOf<String>()
  val loc = uiState.location

  // [POSITION]
  lines += "[POSITION]"
  lines +=
    if (loc != null) {
      String.format(
        Locale.US,
        "%.5f, %.5f | hdg=%.0f° | acc=%s",
        loc.point.lat,
        loc.point.lon,
        loc.headingDeg,
        loc.accuracyMeters?.let { "${it.roundToInt()}m" } ?: "--",
      )
    } else {
      "unknown"
    }

  // [MODE]
  lines += "[MODE]"
  val locMode = if (uiState.isMockModeActive) "MOCK" else "LIVE"
  val jitterState = if (uiState.mockJitterEnabled) "on" else "off"
  val simState = if (uiState.isSimulatingDrive) "sim" else "idle"
  lines +=
    String.format(
      Locale.US,
      "%s | %s(%s) | mockSpd=%dkm/h | mockAcc=%dm | jitter=%s | look=%dm | pins=%d",
      uiState.travelMode.name,
      locMode,
      simState,
      uiState.mockSpeedKmh.roundToInt(),
      uiState.mockAccuracyMeters.roundToInt(),
      jitterState,
      uiState.lookaheadMeters.toInt(),
      uiState.savedPins.size,
    )

  // [ROAD]
  lines += "[ROAD]"
  val p = uiState.matchResult.primary
  if (p != null) {
    lines +=
      String.format(
        Locale.US,
        "%s | conf=%.2f | off=%.1fm | way=%d",
        displayNameOrRef(p.name).take(48),
        p.confidence,
        p.lateralOffsetMeters,
        p.way.id,
      )
  } else if (uiState.offRoadState.isOffRoad) {
    val off = uiState.offRoadState
    lines += "OFF-ROAD r=${off.matchRadiusMeters.toInt()}/${off.searchRadiusMeters.toInt()}m cands=${off.candidates.size}"
    off.selectedCandidate?.let {
      lines += "SEL ${it.badgeId} way=${it.candidate.way.id} fwd=${off.chosenForwardAlongWay}"
    }
  } else {
    lines += "unknown"
  }
  if (uiState.isDividedRoad) {
    lines += "Divided road sep=${uiState.dividedRoadSeparationMeters?.roundToInt() ?: 0}m rule=${uiState.dividedRoadRuleId}"
  }
  val mDiag = uiState.matchResult.diagnostics
  mDiag.hysteresisNote?.let { lines += "hysteresis=${it.take(84)}" }
  mDiag.topCandidates.take(3).forEachIndexed { idx, cand ->
    lines += "cand#${idx + 1}: ${cand.toReportLine().take(96)}"
  }

  // [ANALYSIS_HEALTH]
  val ah = uiState.analysisHealth
  lines += "[ANALYSIS_HEALTH]"
  val ahDup = if (ah.duplicateMatchedIds.isEmpty()) "none" else ah.duplicateMatchedIds.take(3).joinToString(",")
  val ahAlias = ah.resolvedFromAliasWayId?.let { " alias=$it" } ?: ""
  val ahFb = ah.fallbackNearestWayId?.let { " fb=$it" } ?: ""
  lines += "way=${ah.matchedWayId ?: "none"}(${ah.matchedWaySource}) inGraph=${ah.matchedWayInGraph}$ahAlias$ahFb dup=$ahDup"
  lines += String.format(
    Locale.US,
    "traced=%d(%.0fm) chunks=%d c1=%dms reason=%s band=%s(%s)",
    ah.tracedSegmentsCount,
    ah.tracedMeters,
    ah.chunkCountPublished,
    ah.chunk1Ms,
    ah.emptyCorridorReason.name,
    ah.bandScanStatus,
    ah.bandScanReason ?: "-",
  )
  val ahSteps = if (ah.stepTimingsMs.isEmpty()) "none" else ah.stepTimingsMs.entries.joinToString(" ") { "${it.key}=${it.value}ms" }
  lines += "steps: $ahSteps budgetHit=${ah.budgetHitStep ?: "none"} noCorridorSeq=${ah.consecutiveNoCorridor} kept=${ah.trackerKept} add=${ah.trackerAdded} drop=${ah.trackerDropped}(${ah.trackerDropReason})"
  lines += fixPass4HealthLines(uiState)
  uiState.unnamedLabelAudits.take(3).forEach { audit ->
    lines += "lbl25m: ${audit.toReportLine().take(108)}"
  }

  // [SOURCES]
  lines += "[SOURCES]"
  lines += "name=${uiState.roadNameSource} tileClass=${uiState.tileFallbackRoad?.roadClass ?: "none"} stale10s=${uiState.isDataStaleOver10s} quality=${if (uiState.isEffectiveLowQuality) "low" else "high"}"
  lines += formatCacheStatsText(uiState)
  if (uiState.pipelineDiagnostics.rollingWindowSummary.isNotBlank() && lines.size < 24) {
    lines += "window: ${uiState.pipelineDiagnostics.rollingWindowSummary}"
  }
  if (uiState.pipelineDiagnostics.horizonStatsSummary.isNotBlank()) {
    lines += "horizon: ${uiState.pipelineDiagnostics.horizonStatsSummary}"
  }
  if (uiState.pipelineDiagnostics.trackerStatsSummary.isNotBlank()) {
    lines += "tracker: ${uiState.pipelineDiagnostics.trackerStatsSummary}"
  }
  uiState.lastExitSummary?.let { exitSummary ->
    lines += "lastExit: ${exitSummary.replace('\n', ' ').take(100)}"
  }
  val pStats = uiState.pipelineDiagnostics.planarizeStats
  lines +=
    String.format(
      Locale.US,
      "planarize: merges=%d splits=%d layerRej=%d unsnap30m=%d | watchdog=%d max=%dms wait=%.2fms hold=%.2fms",
      pStats.vertexMerges,
      pStats.segmentSplits,
      pStats.rejectedLayerMismatches,
      pStats.unsnappedCorridorEndpoints,
      uiState.pipelineDiagnostics.watchdogBlockedCount,
      uiState.pipelineDiagnostics.watchdogMaxBlockMs,
      uiState.pipelineDiagnostics.repoLockMaxWaitMs,
      uiState.pipelineDiagnostics.repoLockMaxHoldMs,
    )
  val bCounts = uiState.bandCounts
  lines +=
    String.format(
      Locale.US,
      "band80m: direct=%d viaSlow=%d median=%d over=%d noLink=%d diag=%d",
      bCounts.direct,
      bCounts.viaSlowRoad,
      bCounts.acrossMedian,
      bCounts.overpass,
      bCounts.notConnected,
      uiState.bandDiagnostics.size,
    )
  uiState.bandDiagnostics.forEach { bd ->
    lines +=
      String.format(
        Locale.US,
        "  [%s] w=%d %s (%s) @%.0fm lat=%.0fm ang=%.0f°: %s",
        if (bd.included) "IN" else "EX",
        bd.wayId,
        bd.name.take(28),
        bd.highway,
        bd.alongDistMeters,
        bd.lateralMeters,
        bd.angleDeg,
        bd.reason,
      )
  }
  computeDiagnosticReason(uiState)?.let { reason ->
    lines += "status=${reason.take(96)}"
  }

  // [PIPELINE]
  lines += "[PIPELINE]"
  val stages = uiState.pipelineDiagnostics.stages
  if (stages.isEmpty()) {
    lines += "pending"
  } else {
    stages.forEach { st -> lines += st.toReportLine().take(120) }
  }

  // [OVERRIDES]
  lines += "[OVERRIDES]"
  lines +=
    "poorGps=${uiState.debugPoorGps} offline=${uiState.debugOffline} uncertain=${uiState.debugUncertain} " +
      "blkOvp=${uiState.debugBlockOverpass} blkTile=${uiState.debugBlockTiles} slow=${uiState.debugSlowNetwork} err=${uiState.debugForceOverpassError ?: "off"}"

  // [LAST_5_POS_SOURCES]
  lines += "[LAST_5_POS_SOURCES]"
  val posSources = uiState.recentPositionSources.take(5)
  lines += if (posSources.isEmpty()) "none" else posSources.joinToString(" | ")
  if (uiState.ignoredLiveJumps.isNotEmpty()) {
    lines += "ignoredLiveJumps=${uiState.ignoredLiveJumps.size}: ${uiState.ignoredLiveJumps.first().take(72)}"
  }

  // [LAST_3_REQUESTS]
  lines += "[LAST_3_REQUESTS]"
  val logs = uiState.recentOverpassLogs.take(3)
  if (logs.isEmpty()) {
    lines += "none"
  } else {
    logs.forEachIndexed { idx, log ->
      val netTiming =
        listOfNotNull(
          log.dnsMs?.let { "dns=${it}" },
          log.connectMs?.let { "tcp=${it}" },
          log.tlsMs?.let { "tls=${it}" },
          log.firstByteMs?.let { "ttfb=${it}" },
        ).joinToString(",")
      val tPart = if (netTiming.isNotEmpty()) " [$netTiming]" else ""
      lines +=
        String.format(
          Locale.US,
          "#%d [%s] %s %s status=%s %.1fKB %dms f=%d c=%d%s",
          idx + 1,
          log.source,
          extractHost(log.endpoint),
          log.method,
          log.status,
          log.responseSizeKb,
          log.durationMs,
          log.cellsFetched,
          log.cellsCached,
          tPart,
        )
      if (!log.succeeded && log.failures.isNotEmpty() && lines.size < 44) {
        lines += "ERR: ${log.failures.joinToString("; ").take(84)}"
      }
      if (!log.responseSnippet.isNullOrBlank() && lines.size < 46) {
        lines += "BODY: ${log.responseSnippet.replace('\n', ' ').take(96)}"
      }
      if (idx == 0 && log.queryText.isNotBlank() && lines.size < 48) {
        lines += "QUERY: ${log.queryText.replace('\n', ' ').take(100)}"
      }
    }
  }

  // [FEATURES] — fill remaining budget up to max 60 lines
  val remainingBudget = (60 - lines.size).coerceAtLeast(0)
  if (remainingBudget >= 2) {
    lines += "[FEATURES]"
    val top = uiState.features.take(5)
    if (top.isEmpty()) {
      lines += "none"
    } else {
      for (f in top) {
        if (lines.size >= 60) break
        val fName = displayNameOrRef(BilingualName.fromOsmTags(f.osmTags)).take(28)
        val srcTag = f.source.name.lowercase(Locale.US)
        val ruleStr = if (f.ruleId.isNotBlank()) String.format(Locale.US, " rule=%s(%.2f)", f.ruleId, f.confidence) else ""
        lines += "${f.index}. ${shortFeatureTypeName(f.effectiveDisplayType())} ${f.distanceMeters.toInt()}m ($fName) [$srcTag]$ruleStr"
        for (b in f.branches.take(2)) {
          if (lines.size >= 60) break
          lines += "  ${b.badgeId} ${shortDirName(b.relativeDirection)} ${b.distanceMeters.toInt()}m ${displayNameOrRef(b.name, "unnamed").take(24)} [${shortStatusWord(b.status)}]"
        }
      }
    }
  }

  return lines.take(60).joinToString("\n")
}
