package com.example

import com.example.data.local.JunctionLabelStore
import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JunctionLabelStoreTest {
  @get:Rule val tmp = TemporaryFolder()

  private val anchor = GeoPoint(30.0, 31.0)

  private fun rec(label: String = "FORK", ways: List<OsmWay> = emptyList(), t: Long = 1L) =
    JunctionLabelStore.record(t, anchor, 90.4, 11L, 22L, null, "T_JUNCTION", label, ways)

  private fun way(id: Long, vararg pts: GeoPoint) =
    OsmWay(id, pts.indices.map { it.toLong() }, pts.toList(), OsmTags(highway = "primary", oneway = "yes", name = "Main"))

  @Test
  fun `append then count and reload from disk`() {
    val f = File(tmp.root, "j.jsonl")
    val s = JunctionLabelStore(f)
    assertEquals(0, s.count())
    assertTrue(s.append(rec(t = 1)))
    assertTrue(s.append(rec(t = 2)))
    assertEquals(2, s.count())
    assertEquals(2, JunctionLabelStore(f).count())
    assertEquals(2, f.readLines().size)
  }

  @Test
  fun `record json shape`() {
    // 0.0003 deg lat ~ 33 m (kept); 0.01 deg ~ 1.1 km (clipped)
    val w = way(7, GeoPoint(30.0003, 31.0), GeoPoint(30.01, 31.0))
    val j = JSONObject(rec(ways = listOf(w)).toString())
    assertEquals(1, j.getInt("v"))
    assertEquals(30.0, j.getDouble("la"), 1e-9)
    assertEquals(90, j.getInt("hd"))
    assertEquals(11L, j.getLong("an"))
    assertEquals(22L, j.getLong("cw"))
    assertTrue(j.isNull("bw"))
    assertEquals("T_JUNCTION", j.getString("pred"))
    assertEquals("FORK", j.getString("label"))
    val jw = j.getJSONArray("ways").getJSONObject(0)
    assertEquals(7L, jw.getLong("id"))
    assertEquals("primary", jw.getString("hw"))
    assertEquals("yes", jw.getString("ow"))
    assertEquals("Main", jw.getString("nm"))
    assertEquals(1, jw.getJSONArray("p").length())
    assertEquals(30.0003, jw.getJSONArray("p").getJSONArray(0).getDouble(0), 1e-9)
    // nothing personal beyond the junction itself
    assertEquals(setOf("v", "t", "la", "lo", "hd", "an", "cw", "bw", "pred", "label", "ways"), j.keys().asSequence().toSet())
  }

  @Test
  fun `cap drops oldest lines`() {
    val f = File(tmp.root, "j.jsonl")
    val one = rec(t = 0).toString().length + 1L
    val s = JunctionLabelStore(f, maxBytes = one * 10)
    for (i in 1..30) s.append(rec(t = i.toLong()))
    assertTrue(f.length() <= one * 10 + 8)
    val lines = f.readLines()
    assertEquals(lines.size, s.count())
    assertEquals(30L, JSONObject(lines.last()).getLong("t"))
    assertTrue(JSONObject(lines.first()).getLong("t") > 1L)
  }

  @Test
  fun `clear removes file and resets count`() {
    val f = File(tmp.root, "j.jsonl")
    val s = JunctionLabelStore(f)
    s.append(rec())
    s.clear()
    assertEquals(0, s.count())
    assertFalse(f.exists())
    assertTrue(s.append(rec()))
    assertEquals(1, s.count())
  }
}
