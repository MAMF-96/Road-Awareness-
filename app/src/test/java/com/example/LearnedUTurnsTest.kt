package com.example

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.RoadFeature
import com.example.domain.GeoMath
import com.example.domain.LearnedUTurns
import com.example.domain.UTurnDetection
import com.example.domain.UTurnDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedUTurnsTest {
  private val start = GeoPoint(30.0, 31.0)

  /** Drives 10 m per fix along the given headings; returns first detection (if any). */
  private fun drive(headings: List<Double>, speed: Double = 10.0): UTurnDetection? {
    val d = UTurnDetector()
    var p = start
    d.onFix(p, speed)
    for (h in headings) {
      p = GeoMath.offsetPoint(p, h, 10.0)
      d.onFix(p, speed)?.let { return it }
    }
    return null
  }

  private val straight = List(8) { 0.0 }

  @Test fun acceptsRealUTurn() {
    val hit = drive(straight + listOf(60.0, 120.0, 180.0) + List(5) { 180.0 })
    assertNotNull(hit)
    assertTrue(GeoMath.absAngleDiff(hit!!.approachBearingDeg, 0.0) < 10.0)
  }

  @Test fun acceptsCounterClockwiseUTurn() {
    assertNotNull(drive(straight + listOf(300.0, 240.0, 180.0) + List(5) { 180.0 }))
  }

  @Test fun rejectsNinetyDegreeTurn() {
    assertNull(drive(straight + listOf(45.0, 90.0) + List(10) { 90.0 }))
  }

  @Test fun rejectsLongRoundaboutLoop() {
    assertNull(drive(straight + (1..12).map { it * 30.0 }))
  }

  @Test fun rejectsJitterWhileStopped() {
    val d = UTurnDetector()
    val rnd = java.util.Random(1)
    repeat(200) {
      val p = GeoMath.offsetPoint(start, rnd.nextDouble() * 360, rnd.nextDouble() * 12)
      assertNull(d.onFix(p, 0.3))
    }
  }

  @Test fun rejectsJitterReportedAsMovingButTiny() {
    val d = UTurnDetector()
    val rnd = java.util.Random(2)
    repeat(200) {
      val p = GeoMath.offsetPoint(start, rnd.nextDouble() * 360, rnd.nextDouble() * 4)
      assertNull(d.onFix(p, 3.0))
    }
  }

  @Test fun mergeNearbySameBearingBumpsCount() {
    val a = LearnedUTurns.merge(emptyList(), UTurnDetection(start, 0.0), 1L)
    val b = LearnedUTurns.merge(a, UTurnDetection(GeoMath.offsetPoint(start, 90.0, 30.0), 20.0), 2L)
    assertEquals(1, b.size)
    assertEquals(2, b[0].count)
    assertEquals(2L, b[0].lastSeenMs)
  }

  @Test fun mergeKeepsFarOrOppositeSeparate() {
    val a = LearnedUTurns.merge(emptyList(), UTurnDetection(start, 0.0), 1L)
    val far = LearnedUTurns.merge(a, UTurnDetection(GeoMath.offsetPoint(start, 90.0, 80.0), 0.0), 2L)
    val opp = LearnedUTurns.merge(a, UTurnDetection(start, 180.0), 2L)
    assertEquals(2, far.size)
    assertEquals(2, opp.size)
  }

  private val corridor = listOf(0.0, 500.0, 1000.0).map { GeoMath.offsetPoint(start, 0.0, it) }

  private fun learned(bearing: Double, count: Int = 1, at: Double = 300.0) =
    LearnedUTurns.merge(emptyList(), UTurnDetection(GeoMath.offsetPoint(start, 0.0, at), bearing), 1L)
      .map { it.copy(count = count) }

  @Test fun injectsWhenApproachBearingMatches() {
    val out = LearnedUTurns.inject(emptyList(), learned(20.0), corridor)
    assertEquals(1, out.size)
    assertEquals(FeatureType.U_TURN, out[0].type)
    assertEquals("learned_u_turn", out[0].ruleId)
    assertEquals(300.0, out[0].distanceMeters, 2.0)
  }

  @Test fun skipsOppositeBearingBehindOffRoadLowCount() {
    assertTrue(LearnedUTurns.inject(emptyList(), learned(180.0), corridor).isEmpty())
    assertTrue(LearnedUTurns.inject(emptyList(), learned(0.0, at = 2000.0), corridor).isEmpty())
    assertTrue(LearnedUTurns.inject(emptyList(), learned(0.0, count = 1), corridor, minConfirmations = 2).isEmpty())
    val offRoad = LearnedUTurns.merge(emptyList(), UTurnDetection(GeoMath.offsetPoint(start, 90.0, 100.0), 0.0), 1L)
    assertTrue(LearnedUTurns.inject(emptyList(), offRoad, corridor).isEmpty())
  }

  @Test fun skipsWhenMapAlreadyHasUTurnNearby() {
    val known =
      RoadFeature(
        0, FeatureType.U_TURN, 310.0, GeoMath.offsetPoint(start, 0.0, 310.0), null,
        emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), OsmTags(),
      )
    assertEquals(1, LearnedUTurns.inject(listOf(known), learned(0.0), corridor).size)
  }
}
