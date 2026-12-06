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

/** Pin / stub / saved-pin / landmark feature lists. Built off main: touches no Style, MapLibreMap or HudSyncCache. */
internal class HudFeatureBuild(val maxPinDistanceMeters: Double?) {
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
internal fun hudStubClampMeters(
  context: Context,
  map: MapLibreMap?,
  uiState: RoadHudUiState,
  chasePose: ChaseCameraPose?,
): Double? {
  val renderPoint = uiState.displayLocationPoint ?: uiState.location?.point
  return if (!uiState.isOverviewMode && renderPoint != null) {
      val clampPitch = chasePose?.tiltDeg ?: if (uiState.travelMode == TravelMode.DRIVING) 32.0 else 16.0
      val clampZoom = chasePose?.zoom ?: if (uiState.travelMode == TravelMode.DRIVING) 17.0 else 17.8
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

internal fun buildHudFeatures(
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
  val sizeClass = hudSizeClassOf(context)
  val themeKey = hudThemeKey(isMapDark, sizeClass)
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
        b.images += iconId to { createPinBitmap(context, cand.badgeId, colorInt, isMapDark, sizeClass) }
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
          b.images += iconId to { createPinBitmap(context, branch.badgeId, colorInt, isMapDark, sizeClass) }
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
            b.images += iconId to { createPinBitmap(context, overflowLabel, colorInt, isMapDark, sizeClass) }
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
        b.images += iconId to { createPinBitmap(context, label, colorInt, isMapDark, sizeClass) }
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
    val neutralColor = if (isMapDark) HudColors.Dark.onSurfaceTertiary.toArgb() else 0xFF64748B.toInt()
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
      b.images += iconId to { createPinBitmap(context, label, neutralColor, isMapDark, sizeClass) }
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
      b.images += iconId to { createSavedPinWithCapsuleBitmap(context, labelText, purpleInt, isMapDark, sizeClass) }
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
      b.images += iconId to { createLandmarkBadgeBitmap(context, title, isMapDark, sizeClass) }
      b.landmarkFeatures += Feature.fromGeometry(lmPt).apply {
        addStringProperty("iconId", iconId)
      }
      java.util.Collections.addAll(b.landmarkKeyItems, iconId, lmPt.latitude(), lmPt.longitude())
    }
  }
  return b
}
