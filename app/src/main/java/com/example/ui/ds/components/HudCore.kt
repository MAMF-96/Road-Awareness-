package com.example.ui.ds.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudLimits
import com.example.ui.ds.HudMaterial
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSizeClass
import com.example.ui.ds.HudSpace
import com.example.ui.ds.HudType
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.minTouch
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalGlassConfig

// ---------------------------------------------------------------- shared plumbing

/** Colour roles for the current day/night mode (follows [LocalGlassConfig]). */
@Composable
fun hudColors(): HudColors = HudColors.forDark(LocalGlassConfig.current.isDark)

/** True while a driving-locked sheet is on screen: input components render disabled (see [HudSheet]). */
val LocalHudInputsLocked = staticCompositionLocalOf { false }

/** Map/dim scrim. Neutral black is intentional; not theme-dependent. */
internal val HudScrim = Color.Black.copy(alpha = HudAlpha.medium)

enum class HudMaterialKind { AUTO, GLASS, SOLID }

enum class HudStatus { NEUTRAL, SELECTED, DANGER, WARNING, SUCCESS }

internal fun HudColors.statusColor(s: HudStatus): Color =
  when (s) {
    HudStatus.NEUTRAL -> onSurfaceSecondary
    HudStatus.SELECTED -> accent
    HudStatus.DANGER -> danger
    HudStatus.WARNING -> warning
    HudStatus.SUCCESS -> success
  }

/** Glass in phone/tablet, solid surface in car (or when forced). */
@Composable
fun HudSurface(
  modifier: Modifier = Modifier,
  shape: Shape = HudShape.md,
  material: HudMaterialKind = HudMaterialKind.AUTO,
  content: @Composable BoxScope.() -> Unit,
) {
  val sc = LocalHudSizeClass.current
  val solid =
    when (material) {
      HudMaterialKind.AUTO -> HudMaterial.solidForCar(sc)
      HudMaterialKind.GLASS -> false
      HudMaterialKind.SOLID -> true
    }
  if (solid) {
    Box(modifier.clip(shape).background(hudColors().surface, shape), content = content)
  } else {
    GlassSurface(modifier = modifier, shape = shape, content = content)
  }
}

/** Click target that never drops below the size-class minimum. */
@Composable
internal fun Modifier.hudTarget(): Modifier {
  val m = LocalHudSizeClass.current.minTouch
  return defaultMinSize(minWidth = m, minHeight = m)
}

// ---------------------------------------------------------------- haptics

/** tap / selection / confirm feedback; no-ops when [enabled] is false. */
class HudHaptics(private val feedback: HapticFeedback, private val enabled: Boolean) {
  fun tap() { if (enabled) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
  fun selection() { if (enabled) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
  fun confirm() { if (enabled) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
}

@Composable
fun rememberHudHaptics(enabled: Boolean = true): HudHaptics {
  val fb = LocalHapticFeedback.current
  return remember(fb, enabled) { HudHaptics(fb, enabled) }
}

// ---------------------------------------------------------------- text

enum class HudTextRole(internal val style: TextStyle) {
  LARGE_TITLE(HudType.largeTitle),
  TITLE(HudType.title),
  HEADLINE(HudType.headline),
  BODY(HudType.body),
  CALLOUT(HudType.callout),
  SUBHEADLINE(HudType.subheadline),
  FOOTNOTE(HudType.footnote),
  CAPTION(HudType.caption),
}

/** Role style scaled for the size class, never below its glance floor. */
internal fun TextStyle.scaledFor(sc: HudSizeClass): TextStyle {
  val size = hudTextSp(fontSize.value, sc)
  val k = size / fontSize.value
  return copy(fontSize = size.sp, lineHeight = lineHeight * k)
}

@Composable
fun HudText(
  text: String,
  modifier: Modifier = Modifier,
  role: HudTextRole = HudTextRole.BODY,
  color: Color = Color.Unspecified,
  maxLines: Int = HudLimits.maxLinesPerItem,
  textAlign: TextAlign = TextAlign.Start,
  weight: FontWeight? = null,
) {
  val sc = LocalHudSizeClass.current
  val c = if (color == Color.Unspecified) hudColors().onSurface else color
  var style = role.style.scaledFor(sc).copy(textDirection = TextDirection.Content)
  if (weight != null) style = style.copy(fontWeight = weight)
  androidx.compose.material3.Text(
    text = text,
    modifier = modifier,
    color = c,
    style = style,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    textAlign = textAlign,
  )
}

enum class BilingualOrder { AR_FIRST, EN_FIRST }

enum class BilingualLayout { STACKED, INLINE }

/** Arabic + English name. Blank side is skipped; each side picks its own paragraph direction. */
@Composable
fun HudBilingualName(
  ar: String,
  en: String,
  modifier: Modifier = Modifier,
  order: BilingualOrder = BilingualOrder.AR_FIRST,
  layout: BilingualLayout = BilingualLayout.STACKED,
  primaryRole: HudTextRole = HudTextRole.HEADLINE,
  secondaryRole: HudTextRole = HudTextRole.SUBHEADLINE,
) {
  val c = hudColors()
  val parts =
    (if (order == BilingualOrder.AR_FIRST) listOf(ar, en) else listOf(en, ar)).filter { it.isNotBlank() }
  if (parts.isEmpty()) return
  @Composable
  fun line(i: Int, mod: Modifier) {
    HudText(
      text = parts[i],
      modifier = mod,
      role = if (i == 0) primaryRole else secondaryRole,
      color = if (i == 0) c.onSurface else c.onSurfaceSecondary,
      maxLines = 1,
    )
  }
  when (layout) {
    BilingualLayout.STACKED ->
      Column(modifier, verticalArrangement = Arrangement.spacedBy(HudSpace.xs / 2)) {
        parts.indices.forEach { line(it, Modifier.fillMaxWidth()) }
      }
    BilingualLayout.INLINE ->
      Row(modifier, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm), verticalAlignment = Alignment.CenterVertically) {
        parts.indices.forEach { line(it, Modifier) }
      }
  }
}

// ---------------------------------------------------------------- card / pill / chip

@Composable
fun HudCard(
  modifier: Modifier = Modifier,
  material: HudMaterialKind = HudMaterialKind.AUTO,
  shape: Shape = HudShape.md,
  contentPadding: PaddingValues = PaddingValues(HudSpace.lg),
  content: @Composable () -> Unit,
) {
  HudSurface(modifier, shape, material) { Box(Modifier.padding(contentPadding)) { content() } }
}

@Composable
fun Pill(
  text: String,
  modifier: Modifier = Modifier,
  background: Color = hudColors().onSurface.copy(alpha = HudAlpha.subtle),
  contentColor: Color = hudColors().onSurface,
  role: HudTextRole = HudTextRole.FOOTNOTE,
) {
  Box(
    modifier.clip(HudShape.pill).background(background, HudShape.pill).padding(horizontal = HudSpace.md, vertical = HudSpace.xs),
    contentAlignment = Alignment.Center,
  ) {
    HudText(text, role = role, color = contentColor, maxLines = 1)
  }
}

/** Status chip. Clickable chips grow to the minimum touch target. */
@Composable
fun HudChip(
  text: String,
  modifier: Modifier = Modifier,
  status: HudStatus = HudStatus.NEUTRAL,
  onClick: (() -> Unit)? = null,
) {
  val c = hudColors()
  val fg = c.statusColor(status)
  val haptics = rememberHudHaptics()
  val base =
    if (onClick == null) modifier
    else modifier.hudTarget().clip(HudShape.pill).clickable(role = Role.Button) { haptics.tap(); onClick() }
  Box(base, contentAlignment = Alignment.Center) {
    Pill(text, background = fg.copy(alpha = HudAlpha.subtle), contentColor = fg)
  }
}

// ---------------------------------------------------------------- buttons

enum class HudButtonStyle { FILLED, TINTED, PLAIN }

@Composable
fun HudButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  style: HudButtonStyle = HudButtonStyle.FILLED,
  destructive: Boolean = false,
  enabled: Boolean = true,
  icon: ImageVector? = null,
  /** Replaces [icon] with a small spinner. */
  loading: Boolean = false,
) {
  val c = hudColors()
  val tone = if (destructive) c.danger else c.accent
  val locked = LocalHudInputsLocked.current
  val on = enabled && !locked
  val (bg, fg) =
    when (style) {
      HudButtonStyle.FILLED -> tone to c.surface
      HudButtonStyle.TINTED -> tone.copy(alpha = HudAlpha.subtle) to tone
      HudButtonStyle.PLAIN -> Color.Transparent to tone
    }
  val haptics = rememberHudHaptics()
  Box(
    modifier
      .hudTarget()
      .clip(HudShape.sm)
      .background(if (on) bg else bg.copy(alpha = bg.alpha * HudAlpha.strong), HudShape.sm)
      .clickable(enabled = on, role = Role.Button) { haptics.tap(); onClick() }
      .padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
    contentAlignment = Alignment.Center,
  ) {
    val fgNow = if (on) fg else fg.copy(alpha = HudAlpha.strong)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
      if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = fgNow, strokeWidth = 2.dp)
      else if (icon != null) Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = fgNow)
      HudText(text, role = HudTextRole.HEADLINE, color = fgNow, maxLines = 1, textAlign = TextAlign.Center)
    }
  }
}

@Composable
fun HudIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tinted: Boolean = false,
  enabled: Boolean = true,
) {
  val c = hudColors()
  val sc = LocalHudSizeClass.current
  val haptics = rememberHudHaptics()
  val on = enabled && !LocalHudInputsLocked.current
  Box(
    modifier
      .size(sc.minTouch)
      .clip(HudShape.pill)
      .background(if (tinted) c.accent.copy(alpha = HudAlpha.subtle) else Color.Transparent, HudShape.pill)
      .clickable(enabled = on, role = Role.Button) { haptics.tap(); onClick() },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      icon,
      contentDescription,
      Modifier.size((sc.minTouchDp / 2).dp),
      tint = if (on) (if (tinted) c.accent else c.onSurface) else c.onSurfaceTertiary,
    )
  }
}

// ---------------------------------------------------------------- segmented

/** iOS segmented control. [selectedIndex] is clamped into range. [optionTags] (optional) gives each segment a testTag. */
@Composable
fun Segmented(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  optionTags: List<String>? = null,
) {
  if (options.isEmpty()) return
  val c = hudColors()
  val sel = clampSegment(selectedIndex, options.size)
  val haptics = rememberHudHaptics()
  val on = enabled && !LocalHudInputsLocked.current
  val inner = RoundedCornerShape(percent = 50)
  Row(
    modifier.clip(HudShape.pill).background(c.onSurface.copy(alpha = HudAlpha.faint), HudShape.pill).padding(HudSpace.xs / 2),
    horizontalArrangement = Arrangement.spacedBy(HudSpace.xs / 2),
  ) {
    options.forEachIndexed { i, label ->
      val selected = i == sel
      Box(
        Modifier
          .weight(1f)
          .then(optionTags?.getOrNull(i)?.let { Modifier.testTag(it) } ?: Modifier)
          .hudTarget()
          .clip(inner)
          .background(if (selected) c.accent.copy(alpha = HudAlpha.subtle) else Color.Transparent, inner)
          .selectable(selected = selected, enabled = on, role = Role.Tab) {
            if (!selected) { haptics.selection(); onSelect(i) }
          }
          .padding(horizontal = HudSpace.sm),
        contentAlignment = Alignment.Center,
      ) {
        HudText(
          label,
          role = HudTextRole.CALLOUT,
          color = if (selected) c.accent else c.onSurfaceSecondary,
          weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
          maxLines = 1,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
}
