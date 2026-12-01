package com.example

import com.example.data.local.TripHistoryStore
import com.example.data.local.TripRecord
import com.example.data.local.TripSegment
import com.example.data.model.GeoPoint
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Trip history file store: round-trip, upsert, cap, delete, clear, legacy drop. Robolectric for real org.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TripHistoryStoreTest {
  private fun dir(): File = Files.createTempDirectory("trip").toFile()

  private fun trip(id: Long, points: Int = 3) =
    TripRecord(
      id = id,
      startedAtMs = id,
      endedAtMs = id + 600_000L,
      distanceMeters = 1234.0,
      segments =
        listOf(
          TripSegment("A St", "شارع أ", id, id + 300_000L, 600.0),
          TripSegment("B St", null, id + 300_000L, id + 600_000L, 634.0),
        ),
      points = List(points) { GeoPoint(30.0 + it * 0.001, 31.2 + it * 0.0005) },
    )

  @Test
  fun roundTrip_newestFirst_upsertReplaces() {
    val d = dir()
    val s = TripHistoryStore(File(d, TripHistoryStore.FILE_NAME))
    s.upsert(trip(1_000L))
    s.upsert(trip(2_000L))
    s.upsert(trip(1_000L, points = 5)) // checkpoint of the same trip replaces it
    val reloaded = TripHistoryStore(File(d, TripHistoryStore.FILE_NAME)).load()
    assertEquals(listOf(2_000L, 1_000L), reloaded.map { it.id })
    val t = reloaded[1]
    assertEquals(5, t.points.size)
    assertEquals(30.004, t.points[4].lat, 1e-6)
    assertEquals(31.202, t.points[4].lon, 1e-6)
    assertEquals(listOf("A St", "B St"), t.segments.map { it.nameEn })
    assertEquals("شارع أ", t.segments[0].nameAr)
    assertEquals(null, t.segments[1].nameAr)
    assertEquals(301_000L, t.segments[1].enteredAtMs)
    assertEquals(1234.0, t.distanceMeters, 0.6)
    assertEquals(600_000L, t.durationMs)
  }

  @Test
  fun capsTrips_deleteAndClear() {
    val s = TripHistoryStore(File(dir(), TripHistoryStore.FILE_NAME))
    repeat(TripHistoryStore.MAX_TRIPS + 5) { s.upsert(trip(it.toLong() + 1)) }
    assertEquals(TripHistoryStore.MAX_TRIPS, s.load().size)
    assertEquals(TripHistoryStore.MAX_TRIPS + 5L, s.load().first().id)
    s.delete(TripHistoryStore.MAX_TRIPS + 5L)
    assertEquals(TripHistoryStore.MAX_TRIPS - 1, s.load().size)
    s.clear()
    assertTrue(s.load().isEmpty())
  }

  @Test
  fun dropsLegacyNameOnlyFile_andKeepsCorruptFileAside() {
    val d = dir()
    val legacy = File(d, TripHistoryStore.LEGACY_FILE_NAME).apply { writeText("""[{"en":"A St","t":1}]""") }
    val file = File(d, TripHistoryStore.FILE_NAME).apply { writeText("not json") }
    val s = TripHistoryStore(file)
    assertTrue(s.load().isEmpty())
    assertFalse(legacy.exists())
    assertTrue(File(d, "${TripHistoryStore.FILE_NAME}.corrupt").exists())
  }
}
