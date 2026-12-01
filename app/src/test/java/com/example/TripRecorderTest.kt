package com.example

import com.example.data.local.TripRecord
import com.example.data.model.GeoPoint
import com.example.domain.TripRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trip boundaries, street debounce and trail simplification (pure JVM). */
class TripRecorderTest {
  private val metersPerDegLat = 111_195.0

  /** Drives north at [speed] m/s, one sample per second; returns the last trip that ended. */
  private class Drive(val rec: TripRecorder, var t: Long = 1_000_000L, var lat: Double = 30.0) {
    var ended: TripRecord? = null

    fun go(meters: Double, en: String?, ar: String? = null, speed: Double = 10.0) {
      val steps = (meters / speed).toInt()
      repeat(steps) {
        t += 1_000L
        lat += speed / 111_195.0
        rec.onSample(t, GeoPoint(lat, 31.0), speed, en, ar)?.let { ended = it }
      }
    }

    fun stop(seconds: Int) {
      repeat(seconds / 10) {
        t += 10_000L
        rec.onSample(t, GeoPoint(lat, 31.0), 0.0, null, null)?.let { ended = it }
      }
    }
  }

  @Test
  fun tripStartsOnMovement_endsAfterFiveMinutesStationary() {
    val d = Drive(TripRecorder())
    d.stop(60)
    assertFalse(d.rec.isRecording)
    d.go(600.0, "A St")
    assertTrue(d.rec.isRecording)
    val lastMoving = d.t
    d.stop(4 * 60)
    assertNull(d.ended)
    d.stop(90)
    val trip = assertNotNullTrip(d.ended)
    assertFalse(d.rec.isRecording)
    assertEquals(lastMoving, trip.endedAtMs)
    assertEquals(590.0, trip.distanceMeters, 15.0)
    assertEquals(listOf("A St"), trip.segments.map { it.nameEn })
    assertTrue(trip.points.size >= 2)
  }

  @Test
  fun shortTripIsDropped() {
    val d = Drive(TripRecorder())
    d.go(150.0, "A St")
    d.stop(6 * 60)
    assertNull(d.ended)
    assertFalse(d.rec.isRecording)
    d.go(150.0, "A St")
    assertNull(d.rec.finish())
  }

  @Test
  fun mapMatchFlickerDoesNotCreateStreets_realTurnDoes() {
    val d = Drive(TripRecorder())
    d.go(300.0, "A St")
    d.go(20.0, "B St") // 2 samples of flicker
    d.go(100.0, "A St", ar = "شارع أ") // same road, Arabic name filled in
    val turnAt = d.t + 1_000L
    d.go(200.0, "B St")
    val trip = assertNotNullTrip(d.rec.finish())
    assertEquals(listOf("A St", "B St"), trip.segments.map { it.nameEn })
    assertEquals("شارع أ", trip.segments[0].nameAr)
    assertEquals(turnAt, trip.segments[0].leftAtMs)
    assertEquals(turnAt, trip.segments[1].enteredAtMs)
    assertEquals(410.0, trip.segments[0].distanceMeters, 15.0)
    assertEquals(200.0, trip.segments[1].distanceMeters, 15.0)
  }

  @Test
  fun noMatchSamplesKeepTheCurrentStreet() {
    val d = Drive(TripRecorder())
    d.go(300.0, "A St")
    d.go(200.0, null)
    val trip = assertNotNullTrip(d.rec.finish())
    assertEquals(listOf("A St"), trip.segments.map { it.nameEn })
  }

  @Test
  fun gapOrJumpEndsTrip_andDuplicateSampleIgnored() {
    val d = Drive(TripRecorder())
    d.go(400.0, "A St")
    val firstEnd = d.t
    assertNull(d.rec.onSample(d.t, GeoPoint(d.lat + 0.01, 31.0), 10.0, "A St", null)) // same timestamp: ignored
    d.t += 6 * 60_000L // app was not getting fixes
    d.go(300.0, "B St")
    val first = assertNotNullTrip(d.ended)
    assertEquals(firstEnd, first.endedAtMs)
    assertEquals(listOf("A St"), first.segments.map { it.nameEn })
    assertTrue(d.rec.isRecording)
    d.ended = null
    d.t += 1_000L
    d.lat += 0.05 // ~5.5 km in one second: impossible for a car
    d.rec.onSample(d.t, GeoPoint(d.lat, 31.0), 10.0, "C St", null)?.let { d.ended = it }
    assertEquals(listOf("B St"), assertNotNullTrip(d.ended).segments.map { it.nameEn })
  }

  @Test
  fun discardDropsLiveTrip() {
    val d = Drive(TripRecorder())
    d.go(500.0, "A St")
    assertNotNull(d.rec.snapshot())
    d.rec.discard()
    assertNull(d.rec.snapshot())
    assertNull(d.rec.finish())
  }

  @Test
  fun simplifyKeepsCornersAndEnds_capIsRespected() {
    val straight = List(100) { GeoPoint(30.0 + it * 10.0 / metersPerDegLat, 31.0) }
    assertEquals(listOf(straight.first(), straight.last()), TripRecorder.simplify(straight, 5.0))

    val corner = GeoPoint(30.0 + 990.0 / metersPerDegLat, 31.0)
    val lShape = straight + List(100) { GeoPoint(corner.lat, 31.0 + (it + 1) * 0.0001) }
    val simplified = TripRecorder.simplify(lShape, 5.0)
    assertEquals(3, simplified.size)
    assertEquals(corner, simplified[1])

    val zigzag = List(5_000) { GeoPoint(30.0 + it * 0.0002, 31.0 + if (it % 2 == 0) 0.0 else 0.0003) }
    val capped = TripRecorder.simplifyToCap(zigzag, maxPoints = 500)
    assertTrue(capped.size <= 500)
    assertEquals(zigzag.first(), capped.first())
    assertEquals(zigzag.last(), capped.last())
  }

  private fun assertNotNullTrip(t: TripRecord?): TripRecord {
    assertNotNull(t)
    return t!!
  }
}
