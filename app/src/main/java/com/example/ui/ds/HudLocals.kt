package com.example.ui.ds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Defaults = a typical phone, so unprovided trees (previews, tests) behave as PHONE. */
val LocalHudWindow = staticCompositionLocalOf { HudWindow(widthDp = 400, heightDp = 800) }
val LocalHudSizeClass = staticCompositionLocalOf { HudSizeClass.PHONE }

/** Provide at the screen root with the measured window size in dp. */
@Composable
fun ProvideHudWindow(window: HudWindow, content: @Composable () -> Unit) {
  CompositionLocalProvider(
    LocalHudWindow provides window,
    LocalHudSizeClass provides window.sizeClass,
    content = content,
  )
}

/** Min touch target for the size class: 48 / 64 / 76 dp. */
val HudSizeClass.minTouch: Dp get() = minTouchDp.dp

/** Min gap between adjacent targets: 8 / 8 / 16 dp. */
val HudSizeClass.minSpacing: Dp get() = minSpacingDp.dp

/** Scales a HUD-role style (size and line height) for the current size class, honouring its per-role minimum. Not applied anywhere yet. */
@Composable
fun TextStyle.hudScaled(role: HudRole): TextStyle {
  val sc = LocalHudSizeClass.current
  val size = sc.scaledSp(fontSize.value, role)
  val k = size / fontSize.value
  return copy(fontSize = size.sp, lineHeight = lineHeight * k)
}
