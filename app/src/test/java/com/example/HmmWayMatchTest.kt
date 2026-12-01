package com.example

import com.example.domain.WayMatchHysteresis
import org.junit.Assert.assertEquals
import org.junit.Test

/** Online HMM in WayMatchHysteresis: no hop to an unconnected parallel road on short noise. Plain JVM. */
class HmmWayMatchTest {
  private data class C(val id: Long, val score: Double, val nodes: List<Long>)

  private fun step(h: WayMatchHysteresis, cands: List<C>, prevActive: Long?): Long {
    val sorted = cands.sortedByDescending { it.score }
    return h.select(
      best = sorted.first(),
      allScored = sorted,
      wayIdOf = { it.id },
      rawScoreOf = { it.score },
      sharesNodeWithActive = { c -> prevActive != null && cands.firstOrNull { it.id == prevActive }?.nodes?.any { it in c.nodes } == true },
      nodeIdsOf = { it.nodes },
    ).chosen.id
  }

  @Test
  fun hmm_holdsMainRoad_whenParallelSlowLaneWinsForFewFixes() {
    val h = WayMatchHysteresis(useHmm = true)
    val main = { s: Double -> C(1L, s, listOf(10L, 11L)) }
    val slow = { s: Double -> C(2L, s, listOf(20L, 21L)) } // not connected to main
    assertEquals(1L, step(h, listOf(main(1.0), slow(0.6)), null))
    // Three noisy fixes where the slow lane scores 50 % higher: plain hysteresis would switch on the 3rd.
    repeat(3) { assertEquals(1L, step(h, listOf(main(1.0), slow(1.5)), 1L)) }
  }

  @Test
  fun hmm_switchesWhenPreviousRoadIsGone() {
    val h = WayMatchHysteresis(useHmm = true)
    assertEquals(1L, step(h, listOf(C(1L, 1.0, listOf(10L)), C(2L, 0.5, listOf(20L))), null))
    assertEquals(2L, step(h, listOf(C(2L, 1.0, listOf(20L))), 1L))
  }

  @Test
  fun hmm_followsConnectedContinuation() {
    val h = WayMatchHysteresis(useHmm = true)
    assertEquals(1L, step(h, listOf(C(1L, 1.0, listOf(10L, 11L)), C(3L, 0.4, listOf(11L, 12L))), null))
    // Next segment (shares node 11) becomes clearly better: follow it.
    assertEquals(3L, step(h, listOf(C(1L, 0.3, listOf(10L, 11L)), C(3L, 1.0, listOf(11L, 12L))), 1L))
  }
}
