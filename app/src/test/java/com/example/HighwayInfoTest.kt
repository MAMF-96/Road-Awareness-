package com.example

import com.example.data.model.BilingualName
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RoadFeature
import com.example.domain.GeoMath
import com.example.domain.HighwayInfoCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighwayInfoTest {
  private val origin = GeoPoint(30.0, 31.0)

  private fun pt(eastM: Double, northM: Double): GeoPoint =
    GeoMath.offsetPoint(GeoMath.offsetPoint(origin, 0.0, northM), 90.0, eastM)

  /** Straight corridor heading north, 10 km. */
  private val corridor = (0..100).map { pt(0.0, it * 100.0) }

  private fun poi(id: Long, eastM: Double, northM: Double, cat: PoiCategory = PoiCategory.FUEL, tags: Map<String, String> = emptyMap()) =
    PoiItem(id, BilingualName(null, "x", null), cat, pt(eastM, northM), tags)

  private fun uTurn(d: Double) =
    RoadFeature(
      index = 1, type = FeatureType.U_TURN, distanceMeters = d, anchor = origin, anchorNodeId = null,
      incomingLocalPoints = emptyList(), incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(), outgoingMainWorldPoints = emptyList(),
      branches = emptyList(), osmTags = OsmTags(),
    )

  @Test
  fun fuelOnRightAheadFound() {
    val info = HighwayInfoCalculator.compute(corridor, listOf(poi(1, 25.0, 2000.0)), emptyList())
    assertEquals(2000.0, info.fuelM!!, 15.0)
  }

  @Test
  fun oppositeCarriagewayFuelIgnored() {
    val info = HighwayInfoCalculator.compute(corridor, listOf(poi(1, -30.0, 2000.0)), emptyList())
    assertNull(info.fuelM)
    assertTrue(info.isEmpty)
  }

  @Test
  fun fuelBehindIgnoredAndNearestAheadWins() {
    val pois = listOf(poi(1, 20.0, -500.0), poi(2, 20.0, 4000.0), poi(3, 20.0, 1500.0))
    assertEquals(1500.0, HighwayInfoCalculator.compute(corridor, pois, emptyList()).fuelM!!, 15.0)
    assertNull(HighwayInfoCalculator.compute(corridor, listOf(pois[0]), emptyList()).fuelM)
  }

  @Test
  fun restAreaDetectedByTag() {
    val rest = poi(1, 30.0, 3000.0, PoiCategory.OTHER, mapOf("subclass" to "rest_area"))
    val info = HighwayInfoCalculator.compute(corridor, listOf(rest), emptyList())
    assertNull(info.fuelM)
    assertNotNull(info.restM)
  }

  @Test
  fun nextUTurnDistanceIsNearestAhead() {
    val info = HighwayInfoCalculator.compute(corridor, emptyList(), listOf(uTurn(9000.0), uTurn(2500.0)))
    assertEquals(2500.0, info.uTurnM!!, 0.001)
  }

  @Test
  fun highwayGate() {
    assertTrue(HighwayInfoCalculator.isHighway("motorway", 100 / 3.6))
    assertTrue(HighwayInfoCalculator.isHighway("residential", 80 / 3.6))
    assertFalse(HighwayInfoCalculator.isHighway("residential", 30 / 3.6))
  }

  @Test
  fun overpassParserKeepsUnnamedFuelAndWayCenter() {
    val json = """{"elements":[
      {"type":"node","id":1,"lat":30.0,"lon":31.0,"tags":{"amenity":"fuel","brand":"Misr"}},
      {"type":"way","id":2,"center":{"lat":30.1,"lon":31.1},"tags":{"highway":"services"}},
      {"type":"node","id":3,"tags":{"amenity":"fuel"}}]}"""
    val pois = com.example.data.remote.HighwayPoiSource.parseHighwayPois(json)
    assertEquals(2, pois.size)
    assertEquals(PoiCategory.FUEL, pois[0].category)
    assertEquals(30.1, pois[1].point.lat, 1e-9)
    assertEquals(2, pois.map { it.id }.toSet().size)
  }

  @Test
  fun fuelLabelUsesBrand() {
    val p = poi(1, 20.0, 1000.0, tags = mapOf("brand" to "Total"))
    assertEquals("Total", HighwayInfoCalculator.compute(corridor, listOf(p), emptyList()).fuelLabel)
  }
}
