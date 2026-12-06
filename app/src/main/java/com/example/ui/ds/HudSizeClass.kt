package com.example.ui.ds

/** Pure (no Compose) so thresholds are JVM-unit-testable. */
enum class HudSizeClass(val textScale: Float, val minTouchDp: Int) {
  PHONE(1f, 48),
  TABLET(1.125f, 56),
  CAR_WIDE(1.25f, 64),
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
