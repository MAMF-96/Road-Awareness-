package com.example.ui.ds.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.LocalHudWindow
import com.example.ui.ds.minTouch
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- alert

/** Modal alert. Dismiss button shown only when [dismissText] is given. */
@Composable
fun HudAlert(
  title: String,
  onConfirm: () -> Unit,
  confirmText: String,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  message: String? = null,
  dismissText: String? = null,
  destructive: Boolean = false,
) {
  val w = LocalHudWindow.current
  val maxW = (minOf(w.widthDp, w.heightDp) * 0.9f).dp
  val c = hudColors()
  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    HudSurface(modifier.widthIn(max = maxW).fillMaxWidth(0.9f), HudShape.lg, HudMaterialKind.SOLID) {
      Column(Modifier.padding(HudSpace.lg), verticalArrangement = Arrangement.spacedBy(HudSpace.md)) {
        HudText(title, Modifier.fillMaxWidth(), role = HudTextRole.HEADLINE, maxLines = 3, textAlign = TextAlign.Center)
        if (message != null) {
          HudText(message, Modifier.fillMaxWidth(), role = HudTextRole.SUBHEADLINE, color = c.onSurfaceSecondary, maxLines = 6, textAlign = TextAlign.Center)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LocalHudSizeClass.current.minSpacingDp.dp)) {
          if (dismissText != null) {
            HudButton(dismissText, onDismiss, Modifier.weight(1f), style = HudButtonStyle.TINTED)
          }
          HudButton(confirmText, onConfirm, Modifier.weight(1f), destructive = destructive)
        }
      }
    }
  }
}

// ---------------------------------------------------------------- toast

/** Stateless capsule. Use [HudToastHost] for auto-dismiss. */
@Composable
fun HudToast(
  message: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  val c = hudColors()
  HudSurface(modifier, HudShape.pill, HudMaterialKind.SOLID) {
    Row(
      Modifier.hudTarget().padding(horizontal = HudSpace.lg),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(HudSpace.md),
    ) {
      HudText(message, Modifier.weight(1f, fill = false), role = HudTextRole.CALLOUT, maxLines = 2)
      if (actionLabel != null && onAction != null) {
        HudButton(actionLabel, onAction, style = HudButtonStyle.PLAIN)
      }
    }
  }
}

/** Shows [message] (null = hidden), fades in/out, calls [onTimeout] after [durationMs]. */
@Composable
fun HudToastHost(
  message: String?,
  onTimeout: () -> Unit,
  modifier: Modifier = Modifier,
  durationMs: Long = 4000L,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  val sc = LocalHudSizeClass.current
  var last by remember { mutableStateOf("") }
  if (message != null) last = message
  LaunchedEffect(message) {
    if (message != null) {
      delay(durationMs)
      onTimeout()
    }
  }
  val ms = hudDurationMs(com.example.ui.ds.HudMotion.maxDurationMs, sc)
  AnimatedVisibility(message != null, modifier, enter = fadeIn(tween(ms)), exit = fadeOut(tween(ms))) {
    HudToast(last, actionLabel = actionLabel, onAction = onAction)
  }
}

// ---------------------------------------------------------------- context menu

data class HudMenuItem(
  val label: String,
  val onClick: () -> Unit,
  val icon: ImageVector? = null,
  val destructive: Boolean = false,
  val enabled: Boolean = true,
  val testTag: String? = null,
)

/** Call inside the anchor's Box. Opens below the anchor, flips above when there is no room, clamps to the window. */
@Composable
fun ContextMenu(
  expanded: Boolean,
  onDismiss: () -> Unit,
  items: List<HudMenuItem>,
  modifier: Modifier = Modifier,
) {
  if (!expanded || items.isEmpty()) return
  val c = hudColors()
  val sc = LocalHudSizeClass.current
  val haptics = rememberHudHaptics()
  Popup(popupPositionProvider = BelowAnchor, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
    HudSurface(modifier.widthIn(min = (sc.minTouchDp * 3).dp), HudShape.md, HudMaterialKind.SOLID) {
      Column {
        items.forEach { item ->
          val tone = if (item.destructive) c.danger else c.onSurface
          Row(
            Modifier.fillMaxWidth().hudTarget()
              .then(if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier)
              .clickable(enabled = item.enabled, role = Role.Button) { haptics.tap(); onDismiss(); item.onClick() }
              .padding(horizontal = HudSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HudSpace.md),
          ) {
            HudText(item.label, Modifier.weight(1f), role = HudTextRole.BODY, color = if (item.enabled) tone else c.onSurfaceTertiary, maxLines = 1)
            if (item.icon != null) Icon(item.icon, null, Modifier.size((sc.minTouchDp / 2).dp), tint = if (item.enabled) tone else c.onSurfaceTertiary)
          }
        }
      }
    }
  }
}

private val BelowAnchor =
  object : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
      val x = (if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width)
        .coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
      val below = anchorBounds.bottom
      val y = if (below + popupContentSize.height <= windowSize.height) below else maxOf(0, anchorBounds.top - popupContentSize.height)
      return IntOffset(x, y)
    }
  }

// ---------------------------------------------------------------- slider

/** Slider with a trailing value label; the touch height is at least the size-class minimum. */
@Composable
fun HudSlider(
  value: Float,
  onValueChange: (Float) -> Unit,
  valueLabel: String,
  modifier: Modifier = Modifier,
  valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
  steps: Int = 0,
  enabled: Boolean = true,
  sliderModifier: Modifier = Modifier,
  valueModifier: Modifier = Modifier,
) {
  val c = hudColors()
  val sc = LocalHudSizeClass.current
  val on = enabled && !LocalHudInputsLocked.current
  val haptics = rememberHudHaptics()
  Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.md)) {
    Slider(
      value = value,
      onValueChange = { onValueChange(it) },
      modifier = Modifier.weight(1f).heightIn(min = sc.minTouch).then(sliderModifier),
      enabled = on,
      valueRange = valueRange,
      steps = steps,
      onValueChangeFinished = { haptics.selection() },
      colors = SliderDefaults.colors(
        thumbColor = c.accent,
        activeTrackColor = c.accent,
        inactiveTrackColor = c.onSurfaceTertiary.copy(alpha = HudAlpha.medium),
        disabledThumbColor = c.onSurfaceTertiary,
        disabledActiveTrackColor = c.onSurfaceTertiary,
        disabledInactiveTrackColor = c.onSurfaceTertiary.copy(alpha = HudAlpha.subtle),
      ),
    )
    HudText(valueLabel, Modifier.widthIn(min = (sc.minTouchDp).dp).then(valueModifier), role = HudTextRole.CALLOUT, color = c.onSurfaceSecondary, maxLines = 1, textAlign = TextAlign.End)
  }
}

// ---------------------------------------------------------------- callout

private val PointerShape = GenericShape { size, _ ->
  moveTo(0f, 0f)
  lineTo(size.width, 0f)
  lineTo(size.width / 2f, size.height)
  close()
}

/** Map label bubble with a pointer toward the anchor point below it. Always solid for legibility over the map. */
@Composable
fun Callout(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  status: HudStatus = HudStatus.NEUTRAL,
) {
  val c = hudColors()
  val tone = c.statusColor(status)
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    HudSurface(
      Modifier.border(HudSpace.xs / 2, tone.copy(alpha = HudAlpha.strong), HudShape.md),
      HudShape.md,
      HudMaterialKind.SOLID,
    ) {
      Column(Modifier.padding(horizontal = HudSpace.md, vertical = HudSpace.sm)) {
        HudText(title, role = HudTextRole.CALLOUT, maxLines = 1, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        if (subtitle != null) HudText(subtitle, role = HudTextRole.FOOTNOTE, color = c.onSurfaceSecondary, maxLines = 1)
      }
    }
    Box(Modifier.size(width = HudSpace.lg, height = HudSpace.sm).background(tone.copy(alpha = HudAlpha.strong), PointerShape))
  }
}
