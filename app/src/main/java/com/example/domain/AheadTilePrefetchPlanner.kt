package com.example.domain

import com.example.data.model.GeoPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Fix Pass 4 / H-c: plans which vector tiles to prefetch so the traced path stays loaded
 * up to ~3 km ahead. Tiles along the traced corridor are included, then the corridor is
 * extrapolated straight along its last bearing for the remaining (required - loaded) meters.
 * Works worldwide (Web-Mercator z/x/y keys, antimeridian-safe via GeoMath).
 */
object AheadTilePrefetchPlanner {
  const val DEFAULT_ZOOM = 14
  private const val STEP_METERS = 250.0
  private const val MAX_KEYS = 6

  fun tileKey(point: GeoPoint, zoom: Int = DEFAULT_ZOOM): String {
    val n = 1 shl zoom
    val lat = point.lat.coerceIn(-85.05112878, 85.05112878)
    val lon = GeoMath.normalizeLon(point.lon)
    val x = floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    val latRad = Math.toRadians(lat)
    val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    return "${zoom}_${x}_$y"
  }

  /**
   * @param corridor traced corridor points in travel order (user first)
   * @param loadedMeters meters of corridor already traced on loaded data
   * @param requiredMeters wanted horizon (capped by caller, ~3000 m)
   */
  fun keysAhead(
    corridor: List<GeoPoint>,
    loadedMeters: Double,
    requiredMeters: Double,
    zoom: Int = DEFAULT_ZOOM,
  ): Set<String> {
    if (corridor.size < 2 || requiredMeters <= loadedMeters) return emptySet()
    val keys = LinkedHashSet<String>()
    val end = corridor.last()
    val prev = corridor[corridor.lastIndex - 1]
    val bearing = GeoMath.bearingDeg(prev, end)
    // The border tile the trace stopped in comes first, then straight extrapolation.
    keys += tileKey(end, zoom)
    var walked = 0.0
    val remaining = requiredMeters - loadedMeters
    while (walked < remaining && keys.size < MAX_KEYS) {
      walked += STEP_METERS
      keys += tileKey(GeoMath.offsetPoint(end, bearing, walked), zoom)
    }
    return keys
  }
}
