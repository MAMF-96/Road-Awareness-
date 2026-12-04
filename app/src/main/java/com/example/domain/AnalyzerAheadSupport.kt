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
import com.example.domain.AnalyzerGeometry.waysInBox
import com.example.domain.AnalyzerTags.isRelevantForMode
import com.example.domain.AnalyzerTags.isRoadWorksWay

internal object AnalyzerAheadSupport {
  /** Fixed analysis horizon (about 3 km driving), never tied to speed. */
  fun computeLookaheadMeters(
    mode: TravelMode,
    configuredHorizonMeters: Double = AppConfig.DRIVING_DEFAULT_HORIZON_M,
  ): Double =
    if (mode == TravelMode.WALKING) AppConfig.WALKING_LOOKAHEAD_M else configuredHorizonMeters

  internal data class StartResolution(
    val candidate: RoadCandidate,
    val originalMatchedId: Long,
    val originalMatchedInGraph: Boolean,
    val resolvedFromAliasWayId: Long?,
    val fallbackNearestWayId: Long?,
    val duplicateMatchedIds: List<String>,
  )

  internal fun resolveStartCandidate(
    graph: RoadGraph,
    matched: RoadCandidate,
    mode: TravelMode,
    spatialIndex: SpatialGraphIndex? = null,
  ): StartResolution {
    val origId = matched.way.id
    val inGraphDirect = graph.ways[origId]
    var aliasId: Long? = null
    var fallbackId: Long? = null

    val resolvedWayCand: RoadCandidate =
      when {
        inGraphDirect != null -> {
          val clampedIdx = matched.segmentIndex.coerceIn(0, (inGraphDirect.points.size - 2).coerceAtLeast(0))
          matched.copy(way = inGraphDirect, segmentIndex = clampedIdx)
        }
        else -> {
          val aliasedWay = graph.wayAliases[origId]?.let { graph.ways[it] }
          if (aliasedWay != null && aliasedWay.points.size >= 2) {
            aliasId = aliasedWay.id
            projectCandidateOntoWay(matched, aliasedWay)
          } else {
            val fam = RoadGraphRepository.highwayClassFamily(matched.way.tags.highway)
            val fallbackWay =
              findNearestFallbackWay(graph, matched.snappedPoint, fam, maxDistMeters = 10.0, requireSameFamily = true, mode = mode, spatialIndex = spatialIndex)
                ?: findNearestFallbackWay(graph, matched.snappedPoint, fam, maxDistMeters = 30.0, requireSameFamily = false, mode = mode, spatialIndex = spatialIndex)
            if (fallbackWay != null && fallbackWay.points.size >= 2) {
              fallbackId = fallbackWay.id
              projectCandidateOntoWay(matched, fallbackWay)
            } else {
              matched
            }
          }
        }
      }

    val dupDescriptions = LinkedHashSet<String>()
    graph.duplicateGroupsByKeptId[resolvedWayCand.way.id]?.let { dupDescriptions.addAll(it) }
    graph.duplicateGroupsByKeptId[origId]?.let { dupDescriptions.addAll(it) }
    for ((aliasKey, keptVal) in graph.wayAliases) {
      if (keptVal == resolvedWayCand.way.id || keptVal == origId) {
        dupDescriptions += "$aliasKey(alias)"
      }
    }
    if (resolvedWayCand.way.points.size >= 2) {
      val pt = resolvedWayCand.snappedPoint
      val degLatPad = 0.0020
      val degLonPad = 0.0025
      // nearBox needs an endpoint within 0.008 deg (~891 m) or a snap within 12 m: 950 m covers both.
      for (cand in waysInBox(graph, spatialIndex, pt.lat, pt.lat, pt.lon, pt.lon, marginMeters = 950.0)) {
        if (cand.id == resolvedWayCand.way.id || cand.points.size < 2) continue
        var cMinLat = 90.0
        var cMaxLat = -90.0
        var cMinLon = 180.0
        var cMaxLon = -180.0
        for (p in cand.points) {
          if (p.lat < cMinLat) cMinLat = p.lat
          if (p.lat > cMaxLat) cMaxLat = p.lat
          if (p.lon < cMinLon) cMinLon = p.lon
          if (p.lon > cMaxLon) cMaxLon = p.lon
        }
        if (pt.lat < cMinLat - degLatPad || pt.lat > cMaxLat + degLatPad ||
          pt.lon < cMinLon - degLonPad || pt.lon > cMaxLon + degLonPad
        ) {
          continue
        }
        val p0 = cand.points.first()
        val pLast = cand.points.last()
        val nearBox =
          (abs(p0.lat - pt.lat) <= 0.008 && abs(p0.lon - pt.lon) <= 0.008) ||
            (abs(pLast.lat - pt.lat) <= 0.008 && abs(pLast.lon - pt.lon) <= 0.008) ||
            GeoMath.snapToPolyline(pt, cand.points).distanceMeters <= 12.0
        if (nearBox && RoadGraphRepository.areWaysDuplicatePhysicalRoad(resolvedWayCand.way, cand)) {
          dupDescriptions += "${cand.id}(${cand.source.name.lowercase()})"
        }
      }
    }

    return StartResolution(
      candidate = resolvedWayCand,
      originalMatchedId = origId,
      originalMatchedInGraph = inGraphDirect != null,
      resolvedFromAliasWayId = aliasId,
      fallbackNearestWayId = fallbackId,
      duplicateMatchedIds = dupDescriptions.toList(),
    )
  }

  private fun projectCandidateOntoWay(orig: RoadCandidate, targetWay: OsmWay): RoadCandidate {
    val snap = GeoMath.snapToPolyline(orig.snappedPoint, targetWay.points)
    val origPts = orig.way.points
    val origIdx = orig.segmentIndex.coerceIn(0, (origPts.size - 2).coerceAtLeast(0))
    val origBearing =
      if (origPts.size >= 2) {
        val b = GeoMath.bearingDeg(origPts[origIdx], origPts[origIdx + 1])
        if (orig.forwardAlongWay) b else (b + 180.0) % 360.0
      } else {
        0.0
      }
    val fwd = GeoMath.absAngleDiff(snap.segmentBearingDeg, origBearing) <= 90.0
    return RoadCandidate(
      way = targetWay,
      name = BilingualName.fromOsmTags(targetWay.tags).takeIf { it.hasAny } ?: orig.name,
      confidence = orig.confidence,
      lateralOffsetMeters = snap.distanceMeters,
      bearingDiffDeg = min(orig.bearingDiffDeg, GeoMath.absAngleDiff(snap.segmentBearingDeg, origBearing)),
      snappedPoint = snap.snappedPoint,
      segmentIndex = snap.segmentIndex.coerceIn(0, (targetWay.points.size - 2).coerceAtLeast(0)),
      forwardAlongWay = fwd,
    )
  }

  private fun findNearestFallbackWay(
    graph: RoadGraph,
    point: GeoPoint,
    targetFamily: String,
    maxDistMeters: Double,
    requireSameFamily: Boolean,
    mode: TravelMode,
    spatialIndex: SpatialGraphIndex? = null,
  ): OsmWay? {
    val degPad = (maxDistMeters / 111_000.0) + 0.002
    var bestWay: OsmWay? = null
    var bestDist = maxDistMeters
    for (way in waysInBox(graph, spatialIndex, point.lat, point.lat, point.lon, point.lon, marginMeters = maxDistMeters * 1.2 + 10.0)) {
      if (way.points.size < 2) continue
      if (!isRelevantForMode(way, mode) && !isRoadWorksWay(way)) continue
      if (requireSameFamily && RoadGraphRepository.highwayClassFamily(way.tags.highway) != targetFamily) continue
      var minLat = 90.0
      var maxLat = -90.0
      var minLon = 180.0
      var maxLon = -180.0
      for (p in way.points) {
        if (p.lat < minLat) minLat = p.lat
        if (p.lat > maxLat) maxLat = p.lat
        if (p.lon < minLon) minLon = p.lon
        if (p.lon > maxLon) maxLon = p.lon
      }
      if (point.lat < minLat - degPad || point.lat > maxLat + degPad ||
        point.lon < minLon - degPad || point.lon > maxLon + degPad
      ) {
        continue
      }
      val d = GeoMath.snapToPolyline(point, way.points).distanceMeters
      if (d <= bestDist) {
        bestDist = d
        bestWay = way
      }
    }
    return bestWay
  }

  internal fun buildTracedPathSegmentLogs(tracedSegments: List<TracedSegment>): List<TracedPathSegment> {
    if (tracedSegments.isEmpty()) return emptyList()
    val out = mutableListOf<TracedPathSegment>()
    var curWay = tracedSegments.first().way
    var startDist = tracedSegments.first().cumDistAtP1
    var endDist = startDist + tracedSegments.first().segLenMeters
    var reason = tracedSegments.first().forkReason
    for (i in 1 until tracedSegments.size) {
      val s = tracedSegments[i]
      if (s.way.id == curWay.id) {
        endDist = s.cumDistAtP1 + s.segLenMeters
      } else {
        out +=
          TracedPathSegment(
            wayId = curWay.id,
            name = curWay.tags.name ?: curWay.tags.nameEn ?: curWay.tags.nameAr ?: curWay.tags.ref ?: "unnamed",
            highway = curWay.tags.highway ?: "unknown",
            oneway = curWay.tags.effectiveOneway() ?: "no",
            startDistMeters = startDist,
            endDistMeters = endDist,
            forkReason = reason,
          )
        curWay = s.way
        startDist = s.cumDistAtP1
        endDist = s.cumDistAtP1 + s.segLenMeters
        reason = s.forkReason
      }
    }
    out +=
      TracedPathSegment(
        wayId = curWay.id,
        name = curWay.tags.name ?: curWay.tags.nameEn ?: curWay.tags.nameAr ?: curWay.tags.ref ?: "unnamed",
        highway = curWay.tags.highway ?: "unknown",
        oneway = curWay.tags.effectiveOneway() ?: "no",
        startDistMeters = startDist,
        endDistMeters = endDist,
        forkReason = reason,
      )
    return out
  }

  internal fun extractLandmarksAhead(
    pois: List<PoiItem>,
    tracedSegments: List<TracedSegment>,
    maxLookaheadMeters: Double,
    mode: TravelMode,
  ): List<LandmarkAheadItem> {
    val maxLateralM = if (mode == TravelMode.DRIVING) 65.0 else 32.0
    val notableCats =
      setOf(
        PoiCategory.FUEL,
        PoiCategory.HOSPITAL,
        PoiCategory.POLICE,
        PoiCategory.TRANSIT,
        PoiCategory.LANDMARK,
      )
    val candidates = mutableListOf<LandmarkAheadItem>()
    for (poi in pois) {
      if (!poi.name.hasAny) continue
      if (poi.category !in notableCats && poi.category != PoiCategory.SHOP) continue
      var bestDistAlong = Double.MAX_VALUE
      var bestLateral = Double.MAX_VALUE
      var bestBearing = 0.0
      for (seg in tracedSegments) {
        if (seg.cumDistAtP1 > maxLookaheadMeters) break
        val snap = GeoMath.projectPointOnSegment(poi.point, seg.p1, seg.p2)
        if (snap.distanceMeters <= maxLateralM && snap.distanceMeters < bestLateral) {
          val along = seg.cumDistAtP1 + seg.segLenMeters * snap.t
          if (along in 5.0..maxLookaheadMeters) {
            bestLateral = snap.distanceMeters
            bestDistAlong = along
            bestBearing = seg.bearingDeg
          }
        }
      }
      if (bestLateral <= maxLateralM) {
        val segClosest = tracedSegments.minByOrNull { abs(it.cumDistAtP1 - bestDistAlong) }
        val delta =
          if (segClosest != null) {
            val brngToPoi = GeoMath.bearingDeg(segClosest.p1, poi.point)
            GeoMath.signedAngleDelta(bestBearing, brngToPoi)
          } else {
            0.0
          }
        val side =
          when {
            delta < -12.0 -> RelativeDirection.LEFT
            delta > 12.0 -> RelativeDirection.RIGHT
            else -> RelativeDirection.AHEAD
          }
        candidates +=
          LandmarkAheadItem(
            id = poi.id,
            name = poi.name,
            category = poi.category,
            point = poi.point,
            distanceMeters = bestDistAlong,
            side = side,
          )
      }
    }
    val deduped = mutableListOf<LandmarkAheadItem>()
    for (item in candidates.sortedBy { it.distanceMeters }) {
      val dup =
        deduped.any { prev ->
          abs(prev.distanceMeters - item.distanceMeters) < 40.0 &&
            (prev.name.primaryText?.equals(item.name.primaryText, ignoreCase = true) == true)
        }
      if (!dup) deduped += item
      if (deduped.size >= 24) break
    }
    return deduped
  }
}
