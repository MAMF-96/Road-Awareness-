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
          HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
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

val LocalSideCounting = androidx.compose.runtime.compositionLocalOf { SideCountingContext() }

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
