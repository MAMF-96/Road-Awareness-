package com.example.ui.components

import com.example.util.DevMode
import android.os.SystemClock
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.config.AppConfig
import com.example.data.model.DebugEdgeCategory
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.LiveMapVectorFeature
import com.example.data.model.RelativeDirection
import com.example.data.model.SavedPin
import com.example.data.model.TileRoadHint
import com.example.data.model.TravelMode
import com.example.data.remote.DarkMapStyleGenerator
import com.example.data.remote.DebugNetworkSimulator
import com.example.data.remote.MapServiceRuntime
import com.example.domain.GeoMath
import com.example.domain.StreetLabelPlanner
import com.example.domain.StreetLabelTelemetry
import com.example.domain.ordinalFor
import com.example.domain.AheadGraphAnalyzer
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.example.ui.ChaseCameraPose
import com.example.ui.ChaseCameraSmoother
import com.example.ui.RoadHudUiState
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSizeClass
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RoadSemanticColors
import com.example.ui.theme.resolveIsMapDark
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.constants.MapLibreConstants
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

internal fun debugGraphEdgeColorHex(
  category: DebugEdgeCategory,
  isMapDark: Boolean,
): String =
  if (isMapDark) {
    when (category) {
      DebugEdgeCategory.TILE -> "#00E5FF"
      DebugEdgeCategory.OVERPASS -> "#FF2EDB"
      DebugEdgeCategory.MATCHED -> "#FFFFFF"
    }
  } else {
    when (category) {
      DebugEdgeCategory.TILE -> "#0097A7"
      DebugEdgeCategory.OVERPASS -> "#C2185B"
      DebugEdgeCategory.MATCHED -> "#000000"
    }
  }

/**
 * Generates a purple #7B3FE4 drop pin with a crisp white-capsule bilingual label (max 2 lines)
 * directly above it, anchored at the bottom tip of the pin.
 */
internal fun createSavedPinWithCapsuleBitmap(
  context: Context,
  label: String,
  pinColorArgb: Int,
  isDark: Boolean,
  sizeClass: HudSizeClass = HudSizeClass.PHONE,
): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val scaledDensity = baseDensity * context.resources.configuration.fontScale
  val maxLabelWidthPx = (220f * density).toInt().coerceAtLeast(120)

  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textSize = sizeClass.mapTextPx(13f, HudRole.SECONDARY, scaledDensity)
    typeface = RoadFonts.bold(context)
  }

  val staticLayout =
    StaticLayout.Builder.obtain(label, 0, label.length, textPaint, maxLabelWidthPx)
      .setAlignment(Layout.Alignment.ALIGN_CENTER)
      .setMaxLines(2)
      .setIncludePad(true)
      .build()

  var maxLineW = 0f
  for (i in 0 until staticLayout.lineCount) {
    maxLineW = maxOf(maxLineW, staticLayout.getLineWidth(i))
  }
  val hPad = 10f * density
  val vPad = 5f * density
  val capsuleW = (maxLineW + hPad * 2f).coerceAtLeast(40f * density)
  val capsuleH = staticLayout.height + vPad * 2f
  val gapPx = 3f * density
  val pinSizePx = 34f * density

  val totalW = maxOf(capsuleW, pinSizePx).toInt() + (4f * density).toInt()
  val totalH = (capsuleH + gapPx + pinSizePx + 4f * density).toInt()
  val bmp = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)
  val centerX = totalW / 2f

  // White rounded capsule with soft border & subtle shadow
  val capsuleTop = 2f * density
  val capsuleRect =
    RectF(
      centerX - capsuleW / 2f,
      capsuleTop,
      centerX + capsuleW / 2f,
      capsuleTop + capsuleH,
    )
  val capsuleShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(55, 0, 0, 0)
  }
  val capsuleBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = hudCalloutFillArgb()
    style = Paint.Style.FILL
  }
  val capsuleBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(46, 255, 255, 255)
    style = Paint.Style.STROKE
    strokeWidth = density
  }
  val corner = 10f * density
  canvas.drawRoundRect(
    RectF(capsuleRect.left, capsuleRect.top + 1.5f * density, capsuleRect.right, capsuleRect.bottom + 1.5f * density),
    corner,
    corner,
    capsuleShadow,
  )
  canvas.drawRoundRect(capsuleRect, corner, corner, capsuleBg)
  canvas.drawRoundRect(capsuleRect, corner, corner, capsuleBorder)
  canvas.save()
  canvas.translate(centerX - maxLabelWidthPx / 2f, capsuleTop + vPad)
  staticLayout.draw(canvas)
  canvas.restore()

  // Purple drop pin below capsule, tip at bottom center
  val pinTop = capsuleTop + capsuleH + gapPx
  val circleRadius = pinSizePx * 0.36f
  val cy = pinTop + circleRadius
  val pinBottom = pinTop + pinSizePx

  val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = pinColorArgb
    style = Paint.Style.FILL
  }
  val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = 2f * density
  }
  val tailPath = Path().apply {
    moveTo(centerX - circleRadius * 0.56f, cy + circleRadius * 0.54f)
    lineTo(centerX, pinBottom)
    lineTo(centerX + circleRadius * 0.56f, cy + circleRadius * 0.54f)
    close()
  }
  if (!isDark) {
    val outerCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.WHITE
      style = Paint.Style.STROKE
      strokeWidth = 4f * density
      strokeJoin = Paint.Join.ROUND
    }
    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.argb(55, 11, 18, 32)
      style = Paint.Style.STROKE
      strokeWidth = 5f * density
      strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(tailPath, rimPaint)
    canvas.drawCircle(centerX, cy, circleRadius + 1.5f * density, rimPaint)
    canvas.drawPath(tailPath, outerCasing)
  }
  canvas.drawPath(tailPath, fillPaint)
  canvas.drawCircle(centerX, cy, circleRadius, fillPaint)
  canvas.drawCircle(centerX, cy, circleRadius, borderPaint)

  val innerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.FILL
  }
  canvas.drawCircle(centerX, cy, circleRadius * 0.34f, innerDot)

  return bmp
}

/**
 * Generates a 44dp teardrop pin bitmap with 18sp bold ID text.
 */
internal fun createPinBitmap(
  context: Context,
  label: String,
  colorArgb: Int,
  isDark: Boolean,
  sizeClass: HudSizeClass = HudSizeClass.PHONE,
): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val scaledDensity = baseDensity * context.resources.configuration.fontScale
  val sizePx = (44f * density).toInt().coerceAtLeast(44)
  val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)

  val cx = sizePx / 2f
  val circleRadius = sizePx * 0.36f
  val cy = circleRadius + 2f * density

  val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(65, 0, 0, 0)
  }
  canvas.drawCircle(cx, cy + 2f * density, circleRadius, shadowPaint)

  val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colorArgb
    style = Paint.Style.FILL
  }
  val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = (if (!isDark) 2.5f else 2.2f) * density
  }

  val tailPath = Path().apply {
    moveTo(cx - circleRadius * 0.55f, cy + circleRadius * 0.55f)
    lineTo(cx, sizePx - 2f * density)
    lineTo(cx + circleRadius * 0.55f, cy + circleRadius * 0.55f)
    close()
  }
  if (!isDark) {
    // 2dp crisp white ring + subtle ink hairline for visibility over light yellow roads & white plazas
    val inkRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.argb(55, 11, 18, 32)
      style = Paint.Style.STROKE
      strokeWidth = 5f * density
      strokeJoin = Paint.Join.ROUND
    }
    val whiteTailCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.WHITE
      style = Paint.Style.STROKE
      strokeWidth = 4f * density
      strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(tailPath, inkRim)
    canvas.drawCircle(cx, cy, circleRadius + 1.5f * density, inkRim)
    canvas.drawPath(tailPath, whiteTailCasing)
  }
  canvas.drawPath(tailPath, fillPaint)
  canvas.drawCircle(cx, cy, circleRadius, fillPaint)
  canvas.drawCircle(cx, cy, circleRadius, borderPaint)

  val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textAlign = Paint.Align.CENTER
    textSize = sizeClass.mapTextPx(if (label.length >= 2) 15f else 18f, HudRole.SECONDARY, scaledDensity)
    typeface = RoadFonts.bold(context)
  }
  val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
  canvas.drawText(label, cx, textY, textPaint)
  return bmp
}

internal fun createMockLockBadgeBitmap(context: Context, sizeClass: HudSizeClass = HudSizeClass.PHONE): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val sizePx = (18f * density).toInt().coerceAtLeast(18)
  val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)
  val cx = sizePx / 2f
  val cy = sizePx / 2f
  val r = sizePx * 0.44f

  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.parseColor("#0B57D0")
    style = Paint.Style.FILL
  }
  val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = 1.6f * density
  }
  canvas.drawCircle(cx, cy, r, bgPaint)
  canvas.drawCircle(cx, cy, r, borderPaint)

  // Draw crisp white lock shackle + body inside circle
  val shacklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = 1.4f * density
  }
  val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.FILL
  }
  val shackleRect = RectF(cx - 2.3f * density, cy - 3.6f * density, cx + 2.3f * density, cy + 0.4f * density)
  canvas.drawArc(shackleRect, 180f, 180f, false, shacklePaint)
  val bodyRect = RectF(cx - 3.2f * density, cy - 0.6f * density, cx + 3.2f * density, cy + 3.4f * density)
  canvas.drawRoundRect(bodyRect, 1f * density, 1f * density, bodyPaint)
  return bmp
}

/** Street-name badge like the landmark pin: rounded card, accent border, tail dot on the junction. */
internal fun createStreetNameBadgeBitmap(
  context: Context,
  label: CharSequence,
  accentArgb: Int,
  isDark: Boolean,
  emphasized: Boolean,
  note: String? = null,
  /** -1 = card hangs left of the junction, +1 = right, 0 = centered (opposite-side badges never cover each other). */
  hang: Int = 0,
  /** 2dp accent stroke: only nearest / blocked / slow lane. */
  accentStroke: Boolean = false,
  /** Extra stem length (px): lifts the card clear of a badge at a nearby junction. */
  liftPx: Int = 0,
  /** Receives the card rect relative to the icon anchor (bitmap bottom-centre) at liftPx = 0. */
  cardOut: RectF? = null,
  sizeClass: HudSizeClass = HudSizeClass.PHONE,
): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val scaledDensity = baseDensity * context.resources.configuration.fontScale
  val maxWidthPx = (220f * density).toInt()
  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    // Car use: street names >= 16sp (project brief).
    textSize =
      sizeClass.mapTextPx(if (emphasized) 17f else 16f, if (emphasized) HudRole.PRIMARY else HudRole.SECONDARY, scaledDensity)
    typeface = RoadFonts.bold(context)
  }
  val base = label.ifBlank { "\u2022" }
  // Access note (e.g. "No entry", "Via slow lane") on its own line, in the accent color.
  val text: CharSequence =
    if (note.isNullOrBlank()) {
      base
    } else {
      android.text.SpannableStringBuilder(base).apply {
        append("\n")
        val start = length
        append(note)
        setSpan(android.text.style.ForegroundColorSpan(accentArgb), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.AbsoluteSizeSpan(sizeClass.mapTextPx(14f, HudRole.SECONDARY, scaledDensity).toInt()), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    }
  val layout =
    StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxWidthPx)
      .setAlignment(Layout.Alignment.ALIGN_CENTER)
      .setIncludePad(true) // no ellipsis: long names wrap (project brief)
      .build()
  var lineW = 0f
  for (i in 0 until layout.lineCount) lineW = maxOf(lineW, layout.getLineWidth(i))
  val hPad = 8f * density
  val vPad = 6f * density
  val tail = 7f * density
  val cardW = (lineW + hPad * 2f).toInt().coerceIn((26f * density).toInt().coerceAtLeast(1), 1024)
  // The icon anchor is the bitmap's bottom-centre (= the junction). A hanging badge is drawn on
  // one half of a wider transparent bitmap, so the stem stays at the junction under the card's
  // inner edge and the card itself sits on its own side of the road.
  val inset = minOf(14f * density, cardW / 2f)
  val w = if (hang == 0) cardW else (2f * (cardW - inset)).toInt().coerceIn(cardW, 2048)
  val cardLeft =
    when {
      hang < 0 -> w / 2f + inset - cardW
      hang > 0 -> w / 2f - inset
      else -> 0f
    }
  val cardH = layout.height + vPad * 2f
  val h0 = (cardH + tail + 2f * density).toInt().coerceIn(1, 1024)
  val h = (h0 + liftPx.coerceAtLeast(0)).coerceIn(1, 1024)
  cardOut?.set(cardLeft - w / 2f, -h0.toFloat(), cardLeft + cardW - w / 2f, cardH - h0)
  val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)
  val corner = hudCornerPx(HudShape.xs, density) // 8dp = legacy radius
  val rect = RectF(cardLeft + 1f, 1f, cardLeft + cardW - 1f, cardH)
  val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(50, 0, 0, 0) }
  canvas.drawRoundRect(RectF(rect.left, rect.top + 1.5f * density, rect.right, rect.bottom + 1.5f * density), corner, corner, shadow)
  val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = hudCalloutFillArgb()
  }
  val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(46, 255, 255, 255)
    style = Paint.Style.STROKE
    strokeWidth = density
  }
  canvas.drawRoundRect(rect, corner, corner, bg)
  canvas.drawRoundRect(rect, corner, corner, border)
  if (accentStroke) {
    val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentArgb
      style = Paint.Style.STROKE
      strokeWidth = 2f * density
    }
    canvas.drawRoundRect(rect, corner, corner, accent)
  }
  canvas.save()
  canvas.translate(cardLeft + (cardW - layout.width) / 2f, rect.top + vPad)
  layout.draw(canvas)
  canvas.restore()
  val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentArgb; strokeWidth = 2f * density }
  canvas.drawLine(w / 2f, cardH, w / 2f, h - 4f * density, linePaint)
  canvas.drawCircle(w / 2f, h - 3.5f * density, 3f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentArgb })
  canvas.drawCircle(
    w / 2f, h - 3.5f * density, 3f * density,
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = if (isDark) android.graphics.Color.argb(200, 11, 18, 32) else android.graphics.Color.WHITE
      style = Paint.Style.STROKE
      strokeWidth = 1.2f * density
    },
  )
  return bmp
}

internal fun createLandmarkBadgeBitmap(
  context: Context,
  label: String,
  isDark: Boolean,
  sizeClass: HudSizeClass = HudSizeClass.PHONE,
): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val scaledDensity = baseDensity * context.resources.configuration.fontScale
  val maxWidthPx = (220f * density).toInt().coerceAtLeast(80)
  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textSize = sizeClass.mapTextPx(13f, HudRole.SECONDARY, scaledDensity)
    typeface = RoadFonts.bold(context)
  }
  // Long names wrap to 2 lines instead of being cut.
  val layout =
    StaticLayout.Builder.obtain(label, 0, label.length, textPaint, maxWidthPx)
      .setAlignment(Layout.Alignment.ALIGN_CENTER)
      .setMaxLines(2)
      .setIncludePad(true)
      .build()
  var lineW = 0f
  for (i in 0 until layout.lineCount) lineW = maxOf(lineW, layout.getLineWidth(i))
  val hPad = 8f * density
  val vPad = 6f * density
  val stem = 6f * density
  val w = (lineW + hPad * 2f).toInt().coerceAtLeast(24)
  val h = (layout.height + vPad * 2f + stem).toInt().coerceAtLeast(20)
  val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)
  val rect = RectF(1f, 1f, w - 1f, h - stem)
  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = hudCalloutFillArgb() }
  val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(46, 255, 255, 255)
    style = Paint.Style.STROKE
    strokeWidth = density
  }
  canvas.drawRoundRect(rect, 7f * density, 7f * density, bgPaint)
  canvas.drawRoundRect(rect, 7f * density, 7f * density, borderPaint)
  canvas.save()
  canvas.translate((w - layout.width) / 2f, rect.top + vPad)
  layout.draw(canvas)
  canvas.restore()
  canvas.drawCircle(w / 2f, h - 3f * density, 2.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = HudColors.Dark.onSurfaceTertiary.toArgb()
  })
  return bmp
}

internal fun createUserChevronBitmap(context: Context, sizeClass: HudSizeClass = HudSizeClass.PHONE): Bitmap {
  val baseDensity = context.resources.displayMetrics.density
  val density = baseDensity * sizeClass.geometryScale()
  val sizePx = (48f * density).toInt().coerceAtLeast(48)
  val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)
  val cx = sizePx / 2f
  val cy = sizePx / 2f

  val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(75, 45, 124, 255)
    style = Paint.Style.FILL
  }
  canvas.drawCircle(cx, cy, sizePx * 0.44f, glowPaint)

  val chevronPath = Path().apply {
    moveTo(cx, 5f * density)
    lineTo(sizePx - 8f * density, sizePx - 8f * density)
    lineTo(cx, cy + 5f * density)
    lineTo(8f * density, sizePx - 8f * density)
    close()
  }

  val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(105, 0, 0, 0)
    style = Paint.Style.STROKE
    strokeWidth = 6.2f * density
    strokeJoin = Paint.Join.ROUND
  }
  canvas.drawPath(chevronPath, shadowPaint)

  val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = 3.8f * density
    strokeJoin = Paint.Join.ROUND
  }
  val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = RoadColors.Primary.toArgb()
    style = Paint.Style.FILL
  }
  canvas.drawPath(chevronPath, borderPaint)
  canvas.drawPath(chevronPath, fillPaint)
  return bmp
}
