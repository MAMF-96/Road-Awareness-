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

private const val SRC_DEBUG_EDGES = "src_debug_edges"
private const val SRC_SAVED_STREETS = "src_saved_streets"
private const val SRC_SAVED_PINS = "src_saved_pins"
private const val SRC_CONE = "src_user_cone"
private const val SRC_USER = "src_user_dot"
private const val SRC_STUBS = "src_selected_stubs"
private const val SRC_UNCERTAIN = "src_uncertain_road"
private const val SRC_ROUTE = "src_explicit_route"
private const val SRC_FOUND_ROAD = "src_found_road"
private const val SRC_TRIP = "src_trip_history"
private const val SRC_TRIP_ENDS = "src_trip_history_ends"
private const val LYR_TRIP_CASING = "lyr_trip_history_casing"
private const val LYR_TRIP = "lyr_trip_history"
private const val LYR_TRIP_ENDS = "lyr_trip_history_ends"
private const val TRIP_LINE_COLOR = "#FF375F"
private const val TRIP_START_COLOR = "#30D158"
private const val LIVE_FALLBACK_MIN_GAP_MS = 10_000L
private const val SRC_FOUND_PIN = "src_found_pin"
private const val SRC_JUNCTION_DOT = "src_junction_dot"
private const val SRC_PINS = "src_feature_pins"
private const val SRC_STREET_LABELS = "src_street_labels"
private const val LYR_STREET_LABELS = "lyr_street_labels"
private const val SRC_LANDMARKS = "src_landmarks_ahead"
private const val SRC_ROUNDABOUT = "src_roundabout_overview"
private const val LYR_ROUNDABOUT = "lyr_roundabout_overview"

private const val LYR_DEBUG_EDGES = "lyr_debug_edges"
private const val LYR_SAVED_STREETS_CASING = "lyr_saved_streets_casing"
private const val LYR_SAVED_STREETS = "lyr_saved_streets"
private const val LYR_SAVED_STREET_LABELS = "lyr_saved_street_labels"
private const val LYR_SAVED_PINS = "lyr_saved_pins"
private const val LYR_FOUND_ROAD_CASING = "lyr_found_road_casing"
private const val LYR_FOUND_ROAD = "lyr_found_road"
private const val LYR_FOUND_PIN = "lyr_found_pin"
private const val LYR_CONE = "lyr_user_cone"
private const val LYR_USER_HALO = "lyr_user_halo"
private const val LYR_USER_DOT = "lyr_user_dot"
private const val LYR_USER_CHEVRON = "lyr_user_chevron"
private const val LYR_USER_MOCK_BADGE = "lyr_user_mock_badge"
private const val LYR_STUBS_CASING = "lyr_selected_stubs_casing"
private const val LYR_STUBS = "lyr_selected_stubs"
private const val LYR_JUNCTION_DOT = "lyr_junction_dot"
private const val LYR_UNCERTAIN = "lyr_uncertain_road"
private const val LYR_ROUTE_CASING = "lyr_explicit_route_casing"
private const val LYR_ROUTE = "lyr_explicit_route"
private const val LYR_LANDMARKS = "lyr_landmarks_ahead"
private const val LYR_PINS = "lyr_feature_pins"
private const val IMG_MOCK_LOCK = "img_user_mock_lock"
private const val IMG_USER_CHEVRON = "img_user_chevron"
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
        val tappedFeaturePin =
          map.queryRenderedFeatures(screenPt, LYR_PINS).firstOrNull()
            ?: map.queryRenderedFeatures(
              android.graphics.RectF(screenPt.x - 24f, screenPt.y - 24f, screenPt.x + 24f, screenPt.y + 24f),
              LYR_STREET_LABELS,
            ).firstOrNull { it.hasProperty("featureIndex") }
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
            .zoom(16.3)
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
  LaunchedEffect(mapInstance, uiState.areaExits?.center, uiState.areaExits?.radiusMeters, uiState.areaExits?.polygon) {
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

/**
 * Light map: roads are white on a near-white background. Darken the road casings (outlines) of
 * the vector style so streets stand out; road fills stay white.
 */
private fun applyLightRoadContrast(style: Style) {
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

private fun setupHudLayers(style: Style) {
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

/** A badge keeps its anchor while the re-analysed junction stays this close. */
private const val BADGE_ANCHOR_HOLD_M = 25.0
/** One side of the road: badges closer than this along the road would stack; the nearer one wins. */
private const val BADGE_SAME_SIDE_GAP_M = 35.0
/** Room above the anchor that a badge needs (it hangs upward from the junction). */
private const val BADGE_PANEL_CLEARANCE_DP = 44f
/** A badge that would cover another is lifted on a longer stem in these steps (dp), else dropped. */
private const val BADGE_LIFT_STEP_DP = 18f
private const val BADGE_LIFT_STEPS = 5
/** Free space a newly shown / lowered badge needs: anchor jitter below this never toggles a badge. */
private const val BADGE_HYSTERESIS_DP = 6f

/** One street badge between measuring (screen card rect) and drawing (with the chosen stem). */
private class StreetBadgeDraft(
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

private class HudSyncCache {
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

private val hudSyncCaches = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Style, HudSyncCache>())

private fun safePoint(pt: GeoPoint): Point? {
  if (!pt.lat.isFinite() || !pt.lon.isFinite()) return null
  return Point.fromLngLat(GeoMath.normalizeLon(pt.lon), GeoMath.clampMercatorLat(pt.lat))
}

private fun safeLinePoints(pts: List<GeoPoint>): List<Point>? {
  val mapped = pts.mapNotNull(::safePoint)
  return if (mapped.size >= 2) mapped else null
}

private fun syncHudLayers(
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
          append(label)
          if (side == RelativeDirection.RIGHT) append(" \u203A")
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

/** Pin / stub / saved-pin / landmark feature lists. Built off main: touches no Style, MapLibreMap or HudSyncCache. */
private class HudFeatureBuild(val maxPinDistanceMeters: Double?) {
  val stubFeatures = mutableListOf<Feature>()
  val stubKeyItems = mutableListOf<Any>()
  val junctionDotFeatures = mutableListOf<Feature>()
  val junctionDotKeyItems = mutableListOf<Any>()
  val pinFeatures = mutableListOf<Feature>()
  val pinKeyItems = mutableListOf<Any>()
  val savedPinFeatures = mutableListOf<Feature>()
  val savedPinKeyItems = mutableListOf<Any>()
  val savedStreetFeatures = mutableListOf<Feature>()
  val savedStreetKeyItems = mutableListOf<Any>()
  val landmarkFeatures = mutableListOf<Feature>()
  val landmarkKeyItems = mutableListOf<Any>()
  /** Image id -> bitmap factory; added on main via ensureHudImage (factory runs only for a new id). */
  val images = ArrayList<Pair<String, () -> Bitmap>>()
  /** Street-badge specs (pure data work, so off main too); empty unless map labels are on. */
  var streetLabelSpecs: List<StreetLabelPlanner.LabelSpec> = emptyList()
}

/** Main thread only: reads the live map projection. */
private fun hudStubClampMeters(
  context: Context,
  map: MapLibreMap?,
  uiState: RoadHudUiState,
  chasePose: ChaseCameraPose?,
): Double? {
  val renderPoint = uiState.displayLocationPoint ?: uiState.location?.point
  return if (!uiState.isOverviewMode && renderPoint != null) {
      val clampPitch = chasePose?.tiltDeg ?: if (uiState.travelMode == TravelMode.DRIVING) 32.0 else 16.0
      val clampZoom = chasePose?.zoom ?: if (uiState.travelMode == TravelMode.DRIVING) 16.3 else 17.8
      val liveMetersPerDp =
        runCatching {
          map?.projection?.getMetersPerPixelAtLatitude(GeoMath.clampMercatorLat(renderPoint.lat))?.let { mPerPx ->
            (mPerPx * context.resources.displayMetrics.density).takeIf { it.isFinite() && it > 0.0 }
          }
        }.getOrNull()
      ChaseCameraSmoother.maxPitchedStubMeters(
        latDeg = renderPoint.lat,
        zoom = clampZoom,
        pitchDeg = clampPitch,
        metersPerDpOverride = liveMetersPerDp,
      )
    } else {
      null
    }
}

private fun buildHudFeatures(
  context: Context,
  uiState: RoadHudUiState,
  isMapDark: Boolean,
  isPanelExpanded: Boolean,
  chasePose: ChaseCameraPose?,
  stubClampMeters: Double?,
): HudFeatureBuild {
  val chaseActive = uiState.settings.chaseCameraEnabled
  val renderPoint = uiState.displayLocationPoint ?: uiState.location?.point
  val offRoad = uiState.offRoadState
  val themeKey = if (isMapDark) "d" else "l"
  val labelsMode = uiState.settings.streetDisplayMode.showsMapLabels && !uiState.isOverviewMode
  val maxPinDistanceMeters =
    if (chaseActive && !uiState.isOverviewMode && renderPoint != null) {
      chasePose?.pinMaxDistanceMeters ?: ChaseCameraSmoother.CHASE_PIN_MAX_DIST_METERS
    } else {
      null
    }
  val b = HudFeatureBuild(maxPinDistanceMeters)
  if (labelsMode && !(offRoad.isOffRoad && offRoad.selectedCandidate == null)) {
    val horizon = uiState.settings.horizonDistanceMeters
    b.streetLabelSpecs =
      StreetLabelPlanner.collect(
        features = uiState.features,
        timelineEntries = uiState.timelineEntries,
        maxMeters = maxPinDistanceMeters?.let { minOf(it, horizon) } ?: horizon,
        maxLabels = 4,
        minSameSideGapMeters = BADGE_SAME_SIDE_GAP_M,
      )
  }
  if (offRoad.isOffRoad && offRoad.selectedCandidate == null) {
    offRoad.candidates.forEachIndexed { idx, cand ->
      val colorInt = RoadColors.pinColorForIndex(idx + 1).toArgb()
      val hexColor = String.format("#%06X", 0xFFFFFF and colorInt)
      val clampedStub = ChaseCameraSmoother.clampPolylineByMeters(cand.stubWorldPoints, stubClampMeters)
      val stubPts = safeLinePoints(clampedStub)
      if (stubPts != null) {
        val line = LineString.fromLngLats(stubPts)
        val sf = Feature.fromGeometry(line)
        sf.addStringProperty("color", hexColor)
        b.stubFeatures += sf
        java.util.Collections.addAll(b.stubKeyItems, hexColor, stubPts.first().latitude(), stubPts.first().longitude(), stubPts.last().latitude(), stubPts.last().longitude(), stubPts.size)
      }
      val pinPt = safePoint(cand.closestPoint)
      if (pinPt != null) {
        val iconId = "pin_${cand.badgeId}_${colorInt}_$themeKey"
        b.images += iconId to { createPinBitmap(context, cand.badgeId, colorInt, isMapDark) }
        val pf = Feature.fromGeometry(pinPt)
        pf.addStringProperty("iconId", iconId)
        pf.addNumberProperty("offroadWayId", cand.candidate.way.id)
        b.pinFeatures += pf
        java.util.Collections.addAll(b.pinKeyItems, iconId, cand.candidate.way.id, pinPt.latitude(), pinPt.longitude())
      }
    }
  } else {
    val selected = uiState.selectedFeature
    if (selected != null) {
      val colorInt = RoadColors.pinColorForIndex(selected.index).toArgb()
      val hexColor = String.format("#%06X", 0xFFFFFF and colorInt)
      val selType = selected.effectiveDisplayType()
      val isCurveSel =
        selType == FeatureType.SHARP_CURVE ||
          selType == FeatureType.HAIRPIN ||
          selType == FeatureType.WINDING_ROAD
      if (isCurveSel) {
        val clampedCurve = ChaseCameraSmoother.clampPolylineByMeters(selected.outgoingMainWorldPoints, stubClampMeters)
        val curvePts = safeLinePoints(clampedCurve)
        if (curvePts != null) {
          val line = LineString.fromLngLats(curvePts)
          val feat = Feature.fromGeometry(line)
          feat.addStringProperty("color", hexColor)
          feat.addNumberProperty("width", 3.2f)
          feat.addNumberProperty("casingWidth", 6.0f)
          b.stubFeatures += feat
          java.util.Collections.addAll(b.stubKeyItems, hexColor, 3.2f, curvePts.first().latitude(), curvePts.last().longitude(), curvePts.size)
        }
      } else {
        selected.branches.forEach { branch ->
          val clampedBranch = ChaseCameraSmoother.clampPolylineByMeters(branch.worldPoints, stubClampMeters)
          val brPts = safeLinePoints(clampedBranch)
          if (brPts != null) {
            val line = LineString.fromLngLats(brPts)
            val feat = Feature.fromGeometry(line)
            feat.addStringProperty("color", hexColor)
            b.stubFeatures += feat
            java.util.Collections.addAll(b.stubKeyItems, hexColor, brPts.first().latitude(), brPts.last().longitude(), brPts.size)
          }
        }
        if (selected.branches.isNotEmpty()) {
          safePoint(selected.anchor)?.let { jPt ->
            val jf = Feature.fromGeometry(jPt)
            jf.addStringProperty("color", hexColor)
            b.junctionDotFeatures += jf
            java.util.Collections.addAll(b.junctionDotKeyItems, hexColor, jPt.latitude(), jPt.longitude())
          }
        }
      }
    }

    uiState.features.forEach { feat ->
      if (labelsMode) return@forEach
      val featWithinHorizon =
        maxPinDistanceMeters == null ||
          renderPoint == null ||
          GeoMath.haversineMeters(renderPoint, feat.anchor) <= maxPinDistanceMeters
      if (!featWithinHorizon && feat.index != selected?.index) return@forEach

      val colorInt = RoadColors.pinColorForIndex(feat.index).toArgb()
      val fType = feat.effectiveDisplayType()
      val isCurveFeat =
        fType == FeatureType.SHARP_CURVE ||
          fType == FeatureType.HAIRPIN ||
          fType == FeatureType.WINDING_ROAD
      if (!isCurveFeat && feat.index == selected?.index && feat.branches.isNotEmpty()) {
        val sortedBranches = feat.branches.sortedBy { it.distanceMeters }
        val limitPins = feat.isInterchangeGroup() && !uiState.isOverviewMode && !isPanelExpanded
        val visibleBranches =
          when {
            maxPinDistanceMeters != null && renderPoint != null ->
              sortedBranches.filter { br ->
                val pinLoc = br.departurePoint ?: br.worldPoints.firstOrNull() ?: feat.anchor
                GeoMath.haversineMeters(renderPoint, pinLoc) <= maxPinDistanceMeters
              }.let { if (limitPins) it.take(4) else it }
            limitPins -> sortedBranches.filter { it.distanceMeters <= 400.0 }.take(4)
            else -> sortedBranches
          }
        visibleBranches.forEach { branch ->
          val pinLoc = branch.departurePoint ?: branch.worldPoints.firstOrNull() ?: feat.anchor
          val pinPt = safePoint(pinLoc) ?: return@forEach
          val iconId = "pin_${branch.badgeId}_${colorInt}_$themeKey"
          b.images += iconId to { createPinBitmap(context, branch.badgeId, colorInt, isMapDark) }
          val f = Feature.fromGeometry(pinPt)
          f.addStringProperty("iconId", iconId)
          f.addNumberProperty("featureIndex", feat.index)
          b.pinFeatures += f
          java.util.Collections.addAll(b.pinKeyItems, iconId, feat.index, pinPt.latitude(), pinPt.longitude())
        }
        val overflowCount = sortedBranches.size - visibleBranches.size
        if (limitPins && overflowCount > 0 && visibleBranches.isNotEmpty()) {
          val overflowLabel = "+$overflowCount"
          val basePt = visibleBranches.lastOrNull()?.departurePoint ?: feat.anchor
          val overflowPt = GeoMath.offsetPoint(basePt, uiState.location?.headingDeg ?: 0.0, 14.0)
          safePoint(overflowPt)?.let { ovPt ->
            val iconId = "pin_ovf_${overflowCount}_${colorInt}_$themeKey"
            b.images += iconId to { createPinBitmap(context, overflowLabel, colorInt, isMapDark) }
            val of = Feature.fromGeometry(ovPt)
            of.addStringProperty("iconId", iconId)
            of.addNumberProperty("featureIndex", feat.index)
            b.pinFeatures += of
            java.util.Collections.addAll(b.pinKeyItems, iconId, feat.index, ovPt.latitude(), ovPt.longitude())
          }
        }
      } else if (featWithinHorizon) {
        val pinPt = safePoint(feat.anchor) ?: return@forEach
        val label = "${feat.index}"
        val iconId = "pin_${label}_${colorInt}_$themeKey"
        b.images += iconId to { createPinBitmap(context, label, colorInt, isMapDark) }
        val f = Feature.fromGeometry(pinPt)
        f.addStringProperty("iconId", iconId)
        f.addNumberProperty("featureIndex", feat.index)
        b.pinFeatures += f
        java.util.Collections.addAll(b.pinKeyItems, iconId, feat.index, pinPt.latitude(), pinPt.longitude())
      }
    }
  }

  // Ladder rows that come only from the timeline (pass-by side streets, slow roads) have no
  // RoadFeature, so they had no pin. Mark them with a small neutral side pin (same distance cap).
  if (!labelsMode && !(offRoad.isOffRoad && offRoad.selectedCandidate == null)) {
    val neutralColor = if (isMapDark) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
    uiState.timelineEntries.forEach { e ->
      if (e.featureIndex != null || e.isLandmark) return@forEach
      if (!e.isPassByStreet && !e.isSlowRoadStretch) return@forEach
      val within =
        maxPinDistanceMeters == null ||
          renderPoint == null ||
          GeoMath.haversineMeters(renderPoint, e.anchor) <= maxPinDistanceMeters
      if (!within) return@forEach
      val ePt = safePoint(e.anchor) ?: return@forEach
      val label =
        when (e.passBySide) {
          RelativeDirection.LEFT -> "\u2039"
          RelativeDirection.RIGHT -> "\u203A"
          else -> "\u2022"
        }
      val iconId = "pin_tl_${label.hashCode()}_${neutralColor}_$themeKey"
      b.images += iconId to { createPinBitmap(context, label, neutralColor, isMapDark) }
      val f = Feature.fromGeometry(ePt)
      f.addStringProperty("iconId", iconId)
      b.pinFeatures += f
      java.util.Collections.addAll(b.pinKeyItems, iconId, ePt.latitude(), ePt.longitude())
    }
  }

  // 4) Saved Pins (places: #7B3FE4 drop pin + white-capsule AR/EN label; streets: #7B3FE4 line + line label or centroid pin fallback)
  val purpleInt = RoadColors.PinPurple.toArgb()

  uiState.savedPins.forEach { pin ->
    if (pin.isStreet && pin.streetLines.any { it.size >= 2 }) {
      val streetLabel = pin.mapLabelText(uiState.settings.nameOrder).replace('\n', ' ')
      pin.streetLines.forEach { linePts ->
        val safePts = safeLinePoints(linePts)
        if (safePts != null) {
          val line = LineString.fromLngLats(safePts)
          val lf = Feature.fromGeometry(line)
          lf.addNumberProperty("savedPinId", pin.id)
          lf.addStringProperty("label", streetLabel)
          b.savedStreetFeatures += lf
          java.util.Collections.addAll(b.savedStreetKeyItems, pin.id, streetLabel, safePts.size, safePts.first().latitude(), safePts.last().longitude())
        }
      }
    } else {
      // The chase-camera range only declutters while the camera follows you; a pin you look at stays.
      val keepSavedPin =
        maxPinDistanceMeters == null ||
          renderPoint == null ||
          !uiState.isFollowingUser ||
          pin.id == uiState.focusedPin?.id ||
          pin.id == uiState.activeRoutePinId ||
          pin.id == uiState.selectedPinId ||
          GeoMath.haversineMeters(renderPoint, pin.point) <= maxPinDistanceMeters
      if (!keepSavedPin) return@forEach
      val pinPt = safePoint(pin.point) ?: return@forEach
      val labelText = pin.mapLabelText(uiState.settings.nameOrder)
      val iconId = "saved_pin_${pin.id}_${labelText.hashCode()}_$themeKey"
      b.images += iconId to { createSavedPinWithCapsuleBitmap(context, labelText, purpleInt, isMapDark) }
      val pf = Feature.fromGeometry(pinPt)
      pf.addNumberProperty("savedPinId", pin.id)
      pf.addStringProperty("iconId", iconId)
      b.savedPinFeatures += pf
      java.util.Collections.addAll(b.savedPinKeyItems, pin.id, iconId, pinPt.latitude(), pinPt.longitude())
    }
  }

  if (uiState.settings.landmarksAheadEnabled && uiState.landmarksAhead.isNotEmpty()) {
    uiState.landmarksAhead.forEach { lm ->
      if (maxPinDistanceMeters != null && renderPoint != null &&
        GeoMath.haversineMeters(renderPoint, lm.point) > maxPinDistanceMeters
      ) {
        return@forEach
      }
      val lmPt = safePoint(lm.point) ?: return@forEach
      val title = lm.name.primaryText ?: return@forEach
      val iconId = "lm_${lm.id}_${title.hashCode()}_$themeKey"
      b.images += iconId to { createLandmarkBadgeBitmap(context, title, isMapDark) }
      b.landmarkFeatures += Feature.fromGeometry(lmPt).apply {
        addStringProperty("iconId", iconId)
      }
      java.util.Collections.addAll(b.landmarkKeyItems, iconId, lmPt.latitude(), lmPt.longitude())
    }
  }
  return b
}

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
): Bitmap {
  val density = context.resources.displayMetrics.density
  val scaledDensity = density * context.resources.configuration.fontScale
  val maxLabelWidthPx = (220f * density).toInt().coerceAtLeast(120)

  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textSize = 13f * scaledDensity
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
    color = android.graphics.Color.argb(235, 18, 24, 33)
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
): Bitmap {
  val density = context.resources.displayMetrics.density
  val scaledDensity = density * context.resources.configuration.fontScale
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
    textSize = (if (label.length >= 2) 15f else 18f) * scaledDensity
    typeface = RoadFonts.bold(context)
  }
  val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
  canvas.drawText(label, cx, textY, textPaint)
  return bmp
}

private fun createMockLockBadgeBitmap(context: Context): Bitmap {
  val density = context.resources.displayMetrics.density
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
private fun createStreetNameBadgeBitmap(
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
): Bitmap {
  val density = context.resources.displayMetrics.density
  val scaledDensity = density * context.resources.configuration.fontScale
  val maxWidthPx = (220f * density).toInt()
  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    // Car use: street names >= 16sp (project brief).
    textSize = (if (emphasized) 17f else 16f) * scaledDensity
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
        setSpan(android.text.style.AbsoluteSizeSpan((14f * scaledDensity).toInt()), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
  val rect = RectF(cardLeft + 1f, 1f, cardLeft + cardW - 1f, cardH)
  val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(50, 0, 0, 0) }
  canvas.drawRoundRect(RectF(rect.left, rect.top + 1.5f * density, rect.right, rect.bottom + 1.5f * density), 8f * density, 8f * density, shadow)
  val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(235, 18, 24, 33)
  }
  val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(46, 255, 255, 255)
    style = Paint.Style.STROKE
    strokeWidth = density
  }
  canvas.drawRoundRect(rect, 8f * density, 8f * density, bg)
  canvas.drawRoundRect(rect, 8f * density, 8f * density, border)
  if (accentStroke) {
    val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentArgb
      style = Paint.Style.STROKE
      strokeWidth = 2f * density
    }
    canvas.drawRoundRect(rect, 8f * density, 8f * density, accent)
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

private fun createLandmarkBadgeBitmap(
  context: Context,
  label: String,
  isDark: Boolean,
): Bitmap {
  val density = context.resources.displayMetrics.density
  val scaledDensity = density * context.resources.configuration.fontScale
  val maxWidthPx = (220f * density).toInt().coerceAtLeast(80)
  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textSize = 13f * scaledDensity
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
  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(235, 18, 24, 33) }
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
    color = RoadSemanticColors.Neutral.toArgb()
  })
  return bmp
}

private fun createUserChevronBitmap(context: Context): Bitmap {
  val density = context.resources.displayMetrics.density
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

private fun buildRasterStyleJson(tileUrlTemplate: String): String =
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

/** Adds a style image once per style (no getImage copy per sync) and marks it used for [pruneHudImages]. */
private inline fun ensureHudImage(style: Style, cache: HudSyncCache, id: String, make: () -> android.graphics.Bitmap) {
  if (cache.dynamicImages.put(id, cache.syncCounter) == null) style.addImage(id, make())
}

/** Native image memory grew without bound on long drives: drop images no sync has used for a while. */
private fun pruneHudImages(style: Style, cache: HudSyncCache) {
  if (cache.dynamicImages.size <= 64) return
  val stale = cache.dynamicImages.filterValues { cache.syncCounter - it > 20 }.keys
  for (id in stale) {
    runCatching { style.removeImage(id) }
    cache.dynamicImages.remove(id)
  }
}
