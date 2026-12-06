package com.example.data.local

import com.example.data.model.GeoPoint
import com.example.data.model.OsmWay
import com.example.domain.GeoMath
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Append-only JSONL of user-labelled junctions (training data for a future on-device vision model).
 * One record per line: {"v","t","la","lo","hd","an","cw","bw","pred","label","ways":[{"id","hw","ow","nm","p":[[la,lo]..]}]}.
 * Holds only the junction and the map around it (no trip history, no user position). Local only,
 * excluded from backups with the other app files. When the file passes [maxBytes] the oldest lines go.
 */
class JunctionLabelStore(private val file: File, private val maxBytes: Long = MAX_BYTES) {
  private var count: Int? = null

  @Synchronized
  fun append(record: JSONObject): Boolean =
    runCatching {
        file.parentFile?.mkdirs()
        file.appendText(record.toString() + "\n")
        count = count?.plus(1)
        if (file.length() > maxBytes) trim()
        true
      }
      .getOrDefault(false)

  @Synchronized
  fun count(): Int =
    count
      ?: (if (!file.exists()) 0 else runCatching { file.useLines { l -> l.count { it.isNotBlank() } } }.getOrDefault(0))
        .also { count = it }

  @Synchronized
  fun clear() {
    runCatching { file.delete() }
    count = 0
  }

  /** Drops oldest lines until the file is at most 80% of the cap (keeps trims rare). */
  private fun trim() {
    val lines = file.readLines().filter { it.isNotBlank() }
    var size = lines.sumOf { it.toByteArray().size + 1L }
    var drop = 0
    while (drop < lines.size - 1 && size > maxBytes * 8 / 10) size -= lines[drop++].toByteArray().size + 1L
    val kept = lines.drop(drop)
    file.writeText(kept.joinToString("\n", postfix = "\n"))
    count = kept.size
  }

  companion object {
    const val FILE_NAME = "junction_labels.jsonl"
    const val FORMAT_VERSION = 1
    const val MAX_BYTES = 20L * 1024 * 1024
    const val RADIUS_M = 80.0
    /** shortcut: points farther than this from the anchor are dropped (a way leaving and re-entering gets a chord); upgrade if renders look wrong. */
    private const val CLIP_M = 150.0

    private fun r6(v: Double) = Math.round(v * 1e6) / 1e6

    /** [ways] = graph ways within [RADIUS_M] of [anchor]; [label] is a user choice key or the confirmed type name. */
    fun record(
      nowMs: Long,
      anchor: GeoPoint,
      headingDeg: Double?,
      anchorNodeId: Long?,
      currentWayId: Long?,
      branchWayId: Long?,
      predicted: String,
      label: String,
      ways: List<OsmWay>,
    ): JSONObject {
      val arr = JSONArray()
      for (w in ways) {
        val pts = JSONArray()
        for (p in w.points) {
          if (GeoMath.haversineMeters(anchor, p) <= CLIP_M) pts.put(JSONArray().put(r6(p.lat)).put(r6(p.lon)))
        }
        arr.put(
          JSONObject()
            .put("id", w.id)
            .put("hw", w.tags.highway ?: JSONObject.NULL)
            .put("ow", w.tags.oneway ?: JSONObject.NULL)
            .put("nm", w.tags.name ?: JSONObject.NULL)
            .put("p", pts),
        )
      }
      return JSONObject()
        .put("v", FORMAT_VERSION)
        .put("t", nowMs)
        .put("la", r6(anchor.lat))
        .put("lo", r6(anchor.lon))
        .put("hd", headingDeg?.let { Math.round(it).toInt() } ?: JSONObject.NULL)
        .put("an", anchorNodeId ?: JSONObject.NULL)
        .put("cw", currentWayId ?: JSONObject.NULL)
        .put("bw", branchWayId ?: JSONObject.NULL)
        .put("pred", predicted)
        .put("label", label)
        .put("ways", arr)
    }
  }
}
