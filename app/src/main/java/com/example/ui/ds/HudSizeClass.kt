package com.example.ui.ds

import kotlin.math.max
import kotlin.math.pow

/** Text roles that carry per-size-class minimums. */
enum class HudRole { DISTANCE, PRIMARY, SECONDARY }

/**
 * Pure (no Compose) so thresholds are JVM-unit-testable.
 *
 * In-car rules follow Google "Design for Driving" / Android Auto app quality guidelines and Apple CarPlay HIG
 * (apps are glanced at, not read; targets are big and sparse). PHONE values are unchanged legacy values.
 *
 * @property minTouchDp Min touch target. Android Auto: 76dp min target on car displays; tablet 64dp; phone 48dp (Material).
 * @property minSpacingDp Min gap between adjacent targets. Material: 8dp; Android Auto: wider spacing (16dp) to avoid mis-taps.
 * @property distanceMinSp Distance/maneuver text. Android Auto navigation templates show the maneuver large (>= 40sp in car).
 * @property primaryMinSp HUD primary text. Android Auto: primary text >= 24sp (car), tablet >= 20sp.
 * @property secondaryMinSp Secondary text. Android Auto/CarPlay: >= 20sp (car), tablet >= 16sp.
 * @property glanceFloorSp Nothing glanceable below this (car: 20sp, per Android Auto text-size guidance).
 */
enum class HudSizeClass(
  val textScale: Float,
  val minTouchDp: Int,
  val minSpacingDp: Int,
  val distanceMinSp: Int,
  val primaryMinSp: Int,
  val secondaryMinSp: Int,
  val glanceFloorSp: Int,
) {
  PHONE(1f, 48, 8, 28, 22, 14, 14),
  TABLET(1.125f, 64, 8, 32, 20, 16, 16),
  CAR_WIDE(1.25f, 76, 16, 40, 24, 20, 20);

  /** Car mode: reduced motion, solid surfaces (see [HudMaterial], [HudMotion]). */
  val isCar: Boolean get() = this == CAR_WIDE

  fun minSp(role: HudRole): Int =
    when (role) {
      HudRole.DISTANCE -> distanceMinSp
      HudRole.PRIMARY -> primaryMinSp
      HudRole.SECONDARY -> max(secondaryMinSp, glanceFloorSp)
    }

  /** Scaled size, never below this class's minimum for [role]. PHONE returns [baseSp] unchanged unless below its floor. */
  fun scaledSp(baseSp: Float, role: HudRole): Float = max(baseSp * textScale, minSp(role).toFloat())

  /** HUD call-site size: PHONE keeps the legacy [baseSp] exactly (no floor lift); TABLET / CAR_WIDE scale via [scaledSp]. */
  fun glanceSp(baseSp: Float, role: HudRole): Float = if (this == PHONE) baseSp else scaledSp(baseSp, role)
}

/** Window size in dp. Thresholds mirror what CompactHud used inline before the design system. */
data class HudWindow(val widthDp: Int, val heightDp: Int) {
  /** Car head units / wide tablets. */
  val wide: Boolean get() = widthDp >= WIDE_MIN_WIDTH_DP
  val bigScreen: Boolean get() = wide && heightDp >= BIG_MIN_HEIGHT_DP
  /** Height below which landscape shows essentials only (1024x600 units at ~480 dp usable). */
  val shortHeight: Boolean get() = heightDp < SHORT_HEIGHT_DP

  val sizeClass: HudSizeClass
    get() =
      when {
        wide -> HudSizeClass.CAR_WIDE
        minOf(widthDp, heightDp) >= TABLET_MIN_SHORT_SIDE_DP -> HudSizeClass.TABLET
        else -> HudSizeClass.PHONE
      }

  companion object {
    const val WIDE_MIN_WIDTH_DP = 960
    const val BIG_MIN_HEIGHT_DP = 600
    const val SHORT_HEIGHT_DP = 520
    const val TABLET_MIN_SHORT_SIDE_DP = 600
  }
}

/** Glanceability limits (Android Auto / CarPlay list and template guidance). */
object HudLimits {
  /** Android Auto and CarPlay lock long lists while driving (~6 items; hard caps 6-12). */
  const val maxListItemsWhileDriving = 6
  /** Android Auto: at most 2 lines per row/card item; truncate with an ellipsis, never marquee. */
  const val maxLinesPerItem = 2
}

object HudMaterial {
  /** Android Auto/CarPlay: no blur or translucency behind text a driver must read; use a solid surface in car mode. */
  fun solidForCar(sizeClass: HudSizeClass): Boolean = sizeClass.isCar
}

object HudMotion {
  /** Android Auto: keep transitions short (<= 200 ms). */
  const val maxDurationMs = 200
  /** Car mode: no decorative animation (functional state changes only). */
  fun reduceMotion(sizeClass: HudSizeClass): Boolean = sizeClass.isCar
}

/** WCAG contrast. Colors are 0xAARRGGBB ints; [bg] is treated as opaque, translucent [fg] is composited over it. */
fun contrastRatio(fg: Int, bg: Int): Double {
  val a = (fg ushr 24 and 0xFF) / 255.0
  fun ch(shift: Int): Double {
    val f = (fg ushr shift and 0xFF) / 255.0
    val b = (bg ushr shift and 0xFF) / 255.0
    val c = f * a + b * (1 - a)
    return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
  }
  val lf = 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
  val lb =
    0.2126 * lum(bg ushr 16 and 0xFF) + 0.7152 * lum(bg ushr 8 and 0xFF) + 0.0722 * lum(bg and 0xFF)
  return (max(lf, lb) + 0.05) / (minOf(lf, lb) + 0.05)
}

private fun lum(c8: Int): Double {
  val c = c8 / 255.0
  return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}
