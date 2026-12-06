package com.example.ui.components

import com.example.ui.ds.hudLine
import com.example.ui.ds.hudColors
import com.example.ui.ds.HudLimits
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudSp
import com.example.util.DevMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExploreOff
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.FoundRoadMatch
import com.example.data.model.OffRoadCandidate
import com.example.data.model.OffRoadDirectionGroup
import com.example.data.model.OffRoadSide
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.data.model.TravelMode
import com.example.data.model.UnitSystem
import com.example.domain.GeoMath
import com.example.domain.LocalRoadSearchIndex
import com.example.ui.RoadHudUiState
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.theme.LocalRoadColors
import com.example.ui.theme.RoadColors
import kotlin.math.roundToInt

/**
 * Unified top Liquid Glass info card containing Header + Feature Title + Geometric Schematic + Branch/Candidate Info.
 * Always floats over the edge-to-edge map and never exceeds 40% of screen height.
 */
@Composable
fun IllustrationPanel(
  uiState: RoadHudUiState,
  maxScreenHeight: Dp,
  outerVerticalMargin: Dp,
  isLandscape: Boolean,
  isTablet: Boolean,
  isExpanded: Boolean,
  onToggleExpand: (Boolean) -> Unit,
  onSelectFeature: (Int) -> Unit,
  onSelectOffRoadCandidate: (Long) -> Unit = {},
  onSelectOffRoadDirection: (Boolean) -> Unit = {},
  onClearOffRoadSelection: () -> Unit = {},
  onSelectSimulationBranch: (Long) -> Unit = {},
  onRetryRoadData: () -> Unit = {},
  onOpenInspectorSpots: () -> Unit = {},
  onToggleOverview: () -> Unit = {},
  windowWidthDp: Int = 400,
  onOpenWholeRoad: () -> Unit = {},
  modifier: Modifier = Modifier,
  onModeSelected: ((com.example.data.model.TravelMode) -> Unit)? = null,
) {
  val selectedFeature = uiState.selectedFeature

  val offRoadUnresolvedForSizing =
    (uiState.offRoadState.isOffRoad && uiState.offRoadState.selectedCandidate == null) ||
      (uiState.offRoadState.isOffRoad && uiState.offRoadState.needsDirectionChoice && uiState.offRoadState.chosenForwardAlongWay == null)
  val hasCompactLadderContent =
    !isExpanded &&
      !isLandscape &&
      !offRoadUnresolvedForSizing &&
      (uiState.features.isNotEmpty() || uiState.timelineEntries.any { it.isPassByStreet })
  val compactRowEstimate =
    remember(
      hasCompactLadderContent,
      uiState.features,
      uiState.timelineEntries,
      uiState.selectedFeatureIndex,
      uiState.settings.ladderOrder,
      uiState.horizonStoppedAtUnloadedBorder,
    ) {
      if (hasCompactLadderContent) {
        RoadLadderBuilder.buildRows(
          features = uiState.features,
          timelineEntries = uiState.timelineEntries,
          selectedFeatureIndex = uiState.selectedFeatureIndex,
          ladderOrder = uiState.settings.ladderOrder,
          horizonStoppedAtUnloadedBorder = uiState.horizonStoppedAtUnloadedBorder,
        ).size
      } else {
        0
      }
    }
  val baseCompactMaxCardHeight = (maxScreenHeight * 0.42f - outerVerticalMargin).coerceAtLeast(100.dp)
  val compactMaxCardHeight =
    if (hasCompactLadderContent && compactRowEstimate >= 4) {
      val fourRowsDesired = (minOf(compactRowEstimate, 4) * 78 + 156).dp
      maxOf(
        baseCompactMaxCardHeight,
        minOf(fourRowsDesired, (maxScreenHeight * 0.62f - outerVerticalMargin).coerceAtLeast(baseCompactMaxCardHeight)),
      )
    } else {
      baseCompactMaxCardHeight
    }
  val expandedMaxCardHeight = (maxScreenHeight * 0.56f - outerVerticalMargin).coerceAtLeast(baseCompactMaxCardHeight)
  val useCompactHud = !isExpanded && !offRoadUnresolvedForSizing && !uiState.isGraphErrorState
  // Fix Pass 4 / B: HUD budget (portrait): Map labels <= 18%, Ladder/Both <= 34% (+ schematic strip if on).
  val hudBudgetFraction =
    (if (uiState.settings.streetDisplayMode.showsLadderPanel) 0.34f else 0.18f) +
      (if (uiState.settings.showSchematic(isLandscape = false)) 0.22f else 0f)
  // Floor fits header (2 lines) + 2-line NEXT card + 48 dp pull handle; the schematic strip shrinks first.
  val compactHudMaxHeight = (maxScreenHeight * hudBudgetFraction).coerceAtLeast(184.dp)
  val maxPanelHeight =
    when {
      isExpanded -> expandedMaxCardHeight
      useCompactHud -> compactHudMaxHeight
      else -> compactMaxCardHeight
    }

  val surfaceModifier =
    if (isLandscape) {
      modifier
        .then(if (!isExpanded && !offRoadUnresolvedForSizing && !uiState.isGraphErrorState) Modifier.wrapContentHeight(Alignment.Top) else Modifier.fillMaxHeight())
        .testTag("illustration_panel")
    } else {
      modifier
        .fillMaxWidth()
        .heightIn(max = maxPanelHeight)
        .animateContentSize(animationSpec = spring(stiffness = 650f))
        .testTag("illustration_panel")
    }

  GlassSurface(
    modifier = surfaceModifier,
    shape = RoundedCornerShape(GlassTokens.InfoCardRadius),
    highOpacity = true,
  ) {
    if (useCompactHud) {
      CompactHudContent(
        uiState = uiState,
        isLandscape = isLandscape,
        windowWidthDp = windowWidthDp,
        maxScreenHeight = maxScreenHeight,
        onSelectFeature = onSelectFeature,
        onOpenWholeRoad = onOpenWholeRoad,
        onOpenInspectorSpots = onOpenInspectorSpots,
        onModeSelected = onModeSelected,
        emptyContent = { PortraitEmptyOrErrorRow(uiState = uiState, onRetryRoadData = onRetryRoadData) },
        offRoadControls =
          if (uiState.offRoadState.isOffRoad && uiState.offRoadState.selectedCandidate != null) {
            {
              FeatureAndOffRoadChipsRow(
                uiState = uiState,
                selectedFeature = selectedFeature,
                onSelectFeature = onSelectFeature,
                onSelectOffRoadDirection = onSelectOffRoadDirection,
                onClearOffRoadSelection = onClearOffRoadSelection,
              )
            }
          } else {
            null
          },
      )
    } else if (isLandscape) {
      LandscapeSidePanelContent(
        uiState = uiState,
        selectedFeature = selectedFeature,
        isTablet = isTablet,
        isExpanded = isExpanded,
        onToggleExpand = onToggleExpand,
        onSelectFeature = onSelectFeature,
        onSelectOffRoadCandidate = onSelectOffRoadCandidate,
        onSelectOffRoadDirection = onSelectOffRoadDirection,
        onClearOffRoadSelection = onClearOffRoadSelection,
        onSelectSimulationBranch = onSelectSimulationBranch,
        onRetryRoadData = onRetryRoadData,
        onOpenInspectorSpots = onOpenInspectorSpots,
        onToggleOverview = onToggleOverview,
        windowWidthDp = windowWidthDp,
        onOpenWholeRoad = onOpenWholeRoad,
      )
    } else {
      PortraitAndTabletCardContent(
        uiState = uiState,
        selectedFeature = selectedFeature,
        maxPanelHeight = maxPanelHeight,
        isTablet = isTablet,
        isExpanded = isExpanded,
        onToggleExpand = onToggleExpand,
        onSelectFeature = onSelectFeature,
        onSelectOffRoadCandidate = onSelectOffRoadCandidate,
        onSelectOffRoadDirection = onSelectOffRoadDirection,
        onClearOffRoadSelection = onClearOffRoadSelection,
        onSelectSimulationBranch = onSelectSimulationBranch,
        onRetryRoadData = onRetryRoadData,
        onOpenInspectorSpots = onOpenInspectorSpots,
        onToggleOverview = onToggleOverview,
        windowWidthDp = windowWidthDp,
        onOpenWholeRoad = onOpenWholeRoad,
        onModeSelected = onModeSelected,
      )
    }
  }
}

@Composable
internal fun PortraitAndTabletCardContent(
  uiState: RoadHudUiState,
  selectedFeature: RoadFeature?,
  maxPanelHeight: Dp,
  isTablet: Boolean,
  isExpanded: Boolean,
  onToggleExpand: (Boolean) -> Unit,
  onSelectFeature: (Int) -> Unit,
  onSelectOffRoadCandidate: (Long) -> Unit,
  onSelectOffRoadDirection: (Boolean) -> Unit,
  onClearOffRoadSelection: () -> Unit,
  onSelectSimulationBranch: (Long) -> Unit,
  onRetryRoadData: () -> Unit,
  onOpenInspectorSpots: () -> Unit,
  onToggleOverview: () -> Unit,
  windowWidthDp: Int,
  onOpenWholeRoad: () -> Unit,
  onModeSelected: ((com.example.data.model.TravelMode) -> Unit)? = null,
) {
  val offRoad = uiState.offRoadState
  val displayRoadCandidate = uiState.matchResult.primary ?: offRoad.selectedCandidate?.candidate
  var dragAccumulator by remember(isExpanded) { mutableFloatStateOf(0f) }
  val hasFeatureOrOffRoadChips =
    uiState.features.size > 1 || (offRoad.isOffRoad && offRoad.selectedCandidate != null)

  val offRoadUnresolved =
    (offRoad.isOffRoad && offRoad.selectedCandidate == null) ||
      (offRoad.isOffRoad && offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay == null)
  val showRoadLadder =
    !isExpanded &&
      !offRoadUnresolved &&
      (uiState.features.isNotEmpty() || uiState.timelineEntries.any { it.isPassByStreet } || uiState.showLadderLoadingSkeleton)

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(
          start = 8.dp,
          end = 8.dp,
          top = 6.dp,
          bottom = 2.dp,
        ),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    // Row 1: Header (~64dp) with road name AR/EN on left + "Whole road" list icon button on right
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = hudTouch(56.dp)),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      HeaderRoadNameSlot(
        uiState = uiState,
        displayRoadCandidate = displayRoadCandidate,
        maxArabicFontSize = hudSp(if (isTablet) 24.sp else 22.sp, HudRole.PRIMARY),
        minArabicFontSize = hudSp(16.sp, HudRole.PRIMARY),
        maxEnglishFontSize = hudSp(if (isTablet) 18.sp else 16.sp, HudRole.PRIMARY),
        minEnglishFontSize = hudSp(16.sp, HudRole.PRIMARY),
        onOpenInspectorSpots = onOpenInspectorSpots,
        inline = true,
        modifier = Modifier.weight(1f),
      )
      if (!isExpanded && (uiState.features.isNotEmpty() || uiState.timelineEntries.any { it.isPassByStreet })) {
        WholeRoadHeaderIconButton(onClick = onOpenWholeRoad)
      }
      if (onModeSelected != null) {
        CompactModeSegmentedControl(
          selectedMode = uiState.travelMode,
          compactHeight = hudTouch(36.dp),
          onSelect = onModeSelected,
        )
      }
    }

    if (isExpanded) {
      // Feature Title (full width, 1-line auto-shrink down to 20sp then wrap max 2 lines)
      FeatureHeaderTitle(
        uiState = uiState,
        selectedFeature = selectedFeature,
        preferredFontSize = hudSp(if (isTablet) 30.sp else 28.sp, HudRole.PRIMARY),
        minFontSize = hudSp(20.sp, HudRole.PRIMARY),
        modifier = Modifier.fillMaxWidth(),
      )

      // Feature selector chips (1 2 3 4) / off-road controls on their own row under Feature Title
      if (hasFeatureOrOffRoadChips) {
        FeatureAndOffRoadChipsRow(
          uiState = uiState,
          selectedFeature = selectedFeature,
          onSelectFeature = onSelectFeature,
          onSelectOffRoadDirection = onSelectOffRoadDirection,
          onClearOffRoadSelection = onClearOffRoadSelection,
        )
      }
    }

    if (isExpanded) {
      // Expanded Body: Left (~40%) schematic canvas + Right (~60%) detailed branches & timeline
      Row(
        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
      ) {
        RoadSchematicCanvas(
          feature = selectedFeature,
          travelMode = uiState.travelMode,
          offRoadState = offRoad,
          dividedRoadSideOffsetMeters = uiState.dividedRoadSideOffsetMeters,
          modifier =
            Modifier
              .weight(0.40f)
              .height(if (isTablet) 148.dp else 124.dp),
        )

        LazyColumn(
          modifier = Modifier.weight(0.60f),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          when {
            offRoad.isOffRoad && offRoad.selectedCandidate == null -> {
              if (offRoad.candidates.isEmpty()) {
                item(key = "offroad_empty") { OffRoadEmptyRow(uiState = uiState, onRetryRoadData = onRetryRoadData) }
              } else {
                itemsIndexed(offRoad.candidates, key = { _, c -> c.candidate.way.id }) { idx, cand ->
                  PortraitOffRoadCandidateRow(
                    candidate = cand,
                    colorIndex = idx + 1,
                    unitSystem = uiState.effectiveUnitSystem,
                    onClick = { onSelectOffRoadCandidate(cand.candidate.way.id) },
                  )
                }
              }
            }
            offRoad.isOffRoad && offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay == null -> {
              itemsIndexed(offRoad.directionGroups, key = { idx, _ -> idx }) { idx, group ->
                DirectionChoiceCardRow(
                  group = group,
                  index = idx,
                  onClick = { onSelectOffRoadDirection(group.forwardAlongWay) },
                )
              }
            }
            selectedFeature == null -> {
              item(key = "no_feature") {
                PortraitEmptyOrErrorRow(uiState = uiState, onRetryRoadData = onRetryRoadData)
              }
            }
            selectedFeature.branches.isEmpty() -> {
              item(key = "non_branching") { NonBranchingDetailRow(feature = selectedFeature, unitSystem = uiState.effectiveUnitSystem) }
            }
            else -> {
              val simSelectable = DevMode.isOn && uiState.isMockModeActive
              items(selectedFeature.branches, key = { "${it.badgeId}_${it.wayId}" }) { branch ->
                val isSimSelected = simSelectable && uiState.selectedSimulationBranchWayId == branch.wayId
                val isFoundBranch = isFoundBranchMatch(branch, uiState.activeFoundRoad)
                PortraitBranchRow(
                  branch = branch,
                  featureIndex = selectedFeature.index,
                  parentType = selectedFeature.effectiveDisplayType(),
                  staggerOffsetMeters = selectedFeature.staggerOffsetMeters,
                  frontageSide = selectedFeature.frontageSide,
                  lanes = selectedFeature.lanes,
                  unitSystem = uiState.effectiveUnitSystem,
                  isExpanded = true,
                  isFoundHighlight = isFoundBranch,
                  isSelectedForSimulation = isSimSelected,
                  onClickForSimulation =
                    if (simSelectable) {
                      { onSelectSimulationBranch(branch.wayId) }
                    } else {
                      null
                    },
                )
              }
            }
          }

          if (selectedFeature != null && !uiState.offRoadState.isOffRoad) {
            item(key = "junction_label_fix") { JunctionLabelFixRow(selectedFeature) }
          }

          if (uiState.timelineEntries.isNotEmpty() || uiState.loadedCorridorMeters > 0.0) {
            item(key = "portrait_timeline_section") {
              RoadAheadTimelineSection(
                uiState = uiState,
                onSelectFeature = onSelectFeature,
                onToggleOverview = onToggleOverview,
              )
            }
          }
        }
      }
    } else if (showRoadLadder) {
      // Compact mode: full-width vertical Road Ladder (schematic may be shown above via "Show schematic")
      val compactLadderMaxH = (maxPanelHeight - 118.dp).coerceAtLeast(150.dp)
      Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp, max = compactLadderMaxH),
      ) {
        RoadLadderSection(
          features = uiState.features,
          timelineEntries = uiState.timelineEntries,
          selectedFeatureIndex = uiState.selectedFeatureIndex,
          ladderOrder = uiState.settings.ladderOrder,
          unitSystem = uiState.effectiveUnitSystem,
          horizonStoppedAtUnloadedBorder = uiState.horizonStoppedAtUnloadedBorder,
          compactMode = true,
          onSelectFeature = onSelectFeature,
          onExpandRequest = { onToggleExpand(true) },
          textSize = uiState.settings.ladderTextSize,
          nameOrder = uiState.settings.nameOrder,
          isDividedRoad = uiState.isDividedRoad,
          isLandscape = false,
          windowWidthDp = windowWidthDp,
          onOpenWholeRoad = onOpenWholeRoad,
          isUpdatingState = uiState.isLadderUpdatingState,
          roundabout = uiState.roundabout,
          roundaboutPassedExits = uiState.roundaboutPassedExits,
          showLoadingSkeleton = uiState.showLadderLoadingSkeleton,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    } else {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        when {
          offRoad.isOffRoad && offRoad.selectedCandidate == null -> {
            if (offRoad.candidates.isEmpty()) {
              OffRoadEmptyRow(uiState = uiState, onRetryRoadData = onRetryRoadData)
            } else {
              offRoad.candidates.take(2).forEachIndexed { idx, cand ->
                PortraitOffRoadCandidateRow(
                  candidate = cand,
                  colorIndex = idx + 1,
                  unitSystem = uiState.effectiveUnitSystem,
                  onClick = { onSelectOffRoadCandidate(cand.candidate.way.id) },
                )
              }
            }
          }
          offRoad.isOffRoad && offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay == null -> {
            offRoad.directionGroups.forEachIndexed { idx, group ->
              DirectionChoiceCardRow(
                group = group,
                index = idx,
                onClick = { onSelectOffRoadDirection(group.forwardAlongWay) },
              )
            }
          }
          else -> {
            PortraitEmptyOrErrorRow(uiState = uiState, onRetryRoadData = onRetryRoadData)
          }
        }
      }
    }

    // 48dp drag handle to switch Compact <-> Expanded (vertical drags restricted strictly to this handle)
    val handleInteraction = rememberPressHapticInteractionSource()
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .height(hudTouch(48.dp))
          .clickable(
            interactionSource = handleInteraction,
            indication = null,
          ) {
            TouchTelemetry.recordControlHandled("panel_drag_handle")
            onToggleExpand(!isExpanded)
          }
          .pointerInput(isExpanded) {
            detectVerticalDragGestures(
              onDragStart = { dragAccumulator = 0f },
              onDragCancel = { dragAccumulator = 0f },
              onDragEnd = {
                if (dragAccumulator > 18f) {
                  TouchTelemetry.recordControlHandled("panel_drag_handle")
                  onToggleExpand(true)
                } else if (dragAccumulator < -18f) {
                  TouchTelemetry.recordControlHandled("panel_drag_handle")
                  onToggleExpand(false)
                }
                dragAccumulator = 0f
              },
              onVerticalDrag = { _, dragAmount -> dragAccumulator += dragAmount },
            )
          }
          .testTag("panel_drag_handle"),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier =
          Modifier
            .innerPressScale(handleInteraction)
            .size(width = 36.dp, height = 4.dp)
            .clip(HudShape.pill)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
      )
    }
  }
}

@Composable
internal fun PortraitEmptyOrErrorRow(
  uiState: RoadHudUiState,
  onRetryRoadData: () -> Unit = {},
) {
  when {
    uiState.isGraphErrorState -> {
      val failedStage = uiState.roadDataFailedStage
      val failureMsg =
        when {
          failedStage != null -> stringResource(R.string.roads_failed_stage, failedStage)
          uiState.isDataStaleOver10s -> stringResource(R.string.roads_unavailable_retrying)
          else -> stringResource(R.string.roads_searching)
        }
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth().testTag("panel_failure_notice"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = failureMsg,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
          )
          if (failedStage != null) {
            TextButton(
              onClick = {
                TouchTelemetry.recordControlHandled("panel_retry_button")
                onRetryRoadData()
              },
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
              modifier = Modifier.defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(36.dp)).testTag("panel_retry_button"),
            ) {
              Text(
                text = stringResource(R.string.action_retry),
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
    uiState.showLadderLoadingSkeleton || uiState.isLoadingGraph || (!uiState.hasConfirmedGraphData && !(DevMode.isOn && uiState.isMockModeActive && uiState.location == null) && uiState.pipelineDiagnostics.stages.none { it.isEmptyArea }) -> {
      PanelRowsSkeleton(count = if (uiState.showLadderLoadingSkeleton) 4 else 2)
    }
    DevMode.isOn && uiState.isMockModeActive && uiState.location == null -> {
      Spacer(modifier = Modifier.height(4.dp))
    }
    uiState.pipelineDiagnostics.stages.any { it.isEmptyArea } -> {
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth().testTag("panel_empty_area_notice"),
      ) {
        Text(
          text = stringResource(R.string.no_map_data_here),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
      }
    }
    uiState.hasConfirmedEmptyAhead -> {
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text =
            stringResource(
              R.string.no_features_ahead,
              formatRoadDistance(uiState.lookaheadMeters, uiState.effectiveUnitSystem),
            ),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
      }
    }
    else -> {
      PanelRowsSkeleton(count = 2)
    }
  }
}

@Composable
internal fun RoadAheadTimelineSection(
  uiState: RoadHudUiState,
  onSelectFeature: (Int) -> Unit,
  onToggleOverview: () -> Unit,
) {
  val roadColors = LocalRoadColors.current
  val isDark = LocalGlassConfig.current.isDark
  val entries = uiState.timelineEntries

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(top = 6.dp)
        .testTag("road_ahead_timeline"),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    HorizontalDivider(color = roadColors.divider)

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stringResource(R.string.timeline_title),
          fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        if (uiState.landmarksAhead.isNotEmpty()) {
          Text(
            text = stringResource(R.string.landmarks_ahead_format, uiState.landmarksAhead.size),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        uiState.highwayInfo?.let { hw ->
          val parts =
            listOfNotNull(
              hw.fuelM?.let { stringResource(R.string.highway_fuel_format, it.toInt()) + (hw.fuelLabel?.let { l -> " ($l)" } ?: "") },
              hw.restM?.let { stringResource(R.string.highway_rest_format, it.toInt()) + (hw.restLabel?.let { l -> " ($l)" } ?: "") },
              hw.uTurnM?.let { stringResource(R.string.highway_uturn_format, it.toInt()) },
            )
          Text(
            text = parts.joinToString("  ·  "),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("highway_info_card"),
          )
        }
      }

      val overviewInteraction = rememberPressHapticInteractionSource()
      FilledTonalButton(
        onClick = {
          TouchTelemetry.recordControlHandled("overview_toggle_button")
          onToggleOverview()
        },
        interactionSource = overviewInteraction,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(48.dp)).testTag("overview_toggle_button"),
      ) {
        Row(
          modifier = Modifier.innerPressScale(overviewInteraction),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Map,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text =
              stringResource(
                if (uiState.isOverviewMode) R.string.action_exit_overview
                else R.string.action_overview,
              ),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }

    entries.forEachIndexed { idx, entry ->
      val interactionSource = rememberPressHapticInteractionSource()
      val pressed by interactionSource.collectIsPressedAsState()
      val isFoundEntry = isFoundTimelineMatch(entry, uiState.activeFoundRoad)
      val badgeColor =
        when {
          isFoundEntry -> RoadColors.PinPurple
          entry.isLandmark -> MaterialTheme.colorScheme.tertiary
          else -> RoadColors.pinColorForIndex(entry.featureIndex ?: (idx + 1))
        }

      val cardRow: @Composable (Modifier) -> Unit = { mod ->
        GlassSurface(
          shape = HudShape.sm,
          isLighterInner = true,
          withShadow = false,
          tintOverlay =
            if (pressed) {
              HudColors.forDark(isDark).fillSelected
            } else {
              Color.Transparent
            },
          modifier =
            mod
              .fillMaxWidth()
              .then(if (isFoundEntry) Modifier.border(2.dp, RoadColors.PinPurple, HudShape.sm) else Modifier),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (entry.isLandmark) {
              Box(
                modifier =
                  Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(badgeColor.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.Place,
                  contentDescription = null,
                  tint = badgeColor,
                  modifier = Modifier.size(14.dp),
                )
              }
            } else {
              Surface(shape = CircleShape, color = badgeColor) {
                Text(
                  text = entry.featureIndex?.toString() ?: "•",
                  color = Color.White,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
              }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
              val label =
                entry.title.primaryText
                  ?: entry.title.ref
                  ?: if (entry.isLandmark) "" else featureTypeTitle(entry.type)
              Text(
                text = label,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Clip,
              )
              if (!entry.branchSummary.isNullOrBlank()) {
                Text(
                  text = entry.branchSummary,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Clip,
                )
              }
              if (entry.sideBranchType != null && entry.sideBranchDistMeters != null) {
                Text(
                  text = "↳ ${featureTypeTitle(entry.sideBranchType)} · ${entry.sideBranchDistMeters.toInt()} m",
                  fontSize = hudSp(HudType.caption.fontSize, HudRole.SECONDARY),
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.testTag("side_branch_hint_$idx"),
                )
              }
            }

            if (isFoundEntry) {
              Box(
                modifier =
                  Modifier
                    .clip(CircleShape)
                    .background(RoadColors.PinPurple)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("found_timeline_badge_$idx"),
              ) {
                Text(
                  text = stringResource(R.string.found_match_badge),
                  color = Color.White,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }

            Text(
              text = formatRoadDistance(entry.distanceMeters, uiState.effectiveUnitSystem),
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = if (isFoundEntry) RoadColors.PinPurple else MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      if (entry.featureIndex != null) {
        Surface(
          onClick = {
            TouchTelemetry.recordControlHandled("timeline_entry_$idx")
            onSelectFeature(entry.featureIndex)
          },
          interactionSource = interactionSource,
          shape = HudShape.sm,
          color = Color.Transparent,
          modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = hudTouch(48.dp)).testTag("timeline_entry_$idx"),
        ) {
          cardRow(Modifier.innerPressScale(interactionSource))
        }
      } else {
        cardRow(Modifier.testTag("timeline_entry_$idx"))
      }
    }

    val loadedDistText = formatRoadDistance(uiState.loadedCorridorMeters, uiState.effectiveUnitSystem)
    val footerParts = buildList {
      add(stringResource(R.string.timeline_loaded_format, loadedDistText))
      if (uiState.hiddenMinorCount > 0) {
        add(stringResource(R.string.timeline_hidden_minor_format, uiState.hiddenMinorCount))
      }
    }
    Text(
      text = footerParts.joinToString(" · "),
      fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 2.dp, bottom = 4.dp).testTag("timeline_footer"),
    )
  }
}

@Composable
internal fun FeatureAndOffRoadChipsRow(
  uiState: RoadHudUiState,
  selectedFeature: RoadFeature?,
  onSelectFeature: (Int) -> Unit,
  onSelectOffRoadDirection: (Boolean) -> Unit,
  onClearOffRoadSelection: () -> Unit,
) {
  val offRoad = uiState.offRoadState
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    FeatureSwitcherChips(
      features = uiState.features,
      selectedIndex = selectedFeature?.index,
      onSelectFeature = onSelectFeature,
    )
    if (offRoad.isOffRoad && offRoad.selectedCandidate != null) {
      if (offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay != null) {
        SmallCardActionChip(
          icon = Icons.Default.SwapHoriz,
          label = "",
          onClick = { onSelectOffRoadDirection(!offRoad.chosenForwardAlongWay) },
          modifier = Modifier.testTag("offroad_flip_direction_button"),
        )
      }
      SmallCardActionChip(
        icon = Icons.Default.Close,
        label = stringResource(R.string.action_clear),
        onClick = onClearOffRoadSelection,
        modifier = Modifier.testTag("offroad_clear_button"),
      )
    }
  }
}

@Composable
internal fun FeatureHeaderTitle(
  uiState: RoadHudUiState,
  selectedFeature: RoadFeature?,
  preferredFontSize: androidx.compose.ui.unit.TextUnit,
  minFontSize: androidx.compose.ui.unit.TextUnit,
  modifier: Modifier = Modifier,
) {
  val offRoad = uiState.offRoadState
  when {
    offRoad.isOffRoad && offRoad.selectedCandidate == null -> {
      if (uiState.isLoadingGraph && offRoad.candidates.isEmpty() && !uiState.hasConfirmedGraphData) {
        SkeletonShimmerBar(
          modifier = modifier.height(26.dp).fillMaxWidth(0.55f).testTag("panel_title_skeleton"),
        )
      } else {
        AutoShrinkSingleLineText(
          text = stringResource(R.string.offroad_nearest_roads),
          preferredFontSize = preferredFontSize,
          minFontSize = minFontSize,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          modifier = modifier.testTag("offroad_panel_title"),
        )
      }
    }
    offRoad.isOffRoad && offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay == null -> {
      AutoShrinkSingleLineText(
        text = stringResource(R.string.offroad_choose_direction),
        preferredFontSize = 18.sp,
        minFontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        modifier = modifier.testTag("offroad_direction_title"),
      )
    }
    selectedFeature != null -> {
      val distStr = formatRoadDistance(selectedFeature.distanceMeters, uiState.effectiveUnitSystem)
      val endRange = selectedFeature.rangeEndDistanceMeters
      val rangeStr =
        if (selectedFeature.isInterchangeGroup() && endRange != null && endRange > selectedFeature.distanceMeters + 5.0) {
          "$distStr–${formatRoadDistance(endRange, uiState.effectiveUnitSystem)}"
        } else {
          distStr
        }
      val typeStr = featureDisplayTitle(selectedFeature)
      AutoShrinkSingleLineText(
        text = "$rangeStr · $typeStr",
        preferredFontSize = preferredFontSize,
        minFontSize = minFontSize,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        modifier = modifier,
      )
    }
    uiState.isGraphErrorState -> {
      // Failure renders ONE single localized line inside the body row, never duplicated in title.
      Spacer(modifier = modifier.height(2.dp))
    }
    DevMode.isOn && uiState.isMockModeActive && uiState.location == null && !uiState.isLoadingGraph -> {
      Spacer(modifier = modifier.height(2.dp))
    }
    uiState.isLoadingGraph || !uiState.hasConfirmedGraphData -> {
      SkeletonShimmerBar(
        modifier = modifier.height(24.dp).fillMaxWidth(0.58f).testTag("panel_title_skeleton"),
      )
    }
    else -> {
      AutoShrinkSingleLineText(
        text =
          stringResource(
            R.string.no_features_ahead,
            formatRoadDistance(uiState.lookaheadMeters, uiState.effectiveUnitSystem),
          ),
        preferredFontSize = 18.sp,
        minFontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        modifier = modifier,
      )
    }
  }
}

@Composable
internal fun OffRoadEmptyRow(
  uiState: RoadHudUiState,
  onRetryRoadData: () -> Unit = {},
) {
  when {
    uiState.isGraphErrorState -> {
      val failedStage = uiState.roadDataFailedStage
      val msg =
        when {
          failedStage != null -> stringResource(R.string.roads_failed_stage, failedStage)
          uiState.isDataStaleOver10s -> stringResource(R.string.roads_unavailable_retrying)
          else -> stringResource(R.string.roads_searching)
        }
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth().testTag("panel_failure_notice"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = msg,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
          )
          if (failedStage != null) {
            TextButton(
              onClick = {
                TouchTelemetry.recordControlHandled("panel_retry_button")
                onRetryRoadData()
              },
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
              modifier = Modifier.defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(36.dp)).testTag("panel_retry_button"),
            ) {
              Text(
                text = stringResource(R.string.action_retry),
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
    uiState.isLoadingGraph && !uiState.hasConfirmedGraphData -> {
      PanelRowsSkeleton(count = 2)
    }
    else -> {
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text =
            stringResource(
              R.string.offroad_no_roads_nearby,
              formatRoadDistance(uiState.offRoadState.searchRadiusMeters, uiState.effectiveUnitSystem),
            ),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
      }
    }
  }
}

@Composable
internal fun HeaderRoadNameSlot(
  uiState: RoadHudUiState,
  displayRoadCandidate: com.example.data.model.RoadCandidate?,
  maxArabicFontSize: androidx.compose.ui.unit.TextUnit,
  minArabicFontSize: androidx.compose.ui.unit.TextUnit,
  maxEnglishFontSize: androidx.compose.ui.unit.TextUnit,
  minEnglishFontSize: androidx.compose.ui.unit.TextUnit,
  onOpenInspectorSpots: () -> Unit = {},
  modifier: Modifier = Modifier,
  inline: Boolean = false,
) {
  val offRoad = uiState.offRoadState
  val tileHint = uiState.tileFallbackRoad
  val lastConfirmed = uiState.lastConfirmedRoadName
  val classFallback =
    unnamedRoadWithClassText(
      displayRoadCandidate?.way?.tags?.highway ?: tileHint?.roadClass,
    )

  when {
    displayRoadCandidate != null && displayRoadCandidate.name.hasAny -> {
      HeaderNameView(
        inline = inline,
        name = displayRoadCandidate.name,
        fallbackText = classFallback,
        maxArabicFontSize = maxArabicFontSize,
        minArabicFontSize = minArabicFontSize,
        maxEnglishFontSize = maxEnglishFontSize,
        minEnglishFontSize = minEnglishFontSize,
        modifier = modifier.testTag("header_road_name_slot"),
      )
    }
    offRoad.isOffRoad && offRoad.selectedCandidate == null -> {
      // In OFF-ROAD state keep the last confirmed road name (greyed) or "—"; never put status words here.
      val preservedName =
        when {
          lastConfirmed != null && lastConfirmed.hasAny -> lastConfirmed
          tileHint != null && tileHint.name.hasAny -> tileHint.name
          else -> null
        }
      Box(modifier = modifier.alpha(0.56f).testTag("header_road_name_slot")) {
        if (preservedName != null) {
          HeaderNameView(
        inline = inline,
            name = preservedName,
            fallbackText = stringResource(R.string.off_road_header_dash),
            maxArabicFontSize = maxArabicFontSize,
            minArabicFontSize = minArabicFontSize,
            maxEnglishFontSize = maxEnglishFontSize,
            minEnglishFontSize = minEnglishFontSize,
          )
        } else {
          Text(
            text = stringResource(R.string.off_road_header_dash),
            fontSize = maxArabicFontSize,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
          )
        }
      }
    }
    tileHint != null && tileHint.name.hasAny -> {
      HeaderNameView(
        inline = inline,
        name = tileHint.name,
        fallbackText = classFallback,
        maxArabicFontSize = maxArabicFontSize,
        minArabicFontSize = minArabicFontSize,
        maxEnglishFontSize = maxEnglishFontSize,
        minEnglishFontSize = minEnglishFontSize,
        modifier = modifier.testTag("header_road_name_slot"),
      )
    }
    lastConfirmed != null && lastConfirmed.hasAny -> {
      val staleAlpha = if (uiState.isDataStaleOver10s) 0.56f else 1f
      Box(modifier = modifier.alpha(staleAlpha).testTag("header_road_name_slot")) {
        HeaderNameView(
        inline = inline,
          name = lastConfirmed,
          fallbackText = classFallback,
          maxArabicFontSize = maxArabicFontSize,
          minArabicFontSize = minArabicFontSize,
          maxEnglishFontSize = maxEnglishFontSize,
          minEnglishFontSize = minEnglishFontSize,
        )
      }
    }
    displayRoadCandidate != null || uiState.hasConfirmedGraphData -> {
      HeaderNameView(
        inline = inline,
        name = null,
        fallbackText = classFallback,
        maxArabicFontSize = maxArabicFontSize,
        minArabicFontSize = minArabicFontSize,
        maxEnglishFontSize = maxEnglishFontSize,
        minEnglishFontSize = minEnglishFontSize,
        modifier = modifier.testTag("header_road_name_slot"),
      )
    }
    DevMode.isOn && uiState.isMockModeActive && uiState.location == null -> {
      val promptInteraction = rememberPressHapticInteractionSource()
      TextButton(
        onClick = {
          TouchTelemetry.recordControlHandled("header_mock_no_position_prompt")
          onOpenInspectorSpots()
        },
        interactionSource = promptInteraction,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        modifier =
          modifier
            .defaultMinSize(minHeight = hudTouch(48.dp))
            .testTag("header_mock_no_position_prompt"),
      ) {
        Text(
          text = stringResource(R.string.mock_no_position_prompt),
          fontSize = minOf(maxEnglishFontSize.value, 14f).sp,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Clip,
          modifier = Modifier.fillMaxWidth().innerPressScale(promptInteraction),
        )
      }
    }
    !uiState.isMockModeActive && uiState.location == null -> {
      Text(
        text = stringResource(R.string.waiting_for_gps),
        fontSize = maxArabicFontSize,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        modifier = modifier.testTag("header_waiting_gps"),
      )
    }
    else -> {
      SkeletonShimmerBar(
        modifier =
          Modifier
            .width(132.dp)
            .height(20.dp)
            .testTag("header_road_skeleton"),
      )
    }
  }
}

/** Fix Pass 4: header shows ONE line "<EN> · <AR>" (min 16sp, wraps to 2 lines, never ellipsis). */
@Composable
internal fun HeaderNameView(
  inline: Boolean,
  name: BilingualName?,
  fallbackText: String,
  maxArabicFontSize: androidx.compose.ui.unit.TextUnit,
  minArabicFontSize: androidx.compose.ui.unit.TextUnit,
  maxEnglishFontSize: androidx.compose.ui.unit.TextUnit,
  minEnglishFontSize: androidx.compose.ui.unit.TextUnit,
  modifier: Modifier = Modifier,
) {
  if (!inline) {
    AutoShrinkBilingualNameStack(
      name = name,
      fallbackText = fallbackText,
      maxArabicFontSize = maxArabicFontSize,
      minArabicFontSize = minArabicFontSize,
      maxEnglishFontSize = maxEnglishFontSize,
      minEnglishFontSize = minEnglishFontSize,
      modifier = modifier,
    )
    return
  }
  // Arabic over English (order per setting), two lines, never dot-joined, no mid-word breaks, no ellipsis.
  val (first, second) = if (name != null && name.hasAny) resolveDisplayLines(name, LocalNameOrder.current) else null to null
  val lines = listOfNotNull(first, second).ifEmpty { listOf(fallbackText) }
  Column(modifier = modifier.fillMaxWidth().testTag("hud_road_name_line")) {
    lines.forEach { line ->
      Text(
        text = line,
        fontSize = hudSp(if (BilingualName.containsArabic(line)) 18.sp else 16.sp, HudRole.PRIMARY),
        lineHeight = hudLine(if (BilingualName.containsArabic(line)) 18.sp else 16.sp, 24.sp, HudRole.PRIMARY),
        fontWeight = FontWeight.Bold,
        color = hudColors().onSurface,
        softWrap = true,
        overflow = TextOverflow.Clip,
        style = TextStyle(lineBreak = LineBreak.Heading),
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
internal fun WholeRoadHeaderIconButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  IconButton(
    onClick = {
      TouchTelemetry.recordControlHandled("ladder_whole_road_button")
      onClick()
    },
    modifier =
      modifier
        .defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(56.dp))
        .sizeIn(minWidth = hudTouch(48.dp), minHeight = hudTouch(56.dp))
        .testTag("ladder_whole_road_button"),
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
      contentDescription = stringResource(R.string.action_whole_road),
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(24.dp),
    )
  }
}

@Composable
internal fun PanelRowsSkeleton(count: Int) {
  Column(
    modifier = Modifier.fillMaxWidth().testTag("panel_rows_skeleton"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    repeat(count) { idx ->
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          SkeletonShimmerBar(modifier = Modifier.fillMaxWidth(if (idx == 0) 0.78f else 0.64f).height(13.dp))
          SkeletonShimmerBar(modifier = Modifier.fillMaxWidth(0.45f).height(10.dp))
        }
      }
    }
  }
}

@Composable
internal fun SkeletonShimmerBar(modifier: Modifier = Modifier) {
  // Static placeholder: no looping shimmer (nothing here is live).
  Box(
    modifier =
      modifier
        .clip(HudShape.xs)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
  )
}

@Composable
internal fun relativeDirText(dir: RelativeDirection): String =
  when (dir) {
    RelativeDirection.LEFT -> stringResource(R.string.dir_left)
    RelativeDirection.RIGHT -> stringResource(R.string.dir_right)
    RelativeDirection.AHEAD -> stringResource(R.string.dir_ahead)
  }

@Composable
internal fun branchStatusVisuals(status: BranchStatus): PanelQuadruple<String, ImageVector, Color, Color> {
  val roadColors = LocalRoadColors.current
  return when (status) {
    BranchStatus.OPEN ->
      PanelQuadruple(
        stringResource(R.string.branch_open),
        Icons.Default.CheckCircle,
        roadColors.openText,
        roadColors.openBg,
      )
    BranchStatus.UNVERIFIED ->
      PanelQuadruple(
        stringResource(R.string.branch_unverified),
        Icons.Default.HelpOutline,
        roadColors.unverifiedText,
        roadColors.unverifiedBg,
      )
    BranchStatus.BLOCKED ->
      PanelQuadruple(
        stringResource(R.string.branch_blocked),
        Icons.Default.Close,
        roadColors.blockedText,
        roadColors.blockedBg,
      )
  }
}

internal data class PanelQuadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

internal fun isFoundBranchMatch(branch: RoadBranch, found: FoundRoadMatch?): Boolean {
  if (found == null || !found.isStreet) return false
  if (found.wayId != null && branch.wayId == found.wayId) return true
  val foundNorms =
    listOfNotNull(found.name.arabic, found.name.english, found.name.ref)
      .map { LocalRoadSearchIndex.normalizeSearchText(it) }
      .filter { it.isNotEmpty() }
      .toSet()
  if (foundNorms.isEmpty()) return false
  val branchNorms =
    listOfNotNull(branch.name.arabic, branch.name.english, branch.name.ref, branch.name.primaryText)
      .map { LocalRoadSearchIndex.normalizeSearchText(it) }
      .filter { it.isNotEmpty() }
  return branchNorms.any { it in foundNorms }
}

internal fun isFoundTimelineMatch(entry: AheadTimelineEntry, found: FoundRoadMatch?): Boolean {
  if (found == null) return false
  if (found.wayId != null && (entry.primaryWayId == found.wayId || found.wayId in entry.branchWayIds)) {
    return true
  }
  if (found.matchedFeatureIndex != null && entry.featureIndex == found.matchedFeatureIndex) {
    return true
  }
  if (entry.isLandmark && GeoMath.haversineMeters(entry.anchor, found.targetPoint) < 35.0) {
    return true
  }
  val foundNorms =
    listOfNotNull(found.name.arabic, found.name.english, found.name.ref)
      .map { LocalRoadSearchIndex.normalizeSearchText(it) }
      .filter { it.isNotEmpty() }
      .toSet()
  if (foundNorms.isEmpty()) return false
  val entryNorms =
    listOfNotNull(entry.title.arabic, entry.title.english, entry.title.ref, entry.title.primaryText)
      .map { LocalRoadSearchIndex.normalizeSearchText(it) }
      .filter { it.isNotEmpty() }
  return entryNorms.any { it in foundNorms }
}
