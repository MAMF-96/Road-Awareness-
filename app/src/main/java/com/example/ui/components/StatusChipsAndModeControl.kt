package com.example.ui.components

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/**
 * Floating status chips rendered directly BELOW the top card over the map, only when conditions apply.
 */
@Composable
fun FloatingStatusChipsStrip(
  uiState: RoadHudUiState,
  onGrantLocationClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val acc = uiState.location?.accuracyMeters
  val poorGps =
    uiState.debugPoorGps ||
      (!uiState.hasLocationPermission && !uiState.isMockModeActive) ||
      (!uiState.isMockModeActive && (uiState.location == null || uiState.isGpsSearching)) ||
      (acc != null && acc > 15f && !uiState.isMockModeActive)
  val isOffline = uiState.debugOffline || uiState.showOfflineChipAfter5s
  val showSourceChips = DevMode.isOn && uiState.settings.showDataSourceChips
  val isSlowData = showSourceChips && uiState.showSlowDataChipAfter5s
  val isBasicData = showSourceChips && uiState.isUsingBasicTileData
  val isUpdatingStale = uiState.isUpdatingStaleData && !isOffline && !isSlowData
  // Show "Uncertain" only when it lasts (>= 2.5 s); one-fix wobbles made it blink while driving.
  val rawUncertain = uiState.matchResult.isUncertain
  val sustainedUncertain by androidx.compose.runtime.produceState(initialValue = false, rawUncertain) {
    if (rawUncertain) {
      kotlinx.coroutines.delay(2_500L)
      value = true
    } else {
      value = false
    }
  }
  val isUncertain = uiState.debugUncertain || sustainedUncertain
  val isOffRoad = uiState.offRoadState.isOffRoad

  val hasAny =
    isOffRoad ||
      poorGps ||
      isOffline ||
      (isSlowData && !isOffline) ||
      isUpdatingStale ||
      (isBasicData && !isOffline) ||
      isUncertain

  if (!hasAny) return

  Row(
    modifier = modifier.testTag("floating_status_chips_row"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (isOffRoad) {
      InlineStatusChip(
        icon = Icons.Default.ExploreOff,
        label = stringResource(R.string.status_off_road),
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        modifier = Modifier.testTag("off_road_chip"),
      )
    }

    if (poorGps) {
      val label =
        when {
          !uiState.hasLocationPermission && !uiState.isMockModeActive -> stringResource(R.string.status_gps_denied)
          uiState.debugPoorGps -> stringResource(R.string.gps_accuracy_format, 28)
          acc != null && acc > 15f -> stringResource(R.string.gps_accuracy_format, acc.roundToInt())
          else -> stringResource(R.string.status_gps_searching)
        }
      InlineStatusChip(
        icon = Icons.Default.GpsNotFixed,
        label = label,
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        onClick =
          if (!uiState.hasLocationPermission && !uiState.isMockModeActive) onGrantLocationClick
          else null,
        modifier =
          Modifier.testTag(
            if (!uiState.hasLocationPermission && !uiState.isMockModeActive) "grant_location_chip"
            else "bad_gps_chip",
          ),
      )
    }

    if (isOffline) {
      InlineStatusChip(
        icon = Icons.Default.CloudOff,
        label = stringResource(R.string.status_offline_cached),
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        modifier = Modifier.testTag("offline_chip"),
      )
    }

    if (isSlowData && !isOffline) {
      InlineStatusChip(
        icon = Icons.Default.HourglassTop,
        label = stringResource(R.string.status_slow_data),
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        modifier = Modifier.testTag("slow_data_chip"),
      )
    }

    if (isUpdatingStale) {
      InlineStatusChip(
        icon = Icons.Default.Sync,
        label = stringResource(R.string.status_updating),
        fg = MaterialTheme.colorScheme.primary,
        bg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.testTag("updating_data_chip"),
      )
    }

    if (isBasicData && !isOffline) {
      InlineStatusChip(
        icon = Icons.Default.Info,
        label = stringResource(R.string.status_basic_data),
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        modifier = Modifier.testTag("basic_data_chip"),
      )
    }

    if (isUncertain) {
      InlineStatusChip(
        icon = Icons.Default.Warning,
        label = stringResource(R.string.status_uncertain),
        fg = roadColors.unverifiedText,
        bg = roadColors.unverifiedBg,
        modifier = Modifier.testTag("uncertain_chip"),
      )
    }
  }
}

@Composable
internal fun InlineStatusChip(
  icon: ImageVector,
  label: String,
  fg: Color,
  bg: Color,
  onClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val glass = LocalGlassConfig.current
  val chipBody: @Composable (Modifier, Color) -> Unit = { innerMod, tintOverlay ->
    if (!glass.isDark) {
      GlassSurface(
        shape = CircleShape,
        withShadow = true,
        tintOverlay = bg.copy(alpha = 0.28f).let { base ->
          if (tintOverlay != Color.Transparent) tintOverlay else base
        },
        modifier = innerMod,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(13.dp))
          Text(text = label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
      }
    } else {
      Row(
        modifier =
          innerMod
            .clip(CircleShape)
            .background(if (tintOverlay != Color.Transparent) tintOverlay else bg)
            .border(1.dp, fg.copy(alpha = 0.30f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(13.dp))
        Text(text = label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
      }
    }
  }

  if (onClick != null) {
    val interactionSource = rememberPressHapticInteractionSource()
    val pressed by interactionSource.collectIsPressedAsState()
    val tint = if (pressed) fg.copy(alpha = 0.28f) else Color.Transparent
    Button(
      onClick = {
        TouchTelemetry.recordControlHandled("grant_location_chip")
        onClick()
      },
      interactionSource = interactionSource,
      shape = CircleShape,
      colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = fg),
      elevation = null,
      contentPadding = PaddingValues(0.dp),
      modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
      chipBody(Modifier.innerPressScale(interactionSource), tint)
    }
  } else {
    chipBody(modifier, Color.Transparent)
  }
}

/**
 * Capsule Liquid Glass segmented control (48dp tall) built with a Row of standard Material3 TextButtons.
 */
@Composable
fun CompactModeSegmentedControl(
  selectedMode: TravelMode,
  compactHeight: Dp = 48.dp,
  onSelect: (TravelMode) -> Unit,
  modifier: Modifier = Modifier,
) {
  val glass = LocalGlassConfig.current
  val selectedIndex = if (selectedMode == TravelMode.DRIVING) 0 else 1

  GlassSurface(
    shape = CircleShape,
    isLighterInner = false,
    withShadow = true,
    tintOverlay =
      if (!glass.isDark) RoadColors.LightSegmentedTrack
      else Color.Transparent,
    modifier = modifier.heightIn(min = maxOf(compactHeight, 48.dp)).testTag("mode_segmented_control"),
  ) {
    Box(modifier = Modifier.height(maxOf(compactHeight, 48.dp)).padding(2.dp)) {
      val slotW = 48.dp // icon-only: each option is exactly one minimum touch target wide
      val thumbOffset by animateDpAsState(
        targetValue = if (selectedIndex == 0) 0.dp else slotW,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 900f),
        label = "modeThumbSlide",
      )

      val thumbColor =
        when {
          glass.reduceTransparency -> MaterialTheme.colorScheme.primary
          glass.isDark -> Color.White.copy(alpha = 0.22f)
          else -> RoadColors.Primary // Solid #0A64D8
        }
      val thumbBorder =
        when {
          glass.reduceTransparency -> Color.Transparent
          glass.isDark -> Color.White.copy(alpha = 0.40f)
          else -> Color.Transparent
        }
      val thumbShadowMod =
        if (!glass.isDark) {
          Modifier.shadow(elevation = 3.dp, shape = CircleShape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000))
        } else {
          Modifier
        }

      // Sliding capsule thumb
      Box(
        modifier =
          Modifier
            .offset(x = thumbOffset)
            .width(slotW)
            .fillMaxHeight()
            .then(thumbShadowMod)
            .clip(CircleShape)
            .background(thumbColor, CircleShape)
            .border(1.dp, thumbBorder, CircleShape)
            .testTag("mode_segmented_thumb"),
      )

      Row(
        modifier = Modifier.fillMaxHeight().selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CompactSegmentBtn(
          selected = selectedMode == TravelMode.DRIVING,
          icon = Icons.Default.DirectionsCar,
          label = stringResource(R.string.mode_driving),
          testTag = "mode_driving_button",
          onClick = { onSelect(TravelMode.DRIVING) },
          modifier = Modifier.width(slotW),
        )
        CompactSegmentBtn(
          selected = selectedMode == TravelMode.WALKING,
          icon = Icons.AutoMirrored.Filled.DirectionsWalk,
          label = stringResource(R.string.mode_walking),
          testTag = "mode_walking_button",
          onClick = { onSelect(TravelMode.WALKING) },
          modifier = Modifier.width(slotW),
        )
      }
    }
  }
}

@Composable
internal fun CompactSegmentBtn(
  selected: Boolean,
  icon: ImageVector,
  label: String,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val glass = LocalGlassConfig.current
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()

  val activeFg = Color.White
  val inactiveFg =
    if (glass.isDark) MaterialTheme.colorScheme.onSurfaceVariant
    else RoadColors.LightTextPrimary.copy(alpha = 0.80f)
  val fg by animateColorAsState(
    targetValue = if (selected) activeFg else inactiveFg,
    animationSpec = spring(stiffness = 900f),
    label = "segFg",
  )

  Box(
    modifier =
      modifier
        .fillMaxHeight()
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .clip(CircleShape)
        .background(
          if (pressed) Color.White.copy(alpha = if (selected) 0.14f else 0.10f) else Color.Transparent,
          CircleShape,
        )
        .selectable(
          selected = selected,
          interactionSource = interactionSource,
          indication = null,
          role = Role.RadioButton,
          onClick = {
            TouchTelemetry.recordControlHandled(testTag)
            onClick()
          },
        )
        .semantics { contentDescription = label }
        .testTag(testTag),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = fg,
      modifier = Modifier.size(22.dp).innerPressScale(interactionSource),
    )
  }
}
