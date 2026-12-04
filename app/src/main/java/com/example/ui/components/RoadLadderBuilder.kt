package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import com.example.domain.ordinalFor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.ui.theme.RoadSemanticColors
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.NameOrder
import com.example.data.model.PassByRelation
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature
import com.example.data.model.UnitSystem
import com.example.domain.GeoMath
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.theme.LocalRoadColors
import com.example.ui.theme.NotoArabicFontFamily
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RobotoFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt

object RoadLadderBuilder {
  fun buildRows(
    features: List<RoadFeature>,
    timelineEntries: List<AheadTimelineEntry>,
    selectedFeatureIndex: Int,
    ladderOrder: LadderOrder,
    horizonStoppedAtUnloadedBorder: Boolean = false,
  ): List<RoadLadderRow> {
    val rows = ArrayList<RoadLadderRow>(features.size + timelineEntries.size + 1)
    val coveredWayIds = HashSet<Long>()
    // Track FRONTAGE_ROAD rows so isSlowRoadStretch entries merge once per stretch instead of duplicating
    val frontageRowIndices = ArrayList<Triple<Double, RelativeDirection?, Int>>()

    for (feat in features) {
      val displayType = feat.effectiveDisplayType()
      val lefts = ArrayList<RoadLadderBranch>()
      val rights = ArrayList<RoadLadderBranch>()
      var ahead: RoadLadderBranch? = null

      for (br in feat.branches) {
        if (br.isMainContinuation) continue
        coveredWayIds += br.wayId
        val hwLower = br.osmTags.highway?.lowercase()
        val isRamp =
          hwLower?.endsWith("_link") == true ||
            displayType == FeatureType.OFF_RAMP ||
            displayType == FeatureType.ON_RAMP
        val item =
          RoadLadderBranch(
            name = br.name,
            isUnnamed = !br.name.hasAny,
            isExitRamp = isRamp,
            leadsTo = br.leadsTo,
            status = br.status,
            highway = br.osmTags.highway,
            passByRelation = if (br.isAcrossMedian) PassByRelation.ACROSS_MEDIAN else null,
            blockedReason = blockedReasonOf(br.isAcrossMedian, br.osmTags.access),
          )
        when (br.relativeDirection) {
          RelativeDirection.LEFT -> lefts += item
          RelativeDirection.RIGHT -> rights += item
          RelativeDirection.AHEAD -> if (ahead == null) ahead = item else rights += item
        }
      }

      val centerName =
        feat.continuesAsName?.takeIf { it.hasAny }
          ?: feat.forkMainName?.takeIf { it.hasAny }
          ?: ahead?.name?.takeIf { it.hasAny }
          ?: BilingualName.fromOsmTags(feat.osmTags).takeIf { it.hasAny }

      val isFrontage = displayType == FeatureType.FRONTAGE_ROAD
      val rowIdx = rows.size
      val isSpan = displayType == FeatureType.BRIDGE || displayType == FeatureType.TUNNEL
      val spanEnd = if (isSpan) feat.rangeEndDistanceMeters?.takeIf { it > feat.distanceMeters } else null
      val farthestKnown = maxOf(features.maxOfOrNull { it.distanceMeters } ?: 0.0, timelineEntries.maxOfOrNull { it.distanceMeters } ?: 0.0)
      val exitInSpan =
        spanEnd != null &&
          (
            features.any { o -> o !== feat && o.distanceMeters > feat.distanceMeters && o.distanceMeters < spanEnd && o.branches.any { !it.isMainContinuation } } ||
              timelineEntries.any { e ->
                e.isPassByStreet && e.passByRelation == PassByRelation.DIRECT && e.distanceMeters > feat.distanceMeters && e.distanceMeters < spanEnd
              }
          )
      if (isFrontage) {
        frontageRowIndices += Triple(feat.distanceMeters, feat.frontageSide, rowIdx)
      }

      rows +=
        RoadLadderRow(
          id = "feat_${feat.index}_${feat.anchorNodeId ?: feat.distanceMeters.toInt()}",
          distanceMeters = feat.distanceMeters,
          featureIndex = feat.index,
          featureType = displayType,
          leftBranches = lefts,
          rightBranches = rights,
          aheadBranch = ahead,
          centerName = centerName,
          isPassByStreet = false,
          isSelected = feat.index == selectedFeatureIndex,
          continuesAsName = feat.continuesAsName,
          forkMainName = feat.forkMainName,
          isSlowRoadStretch = isFrontage,
          slowRoadEndDistMeters = feat.rangeEndDistanceMeters,
          spanEndMeters = spanEnd,
          noExitInSpan = spanEnd != null && !exitInSpan,
          spanBeyondLoaded = spanEnd != null && horizonStoppedAtUnloadedBorder && spanEnd > farthestKnown,
          curveAngleDeg = feat.curveAngleDeg?.takeIf { displayType == FeatureType.SHARP_CURVE || displayType == FeatureType.HAIRPIN },
        )
    }

    for (entry in timelineEntries) {
      val wantsRow = entry.isPassByStreet || entry.isSlowRoadStretch || entry.continuesAsName != null
      if (!wantsRow) continue

      if (entry.isSlowRoadStretch) {
        val matchingFrontage =
          frontageRowIndices.firstOrNull { (dist, side, _) ->
            abs(dist - entry.distanceMeters) <= 60.0 &&
              (side == null || entry.passBySide == null || side == entry.passBySide)
          }
        if (matchingFrontage != null) {
          val idx = matchingFrontage.third
          val existing = rows[idx]
          rows[idx] =
            existing.copy(
              isSlowRoadStretch = true,
              slowRoadEndDistMeters = entry.slowRoadEndDistMeters ?: existing.slowRoadEndDistMeters,
            )
          continue
        }
      }

      if (entry.continuesAsName != null && !entry.isPassByStreet && !entry.isSlowRoadStretch) {
        if (rows.any { abs(it.distanceMeters - entry.distanceMeters) <= 25.0 && it.continuesAsName != null }) {
          continue
        }
        rows +=
          RoadLadderRow(
            id = "cont_${entry.primaryWayId ?: entry.distanceMeters.toInt()}_${entry.distanceMeters.toInt()}",
            distanceMeters = entry.distanceMeters,
            featureIndex = entry.featureIndex,
            featureType = entry.type,
            leftBranches = emptyList(),
            rightBranches = emptyList(),
            aheadBranch = null,
            centerName = entry.continuesAsName,
            isPassByStreet = false,
            isSelected = entry.featureIndex != null && entry.featureIndex == selectedFeatureIndex,
            continuesAsName = entry.continuesAsName,
          )
        continue
      }

      if (!entry.isSlowRoadStretch &&
        entry.primaryWayId != null &&
        entry.primaryWayId in coveredWayIds &&
        rows.any { abs(it.distanceMeters - entry.distanceMeters) <= 25.0 && !it.isSlowRoadStretch }
      ) {
        continue
      }

      val item =
        RoadLadderBranch(
          name = entry.title,
          isUnnamed = !entry.title.hasAny,
          isExitRamp = false,
          leadsTo = entry.branchSummary,
          status =
            when (entry.passByRelation) {
              PassByRelation.NOT_CONNECTED, PassByRelation.GRADE_SEPARATED -> BranchStatus.UNVERIFIED
              else -> BranchStatus.OPEN
            },
          highway = null,
          passByRelation = entry.passByRelation,
        )
      val lefts = if (entry.passBySide == RelativeDirection.LEFT) listOf(item) else emptyList()
      val rights = if (entry.passBySide == RelativeDirection.RIGHT) listOf(item) else emptyList()
      val ahead = if (entry.passBySide == RelativeDirection.AHEAD) item else null

      rows +=
        RoadLadderRow(
          id =
            if (entry.isSlowRoadStretch) {
              "slow_${entry.primaryWayId ?: entry.distanceMeters.toInt()}_${entry.passBySide?.name ?: "NONE"}_${entry.distanceMeters.toInt()}"
            } else {
              "passby_${entry.primaryWayId ?: entry.distanceMeters.toInt()}_${entry.passBySide?.name ?: "NONE"}"
            },
          distanceMeters = entry.distanceMeters,
          featureIndex = entry.featureIndex,
          featureType = if (entry.isSlowRoadStretch) FeatureType.FRONTAGE_ROAD else entry.type,
          leftBranches = lefts,
          rightBranches = rights,
          aheadBranch = ahead,
          centerName = entry.title.takeIf { it.hasAny },
          isPassByStreet = entry.isPassByStreet,
          isSelected = entry.featureIndex != null && entry.featureIndex == selectedFeatureIndex,
          continuesAsName = entry.continuesAsName,
          forkMainName = entry.forkMainName,
          isSlowRoadStretch = entry.isSlowRoadStretch,
          slowRoadEndDistMeters = entry.slowRoadEndDistMeters,
        )
    }

    val sortedAsc =
      rows.sortedWith(
        compareBy<RoadLadderRow> { it.distanceMeters }
          .thenBy { it.featureIndex ?: Int.MAX_VALUE }
          .thenBy { it.id },
      )
    val withLoading =
      if (horizonStoppedAtUnloadedBorder) {
        val farDist = (sortedAsc.lastOrNull()?.distanceMeters ?: 0.0) + 1.0
        sortedAsc +
          RoadLadderRow(
            id = "loading_continues",
            distanceMeters = farDist,
            featureIndex = null,
            featureType = FeatureType.FORK,
            leftBranches = emptyList(),
            rightBranches = emptyList(),
            aheadBranch = null,
            centerName = null,
            isPassByStreet = false,
            isLoadingContinues = true,
          )
      } else {
        sortedAsc
      }

    return when (ladderOrder) {
      LadderOrder.NEAREST_AT_BOTTOM -> withLoading.asReversed()
      LadderOrder.NEAREST_AT_TOP -> withLoading
    }
  }

  fun countLeftRight(rows: List<RoadLadderRow>): Pair<Int, Int> {
    var leftCount = 0
    var rightCount = 0
    for (r in rows) {
      if (r.isLoadingContinues || r.passedMetersAgo != null) continue
      leftCount += r.leftBranches.size
      rightCount += r.rightBranches.size
    }
    return leftCount to rightCount
  }

  /** Rows closer than this (and not the matched road itself) become small side marks only. */
  const val SIDE_MARK_MAX_METERS = 8.0
  /** A slow road whose end is this close (or passed) is done: no "ends in 0 m" row. */
  const val SLOW_STRETCH_DONE_M = 5.0

  /**
   * Display ladder (Fix Pass 4 / F):
   * - row distance = true signed along-road distance; rows < 0 (passed) are dropped, never clamped to 0
   * - rows in [0, 8 m) that are not the matched road go to [LadderBuildResult.sideMarks], never first row
   * - a slow-road stretch alongside (start behind, end ahead) = ONE row per side, positioned by END distance
   * - sorted ascending; first row = nearest upcoming street
   */
  fun buildLadder(
    features: List<RoadFeature>,
    timelineEntries: List<AheadTimelineEntry>,
    selectedFeatureIndex: Int,
    ladderOrder: LadderOrder,
    horizonStoppedAtUnloadedBorder: Boolean = false,
    passedStreets: List<RoadLadderRow> = emptyList(),
  ): LadderBuildResult {
    val raw =
      buildRows(
        features = features,
        timelineEntries = timelineEntries,
        selectedFeatureIndex = selectedFeatureIndex,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
        horizonStoppedAtUnloadedBorder = horizonStoppedAtUnloadedBorder,
      )
    val kept = ArrayList<RoadLadderRow>(raw.size)
    val sideMarks = ArrayList<RoadLadderRow>()
    var droppedPassed = 0
    var loadingRow: RoadLadderRow? = null
    // side -> slow stretch row already kept (one row per side)
    val slowBySide = HashMap<String, Int>()

    for (row in raw) {
      if (row.isLoadingContinues) {
        loadingRow = row
        continue
      }
      var r = row
      val end = r.slowRoadEndDistMeters
      if (r.isSlowRoadStretch && end != null && end > r.distanceMeters && r.distanceMeters < SIDE_MARK_MAX_METERS) {
        // Alongside the user: position by END distance.
        if (end < 0.0) {
          droppedPassed++
          continue
        }
        r = r.copy(distanceMeters = end)
      }
      if (r.distanceMeters < 0.0) {
        droppedPassed++
        continue
      }
      if (r.isSlowRoadStretch && r.distanceMeters <= SLOW_STRETCH_DONE_M) {
        // Slow road already reached its end (was stuck as "ends in 0 m").
        droppedPassed++
        continue
      }
      if (r.isSlowRoadStretch) {
        val sideKey =
          when {
            r.leftBranches.isNotEmpty() -> "L"
            r.rightBranches.isNotEmpty() -> "R"
            else -> "C"
          }
        val existingIdx = slowBySide[sideKey]
        if (existingIdx != null) {
          val existing = kept[existingIdx]
          if (r.distanceMeters < existing.distanceMeters) kept[existingIdx] = r
          continue
        }
        slowBySide[sideKey] = kept.size
        kept += r
        continue
      }
      val isMatchedRoad = r.continuesAsName != null && r.leftBranches.isEmpty() && r.rightBranches.isEmpty()
      if (isMatchedRoad && r.distanceMeters < SIDE_MARK_MAX_METERS) {
        // "Continues as X" at 0 m: you are already on X. The road you are on is never a row.
        continue
      }
      if (r.distanceMeters < SIDE_MARK_MAX_METERS && !isMatchedRoad) {
        sideMarks += r
        continue
      }
      kept += r
    }

    val sortedAsc =
      dropContinuationDuplicates(kept).sortedWith(
        compareBy<RoadLadderRow> { it.distanceMeters }
          .thenBy { it.featureIndex ?: Int.MAX_VALUE }
          .thenBy { it.id },
      )
    val nearestId = sortedAsc.firstOrNull()?.id
    val withSelection = sortedAsc.map { it.copy(isSelected = it.id == nearestId, slowLaneEntryMeters = slowLaneEntryMeters(it, sortedAsc)) }
    val withLoading = if (loadingRow != null) withSelection + loadingRow else withSelection
    val ordered =
      when (ladderOrder) {
        LadderOrder.NEAREST_AT_BOTTOM -> withLoading.asReversed()
        LadderOrder.NEAREST_AT_TOP -> withLoading
      }
    // Passed streets sit behind the nearest row: before it (nearest at top) or after it (nearest at bottom).
    val passedAsc = passedStreets.filter { it.passedMetersAgo != null }.sortedBy { it.distanceMeters }
    val withPassed =
      when (ladderOrder) {
        LadderOrder.NEAREST_AT_TOP -> passedAsc + ordered
        LadderOrder.NEAREST_AT_BOTTOM -> ordered + passedAsc.asReversed()
      }
    return LadderBuildResult(
      rows = withPassed,
      sideMarks = sideMarks,
      droppedPassed = droppedPassed,
    )
  }

  /** A "continues as X" row this close to a side-street row named X is the same street twice. */
  const val CONTINUATION_DUP_METERS = 60.0

  private fun ladderNameKey(name: BilingualName?): String? =
    (name?.english ?: name?.arabic ?: name?.ref)?.lowercase()?.trim()?.takeIf { it.isNotEmpty() }

  /**
   * One street, one row: when a side-street row (L/R) and a "continues as" row name the same
   * street within [CONTINUATION_DUP_METERS], keep the side row (it says which side and if you can enter).
   */
  internal fun dropContinuationDuplicates(rows: List<RoadLadderRow>): List<RoadLadderRow> {
    val sideRows = rows.filter { it.leftBranches.isNotEmpty() || it.rightBranches.isNotEmpty() }
    if (sideRows.isEmpty()) return rows
    return rows.filterNot { r ->
      val isContinuation = r.continuesAsName != null && r.leftBranches.isEmpty() && r.rightBranches.isEmpty()
      if (!isContinuation) return@filterNot false
      val key = ladderNameKey(r.continuesAsName) ?: return@filterNot false
      sideRows.any { s ->
        abs(s.distanceMeters - r.distanceMeters) <= CONTINUATION_DUP_METERS &&
          (s.leftBranches + s.rightBranches).any { ladderNameKey(it.name) == key }
      }
    }
  }

  fun healthLine(result: LadderBuildResult): String {
    val first = result.rows.filterNot { it.isLoadingContinues || it.passedMetersAgo != null }.minByOrNull { it.distanceMeters }
    val firstName =
      first?.let { r ->
        (r.centerName ?: r.leftBranches.firstOrNull()?.name ?: r.rightBranches.firstOrNull()?.name)?.primaryText
      } ?: "-"
    val firstDist = first?.distanceMeters?.let { "${it.toInt()}" } ?: "-"
    val rowCount = result.rows.count { !it.isLoadingContinues && it.passedMetersAgo == null }
    return "Ladder: first=$firstName @$firstDist, rows=$rowCount, dropped(passed)=${result.droppedPassed}, sideMarks=${result.sideMarks.size}"
  }
}
