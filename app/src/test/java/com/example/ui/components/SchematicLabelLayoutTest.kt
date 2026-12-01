package com.example.ui.components

import com.example.ui.components.SchematicLabelLayout.LabelRect
import com.example.ui.components.SchematicLabelLayout.Pt
import com.example.ui.components.SchematicLabelLayout.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM test of the schematic label resolver (no Android / Compose classes touched). */
class SchematicLabelLayoutTest {
  private val w = 300f
  private val h = 150f
  private val centerline = listOf(Pt(150f, 150f), Pt(150f, 0f))
  private val marker = LabelRect(136f, 122f, 164f, 150f)

  private fun resolve(reqs: List<Request>) =
    SchematicLabelLayout.resolve(reqs, w, h, centerline, centerlineClearance = 8f, obstacles = listOf(marker), gap = 3f)

  private fun crowded(): List<Request> =
    listOf(40f, 70f, 100f).flatMapIndexed { i, y ->
      listOf(
        Request("L$i", "n:left $i", 80f, 24f, listOf(Pt(150f, y), Pt(0f, y))),
        Request("R$i", "n:right $i", 80f, 24f, listOf(Pt(150f, y), Pt(300f, y))),
      )
    }

  @Test
  fun crowdedLabelsNeverOverlapEachOtherTheMainRoadOrTheCanvasEdge() {
    val res = resolve(crowded())
    val boxes = res.placed.map { it.second }
    assertTrue("something must be placed", boxes.size >= 2)
    assertEquals(6, res.placed.size + res.dropped.size)
    for (i in boxes.indices) {
      val b = boxes[i]
      assertTrue("inside canvas: $b", b.l >= 0f && b.t >= 0f && b.r <= w && b.b <= h)
      assertFalse("over centre line: $b", SchematicLabelLayout.hitsPolyline(centerline, b))
      assertFalse("over user marker: $b", b.intersects(marker))
      for (j in i + 1 until boxes.size) assertFalse("$b vs ${boxes[j]}", b.intersects(boxes[j]))
    }
  }

  @Test
  fun sameNameOnBothSidesGivesOneLabelOnTheLongerVisibleSide() {
    // Right side is far longer in raw metres, but mostly off-canvas: visible 150 px vs left 130 px.
    val left = Request("3A", "n:king st", 80f, 24f, listOf(Pt(150f, 60f), Pt(20f, 60f)))
    val right = Request("3B", "n:king st", 80f, 24f, listOf(Pt(150f, 60f), Pt(1000f, 60f)))
    val res = resolve(listOf(left, right))
    assertEquals(listOf("3B"), res.placed.map { it.first.id })
    assertTrue(res.dropped.isEmpty())

    // Raw length is huge but it leaves the canvas almost at once: the left side wins.
    val upAndOut = Request("3C", "n:king st", 80f, 24f, listOf(Pt(150f, 60f), Pt(160f, 60f), Pt(160f, -500f)))
    val left2 = Request("3D", "n:king st", 80f, 24f, listOf(Pt(150f, 60f), Pt(10f, 60f)))
    assertEquals(listOf("3D"), resolve(listOf(upAndOut, left2)).placed.map { it.first.id })
  }

  @Test
  fun chipLargerThanCanvasIsDroppedWithoutCrashing() {
    val huge = Request("9A", "n:huge", 400f, 24f, listOf(Pt(150f, 60f), Pt(0f, 60f)))
    val res = resolve(listOf(huge))
    assertTrue(res.placed.isEmpty())
    assertEquals(listOf("9A"), res.dropped)
  }

  @Test
  fun singlePointRequestIsPlacedBesideTheMainRoad() {
    val res = resolve(listOf(Request("#", "#", 24f, 24f, listOf(Pt(150f, 60f)))))
    val b = res.placed.single().second
    assertFalse(SchematicLabelLayout.hitsPolyline(centerline, b))
  }

  @Test
  fun resultDoesNotDependOnInputOrder() {
    val base = resolve(crowded()).placed
    val shuffled = resolve(crowded().shuffled(java.util.Random(7))).placed
    assertEquals(base, shuffled)
  }

  @Test
  fun segmentBoxIntersection() {
    val box = LabelRect(10f, 10f, 20f, 20f)
    assertTrue(SchematicLabelLayout.segmentHitsBox(Pt(0f, 15f), Pt(30f, 15f), box))
    assertTrue(SchematicLabelLayout.segmentHitsBox(Pt(12f, 12f), Pt(13f, 13f), box))
    assertFalse(SchematicLabelLayout.segmentHitsBox(Pt(0f, 0f), Pt(30f, 0f), box))
    assertFalse(SchematicLabelLayout.segmentHitsBox(Pt(0f, 25f), Pt(25f, 50f), box))
  }
}
