package com.example.data.remote

import org.json.JSONArray
import org.json.JSONObject

/** Small in-code MapLibre style for the Protomaps basemap schema (used when the hosted style is unavailable or offline). */
object ProtomapsStyle {
  private data class Palette(
    val background: String,
    val water: String,
    val park: String,
    val building: String,
    val path: String,
    val minor: String,
    val major: String,
    val highway: String,
    val text: String,
    val halo: String,
  )

  private val LIGHT = Palette("#f2efe9", "#a8d0f0", "#cfe6c4", "#e0dcd3", "#c7c0b3", "#ffffff", "#fde9a8", "#f7b267", "#33363b", "#ffffff")
  private val DARK = Palette("#1c1f26", "#12304a", "#1f3a2b", "#2a2e37", "#4a4f5a", "#3a3f4a", "#5a5230", "#7a4f1f", "#d6d9de", "#14161b")

  /** [sourceUrl] is `pmtiles://...` for an imported file, else null and [tilesTemplate] is the online tile URL. */
  fun buildJson(sourceUrl: String?, tilesTemplate: String?, isDark: Boolean, lang: String): String {
    val p = if (isDark) DARK else LIGHT
    val src = JSONObject().put("type", "vector")
    if (sourceUrl != null) src.put("url", sourceUrl)
    else src.put("tiles", JSONArray().put(tilesTemplate)).put("maxzoom", ProtomapsConfig.TILES_MAX_ZOOM)
    src.put("attribution", "Protomaps © OpenStreetMap")

    val layers = JSONArray()
    layers.put(JSONObject().put("id", "background").put("type", "background").put("paint", JSONObject().put("background-color", p.background)))
    layers.put(fill("landuse_park", "landuse", p.park, filter = JSONArray(listOf("in", JSONArray(listOf("get", "kind")), JSONArray(listOf("literal", PARK_KINDS))))))
    layers.put(fill("water", "water", p.water))
    layers.put(fill("buildings", "buildings", p.building, minzoom = 14))
    layers.put(road("roads_path", "path", p.path, 0.8, 2.0))
    layers.put(road("roads_minor", "minor_road", p.minor, 1.5, 8.0))
    layers.put(road("roads_major", "major_road", p.major, 2.0, 12.0))
    layers.put(road("roads_highway", "highway", p.highway, 2.5, 14.0))
    layers.put(roadLabels(p, lang))

    val root =
      JSONObject()
        .put("version", 8)
        .put("glyphs", ProtomapsConfig.GLYPHS_URL)
        .put("sources", JSONObject().put("protomaps", src))
        .put("layers", layers)
    return root.toString()
  }

  private val PARK_KINDS = JSONArray(listOf("park", "forest", "wood", "nature_reserve", "national_park", "grass", "garden", "golf_course", "cemetery", "recreation_ground"))

  private fun fill(id: String, sourceLayer: String, color: String, minzoom: Int = 0, filter: JSONArray? = null): JSONObject =
    JSONObject()
      .put("id", id)
      .put("type", "fill")
      .put("source", "protomaps")
      .put("source-layer", sourceLayer)
      .put("minzoom", minzoom)
      .put("paint", JSONObject().put("fill-color", color))
      .also { if (filter != null) it.put("filter", filter) }

  private fun road(id: String, kind: String, color: String, widthLow: Double, widthHigh: Double): JSONObject =
    JSONObject()
      .put("id", id)
      .put("type", "line")
      .put("source", "protomaps")
      .put("source-layer", "roads")
      .put("filter", JSONArray(listOf("==", JSONArray(listOf("get", "kind")), kind)))
      .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
      .put(
        "paint",
        JSONObject()
          .put("line-color", color)
          .put(
            "line-width",
            JSONArray(listOf("interpolate", JSONArray(listOf("exponential", 1.5)), JSONArray(listOf("zoom")), 10, widthLow / 2, 18, widthHigh)),
          ),
      )

  private fun roadLabels(p: Palette, lang: String): JSONObject =
    JSONObject()
      .put("id", "roads_labels")
      .put("type", "symbol")
      .put("source", "protomaps")
      .put("source-layer", "roads")
      .put("minzoom", 13)
      .put(
        "layout",
        JSONObject()
          .put("symbol-placement", "line")
          .put("text-font", JSONArray().put("Noto Sans Regular"))
          .put("text-size", 12)
          .put(
            "text-field",
            JSONArray(listOf("coalesce", JSONArray(listOf("get", "name:$lang")), JSONArray(listOf("get", "name:ar")), JSONArray(listOf("get", "name")))),
          ),
      )
      .put("paint", JSONObject().put("text-color", p.text).put("text-halo-color", p.halo).put("text-halo-width", 1.5))
}
