package com.example.ui.ds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalGlassConfig

/** Defaults = a typical phone, so unprovided trees (previews, tests) behave as PHONE. */
val LocalHudWindow = staticCompositionLocalOf { HudWindow(widthDp = 400, heightDp = 800) }
val LocalHudSizeClass = staticCompositionLocalOf { HudSizeClass.PHONE }

/** Provide at the screen root with the measured window size in dp. */
@Composable
fun ProvideHudWindow(window: HudWindow, content: @Composable () -> Unit) {
  // Car mode: no translucency behind text a driver must read (GlassSurface goes opaque when reduceTransparency).
  val glass = LocalGlassConfig.current
  val solid = HudMaterial.solidForCar(window.sizeClass) && !glass.reduceTransparency
  CompositionLocalProvider(
    LocalHudWindow provides window,
    LocalHudSizeClass provides window.sizeClass,
    LocalGlassConfig provides (if (solid) glass.copy(reduceTransparency = true) else glass),
    content = content,
  )
}

/** Min touch target for the size class: 48 / 64 / 76 dp. */
val HudSizeClass.minTouch: Dp get() = minTouchDp.dp

/** Min gap between adjacent targets: 8 / 8 / 16 dp. */
val HudSizeClass.minSpacing: Dp get() = minSpacingDp.dp

/** Scales a HUD-role style (size and line height) for the current size class, honouring its per-role minimum. PHONE unchanged. */
@Composable
fun TextStyle.hudScaled(role: HudRole): TextStyle {
  val sc = LocalHudSizeClass.current
  val size = sc.glanceSp(fontSize.value, role)
  val k = size / fontSize.value
  return copy(fontSize = size.sp, lineHeight = lineHeight * k)
}

/** Day/night colour roles for the surface being drawn (glass config, so forced-dark chips stay dark). */
@Composable
fun hudColors(): HudColors = HudColors.forDark(LocalGlassConfig.current.isDark)

/** Glance font size for the current size class. PHONE returns [base] unchanged. Composable: use only in composable arg position (e.g. `Text(fontSize = ...)`). */
@Composable
fun hudSp(base: TextUnit, role: HudRole): TextUnit = LocalHudSizeClass.current.glanceSp(base.value, role).sp

/** Line height scaled by the same factor as [hudSp] of [fontBase], so scaled text does not clip. */
@Composable
fun hudLine(fontBase: TextUnit, lineBase: TextUnit, role: HudRole): TextUnit {
  val k = LocalHudSizeClass.current.glanceSp(fontBase.value, role) / fontBase.value
  return (lineBase.value * k).sp
}

/** Touch target: [phoneDp] on PHONE (legacy value kept), the class minimum otherwise (64 / 76 dp). */
@Composable
fun hudTouch(phoneDp: Dp): Dp {
  val sc = LocalHudSizeClass.current
  return if (sc == HudSizeClass.PHONE) phoneDp else maxOf(phoneDp, sc.minTouch)
}

/** Gap between adjacent touch targets: [phoneDp] on PHONE (legacy), at least the class minimum otherwise (8 / 16 dp). */
@Composable
fun hudGap(phoneDp: Dp): Dp {
  val sc = LocalHudSizeClass.current
  return if (sc == HudSizeClass.PHONE) phoneDp else maxOf(phoneDp, sc.minSpacing)
}
