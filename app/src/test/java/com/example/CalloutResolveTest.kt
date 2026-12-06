package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.RoadFeature
import com.example.domain.GeoMath
import com.example.domain.StreetLabelPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalloutResolveTest {
  private val origin = GeoPoint(30.0, 31.0)

  private fun feat(index: Int, dist: Double) =
    RoadFeature(
      index = index, type = FeatureType.T_JUNCTION, distanceMeters = dist,
      anchor = GeoMath.offsetPoint(origin, 0.0, dist), anchorNodeId = null,
      incomingLocalPoints = emptyList(), incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(), outgoingMainWorldPoints = emptyList(),
      branches = emptyList(), osmTags = OsmTags(highway = "primary"),
    )

  private val feats = listOf(feat(1, 100.0), feat(2, 300.0))

  @Test fun byIndex() = assertEquals(2, StreetLabelPlanner.resolveCalloutFeature(feats, 2, null, null)?.index)

  @Test fun staleIndexFallsBackToAnchor() {
    val a = feats[1].anchor
    assertEquals(2, StreetLabelPlanner.resolveCalloutFeature(feats, 9, a.lat, a.lon)?.index)
  }

  @Test fun unknownIsNull() {
    assertNull(StreetLabelPlanner.resolveCalloutFeature(feats, 9, null, null))
    assertNull(StreetLabelPlanner.resolveCalloutFeature(feats, null, 31.0, 32.0))
    assertNull(StreetLabelPlanner.resolveCalloutFeature(emptyList(), 1, 30.0, 31.0))
  }
}
