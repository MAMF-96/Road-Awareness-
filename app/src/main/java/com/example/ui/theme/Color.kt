package com.example.ui.theme

import androidx.compose.ui.graphics.Color

object RoadColors {
  val Primary = Color(0xFF0A64D8)
  val PrimaryContainerLight = Color(0xFFDCEBFF)
  val PrimaryContainerDark = Color(0xFF133A73)
  val PinPurple = Color(0xFF7B3FE4)

  // "Open" says nothing a driver needs: neutral, not green.
  val StatusOpen = Color(0xFF475569)
  val StatusOpenBgLight = Color(0xFFE2E8F0)
  val StatusOpenBgDark = Color(0xFF1E293B)

  val StatusUnverified = Color(0xFF8A5200)
  val StatusUnverifiedBgLight = Color(0xFFFEF3C7)
  val StatusUnverifiedBgDark = Color(0xFF3D2807)

  val StatusBlocked = Color(0xFFC5221F)
  val StatusBlockedBgLight = Color(0xFFFCE8E6)
  val StatusBlockedBgDark = Color(0xFF471312)

  /** Pins/badges are never coloured by index; only meaning (see RoadSemanticColors) gets a hue. */
  @Suppress("UNUSED_PARAMETER")
  fun pinColorForIndex(featureIndex: Int): Color = RoadSemanticColors.NeutralFill

  // Light Mode Surfaces (cool gray-blue #EEF2F8 92%, high-contrast ink)
  val LightBackground = Color(0xFFEDEFF3)
  val LightCardSurface = Color(0xEBEEF2F8)
  val LightCardElevated = Color(0xD9FFFFFF)
  val LightSegmentedTrack = Color(0xFFDDE3EC)
  val LightInnerCardBorder = Color(0xFFD5DCE8)
  val LightTextPrimary = Color(0xFF0B1220)
  val LightTextSecondary = Color(0xFF3C4656)
  val LightDivider = Color(0xFFD5DCE8)

  // Night-Driving Dark Mode Surfaces (94% card opacity)
  val DarkBackground = Color(0xFF060B14)
  val DarkCardSurface = Color(0xF00F172A)
  val DarkCardElevated = Color(0xFF1E293B)
  val DarkTextPrimary = Color(0xFFF8FAFC)
  val DarkTextSecondary = Color(0xFFCBD5E1)
  val DarkDivider = Color(0xFF334155)
}

/** One colour per meaning. Plain = on dark map/surfaces; OnLight = >= 4.5:1 text/fill on light. */
object RoadSemanticColors {
  val Nearest = Color(0xFF5FA3FF)
  val Blocked = Color(0xFFFF7A76)
  val SlowLane = Color(0xFFFFC14D)
  val Neutral = Color(0xFF94A3B8)
  val NearestOnLight = Color(0xFF0A64D8)
  val BlockedOnLight = Color(0xFFC5221F)
  val SlowLaneOnLight = Color(0xFF8A5200)
  val NeutralOnLight = Color(0xFF475569)
  /** Filled badge/pin background under white text (>= 4.5:1). */
  val NeutralFill = Color(0xFF64748B)
}
