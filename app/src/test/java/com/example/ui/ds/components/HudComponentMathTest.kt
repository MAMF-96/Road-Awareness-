package com.example.ui.ds.components

import com.example.ui.ds.HudSizeClass
import com.example.ui.ds.HudWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HudComponentMathTest {
  @Test fun snapNearest() {
    assertEquals(SheetDetent.SMALL, snapDetent(0.30f, 0f))
    assertEquals(SheetDetent.MEDIUM, snapDetent(0.50f, 0f))
    assertEquals(SheetDetent.LARGE, snapDetent(0.80f, 0f))
  }

  @Test fun snapUsesVelocity() {
    assertEquals(SheetDetent.LARGE, snapDetent(0.55f, 2f))
    assertEquals(SheetDetent.SMALL, snapDetent(0.55f, -2f))
  }

  @Test fun lockedWhileDrivingOnlySmall() {
    val a = allowedDetents(true)
    assertEquals(listOf(SheetDetent.SMALL), a)
    assertEquals(SheetDetent.SMALL, snapDetent(0.9f, 5f, a))
    assertEquals(SheetDetent.SMALL.fraction, dragFraction(0.28f, 0.5f, a), 0f)
    assertEquals(3, allowedDetents(false).size)
  }

  @Test fun dragClamps() {
    val all = allowedDetents(false)
    assertEquals(SheetDetent.LARGE.fraction, dragFraction(0.9f, 1f, all), 0f)
    assertEquals(SheetDetent.SMALL.fraction, dragFraction(0.3f, -1f, all), 0f)
  }

  @Test fun segmentClamp() {
    assertEquals(-1, clampSegment(0, 0))
    assertEquals(0, clampSegment(-5, 3))
    assertEquals(2, clampSegment(9, 3))
    assertEquals(1, clampSegment(1, 3))
  }

  @Test fun sideSheetOnlyLandscapeBig() {
    assertFalse(sheetOnSide(HudWindow(400, 800)))
    assertFalse(sheetOnSide(HudWindow(800, 400)))
    assertTrue(sheetOnSide(HudWindow(1280, 720)))
    assertFalse(sheetOnSide(HudWindow(720, 1280)))
    assertEquals(480, sidePanelWidthDp(HudWindow(1280, 720)))
    assertEquals(400, sidePanelWidthDp(HudWindow(1000, 700)))
  }

  @Test fun textFloorsAndScale() {
    assertEquals(14f, hudTextSp(12f, HudSizeClass.PHONE), 0f)
    assertEquals(20f, hudTextSp(12f, HudSizeClass.CAR_WIDE), 0f)
    assertEquals(17f * 1.25f, hudTextSp(17f, HudSizeClass.CAR_WIDE), 0.001f)
  }

  @Test fun motionCapped() {
    assertEquals(0, hudDurationMs(150, HudSizeClass.CAR_WIDE))
    assertEquals(200, hudDurationMs(500, HudSizeClass.PHONE))
    assertEquals(0, hudDurationMs(-1, HudSizeClass.TABLET))
  }

  @Test fun slider() {
    assertEquals(0.5f, sliderFraction(5f, 0f, 10f), 0f)
    assertEquals(0f, sliderFraction(1f, 3f, 3f), 0f)
    assertEquals(2f, sliderValue(0.2f, 0f, 10f), 0.0001f)
    assertEquals(5f, sliderValue(0.45f, 0f, 10f, steps = 1), 0.0001f)
  }
}
