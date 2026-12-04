package com.example.data.local

import com.example.domain.LearnedUTurn
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Learned U-turns (see [com.example.domain.LearnedUTurns]), kept on this device only. One small
 * JSON file like [TripHistoryStore] (no Room schema migration): {"v":1,"u":[{"la","lo","b","n","t"}]}.
 * Excluded from backups together with the other app files (see res/xml/backup_rules.xml).
 */
class LearnedUTurnStore(private val file: File) {
  private var cache: List<LearnedUTurn>? = null

  @Synchronized
  fun load(): List<LearnedUTurn> {
    cache?.let { return it }
    val parsed =
      if (!file.exists()) emptyList()
      else runCatching { parse(JSONObject(file.readText())) }.getOrElse { emptyList() }
    cache = parsed
    return parsed
  }

  /** Persists [updated] (disk errors are swallowed: learning is best-effort) and returns it. */
  @Synchronized
  fun save(updated: List<LearnedUTurn>): List<LearnedUTurn> {
    cache = updated
    runCatching {
      val arr = JSONArray()
      for (u in updated) {
        arr.put(
          JSONObject()
            .put("la", Math.round(u.lat * 1e6) / 1e6)
            .put("lo", Math.round(u.lon * 1e6) / 1e6)
            .put("b", Math.round(u.approachBearingDeg).toInt())
            .put("n", u.count)
            .put("t", u.lastSeenMs),
        )
      }
      file.parentFile?.mkdirs()
      val tmp = File(file.parentFile, "${file.name}.tmp")
      val text = JSONObject().put("v", FORMAT_VERSION).put("u", arr).toString()
      tmp.writeText(text)
      if (!tmp.renameTo(file)) {
        file.writeText(text)
        tmp.delete()
      }
    }
    return updated
  }

  @Synchronized
  fun clear() {
    runCatching { file.delete() }
    cache = emptyList()
  }

  private fun parse(root: JSONObject): List<LearnedUTurn> {
    if (root.optInt("v", 0) != FORMAT_VERSION) return emptyList()
    val arr = root.optJSONArray("u") ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val lat = o.optDouble("la")
        val lon = o.optDouble("lo")
        if (!lat.isFinite() || !lon.isFinite()) continue
        add(LearnedUTurn(lat, lon, o.optDouble("b", 0.0), o.optInt("n", 1), o.optLong("t", 0L)))
      }
    }
  }

  companion object {
    const val FILE_NAME = "learned_u_turns.json"
    const val FORMAT_VERSION = 1
  }
}
