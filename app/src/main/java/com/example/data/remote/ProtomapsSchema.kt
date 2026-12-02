package com.example.data.remote

import java.util.Locale

/**
 * Maps the Protomaps basemap schema (v4, layer `roads`: kind / kind_detail / is_link / is_bridge /
 * is_tunnel / oneway / ref / name*) onto the OpenMapTiles-shaped `transportation` +
 * `transportation_name` layers that [TileRoadGraphSource] already understands.
 */
object ProtomapsSchema {
  const val ROADS_LAYER = "roads"

  private val MINOR_DETAILS = setOf("residential", "unclassified", "living_street", "road")
  private val SERVICE_DETAILS = setOf("service", "driveway", "parking_aisle", "alley", "drive-through", "emergency_access", "utility")
  private val PATH_DETAILS = setOf("path", "footway", "cycleway", "steps", "pedestrian", "bridleway")
  private val FOOT_DETAILS = setOf("sidewalk", "crossing", "corridor")
  private val MAIN_CLASSES = setOf("motorway", "trunk", "primary", "secondary", "tertiary")

  /**
   * OpenMapTiles-style tags (`class`, `subclass`, `ramp`, `oneway`, `brunnel`, `layer`) for one
   * `roads` feature, or null when it is not a drivable/walkable road (rail, ferry, pier, runway...).
   */
  fun mapRoadTags(tags: Map<String, String>): Map<String, String>? {
    val kind = tags["kind"]?.lowercase(Locale.US)
    val rawDetail = tags["kind_detail"]?.lowercase(Locale.US)
    val isLink = tags["is_link"] == "true" || rawDetail?.endsWith("_link") == true
    val detail = rawDetail?.removeSuffix("_link")
    val out = LinkedHashMap<String, String>()
    when {
      detail != null && detail in MAIN_CLASSES -> out["class"] = detail
      detail != null && detail in MINOR_DETAILS -> out["class"] = "minor"
      detail != null && detail in SERVICE_DETAILS -> out["class"] = "service"
      detail == "track" -> out["class"] = "track"
      detail != null && detail in PATH_DETAILS -> {
        out["class"] = "path"
        out["subclass"] = detail
      }
      detail != null && detail in FOOT_DETAILS -> {
        out["class"] = "path"
        out["subclass"] = "footway"
      }
      detail != null -> return null // rail, ferry, runway, pier, raceway, disused ...
      else ->
        when (kind) {
          "highway" -> out["class"] = "motorway"
          "major_road" -> out["class"] = "primary"
          "minor_road" -> out["class"] = "minor"
          "path" -> out["class"] = "path"
          else -> return null
        }
    }
    if (isLink) out["ramp"] = "1"
    when (tags["oneway"]?.lowercase(Locale.US)) {
      "yes", "true", "1" -> out["oneway"] = "1"
      "-1", "reverse" -> out["oneway"] = "-1"
    }
    if (tags["is_bridge"] == "true") out["brunnel"] = "bridge"
    if (tags["is_tunnel"] == "true") out["brunnel"] = "tunnel"
    tags["layer"]?.takeIf { it.isNotBlank() }?.let { out["layer"] = it }
    return out
  }

  /** Name/ref tags worth attaching to a road, keyed like the OpenMapTiles name layer. */
  fun mapLabelTags(tags: Map<String, String>, roadClass: String): Map<String, String>? {
    val out = LinkedHashMap<String, String>()
    for ((k, v) in tags) {
      if (v.isBlank()) continue
      if (k == "name" || k == "ref" || k.startsWith("name:")) out[k] = v
    }
    if (out.keys.none { it == "name" || it == "ref" || it.startsWith("name:") }) return null
    out["class"] = roadClass
    return out
  }

  /** Returns [tile] with a `roads` layer rewritten as `transportation` + `transportation_name`; other tiles unchanged. */
  fun normalize(tile: MvtDecoder.MvtTile): MvtDecoder.MvtTile {
    val roads = tile.layers[ROADS_LAYER] ?: return tile
    if (tile.layers.containsKey("transportation")) return tile
    val trans = ArrayList<MvtDecoder.MvtFeature>(roads.features.size)
    val names = ArrayList<MvtDecoder.MvtFeature>()
    for (f in roads.features) {
      if (f.geomType != MvtDecoder.GeomType.LINESTRING) continue
      val mapped = mapRoadTags(f.tags) ?: continue
      trans += f.copy(tags = mapped)
      val label = mapLabelTags(f.tags, mapped["class"] ?: continue) ?: continue
      names += f.copy(tags = label)
    }
    val layers = LinkedHashMap(tile.layers)
    layers.remove(ROADS_LAYER)
    layers["transportation"] = MvtDecoder.MvtLayer("transportation", roads.extent, trans)
    layers["transportation_name"] = MvtDecoder.MvtLayer("transportation_name", roads.extent, names)
    return tile.copy(layers = layers)
  }
}
