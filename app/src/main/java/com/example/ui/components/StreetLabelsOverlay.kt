package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.NameOrder
import com.example.data.model.RelativeDirection
import com.example.data.model.UnitSystem
import com.example.domain.StreetLabelPlanner
import com.example.domain.StreetLabelTelemetry
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.roundToInt

private data class PreparedLabel(
  val spec: StreetLabelPlanner.LabelSpec,
  val x: Float,
  val y: Float,
  val nameLine: String,
  val arLine: String?,
  val isNearest: Boolean,
)

/** Last frame's shown labels and their lateral shift, so signs keep their place while the camera moves. */
private class LabelMemory {
  var shiftById: Map<String, Float> = emptyMap()
}

/**
 * Fix Pass 4 / D (rev 2): a few calm street signs ON the map at the real junction positions.
 * - Only the next [StreetLabelPlanner.MAX_LABELS] streets within 600 m, none closer than 10 m.
 * - Fixed box size per street (distance has a fixed-width slot), so boxes never resize while driving.
 * - Last frame's signs keep their slot; a colliding sign is left out instead of stacking.
 * - Only anchors in the lower ~70% of the visible map (far junctions bunch up under tilt).
 */
@Composable
internal fun StreetLabelsOverlay(
  map: MapLibreMap,
  cameraTick: Int,
  specs: List<StreetLabelPlanner.LabelSpec>,
  mapSize: IntSize,
  padTopPx: Float,
  padBottomPx: Float,
  padLeftPx: Float,
  padRightPx: Float,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
  onSelectFeature: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (mapSize.width <= 0 || mapSize.height <= 0 || specs.isEmpty()) return
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer(cacheSize = 32)
  val memory = remember { LabelMemory() }
  val accent = MaterialTheme.colorScheme.primary
  val slowLaneLabel = stringResource(R.string.map_label_slow_lane)

  val haloStyle = TextStyle(color = Color.White, shadow = Shadow(color = Color.Black, offset = Offset(0f, 0f), blurRadius = 6f))
  val nameStyle = haloStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold)
  val arStyle = haloStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
  val distStyle = haloStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
  val maxNameWidthPx = with(density) { 150.dp.toPx() }
  val padHPx = with(density) { 6.dp.toPx() }
  val padVPx = with(density) { 3.dp.toPx() }
  val gapPx = with(density) { 14.dp.toPx() }
  val slowGapPx = with(density) { 24.dp.toPx() }
  val iconPx = with(density) { 14.dp.toPx() }
  // Fixed distance slot ("888 m" / "8.8 km") so the box does not resize as distances count down.
  val slotSampleShort = formatRoadDistance(888.0, unitSystem)
  val slotSampleLong = formatRoadDistance(8_800.0, unitSystem)
  val distSlotPx =
    remember(slotSampleShort, slotSampleLong, density) {
      maxOf(
        measurer.measure(slotSampleShort, style = distStyle).size.width,
        measurer.measure(slotSampleLong, style = distStyle).size.width,
      ).toFloat()
    }
  val sepPx = with(density) { 6.dp.toPx() }

  // Projection is recomputed on every camera move ([cameraTick]) and data update.
  val visTop = padTopPx
  val visBottom = mapSize.height - padBottomPx
  val visH = (visBottom - visTop).coerceAtLeast(1f)
  val prevShown = memory.shiftById
  val nearestId = specs.firstOrNull()?.id
  val prepared =
    specs.mapNotNull { spec ->
      val pt = runCatching { map.projection.toScreenLocation(LatLng(spec.anchor.lat, spec.anchor.lon)) }.getOrNull() ?: return@mapNotNull null
      // Hysteresis: a sign already shown keeps showing a bit longer at the edges.
      val wasShown = spec.id in prevShown
      val minY = visTop + visH * (if (wasShown) 0.22f else 0.30f)
      val maxY = visBottom - (if (wasShown) 0f else 8f)
      val marginX = if (wasShown) 60f else 20f
      if (pt.y < minY || pt.y > maxY || pt.x < padLeftPx - marginX || pt.x > mapSize.width - padRightPx + marginX) {
        return@mapNotNull null
      }
      val (first, second) = resolveDisplayLines(spec.name?.takeIf { it.hasAny }, NameOrder.ENGLISH_FIRST)
      val en = first ?: UNNAMED_STREET_BILINGUAL.substringBefore(" · ")
      val ar = if (first == null) UNNAMED_STREET_BILINGUAL.substringAfter(" · ") else second
      PreparedLabel(spec, pt.x, pt.y, en, ar, spec.id == nearestId)
    }

  val candidates =
    prepared.map { p ->
      // Sizes depend only on the names (cached by the measurer), never on the live distance.
      val nameSize = measurer.measure(p.nameLine, style = nameStyle, constraints = Constraints(maxWidth = maxNameWidthPx.roundToInt())).size
      val arSize =
        p.arLine?.let { measurer.measure(it, style = arStyle, constraints = Constraints(maxWidth = maxNameWidthPx.roundToInt())).size }
          ?: IntSize.Zero
      val icon = if (p.spec.isSlowLane) iconPx else 0f
      StreetLabelPlanner.ScreenCandidate(
        id = p.spec.id,
        anchorX = p.x,
        anchorY = p.y,
        side = p.spec.side,
        width = distSlotPx + sepPx + icon + maxOf(nameSize.width, arSize.width) + padHPx * 2f,
        height = nameSize.height + arSize.height + padVPx * 2f,
        distanceMeters = p.spec.distanceMeters,
        gapPx = if (p.spec.isSlowLane) slowGapPx else gapPx,
      )
    }
  val result = StreetLabelPlanner.place(candidates, previousShift = prevShown)
  memory.shiftById = result.placements.associate { it.id to it.shiftedPx }
  SideEffect {
    StreetLabelTelemetry.shown = result.shown
    StreetLabelTelemetry.hidden = result.hidden
    StreetLabelTelemetry.collisions = result.collisions
  }
  val byId = prepared.associateBy { it.spec.id }

  Box(modifier = modifier.fillMaxSize().testTag("street_labels_overlay")) {
    // Short leader lines from the junction point to the sign edge.
    Canvas(modifier = Modifier.fillMaxSize()) {
      for (pl in result.placements) {
        val p = byId[pl.id] ?: continue
        val edgeX =
          when (p.spec.side) {
            RelativeDirection.LEFT -> pl.left + pl.width
            RelativeDirection.RIGHT -> pl.left
            RelativeDirection.AHEAD -> pl.left + pl.width / 2f
          }
        val edgeY = if (p.spec.side == RelativeDirection.AHEAD) pl.top + pl.height else pl.top + pl.height / 2f
        drawLine(
          color = Color.White.copy(alpha = 0.8f),
          start = Offset(p.x, p.y),
          end = Offset(edgeX, edgeY),
          strokeWidth = if (p.spec.isSlowLane) 1.5f else 2.5f,
        )
        drawCircle(color = Color.White, radius = 4f, center = Offset(p.x, p.y))
      }
    }
    for (pl in result.placements) {
      val p = byId[pl.id] ?: continue
      val shape = RoundedCornerShape(8.dp)
      Box(
        modifier =
          Modifier
            .offset { IntOffset(pl.left.roundToInt(), pl.top.roundToInt()) }
            .width(with(density) { pl.width.toDp() })
            .background(Color(0xD90B1220), shape)
            .then(
              if (p.isNearest) Modifier.border(2.dp, accent, shape)
              else Modifier.border(1.dp, Color.White.copy(alpha = 0.15f), shape),
            )
            .clickable { p.spec.featureIndex?.let(onSelectFeature) }
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .testTag("map_label_${pl.id}"),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = formatRoadDistance(p.spec.distanceMeters, unitSystem),
            style = distStyle.copy(color = if (p.isNearest) accent else Color.White),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier.width(with(density) { distSlotPx.toDp() }),
          )
          Box(modifier = Modifier.width(with(density) { sepPx.toDp() }))
          if (p.spec.isSlowLane) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.MergeType,
              contentDescription = slowLaneLabel,
              tint = Color.White,
              modifier = Modifier.size(14.dp),
            )
          }
          Column {
            Text(text = p.nameLine, style = nameStyle, softWrap = true, overflow = TextOverflow.Clip)
            p.arLine?.let { Text(text = it, style = arStyle, softWrap = true, overflow = TextOverflow.Clip) }
          }
        }
      }
    }
  }
}
