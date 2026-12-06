package com.example.ui.ds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HudSizeClassTest {
  @Test fun phone() {
    val w = HudWindow(411, 891)
    assertEquals(HudSizeClass.PHONE, w.sizeClass)
    assertFalse(w.wide)
  }

  @Test fun phoneLandscape() = assertEquals(HudSizeClass.PHONE, HudWindow(891, 411).sizeClass)

  @Test fun tabletPortrait() = assertEquals(HudSizeClass.TABLET, HudWindow(800, 1280).sizeClass)

  @Test fun carWide() {
    val w = HudWindow(1280, 720)
    assertEquals(HudSizeClass.CAR_WIDE, w.sizeClass)
    assertTrue(w.wide && w.bigScreen)
    assertFalse(w.shortHeight)
  }

  @Test fun carShortLandscape1024x600() {
    val w = HudWindow(1024, 600)
    assertEquals(HudSizeClass.CAR_WIDE, w.sizeClass)
    assertTrue(w.bigScreen)
    // usable height ~480 dp once system bars are removed
    assertTrue(HudWindow(1024, 480).shortHeight)
    assertFalse(HudWindow(1024, 480).bigScreen)
  }

  @Test fun boundaries() {
    assertFalse(HudWindow(959, 720).wide)
    assertTrue(HudWindow(960, 720).wide)
    assertFalse(HudWindow(960, 599).bigScreen)
    assertTrue(HudWindow(960, 520).shortHeight.not())
    assertTrue(HudWindow(960, 519).shortHeight)
    assertEquals(HudSizeClass.PHONE, HudWindow(599, 1000).sizeClass)
    assertEquals(HudSizeClass.TABLET, HudWindow(600, 1000).sizeClass)
  }

  @Test fun scaleAndMinTouch() {
    assertEquals(listOf(48, 56, 64), HudSizeClass.values().map { it.minTouchDp })
    assertEquals(listOf(1f, 1.125f, 1.25f), HudSizeClass.values().map { it.textScale })
  }
}
