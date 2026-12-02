package com.example.data.offline

import com.example.config.AppConfig
import com.example.data.model.GeoPoint
import com.example.data.remote.GeoBbox
import com.example.data.remote.TileRoadGraphSource
import com.example.data.remote.ZxyTile
import com.example.domain.GeoMath
import java.util.Locale

/** Pure radius -> bbox -> tiles math for offline areas (JVM-testable). */
object OfflineAreaMath {
  val RADIUS_CHOICES_KM = listOf(5, 10, 20)
  const val DEFAULT_RADIUS_KM = 10

  /** Hard cap: 20 km radius is about 400 tiles at 30 degrees and about 1,500 at 65 degrees; larger is refused. */
  const val MAX_GRAPH_TILES = 2500

  private const val GRAPH_BYTES_PER_TILE = 90L * 1024L // raw .pbf + decoded .bin
  private const val TOTAL_FACTOR = 2.4 // graph + map (z6..14 + glyphs/sprites)

  /** True when [p] lies in [b]; an antimeridian-crossing box has west > east. */
  fun contains(b: GeoBbox, p: GeoPoint): Boolean =
    p.lat in b.south..b.north && (if (b.west <= b.east) p.lon in b.west..b.east else p.lon >= b.west || p.lon <= b.east)

  /** True when [p] is inside any fully downloaded region. */
  fun isInsideDownloaded(regions: List<OfflineRegion>, p: GeoPoint?): Boolean =
    p != null && regions.any { it.status == OfflineRegionStatus.COMPLETE && contains(it.bbox, p) }

  /**
   * Square bbox around [center] (half side = [radiusKm]). West/east are normalized to [-180, 180],
   * so a box that crosses the antimeridian has west > east.
   */
  fun bboxAround(center: GeoPoint, radiusKm: Int): GeoBbox {
    val r = radiusKm.coerceAtLeast(1) * 1000.0
    val northLat = GeoMath.offsetPoint(center, 0.0, r).lat
    val southLat = GeoMath.offsetPoint(center, 180.0, r).lat
    val east = GeoMath.offsetPoint(center, 90.0, r).lon
    val west = GeoMath.offsetPoint(center, 270.0, r).lon
    return GeoBbox(
      south = GeoMath.clampMercatorLat(minOf(southLat, northLat)),
      west = GeoMath.normalizeLon(west),
      north = GeoMath.clampMercatorLat(maxOf(southLat, northLat)),
      east = GeoMath.normalizeLon(east),
    )
  }

  /** z14 graph tiles covering [bbox]; splits at the antimeridian. */
  fun graphTiles(bbox: GeoBbox): List<ZxyTile> =
    TileRoadGraphSource.tilesCoveringBbox(bbox, AppConfig.TILE_GRAPH_ZOOM)

  /** Boxes for MapLibre (which needs west <= east): 1 normally, 2 when the bbox crosses the antimeridian. */
  fun mapBoxes(bbox: GeoBbox): List<GeoBbox> =
    GeoMath.splitBboxAtAntimeridian(bbox.south, bbox.west, bbox.north, bbox.east)
      .map { GeoBbox(south = it.south, west = it.west, north = it.north, east = it.east) }

  /** Rough size for the confirm text only. */
  fun estimateBytes(tileCount: Int): Long = (tileCount.coerceAtLeast(0) * GRAPH_BYTES_PER_TILE * TOTAL_FACTOR).toLong()

  /** Default display name part when the user leaves the name blank (stable digits). */
  fun coordLabel(center: GeoPoint): String =
    String.format(Locale.US, "%.3f, %.3f", center.lat, center.lon)

  /** "14_x_y" -> tile, or null. */
  fun parseTileKey(key: String): ZxyTile? {
    val parts = key.split('_')
    if (parts.size != 3) return null
    val z = parts[0].toIntOrNull() ?: return null
    val x = parts[1].toIntOrNull() ?: return null
    val y = parts[2].toIntOrNull() ?: return null
    return ZxyTile(z, x, y)
  }
}
