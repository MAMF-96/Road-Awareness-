package com.example.domain

import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureTrackerTypeHysteresisTest {
  private val p = GeoPoint(30.0, 31.0)

  private fun feat(type: FeatureType) =
    RoadFeature(
      index = 1, type = type, distanceMeters = 75.0, anchor = p, anchorNodeId = 2L,
      incomingLocalPoints = emptyList(), incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(), outgoingMainWorldPoints = emptyList(),
      branches = listOf(
        RoadBranch(
          badgeId = "1A", wayId = 10L, name = BilingualName(null, null, null), leadsTo = null, distanceMeters = 75.0,
          status = BranchStatus.OPEN, relativeDirection = RelativeDirection.RIGHT, bearingDeltaDeg = 45.0,
          worldPoints = emptyList(), localPoints = emptyList(), osmTags = OsmTags(highway = "service"),
        ),
      ),
      osmTags = OsmTags(highway = "primary"),
    )

  private fun run(t: FeatureTracker, type: FeatureType, now: Long) =
    t.reconcile(now, 1L, false, setOf(1L), listOf(p, GeoPoint(30.001, 31.0)), p, listOf(feat(type)), emptyList(), emptyList(), 300.0, 300.0, false, false).features

  @Test
  fun typeChangesOnlyAfterTwoConsecutiveAnalyses_andNeverShowsBoth() {
    val t = FeatureTracker()
    assertEquals(listOf(FeatureType.SERVICE_ROAD), run(t, FeatureType.SERVICE_ROAD, 0).map { it.type })
    assertEquals(listOf(FeatureType.SERVICE_ROAD), run(t, FeatureType.T_JUNCTION, 1000).map { it.type })
    assertEquals(listOf(FeatureType.SERVICE_ROAD), run(t, FeatureType.SERVICE_ROAD, 2000).map { it.type }) // flicker resets the count
    assertEquals(listOf(FeatureType.SERVICE_ROAD), run(t, FeatureType.T_JUNCTION, 3000).map { it.type })
    assertEquals(listOf(FeatureType.T_JUNCTION), run(t, FeatureType.T_JUNCTION, 4000).map { it.type })
  }
}
