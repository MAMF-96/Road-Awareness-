package com.example.ui.ds.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.minTouch

/** iOS inset-grouped section. Rows pass `divider = false` on the last one. */
@Composable
fun ListSection(
  modifier: Modifier = Modifier,
  header: String? = null,
  footer: String? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  val c = hudColors()
  Column(modifier.fillMaxWidth()) {
    if (header != null) {
      HudText(
        header,
        Modifier.padding(horizontal = HudSpace.lg, vertical = HudSpace.xs),
        role = HudTextRole.FOOTNOTE,
        color = c.onSurfaceSecondary,
      )
    }
    HudSurface(Modifier.fillMaxWidth(), HudShape.md) { Column(Modifier.fillMaxWidth(), content = content) }
    if (footer != null) {
      HudText(
        footer,
        Modifier.padding(horizontal = HudSpace.lg, vertical = HudSpace.xs),
        role = HudTextRole.FOOTNOTE,
        color = c.onSurfaceSecondary,
        maxLines = 4,
      )
    }
  }
}

/**
 * Row: title, optional subtitle, trailing [value], chevron or switch. [switchChecked] != null turns the whole row into a toggle.
 * Row height is at least the size-class touch minimum.
 */
@Composable
fun ListRow(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  value: String? = null,
  chevron: Boolean = false,
  switchChecked: Boolean? = null,
  onSwitchChange: ((Boolean) -> Unit)? = null,
  onClick: (() -> Unit)? = null,
  divider: Boolean = true,
  enabled: Boolean = true,
) {
  val c = hudColors()
  val haptics = rememberHudHaptics()
  val on = enabled && !LocalHudInputsLocked.current
  val rowMod =
    when {
      switchChecked != null && onSwitchChange != null ->
        modifier.toggleable(value = switchChecked, enabled = on, role = Role.Switch) {
          haptics.selection(); onSwitchChange(it)
        }
      onClick != null -> modifier.clickable(enabled = on, role = Role.Button) { haptics.tap(); onClick() }
      else -> modifier
    }
  Column(rowMod.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().hudTarget().padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(HudSpace.md),
    ) {
      Column(Modifier.weight(1f)) {
        HudText(title, role = HudTextRole.BODY, color = if (on) c.onSurface else c.onSurfaceTertiary)
        if (subtitle != null) HudText(subtitle, role = HudTextRole.FOOTNOTE, color = c.onSurfaceSecondary)
      }
      if (value != null) HudText(value, role = HudTextRole.BODY, color = c.onSurfaceSecondary, maxLines = 1)
      if (switchChecked != null) HudSwitch(switchChecked, null, enabled = on)
      if (chevron) {
        Icon(
          Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = null,
          Modifier.size((LocalHudSizeClass.current.minTouchDp / 2).dp),
          tint = c.onSurfaceTertiary,
        )
      }
    }
    if (divider) {
      Box(Modifier.padding(start = HudSpace.lg).fillMaxWidth().height(HudSpace.xs / 4).background(c.separator))
    }
  }
}

/**
 * iOS-style switch sized from the touch minimum. Pass [onCheckedChange] = null when a parent (ListRow) owns the toggle.
 */
@Composable
fun HudSwitch(
  checked: Boolean,
  onCheckedChange: ((Boolean) -> Unit)?,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val c = hudColors()
  val sc = LocalHudSizeClass.current
  val haptics = rememberHudHaptics()
  val on = enabled && !LocalHudInputsLocked.current
  val trackH = (sc.minTouchDp * 0.65f).dp
  val trackW = trackH * 1.65f
  val pad = HudSpace.xs / 2
  val thumb = trackH - pad * 2
  val x by animateDpAsState(if (checked) trackW - thumb - pad else pad, tween(hudDurationMs(HudMotionMs, sc)), label = "switchThumb")
  val track = if (checked) c.accent else c.onSurfaceTertiary.copy(alpha = HudAlpha.medium)
  val base =
    if (onCheckedChange != null) {
      modifier.toggleable(checked, enabled = on, role = Role.Switch) { haptics.selection(); onCheckedChange(it) }
    } else modifier
  Box(base.hudTarget(), contentAlignment = Alignment.Center) {
    Box(
      Modifier.width(trackW).height(trackH).clip(CircleShape)
        .background(if (on) track else track.copy(alpha = track.alpha * HudAlpha.strong), CircleShape),
    ) {
      Box(Modifier.offset(x = x, y = pad).size(thumb).background(c.surface, CircleShape))
    }
  }
}

private const val HudMotionMs = 150

/** Large screen title with an optional trailing action slot. */
@Composable
fun LargeTitle(
  title: String,
  modifier: Modifier = Modifier,
  trailing: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    HudText(title, Modifier.weight(1f), role = HudTextRole.LARGE_TITLE, maxLines = 1)
    trailing?.invoke()
  }
}
