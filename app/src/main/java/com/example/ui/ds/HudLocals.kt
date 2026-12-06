package com.example.ui.ds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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

/** Min touch target for the size class: 48 / 56 / 64 dp. */
val HudSizeClass.minTouch: Dp get() = minTouchDp.dp

/** Scales a HUD-role style (size and line height) for the current size class. Not applied anywhere yet. */
@Composable
fun TextStyle.hudScaled(): TextStyle {
  val s = LocalHudSizeClass.current.textScale
  return copy(fontSize = fontSize * s, lineHeight = lineHeight * s)
}
