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

internal const val SRC_DEBUG_EDGES = "src_debug_edges"
internal const val SRC_SAVED_STREETS = "src_saved_streets"
internal const val SRC_SAVED_PINS = "src_saved_pins"
internal const val SRC_CONE = "src_user_cone"
internal const val SRC_USER = "src_user_dot"
internal const val SRC_STUBS = "src_selected_stubs"
internal const val SRC_UNCERTAIN = "src_uncertain_road"
internal const val SRC_ROUTE = "src_explicit_route"
internal const val SRC_FOUND_ROAD = "src_found_road"
internal const val SRC_TRIP = "src_trip_history"
internal const val SRC_TRIP_ENDS = "src_trip_history_ends"
internal const val LYR_TRIP_CASING = "lyr_trip_history_casing"
internal const val LYR_TRIP = "lyr_trip_history"
internal const val LYR_TRIP_ENDS = "lyr_trip_history_ends"
internal const val TRIP_LINE_COLOR = "#FF375F"
internal const val TRIP_START_COLOR = "#30D158"
private const val LIVE_FALLBACK_MIN_GAP_MS = 10_000L
internal const val SRC_FOUND_PIN = "src_found_pin"
internal const val SRC_JUNCTION_DOT = "src_junction_dot"
internal const val SRC_PINS = "src_feature_pins"
internal const val SRC_STREET_LABELS = "src_street_labels"
internal const val LYR_STREET_LABELS = "lyr_street_labels"
internal const val SRC_LANDMARKS = "src_landmarks_ahead"
internal const val SRC_ROUNDABOUT = "src_roundabout_overview"
internal const val LYR_ROUNDABOUT = "lyr_roundabout_overview"

internal const val LYR_DEBUG_EDGES = "lyr_debug_edges"
internal const val LYR_SAVED_STREETS_CASING = "lyr_saved_streets_casing"
internal const val LYR_SAVED_STREETS = "lyr_saved_streets"
internal const val LYR_SAVED_STREET_LABELS = "lyr_saved_street_labels"
internal const val LYR_SAVED_PINS = "lyr_saved_pins"
internal const val LYR_FOUND_ROAD_CASING = "lyr_found_road_casing"
internal const val LYR_FOUND_ROAD = "lyr_found_road"
internal const val LYR_FOUND_PIN = "lyr_found_pin"
internal const val LYR_CONE = "lyr_user_cone"
internal const val LYR_USER_HALO = "lyr_user_halo"
internal const val LYR_USER_DOT = "lyr_user_dot"
internal const val LYR_USER_CHEVRON = "lyr_user_chevron"
internal const val LYR_USER_MOCK_BADGE = "lyr_user_mock_badge"
internal const val LYR_STUBS_CASING = "lyr_selected_stubs_casing"
internal const val LYR_STUBS = "lyr_selected_stubs"
internal const val LYR_JUNCTION_DOT = "lyr_junction_dot"
internal const val LYR_UNCERTAIN = "lyr_uncertain_road"
internal const val LYR_ROUTE_CASING = "lyr_explicit_route_casing"
internal const val LYR_ROUTE = "lyr_explicit_route"
internal const val LYR_LANDMARKS = "lyr_landmarks_ahead"
internal const val LYR_PINS = "lyr_feature_pins"
internal const val IMG_MOCK_LOCK = "img_user_mock_lock"
internal const val IMG_USER_CHEVRON = "img_user_chevron"
// Above 60 deg the view reaches toward the horizon and MapLibre loads far more tiles:
// std::bad_alloc on the render thread with the chase camera (field crash). Never go higher.
private val MAX_MAPLIBRE_TILT: Double =
  minOf(60.0, runCatching { MapLibreConstants.MAXIMUM_TILT.toDouble() }.getOrDefault(60.0))

private val mapLibreInitialized = java.util.concurrent.atomic.AtomicBoolean(false)

internal fun ensureMapLibreInitialized(context: Context) {
  if (mapLibreInitialized.compareAndSet(false, true)) {
    runCatching {
      MapLibre.getInstance(context.applicationContext)
      HttpRequestUtil.setOkHttpClient(
        OkHttpClient.Builder()
          .protocols(listOf(Protocol.HTTP_1_1))
          .connectTimeout(AppConfig.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
          .readTimeout(AppConfig.READ_TIMEOUT_SEC, TimeUnit.SECONDS)
          .addInterceptor(DebugNetworkSimulator.interceptor)
          .build(),
      )
    }.onFailure {
      mapLibreInitialized.set(false)
    }
  }
}

@Composable
fun MapLibreHudView(
  uiState: RoadHudUiState,
  useTextureMode: Boolean = false,
  isLandscape: Boolean = false,
  isPanelExpanded: Boolean = false,
  cameraPaddingTopPx: Float,
  cameraPaddingBottomPx: Float,
  cameraPaddingLeftPx: Float,
  cameraPaddingRightPx: Float,
  onFeaturePinClick: (Int) -> Unit,
  onOffRoadCandidateClick: (Long) -> Unit,
  onSavedPinClick: (Long) -> Unit = {},
  /** Tap on a street callout: feature index, anchor lat/lon, tap screen x/y (px in the map view). */
  onStreetCalloutTap: (Int?, Double?, Double?, Float, Float) -> Unit = { _, _, _, _, _ -> },
  onMapTap: (GeoPoint) -> Unit,
  onMapLongPress: (GeoPoint) -> Unit = {},
  onAreaSpotClick: (Int) -> Unit = {},
  onAreaExitClick: (Int) -> Unit = {},
  onAreaDrawTap: (GeoPoint) -> Unit = {},
  onZoomRequiredForTap: () -> Unit = {},
  onUserPan: () -> Unit,
  onStyleErrorChange: (String?) -> Unit,
  onTileRoadHintChanged: (TileRoadHint?) -> Unit = {},
  onLiveMapVectorFallback: (List<LiveMapVectorFeature>) -> Unit = {},
  onLiveMapVectorFallbackWithCount: ((List<LiveMapVectorFeature>, Int) -> Unit)? = null,
  onFoundTargetOffScreenChange: (Boolean) -> Unit = {},
  onScreenProjectorChanged: ((((GeoPoint) -> Offset?)?, Long) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  MapLibreHudViewInternal(
    uiState = uiState,
    useTextureMode = useTextureMode,
    isLandscape = isLandscape,
    isPanelExpanded = isPanelExpanded,
    cameraPaddingTopPx = cameraPaddingTopPx,
    cameraPaddingBottomPx = cameraPaddingBottomPx,
    cameraPaddingLeftPx = cameraPaddingLeftPx,
    cameraPaddingRightPx = cameraPaddingRightPx,
    onFeaturePinClick = onFeaturePinClick,
    onOffRoadCandidateClick = onOffRoadCandidateClick,
    onSavedPinClick = onSavedPinClick,
    onStreetCalloutTap = onStreetCalloutTap,
    onMapTap = onMapTap,
    onMapLongPress = onMapLongPress,
    onAreaSpotClick = onAreaSpotClick,
    onAreaExitClick = onAreaExitClick,
    onAreaDrawTap = onAreaDrawTap,
    onZoomRequiredForTap = onZoomRequiredForTap,
    onUserPan = onUserPan,
    onStyleErrorChange = onStyleErrorChange,
    onTileRoadHintChanged = onTileRoadHintChanged,
    onLiveMapVectorFallback = onLiveMapVectorFallback,
    onLiveMapVectorFallbackWithCount = onLiveMapVectorFallbackWithCount,
    onFoundTargetOffScreenChange = onFoundTargetOffScreenChange,
    onScreenProjectorChanged = onScreenProjectorChanged,
    modifier = modifier,
  )
}

@Composable
private fun MapLibreHudViewInternal(
  uiState: RoadHudUiState,
  useTextureMode: Boolean,
  isLandscape: Boolean,
  isPanelExpanded: Boolean,
  cameraPaddingTopPx: Float,
  cameraPaddingBottomPx: Float,
  cameraPaddingLeftPx: Float,
  cameraPaddingRightPx: Float,
  onFeaturePinClick: (Int) -> Unit,
  onOffRoadCandidateClick: (Long) -> Unit,
  onSavedPinClick: (Long) -> Unit,
  onStreetCalloutTap: (Int?, Double?, Double?, Float, Float) -> Unit,
  onMapTap: (GeoPoint) -> Unit,
  onMapLongPress: (GeoPoint) -> Unit,
  onAreaSpotClick: (Int) -> Unit,
  onAreaExitClick: (Int) -> Unit,
  onAreaDrawTap: (GeoPoint) -> Unit,
  onZoomRequiredForTap: () -> Unit,
  onUserPan: () -> Unit,
  onStyleErrorChange: (String?) -> Unit,
  onTileRoadHintChanged: (TileRoadHint?) -> Unit,
  onLiveMapVectorFallback: (List<LiveMapVectorFeature>) -> Unit,
  onLiveMapVectorFallbackWithCount: ((List<LiveMapVectorFeature>, Int) -> Unit)?,
  onFoundTargetOffScreenChange: (Boolean) -> Unit,
  onScreenProjectorChanged: ((((GeoPoint) -> Offset?)?, Long) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val isMapDark = resolveIsMapDark(uiState.settings.themePreference)

  val currentUiState by rememberUpdatedState(uiState)
  val currentPanelTopPx by rememberUpdatedState(cameraPaddingTopPx)
  val currentOnFeaturePinClick by rememberUpdatedState(onFeaturePinClick)
  val currentOnStreetCalloutTap by rememberUpdatedState(onStreetCalloutTap)
  val currentOnOffRoadCandidateClick by rememberUpdatedState(onOffRoadCandidateClick)
  val currentOnSavedPinClick by rememberUpdatedState(onSavedPinClick)
  val currentOnMapTap by rememberUpdatedState(onMapTap)
  val currentOnMapLongPress by rememberUpdatedState(onMapLongPress)
  val currentOnAreaSpotClick by rememberUpdatedState(onAreaSpotClick)
  val currentOnAreaExitClick by rememberUpdatedState(onAreaExitClick)
  val currentOnAreaDrawTap by rememberUpdatedState(onAreaDrawTap)
  val currentOnZoomRequiredForTap by rememberUpdatedState(onZoomRequiredForTap)
  val currentOnUserPan by rememberUpdatedState(onUserPan)
  val currentOnStyleErrorChange by rememberUpdatedState(onStyleErrorChange)
  val currentOnTileRoadHintChanged by rememberUpdatedState(onTileRoadHintChanged)
  val currentOnLiveMapVectorFallback by rememberUpdatedState(onLiveMapVectorFallback)
  val currentOnLiveMapVectorFallbackWithCount by rememberUpdatedState(onLiveMapVectorFallbackWithCount)
  val currentOnFoundTargetOffScreenChange by rememberUpdatedState(onFoundTargetOffScreenChange)
  val currentOnScreenProjectorChanged by rememberUpdatedState(onScreenProjectorChanged)

  remember(context) {
    ensureMapLibreInitialized(context)
    true
  }

  val mapView = remember(context, useTextureMode) {
    val options = MapLibreMapOptions.createFromAttributes(context).textureMode(useTextureMode)
    MapView(context, options).apply { onCreate(null) }
  }

  var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
  var loadedStyle by remember { mutableStateOf<Style?>(null) }
  var lastLoadedDarkTheme by remember { mutableStateOf<Boolean?>(null) }
  val displayService = MapServiceRuntime.state.collectAsState().value.display
  var lastLoadedService by remember { mutableStateOf<com.example.data.model.MapService?>(null) }
  var isMapDestroyed by remember { mutableStateOf(false) }
  var lastLiveFallbackQueryMs by remember { mutableLongStateOf(0L) }
  var hasStarted by remember { mutableStateOf(false) }
  var hasResumed by remember { mutableStateOf(false) }
  var mapSizePx by remember { mutableStateOf(IntSize.Zero) }
  var cameraIdleTick by remember { mutableIntStateOf(0) }
  val chaseSmoother = remember { ChaseCameraSmoother() }
  var lastChasePose by remember { mutableStateOf<ChaseCameraPose?>(null) }

  fun pauseAndStopMapView(mv: MapView) {
    if (isMapDestroyed || mv.isDestroyed) return
    if (hasResumed) {
      hasResumed = false
      mapInstance?.cancelTransitions()
      mv.onPause()
    }
    if (hasStarted) {
      hasStarted = false
      mv.onStop()
    }
  }

  fun destroyMapViewSafely(mv: MapView) {
    if (isMapDestroyed || mv.isDestroyed) return
    pauseAndStopMapView(mv)
    isMapDestroyed = true
    mapInstance?.cancelTransitions()
    mapInstance = null
    loadedStyle = null
    mv.onDestroy()
  }

  DisposableEffect(lifecycleOwner, mapView) {
    val lowMemoryCallback =
      object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {
          if (!isMapDestroyed && !mapView.isDestroyed) {
            mapView.onLowMemory()
          }
        }

        override fun onTrimMemory(level: Int) {
          if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !isMapDestroyed && !mapView.isDestroyed) {
            mapView.onLowMemory()
          }
        }
      }
    context.applicationContext.registerComponentCallbacks(lowMemoryCallback)

    val observer = LifecycleEventObserver { _, event ->
      if (isMapDestroyed || mapView.isDestroyed) return@LifecycleEventObserver
      when (event) {
        Lifecycle.Event.ON_START -> {
          if (!hasStarted) {
            hasStarted = true
            mapView.onStart()
          }
        }
        Lifecycle.Event.ON_RESUME -> {
          if (!hasStarted) {
            hasStarted = true
            mapView.onStart()
          }
          if (!hasResumed) {
            hasResumed = true
            mapView.onResume()
          }
        }
        Lifecycle.Event.ON_PAUSE -> {
          if (hasResumed) {
            hasResumed = false
            mapInstance?.cancelTransitions()
            mapView.onPause()
          }
        }
        Lifecycle.Event.ON_STOP -> {
          pauseAndStopMapView(mapView)
        }
        Lifecycle.Event.ON_DESTROY -> {
          destroyMapViewSafely(mapView)
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      context.applicationContext.unregisterComponentCallbacks(lowMemoryCallback)
      lifecycleOwner.lifecycle.removeObserver(observer)
      pauseAndStopMapView(mapView)
      if (!mapView.isAttachedToWindow) {
        destroyMapViewSafely(mapView)
      }
    }
  }

  LaunchedEffect(mapView) {
    mapView.getMapAsync { map ->
      if (isMapDestroyed || mapView.isDestroyed) return@getMapAsync
      mapInstance = map
      val lean = com.example.util.DeviceClass.isLowEnd(context) || uiState.settings.performanceModeEnabled
      map.setMaxPitchPreference(if (lean) minOf(45.0, MAX_MAPLIBRE_TILT) else MAX_MAPLIBRE_TILT)
      // Fewer low-zoom parent tiles kept around (default 4): less native memory while driving.
      map.setPrefetchZoomDelta(if (lean) 0 else 2)
      if (lean) runCatching { mapView.setMaximumFps(30) }
      map.uiSettings.apply {
        isCompassEnabled = false
        isLogoEnabled = false
        isAttributionEnabled = false
        isRotateGesturesEnabled = true
        isTiltGesturesEnabled = true
      }

      map.addOnMoveListener(
        object : MapLibreMap.OnMoveListener {
          override fun onMoveBegin(detector: MoveGestureDetector) {
            currentOnUserPan()
          }

          override fun onMove(detector: MoveGestureDetector) = Unit

          override fun onMoveEnd(detector: MoveGestureDetector) = Unit
        },
      )

      var lastProjEmitMs = 0L
      var projTick = 0L
      val projectorFn: (GeoPoint) -> Offset? = { gp ->
        if (isMapDestroyed || mapView.isDestroyed) null
        else runCatching {
          val sp = map.projection.toScreenLocation(LatLng(gp.lat, gp.lon))
          Offset(sp.x, sp.y)
        }.getOrNull()
      }
      currentOnScreenProjectorChanged?.invoke(projectorFn, ++projTick)

      map.addOnCameraMoveListener {
        val now = System.currentTimeMillis()
        if (now - lastProjEmitMs >= 85L) { // >= 10 Hz during camera moves
          lastProjEmitMs = now
          currentOnScreenProjectorChanged?.invoke(projectorFn, ++projTick)
        }
      }

      map.addOnCameraIdleListener {
        cameraIdleTick++
        currentOnScreenProjectorChanged?.invoke(projectorFn, ++projTick)
      }

      map.addOnMapClickListener { latLng ->
        if (isMapDestroyed || mapView.isDestroyed || map.style?.isFullyLoaded != true) {
          return@addOnMapClickListener false
        }
        val screenPt = map.projection.toScreenLocation(latLng)
        if (!screenPt.x.isFinite() || !screenPt.y.isFinite()) {
          return@addOnMapClickListener false
        }
        // Draw mode: every tap adds a polygon vertex
        if (currentUiState.areaExits?.drawPoints != null) {
          currentOnAreaDrawTap(GeoPoint(latLng.latitude, latLng.longitude))
          return@addOnMapClickListener true
        }
        // 0) Area exits overlay pins (only exist while the feature is open)
        if (currentUiState.areaExits != null) {
          val spotRank =
            map.queryRenderedFeatures(screenPt, LYR_AREA_SPOTS).firstOrNull()?.getNumberProperty("spotRank")?.toInt()
          val exitId =
            map.queryRenderedFeatures(screenPt, LYR_AREA_EXIT_LABELS).firstOrNull()?.getNumberProperty("exitId")?.toInt()
          if (spotRank != null) {
            currentOnAreaSpotClick(spotRank)
            return@addOnMapClickListener true
          }
          if (exitId != null) {
            currentOnAreaExitClick(exitId)
            return@addOnMapClickListener true
          }
        }
        // 1) Feature pins & off-road R1..R3 pins always have top click priority
        val touch = 24f * mapView.resources.displayMetrics.density // ~24dp touch box
        val tappedFeaturePin =
          map.queryRenderedFeatures(screenPt, LYR_PINS).firstOrNull()
            ?: map.queryRenderedFeatures(
              android.graphics.RectF(screenPt.x - touch, screenPt.y - touch, screenPt.x + touch, screenPt.y + touch),
              LYR_STREET_LABELS,
            ).firstOrNull { it.hasProperty("featureIndex") }
        // A callout (not a pin) also opens the label chooser; selecting the feature stays as before.
        if (tappedFeaturePin != null && tappedFeaturePin.hasProperty("anchorLat")) {
          currentOnStreetCalloutTap(
            tappedFeaturePin.getNumberProperty("featureIndex")?.toInt(),
            tappedFeaturePin.getNumberProperty("anchorLat")?.toDouble(),
            tappedFeaturePin.getNumberProperty("anchorLon")?.toDouble(),
            screenPt.x,
            screenPt.y,
          )
        }
        val offRoadWayId = tappedFeaturePin?.getNumberProperty("offroadWayId")?.toLong()
        val clickedIdx = tappedFeaturePin?.getNumberProperty("featureIndex")?.toInt()
        when {
          offRoadWayId != null -> {
            currentOnOffRoadCandidateClick(offRoadWayId)
            true
          }
          clickedIdx != null -> {
            currentOnFeaturePinClick(clickedIdx)
            true
          }
          else -> {
            // 2) Saved pins & street lines
            val tappedSaved =
              map.queryRenderedFeatures(
                screenPt,
                LYR_SAVED_PINS,
                LYR_SAVED_STREET_LABELS,
                LYR_SAVED_STREETS,
              ).firstOrNull()
            val savedPinId = tappedSaved?.getNumberProperty("savedPinId")?.toLong()
            if (savedPinId != null) {
              currentOnSavedPinClick(savedPinId)
              true
            } else if (DevMode.isOn && currentUiState.isMockModeActive && map.cameraPosition.zoom < 12.0) {
              val nextZoom = (map.cameraPosition.zoom + 4.0).coerceAtMost(15.5)
              map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(latLng, nextZoom),
                450,
              )
              currentOnZoomRequiredForTap()
              true
            } else {
              currentOnMapTap(GeoPoint(latLng.latitude, latLng.longitude))
              currentUiState.isInspectorOpen || (DevMode.isOn && currentUiState.isMockModeActive)
            }
          }
        }
      }

      map.addOnMapLongClickListener { latLng ->
        if (isMapDestroyed || mapView.isDestroyed) return@addOnMapLongClickListener false
        currentOnMapLongPress(GeoPoint(latLng.latitude, latLng.longitude))
        true
      }

      val initTarget = currentUiState.location?.point
      map.cameraPosition =
        if (initTarget != null) {
          CameraPosition.Builder()
            .target(LatLng(initTarget.lat, initTarget.lon))
            .zoom(17.0)
            .tilt(30.0)
            .bearing(currentUiState.location?.headingDeg ?: 0.0)
            .build()
        } else {
          CameraPosition.Builder()
            .target(LatLng(0.0, 0.0))
            .zoom(2.0)
            .tilt(0.0)
            .bearing(0.0)
            .build()
        }
    }
  }

  var fallbackApplied by remember(isMapDark) { mutableStateOf(false) }

  fun applyStyleWithHudPreserved(
    map: MapLibreMap,
    builder: Style.Builder,
    savedCamera: CameraPosition,
    clearErrorOnSuccess: Boolean,
    darkTheme: Boolean,
  ) {
    val liveCam =
      map.cameraPosition.takeIf { cam ->
        cam.target?.let { it.latitude != 0.0 || it.longitude != 0.0 } == true
      } ?: savedCamera
    map.setStyle(builder) { style ->
      if (!isMapDestroyed && !mapView.isDestroyed && map.style === style && style.isFullyLoaded) {
        if (clearErrorOnSuccess) {
          currentOnStyleErrorChange(null)
        }
        if (!darkTheme) applyLightRoadContrast(style)
        setupHudLayers(style)
        loadedStyle = style
        syncHudLayers(
          context = context,
          map = map,
          style = style,
          uiState = currentUiState,
          isMapDark = darkTheme,
          chasePose = lastChasePose,
          panelBottomPx = currentPanelTopPx,
        )
        if (liveCam.target != null) {
          map.moveCamera(CameraUpdateFactory.newCameraPosition(liveCam))
        }
      }
    }
  }

  LaunchedEffect(mapInstance, isMapDark, displayService) {
    val map = mapInstance ?: return@LaunchedEffect
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    if (lastLoadedDarkTheme == isMapDark && lastLoadedService == displayService && loadedStyle != null) return@LaunchedEffect
    lastLoadedDarkTheme = isMapDark
    lastLoadedService = displayService
    loadedStyle = null
    val savedCam = map.cameraPosition

    val result = DarkMapStyleGenerator.loadStyleForTheme(context.applicationContext, isDark = isMapDark)
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect

    if (isMapDark) {
      when {
        result.darkStyleJson != null -> {
          currentOnStyleErrorChange(result.diagnosticError)
          applyStyleWithHudPreserved(
            map = map,
            builder = Style.Builder().fromJson(result.darkStyleJson),
            savedCamera = savedCam,
            clearErrorOnSuccess = result.diagnosticError == null,
            darkTheme = true,
          )
        }
        result.lightFallbackJson != null -> {
          currentOnStyleErrorChange("${result.diagnosticError ?: "Dark style unavailable"}; fell back to light style")
          applyStyleWithHudPreserved(
            map = map,
            builder = Style.Builder().fromJson(result.lightFallbackJson),
            savedCamera = savedCam,
            clearErrorOnSuccess = false,
            darkTheme = true,
          )
        }
        else -> {
          currentOnStyleErrorChange("${result.diagnosticError ?: "Dark style unavailable"}; fell back to light style")
          applyStyleWithHudPreserved(
            map = map,
            builder = Style.Builder().fromUri(AppConfig.MAP_STYLE_LIGHT_URL),
            savedCamera = savedCam,
            clearErrorOnSuccess = false,
            darkTheme = true,
          )
        }
      }
    } else {
      val softOrFallbackJson = result.softLightStyleJson ?: result.lightFallbackJson
      if (softOrFallbackJson != null) {
        currentOnStyleErrorChange(result.diagnosticError)
        applyStyleWithHudPreserved(
          map = map,
          builder = Style.Builder().fromJson(softOrFallbackJson),
          savedCamera = savedCam,
          clearErrorOnSuccess = result.diagnosticError == null,
          darkTheme = false,
        )
      } else {
        applyStyleWithHudPreserved(
          map = map,
          builder = Style.Builder().fromUri(AppConfig.MAP_STYLE_LIGHT_URL),
          savedCamera = savedCam,
          clearErrorOnSuccess = true,
          darkTheme = false,
        )
      }
    }
  }

  DisposableEffect(mapView, mapInstance, isMapDark, displayService) {
    val failListener =
      MapView.OnDidFailLoadingMapListener { errorMsg ->
        val map = mapInstance ?: return@OnDidFailLoadingMapListener
        if (isMapDestroyed || mapView.isDestroyed) return@OnDidFailLoadingMapListener
        if (fallbackApplied || map.style?.isFullyLoaded == true) return@OnDidFailLoadingMapListener
        // Primary service failed: switch to the other one (the style effect reloads) before the raster last resort.
        if (MapServiceRuntime.reportFailure(displayService, errorMsg.ifBlank { "style load failed" })) {
          currentOnStyleErrorChange(MapServiceRuntime.state.value.notice)
          return@OnDidFailLoadingMapListener
        }
        fallbackApplied = true
        loadedStyle = null
        val savedCam = map.cameraPosition
        val reason = errorMsg.ifBlank { "Map style load failed" }
        currentOnStyleErrorChange("Map style error ($reason); using keyless OSM fallback")
        val fallbackUrl = AppConfig.MAP_RASTER_LIGHT_FALLBACK_URL
        applyStyleWithHudPreserved(
          map = map,
          builder = Style.Builder().fromJson(buildRasterStyleJson(fallbackUrl)),
          savedCamera = savedCam,
          clearErrorOnSuccess = false,
          darkTheme = isMapDark,
        )
      }
    mapView.addOnDidFailLoadingMapListener(failListener)
    onDispose { mapView.removeOnDidFailLoadingMapListener(failListener) }
  }

  var lastHudSyncMs by remember { mutableLongStateOf(0L) }
  // Bumped when the camera re-poses without a GPS fix (recenter, padding, chase settings): badges need a resync.
  var cameraRePoseTick by remember { mutableIntStateOf(0) }

  LaunchedEffect(
    mapInstance,
    loadedStyle,
    isMapDark,
    uiState.location,
    uiState.displayLocationPoint,
    uiState.displayHeadingDeg,
    uiState.isMockModeActive,
    uiState.features,
    uiState.timelineEntries,
    uiState.sideOrdinals,
    uiState.settings.streetDisplayMode,
    uiState.landmarksAhead,
    uiState.isOverviewMode,
    isPanelExpanded,
    uiState.selectedFeatureIndex,
    uiState.matchResult,
    uiState.offRoadState,
    uiState.hasConfirmedGraphData,
    uiState.savedPins,
    uiState.isFollowingUser,
    uiState.focusedPin,
    uiState.activeFoundRoad,
    uiState.isRoutingToFoundRoad,
    uiState.activeRoutePinId,
    uiState.explicitRoute,
    uiState.viewedTrip,
    uiState.debugGraphEdges,
    uiState.settings.showGraphEdges,
    uiState.settings.landmarksAheadEnabled,
    uiState.settings.chaseCameraEnabled,
    uiState.settings.chaseCameraDistance,
    uiState.settings.performanceModeEnabled,
    uiState.settings.nameOrder,
    uiState.isEffectiveLowQuality,
    uiState.travelMode,
    // lastChasePose is not a key: it is written on every fix and caused a second sync per fix. The camera
    // effect shares the fix keys and writes the pose before the >= 16 ms wait below ends, so it is read fresh.
    cameraRePoseTick,
  ) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    val style = map.style ?: return@LaunchedEffect
    if (style !== loadedStyle || !style.isFullyLoaded) return@LaunchedEffect
    // Several keys change per GPS fix; a key change restarts this effect and cancels the wait, so a burst becomes one sync.
    val minGapMs = if (uiState.isEffectiveLowQuality) 100L else 50L
    delay(maxOf(16L, minGapMs - (System.currentTimeMillis() - lastHudSyncMs)))
    if (isMapDestroyed || mapView.isDestroyed || !style.isFullyLoaded) return@LaunchedEffect
    lastHudSyncMs = System.currentTimeMillis()
    val pose = lastChasePose
    // Projection is main-only; the feature lists built from it are pure and run off main.
    val stubClamp = hudStubClampMeters(context, map, uiState, pose)
    val built = withContext(Dispatchers.Default) { buildHudFeatures(context, uiState, isMapDark, isPanelExpanded, pose, stubClamp) }
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    if (map.style !== style || style !== loadedStyle || !style.isFullyLoaded) return@LaunchedEffect
    syncHudLayers(
      context = context,
      map = map,
      style = style,
      uiState = uiState,
      isMapDark = isMapDark,
      isPanelExpanded = isPanelExpanded,
      chasePose = pose,
      panelBottomPx = cameraPaddingTopPx,
      prebuilt = built,
    )
    currentOnTileRoadHintChanged(null)
  }

  // Area exits overlay: layers exist only while the feature is open; re-added after a style swap (loadedStyle changes).
  LaunchedEffect(mapInstance, loadedStyle, isMapDark, uiState.areaExits, uiState.settings.nameOrder) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    val style = map.style ?: return@LaunchedEffect
    if (style !== loadedStyle || !style.isFullyLoaded) return@LaunchedEffect
    syncAreaExitsOverlay(context, style, uiState.areaExits, isMapDark, uiState.settings.nameOrder)
  }

  // Fit the camera to the analysis circle when it opens or its radius changes.
  // cameraPaddingBottomPx: refit above the sheet when it snaps between detents.
  LaunchedEffect(mapInstance, uiState.areaExits?.center, uiState.areaExits?.radiusMeters, uiState.areaExits?.polygon, cameraPaddingBottomPx) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    val area = uiState.areaExits ?: return@LaunchedEffect
    if (area.drawPoints != null) return@LaunchedEffect
    val bounds =
      LatLngBounds.Builder()
        .includes(area.shape.rings.flatten().map { LatLng(it.lat, it.lon) })
        .build()
    map.animateCamera(
      CameraUpdateFactory.newLatLngBounds(
        bounds,
        cameraPaddingLeftPx.toInt().coerceAtLeast(32),
        cameraPaddingTopPx.toInt().coerceAtLeast(64),
        cameraPaddingRightPx.toInt().coerceAtLeast(32),
        cameraPaddingBottomPx.toInt().coerceAtLeast(64),
      ),
      400,
    )
  }

  // Part E: Live rendered map fallback — extract transportation & transportation_name features when tile/graph pipeline lacks nearby edges
  LaunchedEffect(
    mapInstance,
    loadedStyle,
    uiState.needsMapFallbackWithin150m,
    uiState.mapFallbackTriggerTick,
  ) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val loc = currentUiState.location ?: return@LaunchedEffect
    val needsLiveFallback =
      uiState.needsMapFallbackWithin150m ||
        !currentUiState.hasConfirmedGraphData ||
        currentUiState.roadNameSource == "none" ||
        currentUiState.isGraphErrorState
    if (!needsLiveFallback) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    val style = map.style ?: return@LaunchedEffect
    if (style !== loadedStyle || !style.isFullyLoaded) return@LaunchedEffect

    // Fires every ~50 m while no primary road is near; space queries >= 10 s apart (main-thread cost, ANR on the road).
    val sinceLast = SystemClock.elapsedRealtime() - lastLiveFallbackQueryMs
    delay(maxOf(350L, LIVE_FALLBACK_MIN_GAP_MS - sinceLast))
    if (isMapDestroyed || mapView.isDestroyed || !style.isFullyLoaded) return@LaunchedEffect
    lastLiveFallbackQueryMs = SystemClock.elapsedRealtime()

    val latestLoc = currentUiState.location ?: loc
    val vectorSources = style.sources.filterIsInstance<VectorSource>()
    val layerNames = listOf("transportation", "transportation_name", "roads")
    // querySourceFeatures must run on main; the geometry/distance scan does not.
    val raw =
      vectorSources.flatMap { vSource ->
        layerNames.map { layerName ->
          layerName to runCatching { vSource.querySourceFeatures(arrayOf(layerName), null) }.getOrDefault(emptyList())
        }
      }
    val queriedTotal = raw.sumOf { it.second.size }
    val extracted = withContext(Dispatchers.Default) {
      val out = mutableListOf<LiveMapVectorFeature>()
      for ((layerName, features) in raw) {
        for (feature in features) {
          val lines: List<List<GeoPoint>> =
            when (val geom = feature.geometry()) {
              is LineString -> {
                val pts = geom.coordinates().map { GeoPoint(it.latitude(), it.longitude()) }
                if (pts.size >= 2) listOf(pts) else emptyList()
              }
              is MultiLineString ->
                geom.coordinates()
                  .map { ring -> ring.map { GeoPoint(it.latitude(), it.longitude()) } }
                  .filter { it.size >= 2 }
              else -> emptyList()
            }
          if (lines.isEmpty()) continue
          val localLines =
            lines.filter { line ->
              line.any { pt -> GeoMath.haversineMeters(latestLoc.point, pt) <= 2_500.0 }
            }
          if (localLines.isEmpty()) continue
          val tags = mutableMapOf<String, String>()
          val props = feature.properties()
          if (props != null) {
            for ((k, v) in props.entrySet()) {
              if (v != null && v.isJsonPrimitive) {
                tags[k] = v.asString
              }
            }
          }
          out += LiveMapVectorFeature(layerName = layerName, tags = tags, geometries = localLines)
          if (out.size >= 400) break
        }
        if (out.size >= 400) break
      }
      out
    }
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val withCountCb = currentOnLiveMapVectorFallbackWithCount
    if (withCountCb != null) {
      withCountCb(extracted, queriedTotal)
    } else if (extracted.isNotEmpty()) {
      currentOnLiveMapVectorFallback(extracted)
    }
  }

  var lastAppliedPad by remember { mutableStateOf(listOf(0f, 0f, 0f, 0f)) }
  var lastCameraMoveMs by remember { mutableLongStateOf(0L) }
  var lastChaseSettingsKey by remember { mutableStateOf<List<Any?>?>(null) }
  var lastRecenterSignal by remember { mutableIntStateOf(uiState.recenterSignal) }

  LaunchedEffect(
    mapInstance,
    uiState.location,
    uiState.displayLocationPoint,
    uiState.displayHeadingDeg,
    uiState.isSimulatingDrive,
    uiState.isFollowingUser,
    uiState.recenterSignal,
    uiState.travelMode,
    uiState.settings.chaseCameraEnabled,
    uiState.settings.chaseCameraDistance,
    uiState.settings.chaseZoomTrim,
    uiState.settings.chaseTiltOverrideDeg,
    uiState.settings.chaseVehiclePosFraction,
    uiState.settings.chaseCurveLeanPercent,
    uiState.corridorWorldPoints,
    uiState.matchResult,
    uiState.isOverviewMode,
    mapSizePx,
    isLandscape,
    cameraPaddingTopPx,
    cameraPaddingBottomPx,
    cameraPaddingLeftPx,
    cameraPaddingRightPx,
  ) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    if (mapSizePx.width <= 0 || mapSizePx.height <= 0) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    val loc = uiState.location ?: return@LaunchedEffect

    val curPad = listOf(cameraPaddingTopPx, cameraPaddingBottomPx, cameraPaddingLeftPx, cameraPaddingRightPx)
    val padChanged = curPad != lastAppliedPad
    if (padChanged) {
      delay(45)
      if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
      lastAppliedPad = curPad
    }

    val curChaseKey: List<Any?> =
      listOf(
        uiState.settings.chaseCameraEnabled,
        uiState.settings.chaseCameraDistance,
        uiState.settings.chaseZoomTrim,
        uiState.settings.chaseTiltOverrideDeg,
        uiState.settings.chaseVehiclePosFraction,
        uiState.settings.chaseCurveLeanPercent,
      )
    val chaseSettingChanged = curChaseKey != lastChaseSettingsKey
    if (chaseSettingChanged) lastChaseSettingsKey = curChaseKey
    val recenterChanged = uiState.recenterSignal != lastRecenterSignal
    if (recenterChanged) lastRecenterSignal = uiState.recenterSignal

    val effectivePoint = uiState.displayLocationPoint ?: loc.point
    val effectiveHeading = uiState.displayHeadingDeg ?: loc.headingDeg
    val now = System.currentTimeMillis()
    val forceEmit = padChanged || chaseSettingChanged || recenterChanged

    val pose =
      chaseSmoother.update(
        nowMs = now,
        chaseCameraEnabled = uiState.settings.chaseCameraEnabled,
        distancePreset = uiState.settings.chaseCameraDistance,
        travelMode = uiState.travelMode,
        isLandscape = isLandscape,
        gpsHeadingDeg = effectiveHeading,
        speedMps = loc.speedMps,
        userPoint = effectivePoint,
        isMatchedToRoad = uiState.matchResult.primary != null,
        corridorWorldPoints = uiState.corridorWorldPoints,
        isOverviewMode = uiState.isOverviewMode,
        forceEmit = forceEmit,
        zoomTrim = uiState.settings.chaseZoomTrim,
        tiltOverrideDeg = uiState.settings.chaseTiltOverrideDeg,
        vehiclePosFraction = uiState.settings.chaseVehiclePosFraction,
        curveLeanPercent = uiState.settings.chaseCurveLeanPercent,
      )
    lastChasePose = pose
    if (forceEmit) cameraRePoseTick++

    val h = mapSizePx.height.toDouble()
    val w = mapSizePx.width.toDouble()
    val visibleTop = cameraPaddingTopPx.toDouble().coerceIn(0.0, h * 0.70)
    val visibleBot = cameraPaddingBottomPx.toDouble().coerceIn(0.0, h * 0.80)
    val visibleHeight = (h - visibleTop - visibleBot).coerceAtLeast(80.0)
    var effectiveTop = if (h > 0) visibleTop + pose.topRatio * visibleHeight else 0.0
    var effectiveBot = if (h > 0) visibleBot else 0.0
    val maxSumH = (h - 48.0).coerceAtLeast(0.0)
    if (effectiveTop + effectiveBot > maxSumH && effectiveTop + effectiveBot > 0.0) {
      val scale = maxSumH / (effectiveTop + effectiveBot)
      effectiveTop *= scale
      effectiveBot *= scale
    }

    val leftPad = cameraPaddingLeftPx.toDouble().coerceIn(0.0, w * 0.60)
    val rightPad = cameraPaddingRightPx.toDouble().coerceIn(0.0, w * 0.60)

    if (!uiState.isFollowingUser || uiState.isOverviewMode) {
      if (padChanged && !uiState.isOverviewMode && map.cameraPosition.target != null) {
        val preserved =
          CameraPosition.Builder(map.cameraPosition)
            .padding(leftPad, effectiveTop, rightPad, effectiveBot)
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(preserved))
      }
      return@LaunchedEffect
    }

    if (!pose.shouldEmitCameraUpdate) return@LaunchedEffect

    val safeLat = if (effectivePoint.lat.isFinite()) GeoMath.clampMercatorLat(effectivePoint.lat) else return@LaunchedEffect
    val safeLon = if (effectivePoint.lon.isFinite()) GeoMath.normalizeLon(effectivePoint.lon) else return@LaunchedEffect
    if (!pose.bearingDeg.isFinite() || !pose.zoom.isFinite() || !pose.tiltDeg.isFinite()) return@LaunchedEffect

    val cam =
      CameraPosition.Builder()
        .target(LatLng(safeLat, safeLon))
        .bearing(pose.bearingDeg)
        .zoom(pose.zoom)
        .tilt(pose.tiltDeg.coerceIn(0.0, MAX_MAPLIBRE_TILT))
        .padding(leftPad, effectiveTop, rightPad, effectiveBot)
        .build()

    val isSmoothContinuous =
      (uiState.isSimulatingDrive || (loc.isMock && (now - lastCameraMoveMs) < 220L)) &&
        !padChanged &&
        !chaseSettingChanged &&
        !recenterChanged
    lastCameraMoveMs = now
    if (isSmoothContinuous) {
      map.cancelTransitions()
      map.moveCamera(CameraUpdateFactory.newCameraPosition(cam))
    } else {
      map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 200)
    }
  }

  // Focus camera on selected/saved pin or street when focused
  LaunchedEffect(mapInstance, uiState.focusPinSignal) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    if (uiState.focusPinSignal <= 0) return@LaunchedEffect
    val pin = uiState.focusedPin ?: return@LaunchedEffect
    val allStreetPts = pin.streetLines.flatten()
    if (pin.isStreet && allStreetPts.size >= 2) {
      val distinct = allStreetPts.distinctBy { "${it.lat}_${it.lon}" }
      if (distinct.size >= 2) {
        val bounds =
          LatLngBounds.Builder()
            .includes(distinct.map { LatLng(it.lat, it.lon) })
            .build()
        map.animateCamera(
          CameraUpdateFactory.newLatLngBounds(
            bounds,
            cameraPaddingLeftPx.toInt().coerceAtLeast(32),
            cameraPaddingTopPx.toInt().coerceAtLeast(64),
            cameraPaddingRightPx.toInt().coerceAtLeast(32),
            cameraPaddingBottomPx.toInt().coerceAtLeast(64),
          ),
          350,
        )
        return@LaunchedEffect
      }
    }
    val cam =
      CameraPosition.Builder()
        .target(LatLng(pin.point.lat, pin.point.lon))
        .zoom(16.4)
        .tilt(15.0)
        .padding(
          cameraPaddingLeftPx.toDouble(),
          cameraPaddingTopPx.toDouble(),
          cameraPaddingRightPx.toDouble(),
          cameraPaddingBottomPx.toDouble(),
        )
        .build()
    map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 350)
  }

  // Fit the camera to an opened trip trail (follow mode is paused by the VM while it is open).
  LaunchedEffect(mapInstance, uiState.tripFocusSignal) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    if (uiState.tripFocusSignal <= 0) return@LaunchedEffect
    val trip = uiState.viewedTrip ?: return@LaunchedEffect
    val distinct = trip.points.filter { it.lat.isFinite() && it.lon.isFinite() }.distinctBy { "${it.lat}_${it.lon}" }
    if (distinct.size < 2) return@LaunchedEffect
    val bounds = LatLngBounds.Builder().includes(distinct.map { LatLng(it.lat, it.lon) }).build()
    // The detail panel covers the lower ~42% of the screen.
    val bottomPad = maxOf(cameraPaddingBottomPx, mapSizePx.height * 0.45f).toInt().coerceAtLeast(64)
    map.animateCamera(
      CameraUpdateFactory.newLatLngBounds(
        bounds,
        cameraPaddingLeftPx.toInt().coerceAtLeast(32),
        cameraPaddingTopPx.toInt().coerceAtLeast(64),
        cameraPaddingRightPx.toInt().coerceAtLeast(32),
        bottomPad,
      ),
      400,
    )
  }

  // Overview camera bounds for the loaded 1-5 km corridor and/or Find-on-my-road target (never draws a route polyline)
  LaunchedEffect(
    mapInstance,
    uiState.isOverviewMode,
    uiState.overviewSignal,
    uiState.activeFoundRoad,
    mapSizePx,
    cameraPaddingTopPx,
    cameraPaddingBottomPx,
    cameraPaddingLeftPx,
    cameraPaddingRightPx,
  ) {
    if (isMapDestroyed || mapView.isDestroyed) return@LaunchedEffect
    if (!uiState.isOverviewMode) return@LaunchedEffect
    val map = mapInstance ?: return@LaunchedEffect
    if (mapSizePx.width <= 0 || mapSizePx.height <= 0) return@LaunchedEffect
    val pts = ArrayList<GeoPoint>(uiState.corridorWorldPoints.size + 16)
    uiState.location?.point?.let { pts += it }
    pts += uiState.corridorWorldPoints
    uiState.activeFoundRoad?.let { found ->
      pts += found.targetPoint
      pts += found.entryPoint
      if (found.polyline.isNotEmpty()) {
        pts += found.polyline.first()
        pts += found.polyline.last()
      }
    }
    val distinct = pts.distinctBy { "${(it.lat * 1e5).toInt()}_${(it.lon * 1e5).toInt()}" }
    if (distinct.size >= 2) {
      val bounds = LatLngBounds.Builder().includes(distinct.map { LatLng(it.lat, it.lon) }).build()
      map.animateCamera(
        CameraUpdateFactory.newLatLngBounds(
          bounds,
          cameraPaddingLeftPx.toInt().coerceAtLeast(36),
          cameraPaddingTopPx.toInt().coerceAtLeast(64),
          cameraPaddingRightPx.toInt().coerceAtLeast(36),
          cameraPaddingBottomPx.toInt().coerceAtLeast(64),
        ),
        380,
      )
    } else if (distinct.size == 1) {
      val p = distinct.first()
      val cam =
        CameraPosition.Builder()
          .target(LatLng(p.lat, p.lon))
          .zoom(14.5)
          .tilt(0.0)
          .padding(
            cameraPaddingLeftPx.toDouble(),
            cameraPaddingTopPx.toDouble(),
            cameraPaddingRightPx.toDouble(),
            cameraPaddingBottomPx.toDouble(),
          )
          .build()
      map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 380)
    }
  }

  // Compute off-screen state for active Find-on-my-road target
  LaunchedEffect(
    mapInstance,
    cameraIdleTick,
    uiState.activeFoundRoad,
    uiState.location,
    uiState.isOverviewMode,
    mapSizePx,
    cameraPaddingTopPx,
    cameraPaddingBottomPx,
    cameraPaddingLeftPx,
    cameraPaddingRightPx,
  ) {
    val found = uiState.activeFoundRoad
    if (found == null || uiState.isOverviewMode || mapSizePx.width <= 0 || mapSizePx.height <= 0) {
      currentOnFoundTargetOffScreenChange(false)
      return@LaunchedEffect
    }
    val map = mapInstance ?: run {
      currentOnFoundTargetOffScreenChange(false)
      return@LaunchedEffect
    }
    val targetPt = found.entryPoint
    val screen = runCatching { map.projection.toScreenLocation(LatLng(targetPt.lat, targetPt.lon)) }.getOrNull()
    if (screen == null) {
      currentOnFoundTargetOffScreenChange(false)
      return@LaunchedEffect
    }
    val minX = cameraPaddingLeftPx.coerceIn(0f, mapSizePx.width * 0.7f)
    val maxX = (mapSizePx.width - cameraPaddingRightPx).coerceAtLeast(minX + 16f)
    val minY = cameraPaddingTopPx.coerceIn(0f, mapSizePx.height * 0.7f)
    val maxY = (mapSizePx.height - cameraPaddingBottomPx).coerceAtLeast(minY + 16f)
    val offScreen = screen.x < minX || screen.x > maxX || screen.y < minY || screen.y > maxY
    currentOnFoundTargetOffScreenChange(offScreen)
  }

  Box(modifier = modifier.onSizeChanged { mapSizePx = it }) {
    AndroidView(
      factory = { mapView },
      modifier = Modifier.fillMaxSize(),
      onRelease = { mv -> destroyMapViewSafely(mv) },
    )
  }
}

