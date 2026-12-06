package com.example.ui.theme

/**
 * Day/night: HUD panels follow the map. Dark map -> dark panels, light map -> light panels.
 * Pure (no Compose) so it is JVM-unit-testable. The stored PanelStyle setting is forced to ALWAYS_DARK and
 * has no UI, so it is deliberately not an input.
 */
fun panelsDark(isMapDark: Boolean): Boolean = isMapDark
