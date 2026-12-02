package com.example.data.local

import com.example.data.model.GeoPoint
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One street of a trip: entered/left times and metres driven on it. */
data class TripSegment(
  val nameEn: String?,
  val nameAr: String?,
  val enteredAtMs: Long,
  val leftAtMs: Long,
  val distanceMeters: Double,
)

/** One recorded drive: streets in order plus a simplified GPS trail (on this device only). */
data class TripRecord(
  /** Start time; unique per trip. */
  val id: Long,
  val startedAtMs: Long,
  val endedAtMs: Long,
  val distanceMeters: Double,
  val segments: List<TripSegment>,
  val points: List<GeoPoint>,
) {
  val durationMs: Long
    get() = (endedAtMs - startedAtMs).coerceAtLeast(0L)
}

/**
 * Trip history (opt-in): recorded trips, newest first, kept on this device only.
 * One small JSON file (not the Room DB, so no schema migration) that is excluded from
 * backups (see res/xml/backup_rules.xml and data_extraction_rules.xml).
 *
 * Format v2: {"v":2,"trips":[{"id","s","e","m","seg":[{"en","ar","in","out","m"}],"pts":[lat,lon,lat,lon,...]}]}
 * The v1 file (trip_history.json, street names only, no trail) is deleted on first load: it had no
 * route to show on the map.
 */
class TripHistoryStore(private val file: File) {
  private var cache: List<TripRecord>? = null
  private var legacyChecked = false
  // Serialized JSON per trip (by identity): a 60 s checkpoint of the live trip must not re-encode the other trips.
  private var encoded = java.util.IdentityHashMap<TripRecord, JSONObject>()

  @Synchronized
  fun load(): List<TripRecord> {
    cache?.let { return it }
    dropLegacyOnce()
    if (!file.exists()) return emptyList<TripRecord>().also { cache = it }
    val parsed =
      runCatching { parse(JSONObject(file.readText())) }.getOrElse {
        // Keep the unreadable file aside; otherwise the next save overwrites the whole history.
        runCatching { file.renameTo(File(file.parentFile, "${file.name}.corrupt")) }
        emptyList()
      }
    cache = parsed
    return parsed
  }

  /** Inserts or replaces the trip with the same id. Returns the updated list (newest first). */
  @Synchronized
  fun upsert(trip: TripRecord): List<TripRecord> {
    val updated =
      (load().filter { it.id != trip.id } + trip)
        .sortedByDescending { it.startedAtMs }
        .take(MAX_TRIPS)
    write(updated)
    return updated
  }

  @Synchronized
  fun delete(id: Long): List<TripRecord> {
    val updated = load().filter { it.id != id }
    write(updated)
    return updated
  }

  @Synchronized
  fun clear() {
    runCatching { file.delete() }
    cache = emptyList()
  }

  private fun dropLegacyOnce() {
    if (legacyChecked) return
    legacyChecked = true
    val dir = file.parentFile ?: return
    for (name in listOf(LEGACY_FILE_NAME, "$LEGACY_FILE_NAME.tmp", "$LEGACY_FILE_NAME.corrupt")) {
      runCatching { File(dir, name).takeIf { it.exists() }?.delete() }
    }
  }

  private fun parse(root: JSONObject): List<TripRecord> {
    if (root.optInt("v", 0) != FORMAT_VERSION) return emptyList()
    val arr = root.optJSONArray("trips") ?: return emptyList()
    return buildList(arr.length()) {
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val segArr = o.optJSONArray("seg") ?: JSONArray()
        val segments =
          buildList(segArr.length()) {
            for (j in 0 until segArr.length()) {
              val s = segArr.optJSONObject(j) ?: continue
              add(
                TripSegment(
                  nameEn = s.optString("en").takeIf { it.isNotBlank() },
                  nameAr = s.optString("ar").takeIf { it.isNotBlank() },
                  enteredAtMs = s.optLong("in", 0L),
                  leftAtMs = s.optLong("out", 0L),
                  distanceMeters = s.optDouble("m", 0.0),
                ),
              )
            }
          }
        val ptArr = o.optJSONArray("pts") ?: JSONArray()
        val points =
          buildList(ptArr.length() / 2) {
            var k = 0
            while (k + 1 < ptArr.length()) {
              val lat = ptArr.optDouble(k)
              val lon = ptArr.optDouble(k + 1)
              if (lat.isFinite() && lon.isFinite()) add(GeoPoint(lat, lon))
              k += 2
            }
          }
        add(
          TripRecord(
            id = o.optLong("id", 0L),
            startedAtMs = o.optLong("s", 0L),
            endedAtMs = o.optLong("e", 0L),
            distanceMeters = o.optDouble("m", 0.0),
            segments = segments,
            points = points,
          ),
        )
      }
    }.sortedByDescending { it.startedAtMs }
  }

  private fun write(trips: List<TripRecord>) {
    val arr = JSONArray()
    val fresh = java.util.IdentityHashMap<TripRecord, JSONObject>()
    for (t in trips) {
      val o = encoded[t] ?: encode(t)
      fresh[t] = o
      arr.put(o)
    }
    encoded = fresh
    // Disk full / IO error: keep the old file and cache; never crash the caller's coroutine.
    runCatching {
      val text = JSONObject().put("v", FORMAT_VERSION).put("trips", arr).toString()
      file.parentFile?.mkdirs()
      val tmp = File(file.parentFile, "${file.name}.tmp")
      tmp.writeText(text)
      if (!tmp.renameTo(file)) {
        file.writeText(text)
        tmp.delete()
      }
      cache = trips
    }
  }

  private fun encode(t: TripRecord): JSONObject {
    val segArr = JSONArray()
    for (s in t.segments) {
      segArr.put(
        JSONObject().apply {
          s.nameEn?.let { put("en", it) }
          s.nameAr?.let { put("ar", it) }
          put("in", s.enteredAtMs)
          put("out", s.leftAtMs)
          put("m", Math.round(s.distanceMeters))
        },
      )
    }
    val ptArr = JSONArray()
    for (p in t.points) {
      // ~0.1 m precision is plenty for a drawn trail and keeps the file small.
      ptArr.put(Math.round(p.lat * 1e6) / 1e6)
      ptArr.put(Math.round(p.lon * 1e6) / 1e6)
    }
    return JSONObject().apply {
        put("id", t.id)
        put("s", t.startedAtMs)
        put("e", t.endedAtMs)
        put("m", Math.round(t.distanceMeters))
        put("seg", segArr)
        put("pts", ptArr)
      }
  }

  companion object {
    const val FILE_NAME = "trips.json"
    const val LEGACY_FILE_NAME = "trip_history.json"
    const val FORMAT_VERSION = 2
    const val MAX_TRIPS = 50
  }
}
