package com.example.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelDarknessTest {
  @Test fun darkMapGivesDarkPanels() = assertTrue(panelsDark(isMapDark = true))

  @Test fun lightMapGivesLightPanels() = assertFalse(panelsDark(isMapDark = false))
}
