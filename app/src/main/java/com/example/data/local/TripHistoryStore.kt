package com.example.data.local

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One road the user drove on: names only (no GPS trail) and when it started. */
data class TripHistoryEntry(
  val nameEn: String?,
  val nameAr: String?,
  val startedAtMs: Long,
)

/**
 * Trip history (opt-in): street names driven, newest first, kept on this device only.
 * Stored in a small JSON file (not the Room DB, so no schema migration) that is excluded from
 * backups (see res/xml/backup_rules.xml and data_extraction_rules.xml).
 */
class TripHistoryStore(private val file: File) {
  @Synchronized
  fun load(): List<TripHistoryEntry> {
    if (!file.exists()) return emptyList()
    return runCatching {
      val arr = JSONArray(file.readText())
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          add(
            TripHistoryEntry(
              nameEn = o.optString("en").takeIf { it.isNotBlank() },
              nameAr = o.optString("ar").takeIf { it.isNotBlank() },
              startedAtMs = o.optLong("t", 0L),
            ),
          )
        }
      }
    }.getOrElse {
      // Keep the unreadable file aside; otherwise the next append overwrites the whole history.
      runCatching { file.renameTo(File(file.parentFile, "${file.name}.corrupt")) }
      emptyList()
    }
  }

  /** Adds an entry unless it repeats the newest one. Returns the updated list. */
  @Synchronized
  fun append(entry: TripHistoryEntry): List<TripHistoryEntry> {
    val current = load()
    val last = current.firstOrNull()
    if (last != null && last.nameEn == entry.nameEn && last.nameAr == entry.nameAr) return current
    val updated = (listOf(entry) + current).take(MAX_ENTRIES)
    write(updated)
    return updated
  }

  @Synchronized
  fun clear() {
    runCatching { file.delete() }
  }

  private fun write(entries: List<TripHistoryEntry>) {
    val arr = JSONArray()
    for (e in entries) {
      arr.put(
        JSONObject().apply {
          e.nameEn?.let { put("en", it) }
          e.nameAr?.let { put("ar", it) }
          put("t", e.startedAtMs)
        },
      )
    }
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(arr.toString())
    if (!tmp.renameTo(file)) {
      file.writeText(arr.toString())
      tmp.delete()
    }
  }

  companion object {
    const val FILE_NAME = "trip_history.json"
    const val MAX_ENTRIES = 500
  }
}
