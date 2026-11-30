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
import androidx.compose.runtime.mutableStateOf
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
  val line1: String,
  val line2: String?,
  val isNearest: Boolean,
)

/**
 * Fix Pass 4 / D: street signs drawn ON the map at the real junction positions.
 * Left streets sit left of the road with a short leader line, right streets right, ahead/forks centered.
 * Dark glass pills, white haloed text, always upright (screen aligned), never ellipsis.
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
  val measurer = rememberTextMeasurer(cacheSize = 64)
  val expandedChipIds = remember { mutableStateOf(setOf<String>()) }
  val accent = MaterialTheme.colorScheme.primary
  val slowLaneLabel = stringResource(R.string.map_label_slow_lane)

  val haloStyle = TextStyle(color = Color.White, shadow = Shadow(color = Color.Black, offset = Offset(0f, 0f), blurRadius = 6f))
  val maxLabelWidthPx = with(density) { 200.dp.toPx() }
  val padHPx = with(density) { 8.dp.toPx() }
  val padVPx = with(density) { 4.dp.toPx() }
  val gapPx = with(density) { 14.dp.toPx() }
  val slowGapPx = with(density) { 26.dp.toPx() }

  // Project + measure: recomputed on every camera move tick ([cameraTick] changes) and data update.
  val nearestId = specs.firstOrNull { it.distanceMeters >= 0.0 }?.id
  val visTop = padTopPx
  val visBottom = mapSize.height - padBottomPx
  val visLeft = padLeftPx
  val visRight = mapSize.width - padRightPx
  val prepared =
    specs.mapNotNull { spec ->
      val pt = runCatching { map.projection.toScreenLocation(LatLng(spec.anchor.lat, spec.anchor.lon)) }.getOrNull() ?: return@mapNotNull null
      if (pt.x < visLeft - 40f || pt.x > visRight + 40f || pt.y < visTop || pt.y > visBottom) return@mapNotNull null
      val (first, second) = resolveDisplayLines(spec.name?.takeIf { it.hasAny }, NameOrder.ENGLISH_FIRST)
      val distText = formatRoadDistance(spec.distanceMeters.coerceAtLeast(0.0), unitSystem)
      val en = first ?: UNNAMED_STREET_BILINGUAL.substringBefore(" · ")
      val ar = if (first == null) UNNAMED_STREET_BILINGUAL.substringAfter(" · ") else second
      PreparedLabel(spec, pt.x, pt.y, "$distText · $en", ar, spec.id == nearestId)
    }

  val candidates =
    prepared.map { p ->
      val bump = if (p.isNearest) 2f else 0f
      val l1 =
        measurer.measure(
          p.line1,
          style = haloStyle.copy(fontSize = (17f + bump).sp, fontWeight = FontWeight.Bold),
          constraints = Constraints(maxWidth = maxLabelWidthPx.roundToInt()),
        ).size
      val l2 =
        p.line2?.let {
          measurer.measure(
            it,
            style = haloStyle.copy(fontSize = (15f + bump).sp, fontWeight = FontWeight.SemiBold),
            constraints = Constraints(maxWidth = maxLabelWidthPx.roundToInt()),
          ).size
        } ?: IntSize.Zero
      val chipText = formatRoadDistance(p.spec.distanceMeters.coerceAtLeast(0.0), unitSystem)
      val chip = measurer.measure(chipText, style = haloStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold)).size
      StreetLabelPlanner.ScreenCandidate(
        id = p.spec.id,
        anchorX = p.x,
        anchorY = p.y,
        side = p.spec.side,
        width = maxOf(l1.width, l2.width) + padHPx * 2f,
        height = l1.height + l2.height + padVPx * 2f,
        chipWidth = chip.width + padHPx * 2f,
        chipHeight = chip.height + padVPx * 2f,
        distanceMeters = p.spec.distanceMeters,
        gapPx = if (p.spec.isSlowLane) slowGapPx else gapPx,
      )
    }
  val result = StreetLabelPlanner.place(candidates)
  SideEffect {
    StreetLabelTelemetry.shown = result.shown
    StreetLabelTelemetry.chips = result.chips
    StreetLabelTelemetry.collisions = result.collisions
  }
  val byId = prepared.associateBy { it.spec.id }

  Box(modifier = modifier.fillMaxSize().testTag("street_labels_overlay")) {
    // Leader lines from the junction point to the label edge.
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
          color = Color.White.copy(alpha = 0.85f),
          start = Offset(p.x, p.y),
          end = Offset(edgeX, edgeY),
          strokeWidth = if (p.spec.isSlowLane) 1.5f else 3f,
        )
        drawCircle(color = Color.White, radius = 5f, center = Offset(p.x, p.y))
      }
    }
    for (pl in result.placements) {
      val p = byId[pl.id] ?: continue
      val expanded = pl.isChip && pl.id in expandedChipIds.value
      val bump = if (p.isNearest) 2f else 0f
      val shape = RoundedCornerShape(10.dp)
      Box(
        modifier =
          Modifier
            .offset { IntOffset(pl.left.roundToInt(), pl.top.roundToInt()) }
            .background(Color(0xE60B1220), shape)
            .then(if (p.isNearest) Modifier.border(2.dp, accent, shape) else Modifier.border(1.dp, Color.White.copy(alpha = 0.18f), shape))
            .clickable {
              if (pl.isChip) {
                val cur = expandedChipIds.value
                expandedChipIds.value = if (pl.id in cur) cur - pl.id else cur + pl.id
              }
              p.spec.featureIndex?.let(onSelectFeature)
            }
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("map_label_${pl.id}"),
      ) {
        if (pl.isChip && !expanded) {
          Text(
            text = formatRoadDistance(p.spec.distanceMeters.coerceAtLeast(0.0), unitSystem),
            style = haloStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
            softWrap = false,
          )
        } else {
          Column(modifier = Modifier.width(with(density) { (pl.width - padHPx * 2f).coerceAtLeast(1f).toDp() }.coerceAtLeast(40.dp)).let { if (expanded) Modifier else it }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              if (p.spec.isSlowLane) {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.MergeType,
                  contentDescription = slowLaneLabel,
                  tint = Color.White,
                  modifier = Modifier.size(14.dp),
                )
              }
              Text(
                text = p.line1,
                style = haloStyle.copy(fontSize = (17f + bump).sp, fontWeight = FontWeight.Bold),
                softWrap = true,
                overflow = TextOverflow.Clip,
              )
            }
            p.line2?.let {
              Text(
                text = it,
                style = haloStyle.copy(fontSize = (15f + bump).sp, fontWeight = FontWeight.SemiBold),
                softWrap = true,
                overflow = TextOverflow.Clip,
              )
            }
          }
        }
      }
    }
  }
}
