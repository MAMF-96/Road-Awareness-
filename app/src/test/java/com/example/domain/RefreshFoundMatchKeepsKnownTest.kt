package com.example.domain

import com.example.data.model.BilingualName
import com.example.data.model.DistanceKind
import com.example.data.model.EntryLegalityStatus
import com.example.data.model.FoundRoadMatch
import com.example.data.model.FoundRoadRelation
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** refreshFoundMatch must not throw away known data when it cannot compute better data. */
class RefreshFoundMatchKeepsKnownTest {
  private val step = 0.0001
  private val name = BilingualName("ميدان التحرير", null, null)
  private val farPoint = GeoPoint(31.0, 32.0)
  private val entry = GeoPoint(31.0, 32.0001)

  private fun way(id: Long, n: Int = 40): OsmWay {
    val pts = (0 until n).map { GeoPoint(30.0, 31.0 + it * step) }
    return OsmWay(id, pts.indices.map { id * 100L + it }, pts, OsmTags(highway = "residential", name = "Main"), GraphDataSource.TILES)
  }

  private fun graphOf(w: OsmWay) =
    RoadGraph(emptyMap(), mapOf(w.id to w), w.nodeIds.associateWith { listOf(w.id) }, 0L, false)

  private fun existing(poiId: Long, at: GeoPoint) =
    FoundRoadMatch(
      id = "poi:$poiId", name = name, wayId = null, poiId = poiId, isStreet = false, placeType = "square",
      targetPoint = at, entryPoint = entry, polyline = emptyList(), relation = FoundRoadRelation.AHEAD,
      alongRoadDistanceMeters = 4000.0, distanceKind = DistanceKind.ROAD_SHORTEST, entryStatus = EntryLegalityStatus.OPEN,
    )

  private fun matchedOn(w: OsmWay) =
    RoadCandidate(w, BilingualName.fromOsmTags(w.tags), 1.0, 0.0, 0.0, w.points[0], 0, true)

  @Test
  fun poiAbsentFromGraphKeepsExistingFields() {
    val w = way(1)
    val out = LocalRoadSearchIndex.refreshFoundMatch(existing(777L, farPoint), graphOf(w), emptyList(), matchedOn(w))
    assertEquals(777L, out.poiId)
    assertEquals(entry, out.entryPoint)
    assertEquals(EntryLegalityStatus.OPEN, out.entryStatus)
    assertEquals(4000.0, out.alongRoadDistanceMeters!!, 0.0)
    assertEquals(DistanceKind.ROAD_SHORTEST, out.distanceKind)
  }

  @Test
  fun poiOnReachableRoadUpdatesFields() {
    val w = way(1)
    val poiPt = GeoPoint(30.0, 31.0 + 20 * step)
    val pois = listOf(PoiItem(5L, name, PoiCategory.OTHER, poiPt))
    val out = LocalRoadSearchIndex.refreshFoundMatch(existing(5L, poiPt), graphOf(w), pois, matchedOn(w))
    assertEquals(5L, out.poiId)
    assertNotNull(out.alongRoadDistanceMeters)
    assertNotEquals(4000.0, out.alongRoadDistanceMeters!!, 1.0)
    assertNotEquals(entry, out.entryPoint)
  }
}
