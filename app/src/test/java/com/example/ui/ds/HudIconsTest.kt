package com.example.ui.ds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HudIconsTest {
  @Test
  fun everyIconIsNonEmpty24x24() {
    assertEquals(49, HudIcons.all.size)
    HudIcons.all.forEach {
      assertEquals(it.name, 24f, it.defaultWidth.value, 0f)
      assertEquals(it.name, 24f, it.defaultHeight.value, 0f)
      assertEquals(it.name, 24f, it.viewportWidth, 0f)
      assertEquals(it.name, 24f, it.viewportHeight, 0f)
      assertTrue(it.name, it.root.size > 0)
    }
  }
}
