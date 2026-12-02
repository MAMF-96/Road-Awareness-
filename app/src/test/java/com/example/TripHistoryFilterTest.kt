package com.example

import com.example.data.local.TripRecord
import com.example.data.local.TripSegment
import com.example.ui.components.filterTripsByStreet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripHistoryFilterTest {
  private fun t(id: Long, vararg n: Pair<String?, String?>) =
    TripRecord(id, id, id + 1, 1.0, n.map { TripSegment(it.first, it.second, id, id + 1, 1.0) }, emptyList())

  @Test
  fun filter_matchesAnySegmentEnOrArabicNormalized() {
    val a = t(1, "Tahrir St" to "شارع التحرير", "Nile Corniche" to null)
    val b = t(2, "Haram Rd" to "شارع الهرم")
    val all = listOf(a, b)
    assertEquals(all, filterTripsByStreet(all, "  "))
    assertEquals(listOf(a), filterTripsByStreet(all, "nile"))
    assertEquals(listOf(b), filterTripsByStreet(all, "الهرم"))
    assertTrue(filterTripsByStreet(all, "zzz").isEmpty())
  }
}
