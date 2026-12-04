package com.example.domain

import com.example.config.AppConfig
import com.example.data.model.AheadAnalysisResult
import com.example.data.model.parseLanesFor
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.AnalysisHealthInfo
import com.example.data.model.BandRelationCounts
import com.example.data.model.BandRoadDiagnostic
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.DividedRoadInfo
import com.example.data.model.EmptyCorridorReason
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LandmarkAheadItem
import com.example.data.model.LocalPoint
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.PassByRelation
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TileNameLabelRecord
import com.example.data.model.TracedPathSegment
import com.example.data.model.TravelMode
import com.example.data.model.UnnamedStreetLabelAudit
import com.example.data.remote.TileRoadGraphSource
import com.example.data.repository.RoadGraphRepository
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import com.example.domain.AheadGraphAnalyzer.TracedSegment

internal object AnalyzerCurves {
  internal data class RawCurveCandidate(
    val startSampleIdx: Int,
    val endSampleIdx: Int,
    val startDist: Double,
    val endDist: Double,
    val totalAngleDeg: Double,
    val minRadiusMeters: Double,
    val direction: RelativeDirection,
    val startPt: GeoPoint,
  )

  internal fun detectPathCurves(
    matched: RoadCandidate,
    tracedSegments: List<TracedSegment>,
    maxLookahead: Double,
  ): List<RoadFeature> {
    if (tracedSegments.isEmpty()) return emptyList()
    val rawPts = ArrayList<GeoPoint>(tracedSegments.size + 1)
    rawPts += matched.snappedPoint
    for (seg in tracedSegments) {
      if (GeoMath.haversineMeters(rawPts.last(), seg.p2) > 0.3) {
        rawPts += seg.p2
      }
    }
    val curves = extractCurveFeaturesFromPoints(rawPts, source = matched.way.source, osmTags = matched.way.tags)
    return curves.filter { c ->
      if (c.distanceMeters > maxLookahead) return@filter false
      // Going around a square / roundabout is not a "sharp curve" (was "Curve 179°" on squares).
      val end = (c.curveEndDistanceMeters ?: (c.distanceMeters + 40.0)).coerceAtLeast(c.distanceMeters)
      tracedSegments.none { seg ->
        seg.cumDistAtP1 <= end && seg.cumDistAtP1 + seg.segLenMeters >= c.distanceMeters && isSquareOrRoundabout(seg.way.tags)
      }
    }
  }

  private val SQUARE_NAME_HINTS = listOf("square", "roundabout", "circle", "ميدان", "دوار", "دوران")

  internal fun isSquareOrRoundabout(tags: OsmTags): Boolean {
    if (tags.junction?.lowercase() in setOf("roundabout", "circular")) return true
    val names = listOfNotNull(tags.name, tags.nameEn, tags.nameAr).map { it.lowercase() }
    return names.any { n -> SQUARE_NAME_HINTS.any { it in n } }
  }

  internal fun detectWayCurvesForCensus(way: OsmWay): List<RoadFeature> =
    extractCurveFeaturesFromPoints(way.points, source = way.source, osmTags = way.tags)

  private fun resamplePathEveryMeters(
    points: List<GeoPoint>,
    stepMeters: Double = 5.0,
  ): Pair<List<GeoPoint>, DoubleArray> {
    if (points.size < 2) return emptyList<GeoPoint>() to DoubleArray(0)
    val resampled = ArrayList<GeoPoint>()
    val dists = ArrayList<Double>()
    resampled += points.first()
    dists += 0.0

    var nextSampleDist = stepMeters
    var accum = 0.0
    for (i in 0 until points.lastIndex) {
      val a = points[i]
      val b = points[i + 1]
      val segLen = GeoMath.haversineMeters(a, b)
      if (segLen < 0.05) continue
      while (accum + segLen >= nextSampleDist) {
        val t = ((nextSampleDist - accum) / segLen).coerceIn(0.0, 1.0)
        resampled += GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
        dists += nextSampleDist
        nextSampleDist += stepMeters
      }
      accum += segLen
    }
    if (accum - dists.last() >= 1.5) {
      resampled += points.last()
      dists += accum
    }
    return resampled to dists.toDoubleArray()
  }

  private fun extractCurveFeaturesFromPoints(
    points: List<GeoPoint>,
    source: GraphDataSource,
    osmTags: OsmTags,
  ): List<RoadFeature> {
    val (samples, dists) = resamplePathEveryMeters(points, 5.0)
    if (samples.size < 4) return emptyList()

    val segCount = samples.size - 1
    val segBearings = DoubleArray(segCount) { i -> GeoMath.bearingDeg(samples[i], samples[i + 1]) }
    val stepTurns = DoubleArray(segCount)
    val cumHeading = DoubleArray(segCount)
    for (i in 1 until segCount) {
      val d = GeoMath.signedAngleDelta(segBearings[i - 1], segBearings[i])
      stepTurns[i] = d
      cumHeading[i] = cumHeading[i - 1] + d
    }

    // 40 m sliding window heading change centered around each vertex
    val windowHalfSteps = 4 // 4 * 5m back + 4 * 5m ahead = 40m window
    val windowDelta = DoubleArray(segCount) { i ->
      val wStart = (i - windowHalfSteps).coerceAtLeast(0)
      val wEnd = (i + windowHalfSteps).coerceAtMost(segCount - 1)
      cumHeading[wEnd] - cumHeading[wStart]
    }

    // Group continuous turning in one direction
    val rawRuns = mutableListOf<RawCurveCandidate>()
    var i = 1
    while (i < segCount) {
      val sign =
        when {
          stepTurns[i] <= -1.2 || (stepTurns[i] < -0.3 && windowDelta[i] <= -12.0) -> -1
          stepTurns[i] >= 1.2 || (stepTurns[i] > 0.3 && windowDelta[i] >= 12.0) -> 1
          else -> 0
        }
      if (sign == 0) {
        i++
        continue
      }
      val startV = i
      var endV = i
      var j = i + 1
      while (j < segCount) {
        val st = stepTurns[j]
        val matchesSign =
          (sign < 0 && (st <= -1.0 || (st <= 0.3 && windowDelta[j] <= -12.0))) ||
            (sign > 0 && (st >= 1.0 || (st >= -0.3 && windowDelta[j] >= 12.0)))
        if (!matchesSign) break
        endV = j
        j++
      }

      val preIdx = (startV - 1).coerceAtLeast(0)
      val postSampleIdx = (endV + 1).coerceAtMost(samples.lastIndex)
      val totalAngle = abs(cumHeading[endV] - cumHeading[preIdx])
      if (totalAngle >= 8.0) {
        val startD = dists[preIdx]
        val endD = dists[postSampleIdx]
        val minRad = computeCurveMinRadius(samples, preIdx, postSampleIdx, startD, endD, totalAngle)
        rawRuns +=
          RawCurveCandidate(
            startSampleIdx = preIdx,
            endSampleIdx = postSampleIdx,
            startDist = startD,
            endDist = endD,
            totalAngleDeg = totalAngle,
            minRadiusMeters = minRad,
            direction = if (sign < 0) RelativeDirection.LEFT else RelativeDirection.RIGHT,
            startPt = samples[preIdx],
          )
      }
      i = endV + 1
    }

    if (rawRuns.isEmpty()) return emptyList()

    // Merge curves of the same direction within 30 m
    val merged = mutableListOf<RawCurveCandidate>()
    for (run in rawRuns) {
      val prev = merged.lastOrNull()
      if (prev != null && prev.direction == run.direction && (run.startDist - prev.endDist) <= 30.0) {
        val preIdx = prev.startSampleIdx
        val endV = (run.endSampleIdx - 1).coerceIn(preIdx, segCount - 1)
        val totalAngle = abs(cumHeading[endV] - cumHeading[preIdx])
        val startD = dists[preIdx]
        val endD = dists[run.endSampleIdx]
        val minRad = computeCurveMinRadius(samples, preIdx, run.endSampleIdx, startD, endD, totalAngle)
        merged[merged.lastIndex] =
          RawCurveCandidate(
            startSampleIdx = preIdx,
            endSampleIdx = run.endSampleIdx,
            startDist = startD,
            endDist = endD,
            totalAngleDeg = totalAngle,
            minRadiusMeters = minRad,
            direction = prev.direction,
            startPt = samples[preIdx],
          )
      } else {
        merged += run
      }
    }

    // Filter to qualifying SHARP_CURVE (>=45° & R<=85m) and HAIRPIN (>=120°)
    val qualified =
      merged.filter { c ->
        c.totalAngleDeg >= 120.0 || (c.totalAngleDeg >= 45.0 && c.minRadiusMeters <= 85.0)
      }
    if (qualified.isEmpty()) return emptyList()

    // S-bend sequence (>= 3 alternating curves within 250 m) -> ONE WINDING_ROAD feature
    val result = mutableListOf<RoadFeature>()
    var idx = 0
    while (idx < qualified.size) {
      val run = mutableListOf(qualified[idx])
      var k = idx + 1
      while (k < qualified.size) {
        val prev = run.last()
        val next = qualified[k]
        if (next.direction != prev.direction && (next.startDist - prev.endDist) <= 250.0 &&
          (next.startDist - run.first().startDist) <= 250.0
        ) {
          run += next
          k++
        } else {
          break
        }
      }

      if (run.size >= 3) {
        val first = run.first()
        val last = run.last()
        val sharpest = run.maxBy { it.totalAngleDeg }
        val heading = segBearings[first.startSampleIdx.coerceIn(0, segCount - 1)]
        val inStart = (first.startSampleIdx - 8).coerceAtLeast(0)
        val incomingWorld = samples.subList(inStart, (first.startSampleIdx + 1).coerceAtMost(samples.size))
        val outgoingWorld = samples.subList(first.startSampleIdx, (last.endSampleIdx + 1).coerceAtMost(samples.size))
        result +=
          RoadFeature(
            index = 1,
            type = FeatureType.WINDING_ROAD,
            distanceMeters = first.startDist,
            curveEndDistanceMeters = last.endDist,
            anchor = first.startPt,
            anchorNodeId = null,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(first.startPt, heading, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(first.startPt, heading, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = emptyList(),
            osmTags = osmTags,
            curveAngleDeg = sharpest.totalAngleDeg,
            curveRadiusMeters = sharpest.minRadiusMeters,
            curveDirection = sharpest.direction,
            windingCurveCount = run.size,
            source = source,
            ruleId = "geom_winding_road",
            confidence = 0.90,
          )
        idx = k
      } else {
        val c = qualified[idx]
        val fType = if (c.totalAngleDeg >= 120.0) FeatureType.HAIRPIN else FeatureType.SHARP_CURVE
        val heading = segBearings[c.startSampleIdx.coerceIn(0, segCount - 1)]
        val inStart = (c.startSampleIdx - 8).coerceAtLeast(0)
        val incomingWorld = samples.subList(inStart, (c.startSampleIdx + 1).coerceAtMost(samples.size))
        val outgoingWorld = samples.subList(c.startSampleIdx, (c.endSampleIdx + 1).coerceAtMost(samples.size))
        result +=
          RoadFeature(
            index = 1,
            type = fType,
            distanceMeters = c.startDist,
            curveEndDistanceMeters = c.endDist,
            anchor = c.startPt,
            anchorNodeId = null,
            incomingLocalPoints = incomingWorld.map { GeoMath.projectToHeadingFrame(c.startPt, heading, it) },
            incomingWorldPoints = incomingWorld,
            outgoingMainLocalPoints = outgoingWorld.map { GeoMath.projectToHeadingFrame(c.startPt, heading, it) },
            outgoingMainWorldPoints = outgoingWorld,
            branches = emptyList(),
            osmTags = osmTags,
            curveAngleDeg = c.totalAngleDeg,
            curveRadiusMeters = c.minRadiusMeters,
            curveDirection = c.direction,
            source = source,
            ruleId = if (fType == FeatureType.HAIRPIN) "geom_hairpin_curve" else "geom_sharp_curve",
            confidence = 0.92,
          )
        idx++
      }
    }
    return result
  }

  private fun computeCurveMinRadius(
    samples: List<GeoPoint>,
    startIdx: Int,
    endIdx: Int,
    startDist: Double,
    endDist: Double,
    totalAngleDeg: Double,
  ): Double {
    val arcLen = (endDist - startDist).coerceAtLeast(5.0)
    var minRadius = arcLen / Math.toRadians(totalAngleDeg.coerceAtLeast(1.0))
    val chordStep = if (endIdx - startIdx >= 4) 2 else 1
    for (j in (startIdx + chordStep)..(endIdx - chordStep)) {
      val (ang, rad) = GeoMath.turningAngleAndRadius(samples[j - chordStep], samples[j], samples[j + chordStep])
      if (ang >= 8.0 && rad < minRadius) {
        minRadius = rad
      }
    }
    return minRadius.coerceAtLeast(3.0)
  }
}
