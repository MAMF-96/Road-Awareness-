package com.example.ui.components

import com.example.ui.ds.HudLimits
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudLine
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

@Composable
internal fun LandscapeSidePanelContent(
  uiState: RoadHudUiState,
  selectedFeature: RoadFeature?,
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
) {
  val offRoad = uiState.offRoadState
  val displayRoadCandidate = uiState.matchResult.primary ?: offRoad.selectedCandidate?.candidate
  val hasOffRoadControls = offRoad.isOffRoad && offRoad.selectedCandidate != null

  BoxWithConstraints(
    modifier =
      Modifier
        .fillMaxSize()
        .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 0.dp),
  ) {
    val panelH = maxHeight
    val innerW = maxWidth
    val compactSpace = panelH < 430.dp
    val sectionSpacing = if (compactSpace) 1.dp else 5.dp
    val schematicFraction = if (compactSpace) 0.30f else 0.35f
    val maxSchematicH = minOf(innerW, panelH * 0.40f).coerceAtLeast(84.dp)
    val schematicH = (panelH * schematicFraction).coerceIn(84.dp, maxSchematicH)

    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(sectionSpacing),
    ) {
      // (a) Road name block + compact "Whole road" list icon button (~64dp)
      Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = hudTouch(56.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        HeaderRoadNameSlot(
          uiState = uiState,
          displayRoadCandidate = displayRoadCandidate,
          maxArabicFontSize = 20.sp,
          minArabicFontSize = 16.sp,
          maxEnglishFontSize = 17.sp,
          minEnglishFontSize = 16.sp,
          onOpenInspectorSpots = onOpenInspectorSpots,
          modifier = Modifier.weight(1f),
        )
        if (!isExpanded && (uiState.features.isNotEmpty() || uiState.timelineEntries.any { it.isPassByStreet })) {
          WholeRoadHeaderIconButton(onClick = onOpenWholeRoad)
        }
      }

      if (isExpanded) {
        // (b) Feature title + feature selector as dots on ONE row
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FeatureHeaderTitle(
            uiState = uiState,
            selectedFeature = selectedFeature,
            preferredFontSize = 18.sp,
            minFontSize = 13.sp,
            modifier = Modifier.weight(1f),
          )
          FeatureSelectorDots(
            features = uiState.features,
            selectedIndex = selectedFeature?.index,
            onSelectFeature = onSelectFeature,
          )
        }

        if (hasOffRoadControls) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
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

        // (c) Schematic: keeps 1:1 aspect ratio, 30-40% of panel height (min 84dp), user at bottom
        RoadSchematicCanvas(
          feature = selectedFeature,
          travelMode = uiState.travelMode,
          offRoadState = offRoad,
          dividedRoadSideOffsetMeters = uiState.dividedRoadSideOffsetMeters,
          modifier =
            Modifier
              .align(Alignment.CenterHorizontally)
              .height(schematicH)
              .aspectRatio(1f),
        )
      }

      // (d) Branches / status area
      Box(
        modifier = Modifier.fillMaxWidth().weight(1f),
      ) {
        if (isExpanded) {
          LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("landscape_expanded_branches_list"),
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
                item(key = "landscape_empty") { LandscapeEmptyOrErrorRow(uiState = uiState, onRetryRoadData = onRetryRoadData) }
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

            if (isTablet && uiState.features.isNotEmpty()) {
              item(key = "upcoming_features") {
                SidePanelUpcomingFeaturesSection(
                  features = uiState.features,
                  selectedIndex = uiState.selectedFeatureIndex,
                  unitSystem = uiState.effectiveUnitSystem,
                  onSelect = onSelectFeature,
                )
              }
            }

            if (uiState.timelineEntries.isNotEmpty() || uiState.loadedCorridorMeters > 0.0) {
              item(key = "landscape_timeline_section") {
                RoadAheadTimelineSection(
                  uiState = uiState,
                  onSelectFeature = onSelectFeature,
                  onToggleOverview = onToggleOverview,
                )
              }
            }
          }
        } else {
          when {
            offRoad.isOffRoad && offRoad.selectedCandidate == null -> {
              if (offRoad.candidates.isEmpty()) {
                OffRoadEmptyRow(uiState = uiState, onRetryRoadData = onRetryRoadData)
              } else {
                WholeRowBranchPacker(
                  itemCount = offRoad.candidates.size,
                  spacingDp = if (compactSpace) 2.dp else 4.dp,
                  modifier = Modifier.fillMaxSize(),
                  itemContent = { idx, _ ->
                    val cand = offRoad.candidates[idx]
                    PortraitOffRoadCandidateRow(
                      candidate = cand,
                      colorIndex = idx + 1,
                      unitSystem = uiState.effectiveUnitSystem,
                      onClick = { onSelectOffRoadCandidate(cand.candidate.way.id) },
                    )
                  },
                  overflowChipContent = { overflow, forMeasurementOnly ->
                    MoreBranchesChip(
                      overflow = overflow,
                      compact = compactSpace,
                      onClick = { onToggleExpand(true) },
                      attachTestTag = !forMeasurementOnly,
                    )
                  },
                )
              }
            }
            offRoad.isOffRoad && offRoad.needsDirectionChoice && offRoad.chosenForwardAlongWay == null -> {
              WholeRowBranchPacker(
                itemCount = offRoad.directionGroups.size,
                spacingDp = if (compactSpace) 2.dp else 4.dp,
                modifier = Modifier.fillMaxSize(),
                itemContent = { idx, _ ->
                  val group = offRoad.directionGroups[idx]
                  DirectionChoiceCardRow(
                    group = group,
                    index = idx,
                    onClick = { onSelectOffRoadDirection(group.forwardAlongWay) },
                  )
                },
                overflowChipContent = { overflow, forMeasurementOnly ->
                  MoreBranchesChip(
                    overflow = overflow,
                    compact = compactSpace,
                    onClick = { onToggleExpand(true) },
                    attachTestTag = !forMeasurementOnly,
                  )
                },
              )
            }
            uiState.features.isNotEmpty() || uiState.timelineEntries.any { it.isPassByStreet } || uiState.showLadderLoadingSkeleton -> {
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
                isLandscape = true,
                windowWidthDp = windowWidthDp,
                onOpenWholeRoad = onOpenWholeRoad,
                isUpdatingState = uiState.isLadderUpdatingState,
                roundabout = uiState.roundabout,
                roundaboutPassedExits = uiState.roundaboutPassedExits,
                showLoadingSkeleton = uiState.showLadderLoadingSkeleton,
                modifier = Modifier.fillMaxSize(),
              )
            }
            else -> {
              LandscapeEmptyOrErrorRow(uiState = uiState, onRetryRoadData = onRetryRoadData)
            }
          }
        }
      }

      // Bottom edge chevron toggle button (Material3 TextButton, no vertical drag)
      val chevronInteraction = rememberPressHapticInteractionSource()
      val chevronPressed by chevronInteraction.collectIsPressedAsState()
      val chevronHeight = 48.dp
      TextButton(
        onClick = {
          TouchTelemetry.recordControlHandled("panel_chevron_toggle")
          onToggleExpand(!isExpanded)
        },
        interactionSource = chevronInteraction,
        shape = HudShape.sm,
        colors =
          ButtonDefaults.textButtonColors(
            containerColor =
              if (chevronPressed) MaterialTheme.colorScheme.onSurface.copy(alpha = HudAlpha.faint)
              else Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          ),
        contentPadding = PaddingValues(0.dp),
        modifier =
          Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = chevronHeight)
            .height(chevronHeight)
            .testTag("panel_chevron_toggle"),
      ) {
        Icon(
          imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = stringResource(if (isExpanded) R.string.panel_collapse else R.string.panel_expand),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.innerPressScale(chevronInteraction).size(20.dp),
        )
      }
    }
  }
}

@Composable
internal fun LandscapeEmptyOrErrorRow(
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
            maxLines = 2,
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
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
      }
    }
    uiState.hasConfirmedEmptyAhead -> {
      GlassSurface(
        shape = HudShape.sm,
        isLighterInner = true,
        withShadow = false,
        modifier = Modifier.fillMaxWidth().testTag("panel_no_features_notice"),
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
internal fun MoreBranchesChip(
  overflow: Int,
  compact: Boolean,
  onClick: () -> Unit,
  attachTestTag: Boolean = true,
) {
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()
  val isDark = LocalGlassConfig.current.isDark
  val chipMinH = hudTouch(48.dp)
  Button(
    onClick = {
      TouchTelemetry.recordControlHandled("more_branches_chip")
      onClick()
    },
    interactionSource = interactionSource,
    shape = CircleShape,
    colors =
      ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
      ),
    elevation = null,
    contentPadding = PaddingValues(0.dp),
    modifier =
      Modifier
        .defaultMinSize(minWidth = hudTouch(48.dp), minHeight = chipMinH)
        .heightIn(max = chipMinH)
        .then(if (attachTestTag) Modifier.testTag("more_branches_chip") else Modifier),
  ) {
    GlassSurface(
      shape = CircleShape,
      isLighterInner = true,
      withShadow = false,
      tintOverlay =
        if (pressed) {
          HudColors.forDark(isDark).fillSelected
        } else {
          Color.Transparent
        },
      modifier = Modifier.innerPressScale(interactionSource),
    ) {
      Text(
        text = stringResource(R.string.more_branches_format, overflow),
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
        modifier = Modifier.padding(horizontal = 10.dp, vertical = if (compact) 1.dp else 6.dp),
      )
    }
  }
}

@Composable
internal fun WholeRowBranchPacker(
  itemCount: Int,
  maxFittedItems: Int = Int.MAX_VALUE,
  spacingDp: Dp = 4.dp,
  modifier: Modifier = Modifier,
  itemContent: @Composable (index: Int, forMeasurementOnly: Boolean) -> Unit,
  overflowChipContent: @Composable (remainingCount: Int, forMeasurementOnly: Boolean) -> Unit,
) {
  SubcomposeLayout(modifier = modifier) { constraints ->
    val maxH = constraints.maxHeight
    val width = constraints.maxWidth
    val spacingPx = spacingDp.roundToPx()
    val itemConstraints = Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = Constraints.Infinity)
    val chipConstraints = Constraints(minWidth = 0, maxWidth = width, minHeight = 0, maxHeight = Constraints.Infinity)

    val probeChipPlaceable =
      if (itemCount > 0) {
        subcompose("chip_probe") { overflowChipContent(itemCount, true) }.firstOrNull()?.measure(chipConstraints)
      } else {
        null
      }
    val chipH = probeChipPlaceable?.height ?: 0

    var y = 0
    var fittedCount = 0

    for (i in 0 until itemCount) {
      if (fittedCount >= maxFittedItems) break
      val measured = subcompose("probe_item_$i") { itemContent(i, true) }.firstOrNull()?.measure(itemConstraints) ?: continue
      val gapBefore = if (fittedCount > 0) spacingPx else 0
      val remainingAfterThis = itemCount - (i + 1)
      val neededChipSpace = if (remainingAfterThis > 0 && chipH > 0) spacingPx + chipH else 0
      if (y + gapBefore + measured.height + neededChipSpace <= maxH) {
        y += gapBefore + measured.height
        fittedCount++
      } else {
        break
      }
    }

    val placeables =
      (0 until fittedCount).mapNotNull { i ->
        subcompose("placed_item_$i") { itemContent(i, false) }.firstOrNull()?.measure(itemConstraints)
      }

    val overflow = itemCount - placeables.size
    val finalChipPlaceable =
      if (overflow > 0) {
        subcompose("chip_final") { overflowChipContent(overflow, false) }.firstOrNull()?.measure(chipConstraints)
      } else {
        null
      }
    val chipToPlace =
      if (finalChipPlaceable != null) {
        val gapBeforeChip = if (placeables.isNotEmpty()) spacingPx else 0
        if (y + gapBeforeChip + finalChipPlaceable.height <= maxH) finalChipPlaceable else null
      } else {
        null
      }

    layout(width, maxH) {
      var curY = 0
      placeables.forEachIndexed { idx, p ->
        if (idx > 0) curY += spacingPx
        p.placeRelative(0, curY)
        curY += p.height
      }
      if (chipToPlace != null) {
        if (placeables.isNotEmpty()) curY += spacingPx
        chipToPlace.placeRelative(0, curY)
      }
    }
  }
}

@Composable
internal fun FeatureSelectorDots(
  features: List<RoadFeature>,
  selectedIndex: Int?,
  onSelectFeature: (Int) -> Unit,
) {
  if (features.size <= 1) return
  Row(
    horizontalArrangement = Arrangement.spacedBy(2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    features.take(4).forEach { feat ->
      val isSelected = feat.index == selectedIndex
      val pinColor = RoadColors.pinColorForIndex(feat.index)
      val dotSize = if (isSelected) 14.dp else 9.dp
      val interactionSource = rememberPressHapticInteractionSource()
      val pressed by interactionSource.collectIsPressedAsState()
      Surface(
        onClick = {
          TouchTelemetry.recordControlHandled("feature_chip_${feat.index}")
          onSelectFeature(feat.index)
        },
        interactionSource = interactionSource,
        shape = CircleShape,
        color =
          if (pressed) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
          else Color.Transparent,
        modifier =
          Modifier
            .size(hudTouch(48.dp))
            .testTag("feature_chip_${feat.index}"),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Box(
            modifier =
              Modifier
                .innerPressScale(interactionSource)
                .size(dotSize)
                .clip(CircleShape)
                .background(
                  if (isSelected) pinColor
                  else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                )
                .then(
                  if (isSelected) Modifier.border(1.5.dp, Color.White, CircleShape)
                  else Modifier,
                ),
          )
        }
      }
    }
  }
}

@Composable
internal fun LandscapeSideCompactBranchRow(
  branch: RoadBranch,
  featureIndex: Int,
  parentType: FeatureType,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  compact: Boolean = false,
  attachTestTag: Boolean = true,
  isFoundHighlight: Boolean = false,
  isSelectedForSimulation: Boolean = false,
  onClickForSimulation: (() -> Unit)? = null,
) {
  val badgeColor = RoadColors.pinColorForIndex(featureIndex)
  val rawDirLabel = relativeDirText(branch.relativeDirection)
  val dirLabel =
    if (branch.isAcrossMedian) stringResource(R.string.dir_across_median_format, rawDirLabel)
    else rawDirLabel
  val classIcon = branchRoadClassIcon(branch.osmTags.highway)
  val (statusWord, statusIcon, statusFg, statusBg) = branchStatusVisuals(branch.status)
  val isRoadWorksBranch =
    parentType == FeatureType.ROAD_WORKS ||
      branch.osmTags.highway?.lowercase() == "construction" ||
      branch.osmTags.access?.lowercase() == "no"
  val isDark = LocalGlassConfig.current.isDark

  val borderMod =
    when {
      isFoundHighlight -> Modifier.border(2.dp, RoadColors.PinPurple, HudShape.sm)
      isSelectedForSimulation -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, HudShape.sm)
      else -> Modifier
    }

  val tagMod = if (attachTestTag) Modifier.testTag("branch_row_${branch.badgeId}") else Modifier

  val rowContent: @Composable (Modifier, Color) -> Unit = { innerMod, pressedTint ->
    GlassSurface(
      shape = HudShape.sm,
      isLighterInner = true,
      withShadow = false,
      tintOverlay = pressedTint,
      modifier =
        innerMod
          .fillMaxWidth()
          .then(borderMod),
    ) {
      if (compact) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(
            modifier =
              Modifier
                .clip(CircleShape)
                .background(badgeColor)
                .padding(horizontal = 5.dp, vertical = 1.dp),
          ) {
            Text(text = branch.badgeId, color = Color.White, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
          }
          Icon(
            imageVector = classIcon,
            contentDescription = branch.osmTags.highway ?: "road",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
          )
          Text(
            text = dirLabel,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
          )
          Box(modifier = Modifier.weight(1f)) {
            val compactName = branch.name.primaryText ?: branch.name.ref ?: stringResource(R.string.unnamed_branch)
            Text(
              text = compactName,
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
              lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          Icon(
            imageVector = statusIcon,
            contentDescription = statusWord,
            tint = statusFg,
            modifier = Modifier.size(12.dp),
          )
          if (isFoundHighlight) {
            Box(
              modifier =
                Modifier
                  .clip(CircleShape)
                  .background(RoadColors.PinPurple)
                  .padding(horizontal = 5.dp, vertical = 1.dp)
                  .then(if (attachTestTag) Modifier.testTag("found_match_badge") else Modifier),
            ) {
              Text(
                text = stringResource(R.string.found_match_badge),
                color = Color.White,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
              )
            }
          }
          Text(
            text = formatRoadDistance(branch.distanceMeters, unitSystem),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
          )
        }
      } else {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Box(
              modifier =
                Modifier
                  .clip(CircleShape)
                  .background(badgeColor)
                  .padding(horizontal = 5.dp, vertical = 0.5.dp),
            ) {
              Text(text = branch.badgeId, color = Color.White, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
            }
            Icon(
              imageVector = classIcon,
              contentDescription = branch.osmTags.highway ?: "road",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = dirLabel,
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
            Box(modifier = Modifier.weight(1f)) {
              val compactName = branch.name.primaryText ?: branch.name.ref ?: stringResource(R.string.unnamed_branch)
              Text(
                text = compactName,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
                lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
            Text(
              text = formatRoadDistance(branch.distanceMeters, unitSystem),
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
            )
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Row(
              modifier =
                Modifier
                  .clip(CircleShape)
                  .background(statusBg)
                  .border(1.dp, statusFg.copy(alpha = HudAlpha.medium), CircleShape)
                  .padding(horizontal = 6.dp, vertical = 1.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              Icon(imageVector = statusIcon, contentDescription = statusWord, tint = statusFg, modifier = Modifier.size(10.dp))
              Text(text = statusWord, color = statusFg, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY), fontWeight = FontWeight.Bold, maxLines = 1)
            }
            if (branch.status == BranchStatus.BLOCKED) {
              Text(
                text =
                  if (isRoadWorksBranch) stringResource(R.string.branch_blocked_road_works)
                  else stringResource(R.string.branch_blocked_reason),
                color = LocalRoadColors.current.blockedText,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
              )
            }
            if (isFoundHighlight) {
              Box(
                modifier =
                  Modifier
                    .clip(CircleShape)
                    .background(RoadColors.PinPurple)
                    .padding(horizontal = 5.dp, vertical = 0.5.dp)
                    .then(if (attachTestTag) Modifier.testTag("found_match_badge") else Modifier),
              ) {
                Text(
                  text = stringResource(R.string.found_match_badge),
                  color = Color.White,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
            if (isSelectedForSimulation) {
              Box(
                modifier =
                  Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 5.dp, vertical = 0.5.dp)
                    .testTag("sim_branch_badge_${branch.badgeId}"),
              ) {
                Text(
                  text = stringResource(R.string.sim_branch_selected),
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
          }
        }
      }
    }
  }

  if (onClickForSimulation != null) {
    val interactionSource = rememberPressHapticInteractionSource()
    val pressed by interactionSource.collectIsPressedAsState()
    val tint =
      if (pressed) {
        HudColors.forDark(isDark).fillSelected
      } else Color.Transparent
    val minTouchSize = if (compact) Dp.Unspecified else 48.dp
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minTouchSize) {
      Surface(
        onClick = {
          TouchTelemetry.recordControlHandled("branch_row_${branch.badgeId}")
          onClickForSimulation()
        },
        interactionSource = interactionSource,
        shape = HudShape.sm,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().then(tagMod),
      ) {
        rowContent(Modifier.innerPressScale(interactionSource), tint)
      }
    }
  } else {
    rowContent(tagMod, Color.Transparent)
  }
}

@Composable
internal fun SidePanelUpcomingFeaturesSection(
  features: List<RoadFeature>,
  selectedIndex: Int,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  onSelect: (Int) -> Unit,
) {
  val roadColors = LocalRoadColors.current
  val isDark = LocalGlassConfig.current.isDark
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(top = 6.dp)
        .testTag("upcoming_features_panel"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    HorizontalDivider(color = roadColors.divider)
    Text(
      text = stringResource(R.string.upcoming_features_title),
      fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(top = 2.dp),
    )
    features.forEach { feat ->
      val selected = feat.index == selectedIndex
      val interactionSource = rememberPressHapticInteractionSource()
      val pressed by interactionSource.collectIsPressedAsState()
      Surface(
        onClick = {
          TouchTelemetry.recordControlHandled("upcoming_feature_${feat.index}")
          onSelect(feat.index)
        },
        interactionSource = interactionSource,
        shape = HudShape.sm,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = hudTouch(48.dp)),
      ) {
        GlassSurface(
          shape = HudShape.sm,
          isLighterInner = true,
          withShadow = false,
          tintOverlay =
            if (pressed) {
              HudColors.forDark(isDark).fillSelected
            } else Color.Transparent,
          modifier = Modifier.fillMaxWidth().innerPressScale(interactionSource),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.weight(1f),
            ) {
              Surface(
                shape = CircleShape,
                color = RoadColors.pinColorForIndex(feat.index),
              ) {
                Text(
                  text = "${feat.index}",
                  color = Color.White,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
              }
              Text(
                text = featureDisplayTitle(feat),
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
              )
            }
            Text(
              text = formatRoadDistance(feat.distanceMeters, unitSystem),
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }
    }
  }
}
