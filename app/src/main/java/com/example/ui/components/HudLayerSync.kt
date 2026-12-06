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

/** A badge keeps its anchor while the re-analysed junction stays this close. */
internal const val BADGE_ANCHOR_HOLD_M = 25.0
/** Nearest N street callouts show the name; farther ones collapse to the ordinal plate only. */
internal const val FULL_CALLOUT_COUNT = 2
/** One side of the road: badges closer than this along the road would stack; the nearer one wins. */
internal const val BADGE_SAME_SIDE_GAP_M = 35.0
/** Room above the anchor that a badge needs (it hangs upward from the junction). */
internal const val BADGE_PANEL_CLEARANCE_DP = 44f
/** A badge that would cover another is lifted on a longer stem in these steps (dp), else dropped. */
internal const val BADGE_LIFT_STEP_DP = 18f
internal const val BADGE_LIFT_STEPS = 5
/** Free space a newly shown / lowered badge needs: anchor jitter below this never toggles a badge. */
internal const val BADGE_HYSTERESIS_DP = 6f

/** One street badge between measuring (screen card rect) and drawing (with the chosen stem). */
internal class StreetBadgeDraft(
  val key: String,
  val spec: StreetLabelPlanner.LabelSpec,
  val anchorPt: Point,
  val screenX: Float?,
  val screenY: Float?,
  /** Card rect relative to the junction (px) at the shortest stem; null if the bitmap failed. */
  val card: RectF?,
  val colorInt: Int,
  /** Registers the badge image with this extra stem (px) if needed; returns its icon id. */
  val draw: (Int) -> String,
)

internal class HudSyncCache {
  var lastThemeLayerKey: Any? = null
  var lastUserLayerModeKey: Any? = null
  var lastUserGeoKey: Any? = null
  var lastConeGeoKey: Any? = null
  var lastUncertainKey: Any? = null
  var lastStubsKey: Any? = null
  var lastJunctionDotsKey: Any? = null
  var lastPinsKey: Any? = null
  var lastStreetLabelsKey: Any? = null
  var lastSavedStreetsKey: Any? = null
  var lastSavedPinsKey: Any? = null
  var lastFoundRoadKey: Any? = null
  var lastFoundPinKey: Any? = null
  var lastRouteKey: Any? = null
  var lastTripKey: Any? = null
  var lastDebugEdgesKey: Any? = null
  var lastLandmarksKey: Any? = null
  var lastRoundaboutKey: Any? = null
  val registeredStreetBadges = LinkedHashSet<String>()
  /** Pin / landmark / saved-pin images added to the style -> sync counter when last used. */
  val dynamicImages = HashMap<String, Long>()
  var syncCounter = 0L
  var previousStreetBadges: Set<String> = emptySet()
  /** Last anchor per street badge (side|name): small re-analysis jitter must not move the badge. */
  val streetBadgeAnchors = HashMap<String, GeoPoint>()
  /** Last screen de-overlap decisions (hysteresis input). */
  var streetBadgeLayout = StreetLabelPlanner.BadgeLayout()
  /** Card rect relative to the junction per badge image (lift 0), measured when the bitmap is made. */
  val streetBadgeCards = HashMap<String, RectF>()
}

internal val hudSyncCaches = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Style, HudSyncCache>())

internal fun safePoint(pt: GeoPoint): Point? {
  if (!pt.lat.isFinite() || !pt.lon.isFinite()) return null
  return Point.fromLngLat(GeoMath.normalizeLon(pt.lon), GeoMath.clampMercatorLat(pt.lat))
}

internal fun safeLinePoints(pts: List<GeoPoint>): List<Point>? {
  val mapped = pts.mapNotNull(::safePoint)
  return if (mapped.size >= 2) mapped else null
}

internal fun syncHudLayers(
  context: Context,
  map: MapLibreMap? = null,
  style: Style,
  uiState: RoadHudUiState,
  isMapDark: Boolean,
  isPanelExpanded: Boolean = false,
  chasePose: ChaseCameraPose? = null,
  /** Screen pixels covered by the top HUD panel: no street badge is drawn under it. */
  panelBottomPx: Float = 0f,
  /** Feature lists built off main by [buildHudFeatures] for the same uiState/pose; null = build here. */
  prebuilt: HudFeatureBuild? = null,
) {
  if (!style.isFullyLoaded) return
  val cache = synchronized(hudSyncCaches) { hudSyncCaches.getOrPut(style) { HudSyncCache() } }
  cache.syncCounter++
  pruneHudImages(style, cache)
  val hideBuildings = uiState.settings.performanceModeEnabled || uiState.isEffectiveLowQuality
  val themeLayerKey = Triple(isMapDark, hideBuildings, uiState.isOverviewMode)
  if (cache.lastThemeLayerKey != themeLayerKey) {
    cache.lastThemeLayerKey = themeLayerKey
    val lightVis = if (isMapDark) Property.NONE else Property.VISIBLE
    style.getLayer(LYR_STUBS_CASING)?.setProperties(PropertyFactory.visibility(lightVis))
    style.getLayer(LYR_JUNCTION_DOT)?.setProperties(PropertyFactory.visibility(lightVis))
    style.getLayer(LYR_ROUTE_CASING)?.setProperties(PropertyFactory.visibility(lightVis))
    style.getLayer(LYR_SAVED_STREETS_CASING)?.setProperties(PropertyFactory.visibility(lightVis))
    style.getLayer(LYR_FOUND_ROAD_CASING)?.setProperties(PropertyFactory.visibility(lightVis))
    // Trip trail casing stays on in both themes (dark outline on the dark map).
    style.getLayer(LYR_TRIP_CASING)?.setProperties(
      PropertyFactory.lineColor(if (isMapDark) android.graphics.Color.rgb(16, 20, 24) else android.graphics.Color.WHITE),
    )
    style.getLayer(LYR_USER_HALO)?.setProperties(
      PropertyFactory.circleRadius(if (isMapDark) 12f else 10.5f),
      PropertyFactory.circleStrokeWidth(if (isMapDark) 0f else 1.0f),
      PropertyFactory.circleStrokeColor(android.graphics.Color.argb(46, 11, 18, 32)),
    )
    val buildingVis = if (hideBuildings) Property.NONE else Property.VISIBLE
    style.layers.filterIsInstance<FillExtrusionLayer>().forEach { layer ->
      layer.setProperties(PropertyFactory.visibility(buildingVis))
    }
    val landmarkLayer = style.getLayer(LYR_LANDMARKS) as? SymbolLayer
    landmarkLayer?.minZoom = if (uiState.isOverviewMode) 0f else 14.2f
  }

  val chaseActive = uiState.settings.chaseCameraEnabled

  // 1) User dot / chase chevron, mock lock badge & heading cone
  val loc = uiState.location
  val renderPoint = uiState.displayLocationPoint ?: loc?.point
  val renderHeading = (uiState.displayHeadingDeg ?: loc?.headingDeg)?.takeIf { it.isFinite() }
  val pt = renderPoint?.let(::safePoint)
  val hasValidUser = pt != null && renderPoint != null && renderHeading != null
  val mockBadgeOn = DevMode.isOn && uiState.isMockModeActive

  val userModeKey = Triple(hasValidUser, chaseActive, mockBadgeOn)
  if (cache.lastUserLayerModeKey != userModeKey) {
    cache.lastUserLayerModeKey = userModeKey
    if (hasValidUser) {
      if (chaseActive) {
        if (style.getImage(IMG_USER_CHEVRON) == null) {
          style.addImage(IMG_USER_CHEVRON, createUserChevronBitmap(context))
        }
        style.getLayer(LYR_USER_CHEVRON)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
        style.getLayer(LYR_USER_HALO)?.setProperties(PropertyFactory.visibility(Property.NONE))
        style.getLayer(LYR_USER_DOT)?.setProperties(PropertyFactory.visibility(Property.NONE))
      } else {
        style.getLayer(LYR_USER_CHEVRON)?.setProperties(PropertyFactory.visibility(Property.NONE))
        style.getLayer(LYR_USER_HALO)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
        style.getLayer(LYR_USER_DOT)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
      }
      style.getLayer(LYR_USER_MOCK_BADGE)?.setProperties(
        PropertyFactory.visibility(
          if (mockBadgeOn) {
            if (style.getImage(IMG_MOCK_LOCK) == null) {
              style.addImage(IMG_MOCK_LOCK, createMockLockBadgeBitmap(context))
            }
            Property.VISIBLE
          } else {
            Property.NONE
          },
        ),
      )
    } else {
      style.getLayer(LYR_USER_CHEVRON)?.setProperties(PropertyFactory.visibility(Property.NONE))
      style.getLayer(LYR_USER_MOCK_BADGE)?.setProperties(PropertyFactory.visibility(Property.NONE))
    }
  }

  if (hasValidUser && pt != null && renderPoint != null && renderHeading != null) {
    val userGeoKey = listOf(pt.latitude(), pt.longitude(), renderHeading)
    if (cache.lastUserGeoKey != userGeoKey) {
      cache.lastUserGeoKey = userGeoKey
      val userFeature =
        Feature.fromGeometry(pt).apply {
          addNumberProperty("bearing", renderHeading)
        }
      style.getSourceAs<GeoJsonSource>(SRC_USER)?.setGeoJson(userFeature)
    }

    val coneDist =
      (chasePose?.headingConeMeters ?: ((if (uiState.travelMode == TravelMode.DRIVING) 85.0 else 38.0) * 0.6))
        .takeIf { it.isFinite() && it > 0.0 } ?: 38.0
    val coneGeoKey = listOf(pt.latitude(), pt.longitude(), renderHeading, coneDist)
    if (cache.lastConeGeoKey != coneGeoKey) {
      cache.lastConeGeoKey = coneGeoKey
      val conePts = mutableListOf(pt)
      for (offset in -28..28 step 7) {
        val edge = GeoMath.offsetPoint(renderPoint, (renderHeading + offset + 360.0) % 360.0, coneDist)
        safePoint(edge)?.let { conePts += it }
      }
      if (conePts.size >= 3) {
        conePts += pt
        style.getSourceAs<GeoJsonSource>(SRC_CONE)
          ?.setGeoJson(Feature.fromGeometry(Polygon.fromLngLats(listOf(conePts))))
      } else {
        style.getSourceAs<GeoJsonSource>(SRC_CONE)
          ?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
      }
    }
  } else {
    if (cache.lastUserGeoKey != null) {
      cache.lastUserGeoKey = null
      style.getSourceAs<GeoJsonSource>(SRC_USER)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
    if (cache.lastConeGeoKey != null) {
      cache.lastConeGeoKey = null
      style.getSourceAs<GeoJsonSource>(SRC_CONE)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }

  // 2) Secondary parallel road candidate outline when uncertain
  val secondary = if (uiState.matchResult.isUncertain) uiState.matchResult.secondary else null
  val uncertainKey = secondary?.way?.let { it.id to it.points.size }
  if (cache.lastUncertainKey != uncertainKey) {
    cache.lastUncertainKey = uncertainKey
    val pts = secondary?.way?.points?.let(::safeLinePoints)
    if (pts != null) {
      style.getSourceAs<GeoJsonSource>(SRC_UNCERTAIN)?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(pts)))
    } else {
      style.getSourceAs<GeoJsonSource>(SRC_UNCERTAIN)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }

  val offRoad = uiState.offRoadState
  val build = prebuilt ?: buildHudFeatures(context, uiState, isMapDark, isPanelExpanded, chasePose, hudStubClampMeters(context, map, uiState, chasePose))
  // Add every image the lists use before any setGeoJson; also refreshes the LRU stamp read by pruneHudImages.
  for ((id, make) in build.images) ensureHudImage(style, cache, id, make)
  val stubFeatures = build.stubFeatures
  val stubKeyItems = build.stubKeyItems
  val junctionDotFeatures = build.junctionDotFeatures
  val junctionDotKeyItems = build.junctionDotKeyItems
  val pinFeatures = build.pinFeatures
  val pinKeyItems = build.pinKeyItems

  val themeKey = if (isMapDark) "d" else "l"
  // Street names on the map replace the numbered pins (Settings > Street display: not "Ladder").
  val labelsMode = uiState.settings.streetDisplayMode.showsMapLabels && !uiState.isOverviewMode
  val maxPinDistanceMeters = build.maxPinDistanceMeters

  val streetLabelFeatures = mutableListOf<Feature>()
  val streetLabelKeyItems = mutableListOf<Any?>()
  val currentStreetBadges = LinkedHashSet<String>()
  if (labelsMode && !(offRoad.isOffRoad && offRoad.selectedCandidate == null)) {
    val specs = build.streetLabelSpecs
    StreetLabelTelemetry.shown = specs.size
    StreetLabelTelemetry.hidden = 0
    StreetLabelTelemetry.collisions = 0
    val badgeTopLimitPx = if (panelBottomPx > 0f) panelBottomPx + BADGE_PANEL_CLEARANCE_DP * context.resources.displayMetrics.density else 0f
    val seenAnchorKeys = HashSet<String>()
    val drafts = ArrayList<StreetBadgeDraft>()
    var rank = -1
    specs.forEach { spec ->
      val name = StreetLabelPlanner.mapLabelName(spec.name, uiState.settings.nameOrder)
      // A slow road with no real name is not a street to look for: keep it off the map.
      if (spec.isSlowLane && name == null) return@forEach
      val label = name ?: context.getString(com.example.R.string.unnamed_branch)
      val side = spec.side
      // Keep the badge where it was unless the junction really moved (re-analysis jitter).
      val anchorKey = "${side.name}|${name.orEmpty()}"
      seenAnchorKeys += anchorKey
      val prevAnchor = cache.streetBadgeAnchors[anchorKey]
      val stableAnchor =
        if (prevAnchor != null && GeoMath.haversineMeters(prevAnchor, spec.anchor) <= BADGE_ANCHOR_HOLD_M) {
          prevAnchor
        } else {
          spec.anchor.also { cache.streetBadgeAnchors[anchorKey] = it }
        }
      val anchorPt = safePoint(stableAnchor) ?: return@forEach
      val screen =
        map?.let { m ->
          runCatching { m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(anchorPt.latitude(), anchorPt.longitude())) }
            .getOrNull()
            ?.takeIf { it.x.isFinite() && it.y.isFinite() }
        }
      // Under the glass HUD panel a badge shows through as clutter: leave it to the ladder there.
      if (badgeTopLimitPx > 0f && screen != null && screen.y < badgeTopLimitPx) return@forEach
      rank++
      // "R2" / "L1": counted per side like a friend's directions ("2nd street on the right").
      val ordinal =
        uiState.sideOrdinals.ordinalFor(side, spec.name, spec.distanceMeters)?.let { n ->
          when (side) {
            RelativeDirection.LEFT -> context.getString(com.example.R.string.side_ordinal_left, n)
            RelativeDirection.RIGHT -> context.getString(com.example.R.string.side_ordinal_right, n)
            else -> null
          }
        }
      // Text = [side arrow] [side-number plate] [name]. LRM first: the paragraph stays LTR so the
      // arrow keeps its side next to Arabic names. The number is drawn as a small street-sign plate.
      val text: CharSequence =
        android.text.SpannableStringBuilder().apply {
          append("\u200E")
          if (side == RelativeDirection.LEFT) append("\u2039 ")
          if (ordinal != null) {
            val start = length
            append("\u2009$ordinal\u2009")
            val plateBg = if (isMapDark) 0xFFE8EDF3.toInt() else 0xFF1F2B3A.toInt()
            val plateFg = if (isMapDark) 0xFF0B1220.toInt() else android.graphics.Color.WHITE
            setSpan(android.text.style.BackgroundColorSpan(plateBg), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.ForegroundColorSpan(plateFg), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" ")
          }
          // Beyond the 2 nearest, only the ordinal badge ("R3") so stacked callouts do not hide the roads.
          if (rank < FULL_CALLOUT_COUNT || ordinal == null) append(label)
          if (side == RelativeDirection.RIGHT && (rank < FULL_CALLOUT_COUNT || ordinal == null)) append(" \u203A")
        }
      val textKey = "${side.name}|${ordinal.orEmpty()}|$label"
      // Can I enter? Blocked / one-way against = red; how it is reached goes on a second line.
      val blocked = spec.status == com.example.data.model.BranchStatus.BLOCKED
      val accessNote =
        when {
          blocked -> context.getString(com.example.R.string.badge_no_entry)
          spec.relation == com.example.data.model.PassByRelation.NOT_CONNECTED -> context.getString(com.example.R.string.relation_not_connected)
          spec.relation == com.example.data.model.PassByRelation.ACROSS_MEDIAN -> context.getString(com.example.R.string.relation_across_median)
          spec.relation == com.example.data.model.PassByRelation.GRADE_SEPARATED -> context.getString(com.example.R.string.relation_overpass)
          spec.relation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP -> context.getString(com.example.R.string.badge_via_slow_lane)
          else -> null
        }
      // Color only where it means something: no entry = red, only via the slow lane = amber,
      // nearest street = accent; everything else neutral.
      val accentStroke = blocked || spec.relation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP || rank == 0
      // The badge card is dark on both map themes: its accent always uses the on-dark colours.
      val badgeAccent =
        when {
          blocked -> RoadSemanticColors.Blocked
          spec.relation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP -> RoadSemanticColors.SlowLane
          rank == 0 -> RoadSemanticColors.Nearest
          else -> RoadSemanticColors.Neutral
        }.toArgb()
      val colorInt =
        when {
          blocked -> (if (isMapDark) RoadSemanticColors.Blocked else RoadSemanticColors.BlockedOnLight).toArgb()
          spec.relation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP ->
            (if (isMapDark) RoadSemanticColors.SlowLane else RoadSemanticColors.SlowLaneOnLight).toArgb()
          rank == 0 -> (if (isMapDark) RoadSemanticColors.Nearest else RoadSemanticColors.NearestOnLight).toArgb()
          else -> (if (isMapDark) RoadSemanticColors.Neutral else RoadSemanticColors.NeutralOnLight).toArgb()
        }
      val hang =
        when (side) {
          RelativeDirection.LEFT -> -1
          RelativeDirection.RIGHT -> 1
          else -> 0
        }
      val baseIconId = "sl_${textKey.hashCode()}_${accessNote.hashCode()}_${colorInt}_${badgeAccent}_${if (rank == 0) "b" else "n"}_h${hang}_$themeKey"
      val emphasized = rank == 0
      val draw = { lift: Int ->
        val iconId = if (lift == 0) baseIconId else "${baseIconId}_l$lift"
        if (style.getImage(iconId) == null || (lift == 0 && baseIconId !in cache.streetBadgeCards)) {
          val card = RectF()
          val bmp = createStreetNameBadgeBitmap(context, text, badgeAccent, isMapDark, emphasized, note = accessNote, hang = hang, accentStroke = accentStroke, liftPx = lift, cardOut = card)
          if (bmp.width > 0 && bmp.height > 0) {
            style.addImage(iconId, bmp)
            cache.registeredStreetBadges += iconId
            if (lift == 0) cache.streetBadgeCards[baseIconId] = card
          }
        }
        iconId
      }
      // Card size is measured once per badge text (lift 0); a lifted badge's card is the same rect moved up.
      if (baseIconId !in cache.streetBadgeCards) draw(0)
      drafts += StreetBadgeDraft(
        // side|name survives re-analysis (spec.id has a geo cell); spec.id for unnamed / repeated names.
        key = if (name != null && drafts.none { it.key == anchorKey }) anchorKey else spec.id,
        spec = spec,
        anchorPt = anchorPt,
        screenX = screen?.x,
        screenY = screen?.y,
        card = cache.streetBadgeCards[baseIconId],
        colorInt = colorInt,
        draw = draw,
      )
    }
    cache.streetBadgeAnchors.keys.retainAll(seenAnchorKeys)

    // Screen-space de-overlap (MapLibre collision is off because it made badges blink): nearest
    // first, a colliding badge gets a longer stem or is left to the ladder; hysteresis keeps it steady.
    val density = context.resources.displayMetrics.density
    val liftSteps = (0..BADGE_LIFT_STEPS).map { (it * BADGE_LIFT_STEP_DP * density).roundToInt().toFloat() }
    // On a pitched map MapLibre scales viewport-aligned icons by clamp(0.5 + 0.5 * centreDepth / anchorDepth, 0, 4).
    // Ground metres per screen px along a row grows with depth, so its ratio stands in for the depth ratio.
    val centre = map?.let { m -> runCatching { m.cameraPosition.target?.let { m.projection.toScreenLocation(it) } }.getOrNull() }
    fun metresPerPx(y: Float): Double? {
      val m = map ?: return null
      val cx = centre?.x ?: return null
      return runCatching {
        val a = m.projection.fromScreenLocation(android.graphics.PointF(cx - 50f, y))
        val b = m.projection.fromScreenLocation(android.graphics.PointF(cx + 50f, y))
        GeoMath.haversineMeters(GeoPoint(a.latitude, a.longitude), GeoPoint(b.latitude, b.longitude)) / 100.0
      }.getOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }
    val centreMpp = centre?.let { metresPerPx(it.y) }
    val layout =
      StreetLabelPlanner.placeBadges(
        candidates =
          drafts.mapNotNull { d ->
            val c = d.card ?: return@mapNotNull null
            val x = d.screenX ?: return@mapNotNull null
            val y = d.screenY ?: return@mapNotNull null
            val anchorMpp = if (centreMpp != null) metresPerPx(y) else null
            val s = if (centreMpp != null && anchorMpp != null) (0.5 + 0.5 * centreMpp / anchorMpp).coerceIn(0.5, 4.0).toFloat() else 1f
            StreetLabelPlanner.BadgeCandidate(d.key, x + c.left * s, y + c.top * s, x + c.right * s, y + c.bottom * s, d.spec.distanceMeters, scale = s)
          },
        previous = cache.streetBadgeLayout,
        liftSteps = liftSteps,
        marginPx = BADGE_HYSTERESIS_DP * density,
        topLimitPx = if (panelBottomPx > 0f) panelBottomPx else Float.NEGATIVE_INFINITY,
      )
    cache.streetBadgeLayout = layout
    StreetLabelTelemetry.shown = drafts.size - layout.hidden.size
    StreetLabelTelemetry.hidden = layout.hidden.size
    StreetLabelTelemetry.collisions = layout.hidden.size + layout.lifts.values.count { it > 0f }
    if (cache.streetBadgeCards.size > 64) cache.streetBadgeCards.keys.retainAll(cache.registeredStreetBadges)

    drafts.forEach { d ->
      if (d.key in layout.hidden) return@forEach
      val spec = d.spec
      val anchorPt = d.anchorPt
      val colorInt = d.colorInt
      // No screen position (map not ready): plain badge at the junction, as before.
      val iconId = d.draw((layout.lifts[d.key] ?: 0f).roundToInt())
      currentStreetBadges += iconId
      val f = Feature.fromGeometry(anchorPt)
      f.addStringProperty("iconId", iconId)
      spec.featureIndex?.let { f.addNumberProperty("featureIndex", it) }
      streetLabelFeatures += f
      java.util.Collections.addAll(streetLabelKeyItems, iconId, spec.featureIndex, anchorPt.latitude(), anchorPt.longitude())
      // Colour the street itself (not only the badge), like the base map colours big roads.
      val tint = safeLinePoints(StreetLabelPlanner.clipStreetNear(spec.streetPoints, spec.anchor))
      if (tint != null) {
        val hex = String.format("#%06X", 0xFFFFFF and colorInt)
        val tf = Feature.fromGeometry(LineString.fromLngLats(tint))
        tf.addStringProperty("color", hex)
        tf.addNumberProperty("width", 6.0f)
        tf.addNumberProperty("casingWidth", 9.5f)
        stubFeatures += tf
        java.util.Collections.addAll(stubKeyItems, hex, tint.first().latitude(), tint.first().longitude(), tint.last().latitude(), tint.size)
      }
    }
  }
  if (cache.lastStreetLabelsKey != streetLabelKeyItems) {
    cache.lastStreetLabelsKey = streetLabelKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_STREET_LABELS)?.setGeoJson(FeatureCollection.fromFeatures(streetLabelFeatures))
    if (cache.registeredStreetBadges.size > 48) {
      val iter = cache.registeredStreetBadges.iterator()
      while (iter.hasNext() && cache.registeredStreetBadges.size > 24) {
        val staleId = iter.next()
        if (staleId !in currentStreetBadges && staleId !in cache.previousStreetBadges) {
          runCatching { style.removeImage(staleId) }
          iter.remove()
        }
      }
    }
    cache.previousStreetBadges = currentStreetBadges
  }
  if (cache.lastStubsKey != stubKeyItems) {
    cache.lastStubsKey = stubKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_STUBS)?.setGeoJson(FeatureCollection.fromFeatures(stubFeatures))
  }
  if (cache.lastJunctionDotsKey != junctionDotKeyItems) {
    cache.lastJunctionDotsKey = junctionDotKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_JUNCTION_DOT)?.setGeoJson(FeatureCollection.fromFeatures(junctionDotFeatures))
  }
  if (cache.lastPinsKey != pinKeyItems) {
    cache.lastPinsKey = pinKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_PINS)?.setGeoJson(FeatureCollection.fromFeatures(pinFeatures))
  }

  // 4) Saved Pins: lists built in buildHudFeatures
  val savedPinFeatures = build.savedPinFeatures
  val savedPinKeyItems = build.savedPinKeyItems
  val savedStreetFeatures = build.savedStreetFeatures
  val savedStreetKeyItems = build.savedStreetKeyItems
  val purpleInt = RoadColors.PinPurple.toArgb()

  if (cache.lastSavedStreetsKey != savedStreetKeyItems) {
    cache.lastSavedStreetsKey = savedStreetKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_SAVED_STREETS)
      ?.setGeoJson(FeatureCollection.fromFeatures(savedStreetFeatures))
  }
  if (cache.lastSavedPinsKey != savedPinKeyItems) {
    cache.lastSavedPinsKey = savedPinKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_SAVED_PINS)
      ?.setGeoJson(FeatureCollection.fromFeatures(savedPinFeatures))
  }

  // 4b) Active Find-on-my-road highlight in #7B3FE4 (never adds saved pin, never auto-draws route)
  val activeFound = uiState.activeFoundRoad
  val foundRoadKey = activeFound?.let { Triple(it.id, it.polyline.size, it.entryPoint) }
  if (cache.lastFoundRoadKey != foundRoadKey) {
    cache.lastFoundRoadKey = foundRoadKey
    val foundPts = activeFound?.polyline?.let(::safeLinePoints)
    if (foundPts != null) {
      style.getSourceAs<GeoJsonSource>(SRC_FOUND_ROAD)?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(foundPts)))
    } else {
      style.getSourceAs<GeoJsonSource>(SRC_FOUND_ROAD)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }
  val foundPinKey = activeFound?.let { listOf(it.id, uiState.settings.nameOrder, themeKey, it.entryPoint) }
  if (cache.lastFoundPinKey != foundPinKey) {
    cache.lastFoundPinKey = foundPinKey
    val entryPt = activeFound?.entryPoint?.let(::safePoint)
    if (activeFound != null && entryPt != null) {
      val (foundFirst, foundSecond) = resolveDisplayLines(activeFound.name, uiState.settings.nameOrder)
      val foundTitle =
        listOfNotNull(foundFirst, foundSecond)
          .joinToString("\n")
          .ifBlank { activeFound.name.ref ?: activeFound.placeType }
      val iconId = "found_pin_${activeFound.id}_${foundTitle.hashCode()}_$themeKey"
      ensureHudImage(style, cache, iconId) { createSavedPinWithCapsuleBitmap(context, foundTitle, purpleInt, isMapDark) }
      val pf = Feature.fromGeometry(entryPt)
      pf.addStringProperty("iconId", iconId)
      style.getSourceAs<GeoJsonSource>(SRC_FOUND_PIN)?.setGeoJson(FeatureCollection.fromFeatures(listOf(pf)))
    } else {
      style.getSourceAs<GeoJsonSource>(SRC_FOUND_PIN)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }

  // 4c) Opened trip-history trail with start/end markers (cleared when the trip is closed)
  val viewedTrip = uiState.viewedTrip
  val tripKey = viewedTrip?.let { listOf(it.id, it.points.size) }
  if (cache.lastTripKey != tripKey) {
    cache.lastTripKey = tripKey
    val tripPts = viewedTrip?.points?.let(::safeLinePoints)
    if (tripPts != null) {
      style.getSourceAs<GeoJsonSource>(SRC_TRIP)?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(tripPts)))
      val start = Feature.fromGeometry(tripPts.first()).apply { addStringProperty("color", TRIP_START_COLOR) }
      val end = Feature.fromGeometry(tripPts.last()).apply { addStringProperty("color", TRIP_LINE_COLOR) }
      style.getSourceAs<GeoJsonSource>(SRC_TRIP_ENDS)?.setGeoJson(FeatureCollection.fromFeatures(listOf(start, end)))
    } else {
      style.getSourceAs<GeoJsonSource>(SRC_TRIP)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
      style.getSourceAs<GeoJsonSource>(SRC_TRIP_ENDS)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }

  // 5) Active route polyline (only when explicitly requested via "Route" button)
  val route =
    if (uiState.activeRoutePinId != null || uiState.isRoutingToFoundRoad) uiState.explicitRoute
    else null
  val routeKey = route?.let { listOf(it.polyline.size, it.polyline.firstOrNull(), it.polyline.lastOrNull()) }
  if (cache.lastRouteKey != routeKey) {
    cache.lastRouteKey = routeKey
    val routePts = route?.polyline?.let(::safeLinePoints)
    if (routePts != null) {
      style.getSourceAs<GeoJsonSource>(SRC_ROUTE)?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(routePts)))
    } else {
      style.getSourceAs<GeoJsonSource>(SRC_ROUTE)?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }
  }

  // 6) Part C: Developer "Show graph edges on map" overlay (light map: teal/magenta/black; dark map: cyan/magenta/white)
  val showDebugEdges = DevMode.isOn && uiState.settings.showGraphEdges && uiState.debugGraphEdges.isNotEmpty()
  val debugEdgesKey = if (showDebugEdges) Pair(isMapDark, uiState.debugGraphEdges) else isMapDark
  if (cache.lastDebugEdgesKey != debugEdgesKey) {
    cache.lastDebugEdgesKey = debugEdgesKey
    val debugEdgeFeatures =
      if (showDebugEdges) {
        uiState.debugGraphEdges.mapNotNull { edge ->
          val edgePts = safeLinePoints(edge.points) ?: return@mapNotNull null
          val hex = debugGraphEdgeColorHex(edge.category, isMapDark)
          val feat = Feature.fromGeometry(LineString.fromLngLats(edgePts))
          feat.addStringProperty("color", hex)
          feat
        }
      } else {
        emptyList()
      }
    style.getSourceAs<GeoJsonSource>(SRC_DEBUG_EDGES)
      ?.setGeoJson(FeatureCollection.fromFeatures(debugEdgeFeatures))
  }

  // 7) Notable landmarks along the road ahead (zoom >= 14.2 normally, always in Overview)
  val landmarkFeatures = build.landmarkFeatures
  val landmarkKeyItems = build.landmarkKeyItems
  if (cache.lastLandmarksKey != landmarkKeyItems) {
    cache.lastLandmarksKey = landmarkKeyItems.toList()
    style.getSourceAs<GeoJsonSource>(SRC_LANDMARKS)
      ?.setGeoJson(FeatureCollection.fromFeatures(landmarkFeatures))
  }

  // 8) Roundabout overview: one stable feature set; passed exits dimmed (or hidden when the setting is off).
  val rb = uiState.roundabout
  val showPassed = uiState.settings.showPassedStreets
  val rbKey = rb?.let { Triple(it.id to it.exits.map { e -> e.wayId to e.name?.primaryText }, uiState.roundaboutPassedExits, showPassed) }
  if (cache.lastRoundaboutKey != rbKey) {
    cache.lastRoundaboutKey = rbKey
    val feats = mutableListOf<Feature>()
    if (rb != null) {
      fun add(p: GeoPoint, label: String, alpha: Float) {
        val sp = safePoint(p) ?: return
        feats += Feature.fromGeometry(sp).apply {
          addStringProperty("label", label)
          addNumberProperty("alpha", alpha)
        }
      }
      rb.name?.primaryText?.let { add(rb.center, it, 1f) }
      for (e in rb.exits) {
        val passed = e.ordinal <= uiState.roundaboutPassedExits
        if (passed && !showPassed) continue
        add(e.labelPoint, listOfNotNull(e.ordinal.toString(), e.name?.primaryText).joinToString(" · "), if (passed) 0.4f else 1f)
      }
    }
    style.getSourceAs<GeoJsonSource>(SRC_ROUNDABOUT)?.setGeoJson(FeatureCollection.fromFeatures(feats))
  }
}

/** Adds a style image once per style (no getImage copy per sync) and marks it used for [pruneHudImages]. */
internal inline fun ensureHudImage(style: Style, cache: HudSyncCache, id: String, make: () -> android.graphics.Bitmap) {
  if (cache.dynamicImages.put(id, cache.syncCounter) == null) style.addImage(id, make())
}
