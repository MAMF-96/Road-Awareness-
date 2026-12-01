package com.example.domain

import com.example.domain.StreetLabelPlanner.BadgeCandidate
import com.example.domain.StreetLabelPlanner.BadgeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Map street badges: screen-space de-overlap must never stack cards and must not toggle on jitter. */
class StreetBadgeDeOverlapTest {
  private val steps = listOf(0f, 40f, 80f, 120f)
  private val margin = 12f

  /** Card above the anchor: left-hanging cards end just right of it, right-hanging start just left of it. */
  private fun card(id: String, ax: Float, ay: Float, side: Int, dist: Double, w: Float = 220f, h: Float = 60f): BadgeCandidate {
    val inset = 20f
    val left = when {
      side < 0 -> ax + inset - w
      side > 0 -> ax - inset
      else -> ax - w / 2f
    }
    return BadgeCandidate(id, left, ay - 80f, left + w, ay - 80f + h, dist)
  }

  private fun lifted(c: BadgeCandidate, lift: Float) = floatArrayOf(c.left, c.top - lift, c.right, c.bottom - lift)

  private fun assertNoOverlap(cands: List<BadgeCandidate>, layout: BadgeLayout) {
    val lifts = layout.lifts
    val shown = cands.filter { it.id in lifts }.map { lifted(it, lifts.getValue(it.id)) }
    for (i in shown.indices) for (j in i + 1 until shown.size) {
      val a = shown[i]
      val b = shown[j]
      val hit = a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]
      assertFalse("badges $i and $j overlap", hit)
    }
  }

  @Test
  fun leftAndRightBadgeAtSameJunctionDoNotOverlap() {
    // The device video: "Al-Gergawy St" left and "Yassin Passage / No entry" right at one junction.
    val a = card("left", 500f, 900f, -1, 120.0)
    val b = card("right", 504f, 903f, 1, 125.0)
    val layout = StreetLabelPlanner.placeBadges(listOf(a, b), BadgeLayout(), steps, margin)
    assertEquals(0f, layout.lifts["left"])
    assertTrue("farther badge is pushed up on a longer stem", (layout.lifts["right"] ?: 0f) > 0f)
    assertNoOverlap(listOf(a, b), layout)
  }

  @Test
  fun badgeThatCannotFitIsDroppedNotStacked() {
    val cands = (0 until 6).map { card("c$it", 500f + it, 900f, 0, 100.0 + it) }
    val layout = StreetLabelPlanner.placeBadges(cands, BadgeLayout(), steps, margin)
    assertTrue(layout.lifts.size in 1 until cands.size)
    assertEquals(cands.size - layout.lifts.size, layout.hidden.size)
    assertNoOverlap(cands, layout)
  }

  @Test
  fun badgeNeverPushedUnderTheHudPanel() {
    val a = card("near", 500f, 300f, 0, 50.0)
    val b = card("far", 505f, 300f, 0, 90.0)
    // Lifting "far" by 40 px would put its top at 180 px, above the 200 px panel limit.
    val layout = StreetLabelPlanner.placeBadges(listOf(a, b), BadgeLayout(), steps, margin, topLimitPx = 200f)
    assertEquals(0f, layout.lifts["near"])
    assertNull(layout.lifts["far"])
    assertTrue("far" in layout.hidden)
  }

  @Test
  fun emptyInputGivesNoBadges() {
    assertEquals(BadgeLayout(), StreetLabelPlanner.placeBadges(emptyList(), BadgeLayout(), steps, margin))
  }

  @Test
  fun randomLayoutsNeverOverlapAndStayStableUnderJitter() {
    val rnd = java.util.Random(42)
    repeat(500) {
      val n = 2 + rnd.nextInt(4)
      val cands = (0 until n).map {
        card("b$it", 200f + rnd.nextFloat() * 600f, 400f + rnd.nextFloat() * 900f, rnd.nextInt(3) - 1, 20.0 + rnd.nextInt(580),
          w = 120f + rnd.nextFloat() * 200f, h = if (rnd.nextBoolean()) 60f else 100f)
      }
      val first = StreetLabelPlanner.placeBadges(cands, BadgeLayout(), steps, margin, topLimitPx = 150f)
      assertNoOverlap(cands, first)
      first.lifts.forEach { (id, lift) -> assertTrue(cands.first { c -> c.id == id }.top - lift >= 150f) }
      // Re-sync with the anchors jittered by < margin / 2 px: same badges, same stems.
      val jittered = cands.map {
        val dx = (rnd.nextFloat() - 0.5f) * (margin / 2f - 0.5f)
        val dy = (rnd.nextFloat() - 0.5f) * (margin / 2f - 0.5f)
        it.copy(left = it.left + dx, right = it.right + dx, top = it.top + dy, bottom = it.bottom + dy)
      }
      val second = StreetLabelPlanner.placeBadges(jittered, first, steps, margin, topLimitPx = 150f)
      assertNoOverlap(jittered, second)
      assertEquals(first, second)
    }
  }

  @Test
  fun liftedBadgeDropsBackOnlyWhenClearlyFree() {
    val a = card("a", 500f, 900f, -1, 100.0)
    val b = card("b", 500f, 900f, 1, 140.0)
    val first = StreetLabelPlanner.placeBadges(listOf(a, b), BadgeLayout(), steps, margin)
    assertTrue(first.lifts.getValue("b") > 0f)
    // "a" passed (gone): "b" comes back down to the junction.
    val second = StreetLabelPlanner.placeBadges(listOf(b), first, steps, margin)
    assertEquals(0f, second.lifts["b"])
  }
}
