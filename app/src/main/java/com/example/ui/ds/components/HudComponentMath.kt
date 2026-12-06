package com.example.ui.ds.components

import com.example.ui.ds.HudMotion
import com.example.ui.ds.HudSizeClass
import com.example.ui.ds.HudWindow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pure helpers behind the components (JVM-testable, no Compose). */

enum class SheetDetent(val fraction: Float) {
  SMALL(0.28f),
  MEDIUM(0.55f),
  LARGE(0.92f),
}

/** Detents a sheet may use; while driving only SMALL (glance-sized, no inputs). */
fun allowedDetents(lockedWhileDriving: Boolean): List<SheetDetent> =
  if (lockedWhileDriving) listOf(SheetDetent.SMALL) else SheetDetent.values().toList()

/** Position after a fling: current + velocity * [lookaheadSec]; then the nearest allowed detent. */
fun snapDetent(
  currentFraction: Float,
  velocityFractionPerSec: Float,
  allowed: List<SheetDetent> = SheetDetent.values().toList(),
  lookaheadSec: Float = 0.2f,
): SheetDetent {
  require(allowed.isNotEmpty()) { "allowed detents must not be empty" }
  val target = currentFraction + velocityFractionPerSec * lookaheadSec
  return allowed.minByOrNull { abs(it.fraction - target) }!!
}

/** Sheet height fraction after a drag of [deltaFraction], clamped to the allowed detent range. */
fun dragFraction(current: Float, deltaFraction: Float, allowed: List<SheetDetent>): Float {
  val lo = allowed.minOf { it.fraction }
  val hi = allowed.maxOf { it.fraction }
  return (current + deltaFraction).coerceIn(lo, hi)
}

/** Selected index clamped into the valid range; -1 for empty. */
fun clampSegment(index: Int, count: Int): Int = if (count <= 0) -1 else index.coerceIn(0, count - 1)

/** Landscape tablet/car: sheet docks to a side panel instead of the bottom. */
fun sheetOnSide(window: HudWindow): Boolean =
  window.sizeClass != HudSizeClass.PHONE && window.widthDp > window.heightDp

/** Side panel width in dp: 40% of the window, kept between 320 and 480. */
fun sidePanelWidthDp(window: HudWindow): Int =
  (window.widthDp * 0.4f).toInt().coerceIn(320, max(320, min(480, window.widthDp)))

/** Text size for a base sp: scaled by class, never below the class glance floor. */
fun hudTextSp(baseSp: Float, sizeClass: HudSizeClass): Float =
  max(baseSp * sizeClass.textScale, sizeClass.glanceFloorSp.toFloat())

/** Animation duration: 0 in car mode, otherwise capped at HudMotion.maxDurationMs. */
fun hudDurationMs(requestedMs: Int, sizeClass: HudSizeClass): Int =
  if (HudMotion.reduceMotion(sizeClass)) 0 else requestedMs.coerceIn(0, HudMotion.maxDurationMs)

/** Slider value to 0..1 fraction (degenerate range gives 0). */
fun sliderFraction(value: Float, min: Float, max: Float): Float =
  if (max <= min) 0f else ((value - min) / (max - min)).coerceIn(0f, 1f)

/** Fraction to value, snapped to [steps] interior stops (0 = continuous). */
fun sliderValue(fraction: Float, min: Float, max: Float, steps: Int = 0): Float {
  val f = fraction.coerceIn(0f, 1f)
  val snapped = if (steps > 0) Math.round(f * (steps + 1)) / (steps + 1f) else f
  return min + (max - min) * snapped
}
