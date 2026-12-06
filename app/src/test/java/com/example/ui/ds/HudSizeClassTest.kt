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
    assertEquals(listOf(48, 64, 76), HudSizeClass.values().map { it.minTouchDp })
    assertEquals(listOf(8, 8, 16), HudSizeClass.values().map { it.minSpacingDp })
    assertEquals(listOf(1f, 1.125f, 1.25f), HudSizeClass.values().map { it.textScale })
  }

  @Test fun carTextMinimums() {
    val c = HudSizeClass.CAR_WIDE
    assertEquals(40f, c.scaledSp(28f, HudRole.DISTANCE), 0f)
    assertTrue(c.scaledSp(22f, HudRole.PRIMARY) >= 24f)
    assertTrue(c.scaledSp(18f, HudRole.SECONDARY) >= 20f)
    assertEquals(20f, c.scaledSp(14f, HudRole.SECONDARY), 0f)
  }

  @Test fun tabletTextMinimums() {
    val t = HudSizeClass.TABLET
    assertTrue(t.scaledSp(22f, HudRole.PRIMARY) >= 20f)
    assertEquals(16f, t.scaledSp(14f, HudRole.SECONDARY), 0f)
  }

  @Test fun phoneTextUnchanged() {
    val p = HudSizeClass.PHONE
    assertEquals(28f, p.scaledSp(28f, HudRole.DISTANCE), 0f)
    assertEquals(22f, p.scaledSp(22f, HudRole.PRIMARY), 0f)
    assertEquals(14f, p.scaledSp(14f, HudRole.SECONDARY), 0f)
  }

  @Test fun carModeFlagsAndLimits() {
    assertTrue(HudMaterial.solidForCar(HudSizeClass.CAR_WIDE))
    assertFalse(HudMaterial.solidForCar(HudSizeClass.TABLET))
    assertTrue(HudMotion.reduceMotion(HudSizeClass.CAR_WIDE))
    assertFalse(HudMotion.reduceMotion(HudSizeClass.PHONE))
    assertEquals(6, HudLimits.maxListItemsWhileDriving)
    assertEquals(2, HudLimits.maxLinesPerItem)
    assertTrue(HudMotion.maxDurationMs <= 200)
  }

  @Test fun contrastRatioKnownValues() {
    assertEquals(21.0, contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    assertEquals(1.0, contrastRatio(0xFF777777.toInt(), 0xFF777777.toInt()), 0.001)
  }

  @Test fun glanceSpPhoneKeepsLegacyBase() {
    assertEquals(13f, HudSizeClass.PHONE.glanceSp(13f, HudRole.SECONDARY), 0f)
    assertEquals(20f, HudSizeClass.PHONE.glanceSp(20f, HudRole.PRIMARY), 0f)
  }

  @Test fun glanceSpGrowsOnTabletAndCar() {
    assertEquals(16f, HudSizeClass.TABLET.glanceSp(13f, HudRole.SECONDARY), 0f)
    assertEquals(20f, HudSizeClass.CAR_WIDE.glanceSp(13f, HudRole.SECONDARY), 0f)
    assertEquals(40f, HudSizeClass.CAR_WIDE.glanceSp(28f, HudRole.DISTANCE), 0f)
  }
}
