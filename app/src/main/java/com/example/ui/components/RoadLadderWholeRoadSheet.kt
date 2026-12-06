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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.ColumnScope
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudMaterialKind
import com.example.ui.ds.components.HudSheet
import com.example.ui.ds.components.SheetDetent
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
  /** Speed lockout: portrait sheet is capped to the glance detent while driving. */
  lockedWhileDriving: Boolean = false,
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
  val body: @Composable ColumnScope.() -> Unit = {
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
  if (!isLandscape) {
    // Portrait: docked ds sheet at the bottom (HUD stays visible); auto-collapse and BackHandler above still apply.
    var detent by rememberSaveable { mutableStateOf(SheetDetent.MEDIUM) }
    HudSheet(
      detent = detent,
      onDetentChange = {
        lastInteractionMs = System.currentTimeMillis()
        detent = it
      },
      modifier = modifier,
      onDismiss = onDismiss,
      lockedWhileDriving = lockedWhileDriving,
      material = HudMaterialKind.SOLID,
      sheetModifier = Modifier.testTag("whole_road_sheet"),
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(bottom = HudSpace.sm)
            .pointerInput(Unit) {
              awaitPointerEventScope {
                while (true) {
                  awaitPointerEvent(PointerEventPass.Initial)
                  lastInteractionMs = System.currentTimeMillis()
                }
              }
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = body,
      )
    }
  } else {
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
        content = body,
      )
    }
  }
  }
}
