package com.example.data.offline.search

import com.example.data.local.SavedPinRepository
import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.remote.MvtDecoder
import com.example.data.remote.TileRoadGraphSource
import com.example.domain.GeoMath
import com.example.domain.LocalRoadSearchIndex
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Pure: turns decoded z14 tiles (transportation_name, poi, place layers) into [OfflineNameEntity] rows.
 * Streets are merged across tiles per name + road family + 0.02 degree cell.
 */
object OfflineNameIndexBuilder {
  const val KIND_STREET = "street"
  const val KIND_POI = "poi"
  const val KIND_PLACE = "place"

  /** Layers to decode from the pinned raw tiles for indexing. */
  val LAYERS: Set<String> = setOf("transportation_name", "poi", "place")

  /** Street grouping / place dedupe cell size in degrees. */
  const val CELL_DEG = 0.02

  /** Max polyline points stored per street row. */
  const val MAX_LINE_POINTS = 200

  private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\p{M}]+")
  private val SPACES_REGEX = Regex("\\s+")

  /**
   * The single text normalization for both the FTS column and FTS queries: [LocalRoadSearchIndex.normalizeSearchText],
   * then anything that is not a letter, digit or mark becomes a space (FTS4's simple tokenizer would otherwise keep
   * non-ASCII punctuation inside words).
   */
  fun ftsText(raw: String): String {
    val norm = LocalRoadSearchIndex.normalizeSearchText(raw)
    if (norm.isEmpty()) return ""
    return SPACES_REGEX.replace(NON_WORD_REGEX.replace(norm, " "), " ").trim()
  }

  fun entriesForTiles(regionId: String, tiles: List<MvtDecoder.MvtTile>): List<OfflineNameEntity> {
    val out = ArrayList<OfflineNameEntity>()
    out += streets(regionId, tiles)
    out += pois(regionId, tiles)
    out += places(regionId, tiles)
    return out
  }

  // --- Streets -------------------------------------------------------------------------------

  private class StreetAcc(val labelClass: String?) {
    val tags = LinkedHashMap<String, String>()
    val segments = ArrayList<List<GeoPoint>>()
  }

  private fun streets(regionId: String, tiles: List<MvtDecoder.MvtTile>): List<OfflineNameEntity> {
    val groups = LinkedHashMap<String, StreetAcc>()
    for (rec in TileRoadGraphSource.extractLabelsFromTiles(tiles)) {
      val first = rec.points.firstOrNull() ?: continue
      val name = BilingualName.fromOsmTags(OsmTags.fromMap(rec.tagMap))
      if (!name.hasAny) continue
      val primary = name.primaryText ?: continue
      val norm = LocalRoadSearchIndex.normalizeSearchText(primary)
      if (norm.isEmpty()) continue
      val family = TileRoadGraphSource.classFamily((rec.labelClass ?: "").removeSuffix("_link"))
      val key = "$norm|$family|${cell(first.lat)}|${cell(first.lon)}"
      val acc = groups.getOrPut(key) { StreetAcc(rec.labelClass) }
      for ((k, v) in rec.tagMap) acc.tags.putIfAbsent(k, v)
      acc.segments += rec.points
    }
    val out = ArrayList<OfflineNameEntity>(groups.size)
    for (acc in groups.values) {
      val name = BilingualName.fromOsmTags(OsmTags.fromMap(acc.tags))
      val primary = name.primaryText ?: continue
      val longest = acc.segments.maxByOrNull { lineLengthMeters(it) } ?: continue
      val mid = longest[longest.size / 2]
      val searchText = searchTextFor(acc.tags, name)
      if (searchText.isEmpty()) continue
      out +=
        OfflineNameEntity(
          regionId = regionId,
          kind = KIND_STREET,
          nameAr = name.arabic,
          nameEn = name.english,
          primaryName = primary,
          secondaryName = name.secondaryText,
          placeType = acc.labelClass ?: "road",
          lat = round6(mid.lat),
          lon = round6(mid.lon),
          linesJson = SavedPinRepository.serializeStreetLines(capLines(acc.segments, MAX_LINE_POINTS)),
          searchText = searchText,
        )
    }
    return out
  }

  // --- POIs ----------------------------------------------------------------------------------

  private fun pois(regionId: String, tiles: List<MvtDecoder.MvtTile>): List<OfflineNameEntity> {
    val seen = HashSet<String>()
    val out = ArrayList<OfflineNameEntity>()
    for (tile in tiles) {
      for (poi in TileRoadGraphSource.extractPoisFromTile(tile)) {
        val primary = poi.name.primaryText ?: continue
        val norm = LocalRoadSearchIndex.normalizeSearchText(primary)
        if (norm.isEmpty()) continue
        val dedupe = "$norm|${round4(poi.point.lat)}|${round4(poi.point.lon)}"
        if (!seen.add(dedupe)) continue
        val searchText = searchTextFor(poi.osmTags, poi.name)
        if (searchText.isEmpty()) continue
        out +=
          OfflineNameEntity(
            regionId = regionId,
            kind = KIND_POI,
            nameAr = poi.name.arabic,
            nameEn = poi.name.english,
            primaryName = primary,
            secondaryName = poi.name.secondaryText,
            placeType = poi.osmTags["subclass"]?.lowercase(Locale.US) ?: poi.osmTags["class"]?.lowercase(Locale.US) ?: "poi",
            lat = round6(poi.point.lat),
            lon = round6(poi.point.lon),
            linesJson = "[]",
            searchText = searchText,
          )
      }
    }
    return out
  }

  // --- Places (city, town, suburb, neighbourhood...) -------------------------------------------

  private fun places(regionId: String, tiles: List<MvtDecoder.MvtTile>): List<OfflineNameEntity> {
    val seen = HashSet<String>()
    val out = ArrayList<OfflineNameEntity>()
    for (tile in tiles) {
      val layer = tile.layers["place"] ?: continue
      for (feat in layer.features) {
        val pt = feat.geometries.firstOrNull()?.firstOrNull() ?: continue
        val tags = nameTags(feat.tags)
        val name = BilingualName.fromOsmTags(OsmTags.fromMap(tags))
        if (!name.hasAny) continue
        val primary = name.primaryText ?: continue
        val norm = LocalRoadSearchIndex.normalizeSearchText(primary)
        if (norm.isEmpty()) continue
        val dedupe = "$norm|${cell(pt.lat)}|${cell(pt.lon)}"
        if (!seen.add(dedupe)) continue
        val searchText = searchTextFor(tags, name)
        if (searchText.isEmpty()) continue
        out +=
          OfflineNameEntity(
            regionId = regionId,
            kind = KIND_PLACE,
            nameAr = name.arabic,
            nameEn = name.english,
            primaryName = primary,
            secondaryName = name.secondaryText,
            placeType = feat.tags["class"]?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: "place",
            lat = round6(pt.lat),
            lon = round6(GeoMath.normalizeLon(pt.lon)),
            linesJson = "[]",
            searchText = searchText,
          )
      }
    }
    return out
  }

  /** Same key filter as TileRoadGraphSource.extractLabelsFromTiles (name_ar / name_en also as name:ar / name:en). */
  private fun nameTags(raw: Map<String, String>): Map<String, String> {
    val tagMap = LinkedHashMap<String, String>()
    for ((k, v) in raw) {
      val trimmed = v.trim()
      if (trimmed.isEmpty()) continue
      if (OsmTags.isAllowedKey(k) || k == "name_en" || k == "name_ar" || k == "int_name" || k == "name:latin" || k == "name:nonlatin") {
        tagMap[k] = trimmed
        if (k == "name_en" && !tagMap.containsKey("name:en")) tagMap["name:en"] = trimmed
        if (k == "name_ar" && !tagMap.containsKey("name:ar")) tagMap["name:ar"] = trimmed
      }
    }
    return tagMap
  }

  /** Distinct FTS tokens over every name variant (name, name:*, name_*, int_name, ref) plus the display names. */
  fun searchTextFor(tags: Map<String, String>, name: BilingualName): String {
    val tokens = LinkedHashSet<String>()
    fun add(v: String?) {
      if (v.isNullOrBlank()) return
      val t = ftsText(v)
      if (t.isEmpty()) return
      for (tok in t.split(' ')) if (tok.isNotEmpty()) tokens += tok
    }
    for ((k, v) in tags) {
      if (k == "name" || k.startsWith("name:") || k.startsWith("name_") || k == "int_name" || k == "ref") add(v)
    }
    add(name.arabic)
    add(name.english)
    add(name.localPrimary)
    add(name.secondaryLocal)
    add(name.ref)
    return tokens.joinToString(" ")
  }

  // --- Helpers -------------------------------------------------------------------------------

  private fun cell(v: Double): Long = floor(v / CELL_DEG).toLong()

  private fun round4(v: Double): Double = (v * 1e4).roundToLong() / 1e4

  private fun round6(v: Double): Double = (v * 1e6).roundToLong() / 1e6

  private fun lineLengthMeters(line: List<GeoPoint>): Double {
    var sum = 0.0
    for (i in 1 until line.size) sum += GeoMath.haversineMeters(line[i - 1], line[i])
    return sum
  }

  /** Longest segments first, at most [maxPoints] points in total; a segment that does not fit is thinned. */
  internal fun capLines(segments: List<List<GeoPoint>>, maxPoints: Int): List<List<GeoPoint>> {
    val out = ArrayList<List<GeoPoint>>()
    var remaining = maxPoints
    for (seg in segments.filter { it.size >= 2 }.sortedByDescending { lineLengthMeters(it) }) {
      if (remaining < 2) break
      val kept =
        if (seg.size <= remaining) {
          seg
        } else {
          val n = remaining
          List(n) { i -> seg[((i.toLong() * (seg.size - 1)) / (n - 1)).toInt()] }
        }
      out += kept.map { GeoPoint(round6(it.lat), round6(it.lon)) }
      remaining -= kept.size
    }
    return out
  }
}
