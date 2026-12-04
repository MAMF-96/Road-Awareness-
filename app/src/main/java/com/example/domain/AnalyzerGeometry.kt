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

internal object AnalyzerGeometry {
  /**
   * Prefilter for full-graph scans: ways that may have a segment inside the lat/lon box grown by [marginMeters],
   * in graph.ways iteration order so tie-breaks match a full scan. Callers keep all their own checks.
   * Without a usable index (or near poles / across the antimeridian) it returns every way.
   */
  internal fun waysInBox(
    graph: RoadGraph,
    spatialIndex: SpatialGraphIndex?,
    minLat: Double,
    maxLat: Double,
    minLon: Double,
    maxLon: Double,
    marginMeters: Double,
  ): Collection<OsmWay> {
    if (spatialIndex == null || spatialIndex.graph !== graph || maxLon - minLon > 1.0 || maxLat - minLat > 1.0 ||
      abs(minLat) > 80.0 || abs(maxLat) > 80.0
    ) {
      return graph.ways.values
    }
    val center = GeoPoint((minLat + maxLat) / 2.0, (minLon + maxLon) / 2.0)
    val halfLatM = (maxLat - minLat) / 2.0 * 111_320.0
    val halfLonM = (maxLon - minLon) / 2.0 * 111_320.0 * cos(Math.toRadians(center.lat))
    val ordinal = spatialIndex.wayOrdinal
    return spatialIndex.queryWaysAround(center, max(halfLatM, halfLonM) + marginMeters)
      .sortedBy { ordinal[it.id] ?: Int.MAX_VALUE }
  }

  internal fun waysInBox(graph: RoadGraph, spatialIndex: SpatialGraphIndex?, pts: List<GeoPoint>, marginMeters: Double): Collection<OsmWay> {
    if (pts.isEmpty()) return graph.ways.values
    var minLat = 90.0
    var maxLat = -90.0
    var minLon = 180.0
    var maxLon = -180.0
    for (p in pts) {
      if (p.lat < minLat) minLat = p.lat
      if (p.lat > maxLat) maxLat = p.lat
      if (p.lon < minLon) minLon = p.lon
      if (p.lon > maxLon) maxLon = p.lon
    }
    return waysInBox(graph, spatialIndex, minLat, maxLat, minLon, maxLon, marginMeters)
  }

  /** Bearing of a oneway [way] in its travel direction at node index [idx]. */
  internal fun directedBearingAtIndex(way: OsmWay, idx: Int): Double? {
    val fwd = way.tags.effectiveOneway() == "yes"
    val pts = way.points
    val (a, b) =
      if (fwd) {
        if (idx + 1 < pts.size) pts[idx] to pts[idx + 1] else if (idx > 0) pts[idx - 1] to pts[idx] else return null
      } else {
        if (idx > 0) pts[idx] to pts[idx - 1] else if (idx + 1 < pts.size) pts[idx + 1] to pts[idx] else return null
      }
    return GeoMath.bearingDeg(a, b)
  }

  internal fun isTerminalLoopUnder25m(points: List<GeoPoint>): Boolean {
    if (points.size < 5) return false
    val endPt = points.last()
    val startPt = points.first()
    // Check tail loop at end or start
    for (tail in listOf(points.takeLast(16), points.take(16))) {
      if (tail.size < 5) continue
      val tip = tail.last()
      val anchorIdx = (0 until tail.size - 3).firstOrNull { GeoMath.haversineMeters(tip, tail[it]) < 14.0 }
      if (anchorIdx != null) {
        val loopPts = tail.subList(anchorIdx, tail.size)
        val cLat = loopPts.map { it.lat }.average()
        val cLon = loopPts.map { it.lon }.average()
        val centroid = GeoPoint(cLat, cLon)
        val meanR = loopPts.map { GeoMath.haversineMeters(centroid, it) }.average()
        if (meanR in 3.0..25.0) return true
      }
    }
    if (GeoMath.haversineMeters(startPt, endPt) < 12.0 && points.size >= 5) {
      val centroid = GeoPoint(points.map { it.lat }.average(), points.map { it.lon }.average())
      val meanR = points.map { GeoMath.haversineMeters(centroid, it) }.average()
      if (meanR in 3.0..25.0) return true
    }
    return false
  }

  internal fun bboxesOverlap(pts1: List<GeoPoint>, pts2: List<GeoPoint>): Boolean {
    var minLat1 = 90.0
    var maxLat1 = -90.0
    var minLon1 = 180.0
    var maxLon1 = -180.0
    for (p in pts1) {
      if (p.lat < minLat1) minLat1 = p.lat
      if (p.lat > maxLat1) maxLat1 = p.lat
      if (p.lon < minLon1) minLon1 = p.lon
      if (p.lon > maxLon1) maxLon1 = p.lon
    }
    var minLat2 = 90.0
    var maxLat2 = -90.0
    var minLon2 = 180.0
    var maxLon2 = -180.0
    for (p in pts2) {
      if (p.lat < minLat2) minLat2 = p.lat
      if (p.lat > maxLat2) maxLat2 = p.lat
      if (p.lon < minLon2) minLon2 = p.lon
      if (p.lon > maxLon2) maxLon2 = p.lon
    }
    val pad = 0.0002
    return maxLat1 + pad >= minLat2 && minLat1 - pad <= maxLat2 &&
      maxLon1 + pad >= minLon2 && minLon1 - pad <= maxLon2
  }

  /**
   * 2D segment-segment intersection in local meters relative to [a1].
   * Returns (t along a1->a2, u along b1->b2, intersection GeoPoint) or null.
   */
  internal fun segmentIntersection(
    a1: GeoPoint,
    a2: GeoPoint,
    b1: GeoPoint,
    b2: GeoPoint,
  ): Triple<Double, Double, GeoPoint>? {
    val refLatRad = Math.toRadians((a1.lat + a2.lat) * 0.5)
    val mLat = 111_132.92
    val mLon = 111_412.84 * cos(refLatRad)

    val ax = 0.0
    val ay = 0.0
    val dx1 = (a2.lon - a1.lon) * mLon
    val dy1 = (a2.lat - a1.lat) * mLat
    val bx = (b1.lon - a1.lon) * mLon
    val by = (b1.lat - a1.lat) * mLat
    val dx2 = (b2.lon - b1.lon) * mLon
    val dy2 = (b2.lat - b1.lat) * mLat

    if (hypot(dx1, dy1) < 0.1 || hypot(dx2, dy2) < 0.1) return null

    val denom = dx1 * dy2 - dy1 * dx2
    if (abs(denom) < 1e-6) return null

    val qpx = bx - ax
    val qpy = by - ay
    val t = (qpx * dy2 - qpy * dx2) / denom
    val u = (qpx * dy1 - qpy * dx1) / denom
    if (t !in 0.0..1.0 || u !in 0.0..1.0) return null

    val interPt =
      GeoPoint(
        lat = a1.lat + (a2.lat - a1.lat) * t,
        lon = a1.lon + (a2.lon - a1.lon) * t,
      )
    return Triple(t, u, interPt)
  }

  internal fun directedWayPoints(way: OsmWay): List<GeoPoint>? {
    val ow = way.tags.effectiveOneway() ?: return null
    return when (ow) {
      "yes" -> way.points
      "-1" -> way.points.reversed()
      else -> null
    }
  }

  internal fun cumulativeArcPositions(points: List<GeoPoint>): DoubleArray {
    val arc = DoubleArray(points.size)
    for (i in 1 until points.size) {
      arc[i] = arc[i - 1] + GeoMath.haversineMeters(points[i - 1], points[i])
    }
    return arc
  }
}
