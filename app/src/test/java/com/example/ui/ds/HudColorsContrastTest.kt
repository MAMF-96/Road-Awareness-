package com.example.ui.ds

import androidx.compose.ui.graphics.toArgb
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RoadSemanticColors
import org.junit.Assert.assertTrue
import org.junit.Test

class HudColorsContrastTest {
  private fun check(name: String, c: HudColors) {
    val bg = c.surface.toArgb()
    mapOf(
        "onSurface" to c.onSurface,
        "onSurfaceSecondary" to c.onSurfaceSecondary,
        "onSurfaceTertiary" to c.onSurfaceTertiary,
        "accent" to c.accent,
        "danger" to c.danger,
        "warning" to c.warning,
        "success" to c.success,
        "info" to c.info,
      )
      .forEach { (role, color) ->
        val r = contrastRatio(color.toArgb(), bg)
        assertTrue("$name.$role contrast $r < 4.5", r >= 4.5)
      }
    // Aim for 7:1 on HUD primary text.
    assertTrue("$name.onSurface < 7", contrastRatio(c.onSurface.toArgb(), bg) >= 7.0)
  }

  @Test fun dark() = check("dark", HudColors.forDark(true))

  @Test fun light() = check("light", HudColors.forDark(false))

  /** Status banner / chip pairs now read by both day and night panels (BannerTone.Error, BlockedChip). */
  @Test fun statusPairsReadableInBothModes() {
    fun pair(name: String, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color) {
      val r = contrastRatio(fg.toArgb(), bg.toArgb())
      assertTrue("$name contrast $r < 4.5", r >= 4.5)
    }
    pair("blocked/night", RoadSemanticColors.Blocked, RoadColors.StatusBlockedBgDark)
    pair("blocked/day", RoadColors.StatusBlocked, RoadColors.StatusBlockedBgLight)
    pair("unverified/night", RoadSemanticColors.SlowLane, RoadColors.StatusUnverifiedBgDark)
    pair("unverified/day", RoadColors.StatusUnverified, RoadColors.StatusUnverifiedBgLight)
  }

  /** Active mode-thumb in car mode / reduce-transparency is colorScheme.primary with onPrimary text. */
  @Test fun segmentedThumbSolidTextReadable() {
    pair2(0xFF001C42.toInt(), RoadSemanticColors.Nearest.toArgb()) // dark: onPrimary on primary
    pair2(0xFFFFFFFF.toInt(), RoadColors.Primary.toArgb()) // light: white on primary
  }

  private fun pair2(fg: Int, bg: Int) {
    val r = contrastRatio(fg, bg)
    assertTrue("contrast $r < 4.5", r >= 4.5)
  }

  /** Fixed-colour pairs outside the HUD palette: street plate, speed sign, white-on-primary chips. */
  @Test fun fixedPairsReadable() {
    pair2(HudSign.plateFg.toArgb(), HudSign.plateBg.toArgb())
    pair2(0xFFFFFFFF.toInt(), HudSign.red.toArgb())
    pair2(0xFFFFFFFF.toInt(), RoadColors.PinPurple.toArgb())
    pair2(0xFFFFFFFF.toInt(), 0xFF1E293B.toInt())
  }
}
