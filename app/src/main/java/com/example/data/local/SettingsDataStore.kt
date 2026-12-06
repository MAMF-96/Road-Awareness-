package com.example.data.local

import com.example.util.DevMode
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.example.config.AppConfig
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DeveloperOrientation
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandscapePanelSide
import com.example.data.model.MapService
import com.example.data.model.NameOrder
import com.example.data.model.PanelStyle
import com.example.data.model.QualitySetting
import com.example.data.model.StreetDisplayMode
import com.example.data.model.TestSpot
import com.example.data.model.ThemePreference
import com.example.data.model.TravelMode
import com.example.data.model.UnitPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val Context.settingsDataStore by preferencesDataStore(name = "road_awareness_prefs")

data class UserSettings(
  val themePreference: ThemePreference = ThemePreference.AUTO,
  val panelStyle: PanelStyle = PanelStyle.ALWAYS_DARK,
  val unitPreference: UnitPreference = UnitPreference.METRIC,
  val arabicTtsEnabled: Boolean = false,
  val travelMode: TravelMode = TravelMode.DRIVING,
  val showGraphInspector: Boolean = false,
  val showGraphEdges: Boolean = false,
  val mockLocationEnabled: Boolean = BuildConfig.DEBUG,
  val experimentalBlurEnabled: Boolean = false,
  val reduceTransparencyEnabled: Boolean = false,
  val lastMockLat: Double? = null,
  val lastMockLon: Double? = null,
  val lastMockHeadingDeg: Double = AppConfig.DEFAULT_FALLBACK_HEADING_DEG,
  val lastLiveLat: Double? = null,
  val lastLiveLon: Double? = null,
  val mockSpeedKmh: Double = 30.0,
  val mockAccuracyMeters: Float = 3.0f,
  val mockJitterEnabled: Boolean = false,
  val savedTestSpots: List<TestSpot> = emptyList(),
  val testSpotsSeeded: Boolean = false,
  val developerOrientation: DeveloperOrientation = DeveloperOrientation.AUTO,
  val landscapePanelSide: LandscapePanelSide? = null,
  val horizonDistanceMeters: Double = AppConfig.DRIVING_DEFAULT_HORIZON_M,
  val showMinorJunctions: Boolean = true,
  val countSlowLaneStreets: Boolean = true,
  val showPassedStreets: Boolean = false,
  val landmarksAheadEnabled: Boolean = true,
  val recentSearches: List<String> = emptyList(),
  val ladderOrder: LadderOrder = LadderOrder.NEAREST_AT_TOP,
  val chaseCameraEnabled: Boolean = false,
  val chaseCameraDistance: ChaseCameraDistance = ChaseCameraDistance.CLOSE,
  val performanceModeEnabled: Boolean = false,
  val keepScreenOn: Boolean = true,
  val backgroundTrackingWhileDriving: Boolean = true,
  val ladderTextSize: LadderTextSize = LadderTextSize.LARGE,
  val ladderTextSizeCustomized: Boolean = false,
  val nameOrder: NameOrder = NameOrder.ARABIC_FIRST,
  val showDataSourceChips: Boolean = false,
  val qualitySetting: QualitySetting = QualitySetting.AUTO,
  val chaseZoomTrim: Double = 0.0,
  val chaseTiltOverrideDeg: Double? = null,
  val chaseVehiclePosFraction: Double? = null,
  val chaseCurveLeanPercent: Int = 100,
  val streetDisplayMode: StreetDisplayMode = StreetDisplayMode.MAP_LABELS,
  /** null = auto (off in portrait, on in landscape when space allows). */
  val showSchematicOverride: Boolean? = null,
  /** Opt-in: record street names driven (device only; trips keep a simplified GPS trail). */
  val tripHistoryEnabled: Boolean = true,
  /** First-run intro cards finished or skipped. */
  val onboardingDone: Boolean = false,
  /** One-time "download your home area" prompt already shown. */
  val homeAreaPromptDone: Boolean = false,
  val mapService: MapService = MapService.OPENFREEMAP,
  /** User-supplied Protomaps API key; never hardcoded or committed. */
  val protomapsApiKey: String = "",
  /** Original name of the imported .pmtiles file (the copy lives at ProtomapsConfig.importFile), null when none. */
  val protomapsFileName: String? = null,
  /** Area exits: last used analysis radius in metres (200, 400, 800 or 1500). */
  val areaExitsRadiusMeters: Int = 400,
) {
  fun showSchematic(@Suppress("UNUSED_PARAMETER") isLandscape: Boolean): Boolean = showSchematicOverride ?: true
}

/**
 * App settings. The DataStore is injectable so tests can use a fresh store per test; the
 * process-wide [settingsDataStore] delegate can hang across Robolectric test applications.
 */
class SettingsRepository internal constructor(
  private val store: DataStore<Preferences>,
  /** Last live/mock position. Production: file under noBackupFilesDir, so it never reaches cloud backup. */
  private val positionStore: DataStore<Preferences> = store,
  /** Low-end device: fresh-install defaults become performance mode on, chase camera off. */
  private val lowEndDevice: Boolean = false,
) {
  constructor(context: Context) : this(
    context.applicationContext.settingsDataStore,
    positionDataStore(context.applicationContext),
    com.example.util.DeviceClass.isLowEnd(context),
  )

  private val keyTheme = stringPreferencesKey("theme_preference")
  private val keyPanelStyle = stringPreferencesKey("panel_style")
  private val keyUnitPref = stringPreferencesKey("unit_preference")
  private val keyArabicTts = booleanPreferencesKey("arabic_tts_enabled")
  private val keyTravelMode = stringPreferencesKey("travel_mode")
  private val keyShowInspector = booleanPreferencesKey("show_graph_inspector")
  private val keyShowGraphEdges = booleanPreferencesKey("show_graph_edges")
  private val keyMockLocation = booleanPreferencesKey("mock_location_enabled")
  private val keyExperimentalBlur = booleanPreferencesKey("experimental_glass_blur")
  private val keyReduceTransparency = booleanPreferencesKey("reduce_transparency")
  private val keyLastMockLat = doublePreferencesKey("last_mock_lat")
  private val keyLastMockLon = doublePreferencesKey("last_mock_lon")
  private val keyLastMockHeading = doublePreferencesKey("last_mock_heading_deg")
  private val keyLastLiveLat = doublePreferencesKey("last_live_lat")
  private val keyLastLiveLon = doublePreferencesKey("last_live_lon")
  private val keyMockSpeedKmh = doublePreferencesKey("mock_speed_kmh")
  private val keyMockAccuracyMeters = floatPreferencesKey("mock_accuracy_meters")
  private val keyMockJitterEnabled = booleanPreferencesKey("mock_jitter_enabled")
  private val keySavedTestSpots = stringPreferencesKey("saved_test_spots_json")
  private val keyTestSpotsSeeded = booleanPreferencesKey("test_spots_seeded")
  private val keyDeveloperOrientation = stringPreferencesKey("developer_orientation")
  private val keyLandscapePanelSide = stringPreferencesKey("landscape_panel_side")
  private val keyShowMinorJunctions = booleanPreferencesKey("show_minor_junctions")
  private val keyCountSlowLane = booleanPreferencesKey("count_slow_lane_streets")
  private val keyShowPassedStreets = booleanPreferencesKey("show_passed_streets")
  private val keyLandmarksAheadEnabled = booleanPreferencesKey("landmarks_ahead_enabled")
  private val keyRecentSearches = stringPreferencesKey("recent_searches_json")
  private val keyLadderOrder = stringPreferencesKey("ladder_order")
  private val keyChaseCameraEnabled = booleanPreferencesKey("chase_camera_enabled")
  private val keyChaseCameraDistance = stringPreferencesKey("chase_camera_distance")
  private val keyPerformanceMode = booleanPreferencesKey("performance_mode_enabled")
  private val keyKeepScreenOn = booleanPreferencesKey("keep_screen_on")
  private val keyBackgroundTrackingWhileDriving = booleanPreferencesKey("background_tracking_while_driving")
  private val keyLadderTextSize = stringPreferencesKey("ladder_text_size")
  private val keyLadderTextSizeCustomized = booleanPreferencesKey("ladder_text_size_customized")
  private val keyNameOrder = stringPreferencesKey("name_order")
  private val keyShowDataSourceChips = booleanPreferencesKey("show_data_source_chips")
  private val keyQualitySetting = stringPreferencesKey("quality_setting")
  private val keyChaseZoomTrim = doublePreferencesKey("chase_zoom_trim")
  private val keyChaseTiltOverride = doublePreferencesKey("chase_tilt_override_deg")
  private val keyChaseVehiclePosFraction = doublePreferencesKey("chase_vehicle_pos_fraction")
  private val keyChaseCurveLeanPercent = androidx.datastore.preferences.core.intPreferencesKey("chase_curve_lean_percent")
  private val keyStreetDisplayMode = stringPreferencesKey("street_display_mode")
  private val keyShowSchematic = booleanPreferencesKey("show_schematic")
  private val keyTripHistory = booleanPreferencesKey("trip_history_enabled")
  private val keyOnboardingDone = booleanPreferencesKey("onboarding_done")
  private val keyHomeAreaPromptDone = booleanPreferencesKey("home_area_prompt_done")
  private val keyMapService = stringPreferencesKey("map_service")
  private val keyProtomapsApiKey = stringPreferencesKey("protomaps_api_key")
  private val keyProtomapsFileName = stringPreferencesKey("protomaps_file_name")
  private val keyAreaExitsRadius = androidx.datastore.preferences.core.intPreferencesKey("area_exits_radius_m")

  /** One-time move of position keys out of the backed-up store; no-op when both stores are the same. */
  private suspend fun migrateLegacyPosition() {
    if (positionStore === store) return
    val old = store.data.first()
    val legacy = listOf(keyLastMockLat, keyLastMockLon, keyLastLiveLat, keyLastLiveLon)
    if (legacy.none { it in old }) return
    positionStore.edit { new -> for (k in legacy) if (k !in new) old[k]?.let { new[k] = it } }
    store.edit { for (k in legacy) it.remove(k) }
  }

  val settingsFlow: Flow<UserSettings> =
    flow {
      migrateLegacyPosition()
      emitAll(combine(store.data, positionStore.data) { prefs, pos -> prefs to pos })
    }.map { (prefs, pos) ->
      val theme =
        runCatching { ThemePreference.valueOf(prefs[keyTheme] ?: ThemePreference.AUTO.name) }
          .getOrDefault(ThemePreference.AUTO)
      // UI is always dark: any saved panel style is ignored.
      val panelStyle = PanelStyle.ALWAYS_DARK
      val unitPref =
        runCatching { UnitPreference.valueOf(prefs[keyUnitPref] ?: UnitPreference.METRIC.name) }
          .getOrDefault(UnitPreference.METRIC)
      val mode =
        runCatching { TravelMode.valueOf(prefs[keyTravelMode] ?: TravelMode.DRIVING.name) }
          .getOrDefault(TravelMode.DRIVING)
      val devOrientation =
        if (DevMode.isOn) {
          runCatching {
            DeveloperOrientation.valueOf(prefs[keyDeveloperOrientation] ?: DeveloperOrientation.AUTO.name)
          }.getOrDefault(DeveloperOrientation.AUTO)
        } else {
          DeveloperOrientation.AUTO
        }
      val spots =
        if (DevMode.isOn) decodeSpots(prefs[keySavedTestSpots]) else emptyList()
      val panelSide =
        prefs[keyLandscapePanelSide]?.let { raw ->
          runCatching { LandscapePanelSide.valueOf(raw) }.getOrNull()
        }
      val rawTiltOverride = prefs[keyChaseTiltOverride]?.takeIf { !it.isNaN() && it >= 40.0 && it <= 75.0 }
      val rawVehiclePos = prefs[keyChaseVehiclePosFraction]?.takeIf { !it.isNaN() && it in 0.65..0.90 }
      UserSettings(
        themePreference = theme,
        panelStyle = panelStyle,
        unitPreference = unitPref,
        arabicTtsEnabled = prefs[keyArabicTts] ?: false,
        travelMode = mode,
        showGraphInspector = if (DevMode.isOn) (prefs[keyShowInspector] ?: false) else false,
        showGraphEdges = if (DevMode.isOn) (prefs[keyShowGraphEdges] ?: false) else false,
        mockLocationEnabled = if (DevMode.isOn) (prefs[keyMockLocation] ?: BuildConfig.DEBUG) else false,
        // Both options were removed from Settings; ignore any value saved by older builds.
        experimentalBlurEnabled = false,
        reduceTransparencyEnabled = false,
        lastMockLat = pos[keyLastMockLat],
        lastMockLon = pos[keyLastMockLon],
        lastMockHeadingDeg = ((prefs[keyLastMockHeading] ?: AppConfig.DEFAULT_FALLBACK_HEADING_DEG) % 360.0 + 360.0) % 360.0,
        lastLiveLat = pos[keyLastLiveLat],
        lastLiveLon = pos[keyLastLiveLon],
        mockSpeedKmh = (prefs[keyMockSpeedKmh] ?: 30.0).coerceIn(0.0, 120.0),
        mockAccuracyMeters = (prefs[keyMockAccuracyMeters] ?: 3.0f).coerceIn(3.0f, 50.0f),
        mockJitterEnabled = if (DevMode.isOn) (prefs[keyMockJitterEnabled] ?: false) else false,
        savedTestSpots = spots,
        testSpotsSeeded = prefs[keyTestSpotsSeeded] ?: false,
        developerOrientation = devOrientation,
        landscapePanelSide = panelSide,
        // Horizon is fixed at 3 km; any saved value is ignored.
        horizonDistanceMeters = AppConfig.DRIVING_DEFAULT_HORIZON_M,
        showMinorJunctions = prefs[keyShowMinorJunctions] ?: true,
        countSlowLaneStreets = prefs[keyCountSlowLane] ?: true,
        showPassedStreets = prefs[keyShowPassedStreets] ?: false,
        landmarksAheadEnabled = prefs[keyLandmarksAheadEnabled] ?: true,
        recentSearches = decodeRecentSearches(prefs[keyRecentSearches]),
        ladderOrder =
          runCatching { LadderOrder.valueOf(prefs[keyLadderOrder] ?: LadderOrder.NEAREST_AT_TOP.name) }
            .getOrDefault(LadderOrder.NEAREST_AT_TOP),
        chaseCameraEnabled = prefs[keyChaseCameraEnabled] ?: false,
        chaseCameraDistance =
          runCatching { ChaseCameraDistance.valueOf(prefs[keyChaseCameraDistance] ?: ChaseCameraDistance.CLOSE.name) }
            .getOrDefault(ChaseCameraDistance.CLOSE),
        performanceModeEnabled = prefs[keyPerformanceMode] ?: lowEndDevice,
        keepScreenOn = prefs[keyKeepScreenOn] ?: true,
        backgroundTrackingWhileDriving = prefs[keyBackgroundTrackingWhileDriving] ?: true,
        ladderTextSize =
          runCatching { LadderTextSize.valueOf(prefs[keyLadderTextSize] ?: LadderTextSize.LARGE.name) }
            .getOrDefault(LadderTextSize.LARGE),
        ladderTextSizeCustomized = prefs[keyLadderTextSizeCustomized] ?: false,
        nameOrder =
          runCatching { NameOrder.valueOf(prefs[keyNameOrder] ?: NameOrder.ARABIC_FIRST.name) }
            .getOrDefault(NameOrder.ARABIC_FIRST),
        showDataSourceChips = if (DevMode.isOn) (prefs[keyShowDataSourceChips] ?: false) else false,
        qualitySetting =
          runCatching { QualitySetting.valueOf(prefs[keyQualitySetting] ?: QualitySetting.AUTO.name) }
            .getOrDefault(QualitySetting.AUTO),
        chaseZoomTrim = (prefs[keyChaseZoomTrim] ?: 0.0).coerceIn(-3.0, 3.0),
        chaseTiltOverrideDeg = rawTiltOverride,
        chaseVehiclePosFraction = rawVehiclePos,
        chaseCurveLeanPercent = (prefs[keyChaseCurveLeanPercent] ?: 100).coerceIn(0, 100),
        streetDisplayMode =
          runCatching { StreetDisplayMode.valueOf(prefs[keyStreetDisplayMode] ?: StreetDisplayMode.MAP_LABELS.name) }
            .getOrDefault(StreetDisplayMode.MAP_LABELS),
        showSchematicOverride = prefs[keyShowSchematic],
        tripHistoryEnabled = prefs[keyTripHistory] ?: true,
        onboardingDone = prefs[keyOnboardingDone] ?: false,
        homeAreaPromptDone = prefs[keyHomeAreaPromptDone] ?: false,
        mapService = runCatching { MapService.valueOf(prefs[keyMapService] ?: MapService.OPENFREEMAP.name) }.getOrDefault(MapService.OPENFREEMAP),
        protomapsApiKey = prefs[keyProtomapsApiKey] ?: "",
        protomapsFileName = prefs[keyProtomapsFileName],
        areaExitsRadiusMeters = prefs[keyAreaExitsRadius] ?: 400,
      )
    }

  suspend fun setTheme(theme: ThemePreference) {
    store.edit { it[keyTheme] = theme.name }
  }

  suspend fun setPanelStyle(style: PanelStyle) {
    store.edit { it[keyPanelStyle] = style.name }
  }

  suspend fun setUnitPreference(pref: UnitPreference) {
    store.edit { it[keyUnitPref] = pref.name }
  }

  suspend fun setArabicTtsEnabled(enabled: Boolean) {
    store.edit { it[keyArabicTts] = enabled }
  }

  suspend fun setTravelMode(mode: TravelMode) {
    store.edit { it[keyTravelMode] = mode.name }
  }

  suspend fun setShowGraphInspector(enabled: Boolean) {
    store.edit { it[keyShowInspector] = enabled }
  }

  suspend fun setShowGraphEdges(enabled: Boolean) {
    store.edit { it[keyShowGraphEdges] = enabled }
  }

  suspend fun setMockLocationEnabled(enabled: Boolean) {
    store.edit { it[keyMockLocation] = enabled }
  }

  suspend fun setExperimentalBlurEnabled(enabled: Boolean) {
    store.edit { it[keyExperimentalBlur] = enabled }
  }

  suspend fun setReduceTransparencyEnabled(enabled: Boolean) {
    store.edit { it[keyReduceTransparency] = enabled }
  }

  suspend fun setLastMockPoint(lat: Double, lon: Double) {
    positionStore.edit {
      it[keyLastMockLat] = lat
      it[keyLastMockLon] = lon
    }
  }

  suspend fun setLastMockState(lat: Double, lon: Double, headingDeg: Double) {
    setLastMockPoint(lat, lon)
    store.edit {
      it[keyLastMockHeading] = ((headingDeg % 360.0) + 360.0) % 360.0
    }
  }

  suspend fun setLastMockHeading(headingDeg: Double) {
    store.edit {
      it[keyLastMockHeading] = ((headingDeg % 360.0) + 360.0) % 360.0
    }
  }

  suspend fun setLastLivePoint(lat: Double, lon: Double) {
    positionStore.edit {
      it[keyLastLiveLat] = lat
      it[keyLastLiveLon] = lon
    }
  }

  suspend fun setMockSpeedKmh(speedKmh: Double) {
    store.edit {
      it[keyMockSpeedKmh] = speedKmh.coerceIn(0.0, 120.0)
    }
  }

  suspend fun setMockAccuracyMeters(accuracyMeters: Float) {
    store.edit {
      it[keyMockAccuracyMeters] = accuracyMeters.coerceIn(3.0f, 50.0f)
    }
  }

  suspend fun setMockJitterEnabled(enabled: Boolean) {
    store.edit { it[keyMockJitterEnabled] = enabled }
  }

  suspend fun setSavedTestSpots(spots: List<TestSpot>) {
    val json = encodeSpots(spots)
    store.edit { it[keySavedTestSpots] = json }
  }

  suspend fun seedTestSpotsOnceIfNeeded(seedSpots: List<TestSpot>) {
    if (!DevMode.isOn) return
    store.edit { prefs ->
      if (prefs[keyTestSpotsSeeded] == true) return@edit
      val existing = decodeSpots(prefs[keySavedTestSpots])
      val existingIds = existing.mapTo(HashSet()) { it.id }
      val merged = existing + seedSpots.filter { it.id !in existingIds }
      prefs[keySavedTestSpots] = encodeSpots(merged)
      prefs[keyTestSpotsSeeded] = true
    }
  }

  suspend fun setDeveloperOrientation(orientation: DeveloperOrientation) {
    store.edit { it[keyDeveloperOrientation] = orientation.name }
  }

  suspend fun setLandscapePanelSide(side: LandscapePanelSide) {
    store.edit { it[keyLandscapePanelSide] = side.name }
  }

  suspend fun setCountSlowLaneStreets(enabled: Boolean) {
    store.edit { it[keyCountSlowLane] = enabled }
  }

  suspend fun setShowPassedStreets(enabled: Boolean) {
    store.edit { it[keyShowPassedStreets] = enabled }
  }

  suspend fun setShowMinorJunctions(enabled: Boolean) {
    store.edit { it[keyShowMinorJunctions] = enabled }
  }

  suspend fun setLandmarksAheadEnabled(enabled: Boolean) {
    store.edit { it[keyLandmarksAheadEnabled] = enabled }
  }

  suspend fun setStreetDisplayMode(mode: StreetDisplayMode) {
    store.edit { it[keyStreetDisplayMode] = mode.name }
  }

  suspend fun setOnboardingDone(done: Boolean) {
    store.edit { it[keyOnboardingDone] = done }
  }

  suspend fun setHomeAreaPromptDone(done: Boolean) {
    store.edit { it[keyHomeAreaPromptDone] = done }
  }

  suspend fun setTripHistoryEnabled(enabled: Boolean) {
    store.edit { it[keyTripHistory] = enabled }
  }

  suspend fun setAreaExitsRadius(meters: Int) {
    store.edit { it[keyAreaExitsRadius] = meters }
  }

  suspend fun setMapService(service: MapService) {
    store.edit { it[keyMapService] = service.name }
  }

  suspend fun setProtomapsApiKey(key: String) {
    store.edit { it[keyProtomapsApiKey] = key }
  }

  suspend fun setProtomapsFileName(name: String?) {
    store.edit { if (name == null) it.remove(keyProtomapsFileName) else it[keyProtomapsFileName] = name }
  }

  suspend fun setShowSchematic(enabled: Boolean) {
    store.edit { it[keyShowSchematic] = enabled }
  }

  suspend fun setLadderOrder(order: LadderOrder) {
    store.edit { it[keyLadderOrder] = order.name }
  }

  suspend fun setChaseCameraEnabled(enabled: Boolean) {
    store.edit { it[keyChaseCameraEnabled] = enabled }
  }

  suspend fun setChaseCameraDistance(distance: ChaseCameraDistance) {
    store.edit { it[keyChaseCameraDistance] = distance.name }
  }

  suspend fun setPerformanceModeEnabled(enabled: Boolean) {
    store.edit { it[keyPerformanceMode] = enabled }
  }

  suspend fun setKeepScreenOn(enabled: Boolean) {
    store.edit { it[keyKeepScreenOn] = enabled }
  }

  suspend fun setBackgroundTrackingWhileDriving(enabled: Boolean) {
    store.edit { it[keyBackgroundTrackingWhileDriving] = enabled }
  }

  suspend fun setLadderTextSize(size: LadderTextSize) {
    store.edit {
      it[keyLadderTextSize] = size.name
      it[keyLadderTextSizeCustomized] = true
    }
  }

  suspend fun setNameOrder(order: NameOrder) {
    store.edit { it[keyNameOrder] = order.name }
  }

  suspend fun setShowDataSourceChips(enabled: Boolean) {
    store.edit { it[keyShowDataSourceChips] = enabled }
  }

  suspend fun setQualitySetting(quality: QualitySetting) {
    store.edit { it[keyQualitySetting] = quality.name }
  }

  suspend fun setChaseCameraTuning(
    zoomTrim: Double,
    tiltOverrideDeg: Double?,
    vehiclePosFraction: Double?,
    curveLeanPercent: Int,
  ) {
    store.edit { prefs ->
      prefs[keyChaseZoomTrim] = zoomTrim.coerceIn(-3.0, 3.0)
      if (tiltOverrideDeg == null) prefs.remove(keyChaseTiltOverride)
      else prefs[keyChaseTiltOverride] = tiltOverrideDeg.coerceIn(40.0, 75.0)
      if (vehiclePosFraction == null) prefs.remove(keyChaseVehiclePosFraction)
      else prefs[keyChaseVehiclePosFraction] = vehiclePosFraction.coerceIn(0.65, 0.90)
      prefs[keyChaseCurveLeanPercent] = curveLeanPercent.coerceIn(0, 100)
    }
  }

  suspend fun resetChaseCameraTuning() {
    store.edit { prefs ->
      prefs[keyChaseCameraDistance] = ChaseCameraDistance.CLOSE.name
      prefs[keyChaseZoomTrim] = 0.0
      prefs.remove(keyChaseTiltOverride)
      prefs.remove(keyChaseVehiclePosFraction)
      prefs[keyChaseCurveLeanPercent] = 100
    }
  }

  suspend fun addRecentSearch(query: String) {
    val clean = query.trim()
    if (clean.isEmpty()) return
    store.edit { prefs ->
      val existing = decodeRecentSearches(prefs[keyRecentSearches])
      val updated = (listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) }).take(10)
      prefs[keyRecentSearches] = JSONArray(updated).toString()
    }
  }

  companion object {
    private const val POSITION_FILE = "last_position.preferences_pb"

    @Volatile private var positionStoreSingleton: DataStore<Preferences>? = null

    // One DataStore instance per file per process, or DataStore throws.
    private fun positionDataStore(context: Context): DataStore<Preferences> =
      positionStoreSingleton ?: synchronized(this) {
        positionStoreSingleton ?: PreferenceDataStoreFactory.create {
          File(context.noBackupFilesDir, POSITION_FILE)
        }.also { positionStoreSingleton = it }
      }

    internal fun encodeSpots(spots: List<TestSpot>): String {
      val arr = JSONArray()
      for (spot in spots) {
        val obj = JSONObject()
        obj.put("id", spot.id)
        obj.put("name", spot.name)
        obj.put("lat", spot.lat)
        obj.put("lon", spot.lon)
        obj.put("headingDeg", spot.headingDeg)
        obj.put("travelMode", spot.travelMode.name)
        obj.put("createdAtMs", spot.createdAtMs)
        arr.put(obj)
      }
      return arr.toString()
    }

    internal fun decodeSpots(raw: String?): List<TestSpot> {
      if (raw.isNullOrBlank()) return emptyList()
      return runCatching {
        val arr = JSONArray(raw)
        buildList(arr.length()) {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val mode =
              runCatching { TravelMode.valueOf(obj.optString("travelMode", TravelMode.DRIVING.name)) }
                .getOrDefault(TravelMode.DRIVING)
            add(
              TestSpot(
                id = obj.optString("id", "spot_$i"),
                name = obj.optString("name", "Spot ${i + 1}"),
                lat = lat,
                lon = lon,
                headingDeg = obj.optDouble("headingDeg", 0.0),
                travelMode = mode,
                createdAtMs = obj.optLong("createdAtMs", 0L),
              )
            )
          }
        }
      }.getOrDefault(emptyList())
    }

    internal fun decodeRecentSearches(raw: String?): List<String> {
      if (raw.isNullOrBlank()) return emptyList()
      return runCatching {
        val arr = JSONArray(raw)
        buildList(arr.length()) {
          for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotEmpty()) add(v)
          }
        }.take(10)
      }.getOrDefault(emptyList())
    }
  }
}
