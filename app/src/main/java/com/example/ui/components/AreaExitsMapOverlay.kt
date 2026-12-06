package com.example.ui.components

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import com.example.R
import com.example.data.model.GeoPoint
import com.example.data.model.NameOrder
import com.example.domain.GeoMath
import com.example.ui.AreaExitsUiState
import com.example.ui.ds.HudColors
import com.example.ui.ds.HudSizeClass
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

internal const val LYR_AREA_SPOTS = "lyr_area_spots"
internal const val LYR_AREA_EXIT_LABELS = "lyr_area_exit_labels"
private const val SRC_AREA_CIRCLE = "src_area_circle"
private const val SRC_AREA_ROADS = "src_area_roads"
private const val SRC_AREA_EXIT_LINES = "src_area_exit_lines"
private const val SRC_AREA_EXIT_LABELS = "src_area_exit_labels"
private const val SRC_AREA_SPOTS = "src_area_spots"
private const val SRC_AREA_DEAD = "src_area_dead"
private const val SRC_AREA_VERTS = "src_area_verts"
private const val LYR_AREA_DEAD = "lyr_area_dead"
private const val LYR_AREA_VERTS = "lyr_area_verts"
private const val LYR_AREA_CIRCLE_FILL = "lyr_area_circle_fill"
private const val LYR_AREA_CIRCLE_LINE = "lyr_area_circle_line"
private const val LYR_AREA_ROADS = "lyr_area_roads"
private const val LYR_AREA_EXIT_LINES = "lyr_area_exit_lines"

private val AREA_LAYERS =
  listOf(
    LYR_AREA_CIRCLE_FILL, LYR_AREA_CIRCLE_LINE, LYR_AREA_DEAD, LYR_AREA_ROADS, LYR_AREA_EXIT_LINES,
    LYR_AREA_VERTS, LYR_AREA_EXIT_LABELS, LYR_AREA_SPOTS,
  )
private val AREA_SOURCES =
  listOf(SRC_AREA_CIRCLE, SRC_AREA_ROADS, SRC_AREA_EXIT_LINES, SRC_AREA_EXIT_LABELS, SRC_AREA_SPOTS, SRC_AREA_DEAD, SRC_AREA_VERTS)

/** Bitmaps this overlay added per style, so closing the overlay can drop them. */
private val overlayImages = java.util.WeakHashMap<Style, MutableSet<String>>()

private fun pt(p: GeoPoint): Point = Point.fromLngLat(p.lon, p.lat)

private fun line(vararg pts: GeoPoint): LineString = LineString.fromLngLats(pts.map(::pt))

private fun ensureLayers(style: Style, amber: Int, sizeClass: HudSizeClass) {
  if (style.getSource(SRC_AREA_CIRCLE) != null) return
  val k = sizeClass.lineScale()
  AREA_SOURCES.forEach { style.addSource(GeoJsonSource(it)) }
  style.addLayer(
    FillLayer(LYR_AREA_CIRCLE_FILL, SRC_AREA_CIRCLE)
      .withProperties(PropertyFactory.fillColor(amber), PropertyFactory.fillOpacity(0.10f)),
  )
  style.addLayer(
    LineLayer(LYR_AREA_CIRCLE_LINE, SRC_AREA_CIRCLE)
      .withProperties(PropertyFactory.lineColor(amber), PropertyFactory.lineWidth(2f * k), PropertyFactory.lineOpacity(0.7f)),
  )
  style.addLayer(
    LineLayer(LYR_AREA_DEAD, SRC_AREA_DEAD)
      .withProperties(
        PropertyFactory.lineColor(0xFF8A8A8A.toInt()),
        PropertyFactory.lineWidth(4f * k),
        PropertyFactory.lineOpacity(0.6f),
        PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
      ),
  )
  style.addLayer(
    LineLayer(LYR_AREA_ROADS, SRC_AREA_ROADS)
      .withProperties(
        PropertyFactory.lineColor(amber),
        PropertyFactory.lineWidth(6f * k),
        PropertyFactory.lineOpacity(0.28f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
  )
  style.addLayer(
    LineLayer(LYR_AREA_EXIT_LINES, SRC_AREA_EXIT_LINES)
      .withProperties(
        PropertyFactory.lineColor(amber),
        PropertyFactory.lineWidth(5f * k),
        PropertyFactory.lineOpacity(Expression.get("alpha")),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
      ),
  )
  style.addLayer(
    CircleLayer(LYR_AREA_VERTS, SRC_AREA_VERTS)
      .withProperties(
        PropertyFactory.circleRadius(6f * k),
        PropertyFactory.circleColor(amber),
        PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
        PropertyFactory.circleStrokeWidth(2f * k),
      ),
  )
  for ((layer, src) in listOf(LYR_AREA_EXIT_LABELS to SRC_AREA_EXIT_LABELS, LYR_AREA_SPOTS to SRC_AREA_SPOTS)) {
    style.addLayer(
      SymbolLayer(layer, src).withProperties(
        PropertyFactory.iconImage(Expression.get("iconId")),
        PropertyFactory.iconOpacity(Expression.get("alpha")),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
      ),
    )
  }
}

/** Removes every layer, source and image of the overlay (also cancels nothing: the job is owned by the ViewModel). */
internal fun clearAreaExitsOverlay(style: Style) {
  AREA_LAYERS.forEach { runCatching { style.removeLayer(it) } }
  AREA_SOURCES.forEach { runCatching { style.removeSource(it) } }
  overlayImages.remove(style)?.forEach { runCatching { style.removeImage(it) } }
}

/** Adds or updates the overlay for [area]; removes it when [area] is null. */
internal fun syncAreaExitsOverlay(
  context: Context,
  style: Style,
  area: AreaExitsUiState?,
  isDark: Boolean,
  nameOrder: NameOrder,
) {
  if (area == null) {
    clearAreaExitsOverlay(style)
    return
  }
  val amber = AreaAmber.toArgb()
  val sizeClass = hudSizeClassOf(context)
  ensureLayers(style, amber, sizeClass)
  val theme = hudThemeKey(isDark, sizeClass)
  val images = overlayImages.getOrPut(style) { HashSet() }
  fun image(id: String, make: () -> android.graphics.Bitmap) {
    if (images.add(id) && style.getImage(id) == null) style.addImage(id, make())
  }
  val unnamed = context.getString(R.string.area_unnamed)

  // Outline: the circle or polygon; while drawing, the polygon so far (a line below 3 vertices) plus vertex dots.
  val draw = area.drawPoints
  val outline =
    when {
      draw == null -> area.shape.rings.filter { it.size >= 3 }.map { Feature.fromGeometry(Polygon.fromLngLats(listOf((it + it.first()).map(::pt)))) }
      draw.size >= 3 -> listOf(Feature.fromGeometry(Polygon.fromLngLats(listOf((draw + draw.first()).map(::pt)))))
      draw.size == 2 -> listOf(Feature.fromGeometry(LineString.fromLngLats(draw.map(::pt))))
      else -> emptyList()
    }
  style.getSourceAs<GeoJsonSource>(SRC_AREA_CIRCLE)?.setGeoJson(FeatureCollection.fromFeatures(outline))
  style.getSourceAs<GeoJsonSource>(SRC_AREA_VERTS)
    ?.setGeoJson(FeatureCollection.fromFeatures(draw.orEmpty().map { Feature.fromGeometry(pt(it)) }))
  val analysis = area.analysis
  style.getSourceAs<GeoJsonSource>(SRC_AREA_DEAD)
    ?.setGeoJson(FeatureCollection.fromFeatures(analysis?.deadEnds.orEmpty().filter { it.size >= 2 }.map { Feature.fromGeometry(LineString.fromLngLats(it.map(::pt))) }))
  val roadLines = analysis?.mainRoads?.flatMap { it.lines }?.filter { it.size >= 2 }.orEmpty()
  style.getSourceAs<GeoJsonSource>(SRC_AREA_ROADS)
    ?.setGeoJson(FeatureCollection.fromFeatures(roadLines.map { Feature.fromGeometry(LineString.fromLngLats(it.map(::pt))) }))

  val lineFeatures = ArrayList<Feature>()
  val labelFeatures = ArrayList<Feature>()
  for (e in analysis?.exits.orEmpty()) {
    val alpha = if ((area.selectedExitId != null && area.selectedExitId != e.id) || e.deadEnd) 0.35 else 1.0
    val tip = GeoMath.offsetPoint(e.point, e.bearingDeg, 25.0)
    val tail = GeoMath.offsetPoint(e.point, e.bearingDeg + 180.0, 35.0)
    val h1 = GeoMath.offsetPoint(tip, e.bearingDeg + 150.0, 14.0)
    val h2 = GeoMath.offsetPoint(tip, e.bearingDeg - 150.0, 14.0)
    for (g in listOf(line(tail, tip), line(h1, tip, h2))) {
      lineFeatures += Feature.fromGeometry(g).apply { addNumberProperty("alpha", alpha) }
    }
    val label = "${compassArrow(e.direction)} ${areaRoadName(e.tags, nameOrder, unnamed)}${if (e.deadEnd) " ×" else ""}"
    val id = "area_exit_${label.hashCode()}_$theme"
    image(id) { createSavedPinWithCapsuleBitmap(context, label, amber, isDark, sizeClass) }
    labelFeatures +=
      Feature.fromGeometry(pt(tip)).apply {
        addStringProperty("iconId", id)
        addNumberProperty("alpha", alpha)
        addNumberProperty("exitId", e.id)
      }
  }
  // Parking arrow on each spot: the way the car should face.
  for (s in area.spots) {
    val tip = GeoMath.offsetPoint(s.point, s.headingDeg, 26.0)
    val h1 = GeoMath.offsetPoint(tip, s.headingDeg + 150.0, 10.0)
    val h2 = GeoMath.offsetPoint(tip, s.headingDeg - 150.0, 10.0)
    for (g in listOf(line(s.point, tip), line(h1, tip, h2))) {
      lineFeatures += Feature.fromGeometry(g).apply { addNumberProperty("alpha", 1.0) }
    }
  }
  style.getSourceAs<GeoJsonSource>(SRC_AREA_EXIT_LINES)?.setGeoJson(FeatureCollection.fromFeatures(lineFeatures))
  style.getSourceAs<GeoJsonSource>(SRC_AREA_EXIT_LABELS)?.setGeoJson(FeatureCollection.fromFeatures(labelFeatures))

  val spotFeatures =
    area.spots.map { s ->
      val sel = s.rank == area.selectedSpotRank
      val id = "area_spot_${s.rank}_${if (sel) 1 else 0}_$theme"
      image(id) { createPinBitmap(context, s.rank.toString(), if (sel) amber else HudColors.forDark(isDark).accent.toArgb(), isDark, sizeClass) }
      Feature.fromGeometry(pt(s.point)).apply {
        addStringProperty("iconId", id)
        addNumberProperty("alpha", 1.0)
        addNumberProperty("spotRank", s.rank)
      }
    }
  // U-turn point of the selected exit (no spotRank, so a tap on it does nothing).
  val uTurn =
    analysis?.exits?.firstOrNull { it.id == area.selectedExitId && it.needsUTurn }?.uTurnPoint?.let { p ->
      val id = "area_uturn_$theme"
      image(id) { createPinBitmap(context, "U", amber, isDark, sizeClass) }
      listOf(Feature.fromGeometry(pt(p)).apply { addStringProperty("iconId", id); addNumberProperty("alpha", 1.0) })
    }.orEmpty()
  style.getSourceAs<GeoJsonSource>(SRC_AREA_SPOTS)?.setGeoJson(FeatureCollection.fromFeatures(spotFeatures + uTurn))
}
