package com.example.ui.components

import androidx.compose.ui.graphics.Color
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudSizeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HudMapTokensTest {
  @Test fun phoneTextIsUntouched() {
    // Owner: callout text stays as on phones today (16/17sp street name, 14 note, 13 landmark).
    for (sp in listOf(13f, 14f, 15f, 16f, 17f, 18f)) {
      assertEquals(sp, HudSizeClass.PHONE.mapTextSp(sp, HudRole.PRIMARY), 0f)
      assertEquals(sp, HudSizeClass.PHONE.mapTextSp(sp, HudRole.SECONDARY), 0f)
    }
    assertEquals(16f * 3f, HudSizeClass.PHONE.mapTextPx(16f, HudRole.SECONDARY, 3f), 0f)
  }

  @Test fun carCalloutTextMeetsMinimums() {
    val car = HudSizeClass.CAR_WIDE
    assertTrue(car.mapTextSp(16f, HudRole.SECONDARY) >= 20f)
    assertTrue(car.mapTextSp(14f, HudRole.SECONDARY) >= 20f)
    assertTrue(car.mapTextSp(13f, HudRole.SECONDARY) >= 20f)
    assertTrue(car.mapTextSp(17f, HudRole.PRIMARY) >= 24f)
  }

  @Test fun tabletBetweenPhoneAndCar() {
    val t = HudSizeClass.TABLET.mapTextSp(16f, HudRole.SECONDARY)
    assertTrue(t > 16f)
    assertTrue(t <= HudSizeClass.CAR_WIDE.mapTextSp(16f, HudRole.SECONDARY))
    assertTrue(HudSizeClass.TABLET.mapTextSp(17f, HudRole.PRIMARY) >= 20f)
  }

  @Test fun scalesMonotonicAndPhoneIsOne() {
    assertEquals(1f, HudSizeClass.PHONE.lineScale(), 0f)
    assertEquals(1f, HudSizeClass.PHONE.geometryScale(), 0f)
    assertTrue(HudSizeClass.TABLET.lineScale() > 1f)
    assertTrue(HudSizeClass.CAR_WIDE.lineScale() > HudSizeClass.TABLET.lineScale())
    assertTrue(HudSizeClass.CAR_WIDE.geometryScale() > HudSizeClass.TABLET.geometryScale())
  }

  @Test fun themeKeyKeepsLegacyPhoneAndSeparatesClasses() {
    assertEquals("d", hudThemeKey(true, HudSizeClass.PHONE))
    assertEquals("l", hudThemeKey(false, HudSizeClass.PHONE))
    val keys = HudSizeClass.values().flatMap { sc -> listOf(true, false).map { hudThemeKey(it, sc) } }
    assertEquals(keys.size, keys.toSet().size)
    assertNotEquals(hudThemeKey(true, HudSizeClass.TABLET), hudThemeKey(true, HudSizeClass.CAR_WIDE))
  }

  @Test fun rgbaOpaque() = assertEquals("rgba(95,163,255,1)", Color(0xFF5FA3FF).toRgba())

  @Test fun rgbaAlphaDecimal() {
    assertEquals("rgba(0,0,0,0.5)", Color(0xFF000000).toRgba(0.5f))
    assertEquals("rgba(255,255,255,0)", Color.White.toRgba(0f))
    assertEquals("rgba(255,255,255,1)", Color.White.toRgba(7f)) // clamped
  }

  @Test fun calloutFillMatchesLegacyArgb() {
    assertEquals((235 shl 24) or (18 shl 16) or (24 shl 8) or 33, hudCalloutFillArgb())
  }
}
