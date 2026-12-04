package com.example

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** org.json is an Android stub on the plain JVM, so the parser test needs Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HighwayPoiParserTest {
  @Test
  fun overpassParserKeepsUnnamedFuelAndWayCenter() {
    val json = """{"elements":[
      {"type":"node","id":1,"lat":30.0,"lon":31.0,"tags":{"amenity":"fuel","brand":"Misr"}},
      {"type":"way","id":2,"center":{"lat":30.1,"lon":31.1},"tags":{"highway":"services"}},
      {"type":"node","id":3,"tags":{"amenity":"fuel"}}]}"""
    val pois = com.example.data.remote.HighwayPoiSource.parseHighwayPois(json)
    assertEquals(2, pois.size)
    assertEquals(com.example.data.model.PoiCategory.FUEL, pois[0].category)
    assertEquals(30.1, pois[1].point.lat, 1e-9)
    assertEquals(2, pois.map { it.id }.toSet().size)
  }
}
