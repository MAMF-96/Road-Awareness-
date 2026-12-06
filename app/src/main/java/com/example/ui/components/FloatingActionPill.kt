package com.example.ui.components

import com.example.ui.ds.HudAlpha
import com.example.ui.ds.hudGap
import com.example.ui.ds.HudColors
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudSp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.annotation.PluralsRes
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.theme.RoadColors

/**
 * Floating bottom glass pill: strictly 3 Material3 buttons (Search, Recenter, Settings).
 */
@Composable
fun FloatingActionPill(
  showLabels: Boolean,
  isFollowingUser: Boolean,
  onSearchClick: () -> Unit,
  onRecenterClick: () -> Unit,
  onSettingsClick: () -> Unit,
  modifier: Modifier = Modifier,
  buttonSize: Dp = 48.dp,
  /** Area exits entry; the button is hidden when null. */
  onAreaClick: (() -> Unit)? = null,
  /** Follow-zoom trim shown in the long-press slider; the slider is disabled when [onZoomTrimChange] is null. */
  zoomTrim: Double = 0.0,
  onZoomTrimChange: ((Double) -> Unit)? = null,
) {
  val minSize = hudTouch(maxOf(buttonSize, 48.dp))
  var showZoom by remember { mutableStateOf(false) }
  // Auto-hide ~4 s after the last slider change (key = trim restarts the timer).
  LaunchedEffect(showZoom, zoomTrim) {
    if (showZoom) {
      delay(4_000)
      showZoom = false
    }
  }
  GlassSurface(
    modifier = modifier.testTag("bottom_action_pill"),
    shape = CircleShape,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
      horizontalArrangement = Arrangement.spacedBy(hudGap(4.dp)),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PillActionButton(
        icon = Icons.Default.Search,
        label = stringResource(R.string.action_search),
        showLabel = showLabels,
        active = false,
        buttonSize = minSize,
        testTag = "pill_search_button",
        onClick = onSearchClick,
      )
      PillActionButton(
        icon = Icons.Default.MyLocation,
        label = stringResource(R.string.action_recenter),
        showLabel = showLabels,
        active = isFollowingUser,
        buttonSize = minSize,
        stateDescription =
          stringResource(if (isFollowingUser) R.string.recenter_state_following else R.string.recenter_state_free),
        testTag = "pill_recenter_button",
        onClick = onRecenterClick,
        onLongClick = if (onZoomTrimChange != null) ({ showZoom = !showZoom }) else null,
      )
      PillActionButton(
        icon = Icons.Default.Settings,
        label = stringResource(R.string.action_settings),
        showLabel = showLabels,
        active = false,
        buttonSize = minSize,
        testTag = "pill_settings_button",
        onClick = onSettingsClick,
      )
      if (onAreaClick != null) {
        PillActionButton(
          icon = Icons.Default.Explore,
          label = stringResource(R.string.area_analyze),
          showLabel = showLabels,
          active = false,
          buttonSize = minSize,
          testTag = "pill_area_button",
          onClick = onAreaClick,
        )
      }
      if (showZoom && onZoomTrimChange != null) {
        val h = with(androidx.compose.ui.platform.LocalDensity.current) { (minSize + 16.dp).roundToPx() }
        Popup(
          alignment = Alignment.TopCenter,
          offset = IntOffset(0, -h),
          onDismissRequest = { showZoom = false },
          properties = PopupProperties(focusable = true),
        ) {
          FollowZoomCard(zoomTrim, onZoomTrimChange)
        }
      }
    }
  }
}

@Composable
private fun FollowZoomCard(trim: Double, onChange: (Double) -> Unit) {
  val label = stringResource(R.string.follow_zoom_label)
  GlassSurface(shape = HudShape.md, modifier = Modifier.testTag("follow_zoom_card")) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp).widthIn(max = 320.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Slider(
        value = trim.toFloat(),
        onValueChange = { onChange((Math.round(it * 4f) / 4.0).coerceIn(ZOOM_TRIM_MIN, ZOOM_TRIM_MAX)) },
        valueRange = ZOOM_TRIM_MIN.toFloat()..ZOOM_TRIM_MAX.toFloat(),
        steps = ((ZOOM_TRIM_MAX - ZOOM_TRIM_MIN) * 4).toInt() - 1, // 0.25 steps
        modifier =
          Modifier.weight(1f).defaultMinSize(minHeight = hudTouch(48.dp)).testTag("follow_zoom_slider")
            .semantics { contentDescription = label },
      )
      Text(
        text = String.format(java.util.Locale.US, "%+.2f", trim),
        fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 6.dp).testTag("follow_zoom_value"),
      )
      TextButton(
        onClick = { onChange(0.0) },
        modifier = Modifier.defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(48.dp)).testTag("follow_zoom_reset"),
      ) { Text(stringResource(R.string.follow_zoom_reset)) }
    }
  }
}

// Same bounds as RoadAwarenessViewModel.updateChaseCameraTuning / SettingsDataStore (-2.0..1.0).
private const val ZOOM_TRIM_MIN = -3.0
private const val ZOOM_TRIM_MAX = 3.0

/** Floating Pins button with count badge at map's edge (visible only when pinCount > 0). */
@Composable
fun FloatingPinsButton(pinCount: Int, onClick: () -> Unit, modifier: Modifier = Modifier) =
  FloatingCountButton(
    count = pinCount,
    icon = Icons.Default.Place,
    pluralsRes = R.plurals.floating_pins_count_desc,
    color = RoadColors.PinPurple,
    tag = "floating_pins",
    onClick = onClick,
    modifier = modifier,
  )

/** Floating Trip history button with trip-count badge (visible only when tripCount > 0). */
@Composable
fun FloatingTripsButton(tripCount: Int, onClick: () -> Unit, modifier: Modifier = Modifier) =
  FloatingCountButton(
    count = tripCount,
    icon = Icons.Default.History,
    pluralsRes = R.plurals.floating_trips_count_desc,
    color = RoadColors.Primary,
    tag = "floating_trips",
    onClick = onClick,
    modifier = modifier,
  )

@Composable
private fun FloatingCountButton(
  count: Int,
  icon: ImageVector,
  @PluralsRes pluralsRes: Int,
  color: Color,
  tag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (count <= 0) return
  val description = LocalContext.current.resources.getQuantityString(pluralsRes, count, count)
  val glass = LocalGlassConfig.current
  val interactionSource = rememberPressHapticInteractionSource()
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressTint =
    if (isPressed) {
      HudColors.forDark(glass.isDark).onSurface.copy(alpha = HudAlpha.subtle)
    } else {
      Color.Transparent
    }

  Box(modifier = modifier) {
    Button(
      onClick = {
        TouchTelemetry.recordControlHandled("${tag}_button")
        onClick()
      },
      shape = CircleShape,
      interactionSource = interactionSource,
      colors = ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = color,
      ),
      elevation = null,
      contentPadding = PaddingValues(0.dp),
      modifier =
        Modifier
          .defaultMinSize(minWidth = hudTouch(48.dp), minHeight = hudTouch(48.dp))
          .size(hudTouch(48.dp))
          .semantics { contentDescription = description }
          .testTag("${tag}_button"),
    ) {
      GlassSurface(
        shape = CircleShape,
        tintOverlay = pressTint,
        modifier = Modifier.fillMaxSize().innerPressScale(interactionSource),
      ) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(24.dp),
          )
        }
      }
    }

    Box(
      modifier =
        Modifier
          .align(Alignment.TopEnd)
          .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
          .clip(CircleShape)
          .background(color)
          .border(1.5.dp, Color.White, CircleShape)
          .padding(horizontal = 5.dp, vertical = 1.dp)
          .testTag("${tag}_badge")
          .clearAndSetSemantics {}, // the button already announces "<name>, <count>"
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = if (count > 99) "99+" else "$count",
        color = Color.White,
        fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PillActionButton(
  icon: ImageVector,
  label: String,
  showLabel: Boolean,
  active: Boolean,
  buttonSize: Dp,
  testTag: String,
  onClick: () -> Unit,
  stateDescription: String? = null,
  onLongClick: (() -> Unit)? = null,
) {
  val glass = LocalGlassConfig.current
  val interactionSource = rememberPressHapticInteractionSource()
  val isPressed by interactionSource.collectIsPressedAsState()

  val bg =
    when {
      active && isPressed ->
        if (glass.isDark) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 1f)
        else RoadColors.Primary.copy(alpha = 0.88f)
      active ->
        if (glass.isDark) MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (glass.reduceTransparency) 1f else 0.88f)
        else RoadColors.Primary
      isPressed -> HudColors.forDark(glass.isDark).onSurface.copy(alpha = HudAlpha.subtle)
      else -> Color.Transparent
    }
  val borderColor =
    if (active) {
      if (glass.isDark) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else HudColors.Light.accent.copy(alpha = HudAlpha.medium)
    } else {
      Color.Transparent
    }
  val fg =
    if (active) {
      if (glass.isDark) MaterialTheme.colorScheme.primary else Color.White
    } else {
      MaterialTheme.colorScheme.onSurface
    }

  Button(
    onClick = {
      TouchTelemetry.recordControlHandled(testTag)
      onClick()
    },
    shape = CircleShape,
    interactionSource = interactionSource,
    colors = ButtonDefaults.buttonColors(
      containerColor = Color.Transparent,
      contentColor = fg,
    ),
    elevation = null,
    contentPadding = PaddingValues(0.dp),
    modifier =
      Modifier
        .defaultMinSize(minWidth = buttonSize, minHeight = buttonSize)
        .height(buttonSize)
        .widthIn(min = buttonSize)
        .then(if (stateDescription != null) Modifier.semantics { this.stateDescription = stateDescription } else Modifier)
        .testTag(testTag),
  ) {
    Row(
      modifier =
        Modifier
          .innerPressScale(interactionSource)
          .then(
            // Inner target wins the touch over Button's own click, so tap + long-press both route here.
            if (onLongClick != null) {
              Modifier.combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { TouchTelemetry.recordControlHandled(testTag); onClick() },
                onLongClick = onLongClick,
              )
            } else Modifier,
          )
          .height(buttonSize)
          .widthIn(min = buttonSize)
          .clip(CircleShape)
          .background(bg, CircleShape)
          .then(
            if (borderColor != Color.Transparent) Modifier.border(BorderStroke(1.dp, borderColor), CircleShape)
            else Modifier,
          )
          .padding(horizontal = if (showLabel) 14.dp else 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = fg,
        modifier = Modifier.size(22.dp),
      )
      if (showLabel) {
        Text(
          text = label,
          color = fg,
          fontSize = hudSp(HudType.subheadline.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.padding(start = 6.dp),
        )
      }
    }
  }
}
