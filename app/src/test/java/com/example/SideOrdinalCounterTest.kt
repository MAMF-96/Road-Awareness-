package com.example

import com.example.data.model.RelativeDirection
import com.example.domain.SideOrdinalCounter
import com.example.domain.SideStreet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "2nd street on the right": per-side counting from the car or from a chosen point. Plain JVM. */
class SideOrdinalCounterTest {
  private fun r(d: Double, n: String) = SideStreet(RelativeDirection.RIGHT, d, n)
  private fun l(d: Double, n: String) = SideStreet(RelativeDirection.LEFT, d, n)

  @Test
  fun fromCar_countsEachSideSeparately() {
    val c = SideOrdinalCounter()
    val out = c.update(0.0, listOf(r(100.0, "a"), l(150.0, "b"), r(300.0, "c"), r(-10.0, "passed")))
    assertEquals(1, out.first { it.nameKey == "a" }.ordinal)
    assertEquals(2, out.first { it.nameKey == "c" }.ordinal)
    assertEquals(1, out.first { it.nameKey == "b" }.ordinal)
    assertNull(out.firstOrNull { it.nameKey == "passed" })
  }

  @Test
  fun fromAnchor_keepsNumbersAfterPassingStreets() {
    val c = SideOrdinalCounter()
    // Bridge 200 m ahead; right streets at 250 (after), 400 (after), and 100 (before the bridge).
    c.setAnchor("Bridge", odometerMeters = 0.0, distanceAheadMeters = 200.0)
    val first = c.update(0.0, listOf(r(100.0, "before"), r(250.0, "x"), r(400.0, "y")))
    assertNull(first.firstOrNull { it.nameKey == "before" })
    assertEquals(1, first.first { it.nameKey == "x" }.ordinal)
    assertEquals(2, first.first { it.nameKey == "y" }.ordinal)

    // Drive 240 m: "x" is 10 m ahead, then passed (gone); "y" must stay R2.
    c.update(240.0, listOf(r(10.0, "x"), r(160.0, "y")))
    val after = c.update(270.0, listOf(r(130.0, "y")))
    assertEquals(2, after.first { it.nameKey == "y" }.ordinal)
  }

  @Test
  fun clearAnchor_backToCountingFromCar() {
    val c = SideOrdinalCounter()
    c.setAnchor("Bridge", 0.0, 200.0)
    c.update(0.0, listOf(r(250.0, "x")))
    c.clear()
    val out = c.update(0.0, listOf(r(100.0, "a"), r(250.0, "x")))
    assertEquals(1, out.first { it.nameKey == "a" }.ordinal)
    assertEquals(2, out.first { it.nameKey == "x" }.ordinal)
  }
}
