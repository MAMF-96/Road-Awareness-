package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import kotlin.math.cos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real OSM fixtures (land districts, circle and polygon): an independent boundary-crossing scan must match the analyzer. */
class AreaExitsOracleTest {
  private val drivable =
    setOf("motorway", "motorway_link", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street", "trunk_link", "primary_link", "secondary_link", "tertiary_link")

  private fun key(t: OsmTags) = t.nameAr ?: t.nameEn ?: t.name ?: t.ref

  private fun check(file: String, shape: AreaShape, minNamed: Int) {
    val g = AreaExitsZamalekTest.loadGraph(file)
    val a = runBlocking { AreaExitsAnalyzer.analyze(g, shape) }
    val found = a.exits + a.entries
    var named = 0
    val expectedKeys = HashSet<String>()
    for (w in g.ways.values) {
      val t = w.tags
      if (t.highway !in drivable || t.bridge != null || t.tunnel != null || t.access in setOf("no", "private") || key(t) == null) continue
      val ow = t.effectiveOneway()
      for (i in 0 until w.points.size - 1) {
        val blocked = listOf(w.nodeIds[i], w.nodeIds[i + 1]).any { id ->
          g.nodes[id]?.tags?.let { n -> n.barrier in setOf("gate", "lift_gate", "swing_gate", "sliding_gate", "bollard", "block", "chain", "jersey_barrier") && n.access !in setOf("yes", "permissive", "designated", "destination") } == true
        }
        if (blocked) continue
        val u = shape.contains(w.points[i])
        if (u == shape.contains(w.points[i + 1])) continue
        val canOut = if (u) ow != "-1" else ow != "yes"
        val canIn = if (u) ow != "yes" else ow != "-1"
        val k = key(t)!!
        expectedKeys += k
        val near =
          found.filter {
            key(it.tags) == k &&
              minOf(GeoMath.haversineMeters(it.point, w.points[i]), GeoMath.haversineMeters(it.point, w.points[i + 1])) < 200.0
          }
        if (near.isEmpty()) println("MISSING $k ${w.id} ${t.highway} ow=${t.oneway} found=${found.size}")
        assertTrue("missing crossing of $k in $file", near.isNotEmpty())
        if (canOut && canIn) assertTrue("$k should be BOTH", near.any { it.kind == ExitKind.BOTH })
        else if (canOut) assertTrue("$k should leave", near.any { it.kind != ExitKind.ENTRY })
        else assertTrue("$k should be entry-capable", near.any { it.kind != ExitKind.EXIT })
        named++
      }
    }
    assertTrue("only $named named crossings in $file", named >= minNamed)
    // Different roads are never merged: every crossed road name has its own exit/entry.
    assertTrue(found.map { key(it.tags) }.toSet().containsAll(expectedKeys))

    println("$file crossings=$named exits=${a.exits.size} entries=${a.entries.size} roads=${expectedKeys.size}")
    for (e in found) println("  ${e.kind} ${e.direction} ${key(e.tags)} ${e.tags.highway}")
  }

  @Test
  fun korbaCircle() = check("korba_roads.tsv", CircleArea(GeoPoint(30.0885, 31.3225), 500.0), 4)

  @Test
  fun dokkiCircle() = check("dokki_roads.tsv", CircleArea(GeoPoint(30.0385, 31.2045), 450.0), 4)

  @Test
  fun dokkiPolygon() {
    val c = GeoPoint(30.0385, 31.2045)
    val dLat = 380.0 / 111_320.0
    val dLon = 380.0 / (111_320.0 * cos(Math.toRadians(c.lat)))
    val ring = listOf(GeoPoint(c.lat - dLat, c.lon - dLon), GeoPoint(c.lat - dLat, c.lon + dLon), GeoPoint(c.lat + dLat, c.lon + dLon * 0.6), GeoPoint(c.lat + dLat, c.lon - dLon))
    check("dokki_roads.tsv", PolygonArea(listOf(ring)), 4)
  }

  @Test
  fun downtownOnewayGridCircle() = check("downtown_roads.tsv", CircleArea(GeoPoint(30.0479, 31.2357), 400.0), 8)

  @Test
  fun downtownPolygon() {
    val c = GeoPoint(30.0479, 31.2357)
    val dLat = 350.0 / 111_320.0
    val dLon = 350.0 / (111_320.0 * cos(Math.toRadians(c.lat)))
    val ring = listOf(GeoPoint(c.lat - dLat, c.lon - dLon), GeoPoint(c.lat - dLat * 0.5, c.lon + dLon), GeoPoint(c.lat + dLat, c.lon + dLon), GeoPoint(c.lat + dLat, c.lon - dLon * 0.8))
    check("downtown_roads.tsv", PolygonArea(listOf(ring)), 8)
  }

  @Test
  fun fifthSettlementGatedCircle() = check("tagamoa_roads.tsv", CircleArea(GeoPoint(30.0220, 31.4710), 600.0), 3)

  @Test
  fun fifthSettlementPolygon() {
    val c = GeoPoint(30.0220, 31.4710)
    val dLat = 500.0 / 111_320.0
    val dLon = 600.0 / (111_320.0 * cos(Math.toRadians(c.lat)))
    check("tagamoa_roads.tsv", PolygonArea(listOf(listOf(GeoPoint(c.lat - dLat, c.lon - dLon), GeoPoint(c.lat - dLat, c.lon + dLon), GeoPoint(c.lat + dLat, c.lon + dLon), GeoPoint(c.lat + dLat, c.lon - dLon)))), 3)
  }
}
