package com.example.data.offline

import com.example.data.remote.GeoBbox
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline area list in a small JSON file (no Room migration), written atomically (tmp + rename).
 * Mirrors TripHistoryStore. An unknown format version or a parse error reads as an empty list.
 */
class OfflineRegionStore(private val file: File) {
  @Synchronized
  fun load(): List<OfflineRegion> {
    if (!file.exists()) return emptyList()
    return runCatching {
      val root = JSONObject(file.readText())
      if (root.optInt("v", -1) != FORMAT_VERSION) return emptyList()
      val arr = root.optJSONArray("regions") ?: return emptyList()
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val region = parse(o) ?: continue
          add(region)
        }
      }
    }.getOrDefault(emptyList())
  }

  /** Inserts or replaces by id. Returns the updated list, newest first. */
  @Synchronized
  fun upsert(region: OfflineRegion): List<OfflineRegion> {
    val updated = (load().filterNot { it.id == region.id } + region).sortedByDescending { it.createdAtMs }
    write(updated)
    return updated
  }

  /** Applies [transform] to the region with [id] if it is still stored (never re-adds a deleted one). */
  @Synchronized
  fun update(id: String, transform: (OfflineRegion) -> OfflineRegion): List<OfflineRegion> {
    val current = load()
    if (current.none { it.id == id }) return current
    val updated = current.map { if (it.id == id) transform(it) else it }
    write(updated)
    return updated
  }

  @Synchronized
  fun remove(id: String): List<OfflineRegion> {
    val current = load()
    val updated = current.filterNot { it.id == id }
    if (updated.size != current.size) write(updated)
    return updated
  }

  /** On process start: DOWNLOADING -> PAUSED (the download job died with the old process). */
  @Synchronized
  fun markInterruptedAsPaused(): List<OfflineRegion> {
    val current = load()
    if (current.none { it.status == OfflineRegionStatus.DOWNLOADING }) return current
    val updated =
      current.map {
        if (it.status == OfflineRegionStatus.DOWNLOADING) it.copy(status = OfflineRegionStatus.PAUSED) else it
      }
    write(updated)
    return updated
  }

  private fun parse(o: JSONObject): OfflineRegion? {
    val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return null
    val tilesArr = o.optJSONArray("tiles") ?: JSONArray()
    val tiles = ArrayList<String>(tilesArr.length())
    for (i in 0 until tilesArr.length()) {
      val k = tilesArr.optString(i, "")
      if (k.isNotBlank()) tiles += k
    }
    val idsArr = o.optJSONArray("mids") ?: JSONArray()
    val mapIds = ArrayList<Long>(idsArr.length())
    for (i in 0 until idsArr.length()) {
      mapIds += idsArr.optLong(i, -1L)
    }
    val status =
      OfflineRegionStatus.entries.firstOrNull { it.name == o.optString("st", "") } ?: OfflineRegionStatus.PAUSED
    return OfflineRegion(
      id = id,
      name = o.optString("name", ""),
      centerLat = o.optDouble("clat", 0.0),
      centerLon = o.optDouble("clon", 0.0),
      radiusKm = o.optInt("rkm", OfflineAreaMath.DEFAULT_RADIUS_KM),
      bbox =
        GeoBbox(
          south = o.optDouble("s", 0.0),
          west = o.optDouble("w", 0.0),
          north = o.optDouble("n", 0.0),
          east = o.optDouble("e", 0.0),
        ),
      tileKeys = tiles,
      graphTilesDone = o.optInt("gdone", 0),
      graphBytes = o.optLong("gbytes", 0L),
      mapRegionIds = mapIds.filter { it >= 0L },
      mapBytes = o.optLong("mbytes", 0L),
      mapComplete = o.optBoolean("mok", false),
      tileUrlTemplate = if (o.has("tpl")) o.optString("tpl", "").takeIf { it.isNotBlank() } else null,
      status = status,
      createdAtMs = o.optLong("t", 0L),
    )
  }

  private fun toJson(r: OfflineRegion): JSONObject =
    JSONObject().apply {
      put("id", r.id)
      put("name", r.name)
      put("clat", r.centerLat)
      put("clon", r.centerLon)
      put("rkm", r.radiusKm)
      put("s", r.bbox.south)
      put("w", r.bbox.west)
      put("n", r.bbox.north)
      put("e", r.bbox.east)
      put("tiles", JSONArray().apply { r.tileKeys.forEach { put(it) } })
      put("gdone", r.graphTilesDone)
      put("gbytes", r.graphBytes)
      put("mids", JSONArray().apply { r.mapRegionIds.forEach { put(it) } })
      put("mbytes", r.mapBytes)
      put("mok", r.mapComplete)
      r.tileUrlTemplate?.let { put("tpl", it) }
      put("st", r.status.name)
      put("t", r.createdAtMs)
    }

  private fun write(regions: List<OfflineRegion>) {
    val root =
      JSONObject().apply {
        put("v", FORMAT_VERSION)
        put("regions", JSONArray().apply { regions.forEach { put(toJson(it)) } })
      }
    val text = root.toString()
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) {
      file.writeText(text)
      tmp.delete()
    }
  }

  companion object {
    const val FILE_NAME = "offline_regions.json"
    const val FORMAT_VERSION = 1
  }
}
