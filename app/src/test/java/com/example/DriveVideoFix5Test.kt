package com.example

import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.LadderOrder
import com.example.data.model.OsmTags
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.domain.GeoMath
import com.example.domain.StreetLabelPlanner
import com.example.ui.components.RoadLadderBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fixes from the 2026-12-01 drive video: duplicate rows, 0 m current-road row, street tint, badge stacking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveVideoFix5Test {
  private val origin = GeoPoint(30.0, 31.0)

  private fun name(en: String) = BilingualName(arabic = null, english = en, ref = null)

  private fun sideFeature(index: Int, dist: Double, street: String, side: RelativeDirection): RoadFeature {
    val anchor = GeoMath.offsetPoint(origin, 0.0, dist.coerceAtLeast(0.0))
    return RoadFeature(
      index = index,
      type = FeatureType.T_JUNCTION,
      distanceMeters = dist,
      anchor = anchor,
      anchorNodeId = 2000L + index,
      incomingLocalPoints = emptyList(),
      incomingWorldPoints = emptyList(),
      outgoingMainLocalPoints = emptyList(),
      outgoingMainWorldPoints = emptyList(),
      branches =
        listOf(
          RoadBranch(
            badgeId = "${index}B",
            wayId = 700L + index,
            name = name(street),
            leadsTo = null,
            distanceMeters = dist,
            status = BranchStatus.OPEN,
            relativeDirection = side,
            bearingDeltaDeg = if (side == RelativeDirection.LEFT) -90.0 else 90.0,
            worldPoints = emptyList(),
            localPoints = emptyList(),
            osmTags = OsmTags(highway = "residential"),
          ),
        ),
      osmTags = OsmTags(highway = "primary"),
    )
  }

  private fun continuesAs(dist: Double, street: String, wayId: Long) =
    AheadTimelineEntry(
      featureIndex = null,
      type = FeatureType.T_JUNCTION,
      distanceMeters = dist,
      title = name(street),
      branchSummary = null,
      status = null,
      anchor = GeoMath.offsetPoint(origin, 0.0, dist.coerceAtLeast(0.0)),
      primaryWayId = wayId,
      continuesAsName = name(street),
    )

  @Test
  fun ladder_continuationNamedLikeNearbySideStreet_isOneRow() {
    val res =
      RoadLadderBuilder.buildLadder(
        features = listOf(sideFeature(1, 45.0, "Refaah Street", RelativeDirection.LEFT)),
        timelineEntries = listOf(continuesAs(65.0, "Refaah Street", 9001L)),
        selectedFeatureIndex = 1,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
      )
    val rows = res.rows.filterNot { it.isLoadingContinues }
    assertEquals(1, rows.size)
    assertTrue(rows[0].leftBranches.isNotEmpty())
  }

  @Test
  fun ladder_continuationFarFromSameName_staysRow() {
    val res =
      RoadLadderBuilder.buildLadder(
        features = listOf(sideFeature(1, 45.0, "Refaah Street", RelativeDirection.LEFT)),
        timelineEntries = listOf(continuesAs(400.0, "Refaah Street", 9001L)),
        selectedFeatureIndex = 1,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
      )
    assertEquals(2, res.rows.count { !it.isLoadingContinues })
  }

  @Test
  fun ladder_continuationAtZero_isTheRoadYouAreOn_noRow() {
    val res =
      RoadLadderBuilder.buildLadder(
        features = listOf(sideFeature(1, 60.0, "Refaah Street", RelativeDirection.LEFT)),
        timelineEntries = listOf(continuesAs(0.0, "Al Mesaha Square", 9002L)),
        selectedFeatureIndex = 1,
        ladderOrder = LadderOrder.NEAREST_AT_TOP,
      )
    val first = res.rows.first { !it.isLoadingContinues }
    assertEquals(60.0, first.distanceMeters, 0.5)
    assertFalse(res.rows.any { it.continuesAsName?.english == "Al Mesaha Square" })
  }

  @Test
  fun clipStreetNear_keepsOnlyStreetAtJunction() {
    val street = (0..10).map { GeoMath.offsetPoint(origin, 90.0, it * 50.0) } // 500 m east
    val clipped = StreetLabelPlanner.clipStreetNear(street, origin, radiusM = 120.0)
    assertTrue(clipped.size >= 2)
    var len = 0.0
    for (i in 1 until clipped.size) len += GeoMath.haversineMeters(clipped[i - 1], clipped[i])
    assertEquals(120.0, len, 3.0)
  }

  @Test
  fun clipStreetNear_farStreet_nothing() {
    val street = listOf(GeoMath.offsetPoint(origin, 90.0, 500.0), GeoMath.offsetPoint(origin, 90.0, 900.0))
    assertTrue(StreetLabelPlanner.clipStreetNear(street, origin).isEmpty())
  }

  @Test
  fun planner_sameSideTooClose_nearerBadgeOnly() {
    val feats =
      listOf(
        sideFeature(1, 100.0, "A Street", RelativeDirection.RIGHT),
        sideFeature(2, 120.0, "B Street", RelativeDirection.RIGHT),
        sideFeature(3, 120.0, "C Street", RelativeDirection.LEFT),
        sideFeature(4, 200.0, "D Street", RelativeDirection.RIGHT),
      )
    val specs = StreetLabelPlanner.collect(feats, emptyList(), minSameSideGapMeters = 35.0)
    assertEquals(listOf("A Street", "C Street", "D Street"), specs.map { it.name?.english })
    val all = StreetLabelPlanner.collect(feats, emptyList())
    assertEquals(4, all.size)
  }
}
