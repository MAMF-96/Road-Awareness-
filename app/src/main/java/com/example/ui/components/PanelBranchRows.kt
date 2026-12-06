package com.example.ui.components

import com.example.ui.ds.HudLimits
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudSp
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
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
import com.example.data.model.Lane
import com.example.data.model.LaneArrow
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
internal fun PortraitOffRoadCandidateRow(
  candidate: OffRoadCandidate,
  colorIndex: Int,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  onClick: () -> Unit,
) {
  val badgeColor = RoadColors.pinColorForIndex(colorIndex)
  val sideText = offRoadSideText(candidate.side)
  val distLabel =
    stringResource(R.string.offroad_closest_point_format, formatRoadDistance(candidate.distanceMeters, unitSystem))
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()
  val isDark = LocalGlassConfig.current.isDark

  Surface(
    onClick = {
      TouchTelemetry.recordControlHandled("offroad_candidate_row_${candidate.badgeId}")
      onClick()
    },
    interactionSource = interactionSource,
    shape = HudShape.sm,
    color = Color.Transparent,
    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = hudTouch(48.dp)).testTag("offroad_candidate_row_${candidate.badgeId}"),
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
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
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
                .padding(horizontal = 6.dp, vertical = 1.dp),
          ) {
            Text(text = candidate.badgeId, color = Color.White, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
          }
          Text(
            text = sideText,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Box(modifier = Modifier.weight(1f)) {
            BilingualNameStack(
              name = candidate.candidate.name,
              fallbackText = unnamedRoadWithClassText(candidate.candidate.way.tags.highway),
              arabicFontSize = 14.sp,
              englishFontSize = 13.sp,
              maxLinesPerScript = 2,
            )
          }
        }
        Text(
          text = distLabel,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}


@Composable
internal fun DirectionChoiceCardRow(
  group: OffRoadDirectionGroup,
  index: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()
  val isDark = LocalGlassConfig.current.isDark

  Surface(
    onClick = {
      TouchTelemetry.recordControlHandled("offroad_direction_$index")
      onClick()
    },
    interactionSource = interactionSource,
    shape = HudShape.sm,
    color = Color.Transparent,
    modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = hudTouch(48.dp)).testTag("offroad_direction_$index"),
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
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = stringResource(R.string.offroad_direction_format, group.compassCardinal, group.travelBearingDeg.roundToInt()),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(R.string.offroad_direction_features_format, group.features.size),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
internal fun SmallCardActionChip(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val fg = MaterialTheme.colorScheme.onPrimaryContainer
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()

  Button(
    onClick = {
      TouchTelemetry.recordControlHandled(if (label.isEmpty()) "offroad_flip_direction_button" else "offroad_clear_button")
      onClick()
    },
    interactionSource = interactionSource,
    shape = CircleShape,
    colors =
      ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = fg,
      ),
    elevation = null,
    contentPadding = PaddingValues(0.dp),
    modifier = modifier.defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(36.dp)).heightIn(max = hudTouch(40.dp)),
  ) {
    GlassSurface(
      shape = CircleShape,
      isLighterInner = true,
      withShadow = false,
      tintOverlay =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (pressed) 0.94f else 0.72f),
      modifier =
        Modifier
          .innerPressScale(interactionSource)
          .border(1.dp, fg.copy(alpha = HudAlpha.medium), CircleShape),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = label.ifEmpty { null },
          tint = fg,
          modifier = Modifier.size(13.dp),
        )
        if (label.isNotEmpty()) {
          Text(
            text = label,
            color = fg,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
internal fun offRoadSideText(side: OffRoadSide): String =
  when (side) {
    OffRoadSide.AHEAD -> stringResource(R.string.dir_ahead)
    OffRoadSide.LEFT -> stringResource(R.string.dir_left)
    OffRoadSide.RIGHT -> stringResource(R.string.dir_right)
    OffRoadSide.BEHIND -> stringResource(R.string.dir_behind)
  }

@Composable
internal fun FeatureSwitcherChips(
  features: List<RoadFeature>,
  selectedIndex: Int?,
  onSelectFeature: (Int) -> Unit,
) {
  if (features.size <= 1) return
  val isDark = LocalGlassConfig.current.isDark
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    features.take(4).forEach { feat ->
      val isSelected = feat.index == selectedIndex
      val pinColor = RoadColors.pinColorForIndex(feat.index)
      val interactionSource = rememberPressHapticInteractionSource()
      val pressed by interactionSource.collectIsPressedAsState()

      Button(
        onClick = {
          TouchTelemetry.recordControlHandled("feature_chip_${feat.index}")
          onSelectFeature(feat.index)
        },
        interactionSource = interactionSource,
        shape = CircleShape,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
          ),
        elevation = null,
        contentPadding = PaddingValues(0.dp),
        modifier =
          Modifier
            .defaultMinSize(minWidth = hudTouch(40.dp), minHeight = hudTouch(36.dp))
            .size(width = hudTouch(40.dp), height = hudTouch(36.dp))
            .testTag("feature_chip_${feat.index}"),
      ) {
        if (isSelected) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .innerPressScale(interactionSource)
                .clip(CircleShape)
                .background(
                  if (pressed) pinColor.copy(alpha = 0.88f) else pinColor,
                  CircleShape,
                ),
            contentAlignment = Alignment.Center,
          ) {
            Text(text = "${feat.index}", color = Color.White, fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
          }
        } else {
          GlassSurface(
            shape = CircleShape,
            isLighterInner = true,
            withShadow = false,
            tintOverlay =
              if (pressed) {
                HudColors.forDark(isDark).fillSelected
              } else Color.Transparent,
            modifier = Modifier.fillMaxSize().innerPressScale(interactionSource),
          ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              Text(
                text = "${feat.index}",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun PortraitBranchRow(
  branch: RoadBranch,
  featureIndex: Int,
  parentType: FeatureType,
  staggerOffsetMeters: Double? = null,
  frontageSide: RelativeDirection? = null,
  lanes: List<Lane> = emptyList(),
  unitSystem: UnitSystem = UnitSystem.METRIC,
  isExpanded: Boolean,
  isFoundHighlight: Boolean = false,
  isSelectedForSimulation: Boolean = false,
  onClickForSimulation: (() -> Unit)? = null,
) {
  val roadColors = LocalRoadColors.current
  val isDark = LocalGlassConfig.current.isDark
  val badgeColor = RoadColors.pinColorForIndex(featureIndex)
  val rawDirLabel = relativeDirText(branch.relativeDirection)
  val baseDirLabel =
    if (branch.isAcrossMedian) stringResource(R.string.dir_across_median_format, rawDirLabel)
    else rawDirLabel
  val dirLabel =
    branch.thenDirection?.let { stringResource(R.string.dir_then_format, baseDirLabel, relativeDirText(it)) }
      ?: baseDirLabel
  val classIcon = branchRoadClassIcon(branch.osmTags.highway)
  val (statusWord, statusIcon, statusFg, statusBg) = branchStatusVisuals(branch.status)
  val isLink = branch.osmTags.highway?.lowercase()?.endsWith("_link") == true
  val isRoadWorksBranch =
    parentType == FeatureType.ROAD_WORKS ||
      branch.osmTags.highway?.lowercase() == "construction" ||
      branch.osmTags.access?.lowercase() == "no"

  val borderMod =
    when {
      isFoundHighlight -> Modifier.border(2.dp, RoadColors.PinPurple, HudShape.sm)
      isSelectedForSimulation -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, HudShape.sm)
      else -> Modifier
    }

  val rowContent: @Composable (Modifier, Color) -> Unit = { innerMod, pressedTint ->
    GlassSurface(
      shape = HudShape.sm,
      isLighterInner = true,
      withShadow = false,
      tintOverlay = pressedTint,
      modifier = innerMod.fillMaxWidth().then(borderMod),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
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
                .padding(horizontal = 5.dp, vertical = 1.dp),
          ) {
            Text(text = branch.badgeId, color = Color.White, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
          }
          Icon(
            imageVector = classIcon,
            contentDescription = branch.osmTags.highway ?: "road",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = dirLabel,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!branch.osmTags.tunnel.isNullOrBlank() && branch.osmTags.tunnel != "no") {
            Text(
              text = stringResource(R.string.feature_tunnel),
              fontSize = hudSp(HudType.caption.fontSize, HudRole.SECONDARY),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Box(modifier = Modifier.weight(1f)) {
            BilingualNameStack(
              name = branch.name,
              fallbackText = stringResource(R.string.unnamed_branch),
              arabicFontSize = 14.sp,
              englishFontSize = 13.sp,
              maxLinesPerScript = 2,
            )
          }
          Text(
            text = formatRoadDistance(branch.distanceMeters, unitSystem),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }

        LaneStrip(lanes = lanes, dir = branch.relativeDirection)

        if (parentType == FeatureType.ON_RAMP && isLink) {
          val joinText =
            when (branch.relativeDirection) {
              RelativeDirection.LEFT -> stringResource(R.string.ramp_joins_from_left)
              RelativeDirection.RIGHT -> stringResource(R.string.ramp_joins_from_right)
              RelativeDirection.AHEAD -> stringResource(R.string.feature_on_ramp)
            }
          Text(
            text = joinText,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        } else if (parentType == FeatureType.MERGE && !isLink) {
          val targetName =
            branch.name.primaryText ?: branch.name.ref ?: unnamedRoadWithClassText(branch.osmTags.highway)
          Text(
            text = stringResource(R.string.merge_into_format, isolateRefsForBidi(targetName)),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        } else if (parentType == FeatureType.STAGGERED_JUNCTION && staggerOffsetMeters != null && branch.badgeId == "1A") {
          Text(
            text = stringResource(R.string.staggered_offset_format, formatRoadDistance(staggerOffsetMeters, unitSystem)),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        } else if (parentType == FeatureType.MEDIAN_OPENING) {
          Text(
            text = stringResource(R.string.median_opening_subtitle),
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        } else if (parentType == FeatureType.FRONTAGE_ROAD) {
          val side = frontageSide ?: branch.relativeDirection
          val label =
            if (side == RelativeDirection.LEFT) stringResource(R.string.frontage_road_left)
            else stringResource(R.string.frontage_road_right)
          Text(
            text = label,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }

        if (branch.leadsTo != null || isExpanded) {
          val leadsText =
            if (branch.leadsTo != null) {
              stringResource(R.string.leads_to_format, isolateRefsForBidi(branch.leadsTo))
            } else {
              stringResource(R.string.leads_to_unknown)
            }
          Text(
            text = leadsText,
            fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        // Open / Blocked / Unverified keep SOLID tinted fills with 1dp border at 30%
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier =
              Modifier
                .clip(CircleShape)
                .background(statusBg)
                .border(1.dp, statusFg.copy(alpha = HudAlpha.medium), CircleShape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(imageVector = statusIcon, contentDescription = statusWord, tint = statusFg, modifier = Modifier.size(11.dp))
            Text(text = statusWord, color = statusFg, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Bold)
          }
          if (branch.status == BranchStatus.BLOCKED) {
            Text(
              text =
                if (isRoadWorksBranch) stringResource(R.string.branch_blocked_road_works)
                else stringResource(R.string.branch_blocked_reason),
              color = roadColors.blockedText,
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              fontWeight = FontWeight.Medium,
            )
          }
          if (isFoundHighlight) {
            Box(
              modifier =
                Modifier
                  .clip(CircleShape)
                  .background(RoadColors.PinPurple)
                  .padding(horizontal = 6.dp, vertical = 2.dp)
                  .testTag("found_match_badge"),
            ) {
              Text(
                text = stringResource(R.string.found_match_badge),
                color = Color.White,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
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
                  .padding(horizontal = 6.dp, vertical = 2.dp)
                  .testTag("sim_branch_badge_${branch.badgeId}"),
            ) {
              Text(
                text = stringResource(R.string.sim_branch_selected),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
                fontWeight = FontWeight.SemiBold,
              )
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
    Surface(
      onClick = {
        TouchTelemetry.recordControlHandled("branch_row_${branch.badgeId}")
        onClickForSimulation()
      },
      interactionSource = interactionSource,
      shape = HudShape.sm,
      color = Color.Transparent,
      modifier = Modifier.fillMaxWidth().testTag("branch_row_${branch.badgeId}"),
    ) {
      rowContent(Modifier.innerPressScale(interactionSource), tint)
    }
  } else {
    rowContent(Modifier.testTag("branch_row_${branch.badgeId}"), Color.Transparent)
  }
}


@Composable
internal fun NonBranchingDetailRow(
  feature: RoadFeature,
  unitSystem: UnitSystem = UnitSystem.METRIC,
) {
  val roadColors = LocalRoadColors.current
  val displayType = feature.effectiveDisplayType()
  val subtitle =
    when (displayType) {
      FeatureType.OVERPASS_ABOVE -> stringResource(R.string.overpass_above_subtitle)
      FeatureType.UNDERPASS_BELOW -> stringResource(R.string.underpass_below_subtitle)
      FeatureType.ROAD_WORKS -> stringResource(R.string.branch_blocked_road_works)
      FeatureType.MEDIAN_OPENING -> stringResource(R.string.median_opening_subtitle)
      FeatureType.FRONTAGE_ROAD ->
        if (feature.frontageSide == RelativeDirection.LEFT) stringResource(R.string.frontage_road_left)
        else stringResource(R.string.frontage_road_right)
      FeatureType.STAGGERED_JUNCTION ->
        feature.staggerOffsetMeters?.let { stringResource(R.string.staggered_offset_format, formatRoadDistance(it, unitSystem)) }
      FeatureType.SHARP_CURVE, FeatureType.HAIRPIN ->
        if (feature.curveAngleDeg != null && feature.curveRadiusMeters != null) {
          val dirWord = relativeDirText(feature.curveDirection ?: RelativeDirection.AHEAD)
          stringResource(R.string.curve_arc_label_format, dirWord, feature.curveAngleDeg.toInt(), feature.curveRadiusMeters.toInt())
        } else {
          null
        }
      FeatureType.WINDING_ROAD ->
        if (feature.windingCurveCount != null && feature.curveAngleDeg != null) {
          stringResource(R.string.winding_road_subtitle_format, feature.windingCurveCount, feature.curveAngleDeg.toInt())
        } else {
          null
        }
      else -> null
    }
  val fallbackName = subtitle ?: featureTypeTitle(displayType)

  GlassSurface(
    shape = HudShape.sm,
    isLighterInner = true,
    withShadow = false,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        BilingualNameStack(
          name = BilingualName.fromOsmTags(feature.osmTags),
          fallbackText = fallbackName,
          arabicFontSize = 16.sp,
          englishFontSize = 14.sp,
          maxLinesPerScript = 2,
          modifier = Modifier.weight(1f),
        )
        if (feature.curveAngleDeg != null && feature.curveRadiusMeters != null && displayType != FeatureType.WINDING_ROAD) {
          Text(
            text = "${feature.curveAngleDeg.toInt()}° · R ${feature.curveRadiusMeters.toInt()}m",
            fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
      if (subtitle != null && BilingualName.fromOsmTags(feature.osmTags).hasAny) {
        Text(
          text = subtitle,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), maxLines = HudLimits.maxLinesPerItem, overflow = TextOverflow.Ellipsis,
          fontWeight = FontWeight.Medium,
          color = if (feature.type == FeatureType.ROAD_WORKS) roadColors.blockedText else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

internal fun branchRoadClassIcon(highway: String?) =
  when (highway?.lowercase()) {
    "motorway", "trunk", "primary" -> Icons.Default.DirectionsCar
    "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link" -> Icons.AutoMirrored.Filled.AltRoute
    "secondary", "tertiary" -> Icons.Default.Directions
    "service", "track" -> Icons.Default.SwapHoriz
    else -> Icons.Default.Home
  }

private fun laneGlyph(a: LaneArrow): String =
  when (a) {
    LaneArrow.LEFT -> "\u2190"
    LaneArrow.SLIGHT_LEFT, LaneArrow.MERGE_LEFT -> "\u2196"
    LaneArrow.THROUGH -> "\u2191"
    LaneArrow.SLIGHT_RIGHT, LaneArrow.MERGE_RIGHT -> "\u2197"
    LaneArrow.RIGHT -> "\u2192"
    LaneArrow.REVERSE -> "\u21A9"
    LaneArrow.NONE -> "\u00B7"
  }

/** Compact per-lane arrows, left to right as on the road (forced LTR so RTL locales do not mirror lanes). Nothing when [lanes] is empty. */
@Composable
internal fun LaneStrip(lanes: List<Lane>, dir: RelativeDirection) {
  if (lanes.isEmpty()) return
  val serving = lanes.count { it.serves(dir) }
  val desc = stringResource(R.string.lane_guidance_desc, lanes.size, serving)
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(
      modifier = Modifier.semantics { contentDescription = desc },
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      lanes.forEach { lane ->
        val on = lane.serves(dir)
        Box(
          modifier =
            Modifier
              .clip(HudShape.pill)
              .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
              .padding(horizontal = 4.dp, vertical = 1.dp),
        ) {
          Text(
            text = lane.arrows.joinToString("") { laneGlyph(it) },
            fontSize = hudSp(HudType.caption.fontSize, HudRole.SECONDARY),
            fontWeight = FontWeight.Bold,
            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
