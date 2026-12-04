package com.example.domain

import com.example.data.model.GeoPoint
import kotlin.math.cos

data class ShapeBounds(val south: Double, val west: Double, val north: Double, val east: Double) {
  val heightMeters: Double get() = (north - south) * 111_320.0
  val widthMeters: Double get() = (east - west) * 111_320.0 * cos(Math.toRadians((north + south) / 2))
}

/** Area to analyze: a circle or a polygon (pure Kotlin). Antimeridian-crossing polygons are not supported. */
sealed interface AreaShape {
  val center: GeoPoint
  fun contains(p: GeoPoint): Boolean
  /** Closed outline(s) for drawing and camera fit (holes are extra rings). */
  val rings: List<List<GeoPoint>>
  val bounds: ShapeBounds
}

private fun boundsOf(rings: List<List<GeoPoint>>): ShapeBounds {
  val pts = rings.flatten()
  if (pts.isEmpty()) return ShapeBounds(0.0, 0.0, 0.0, 0.0)
  return ShapeBounds(pts.minOf { it.lat }, pts.minOf { it.lon }, pts.maxOf { it.lat }, pts.maxOf { it.lon })
}

data class CircleArea(override val center: GeoPoint, val radiusMeters: Double) : AreaShape {
  override fun contains(p: GeoPoint): Boolean = GeoMath.haversineMeters(center, p) <= radiusMeters
  override val rings: List<List<GeoPoint>> get() = listOf((0..64).map { GeoMath.offsetPoint(center, it * 360.0 / 64, radiusMeters) })
  override val bounds: ShapeBounds get() = boundsOf(rings)
}

/** Even-odd ray casting over all rings, so MultiPolygon and holes work; planar lat/lon is exact enough at a few km. */
data class PolygonArea(override val rings: List<List<GeoPoint>>) : AreaShape {
  override val bounds: ShapeBounds = boundsOf(rings)
  override val center: GeoPoint get() = GeoPoint((bounds.south + bounds.north) / 2, (bounds.west + bounds.east) / 2)

  override fun contains(p: GeoPoint): Boolean {
    if (p.lat < bounds.south || p.lat > bounds.north || p.lon < bounds.west || p.lon > bounds.east) return false
    var inside = false
    for (r in rings) {
      if (r.size < 3) continue
      var j = r.size - 1
      for (i in r.indices) {
        val a = r[i]
        val b = r[j]
        if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
        j = i
      }
    }
    return inside
  }
}

object AreaShapes {
  /** Biggest bounding box that is analyzed: a long island fits, a whole district does not (cells stay under the fetch cap). */
  const val MAX_SIDE_M = 4_500.0
  const val MAX_AREA_M2 = 9_700_000.0

  private val AREA_TYPES =
    setOf(
      "island", "islet", "neighbourhood", "suburb", "quarter", "boundary", "administrative", "residential",
      "city_district", "district", "borough", "city_block", "village", "town", "city",
    )

  /** Wait spots may sit this far outside the area boundary. */
  const val SPOT_OUTSIDE_TOL_M = 150.0
  /** A point result with no enclosing area gets at most this circle (a 2 km circle spills into other districts). */
  const val POINT_RADIUS_M = 800

  fun pointRadius(selected: Int): Int = minOf(selected, POINT_RADIUS_M)

  /** Smallest (by bounding box) of [areas] that [fits], or null when none does. */
  fun smallestFitting(areas: List<List<List<GeoPoint>>>): List<List<GeoPoint>>? =
    areas.filter { it.isNotEmpty() && fits(boundsOf(it)) }.minByOrNull { boundsOf(it).let { b -> b.widthMeters * b.heightMeters } }

  /** 0 inside [shape], else the distance in meters to its boundary. */
  fun outsideMeters(shape: AreaShape, p: GeoPoint): Double =
    when {
      shape.contains(p) -> 0.0
      shape is CircleArea -> GeoMath.haversineMeters(shape.center, p) - shape.radiusMeters
      else -> shape.rings.minOfOrNull { r -> r.zipWithNext().minOfOrNull { (a, b) -> GeoMath.projectPointOnSegment(p, a, b).distanceMeters } ?: Double.MAX_VALUE } ?: Double.MAX_VALUE
    }

  fun fits(b: ShapeBounds): Boolean =
    b.widthMeters <= MAX_SIDE_M && b.heightMeters <= MAX_SIDE_M && b.widthMeters * b.heightMeters <= MAX_AREA_M2

  /** Nominatim result is a real area (not a hotel polygon or a bare point) when it is a way/relation polygon of an area-like type. */
  fun isAreaPlace(osmType: String, type: String, geojsonType: String): Boolean =
    osmType.lowercase() in setOf("way", "relation") &&
      geojsonType in setOf("Polygon", "MultiPolygon") &&
      type.lowercase() in AREA_TYPES
}
