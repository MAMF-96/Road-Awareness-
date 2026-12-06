package com.example.ui.ds

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RoadSemanticColors
import com.example.ui.theme.RobotoFontFamily

/** 8pt grid (4pt half-step). */
object HudSpace {
  val xs = 4.dp
  val sm = 8.dp
  val md = 12.dp
  val lg = 16.dp
  val xl = 24.dp
  val xxl = 32.dp
}

object HudShape {
  val xs = RoundedCornerShape(8.dp)
  val sm = RoundedCornerShape(12.dp)
  val md = RoundedCornerShape(20.dp)
  val lg = RoundedCornerShape(28.dp)
  val pill = RoundedCornerShape(percent = 50)
}

/** Opaque-ish sign red/white for speed-limit signs (a road sign, not a UI role): white text on it needs >= 4.5:1, which danger (#FF7A76) fails. */
object HudSign {
  val red = Color(0xFFD32F2F)
  /** Street plate: mirrors the map plate in HudLayerSync (map-dark plate colours). */
  val plateBg = Color(0xFFE8EDF3)
  val plateFg = Color(0xFF0B1220)
}

object HudElevation {
  /** Ambient/spot shadow ink for light-mode thumbs and chips. */
  val shadow = Color(0x33000000)
}

/** Six-value alpha set for `.copy(alpha = )`. */
object HudAlpha {
  const val faint = 0.08f
  const val subtle = 0.14f
  const val medium = 0.30f
  const val strong = 0.55f
  const val high = 0.70f
  const val opaque = 0.85f
}

private fun style(size: Int, line: Int, weight: FontWeight) =
  TextStyle(fontFamily = RobotoFontFamily, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

object HudType {
  // iOS ramp (settings/sheets, Latin; sp / line height). New roles, not yet used by any call site.
  val largeTitle = style(34, 41, FontWeight.Bold)
  val title = style(28, 34, FontWeight.Bold)
  val headline = style(17, 22, FontWeight.SemiBold)
  val body = style(17, 22, FontWeight.Normal)
  val callout = style(16, 21, FontWeight.Normal)
  val subheadline = style(15, 20, FontWeight.Normal)
  val footnote = style(13, 18, FontWeight.Normal)
  val caption = style(12, 16, FontWeight.Normal)

  // HUD roles: alias today's RoadTypography values (scale via TextStyle.hudScaled()).
  val distance = style(28, 34, FontWeight.Bold)
  val primaryName = style(22, 28, FontWeight.SemiBold)
  val secondaryName = style(18, 24, FontWeight.SemiBold)
  val badge = style(14, 18, FontWeight.Medium)
}

/** Semantic color roles; values alias RoadColors / RoadSemanticColors / GlassTokens. */
data class HudColors(
  val accent: Color,
  val onSurface: Color,
  val onSurfaceSecondary: Color,
  val onSurfaceTertiary: Color,
  val separator: Color,
  val fillSelected: Color,
  val danger: Color,
  val warning: Color,
  val success: Color,
  val info: Color,
  val glassCard: Color,
  val glassInner: Color,
  /** Opaque surface text sits on; used for contrast checks and the car-mode solid surface. */
  val surface: Color,
) {
  companion object {
    /** Day/night: pick by the map's darkness (isMapDark); Theme.useDark follows it via panelsDark. */
    fun forDark(isDark: Boolean): HudColors = if (isDark) Dark else Light

    val Dark =
      HudColors(
        accent = RoadSemanticColors.Nearest,
        onSurface = RoadColors.DarkTextPrimary,
        onSurfaceSecondary = RoadColors.DarkTextSecondary,
        onSurfaceTertiary = RoadSemanticColors.Neutral,
        separator = RoadColors.DarkDivider,
        fillSelected = Color.White.copy(alpha = HudAlpha.subtle),
        danger = RoadSemanticColors.Blocked,
        warning = RoadSemanticColors.SlowLane,
        success = Color(0xFF30D158), // new (audit 6.4), unused today
        info = RoadSemanticColors.Nearest,
        glassCard = GlassTokens.DarkCardFillBottom,
        glassInner = GlassTokens.DarkInnerFillBottom,
        surface = GlassTokens.DarkSolidSurface,
      )

    val Light =
      HudColors(
        accent = RoadColors.Primary,
        onSurface = RoadColors.LightTextPrimary,
        onSurfaceSecondary = RoadColors.LightTextSecondary,
        onSurfaceTertiary = RoadSemanticColors.NeutralOnLight,
        separator = RoadColors.LightDivider,
        fillSelected = Color(0x140A64D8),
        danger = RoadSemanticColors.BlockedOnLight,
        warning = RoadSemanticColors.SlowLaneOnLight,
        success = Color(0xFF1E7B34), // new (audit 6.4), unused today
        info = RoadSemanticColors.NearestOnLight,
        glassCard = GlassTokens.LightCardFillBottom,
        glassInner = GlassTokens.LightInnerFillBottom,
        surface = GlassTokens.LightSolidSurface,
      )
  }
}
