package com.example.data.remote

import com.example.config.AppConfig
import com.example.data.local.CorridorCacheDao
import com.example.data.local.CorridorCacheEntity
import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Light Overpass fetch of fuel stations and service/rest areas for the highway info card only.
 * 0.05 deg cells, cached in memory and in the corridor cache table (key prefix "hwpoi_"); every failure
 * degrades to "no POIs" and the cell is not retried for [RETRY_AFTER_FAIL_MS].
 */
class HighwayPoiSource(
  private val cacheDao: CorridorCacheDao,
  private val client: OkHttpClient = OverpassMapDataSource.defaultOkHttpClient(),
  private val endpoints: List<String> = AppConfig.OVERPASS_ENDPOINTS,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  private val mem = ConcurrentHashMap<String, List<PoiItem>>()
  private val retryAt = ConcurrentHashMap<String, Long>()

  /** POIs in the (at most [MAX_CELLS]) cells touched by [corridor]. Never throws. */
  suspend fun poisAlong(corridor: List<GeoPoint>): List<PoiItem> =
    withContext(Dispatchers.IO) {
      cellsOf(corridor).flatMap { runCatching { loadCell(it) }.getOrDefault(emptyList()) }
    }

  private suspend fun loadCell(cell: Pair<Int, Int>): List<PoiItem> {
    val key = "hwpoi_${cell.first}_${cell.second}"
    mem[key]?.let { return it }
    val now = clockMs()
    cacheDao.getCell(key)?.takeIf { now - it.fetchedAtMs < CACHE_TTL_MS }?.let {
      return parseHighwayPois(it.rawOverpassJson).also { p -> mem[key] = p }
    }
    if ((retryAt[key] ?: 0L) > now) return emptyList()
    val s = cell.first * CELL_DEG
    val w = cell.second * CELL_DEG
    val bbox = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", s, w, s + CELL_DEG, w + CELL_DEG)
    val query = buildQuery(bbox)
    for (url in endpoints.take(2)) {
      val raw = runCatching { post(url, query) }.getOrNull() ?: continue
      val pois = runCatching { parseHighwayPois(raw) }.getOrNull() ?: continue
      cacheDao.upsertCell(CorridorCacheEntity(key, "HWPOI", s + CELL_DEG / 2, w + CELL_DEG / 2, raw, now))
      mem[key] = pois
      return pois
    }
    retryAt[key] = now + RETRY_AFTER_FAIL_MS
    return emptyList()
  }

  private fun post(url: String, query: String): String? {
    val body = "data=${URLEncoder.encode(query, "UTF-8")}".toRequestBody("application/x-www-form-urlencoded".toMediaType())
    val req = Request.Builder().url(url).header("User-Agent", AppConfig.USER_AGENT).post(body).build()
    client.newCall(req).execute().use { r -> return if (r.isSuccessful) r.body?.string()?.takeIf { it.isNotBlank() } else null }
  }

  companion object {
    const val CELL_DEG = 0.05
    const val MAX_CELLS = 3
    private const val CACHE_TTL_MS = 14L * 24L * 60L * 60L * 1000L
    private const val RETRY_AFTER_FAIL_MS = 60_000L

    fun cellsOf(corridor: List<GeoPoint>): List<Pair<Int, Int>> =
      corridor.map { floor(it.lat / CELL_DEG).toInt() to floor(it.lon / CELL_DEG).toInt() }.distinct().take(MAX_CELLS)

    fun buildQuery(bbox: String): String =
      """[out:json][timeout:${AppConfig.OVERPASS_QUERY_TIMEOUT_SEC}]; (nwr["amenity"="fuel"]($bbox); nwr["highway"~"^(services|rest_area)$"]($bbox);); out center tags qt;"""

    /** Unnamed stations are kept on purpose: the card labels them generically (see HighwayInfoCalculator). */
    fun parseHighwayPois(json: String): List<PoiItem> {
      val arr = JSONObject(json).optJSONArray("elements") ?: return emptyList()
      val out = ArrayList<PoiItem>(arr.length())
      for (i in 0 until arr.length()) {
        val el = arr.optJSONObject(i) ?: continue
        val tagsObj = el.optJSONObject("tags") ?: continue
        val center = el.optJSONObject("center")
        val lat = if (el.has("lat")) el.optDouble("lat") else center?.optDouble("lat") ?: continue
        val lon = if (el.has("lon")) el.optDouble("lon") else center?.optDouble("lon") ?: continue
        if (lat.isNaN() || lon.isNaN()) continue
        val tags = HashMap<String, String>()
        for (k in tagsObj.keys()) tags[k] = tagsObj.optString(k)
        val fuel = tags["amenity"] == "fuel"
        val typeIdx = when (el.optString("type")) { "node" -> 0L; "way" -> 1L; else -> 2L }
        out +=
          PoiItem(
            id = -(el.optLong("id") * 4 + typeIdx) - 10_000_000_000L,
            name = BilingualName(tags["name:ar"] ?: tags["name"], tags["name:en"], null),
            category = if (fuel) PoiCategory.FUEL else PoiCategory.OTHER,
            point = GeoPoint(lat, lon),
            osmTags = tags,
            source = GraphDataSource.OVERPASS,
          )
      }
      return out
    }
  }
}
