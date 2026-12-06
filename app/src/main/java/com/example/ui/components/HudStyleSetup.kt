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

/**
 * Light map: roads are white on a near-white background. Darken the road casings (outlines) of
 * the vector style so streets stand out; road fills stay white.
 */
internal fun applyLightRoadContrast(style: Style) {
  runCatching {
    style.layers.filterIsInstance<LineLayer>().forEach { layer ->
      if (layer.sourceLayer != "transportation") return@forEach
      val id = layer.id.lowercase()
      if ("casing" in id && "rail" !in id && "path" !in id) {
        layer.setProperties(PropertyFactory.lineColor("#8E9AA8"))
      }
    }
  }
}

internal fun setupHudLayers(style: Style) {
  fun ensureSource(id: String) {
    if (style.getSource(id) == null) {
      style.addSource(GeoJsonSource(id))
    }
  }
  ensureSource(SRC_DEBUG_EDGES)
  ensureSource(SRC_SAVED_STREETS)
  ensureSource(SRC_SAVED_PINS)
  ensureSource(SRC_FOUND_ROAD)
  ensureSource(SRC_TRIP)
  ensureSource(SRC_TRIP_ENDS)
  ensureSource(SRC_FOUND_PIN)
  ensureSource(SRC_CONE)
  ensureSource(SRC_USER)
  ensureSource(SRC_STUBS)
  ensureSource(SRC_JUNCTION_DOT)
  ensureSource(SRC_UNCERTAIN)
  ensureSource(SRC_ROUTE)
  ensureSource(SRC_LANDMARKS)
  ensureSource(SRC_ROUNDABOUT)
  ensureSource(SRC_PINS)
  ensureSource(SRC_STREET_LABELS)

  if (style.getLayer(LYR_DEBUG_EDGES) == null) {
    style.addLayer(
      LineLayer(LYR_DEBUG_EDGES, SRC_DEBUG_EDGES).withProperties(
        PropertyFactory.lineColor(Expression.get("color")),
        PropertyFactory.lineWidth(3.0f),
        PropertyFactory.lineOpacity(0.85f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }

  // Saved street casing (light mode 2dp white border) & lines below feature pins & route
  if (style.getLayer(LYR_SAVED_STREETS_CASING) == null) {
    style.addLayer(
      LineLayer(LYR_SAVED_STREETS_CASING, SRC_SAVED_STREETS).withProperties(
        PropertyFactory.lineColor(android.graphics.Color.WHITE),
        PropertyFactory.lineWidth(8.5f),
        PropertyFactory.lineOpacity(1.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_SAVED_STREETS) == null) {
    style.addLayer(
      LineLayer(LYR_SAVED_STREETS, SRC_SAVED_STREETS).withProperties(
        PropertyFactory.lineColor(RoadColors.PinPurple.toArgb()),
        PropertyFactory.lineWidth(4.5f),
        PropertyFactory.lineOpacity(0.88f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }

  if (style.getLayer(LYR_SAVED_STREET_LABELS) == null) {
    style.addLayer(
      SymbolLayer(LYR_SAVED_STREET_LABELS, SRC_SAVED_STREETS).withProperties(
        PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
        PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_MAP),
        PropertyFactory.textField(Expression.get("label")),
        PropertyFactory.textSize(14f),
        PropertyFactory.textColor(RoadColors.PinPurple.toArgb()),
        PropertyFactory.textHaloColor(android.graphics.Color.WHITE),
        PropertyFactory.textHaloWidth(2.0f),
        PropertyFactory.textAllowOverlap(false),
        PropertyFactory.textIgnorePlacement(false),
      ),
    )
  }

  // Opened trip-history trail: above saved streets, below found road / route / pins / badges.
  if (style.getLayer(LYR_TRIP_CASING) == null) {
    style.addLayer(
      LineLayer(LYR_TRIP_CASING, SRC_TRIP).withProperties(
        PropertyFactory.lineColor(android.graphics.Color.WHITE),
        PropertyFactory.lineWidth(9.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }
  if (style.getLayer(LYR_TRIP) == null) {
    style.addLayer(
      LineLayer(LYR_TRIP, SRC_TRIP).withProperties(
        PropertyFactory.lineColor(TRIP_LINE_COLOR),
        PropertyFactory.lineWidth(5.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }
  if (style.getLayer(LYR_TRIP_ENDS) == null) {
    style.addLayer(
      CircleLayer(LYR_TRIP_ENDS, SRC_TRIP_ENDS).withProperties(
        PropertyFactory.circleRadius(7.0f),
        PropertyFactory.circleColor(Expression.get("color")),
        PropertyFactory.circleStrokeWidth(2.5f),
        PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
        PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_VIEWPORT),
      ),
    )
  }

  // Active Find-on-my-road highlight polyline in #7B3FE4
  if (style.getLayer(LYR_FOUND_ROAD_CASING) == null) {
    style.addLayer(
      LineLayer(LYR_FOUND_ROAD_CASING, SRC_FOUND_ROAD).withProperties(
        PropertyFactory.lineColor(android.graphics.Color.WHITE),
        PropertyFactory.lineWidth(10.0f),
        PropertyFactory.lineOpacity(1.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_FOUND_ROAD) == null) {
    style.addLayer(
      LineLayer(LYR_FOUND_ROAD, SRC_FOUND_ROAD).withProperties(
        PropertyFactory.lineColor(RoadColors.PinPurple.toArgb()),
        PropertyFactory.lineWidth(6.0f),
        PropertyFactory.lineOpacity(0.95f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }

  if (style.getLayer(LYR_UNCERTAIN) == null) {
    style.addLayer(
      LineLayer(LYR_UNCERTAIN, SRC_UNCERTAIN).withProperties(
        PropertyFactory.lineColor(RoadColors.StatusUnverified.toArgb()),
        PropertyFactory.lineWidth(3.5f),
        PropertyFactory.lineDasharray(arrayOf(2.0f, 1.5f)),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
      ),
    )
  }

  if (style.getLayer(LYR_STUBS_CASING) == null) {
    style.addLayer(
      LineLayer(LYR_STUBS_CASING, SRC_STUBS).withProperties(
        PropertyFactory.lineColor(android.graphics.Color.WHITE),
        PropertyFactory.lineWidth(Expression.coalesce(Expression.get("casingWidth"), Expression.literal(9.0f))),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineOpacity(1.0f),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_STUBS) == null) {
    style.addLayer(
      LineLayer(LYR_STUBS, SRC_STUBS).withProperties(
        PropertyFactory.lineColor(Expression.get("color")),
        PropertyFactory.lineWidth(Expression.coalesce(Expression.get("width"), Expression.literal(5.0f))),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineOpacity(0.92f),
      ),
    )
  }

  if (style.getLayer(LYR_JUNCTION_DOT) == null) {
    style.addLayer(
      CircleLayer(LYR_JUNCTION_DOT, SRC_JUNCTION_DOT).withProperties(
        PropertyFactory.circleRadius(5.0f),
        PropertyFactory.circleColor(Expression.get("color")),
        PropertyFactory.circleStrokeWidth(2.0f),
        PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
        PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_ROUTE_CASING) == null) {
    style.addLayer(
      LineLayer(LYR_ROUTE_CASING, SRC_ROUTE).withProperties(
        PropertyFactory.lineColor(android.graphics.Color.WHITE),
        PropertyFactory.lineWidth(10.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineOpacity(1.0f),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_ROUTE) == null) {
    style.addLayer(
      LineLayer(LYR_ROUTE, SRC_ROUTE).withProperties(
        PropertyFactory.lineColor(RoadColors.Primary.toArgb()),
        PropertyFactory.lineWidth(6.0f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
    )
  }

  if (style.getLayer(LYR_CONE) == null) {
    style.addLayer(
      FillLayer(LYR_CONE, SRC_CONE).withProperties(
        PropertyFactory.fillColor(RoadColors.Primary.toArgb()),
        PropertyFactory.fillOpacity(0.22f),
      ),
    )
  }

  if (style.getLayer(LYR_USER_HALO) == null) {
    style.addLayer(
      CircleLayer(LYR_USER_HALO, SRC_USER).withProperties(
        PropertyFactory.circleRadius(12f),
        PropertyFactory.circleColor(android.graphics.Color.WHITE),
        PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
      ),
    )
  }

  if (style.getLayer(LYR_USER_DOT) == null) {
    style.addLayer(
      CircleLayer(LYR_USER_DOT, SRC_USER).withProperties(
        PropertyFactory.circleRadius(8.5f),
        PropertyFactory.circleColor(RoadColors.Primary.toArgb()),
        PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
      ),
    )
  }

  if (style.getLayer(LYR_USER_CHEVRON) == null) {
    style.addLayer(
      SymbolLayer(LYR_USER_CHEVRON, SRC_USER).withProperties(
        PropertyFactory.iconImage(IMG_USER_CHEVRON),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        PropertyFactory.iconRotate(Expression.get("bearing")),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  if (style.getLayer(LYR_USER_MOCK_BADGE) == null) {
    style.addLayer(
      SymbolLayer(LYR_USER_MOCK_BADGE, SRC_USER).withProperties(
        PropertyFactory.iconImage(IMG_MOCK_LOCK),
        PropertyFactory.iconOffset(arrayOf(10f, -10f)),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.visibility(Property.NONE),
      ),
    )
  }

  // Saved place pins sit below feature pins (LYR_PINS) so they never cover 1A, R1, etc.
  if (style.getLayer(LYR_SAVED_PINS) == null) {
    style.addLayer(
      SymbolLayer(LYR_SAVED_PINS, SRC_SAVED_PINS).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
      ),
    )
  }

  if (style.getLayer(LYR_FOUND_PIN) == null) {
    style.addLayer(
      SymbolLayer(LYR_FOUND_PIN, SRC_FOUND_PIN).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
      ),
    )
  }

  if (style.getLayer(LYR_LANDMARKS) == null) {
    style.addLayer(
      SymbolLayer(LYR_LANDMARKS, SRC_LANDMARKS).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(false),
        PropertyFactory.iconIgnorePlacement(false),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
      ).apply { minZoom = 14.2f },
    )
  }

  if (style.getLayer(LYR_PINS) == null) {
    style.addLayer(
      SymbolLayer(LYR_PINS, SRC_PINS).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
      ),
    )
  }

  // Street names drawn by MapLibre itself (replace 1A/2 pins): placed on the render thread,
  // glued to the map, with built-in collision fade. Ordered nearest-first in FeatureCollection
  // without symbolSortKey to avoid MapLibre Worker thread expression layout aborts.
  // Whole roundabout at once: name in the ring centre, "exit ordinal + street" on every exit.
  if (style.getLayer(LYR_ROUNDABOUT) == null) {
    style.addLayer(
      SymbolLayer(LYR_ROUNDABOUT, SRC_ROUNDABOUT).withProperties(
        PropertyFactory.textField(Expression.get("label")),
        PropertyFactory.textSize(13f),
        PropertyFactory.textColor(RoadColors.PinPurple.toArgb()),
        PropertyFactory.textOpacity(Expression.get("alpha")),
        PropertyFactory.textHaloColor(android.graphics.Color.WHITE),
        PropertyFactory.textHaloWidth(2.0f),
        PropertyFactory.textAllowOverlap(true),
        PropertyFactory.textIgnorePlacement(true),
      ),
    )
  }

  if (style.getLayer(LYR_STREET_LABELS) == null) {
    // Street-name badges (bitmap, like the landmark pins): Android shapes Arabic correctly and the
    // badge reads on both light and dark maps. MapLibre still does collision with fade.
    style.addLayer(
      SymbolLayer(LYR_STREET_LABELS, SRC_STREET_LABELS).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
        // No collision: with collision on, every camera move / data update re-ran placement and
        // badges blinked out and back. Stacking is prevented in StreetLabelPlanner instead.
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconPadding(2f),
      ),
    )
  }
}

/**
 * Day/night colors (from [HudColors]) and size-class scaling (line widths, circle radii, label sizes) for the
 * layers made by [setupHudLayers]. Base values are the PHONE values there; PHONE scale is 1, so phones are
 * unchanged. Re-run when the map theme or size class changes. Float math throughout: MapLibre numbers are Float.
 */
internal fun applyHudMapTheme(style: Style, isMapDark: Boolean, sizeClass: HudSizeClass) {
  val c = HudColors.forDark(isMapDark)
  val k = sizeClass.lineScale()
  val accent = c.accent.toArgb()
  fun line(id: String, base: Float, vararg extra: org.maplibre.android.style.layers.PropertyValue<*>) {
    (style.getLayer(id) as? LineLayer)?.setProperties(PropertyFactory.lineWidth(base * k), *extra)
  }
  fun dot(id: String, radius: Float, stroke: Float) {
    (style.getLayer(id) as? CircleLayer)?.setProperties(
      PropertyFactory.circleRadius(radius * k),
      PropertyFactory.circleStrokeWidth(stroke * k),
    )
  }
  fun text(id: String, baseSp: Float, halo: Float) {
    (style.getLayer(id) as? SymbolLayer)?.setProperties(
      PropertyFactory.textSize(sizeClass.mapTextSp(baseSp, HudRole.SECONDARY)),
      PropertyFactory.textHaloWidth(halo * k),
    )
  }
  line(LYR_DEBUG_EDGES, 3.0f)
  line(LYR_SAVED_STREETS_CASING, 8.5f)
  line(LYR_SAVED_STREETS, 4.5f)
  // Trip trail casing stays on in both themes (dark outline on the dark map).
  line(
    LYR_TRIP_CASING, 9.0f,
    PropertyFactory.lineColor(if (isMapDark) android.graphics.Color.rgb(16, 20, 24) else android.graphics.Color.WHITE),
  )
  line(LYR_TRIP, 5.0f)
  line(LYR_FOUND_ROAD_CASING, 10.0f)
  line(LYR_FOUND_ROAD, 6.0f)
  line(LYR_UNCERTAIN, 3.5f, PropertyFactory.lineColor(c.warning.toArgb()))
  line(LYR_ROUTE_CASING, 10.0f)
  line(LYR_ROUTE, 6.0f, PropertyFactory.lineColor(accent))
  (style.getLayer(LYR_STUBS_CASING) as? LineLayer)?.setProperties(
    PropertyFactory.lineWidth(Expression.product(Expression.coalesce(Expression.get("casingWidth"), Expression.literal(9.0f)), Expression.literal(k))),
  )
  (style.getLayer(LYR_STUBS) as? LineLayer)?.setProperties(
    PropertyFactory.lineWidth(Expression.product(Expression.coalesce(Expression.get("width"), Expression.literal(5.0f)), Expression.literal(k))),
  )
  dot(LYR_TRIP_ENDS, 7.0f, 2.5f)
  dot(LYR_JUNCTION_DOT, 5.0f, 2.0f)
  (style.getLayer(LYR_USER_DOT) as? CircleLayer)?.setProperties(
    PropertyFactory.circleRadius(8.5f * k),
    PropertyFactory.circleColor(accent),
  )
  (style.getLayer(LYR_USER_HALO) as? CircleLayer)?.setProperties(
    PropertyFactory.circleRadius((if (isMapDark) 12f else 10.5f) * k),
    PropertyFactory.circleStrokeWidth((if (isMapDark) 0f else 1.0f) * k),
    PropertyFactory.circleStrokeColor(android.graphics.Color.argb(46, 11, 18, 32)),
  )
  (style.getLayer(LYR_CONE) as? FillLayer)?.setProperties(PropertyFactory.fillColor(accent))
  (style.getLayer(LYR_USER_MOCK_BADGE) as? SymbolLayer)?.setProperties(
    PropertyFactory.iconOffset(arrayOf(10f * sizeClass.geometryScale(), -10f * sizeClass.geometryScale())),
  )
  text(LYR_SAVED_STREET_LABELS, 14f, 2.0f)
  text(LYR_ROUNDABOUT, 13f, 2.0f)
}

internal fun buildRasterStyleJson(tileUrlTemplate: String): String =
  """
  {
    "version": 8,
    "sources": {
      "osm-tiles": {
        "type": "raster",
        "tiles": ["$tileUrlTemplate"],
        "tileSize": 256
      }
    },
    "layers": [
      {
        "id": "osm-raster-layer",
        "type": "raster",
        "source": "osm-tiles"
      }
    ]
  }
  """.trimIndent()

/** Native image memory grew without bound on long drives: drop images no sync has used for a while. */
internal fun pruneHudImages(style: Style, cache: HudSyncCache) {
  if (cache.dynamicImages.size <= 64) return
  val stale = cache.dynamicImages.filterValues { cache.syncCounter - it > 20 }.keys
  for (id in stale) {
    runCatching { style.removeImage(id) }
    cache.dynamicImages.remove(id)
  }
}
