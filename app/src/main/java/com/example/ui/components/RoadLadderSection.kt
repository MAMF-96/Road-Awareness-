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


@Composable
fun RoadLadderSection(
  features: List<RoadFeature>,
  timelineEntries: List<AheadTimelineEntry>,
  selectedFeatureIndex: Int,
  ladderOrder: LadderOrder,
  unitSystem: UnitSystem,
  horizonStoppedAtUnloadedBorder: Boolean,
  compactMode: Boolean,
  onSelectFeature: (Int) -> Unit,
  onExpandRequest: () -> Unit,
  modifier: Modifier = Modifier,
  textSize: LadderTextSize = LadderTextSize.LARGE,
  nameOrder: NameOrder = LocalNameOrder.current,
  isDividedRoad: Boolean = false,
  isLandscape: Boolean = false,
  windowWidthDp: Int = 400,
  onOpenWholeRoad: () -> Unit = onExpandRequest,
  isUpdatingState: Boolean = false,
  showLoadingSkeleton: Boolean = false,
  visibleRowCount: Int = 2,
  limitToVisibleRows: Boolean = true,
  /** Tablet / car head unit: larger row names (sp); null = default 16/17. */
  nameSpOverride: Float? = null,
  /** Whole roundabout, resolved once; shown as one stable block above the rows. */
  roundabout: com.example.domain.RoundaboutOverview? = null,
  roundaboutPassedExits: Int = 0,
) {
  if (showLoadingSkeleton) {
    Box(modifier = modifier.fillMaxWidth().testTag("road_ladder_section")) {
      PanelRowsSkeleton(count = 4)
    }
    return
  }

  val ladder =
    remember(features, timelineEntries, selectedFeatureIndex, ladderOrder, horizonStoppedAtUnloadedBorder) {
      RoadLadderBuilder.buildLadder(
        features = features,
        timelineEntries = timelineEntries,
        selectedFeatureIndex = selectedFeatureIndex,
        ladderOrder = ladderOrder,
        horizonStoppedAtUnloadedBorder = horizonStoppedAtUnloadedBorder,
      )
    }
  val allRows = ladder.rows

  if (allRows.isEmpty()) return

  val nearestRowId = remember(allRows) {
    allRows.filterNot { it.isLoadingContinues }.minByOrNull { it.distanceMeters }?.id
  }
  val listState = rememberLazyListState()
  val anchorIndex = if (ladderOrder == LadderOrder.NEAREST_AT_BOTTOM) allRows.lastIndex else 0

  // Anchor to the nearest row on every update unless the user is scrolling; auto-reset after 5 s idle.
  var lastUserScrollAtMs by remember { mutableLongStateOf(0L) }
  val userScrolling = listState.isScrollInProgress
  LaunchedEffect(userScrolling) {
    if (userScrolling) lastUserScrollAtMs = System.currentTimeMillis()
  }
  LaunchedEffect(nearestRowId, allRows.size, ladderOrder) {
    val idleMs = System.currentTimeMillis() - lastUserScrollAtMs
    if (!listState.isScrollInProgress && (lastUserScrollAtMs == 0L || idleMs >= 5_000L)) {
      listState.scrollToItem(anchorIndex)
    }
  }
  LaunchedEffect(lastUserScrollAtMs) {
    if (lastUserScrollAtMs != 0L) {
      kotlinx.coroutines.delay(5_000L)
      if (!listState.isScrollInProgress) {
        listState.animateScrollToItem(anchorIndex)
        lastUserScrollAtMs = 0L
      }
    }
  }

  val nameSp = nameSpOverride ?: if (isLandscape || windowWidthDp >= 800) 17f else 16f
  val rowSpacing = 0.dp
  val visibleCount = visibleRowCount.coerceAtLeast(1)

  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = if (compactMode) 0.dp else 6.dp).testTag("road_ladder_section"),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    if (isDividedRoad && !compactMode) {
      LadderDividedRoadBanner(
        modifier = Modifier.align(Alignment.CenterHorizontally),
      )
    }

    if (isUpdatingState) {
      LadderUpdatingBanner(
        modifier = Modifier.align(Alignment.CenterHorizontally),
      )
    }

    if (roundabout != null && roundabout.exits.isNotEmpty()) {
      RoundaboutExitsBlock(roundabout, roundaboutPassedExits, nameOrder, nameSp)
    }

    if (ladderOrder == LadderOrder.NEAREST_AT_TOP) {
      LadderYouHereThinLine(
        pointingDown = false,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    val listHeightMod =
      if (limitToVisibleRows && compactMode) Modifier.heightIn(max = (COMPACT_ROW_MAX_HEIGHT_DP * visibleCount).dp)
      else Modifier
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxWidth().then(listHeightMod).weight(1f, fill = false).testTag("road_ladder_list"),
      verticalArrangement = Arrangement.spacedBy(rowSpacing),
      reverseLayout = false,
    ) {
      itemsIndexed(allRows, key = { _, row -> row.id }) { rowIndex, row ->
        if (rowIndex > 0) {
          HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.12f))
        }
        CompactLadderRowItem(
          row = row,
          isNearest = row.id == nearestRowId,
          unitSystem = unitSystem,
          nameOrder = nameOrder,
          nameSp = nameSp,
          onClick = {
            row.featureIndex?.let { idx ->
              TouchTelemetry.recordControlHandled("ladder_row_${row.id}")
              onSelectFeature(idx)
            }
          },
        )
      }
    }

    if (ladderOrder == LadderOrder.NEAREST_AT_BOTTOM) {
      LadderYouHereThinLine(
        pointingDown = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

/** Roundabout name + every exit (ordinal + street) in one block; passed exits are dimmed. */
@Composable
internal fun RoundaboutExitsBlock(
  overview: com.example.domain.RoundaboutOverview,
  passedExits: Int,
  nameOrder: NameOrder,
  nameSp: Float,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("roundabout_exits_block")) {
    val title = overview.name?.let { inlineBilingualName(it, nameOrder) }
    Text(
      text = if (title != null) stringResource(R.string.roundabout_named, title) else stringResource(R.string.feature_roundabout),
      fontSize = nameSp.sp,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
    )
    for (e in overview.exits) {
      Text(
        text = stringResource(R.string.roundabout_exit_line, e.ordinal, inlineBilingualName(e.name, nameOrder)),
        fontSize = (nameSp - 2f).sp,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.alpha(if (e.ordinal <= passedExits) 0.45f else 1f),
      )
    }
  }
}

/**
 * Extra hint under a row: bridge / tunnel without exits, sharp curve angle.
 * "No exit" is claimed only for the known span; past the loaded data it says so instead.
 */
@Composable
internal fun ladderRowNote(row: RoadLadderRow, unitSystem: UnitSystem): String? {
  val end = row.spanEndMeters
  val angle = row.curveAngleDeg
  return when {
    end != null && row.noExitInSpan && row.spanBeyondLoaded -> stringResource(R.string.ladder_no_exit_loaded_range)
    end != null && row.noExitInSpan ->
      stringResource(R.string.ladder_no_exit_for, formatRoadDistance(end - row.distanceMeters.coerceAtLeast(0.0), unitSystem))
    angle != null -> stringResource(R.string.ladder_curve_angle, angle.roundToInt())
    row.slowLaneEntryMeters != null -> stringResource(R.string.enter_slow_lane_in, formatRoadDistance(row.slowLaneEntryMeters, unitSystem))
    else -> null
  }
}

@Composable
internal fun blockedReasonText(branch: RoadLadderBranch?): String =
  stringResource(
    when (branch?.blockedReason) {
      BlockedReason.NO_ACCESS -> R.string.blocked_no_access
      BlockedReason.ACROSS_MEDIAN -> R.string.relation_across_median
      else -> R.string.branch_blocked_reason
    },
  )

/** Title for a row without a branch: its own name, else the feature type (Bridge, Sharp curve, ...). */
@Composable
internal fun ladderRowTitle(row: RoadLadderRow, nameOrder: NameOrder): String =
  if (row.centerName?.hasAny == true) inlineBilingualName(row.centerName, nameOrder) else featureTypeTitle(row.featureType)

val LocalSideCounting = androidx.compose.runtime.compositionLocalOf { SideCountingContext() }

/** "R2" / "L1" (localized) for a street on [side], or null when not numbered. */
@Composable
internal fun sideOrdinalLabel(side: RelativeDirection, name: BilingualName?, distanceMeters: Double): String? {
  val n = LocalSideCounting.current.ordinals.ordinalFor(side, name, distanceMeters) ?: return null
  return when (side) {
    RelativeDirection.LEFT -> stringResource(R.string.side_ordinal_left, n)
    RelativeDirection.RIGHT -> stringResource(R.string.side_ordinal_right, n)
    else -> null
  }
}

/** "R2" drawn as a small street-sign plate (light plate, dark letters), then the street name. */
internal fun sidePlated(ordinal: String?, rest: String): androidx.compose.ui.text.AnnotatedString =
  androidx.compose.ui.text.buildAnnotatedString {
    if (ordinal != null) {
      withStyle(
        androidx.compose.ui.text.SpanStyle(
          background = Color(0xFFE8EDF3),
          color = Color(0xFF0B1220),
          fontWeight = FontWeight.SemiBold,
        ),
      ) { append("\u2009$ordinal\u2009") }
      append("  ")
    }
    append(rest)
  }

const val COMPACT_ROW_MAX_HEIGHT_DP = 44
const val WHOLE_ROAD_SHEET_IDLE_MS = 6_000L

/** "EN · AR" on one line (wraps instead of ellipsis). Unnamed -> bilingual fallback. */
fun inlineBilingualName(name: BilingualName?, nameOrder: NameOrder = NameOrder.ENGLISH_FIRST): String {
  if (name == null || !name.hasAny) return UNNAMED_STREET_BILINGUAL
  val (first, second) = resolveDisplayLines(name, nameOrder)
  return listOfNotNull(first, second).joinToString(" · ").ifBlank { UNNAMED_STREET_BILINGUAL }
}

const val UNNAMED_STREET_BILINGUAL = "Unnamed street · شارع بلا اسم"

/** Same names as [inlineBilingualName] but one per line (NEXT card). Unnamed -> two lines too. */
fun stackedBilingualName(name: BilingualName?, nameOrder: NameOrder = NameOrder.ENGLISH_FIRST): String {
  if (name == null || !name.hasAny) return UNNAMED_STREET_BILINGUAL.replace(" · ", "\n")
  val (first, second) = resolveDisplayLines(name, nameOrder)
  return listOfNotNull(first, second).joinToString("\n").ifBlank { UNNAMED_STREET_BILINGUAL.replace(" · ", "\n") }
}

private fun rowPrimaryBranch(row: RoadLadderRow): Pair<RoadLadderBranch?, RelativeDirection> =
  when {
    row.leftBranches.isNotEmpty() -> row.leftBranches.first() to RelativeDirection.LEFT
    row.rightBranches.isNotEmpty() -> row.rightBranches.first() to RelativeDirection.RIGHT
    else -> row.aheadBranch to RelativeDirection.AHEAD
  }

/**
 * One compact line: [distance] [turn icon] [EN · AR] [small trailing tag]. Height ~<= 44dp, no card.
 * A junction with several streets lists each one on its own sub-line (never "+N").
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactLadderRowItem(
  row: RoadLadderRow,
  isNearest: Boolean,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
  nameSp: Float,
  onClick: () -> Unit,
) {
  val roadColors = LocalRoadColors.current
  if (row.isLoadingContinues) {
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 6.dp).testTag("ladder_loading_row"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(Icons.Default.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
      Text(
        text = stringResource(R.string.ladder_continues_loading),
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    return
  }

  val accent = MaterialTheme.colorScheme.primary
  val counting = LocalSideCounting.current
  val (branch, dir) = rowPrimaryBranch(row)
  val anchorLabel = if (branch != null) inlineBilingualName(branch.name, nameOrder) else ladderRowTitle(row, nameOrder)
  val textColor = Color.White
  val distColor = if (isNearest) accent else Color.White
  // Every street of the junction is listed (left, ahead, right) -- never "+N", never ellipsis.
  val subLines: List<Triple<ImageVector, androidx.compose.ui.text.AnnotatedString, String?>> =
    if (row.isSlowRoadStretch) {
      val sideLabel =
        if (dir == RelativeDirection.LEFT) stringResource(R.string.ladder_slow_road_left)
        else stringResource(R.string.ladder_slow_road_right)
      listOf(
        Triple(
          Icons.AutoMirrored.Filled.MergeType,
          androidx.compose.ui.text.AnnotatedString(stringResource(R.string.ladder_slow_road_ends_in, sideLabel, formatRoadDistance(row.distanceMeters, unitSystem))),
          null,
        ),
      )
    } else if (branch == null) {
      listOf(Triple(ladderTypeIcon(row.featureType), androidx.compose.ui.text.AnnotatedString(ladderRowTitle(row, nameOrder)), null))
    } else {
      buildList {
        row.leftBranches.forEach {
          val ord = sideOrdinalLabel(RelativeDirection.LEFT, it.name, row.distanceMeters)
          add(Triple(Icons.Default.TurnLeft, sidePlated(ord, inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null))
        }
        row.aheadBranch?.let { add(Triple(Icons.Default.Navigation, androidx.compose.ui.text.AnnotatedString(inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null)) }
        row.rightBranches.forEach {
          val ord = sideOrdinalLabel(RelativeDirection.RIGHT, it.name, row.distanceMeters)
          add(Triple(Icons.Default.TurnRight, sidePlated(ord, inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null))
        }
      }
    }

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 40.dp)
        .then(if (isNearest) Modifier.background(accent.copy(alpha = 0.14f), RoundedCornerShape(8.dp)) else Modifier)
        .combinedClickable(
          enabled = true,
          onClick = { if (row.featureIndex != null) onClick() },
          // Long-press: count side streets from this point ("2nd right after the bridge").
          onLongClick = { counting.onSetAnchor(anchorLabel, row.distanceMeters) },
        )
        .padding(horizontal = 6.dp, vertical = 3.dp)
        .testTag("ladder_row_${row.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = formatRoadDistance(row.distanceMeters, unitSystem),
      fontSize = 18.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.Bold,
      color = distColor,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.widthIn(min = 58.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      subLines.forEach { (icon, text, blockedText) ->
        val blocked = blockedText != null
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (blocked) roadColors.blockedText else textColor,
            modifier = Modifier.size(22.dp),
          )
          Text(
            text = text,
            fontSize = nameSp.sp,
            lineHeight = (nameSp + 3f).sp,
            fontWeight = if (isNearest) FontWeight.Bold else FontWeight.SemiBold,
            color = textColor,
            softWrap = true,
            overflow = TextOverflow.Clip,
            style = TextStyle(lineBreak = LineBreak.Simple),
            modifier = Modifier.weight(1f),
          )
          if (blocked) {
            BlockedChip(text = blockedText.orEmpty())
          }
        }
      }
      ladderRowNote(row, unitSystem)?.let { note ->
        Text(
          text = note,
          fontSize = 13.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.SemiBold,
          color = roadColors.unverifiedText,
          modifier = Modifier.padding(start = 28.dp).testTag("ladder_row_note_${row.id}"),
        )
      }
    }
  }
}

@Composable
private fun PassedStreetRow(
  row: RoadLadderRow,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
  primaryColor: Color,
  secondaryColor: Color,
) {
  val branch = (row.leftBranches + row.rightBranches).firstOrNull()
  val name = branch?.name?.primaryText ?: row.centerName?.primaryText ?: stringResource(R.string.trip_unnamed_road)
  val side = if (row.leftBranches.isNotEmpty()) RelativeDirection.LEFT else RelativeDirection.RIGHT
  val sideLabel = stringResource(if (side == RelativeDirection.LEFT) R.string.passed_side_left else R.string.passed_side_right)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .alpha(0.5f)
        .padding(horizontal = 16.dp, vertical = 6.dp)
        .testTag("ladder_passed_${row.id}"),
  ) {
    Text(text = "$sideLabel  $name", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryColor, maxLines = 2, overflow = TextOverflow.Clip)
    Text(
      text = stringResource(R.string.passed_ago, formatRoadDistance(row.passedMetersAgo ?: 0.0, unitSystem)),
      fontSize = 14.sp,
      color = secondaryColor,
    )
  }
}

@Composable
fun WholeRoadSheet(
  features: List<RoadFeature>,
  timelineEntries: List<AheadTimelineEntry>,
  selectedFeatureIndex: Int,
  unitSystem: UnitSystem,
  showMinorJunctions: Boolean,
  isDividedRoad: Boolean,
  horizonStoppedAtUnloadedBorder: Boolean,
  textSize: LadderTextSize,
  nameOrder: NameOrder,
  isLandscape: Boolean,
  windowWidthDp: Int,
  onSelectFeature: (Int) -> Unit,
  onToggleShowMinor: (Boolean) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  countSlowLane: Boolean = true,
  onToggleCountSlowLane: (Boolean) -> Unit = {},
  /** Passed streets to show dimmed (empty when the setting is off). */
  passedStreets: List<RoadLadderRow> = emptyList(),
  /** Landscape: side sheet of this width on the HUD panel side (map stays visible); null = top sheet. */
  landscapeSheetWidthDp: Dp? = null,
  landscapeOnLeft: Boolean = true,
) {
  BackHandler(onBack = onDismiss)
  val sideWidth = landscapeSheetWidthDp.takeIf { isLandscape }

  val isDark = LocalGlassConfig.current.isDark
  val rowsAsc =
    remember(features, timelineEntries, selectedFeatureIndex, horizonStoppedAtUnloadedBorder, passedStreets) {
      RoadLadderBuilder.buildLadder(
        features = features,
        timelineEntries = timelineEntries,
        selectedFeatureIndex = selectedFeatureIndex,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
        horizonStoppedAtUnloadedBorder = horizonStoppedAtUnloadedBorder,
        passedStreets = passedStreets,
      ).rows
    }
  val (leftCount, rightCount) = remember(rowsAsc) { RoadLadderBuilder.countLeftRight(rowsAsc) }
  val nearestRowId = remember(rowsAsc) {
    rowsAsc.filterNot { it.isLoadingContinues || it.passedMetersAgo != null }.minByOrNull { it.distanceMeters }?.id
  }
  val metrics = remember(textSize, isLandscape, windowWidthDp) {
    resolveLadderMetrics(
      textSize = textSize,
      isLandscape = isLandscape,
      windowWidthDp = windowWidthDp,
      forceLargeMinimum = true,
    )
  }

  val surfaceColor =
    if (isDark) Color(0xF50B1220) else Color(0xF7F8FAFC)
  val primaryTextColor = if (isDark) Color.White else Color(0xFF0F172A)
  val secondaryTextColor = if (isDark) Color(0xFFD5DCE6) else Color(0xFF334155)

  // Fix Pass 4 / C: pull-down sheet up to 60% of the screen, auto-collapses after 6 s idle.
  var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(lastInteractionMs) {
    kotlinx.coroutines.delay(WHOLE_ROAD_SHEET_IDLE_MS)
    onDismiss()
  }
  BoxWithConstraints(
    modifier =
      modifier
        .fillMaxSize()
        .background(if (sideWidth != null) Color.Transparent else Color.Black.copy(alpha = 0.40f))
        .clickable(onClick = onDismiss),
    contentAlignment =
      when {
        sideWidth == null -> Alignment.TopCenter
        landscapeOnLeft -> AbsoluteAlignment.TopLeft
        else -> AbsoluteAlignment.TopRight
      },
  ) {
    val sheetMaxH = maxHeight * 0.60f
    Surface(
      shape = if (sideWidth != null) RoundedCornerShape(16.dp) else RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
      color = surfaceColor,
      tonalElevation = 8.dp,
      modifier =
        Modifier
          .windowInsetsPadding(WindowInsets.safeDrawing)
          .then(
            if (sideWidth != null) Modifier.padding(8.dp).width(sideWidth).fillMaxHeight()
            else Modifier.padding(horizontal = 8.dp).widthIn(max = 840.dp).fillMaxWidth().heightIn(max = sheetMaxH),
          )
          .pointerInput(Unit) {
            awaitPointerEventScope {
              while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                lastInteractionMs = System.currentTimeMillis()
              }
            }
          }
          .clickable(enabled = false, onClick = {})
          .testTag("whole_road_sheet"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val minorChip: @Composable (Dp) -> Unit = { minH ->
          FilterChip(
            selected = showMinorJunctions,
            onClick = {
              TouchTelemetry.recordControlHandled("whole_road_show_minor")
              onToggleShowMinor(!showMinorJunctions)
            },
            label = {
              Text(
                text = stringResource(R.string.whole_road_show_minor),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
              )
            },
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = RoadColors.Primary,
                selectedLabelColor = Color.White,
                containerColor = if (isDark) Color(0xFF1E293B) else Color(0xFFE2E8F0),
                labelColor = primaryTextColor,
              ),
            modifier = Modifier.heightIn(min = minH).testTag("whole_road_show_minor"),
          )
        }
        val slowChip: @Composable (Dp) -> Unit = { minH ->
          FilterChip(
            selected = countSlowLane,
            onClick = { onToggleCountSlowLane(!countSlowLane) },
            label = { Text(text = stringResource(R.string.count_slow_lane_toggle), fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = RoadColors.Primary,
                selectedLabelColor = Color.White,
                containerColor = if (isDark) Color(0xFF1E293B) else Color(0xFFE2E8F0),
                labelColor = primaryTextColor,
              ),
            modifier = Modifier.heightIn(min = minH).testTag("whole_road_count_slow_lane"),
          )
        }
        val lrCd = stringResource(R.string.hud_lr_counts_cd, leftCount, rightCount)
        // Header: Title + Left/Right counts + Close button
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.whole_road_title),
              color = primaryTextColor,
              fontSize = if (sideWidth != null) 20.sp else 22.sp,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = stringResource(R.string.hud_lr_counts, leftCount, rightCount),
              color = secondaryTextColor,
              fontSize = 16.sp,
              fontWeight = FontWeight.Medium,
              modifier =
                Modifier
                  .semantics { contentDescription = lrCd }
                  .testTag("whole_road_counts"),
            )
          }
          if (sideWidth != null) { minorChip(40.dp); slowChip(40.dp) }
          IconButton(
            onClick = {
              TouchTelemetry.recordControlHandled("whole_road_close_button")
              onDismiss()
            },
            modifier =
              Modifier
                .defaultMinSize(minWidth = if (sideWidth != null) 44.dp else 56.dp, minHeight = if (sideWidth != null) 44.dp else 56.dp)
                .testTag("whole_road_close_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = stringResource(R.string.action_close),
              tint = primaryTextColor,
              modifier = Modifier.size(26.dp),
            )
          }
        }

        if (sideWidth == null) {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) { minorChip(56.dp); slowChip(56.dp) }
        }

        if (isDividedRoad) {
          LadderDividedRoadBanner(
            modifier = Modifier.align(Alignment.Start),
          )
        }

        if (rowsAsc.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(R.string.whole_road_empty),
              color = secondaryTextColor,
              fontSize = 18.sp,
              fontWeight = FontWeight.Medium,
              textAlign = TextAlign.Center,
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).testTag("whole_road_list"),
            verticalArrangement = Arrangement.spacedBy(if (sideWidth != null) 2.dp else 8.dp),
          ) {
            itemsIndexed(rowsAsc, key = { _, row -> "wr_${row.id}" }) { index, row ->
              if (row.passedMetersAgo != null) {
                PassedStreetRow(row, unitSystem, nameOrder, primaryTextColor, secondaryTextColor)
                return@itemsIndexed
              }
              val prevTickBucket =
                if (index > 0) (rowsAsc[index - 1].distanceMeters / 500.0).toInt() * 500 else 0
              val currTickBucket = (row.distanceMeters / 500.0).toInt() * 500
              if (!row.isLoadingContinues && currTickBucket >= 500 && currTickBucket > prevTickBucket) {
                DistanceTickDivider(
                  tickMeters = currTickBucket.toDouble(),
                  unitSystem = unitSystem,
                  textColor = secondaryTextColor,
                )
              }

              val onRowClick = {
                row.featureIndex?.let { idx ->
                  TouchTelemetry.recordControlHandled("whole_road_row_${row.id}")
                  onSelectFeature(idx)
                  onDismiss()
                }
                Unit
              }
              if (sideWidth != null) {
                CompactLadderRowItem(
                  row = row,
                  isNearest = row.id == nearestRowId,
                  unitSystem = unitSystem,
                  nameOrder = nameOrder,
                  nameSp = 16f,
                  onClick = onRowClick,
                )
              } else {
                RoadLadderRowItem(
                  row = row,
                  rowIndex = index,
                  isNearest = row.id == nearestRowId,
                  unitSystem = unitSystem,
                  metrics = metrics,
                  nameOrder = nameOrder,
                  isLandscape = isLandscape,
                  compactMode = false,
                  onClick = onRowClick,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DistanceTickDivider(
  tickMeters: Double,
  unitSystem: UnitSystem,
  textColor: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    HorizontalDivider(modifier = Modifier.weight(1f), color = textColor.copy(alpha = 0.25f))
    Text(
      text = formatRoadDistance(tickMeters, unitSystem),
      color = textColor,
      fontSize = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
    HorizontalDivider(modifier = Modifier.weight(1f), color = textColor.copy(alpha = 0.25f))
  }
}

@Composable
private fun LadderDividedRoadBanner(modifier: Modifier = Modifier) {
  val isDark = LocalGlassConfig.current.isDark
  Surface(
    shape = CircleShape,
    color = if (isDark) Color(0xFF1E293B) else MaterialTheme.colorScheme.secondaryContainer,
    modifier = modifier.testTag("ladder_divided_road_banner"),
  ) {
    Text(
      text = stringResource(R.string.ladder_divided_road_note),
      color = if (isDark) Color(0xFFE2E8F0) else MaterialTheme.colorScheme.onSecondaryContainer,
      fontSize = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun LadderUpdatingBanner(modifier: Modifier = Modifier) {
  val roadColors = LocalRoadColors.current
  Row(
    modifier =
      modifier
        .clip(CircleShape)
        .background(roadColors.unverifiedText.copy(alpha = 0.16f))
        .padding(horizontal = 10.dp, vertical = 3.dp)
        .testTag("ladder_updating_banner"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = Icons.Default.Sync,
      contentDescription = stringResource(R.string.ladder_updating),
      tint = roadColors.unverifiedText,
      modifier = Modifier.size(13.dp),
    )
    Text(
      text = stringResource(R.string.ladder_updating),
      color = roadColors.unverifiedText,
      fontSize = 13.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

@Composable
private fun LadderYouHereThinLine(
  pointingDown: Boolean,
  modifier: Modifier = Modifier,
) {
  val accent = MaterialTheme.colorScheme.primary
  Row(
    modifier = modifier.padding(horizontal = 4.dp, vertical = 1.dp).testTag("ladder_you_here"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.5.dp, color = accent.copy(alpha = 0.55f))
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = if (pointingDown) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
        contentDescription = stringResource(R.string.ladder_you_are_here),
        tint = accent,
        modifier = Modifier.size(13.dp),
      )
      Text(
        text = stringResource(R.string.ladder_you_are_here),
        color = accent,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.5.dp, color = accent.copy(alpha = 0.55f))
  }
}

private data class VerticalBranchEntry(
  val branch: RoadLadderBranch,
  val direction: RelativeDirection,
  val alignEndSide: Boolean,
)

@Composable
private fun RoadLadderRowItem(
  row: RoadLadderRow,
  rowIndex: Int,
  isNearest: Boolean,
  unitSystem: UnitSystem,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  isLandscape: Boolean,
  compactMode: Boolean,
  onClick: () -> Unit,
) {
  val isDark = LocalGlassConfig.current.isDark

  if (row.isLoadingContinues) {
    GlassSurface(
      shape = RoundedCornerShape(12.dp),
      isLighterInner = true,
      withShadow = false,
      modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("ladder_loading_row"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Default.Sync,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.ladder_continues_loading),
          fontSize = 15.sp,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 2,
          overflow = TextOverflow.Clip,
        )
      }
    }
    return
  }

  val pinColor =
    if (row.featureIndex != null) RoadColors.pinColorForIndex(row.featureIndex)
    else MaterialTheme.colorScheme.primary
  val borderMod =
    when {
      isNearest -> Modifier.border(2.dp, pinColor, RoundedCornerShape(12.dp))
      row.isSelected -> Modifier.border(1.5.dp, pinColor.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
      else -> Modifier
    }

  val baseDarkAlpha = if (rowIndex % 2 == 0) 0.08f else 0.04f
  val overlayColor =
    if (isDark) {
      val extra = (if (isNearest) 0.06f else 0f) + (if (row.isSelected) 0.04f else 0f)
      Color.White.copy(alpha = (baseDarkAlpha + extra).coerceAtMost(0.18f))
    } else {
      val baseLight = if (rowIndex % 2 == 0) 0.05f else 0.02f
      val extra = (if (isNearest) 0.05f else 0f) + (if (row.isSelected) 0.04f else 0f)
      pinColor.copy(alpha = (baseLight + extra).coerceAtMost(0.16f))
    }

  val minHeightDp = metrics.minRowHeightDp.dp
  val rowModifier =
    if (row.featureIndex != null) {
      Modifier
        .fillMaxWidth()
        .heightIn(min = minHeightDp)
        .then(borderMod)
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick)
        .testTag("ladder_row_${row.id}")
    } else {
      Modifier
        .fillMaxWidth()
        .heightIn(min = minHeightDp)
        .then(borderMod)
        .testTag("ladder_row_${row.id}")
    }

  val primaryTextColor = if (isDark) Color.White else Color(0xFF0F172A)
  val secondaryTextColor = if (isDark) Color(0xFFD5DCE6) else Color(0xFF334155)
  val distFull = formatRoadDistance(row.distanceMeters, unitSystem)
  val distParts = distFull.trim().split(' ')
  val distValue = distParts.firstOrNull() ?: distFull
  val distUnit = if (distParts.size > 1) distParts.drop(1).joinToString(" ") else ""
  val typeTitle = featureTypeTitle(row.featureType)
  val showJunctionType =
    when (row.featureType) {
      FeatureType.FORK, FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT,
      FeatureType.INTERCHANGE, FeatureType.CLOVERLEAF, FeatureType.DIAMOND,
      FeatureType.TRUMPET, FeatureType.DIRECTIONAL -> true
      else -> false
    }

  val branchEntries =
    remember(row) {
      buildList {
        row.leftBranches.forEach { add(VerticalBranchEntry(it, RelativeDirection.LEFT, alignEndSide = true)) }
        row.aheadBranch?.let { add(VerticalBranchEntry(it, RelativeDirection.AHEAD, alignEndSide = false)) }
        row.rightBranches.forEach { add(VerticalBranchEntry(it, RelativeDirection.RIGHT, alignEndSide = false)) }
      }
    }

  GlassSurface(
    shape = RoundedCornerShape(12.dp),
    isLighterInner = true,
    withShadow = false,
    tintOverlay = overlayColor,
    modifier = rowModifier,
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      val innerW = maxWidth
      val col1Width = if (isLandscape) 96.dp else 84.dp
      val gap1 = 8.dp
      val col2Size = 40.dp
      val gap2 = 10.dp
      val col3Available = (innerW - col1Width - gap1 - col2Size - gap2).coerceAtLeast(0.dp)
      val moveTypeUnderDistance = col3Available < innerW * 0.55f

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap1),
      ) {
        // Col 1: distance + unit on ONE line; junction-type label only for fork/roundabout/interchange.
        Column(
          modifier = Modifier.widthIn(min = col1Width),
          horizontalAlignment = Alignment.Start,
          verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
          Text(
            text =
              buildAnnotatedString {
                append(distValue)
                if (distUnit.isNotBlank()) {
                  append(" ")
                  withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = secondaryTextColor)) { append(distUnit) }
                }
              },
            fontSize = metrics.distanceSp.sp,
            lineHeight = (metrics.distanceSp + 2f).sp,
            fontWeight = FontWeight.Bold,
            color = if (isNearest || row.isSelected) pinColor else primaryTextColor,
            softWrap = false,
          )
          if (moveTypeUnderDistance && showJunctionType) {
            Text(
              text = typeTitle,
              fontSize = 13.sp,
              lineHeight = 16.sp,
              fontWeight = FontWeight.Medium,
              color = secondaryTextColor,
              style = TextStyle(lineBreak = LineBreak.Simple),
            )
          }
        }

        // Col 2 + Col 3: Either one or multiple branch entries, or center-only event
        if (branchEntries.isNotEmpty()) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            branchEntries.forEachIndexed { idx, entry ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap2),
              ) {
                DirectionCircleBadge(
                  direction = entry.direction,
                  featureType = row.featureType,
                  status = entry.branch.status,
                  circleSize = col2Size,
                )
                VerticalBranchNameBlock(
                  branch = entry.branch,
                  alignEndSide = entry.alignEndSide,
                  row = row,
                  showTypeLabel = !moveTypeUnderDistance && showJunctionType,
                  typeTitle = typeTitle,
                  showExtras = idx == 0,
                  unitSystem = unitSystem,
                  metrics = metrics,
                  nameOrder = nameOrder,
                  maxPrimaryLines = if (compactMode) 2 else 3,
                  primaryColor = primaryTextColor,
                  secondaryColor = secondaryTextColor,
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        } else {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap2),
          ) {
            DirectionCircleBadge(
              direction = RelativeDirection.AHEAD,
              featureType = row.featureType,
              status = BranchStatus.OPEN,
              circleSize = col2Size,
              overrideIcon = ladderTypeIcon(row.featureType),
              overrideTint = pinColor,
            )
            CenterEventNameBlock(
              row = row,
              showTypeLabel = !moveTypeUnderDistance && showJunctionType,
              typeTitle = typeTitle,
              metrics = metrics,
              nameOrder = nameOrder,
              maxPrimaryLines = if (compactMode) 2 else 3,
              primaryColor = primaryTextColor,
              secondaryColor = secondaryTextColor,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DirectionCircleBadge(
  direction: RelativeDirection,
  featureType: FeatureType,
  status: BranchStatus,
  circleSize: androidx.compose.ui.unit.Dp,
  overrideIcon: ImageVector? = null,
  overrideTint: Color? = null,
) {
  val roadColors = LocalRoadColors.current
  val statusTint =
    overrideTint
      ?: when (status) {
        BranchStatus.OPEN -> roadColors.openText
        BranchStatus.BLOCKED -> roadColors.blockedText
        BranchStatus.UNVERIFIED -> roadColors.unverifiedText
      }
  val bg = statusTint.copy(alpha = 0.16f)
  val icon =
    overrideIcon
      ?: when (direction) {
        RelativeDirection.LEFT -> Icons.Default.TurnLeft
        RelativeDirection.RIGHT -> Icons.Default.TurnRight
        RelativeDirection.AHEAD ->
          if (featureType == FeatureType.U_TURN || featureType == FeatureType.MEDIAN_OPENING) {
            Icons.Default.UTurnLeft
          } else {
            Icons.Default.ArrowUpward
          }
      }
  val desc =
    when (direction) {
      RelativeDirection.LEFT -> stringResource(R.string.dir_left)
      RelativeDirection.RIGHT -> stringResource(R.string.dir_right)
      RelativeDirection.AHEAD -> stringResource(R.string.dir_ahead)
    }

  Box(
    modifier =
      Modifier
        .size(circleSize)
        .clip(CircleShape)
        .background(bg)
        .border(1.5.dp, statusTint.copy(alpha = 0.85f), CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = desc,
      tint = statusTint,
      modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
private fun VerticalBranchNameBlock(
  branch: RoadLadderBranch,
  alignEndSide: Boolean,
  row: RoadLadderRow,
  showTypeLabel: Boolean,
  typeTitle: String,
  showExtras: Boolean,
  unitSystem: UnitSystem,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  maxPrimaryLines: Int,
  primaryColor: Color,
  secondaryColor: Color,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val unnamedFallback =
    if (branch.highway != null) unnamedRoadWithClassText(branch.highway)
    else stringResource(R.string.ladder_unnamed_street)
  val unknownDest = stringResource(R.string.ladder_unknown_dest)

  val (resolvedPrimary, resolvedSecondary) =
    if (row.isSlowRoadStretch) {
      val sideLabel =
        if (alignEndSide) stringResource(R.string.ladder_slow_road_left)
        else stringResource(R.string.ladder_slow_road_right)
      val (nFirst, nSecond) = resolveDisplayLines(branch.name, nameOrder)
      val subName = nFirst ?: nSecond
      val endRange = row.slowRoadEndDistMeters?.let { "→ ${formatRoadDistance(it, unitSystem)}" }
      val sub = listOfNotNull(subName, endRange).joinToString(" · ").takeIf { it.isNotBlank() }
      sideLabel to sub
    } else if (branch.isExitRamp) {
      val (destFirst, destSecond) = resolveDisplayLines(branch.name, nameOrder)
      val dest = branch.leadsTo?.takeIf { it.isNotBlank() } ?: destFirst ?: destSecond ?: unknownDest
      stringResource(R.string.ladder_ramp_to_format, dest) to null
    } else if (branch.name.hasAny) {
      resolveDisplayLines(branch.name, nameOrder)
    } else {
      unnamedFallback to null
    }

  val primaryLine = resolvedPrimary ?: resolvedSecondary ?: unnamedFallback
  val secondaryLine = if (resolvedPrimary != null) resolvedSecondary else null

  val relSuffix =
    when (branch.passByRelation) {
      PassByRelation.DIRECT -> stringResource(R.string.relation_direct)
      PassByRelation.VIA_FRONTAGE_OR_RAMP -> stringResource(R.string.relation_via_slow_road)
      PassByRelation.ACROSS_MEDIAN -> stringResource(R.string.relation_across_median)
      PassByRelation.GRADE_SEPARATED -> branch.leadsTo ?: stringResource(R.string.relation_overpass)
      PassByRelation.NOT_CONNECTED -> stringResource(R.string.relation_not_connected)
      null -> null
    }

  val (statusTint, statusWord) =
    when (branch.status) {
      BranchStatus.OPEN -> roadColors.openText to stringResource(R.string.entry_open)
      BranchStatus.BLOCKED -> roadColors.blockedText to stringResource(R.string.entry_blocked)
      BranchStatus.UNVERIFIED -> roadColors.unverifiedText to stringResource(R.string.entry_unverified)
    }

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    val primaryDir = if (GeoMath.isRtlScript(primaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides primaryDir) {
      WordWrapNoEllipsisText(
        text = primaryLine,
        preferredSp = metrics.primarySp,
        minSp = 16f,
        fontWeight = FontWeight.Bold,
        color = primaryColor,
        fontFamily = if (BilingualName.containsArabic(primaryLine)) NotoArabicFontFamily else RobotoFontFamily,
        maxLines = Int.MAX_VALUE,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (!secondaryLine.isNullOrBlank()) {
      val secDir = if (GeoMath.isRtlScript(secondaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides secDir) {
        WordWrapNoEllipsisText(
          text = secondaryLine,
          preferredSp = metrics.secondarySp,
          minSp = 13f,
          fontWeight = FontWeight.Normal,
          color = secondaryColor,
          fontFamily = if (BilingualName.containsArabic(secondaryLine)) NotoArabicFontFamily else RobotoFontFamily,
          maxLines = Int.MAX_VALUE,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    if (showExtras) {
      ExtraRowContextText(
        row = row,
        nameOrder = nameOrder,
        primaryColor = primaryColor,
      )
    }

    val metaPrefix = listOfNotNull(if (showTypeLabel) typeTitle else null, relSuffix).joinToString(" · ")
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (metaPrefix.isNotEmpty()) {
        Text(
          text = metaPrefix,
          fontSize = 13.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.Medium,
          color = secondaryColor,
          style = TextStyle(lineBreak = LineBreak.Simple),
        )
        Text(
          text = "·",
          fontSize = 13.sp,
          color = secondaryColor,
        )
      }
      if (branch.status == BranchStatus.BLOCKED) {
        BlockedChip(text = blockedReasonText(branch))
      } else {
        Text(
          text = statusWord,
          fontSize = 13.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.SemiBold,
          color = statusTint,
        )
      }
    }
  }
}

@Composable
private fun CenterEventNameBlock(
  row: RoadLadderRow,
  showTypeLabel: Boolean,
  typeTitle: String,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  maxPrimaryLines: Int,
  primaryColor: Color,
  secondaryColor: Color,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val contName = row.continuesAsName
  val (resolvedPrimary, resolvedSecondary) =
    if (contName != null && contName.hasAny) {
      val (cPrimary, cSec) = resolveDisplayLines(contName, nameOrder)
      val contDisplay = cPrimary ?: cSec ?: typeTitle
      stringResource(R.string.ladder_road_continues_as, contDisplay) to null
    } else {
      resolveDisplayLines(row.centerName, nameOrder)
    }
  val primaryLine = resolvedPrimary ?: resolvedSecondary ?: typeTitle
  val secondaryLine = if (resolvedPrimary != null) resolvedSecondary else null

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    val primaryDir = if (GeoMath.isRtlScript(primaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides primaryDir) {
      WordWrapNoEllipsisText(
        text = primaryLine,
        preferredSp = metrics.primarySp,
        minSp = 16f,
        fontWeight = FontWeight.Bold,
        color = primaryColor,
        fontFamily = if (BilingualName.containsArabic(primaryLine)) NotoArabicFontFamily else RobotoFontFamily,
        maxLines = Int.MAX_VALUE,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (!secondaryLine.isNullOrBlank()) {
      val secDir = if (GeoMath.isRtlScript(secondaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides secDir) {
        WordWrapNoEllipsisText(
          text = secondaryLine,
          preferredSp = metrics.secondarySp,
          minSp = 13f,
          fontWeight = FontWeight.Normal,
          color = secondaryColor,
          fontFamily = if (BilingualName.containsArabic(secondaryLine)) NotoArabicFontFamily else RobotoFontFamily,
          maxLines = Int.MAX_VALUE,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    ExtraRowContextText(
      row = row.copy(continuesAsName = null),
      nameOrder = nameOrder,
      primaryColor = primaryColor,
    )

    val isBlockedFeature = row.featureType == FeatureType.DEAD_END || row.featureType == FeatureType.BARRIER || row.featureType == FeatureType.ROAD_WORKS
    val statusText = if (isBlockedFeature) stringResource(R.string.entry_blocked) else stringResource(R.string.entry_open)
    val statusColor = if (isBlockedFeature) roadColors.blockedText else roadColors.openText
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (showTypeLabel) {
        Text(
          text = typeTitle,
          fontSize = 13.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.Medium,
          color = secondaryColor,
        )
        Text(text = "·", fontSize = 13.sp, color = secondaryColor)
      }
      if (isBlockedFeature) {
        BlockedChip(text = statusText)
      } else {
        Text(
          text = statusText,
          fontSize = 13.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.SemiBold,
          color = statusColor,
        )
      }
    }
  }
}

@Composable
private fun ExtraRowContextText(
  row: RoadLadderRow,
  nameOrder: NameOrder,
  primaryColor: Color,
) {
  val contName = row.continuesAsName
  if (contName != null && contName.hasAny) {
    val (cPrimary, cSec) = resolveDisplayLines(contName, nameOrder)
    val contDisplay = cPrimary ?: cSec ?: ""
    if (contDisplay.isNotBlank()) {
      Text(
        text = stringResource(R.string.ladder_road_continues_as, contDisplay),
        fontFamily = if (BilingualName.containsArabic(contDisplay)) NotoArabicFontFamily else RobotoFontFamily,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = primaryColor,
        style = TextStyle(lineBreak = LineBreak.Simple),
      )
    }
  }

  val fMain = row.forkMainName
  if (row.featureType == FeatureType.FORK && fMain != null) {
    val (mPrimary, mSec) = resolveDisplayLines(fMain, nameOrder)
    val mainText = mPrimary ?: mSec
    val mainBadge = stringResource(R.string.ladder_main_branch_tag)
    val combined = if (!mainText.isNullOrBlank()) "$mainBadge · $mainText" else mainBadge
    Text(
      text = combined,
      fontFamily = if (BilingualName.containsArabic(combined)) NotoArabicFontFamily else RobotoFontFamily,
      fontSize = 13.sp,
      lineHeight = 16.sp,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.primary,
      style = TextStyle(lineBreak = LineBreak.Simple),
    )
  }
}

/**
 * Renders text wrapping strictly on word boundaries (LineBreak.Simple) with zero mid-word breaks
 * and zero ellipsis. Shrinks slightly down to [minSp] only if a single word or [maxLines] would overflow.
 */
@Composable
private fun WordWrapNoEllipsisText(
  text: String,
  preferredSp: Float,
  minSp: Float,
  fontWeight: FontWeight,
  color: Color,
  fontFamily: FontFamily,
  maxLines: Int,
  modifier: Modifier = Modifier,
) {
  val textMeasurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val words = remember(text) { text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }

  BoxWithConstraints(modifier = modifier) {
    val maxWidthPx = with(density) { maxWidth.toPx() }.toInt().coerceAtLeast(1)
    val chosenSizeSp =
      remember(text, maxWidthPx, preferredSp, minSp, fontWeight, fontFamily, maxLines) {
        var sizeSp = preferredSp
        val floorSp = minSp.coerceAtMost(preferredSp)
        var found = floorSp
        while (sizeSp >= floorSp - 0.01f) {
          val candidateSp = sizeSp.coerceAtLeast(floorSp)
          val style =
            TextStyle(
              fontFamily = fontFamily,
              fontSize = candidateSp.sp,
              lineHeight = (candidateSp * 1.15f).sp,
              fontWeight = fontWeight,
              lineBreak = LineBreak.Simple,
            )
          val fullRes =
            textMeasurer.measure(
              text = text,
              style = style,
              maxLines = maxLines,
              softWrap = true,
              overflow = TextOverflow.Clip,
              constraints = Constraints(maxWidth = maxWidthPx),
            )
          val anyWordSplit =
            words.any { w ->
              val wRes =
                textMeasurer.measure(
                  text = w,
                  style = style,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Clip,
                  constraints = Constraints(maxWidth = maxWidthPx),
                )
              wRes.hasVisualOverflow || wRes.lineCount > 1
            }
          if (!fullRes.hasVisualOverflow && !anyWordSplit) {
            found = candidateSp
            break
          }
          sizeSp -= 1f
        }
        found
      }

    Text(
      text = text,
      style =
        TextStyle(
          fontFamily = fontFamily,
          fontSize = chosenSizeSp.sp,
          lineHeight = (chosenSizeSp * 1.15f).sp,
          fontWeight = fontWeight,
          color = color,
          lineBreak = LineBreak.Simple,
        ),
      maxLines = maxLines,
      softWrap = true,
      overflow = TextOverflow.Clip,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

private fun ladderTypeIcon(type: FeatureType): ImageVector =
  when (type) {
    FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT -> Icons.Default.Loop
    FeatureType.FORK -> Icons.AutoMirrored.Filled.CallSplit
    FeatureType.MERGE -> Icons.AutoMirrored.Filled.MergeType
    FeatureType.OFF_RAMP, FeatureType.ON_RAMP,
    FeatureType.INTERCHANGE, FeatureType.CLOVERLEAF,
    FeatureType.DIAMOND, FeatureType.TRUMPET, FeatureType.DIRECTIONAL -> Icons.AutoMirrored.Filled.AltRoute
    FeatureType.SHARP_CURVE, FeatureType.HAIRPIN, FeatureType.WINDING_ROAD -> Icons.Default.TurnLeft
    FeatureType.U_TURN, FeatureType.MEDIAN_OPENING -> Icons.Default.UTurnLeft
    FeatureType.DEAD_END, FeatureType.BARRIER, FeatureType.ROAD_WORKS, FeatureType.SPEED_BUMP -> Icons.Default.Warning
    FeatureType.BRIDGE, FeatureType.OVERPASS_ABOVE, FeatureType.UNDERPASS_BELOW, FeatureType.TUNNEL -> Icons.Default.ArrowUpward
    FeatureType.SERVICE_ROAD, FeatureType.FRONTAGE_ROAD -> Icons.Default.Home
    else -> Icons.Default.Directions
  }

/** Red "Blocked" chip (audit 12): never tiny coloured text. */
@Composable
private fun BlockedChip(text: String, modifier: Modifier = Modifier) {
  val c = if (LocalGlassConfig.current.isDark) RoadSemanticColors.Blocked else RoadSemanticColors.BlockedOnLight
  Text(
    text = text,
    fontSize = 13.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Bold,
    color = c,
    softWrap = false,
    modifier =
      modifier
        .clip(RoundedCornerShape(8.dp))
        .background(c.copy(alpha = 0.16f))
        .padding(horizontal = 8.dp, vertical = 2.dp),
  )
}
