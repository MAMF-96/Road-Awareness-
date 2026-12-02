package com.example

import com.example.data.model.OsmTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Speed limit (OSM maxspeed) parsing and speed-based display range. Plain JVM, no Robolectric. */
class SpeedLimitAndDisplayRangeTest {
  @Test
  fun maxspeed_parsesKmhAndMph() {
    assertEquals(60, OsmTags.parseMaxspeedKmh("60"))
    assertEquals(80, OsmTags.parseMaxspeedKmh(" 80 km/h "))
    assertEquals(64, OsmTags.parseMaxspeedKmh("40 mph"))
    assertEquals(50, OsmTags(maxspeed = "50").maxspeedKmh)
  }

  @Test
  fun maxspeed_ignoresNonNumericValues() {
    assertNull(OsmTags.parseMaxspeedKmh(null))
    assertNull(OsmTags.parseMaxspeedKmh("none"))
    assertNull(OsmTags.parseMaxspeedKmh("signals"))
    assertNull(OsmTags.parseMaxspeedKmh("EG:urban"))
    assertNull(OsmTags.parseMaxspeedKmh("0"))
  }
}
