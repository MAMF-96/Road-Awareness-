package com.example.ui.components

import android.content.Context
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudSizeClass
import com.example.ui.ds.HudWindow
import kotlin.math.roundToInt

// Map-side bridge to the design tokens: size class -> px / line scale, token colors -> ARGB / rgba().

/** Size class of the display, from the same dp thresholds the Compose side uses (the map has no Compose locals). */
internal fun hudSizeClassOf(context: Context): HudSizeClass {
  val c = context.resources.configuration
  return HudWindow(c.screenWidthDp, c.screenHeightDp).sizeClass
}

/** Suffix for image ids / cache keys: dark flag + size class. PHONE keeps the legacy "d"/"l" keys. */
internal fun hudThemeKey(isDark: Boolean, sizeClass: HudSizeClass): String =
  (if (isDark) "d" else "l") +
    when (sizeClass) {
      HudSizeClass.PHONE -> ""
      HudSizeClass.TABLET -> "T"
      HudSizeClass.CAR_WIDE -> "C"
    }

/** Uniform bitmap geometry scale (paddings, radii, pin size). 1 on phones. */
internal fun HudSizeClass.geometryScale(): Float = textScale

/** Line widths / circle radii on the map: roads and strokes must read at arm's length in a car. */
internal fun HudSizeClass.lineScale(): Float =
  when (this) {
    HudSizeClass.PHONE -> 1f
    HudSizeClass.TABLET -> 1.2f
    HudSizeClass.CAR_WIDE -> 1.5f
  }

/**
 * Map text size in sp. PHONE returns [baseSp] untouched (owner wants phone callout text as is, so no
 * per-role floor there); other classes scale and honour the class minimum for [role].
 */
internal fun HudSizeClass.mapTextSp(baseSp: Float, role: HudRole): Float =
  if (this == HudSizeClass.PHONE) baseSp else scaledSp(baseSp, role)

/** [mapTextSp] in pixels; [scaledDensity] = density * fontScale. */
internal fun HudSizeClass.mapTextPx(baseSp: Float, role: HudRole, scaledDensity: Float): Float =
  mapTextSp(baseSp, role) * scaledDensity

/** Corner radius in px of a Compose token shape (dp corners). */
internal fun hudCornerPx(shape: CornerBasedShape, density: Float): Float =
  shape.topStart.toPx(Size.Zero, Density(density))

/** MapLibre color string, e.g. "rgba(95,163,255,1)". Alpha is a plain decimal, never scientific notation. */
internal fun Color.toRgba(alpha: Float = this.alpha): String {
  val argb = this.toArgb()
  val r = argb shr 16 and 0xFF
  val g = argb shr 8 and 0xFF
  val b = argb and 0xFF
  val a = ((alpha.coerceIn(0f, 1f) * 1000f).roundToInt() / 1000.0).toString().removeSuffix(".0")
  return "rgba($r,$g,$b,$a)"
}

/** Card fill of every map callout/badge: dark on both map themes, 235/255 opaque (= legacy argb(235,18,24,33)). */
internal fun hudCalloutFillArgb(): Int = HudColors.Dark.surface.copy(alpha = 235f / 255f).toArgb()
