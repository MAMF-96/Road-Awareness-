package com.example

import com.example.data.model.GeoPoint
import com.example.data.model.MapService
import com.example.data.remote.MapServicePolicy
import com.example.data.remote.MapServiceRuntime
import com.example.data.remote.MvtDecoder
import com.example.data.remote.ProtomapsConfig
import com.example.data.remote.ProtomapsSchema
import com.example.data.remote.TileRoadGraphSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtomapsServiceTest {
  private fun road(vararg kv: Pair<String, String>) = ProtomapsSchema.mapRoadTags(mapOf(*kv))

  @Test
  fun mainRoadsKeepTheirClass() {
    assertEquals("motorway", road("kind" to "highway", "kind_detail" to "motorway")?.get("class"))
    assertEquals("primary", road("kind" to "major_road", "kind_detail" to "primary")?.get("class"))
    assertEquals("tertiary", road("kind" to "medium_road", "kind_detail" to "tertiary")?.get("class"))
  }

  @Test
  fun minorServiceAndTrackClasses() {
    assertEquals("minor", road("kind" to "minor_road", "kind_detail" to "residential")?.get("class"))
    assertEquals("minor", road("kind" to "minor_road", "kind_detail" to "unclassified")?.get("class"))
    assertEquals("service", road("kind" to "minor_road", "kind_detail" to "service")?.get("class"))
    assertEquals("track", road("kind" to "path", "kind_detail" to "track")?.get("class"))
  }

  @Test
  fun pathsCarrySubclass() {
    val m = road("kind" to "path", "kind_detail" to "cycleway")!!
    assertEquals("path", m["class"])
    assertEquals("cycleway", m["subclass"])
    assertEquals("footway", road("kind" to "path", "kind_detail" to "sidewalk")?.get("subclass"))
  }

  @Test
  fun linksBecomeRamps() {
    val m = road("kind" to "highway", "kind_detail" to "motorway_link", "is_link" to "true")!!
    assertEquals("motorway", m["class"])
    assertEquals("1", m["ramp"])
  }

  @Test
  fun onewayBridgeTunnelLayer() {
    val m = road("kind" to "minor_road", "kind_detail" to "residential", "oneway" to "yes", "is_bridge" to "true", "layer" to "1")!!
    assertEquals("1", m["oneway"])
    assertEquals("bridge", m["brunnel"])
    assertEquals("1", m["layer"])
    assertEquals("-1", road("kind" to "minor_road", "kind_detail" to "residential", "oneway" to "-1")?.get("oneway"))
    assertEquals("tunnel", road("kind" to "highway", "kind_detail" to "trunk", "is_tunnel" to "true")?.get("brunnel"))
  }

  @Test
  fun nonRoadsAreDropped() {
    assertNull(road("kind" to "rail", "kind_detail" to "subway"))
    assertNull(road("kind" to "ferry"))
    assertNull(road("kind" to "other", "kind_detail" to "runway"))
    assertNull(road("kind" to "pier", "kind_detail" to "pier"))
  }

  @Test
  fun kindOnlyFallback() {
    assertEquals("motorway", road("kind" to "highway")?.get("class"))
    assertEquals("minor", road("kind" to "minor_road")?.get("class"))
  }

  @Test
  fun labelTagsNeedANameOrRef() {
    assertNull(ProtomapsSchema.mapLabelTags(mapOf("kind" to "highway"), "motorway"))
    val l = ProtomapsSchema.mapLabelTags(mapOf("name" to "Main St", "name:ar" to "شارع", "ref" to "A1"), "primary")!!
    assertEquals("Main St", l["name"])
    assertEquals("شارع", l["name:ar"])
    assertEquals("primary", l["class"])
  }

  @Test
  fun normalizeRewritesRoadsIntoTransportationLayers() {
    val line = listOf(GeoPoint(30.0, 31.0), GeoPoint(30.001, 31.001))
    val feat =
      MvtDecoder.MvtFeature(
        id = 1L,
        geomType = MvtDecoder.GeomType.LINESTRING,
        tags = mapOf("kind" to "major_road", "kind_detail" to "primary", "name" to "Corniche"),
        geometries = listOf(line),
      )
    val tile = MvtDecoder.MvtTile(14, 1, 1, mapOf("roads" to MvtDecoder.MvtLayer("roads", 4096, listOf(feat))))
    val out = ProtomapsSchema.normalize(tile)
    assertNull(out.layers["roads"])
    assertEquals(1, out.layers["transportation"]!!.features.size)
    assertEquals("Corniche", out.layers["transportation_name"]!!.features.single().tags["name"])

    val graph = TileRoadGraphSource.buildRoadGraphFromDecodedTiles(listOf(out), fetchedAtMs = 0L, fromCache = false)
    val way = graph.ways.values.single()
    assertEquals("primary", way.tags.highway)
  }

  @Test
  fun openMapTilesTileIsLeftAlone() {
    val tile = MvtDecoder.MvtTile(14, 1, 1, mapOf("transportation" to MvtDecoder.MvtLayer("transportation", 4096, emptyList())))
    assertTrue(ProtomapsSchema.normalize(tile) === tile)
  }

  @Test
  fun selectedServiceWinsWhenUsable() {
    assertEquals(MapService.PROTOMAPS, MapServicePolicy.effective(MapService.PROTOMAPS, true, emptySet()))
    assertEquals(MapService.OPENFREEMAP, MapServicePolicy.effective(MapService.OPENFREEMAP, true, emptySet()))
  }

  @Test
  fun protomapsWithoutKeyOrFileFallsBackToOpenFreeMap() {
    assertFalse(MapServicePolicy.protomapsDisplayAvailable("", false))
    assertTrue(MapServicePolicy.protomapsDisplayAvailable("", true))
    assertTrue(MapServicePolicy.protomapsDisplayAvailable("k", false))
    assertFalse(MapServicePolicy.protomapsRoadsAvailable(""))
    assertEquals(MapService.OPENFREEMAP, MapServicePolicy.effective(MapService.PROTOMAPS, false, emptySet()))
  }

  @Test
  fun failureSwitchesToOtherServiceAndBothFailedGivesOpenFreeMap() {
    assertEquals(MapService.OPENFREEMAP, MapServicePolicy.effective(MapService.PROTOMAPS, true, setOf(MapService.PROTOMAPS)))
    assertEquals(MapService.PROTOMAPS, MapServicePolicy.effective(MapService.OPENFREEMAP, true, setOf(MapService.OPENFREEMAP)))
    assertEquals(MapService.OPENFREEMAP, MapServicePolicy.effective(MapService.OPENFREEMAP, false, setOf(MapService.OPENFREEMAP)))
    assertEquals(MapService.OPENFREEMAP, MapServicePolicy.effective(MapService.PROTOMAPS, true, MapService.values().toSet()))
  }

  @Test
  fun fileOnlyDisplaysProtomapsButRoadsUseOpenFreeMap() {
    val st = MapServiceRuntime.State(selected = MapService.PROTOMAPS, apiKey = "", pmtilesPath = "/x/import.pmtiles")
    assertEquals(MapService.PROTOMAPS, st.display)
    assertEquals(MapService.OPENFREEMAP, st.roads)
  }

  @Test
  fun keyIsRedactedAndNeverInDefaults() {
    assertEquals("https://api.protomaps.com/tiles/v4/1/2/3.mvt?key=***", ProtomapsConfig.redact("https://api.protomaps.com/tiles/v4/1/2/3.mvt?key=SECRET"))
    assertNotNull(ProtomapsConfig.tileUrlTemplate("abc"))
    assertEquals(MapService.OPENFREEMAP, MapServiceRuntime.State().selected)
  }
}
