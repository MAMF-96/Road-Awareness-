package com.example.ui.theme

/**
 * HUD panels are always dark: light panels over the light (day) map blended into it and were hard to read.
 * Pure (no Compose) so it is JVM-unit-testable. isMapDark is kept so a follow-the-map mode can return.
 */
@Suppress("UNUSED_PARAMETER")
fun panelsDark(isMapDark: Boolean): Boolean = true
