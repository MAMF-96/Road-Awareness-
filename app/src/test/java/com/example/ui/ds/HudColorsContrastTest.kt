package com.example.ui.ds

import androidx.compose.ui.graphics.toArgb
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
}
