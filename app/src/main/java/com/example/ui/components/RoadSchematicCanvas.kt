package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.LocalPoint
import com.example.data.model.OffRoadState
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature
import com.example.data.model.TravelMode
import com.example.domain.StreetLabelPlanner
import com.example.ui.theme.LocalRoadColors
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RoadSemanticColors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Heading-up map-like schematic of the selected upcoming feature, drawn from its real OSM geometry
 * (user at bottom centre, road ahead up, one uniform scale), OR centered off-road stubs (R1..R3).
 */
@Composable
fun RoadSchematicCanvas(
  feature: RoadFeature?,
  travelMode: TravelMode,
  modifier: Modifier = Modifier,
  offRoadState: OffRoadState? = null,
  dividedRoadSideOffsetMeters: Double? = null,
) {
  val roadColors = LocalRoadColors.current
  val nameOrder = LocalNameOrder.current
  val unnamedText = stringResource(R.string.unnamed_branch)
  val pinColor = feature?.let { RoadColors.pinColorForIndex(it.index) } ?: RoadColors.Primary
  val density = LocalDensity.current
  val context = androidx.compose.ui.platform.LocalContext.current
  val text = remember(density, context) { SchematicTextCache(density, RoadFonts.bold(context)) }

  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(18.dp))
        .testTag("schematic_canvas"),
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val pad = 16.dp.toPx()
      // Layout pass / collapsed panel: nothing sensible fits and coerceIn ranges would invert.
      if (size.width < pad * 3f || size.height < pad * 3f) return@Canvas

      if (offRoadState != null && offRoadState.isOffRoad && offRoadState.selectedCandidate == null) {
        drawOffRoadSchematic(
          offRoadState = offRoadState,
          roadFill = roadColors.schematicRoadFill,
          roadCasing = roadColors.schematicRoadCasing,
          badgePaint = text.badgePaint,
        )
        return@Canvas
      }

      if (feature == null) {
        drawEmptyCorridorSchematic(
          roadFill = roadColors.schematicRoadFill,
          roadCasing = roadColors.schematicRoadCasing,
          isWalking = travelMode == TravelMode.WALKING,
          dividedSideSign = dividedRoadSideOffsetMeters?.let { if (it < 0.0) -1f else 1f },
        )
        return@Canvas
      }

      val displayType = feature.effectiveDisplayType()
      val isCurveFeature =
        displayType == FeatureType.SHARP_CURVE ||
          displayType == FeatureType.HAIRPIN ||
          displayType == FeatureType.WINDING_ROAD
      val schematicBranches =
        when {
          isCurveFeature -> emptyList()
          feature.isInterchangeGroup() ->
            feature.branches.filter { (it.distanceMeters - feature.distanceMeters) <= 250.0 }
          else -> feature.branches
        }.filter { it.localPoints.size >= 2 }
      val outgoingForScale =
        if (feature.isInterchangeGroup()) {
          feature.outgoingMainLocalPoints.filter { it.yMeters <= 250.0 }.ifEmpty { feature.outgoingMainLocalPoints.take(2) }
        } else {
          feature.outgoingMainLocalPoints
        }
      // Main road = incoming + outgoing as ONE line through the junction (shared (0,0) point once).
      val mainLocal =
        buildList<LocalPoint> {
          addAll(feature.incomingLocalPoints)
          outgoingForScale.forEach { if (lastOrNull() != it) add(it) }
        }

      // Frame: x centred on the user's approach, the approach start on the bottom margin, one
      // uniform px/m fitted to the visible extent (capped so long ramps run off the edge, not shrink).
      val allPts = buildList<LocalPoint> {
        addAll(mainLocal)
        if (!isCurveFeature) {
          addAll(feature.crossingLocalPoints)
          schematicBranches.forEach { addAll(it.localPoints) }
        }
      }
      val originX = mainLocal.firstOrNull()?.xMeters ?: 0.0
      val bottomY = (allPts.minOfOrNull { it.yMeters } ?: -30.0).coerceIn(-MAX_BEHIND_M, -10.0)
      val topY = (allPts.maxOfOrNull { it.yMeters } ?: 30.0).coerceIn(bottomY + 40.0, bottomY + MAX_SPAN_Y_M)
      val halfX = (allPts.maxOfOrNull { abs(it.xMeters - originX) } ?: 20.0).coerceIn(20.0, MAX_HALF_X_M)
      val availW = size.width - pad * 2f
      val availH = size.height - pad * 2f
      val pxPerMeter = min(availW / (2.0 * halfX).toFloat(), availH / (topY - bottomY).toFloat())
      val centerX = size.width * 0.5f
      val bottomPx = size.height - pad

      fun toCanvas(pt: LocalPoint): Offset =
        Offset(
          x = centerX + ((pt.xMeters - originX).toFloat() * pxPerMeter),
          y = bottomPx - ((pt.yMeters - bottomY).toFloat() * pxPerMeter),
        )

      val anchorOffset = toCanvas(LocalPoint(0.0, 0.0))
      val isFootwayStyle =
        travelMode == TravelMode.WALKING &&
          (displayType == FeatureType.FOOTPATH ||
            displayType == FeatureType.CROSSWALK ||
            displayType == FeatureType.FOOTBRIDGE)
      val roadWidth =
        if (isFootwayStyle) (size.minDimension * 0.08f).coerceIn(7.dp.toPx(), 11.dp.toPx())
        else (size.minDimension * 0.11f).coerceIn(10.dp.toPx(), 16.dp.toPx())
      val casingWidth = roadWidth + 4.dp.toPx()
      val branchWidth = roadWidth * 0.68f
      val branchCasingWidth = branchWidth + 3.dp.toPx()
      val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)

      val crossPts: List<Offset> =
        if (feature.crossingLocalPoints.size >= 2) {
          feature.crossingLocalPoints.map(::toCanvas)
        } else {
          val span = (size.minDimension * 0.36f).coerceAtLeast(26f)
          listOf(
            Offset(anchorOffset.x - span, anchorOffset.y),
            Offset(anchorOffset.x + span, anchorOffset.y),
          )
        }

      // User marker = start of the approach; with no approach geometry, straight up to the anchor.
      val mainCanvasPts =
        if (mainLocal.size >= 2) mainLocal.map(::toCanvas)
        else listOf(Offset(anchorOffset.x, bottomPx), anchorOffset)
      val userStart = mainCanvasPts.first()

      // 0) UNDERPASS_BELOW: draw crossing road BELOW (dashed) before user's solid road
      if (displayType == FeatureType.UNDERPASS_BELOW) {
        drawPolyline(crossPts, roadColors.schematicRoadCasing.copy(alpha = 0.55f), casingWidth * 0.85f, dashEffect)
        drawPolyline(crossPts, roadColors.schematicRoadFill.copy(alpha = 0.60f), roadWidth * 0.80f, dashEffect)
      }

      // 0b) Divided carriageway (when dual carriageway detected or MEDIAN_OPENING)
      val dualOffsetMeters =
        feature.dualCarriagewayOffsetMeters
          ?: dividedRoadSideOffsetMeters
          ?: if (displayType == FeatureType.MEDIAN_OPENING) -18.0 else null
      val dualShiftPx: Float? =
        if (dualOffsetMeters != null && displayType != FeatureType.FRONTAGE_ROAD) {
          val sign = if (dualOffsetMeters < 0.0) -1f else 1f
          sign * roadWidth * 1.48f
        } else {
          null
        }
      if (dualShiftPx != null) {
        val partnerShiftPts = mainCanvasPts.map { Offset((it.x + dualShiftPx).coerceIn(6f, size.width - 6f), it.y) }
        drawPolyline(partnerShiftPts, roadColors.schematicRoadCasing, casingWidth * 0.86f)
        drawPolyline(partnerShiftPts, roadColors.schematicRoadFill, roadWidth * 0.82f)
        drawPolyline(partnerShiftPts, Color.White.copy(alpha = 0.78f), 1.8.dp.toPx(), dashEffect)
        // Median divider line between the carriageways
        val medianPts = partnerShiftPts.map { Offset(it.x - dualShiftPx * 0.5f, it.y) }
        drawPolyline(medianPts, roadColors.schematicRoadCasing.copy(alpha = 0.85f), 2.2.dp.toPx(), dashEffect)
      }

      // 1) Roads like the map: every casing first, then fills, so joins read as one network.
      val branchCanvasPts = schematicBranches.map { b -> b to b.localPoints.map(::toCanvas) }
      branchCanvasPts.forEach { (_, pts) -> drawPolyline(pts, roadColors.schematicRoadCasing, branchCasingWidth) }
      drawPolyline(mainCanvasPts, roadColors.schematicRoadCasing, casingWidth)
      branchCanvasPts.forEach { (b, pts) ->
        val fill =
          when (b.status) {
            BranchStatus.OPEN -> roadColors.schematicRoadFill
            BranchStatus.UNVERIFIED -> lerp(roadColors.schematicRoadFill, roadColors.unverifiedText, 0.55f)
            BranchStatus.BLOCKED -> lerp(roadColors.schematicRoadFill, roadColors.blockedText, 0.6f)
          }
        drawPolyline(pts, fill, branchWidth)
      }
      drawPolyline(mainCanvasPts, roadColors.schematicRoadFill, roadWidth)
      drawPolyline(mainCanvasPts, Color.White.copy(alpha = 0.85f), 2.dp.toPx(), dashEffect)

      // 3) Per-FeatureType schematic templates
      when (displayType) {
        FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT -> {
          val r = if (displayType == FeatureType.MINI_ROUNDABOUT) roadWidth * 0.95f else roadWidth * 1.32f
          if (feature.branches.isEmpty()) {
            val stubLen = r * 1.65f
            listOf(
              Offset(anchorOffset.x - stubLen, anchorOffset.y),
              Offset(anchorOffset.x + stubLen, anchorOffset.y),
              Offset(anchorOffset.x, anchorOffset.y - stubLen),
            ).forEach { tip ->
              drawLine(roadColors.schematicRoadCasing, anchorOffset, tip, strokeWidth = casingWidth * 0.72f, cap = StrokeCap.Round)
              drawLine(roadColors.schematicRoadFill, anchorOffset, tip, strokeWidth = roadWidth * 0.72f, cap = StrokeCap.Round)
            }
          }
          drawCircle(
            color = roadColors.schematicRoadCasing,
            radius = r,
            center = anchorOffset,
            style = Stroke(width = casingWidth * 0.72f),
          )
          drawCircle(
            color = roadColors.schematicRoadFill,
            radius = r,
            center = anchorOffset,
            style = Stroke(width = roadWidth * 0.72f),
          )
          drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = r * 0.34f,
            center = anchorOffset,
          )
        }

        FeatureType.OVERPASS_ABOVE -> {
          // Cross road drawn OVER user's road with a bridge deck
          drawPolyline(crossPts, roadColors.schematicRoadCasing, casingWidth)
          drawPolyline(crossPts, roadColors.schematicRoadFill, roadWidth)
          drawPolyline(crossPts, RoadSemanticColors.Neutral, 2.5.dp.toPx(), dashEffect)
          val deckHalf = roadWidth * 0.82f
          drawLine(
            color = RoadSemanticColors.Neutral,
            start = Offset(anchorOffset.x - deckHalf * 1.15f, anchorOffset.y - roadWidth * 0.58f),
            end = Offset(anchorOffset.x + deckHalf * 1.15f, anchorOffset.y - roadWidth * 0.58f),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round,
          )
          drawLine(
            color = RoadSemanticColors.Neutral,
            start = Offset(anchorOffset.x - deckHalf * 1.15f, anchorOffset.y + roadWidth * 0.58f),
            end = Offset(anchorOffset.x + deckHalf * 1.15f, anchorOffset.y + roadWidth * 0.58f),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round,
          )
        }

        FeatureType.STAGGERED_JUNCTION -> {
          val offsetY = roadWidth * 1.05f
          val stubLen = roadWidth * 1.75f
          if (feature.branches.size < 2) {
            val leftStart = Offset(anchorOffset.x, anchorOffset.y + offsetY * 0.5f)
            val leftEnd = Offset((anchorOffset.x - stubLen).coerceAtLeast(8.dp.toPx()), leftStart.y)
            val rightStart = Offset(anchorOffset.x, anchorOffset.y - offsetY * 0.6f)
            val rightEnd = Offset((anchorOffset.x + stubLen).coerceAtMost(size.width - 8.dp.toPx()), rightStart.y)
            drawLine(roadColors.schematicRoadCasing, leftStart, leftEnd, strokeWidth = casingWidth * 0.82f, cap = StrokeCap.Round)
            drawLine(roadColors.schematicRoadFill, leftStart, leftEnd, strokeWidth = roadWidth * 0.82f, cap = StrokeCap.Round)
            drawLine(roadColors.schematicRoadCasing, rightStart, rightEnd, strokeWidth = casingWidth * 0.82f, cap = StrokeCap.Round)
            drawLine(roadColors.schematicRoadFill, rightStart, rightEnd, strokeWidth = roadWidth * 0.82f, cap = StrokeCap.Round)
          }
          // Subtle stagger zone bracket indicator
          drawLine(
            color = pinColor.copy(alpha = 0.85f),
            start = Offset(anchorOffset.x, anchorOffset.y - offsetY * 0.7f),
            end = Offset(anchorOffset.x, anchorOffset.y + offsetY * 0.7f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round,
          )
        }

        FeatureType.MEDIAN_OPENING -> {
          val shift = dualShiftPx ?: (-roadWidth * 1.48f)
          val crossStart = Offset(anchorOffset.x, anchorOffset.y)
          val crossEnd = Offset((anchorOffset.x + shift).coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()), anchorOffset.y)
          drawLine(roadColors.schematicRoadCasing, crossStart, crossEnd, strokeWidth = casingWidth * 0.86f, cap = StrokeCap.Round)
          drawLine(roadColors.schematicRoadFill, crossStart, crossEnd, strokeWidth = roadWidth * 0.82f, cap = StrokeCap.Round)
          drawLine(pinColor, crossStart, crossEnd, strokeWidth = 2.8.dp.toPx(), cap = StrokeCap.Round)
        }

        FeatureType.FRONTAGE_ROAD -> {
          val sideSign = if (feature.frontageSide == RelativeDirection.LEFT) -1f else 1f
          val shift = sideSign * roadWidth * 1.38f
          val frontageX = (anchorOffset.x + shift).coerceIn(10.dp.toPx(), size.width - 10.dp.toPx())
          val fTop = Offset(frontageX, 10.dp.toPx())
          val fBot = Offset(frontageX, size.height - 10.dp.toPx())
          drawLine(roadColors.schematicRoadCasing, fBot, fTop, strokeWidth = casingWidth * 0.72f, cap = StrokeCap.Round)
          drawLine(roadColors.schematicRoadFill, fBot, fTop, strokeWidth = roadWidth * 0.68f, cap = StrokeCap.Round)
          // Connector between main road & parallel frontage road
          val connStart = anchorOffset
          val connEnd = Offset(frontageX, anchorOffset.y)
          drawLine(roadColors.schematicRoadCasing, connStart, connEnd, strokeWidth = casingWidth * 0.68f, cap = StrokeCap.Round)
          drawLine(roadColors.schematicRoadFill, connStart, connEnd, strokeWidth = roadWidth * 0.64f, cap = StrokeCap.Round)
          drawLine(
            color = Color(0xFF94A3B8),
            start = Offset((anchorOffset.x + frontageX) * 0.5f, 12.dp.toPx()),
            end = Offset((anchorOffset.x + frontageX) * 0.5f, size.height - 12.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
            pathEffect = dashEffect,
          )
        }

        FeatureType.CLOVERLEAF -> {
          // Crossing highway + 4 quadrant loop ramps
          drawPolyline(crossPts, roadColors.schematicRoadCasing, casingWidth * 0.90f)
          drawPolyline(crossPts, roadColors.schematicRoadFill, roadWidth * 0.86f)
          drawPolyline(crossPts, Color.White.copy(alpha = 0.8f), 1.8.dp.toPx(), dashEffect)
          val loopR = (size.minDimension * 0.135f).coerceIn(10.dp.toPx(), 20.dp.toPx())
          val offsetDist = loopR * 1.25f
          listOf(
            Offset(anchorOffset.x - offsetDist, anchorOffset.y - offsetDist),
            Offset(anchorOffset.x + offsetDist, anchorOffset.y - offsetDist),
            Offset(anchorOffset.x - offsetDist, anchorOffset.y + offsetDist),
            Offset(anchorOffset.x + offsetDist, anchorOffset.y + offsetDist),
          ).forEach { c ->
            val clamped = Offset(c.x.coerceIn(loopR + 4f, size.width - loopR - 4f), c.y.coerceIn(loopR + 4f, size.height - loopR - 4f))
            drawCircle(roadColors.schematicRoadCasing, radius = loopR, center = clamped, style = Stroke(width = roadWidth * 0.52f))
            drawCircle(roadColors.schematicRoadFill, radius = loopR, center = clamped, style = Stroke(width = roadWidth * 0.38f))
          }
        }

        FeatureType.DIAMOND -> {
          // Grade-separated crossing road + 4 diagonal straight diamond ramps
          drawPolyline(crossPts, roadColors.schematicRoadCasing, casingWidth * 0.90f)
          drawPolyline(crossPts, roadColors.schematicRoadFill, roadWidth * 0.86f)
          drawPolyline(crossPts, Color.White.copy(alpha = 0.8f), 1.8.dp.toPx(), dashEffect)
          val dx = (size.width * 0.28f).coerceAtLeast(roadWidth * 1.9f)
          val dy = (size.height * 0.27f).coerceAtLeast(roadWidth * 1.9f)
          val topPt = Offset(anchorOffset.x, (anchorOffset.y - dy).coerceAtLeast(8.dp.toPx()))
          val botPt = Offset(anchorOffset.x, (anchorOffset.y + dy).coerceAtMost(size.height - 8.dp.toPx()))
          val leftPt = Offset((anchorOffset.x - dx).coerceAtLeast(8.dp.toPx()), anchorOffset.y)
          val rightPt = Offset((anchorOffset.x + dx).coerceAtMost(size.width - 8.dp.toPx()), anchorOffset.y)
          listOf(topPt to leftPt, topPt to rightPt, botPt to leftPt, botPt to rightPt).forEach { (s, e) ->
            drawLine(roadColors.schematicRoadCasing, s, e, strokeWidth = roadWidth * 0.52f, cap = StrokeCap.Round)
            drawLine(roadColors.schematicRoadFill, s, e, strokeWidth = roadWidth * 0.38f, cap = StrokeCap.Round)
          }
        }

        FeatureType.TRUMPET -> {
          // T-interchange crossing road ending on left + 1 loop ramp + sweeping outer ramp
          val rightEnd = Offset((anchorOffset.x + size.width * 0.34f).coerceAtMost(size.width - 8.dp.toPx()), anchorOffset.y)
          drawLine(roadColors.schematicRoadCasing, anchorOffset, rightEnd, strokeWidth = casingWidth * 0.90f, cap = StrokeCap.Round)
          drawLine(roadColors.schematicRoadFill, anchorOffset, rightEnd, strokeWidth = roadWidth * 0.86f, cap = StrokeCap.Round)
          drawLine(Color.White.copy(alpha = 0.8f), anchorOffset, rightEnd, strokeWidth = 1.8.dp.toPx(), pathEffect = dashEffect)
          val loopR = (size.minDimension * 0.14f).coerceIn(10.dp.toPx(), 20.dp.toPx())
          val loopCenter = Offset(
            (anchorOffset.x + loopR * 1.2f).coerceAtMost(size.width - loopR - 6f),
            (anchorOffset.y - loopR * 1.2f).coerceAtLeast(loopR + 6f),
          )
          drawCircle(roadColors.schematicRoadCasing, radius = loopR, center = loopCenter, style = Stroke(width = roadWidth * 0.50f))
          drawCircle(roadColors.schematicRoadFill, radius = loopR, center = loopCenter, style = Stroke(width = roadWidth * 0.36f))
          val outerStart = Offset(anchorOffset.x, (anchorOffset.y + roadWidth * 1.9f).coerceAtMost(size.height - 8.dp.toPx()))
          drawLine(roadColors.schematicRoadCasing, outerStart, rightEnd, strokeWidth = roadWidth * 0.50f, cap = StrokeCap.Round)
          drawLine(roadColors.schematicRoadFill, outerStart, rightEnd, strokeWidth = roadWidth * 0.36f, cap = StrokeCap.Round)
        }

        FeatureType.INTERCHANGE, FeatureType.DIRECTIONAL -> {
          drawPolyline(crossPts, roadColors.schematicRoadCasing, casingWidth * 0.88f)
          drawPolyline(crossPts, roadColors.schematicRoadFill, roadWidth * 0.84f)
          drawPolyline(crossPts, Color.White.copy(alpha = 0.8f), 1.8.dp.toPx(), dashEffect)
          if (feature.branches.isEmpty()) {
            val sx = roadWidth * 1.7f
            val sy = roadWidth * 1.4f
            listOf(
              Offset(anchorOffset.x, anchorOffset.y + sy) to Offset(anchorOffset.x + sx, anchorOffset.y),
              Offset(anchorOffset.x, anchorOffset.y - sy) to Offset(anchorOffset.x - sx, anchorOffset.y),
            ).forEach { (s, e) ->
              drawLine(roadColors.schematicRoadCasing, s, e, strokeWidth = roadWidth * 0.52f, cap = StrokeCap.Round)
              drawLine(roadColors.schematicRoadFill, s, e, strokeWidth = roadWidth * 0.38f, cap = StrokeCap.Round)
            }
          }
        }

        FeatureType.CUL_DE_SAC -> {
          val r = roadWidth * 0.92f
          drawCircle(color = roadColors.schematicRoadCasing, radius = r + 2.5.dp.toPx(), center = anchorOffset)
          drawCircle(color = roadColors.schematicRoadFill, radius = r, center = anchorOffset)
          drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = r * 0.38f,
            center = anchorOffset,
            style = Stroke(width = 2.dp.toPx(), pathEffect = dashEffect),
          )
        }

        FeatureType.ROAD_WORKS -> {
          val halfW = roadWidth * 0.78f
          val halfH = roadWidth * 0.45f
          val rectTopLeft = Offset(anchorOffset.x - halfW, anchorOffset.y - halfH)
          val rectSize = androidx.compose.ui.geometry.Size(halfW * 2f, halfH * 2f)
          drawRect(color = RoadSemanticColors.NeutralFill, topLeft = rectTopLeft, size = rectSize)
          for (i in -2..2) {
            val sx = anchorOffset.x + i * (halfW * 0.42f)
            drawLine(
              color = RoadSemanticColors.Blocked,
              start = Offset((sx - halfH * 0.6f).coerceIn(rectTopLeft.x, rectTopLeft.x + rectSize.width), anchorOffset.y + halfH),
              end = Offset((sx + halfH * 0.6f).coerceIn(rectTopLeft.x, rectTopLeft.x + rectSize.width), anchorOffset.y - halfH),
              strokeWidth = 3.dp.toPx(),
            )
          }
          drawRect(
            color = RoadSemanticColors.Blocked,
            topLeft = rectTopLeft,
            size = rectSize,
            style = Stroke(width = 2.dp.toPx()),
          )
        }

        FeatureType.TOLL_PLAZA, FeatureType.CHECKPOINT, FeatureType.BARRIER -> {
          val halfSpan = roadWidth * 0.95f
          val barColor = if (displayType == FeatureType.TOLL_PLAZA) RoadSemanticColors.Neutral else RoadSemanticColors.Blocked
          drawLine(
            color = Color.White,
            start = Offset(anchorOffset.x - halfSpan, anchorOffset.y),
            end = Offset(anchorOffset.x + halfSpan, anchorOffset.y),
            strokeWidth = 6.dp.toPx(),
            cap = StrokeCap.Round,
          )
          drawLine(
            color = barColor,
            start = Offset(anchorOffset.x - halfSpan, anchorOffset.y),
            end = Offset(anchorOffset.x + halfSpan, anchorOffset.y),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)),
          )
          if (displayType == FeatureType.TOLL_PLAZA || displayType == FeatureType.CHECKPOINT) {
            drawCircle(color = barColor, radius = 4.5.dp.toPx(), center = Offset(anchorOffset.x - halfSpan, anchorOffset.y))
            drawCircle(color = barColor, radius = 4.5.dp.toPx(), center = Offset(anchorOffset.x + halfSpan, anchorOffset.y))
          }
        }

        FeatureType.ON_RAMP, FeatureType.OFF_RAMP, FeatureType.MERGE, FeatureType.ENTRY, FeatureType.SLOW_ENTRY -> {
          if (feature.branches.isEmpty()) {
            val stubEnd =
              when (displayType) {
                FeatureType.ON_RAMP -> Offset(anchorOffset.x + roadWidth * 1.6f, anchorOffset.y + roadWidth * 1.4f)
                else -> Offset(anchorOffset.x + roadWidth * 1.6f, anchorOffset.y - roadWidth * 1.4f)
              }
            drawLine(roadColors.schematicRoadCasing, anchorOffset, stubEnd, strokeWidth = casingWidth * 0.85f, cap = StrokeCap.Round)
            drawLine(roadColors.schematicRoadFill, anchorOffset, stubEnd, strokeWidth = roadWidth * 0.85f, cap = StrokeCap.Round)
          }
        }

        FeatureType.SHARP_CURVE, FeatureType.HAIRPIN, FeatureType.WINDING_ROAD -> {
          val curvePts = outgoingForScale.map(::toCanvas)
          if (curvePts.size >= 2) {
            drawPolyline(curvePts, pinColor, 4.dp.toPx())
            val pPrev = curvePts[curvePts.size - 2]
            val pTip = curvePts.last()
            val angle = atan2((pTip.y - pPrev.y).toDouble(), (pTip.x - pPrev.x).toDouble())
            val arrowLen = 9.dp.toPx()
            val wing = 0.55
            val leftPt = Offset(
              pTip.x - arrowLen * cos(angle - wing).toFloat(),
              pTip.y - arrowLen * sin(angle - wing).toFloat(),
            )
            val rightPt = Offset(
              pTip.x - arrowLen * cos(angle + wing).toFloat(),
              pTip.y - arrowLen * sin(angle + wing).toFloat(),
            )
            val arrowPath = Path().apply {
              moveTo(pTip.x, pTip.y)
              lineTo(leftPt.x, leftPt.y)
              lineTo(rightPt.x, rightPt.y)
              close()
            }
            drawPath(arrowPath, color = pinColor)
          }
          val curveLabel =
            when {
              displayType == FeatureType.WINDING_ROAD && feature.windingCurveCount != null ->
                "Winding · ${feature.windingCurveCount} curves"
              feature.curveAngleDeg != null && feature.curveRadiusMeters != null -> {
                val dirWord =
                  when (feature.curveDirection) {
                    RelativeDirection.LEFT -> "Left"
                    RelativeDirection.RIGHT -> "Right"
                    else -> "Curve"
                  }
                "$dirWord ${feature.curveAngleDeg.toInt()}° · R ${feature.curveRadiusMeters.toInt()} m"
              }
              else -> null
            }
          if (curveLabel != null) {
            val textPaint = text.badgePaint
            val tw = textPaint.measureText(curveLabel)
            val padH = 6.dp.toPx()
            val padV = 3.dp.toPx()
            val textH = textPaint.descent() - textPaint.ascent()
            val cx = size.width * 0.5f
            val top = 4.dp.toPx()
            drawRoundRect(
              color = Color(0xB90F172A),
              topLeft = Offset(cx - tw * 0.5f - padH, top),
              size = Size(tw + padH * 2f, textH + padV * 2f),
              cornerRadius = CornerRadius(7.dp.toPx()),
            )
            drawContext.canvas.nativeCanvas.drawText(curveLabel, cx, top + padV - textPaint.ascent(), textPaint)
          }
        }

        else -> Unit
      }

      if (feature.isCrosswalk || displayType == FeatureType.CROSSWALK) {
        val stripeCount = 5
        val stripeW = roadWidth * 0.14f
        val halfSpan = roadWidth * 0.55f
        for (i in 0 until stripeCount) {
          val offsetX = -halfSpan + (i * (halfSpan * 2f) / (stripeCount - 1))
          drawLine(
            color = Color.White.copy(alpha = 0.95f),
            start = Offset(anchorOffset.x + offsetX, anchorOffset.y - roadWidth * 0.42f),
            end = Offset(anchorOffset.x + offsetX, anchorOffset.y + roadWidth * 0.42f),
            strokeWidth = stripeW,
          )
        }
      }

      if (feature.isBridge || feature.isFootbridge) {
        val span = roadWidth * 0.78f
        drawLine(
          color = RoadSemanticColors.Neutral,
          start = Offset(anchorOffset.x - span, anchorOffset.y - roadWidth * 0.85f),
          end = Offset(anchorOffset.x - span, anchorOffset.y + roadWidth * 0.85f),
          strokeWidth = 3.5.dp.toPx(),
          cap = StrokeCap.Round,
        )
        drawLine(
          color = RoadSemanticColors.Neutral,
          start = Offset(anchorOffset.x + span, anchorOffset.y - roadWidth * 0.85f),
          end = Offset(anchorOffset.x + span, anchorOffset.y + roadWidth * 0.85f),
          strokeWidth = 3.5.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }

      if (feature.isTunnel) {
        drawCircle(
          color = Color(0xFF0F172A).copy(alpha = 0.6f),
          radius = roadWidth * 0.82f,
          center = anchorOffset,
          style = Stroke(width = 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
        )
      }
      // 4) Labels: one chip per distinct street, placed by the pure resolver, drawn exactly where placed.
      val chipPadH = 6.dp.toPx()
      val chipPadV = 3.dp.toPx()
      val wrapPx = min(size.width * 0.66f, 200.dp.toPx()).toInt().coerceAtLeast(1)
      val badgeR = text.badgeRadius(feature.index.toString(), this)
      fun pts(list: List<Offset>) = list.map { SchematicLabelLayout.Pt(it.x, it.y) }
      // Unnamed streets get an "Unnamed street" chip too, one per way (not merged by name).
      // The nearest upcoming street (first on ties) gets the Nearest blue; the others stay Neutral.
      val nearestId = branchCanvasPts.minByOrNull { it.first.distanceMeters }?.first?.badgeId
      val specs =
        branchCanvasPts.map { (b, cpts) ->
          val name = StreetLabelPlanner.mapLabelName(b.name, nameOrder)
          val shown = name ?: unnamedText
          val layout = text.chipLayout(shown, wrapPx)
          var lineW = 0f
          for (i in 0 until layout.lineCount) lineW = max(lineW, layout.getLineWidth(i))
          val key = if (name != null) "n:" + name.trim().lowercase() else "w:${b.wayId}"
          ChipSpec(
            SchematicLabelLayout.Request(b.badgeId, key, lineW + chipPadH * 2f, layout.height + chipPadV * 2f, pts(cpts)),
            shown,
            layout,
            lineW,
            b.status,
            b.badgeId == nearestId,
          )
        }.ifEmpty {
          // Plain feature (bridge, barrier, ...): its ladder number, kept off the main road.
          listOf(
            ChipSpec(
              SchematicLabelLayout.Request("#", "#", badgeR * 2f, badgeR * 2f, pts(listOf(anchorOffset))),
              feature.index.toString(),
              null,
              0f,
              null,
              false,
            ),
          )
        }
      val markerR = 14.dp.toPx()
      val placed =
        SchematicLabelLayout.resolve(
          requests = specs.map { it.request },
          width = size.width,
          height = size.height,
          centerline = pts(mainCanvasPts),
          centerlineClearance = casingWidth * 0.5f,
          obstacles = listOf(SchematicLabelLayout.LabelRect(userStart.x - markerR, userStart.y - markerR, userStart.x + markerR, userStart.y + markerR)),
          gap = 3.dp.toPx(),
        ).placed
      val specById = specs.associateBy { it.request.id }
      placed.forEach { (req, box) ->
        val spec = specById[req.id] ?: return@forEach
        val accent =
          when (spec.status) {
            BranchStatus.UNVERIFIED -> roadColors.unverifiedText
            BranchStatus.BLOCKED -> roadColors.blockedText
            BranchStatus.OPEN -> if (spec.nearest) RoadSemanticColors.Nearest else RoadSemanticColors.Neutral
            null -> pinColor
          }
        val layout = spec.layout
        if (layout != null) {
          drawNameChip(box, layout, spec.lineWidth, chipPadH, chipPadV, accent)
        } else {
          drawBadge(
            Offset((box.l + box.r) * 0.5f, (box.t + box.b) * 0.5f),
            spec.text,
            when (spec.status) {
              null -> pinColor
              BranchStatus.OPEN -> Color(0xFF475569)
              else -> accent
            },
            text.badgePaint,
          )
        }
      }

      // 5) Draw user marker at bottom of incoming road
      drawUserMarker(userStart)
    }
  }
}

private const val MAX_BEHIND_M = 70.0
private const val MAX_SPAN_Y_M = 160.0
private const val MAX_HALF_X_M = 80.0

private class ChipSpec(
  val request: SchematicLabelLayout.Request,
  val text: String,
  /** Null = round badge. */
  val layout: StaticLayout?,
  val lineWidth: Float,
  /** Null = feature number badge. */
  val status: BranchStatus?,
  val nearest: Boolean = false,
)

/** Paints + wrapped layouts built once per text (not per frame); recreated when density/font scale change. */
private class SchematicTextCache(density: Density, boldFace: Typeface) {
  val chipPaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.WHITE
      textSize = with(density) { 16.sp.toPx() }
      typeface = boldFace
    }
  val badgePaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.WHITE
      textAlign = Paint.Align.CENTER
      textSize = with(density) { 13.sp.toPx() }
      typeface = boldFace
    }
  private val layouts = HashMap<String, StaticLayout>()

  fun chipLayout(text: String, wrapPx: Int): StaticLayout {
    val key = "$wrapPx|$text"
    layouts[key]?.let { return it }
    if (layouts.size >= 48) layouts.clear()
    return StaticLayout.Builder.obtain(text, 0, text.length, chipPaint, wrapPx)
      .setAlignment(Layout.Alignment.ALIGN_CENTER)
      .setIncludePad(true) // Arabic ascenders/descenders clip without it
      .build()
      .also { layouts[key] = it }
  }

  fun badgeRadius(text: String, d: Density): Float =
    max(with(d) { 12.dp.toPx() }, badgePaint.measureText(text) * 0.5f + with(d) { 5.dp.toPx() })
}

/**
 * Pure label placement for the schematic (no Android types, unit-tested): dedupe by street,
 * then place each chip near its branch's far end, trying positions along the branch, either side
 * of it and shifted outward; a chip that still collides is dropped (the ladder lists it).
 */
internal object SchematicLabelLayout {
  data class Pt(val x: Float, val y: Float)

  data class LabelRect(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun intersects(o: LabelRect): Boolean = l < o.r && o.l < r && t < o.b && o.t < b

    fun inflate(d: Float): LabelRect = LabelRect(l - d, t - d, r + d, b + d)
  }

  /** [key] = dedupe identity (normalised name, or way id when unnamed); [path] from the junction outward, in px. */
  data class Request(val id: String, val key: String, val w: Float, val h: Float, val path: List<Pt>)

  data class Result(val placed: List<Pair<Request, LabelRect>>, val dropped: List<String>)

  private const val SAMPLE_STEP_PX = 4f
  private val ALONG = floatArrayOf(0.85f, 0.7f, 0.55f, 0.4f, 0.25f)

  /** Dense samples of the path's first stretch inside the canvas (the part the user sees). */
  fun visibleSamples(path: List<Pt>, width: Float, height: Float): List<Pt> {
    fun inside(p: Pt) = p.x in 0f..width && p.y in 0f..height
    val out = ArrayList<Pt>()
    for (i in 0 until path.size - 1) {
      val a = path[i]
      val b = path[i + 1]
      val n = max(1, ceil(hypot(b.x - a.x, b.y - a.y) / SAMPLE_STEP_PX).toInt())
      for (k in 0 until n) {
        val t = k.toFloat() / n
        val p = Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        if (inside(p)) out += p else if (out.isNotEmpty()) return out
      }
    }
    path.lastOrNull()?.let { if (inside(it)) out += it }
    return out
  }

  fun visibleLength(path: List<Pt>, width: Float, height: Float): Float {
    val s = visibleSamples(path, width, height)
    var len = 0f
    for (i in 1 until s.size) len += hypot(s[i].x - s[i - 1].x, s[i].y - s[i - 1].y)
    return len
  }

  /** One request per key: the side with the longer visible part (ties: smaller id). Sorted by that length desc, then id. */
  fun dedupe(requests: List<Request>, width: Float, height: Float): List<Request> {
    val lengths = requests.associateWith { visibleLength(it.path, width, height) }
    val order = compareByDescending<Request> { lengths.getValue(it) }.thenBy { it.id }
    return requests.groupBy { it.key }.values.map { g -> g.sortedWith(order).first() }.sortedWith(order)
  }

  fun resolve(
    requests: List<Request>,
    width: Float,
    height: Float,
    centerline: List<Pt>,
    centerlineClearance: Float,
    obstacles: List<LabelRect>,
    gap: Float,
  ): Result {
    val placed = ArrayList<Pair<Request, LabelRect>>()
    val dropped = ArrayList<String>()
    for (req in dedupe(requests, width, height)) {
      val box = if (req.w <= width && req.h <= height) firstFit(req, width, height, centerline, centerlineClearance, obstacles, placed, gap) else null
      if (box != null) placed += req to box else dropped += req.id
    }
    return Result(placed, dropped)
  }

  private fun firstFit(
    req: Request,
    width: Float,
    height: Float,
    centerline: List<Pt>,
    clearance: Float,
    obstacles: List<LabelRect>,
    placed: List<Pair<Request, LabelRect>>,
    gap: Float,
  ): LabelRect? {
    val s = visibleSamples(req.path, width, height).ifEmpty { req.path.take(1) }
    if (s.isEmpty()) return null
    val tried = HashSet<LabelRect>()
    for (frac in ALONG) {
      val i = ((s.size - 1) * frac).toInt()
      val a = s[max(0, i - 1)]
      val b = s[min(s.size - 1, i + 1)]
      val len = hypot(b.x - a.x, b.y - a.y)
      // Normal of the branch here; a single-point path gets left/right offsets.
      val nx = if (len > 0f) -(b.y - a.y) / len else 1f
      val ny = if (len > 0f) (b.x - a.x) / len else 0f
      // Beside the street, clear of a road as wide as the main road's casing.
      val side = (abs(nx) * req.w + abs(ny) * req.h) * 0.5f + gap + clearance
      val outward = if (s[i].x >= width * 0.5f) 1f else -1f
      val offsets =
        listOf(
          Pt(nx * side, ny * side),
          Pt(-nx * side, -ny * side),
          Pt(0f, 0f),
          Pt(outward * (req.w * 0.5f + gap + clearance), 0f),
          Pt(outward * (req.w * 0.5f + gap + clearance), -(req.h * 0.5f + gap)),
          Pt(outward * (req.w * 0.5f + gap + clearance), req.h * 0.5f + gap),
        )
      for (o in offsets) {
        val cx = (s[i].x + o.x).coerceIn(req.w * 0.5f, width - req.w * 0.5f)
        val cy = (s[i].y + o.y).coerceIn(req.h * 0.5f, height - req.h * 0.5f)
        val box = LabelRect(cx - req.w * 0.5f, cy - req.h * 0.5f, cx + req.w * 0.5f, cy + req.h * 0.5f)
        if (!tried.add(box)) continue
        val padded = box.inflate(gap * 0.5f)
        if (placed.any { it.second.intersects(padded) }) continue
        if (obstacles.any { it.intersects(box) }) continue
        if (hitsPolyline(centerline, box.inflate(clearance))) continue
        return box
      }
    }
    return null
  }

  fun hitsPolyline(line: List<Pt>, box: LabelRect): Boolean {
    if (line.size == 1) return line[0].x in box.l..box.r && line[0].y in box.t..box.b
    for (i in 0 until line.size - 1) if (segmentHitsBox(line[i], line[i + 1], box)) return true
    return false
  }

  /** Liang-Barsky: true when segment a-b touches the box. */
  fun segmentHitsBox(a: Pt, b: Pt, r: LabelRect): Boolean {
    var t0 = 0f
    var t1 = 1f
    val dx = b.x - a.x
    val dy = b.y - a.y
    val p = floatArrayOf(-dx, dx, -dy, dy)
    val q = floatArrayOf(a.x - r.l, r.r - a.x, a.y - r.t, r.b - a.y)
    for (k in 0..3) {
      if (p[k] == 0f) {
        if (q[k] < 0f) return false
      } else {
        val t = q[k] / p[k]
        if (p[k] < 0f) {
          if (t > t1) return false
          if (t > t0) t0 = t
        } else {
          if (t < t0) return false
          if (t < t1) t1 = t
        }
      }
    }
    return true
  }
}

private fun DrawScope.drawOffRoadSchematic(
  offRoadState: OffRoadState,
  roadFill: Color,
  roadCasing: Color,
  badgePaint: TextPaint,
) {
  val center = Offset(size.width * 0.5f, size.height * 0.5f)
  val candidates = offRoadState.candidates
  if (candidates.isEmpty()) {
    // Subtle off-road dashed ring + user marker centered
    drawCircle(
      color = roadCasing.copy(alpha = 0.45f),
      radius = (size.minDimension * 0.34f).coerceAtLeast(18f),
      center = center,
      style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))),
    )
    drawUserMarker(center)
    return
  }

  val maxExtent =
    candidates
      .flatMap { it.stubLocalPoints }
      .maxOfOrNull { max(abs(it.xMeters), abs(it.yMeters)) }
      ?.coerceAtLeast(25.0)
      ?: 45.0

  val pad = 16.dp.toPx()
  val halfAvail = ((size.minDimension * 0.5f) - pad).coerceAtLeast(18f)
  val pxPerMeter = halfAvail / maxExtent.toFloat()

  fun toCanvasCentered(pt: LocalPoint): Offset =
    Offset(
      x = center.x + (pt.xMeters.toFloat() * pxPerMeter),
      y = center.y - (pt.yMeters.toFloat() * pxPerMeter),
    )

  val stubWidth = (size.minDimension * 0.13f).coerceIn(9f, 16f)
  val casingWidth = stubWidth + 4.dp.toPx()

  // Draw short stub for each surrounding R1..R3 candidate (never draw a line from user to the road)
  candidates.forEachIndexed { idx, cand ->
    val pts = cand.stubLocalPoints.map(::toCanvasCentered)
    if (pts.size >= 2) {
      drawPolyline(pts, roadCasing, casingWidth)
      drawPolyline(pts, roadFill, stubWidth)
      val mid = pts[pts.size / 2]
      val clamped =
        Offset(
          x = mid.x.coerceIn(14.dp.toPx(), size.width - 14.dp.toPx()),
          y = mid.y.coerceIn(14.dp.toPx(), size.height - 14.dp.toPx()),
        )
      drawBadge(clamped, cand.badgeId, RoadColors.pinColorForIndex(idx + 1), badgePaint)
    }
  }

  drawUserMarker(center)
}

private fun DrawScope.drawEmptyCorridorSchematic(
  roadFill: Color,
  roadCasing: Color,
  isWalking: Boolean,
  dividedSideSign: Float? = null,
) {
  val width = if (isWalking) (size.minDimension * 0.13f).coerceIn(10f, 18f) else (size.minDimension * 0.18f).coerceIn(14f, 26f)
  val cx =
    if (dividedSideSign != null) size.width * 0.5f - dividedSideSign * width * 0.72f
    else size.width * 0.5f
  if (dividedSideSign != null) {
    val px = (cx + dividedSideSign * width * 1.44f).coerceIn(10.dp.toPx(), size.width - 10.dp.toPx())
    drawLine(
      color = roadCasing,
      start = Offset(px, size.height * 0.90f),
      end = Offset(px, size.height * 0.10f),
      strokeWidth = width * 0.85f + 5.dp.toPx(),
      cap = StrokeCap.Round,
    )
    drawLine(
      color = roadFill,
      start = Offset(px, size.height * 0.90f),
      end = Offset(px, size.height * 0.10f),
      strokeWidth = width * 0.85f,
      cap = StrokeCap.Round,
    )
    drawLine(
      color = Color.White.copy(alpha = 0.75f),
      start = Offset(px, size.height * 0.88f),
      end = Offset(px, size.height * 0.12f),
      strokeWidth = 1.8.dp.toPx(),
      pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
    )
    val mx = (cx + px) * 0.5f
    drawLine(
      color = RoadSemanticColors.Neutral.copy(alpha = 0.85f),
      start = Offset(mx, size.height * 0.88f),
      end = Offset(mx, size.height * 0.12f),
      strokeWidth = 2.dp.toPx(),
      pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
    )
  }
  drawLine(
    color = roadCasing,
    start = Offset(cx, size.height * 0.90f),
    end = Offset(cx, size.height * 0.10f),
    strokeWidth = width + 5.dp.toPx(),
    cap = StrokeCap.Round,
  )
  drawLine(
    color = roadFill,
    start = Offset(cx, size.height * 0.90f),
    end = Offset(cx, size.height * 0.10f),
    strokeWidth = width,
    cap = StrokeCap.Round,
  )
  drawLine(
    color = Color.White.copy(alpha = 0.85f),
    start = Offset(cx, size.height * 0.88f),
    end = Offset(cx, size.height * 0.12f),
    strokeWidth = 2.dp.toPx(),
    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
  )
  drawUserMarker(Offset(cx, size.height * 0.84f))
}

private fun DrawScope.drawPolyline(
  pts: List<Offset>,
  color: Color,
  width: Float,
  pathEffect: PathEffect? = null,
) {
  if (pts.size < 2) return
  val path = Path().apply {
    moveTo(pts[0].x, pts[0].y)
    for (i in 1 until pts.size) {
      lineTo(pts[i].x, pts[i].y)
    }
  }
  drawPath(
    path = path,
    color = color,
    style =
      Stroke(
        width = width,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
        pathEffect = pathEffect,
      ),
  )
}

/** Round "1A" badge; radius grows with the text so 13sp labels always fit. */
private fun DrawScope.drawBadge(center: Offset, text: String, bgColor: Color, paint: TextPaint) {
  val r = max(12.dp.toPx(), paint.measureText(text) * 0.5f + 5.dp.toPx())
  drawCircle(color = Color.White, radius = r + 1.5.dp.toPx(), center = center)
  drawCircle(color = bgColor, radius = r, center = center)
  val yOffset = -(paint.descent() + paint.ascent()) / 2f
  drawContext.canvas.nativeCanvas.drawText(text, center.x, center.y + yOffset, paint)
}

/** Street-name chip (16sp bold, wrapped, no ellipsis) drawn exactly in the rect the resolver placed. */
private fun DrawScope.drawNameChip(
  box: SchematicLabelLayout.LabelRect,
  layout: StaticLayout,
  lineW: Float,
  padH: Float,
  padV: Float,
  accent: Color,
) {
  val topLeft = Offset(box.l, box.t)
  val chipSize = Size(box.r - box.l, box.b - box.t)
  val corner = CornerRadius(6.dp.toPx())
  drawRoundRect(color = Color(0xE60F172A), topLeft = topLeft, size = chipSize, cornerRadius = corner)
  drawRoundRect(color = accent, topLeft = topLeft, size = chipSize, cornerRadius = corner, style = Stroke(width = 1.5.dp.toPx()))
  drawContext.canvas.nativeCanvas.apply {
    save()
    translate(box.l + padH + (lineW - layout.width) / 2f, box.t + padV)
    layout.draw(this)
    restore()
  }
}

private fun DrawScope.drawUserMarker(center: Offset) {
  drawCircle(
    color = RoadColors.Primary.copy(alpha = 0.24f),
    radius = 13.dp.toPx(),
    center = center,
  )
  drawCircle(
    color = Color.White,
    radius = 7.5.dp.toPx(),
    center = center,
  )
  val arrow =
    Path().apply {
      moveTo(center.x, center.y - 5.dp.toPx())
      lineTo(center.x + 4.dp.toPx(), center.y + 3.5.dp.toPx())
      lineTo(center.x, center.y + 1.5.dp.toPx())
      lineTo(center.x - 4.dp.toPx(), center.y + 3.5.dp.toPx())
      close()
    }
  drawPath(path = arrow, color = RoadColors.Primary)
}
