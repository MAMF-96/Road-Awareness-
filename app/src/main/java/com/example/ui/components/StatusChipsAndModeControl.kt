package com.example.ui.components

import com.example.ui.ds.HudElevation
import com.example.ui.ds.HudColors
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.components.rememberHudHaptics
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
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.LocationOff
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

private enum class BannerTone { Neutral, Warning, Error }

/** Offline banner variant: inside a downloaded region the data comes from the map, no action; else offer the download. */
internal enum class OfflineBanner { FROM_DOWNLOADED_MAP, DOWNLOAD_THIS_AREA }

internal fun offlineBannerFor(insideDownloadedRegion: Boolean): OfflineBanner =
  if (insideDownloadedRegion) OfflineBanner.FROM_DOWNLOADED_MAP else OfflineBanner.DOWNLOAD_THIS_AREA

/**
 * ONE status banner under the HUD. Shows only the highest-priority state:
 * no location permission > GPS searching > road data failed > offline > low GPS accuracy > updating
 * (then dev/low-priority states). Stage names are never shown here (DevMode panels only).
 */
@Composable
fun FloatingStatusChipsStrip(
  uiState: RoadHudUiState,
  onGrantLocationClick: () -> Unit,
  modifier: Modifier = Modifier,
  onRetryRoadData: () -> Unit = {},
  onDownloadArea: () -> Unit = {},
  insideOfflineRegion: Boolean = false,
) {
  val acc = uiState.location?.accuracyMeters
  val mock = uiState.isMockModeActive
  val noPermission = !uiState.hasLocationPermission && !mock
  // No fix yet is already said by the header ("Waiting for GPS"); the banner reports only an active GPS search.
  val gpsSearching = !mock && !noPermission && uiState.isGpsSearching
  val lowAccuracy = uiState.debugPoorGps || (acc != null && acc > 15f && !mock)
  val roadFailed = uiState.roadDataFailedStage != null
  val isOffline = uiState.debugOffline || uiState.showOfflineChipAfter5s
  val showSourceChips = DevMode.isOn && uiState.settings.showDataSourceChips
  val isSlowData = showSourceChips && uiState.showSlowDataChipAfter5s
  val isBasicData = showSourceChips && uiState.isUsingBasicTileData
  val isUpdatingStale = uiState.isUpdatingStaleData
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

  val roadColors = LocalRoadColors.current
  val accuracyLabel =
    stringResource(R.string.gps_accuracy_format, if (uiState.debugPoorGps) 28 else (acc ?: 0f).roundToInt())
  val locationNeeded = stringResource(R.string.status_location_needed)
  val grantLabel = stringResource(R.string.action_grant_location)
  val findingGps = stringResource(R.string.status_gps_finding)
  val roadFailedText = stringResource(R.string.status_road_data_failed)
  val retryLabel = stringResource(R.string.action_retry)
  val offlineText = stringResource(R.string.status_offline_cached)
  val offlineBanner = offlineBannerFor(insideOfflineRegion)
  val offlineFromMapText = stringResource(R.string.status_offline_from_map)
  val downloadLabel = stringResource(R.string.action_download_this_area)
  val updatingText = stringResource(R.string.status_updating)
  val slowText = stringResource(R.string.status_slow_data)
  val basicText = stringResource(R.string.status_basic_data)
  val offRoadText = stringResource(R.string.status_off_road)
  val uncertainText = stringResource(R.string.status_uncertain)

  val text: String
  val icon: ImageVector
  val tone: BannerTone
  val tag: String
  var actionLabel: String? = null
  var action: () -> Unit = {}
  when {
    noPermission -> {
      text = locationNeeded; icon = Icons.Default.LocationOff
      tone = BannerTone.Error; tag = "grant_location_chip"
      actionLabel = grantLabel; action = onGrantLocationClick
    }
    gpsSearching -> {
      text = findingGps; icon = Icons.Default.GpsNotFixed
      tone = BannerTone.Warning; tag = "bad_gps_chip"
    }
    roadFailed -> {
      text = roadFailedText; icon = Icons.Default.Warning
      tone = BannerTone.Error; tag = "road_data_failed_chip"
      actionLabel = retryLabel; action = onRetryRoadData
    }
    isOffline -> {
      icon = Icons.Default.CloudOff
      tone = BannerTone.Warning; tag = "offline_chip"
      if (offlineBanner == OfflineBanner.FROM_DOWNLOADED_MAP) {
        text = offlineFromMapText
      } else {
        text = offlineText; actionLabel = downloadLabel; action = onDownloadArea
      }
    }
    lowAccuracy -> {
      text = accuracyLabel; icon = Icons.Default.GpsNotFixed
      tone = BannerTone.Warning; tag = "bad_gps_chip"
    }
    isUpdatingStale -> {
      text = updatingText; icon = Icons.Default.Sync
      tone = BannerTone.Neutral; tag = "updating_data_chip"
    }
    isSlowData -> {
      text = slowText; icon = Icons.Default.HourglassTop
      tone = BannerTone.Neutral; tag = "slow_data_chip"
    }
    isBasicData -> {
      text = basicText; icon = Icons.Default.Info
      tone = BannerTone.Neutral; tag = "basic_data_chip"
    }
    uiState.offRoadState.isOffRoad -> {
      text = offRoadText; icon = Icons.Default.ExploreOff
      tone = BannerTone.Warning; tag = "off_road_chip"
    }
    isUncertain -> {
      text = uncertainText; icon = Icons.Default.Warning
      tone = BannerTone.Warning; tag = "uncertain_chip"
    }
    else -> return
  }
  val fg =
    when (tone) {
      BannerTone.Error -> roadColors.blockedText
      BannerTone.Warning -> roadColors.unverifiedText
      BannerTone.Neutral -> MaterialTheme.colorScheme.onSurface
    }
  val bg =
    when (tone) {
      BannerTone.Error -> roadColors.blockedBg
      BannerTone.Warning -> roadColors.unverifiedBg
      BannerTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant
    }

  // One chip style: 32dp high, 12dp radius, 13sp medium.
  val shape = HudShape.sm
  // Two testTags on one node keep only the outer one, so the row tag lives on a wrapper.
  Box(modifier = modifier.testTag("floating_status_chips_row")) {
  Row(
    modifier =
      Modifier
        .heightIn(min = 32.dp)
        .clip(shape)
        .background(bg)
        .border(1.dp, fg.copy(alpha = HudAlpha.medium), shape)
        .padding(start = 10.dp, end = if (actionLabel != null) 4.dp else 10.dp)
        .testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
    Text(text = text, color = fg, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Medium, maxLines = 1)
    if (actionLabel != null) {
      Box(
        modifier =
          Modifier
            .heightIn(min = hudTouch(48.dp))
            .defaultMinSize(minWidth = hudTouch(48.dp))
            .clickable(role = Role.Button) {
              TouchTelemetry.recordControlHandled("status_banner_action")
              action()
            }
            .padding(horizontal = 8.dp)
            .testTag("status_banner_action"),
        contentAlignment = Alignment.Center,
      ) {
        Text(text = actionLabel, color = fg, fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.Medium, maxLines = 1)
      }
    }
  }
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
    modifier = modifier.heightIn(min = maxOf(compactHeight, hudTouch(48.dp))).testTag("mode_segmented_control"),
  ) {
    Box(modifier = Modifier.height(maxOf(compactHeight, hudTouch(48.dp))).padding(2.dp)) {
      val slotW = hudTouch(48.dp) // icon-only: each option is exactly one minimum touch target wide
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
          Modifier.shadow(elevation = 3.dp, shape = CircleShape, ambientColor = HudElevation.shadow, spotColor = HudElevation.shadow)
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
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val haptics = rememberHudHaptics()

  val activeFg = if (glass.reduceTransparency) MaterialTheme.colorScheme.onPrimary else Color.White // solid thumb is colorScheme.primary
  val inactiveFg =
    HudColors.forDark(glass.isDark).onSurfaceSecondary
  val fg by animateColorAsState(
    targetValue = if (selected) activeFg else inactiveFg,
    animationSpec = spring(stiffness = 900f),
    label = "segFg",
  )

  Box(
    modifier =
      modifier
        .fillMaxHeight()
        .defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(48.dp))
        .clip(CircleShape)
        .background(
          if (pressed) HudColors.forDark(glass.isDark).onSurface.copy(alpha = if (selected) HudAlpha.subtle else HudAlpha.faint) else Color.Transparent,
          CircleShape,
        )
        .selectable(
          selected = selected,
          interactionSource = interactionSource,
          indication = null,
          role = Role.RadioButton,
          onClick = {
            TouchTelemetry.recordControlHandled(testTag)
            if (!selected) haptics.selection()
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
