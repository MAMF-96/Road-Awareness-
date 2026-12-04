package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmNode
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/** Real OSM data (API, trimmed to highway ways) for Zamalek island (Nominatim polygon); bridges are its only gateways. */
class AreaExitsZamalekTest {
  companion object {
    private lateinit var analysis: AreaAnalysis

    private fun res(name: String) = AreaExitsZamalekTest::class.java.getResource("/$name")!!.readText().lines().filter { it.isNotBlank() }

    fun loadGraph(file: String): RoadGraph {
      val nodes = HashMap<Long, OsmNode>()
      val ways = HashMap<Long, OsmWay>()
      val nodeToWays = HashMap<Long, MutableList<Long>>()
      for (l in res(file)) {
        val f = l.split('\t')
        val tags = f.drop(if (f[0] == "W") 3 else 4).associate { it.substringBefore('=') to it.substringAfter('=') }
        val t =
          OsmTags(
            name = tags["name"], nameAr = tags["name:ar"], nameEn = tags["name:en"], ref = tags["ref"], oneway = tags["oneway"],
            junction = tags["junction"], highway = tags["highway"], service = tags["service"], bridge = tags["bridge"],
            tunnel = tags["tunnel"], layer = tags["layer"], access = tags["access"], barrier = tags["barrier"], noexit = tags["noexit"],
          )
        if (f[0] == "N") {
          val id = f[1].toLong()
          nodes[id] = OsmNode(id, GeoPoint(f[2].toDouble(), f[3].toDouble()), t)
          continue
        }
        val ids = ArrayList<Long>()
        val pts = ArrayList<GeoPoint>()
        for (n in f[2].split(';')) {
          val (id, la, lo) = n.split(',')
          ids += id.toLong()
          pts += GeoPoint(la.toDouble(), lo.toDouble())
        }
        val wid = f[1].toLong()
        ways[wid] = OsmWay(wid, ids, pts, t)
        for (i in ids.indices) nodes.putIfAbsent(ids[i], OsmNode(ids[i], pts[i]))
        for (id in ids.distinct()) nodeToWays.getOrPut(id) { mutableListOf() }.add(wid)
      }
      return RoadGraph(nodes, ways, nodeToWays, 0L, false)
    }

    @BeforeClass
    @JvmStatic
    fun load() {
      val ring = res("zamalek_polygon.txt").first().split(' ').map { it.split(',').let { (la, lo) -> GeoPoint(la.toDouble(), lo.toDouble()) } }
      analysis = runBlocking { AreaExitsAnalyzer.analyze(loadGraph("zamalek_roads.tsv"), PolygonArea(listOf(ring))) }
    }
  }

  private fun nm(e: AreaExit) = e.tags.nameAr ?: e.tags.name ?: e.tags.ref ?: "?"
  private val all get() = analysis.exits + analysis.entries

  @Test
  fun bridgesAreTheGateways() {
    val names = all.map(::nm)
    assertTrue(names.toString(), names.any { "15 مايو" in it })
    assertTrue(names.toString(), names.any { "قصر النيل" in it })
    assertTrue(names.toString(), names.any { "الجلاء" in it })
  }

  @Test
  fun bridgesAreOneExitPerRoadWithKinds() {
    assertTrue(all.toString(), all.size >= 8)
    assertEquals(all.size, all.map { it.id }.toSet().size)
    // Both carriageways of the 15 May bridge merge into one two-way exit per bank; its name never leaks to another road.
    val may = all.filter { "15 مايو" in nm(it) }
    assertTrue(may.size >= 2 && may.all { it.kind == ExitKind.BOTH })
    assertTrue(may.map { it.direction }.containsAll(listOf(Compass8.NE, Compass8.NW)))
    // Unnamed one-way ramps are named after the road they join and are exit-only.
    assertTrue(all.any { it.kind == ExitKind.EXIT && "26 يوليو" in nm(it) })
    // Oneway-in ramps are entries, never in the exit list.
    assertTrue(analysis.exits.none { it.kind == ExitKind.ENTRY })
  }

  @Test
  fun nothingIsFartherThanToleranceFromThePolygon() {
    val shape = analysis.shape
    for (e in all) assertTrue(nm(e), AreaShapes.outsideMeters(shape, e.point) <= 150.0)
    for (s in analysis.topSpots()) assertTrue(AreaShapes.outsideMeters(shape, s.point) <= AreaShapes.SPOT_OUTSIDE_TOL_M)
  }
}
