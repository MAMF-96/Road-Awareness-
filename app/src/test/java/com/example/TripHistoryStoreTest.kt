package com.example

import com.example.data.local.TripHistoryEntry
import com.example.data.local.TripHistoryStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Trip history file store: append, de-dup, cap, clear. Robolectric for real org.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TripHistoryStoreTest {
  private fun store(): TripHistoryStore =
    TripHistoryStore(File(Files.createTempDirectory("trip").toFile(), TripHistoryStore.FILE_NAME))

  @Test
  fun appendNewestFirst_skipsRepeat_clear() {
    val s = store()
    s.append(TripHistoryEntry("A St", "شارع أ", 1L))
    s.append(TripHistoryEntry("A St", "شارع أ", 2L))
    s.append(TripHistoryEntry("B St", null, 3L))
    val list = s.load()
    assertEquals(listOf("B St", "A St"), list.map { it.nameEn })
    assertEquals("شارع أ", list[1].nameAr)
    s.clear()
    assertTrue(s.load().isEmpty())
  }

  @Test
  fun capsEntries() {
    val s = store()
    repeat(TripHistoryStore.MAX_ENTRIES + 20) { i -> s.append(TripHistoryEntry("St $i", null, i.toLong())) }
    assertEquals(TripHistoryStore.MAX_ENTRIES, s.load().size)
    assertEquals("St ${TripHistoryStore.MAX_ENTRIES + 19}", s.load().first().nameEn)
  }
}
