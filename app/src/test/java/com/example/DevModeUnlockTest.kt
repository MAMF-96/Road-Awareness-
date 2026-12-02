package com.example

import com.example.util.DevMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevModeUnlockTest {
  @Test
  fun passwordCheck() {
    assertTrue(DevMode.isPasswordCorrect("1996"))
    assertTrue(DevMode.isPasswordCorrect(" 1996 "))
    assertFalse(DevMode.isPasswordCorrect("1995"))
    assertFalse(DevMode.isPasswordCorrect(""))
  }

  @Test
  fun debugBuildAlwaysOn() {
    if (BuildConfig.DEBUG) assertTrue(DevMode.isOn)
  }
}
