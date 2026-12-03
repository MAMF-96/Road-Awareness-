package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Untagged-roundabout fallback for tile-derived graphs (vector tiles carry no `junction` tag): a short
 * directed cycle of oneway ways that is roughly circular, turns one way and has >= 3 legs.
 * Used only when no way of the graph carries a roundabout tag. Pure; result cached per graph instance.
 */
internal object RoundaboutGeometry {
  private const val MIN_M = 40.0
  private const val MAX_M = 600.0
  private const val MAX_RADIUS_RATIO = 1.3
  private const val MIN_LEGS = 3
  private const val SAMPLE_M = 4.0
  private const val STEPS_PER_START = 1_500
  private const val STEPS_TOTAL = 200_000
  private val NON_DRIVING = setOf("footway", "path", "pedestrian", "steps", "cycleway", "corridor", "raceway", "bus_guideway", "construction")

  private class Edge(val to: Long, val wayId: Long, val len: Double)

  private class Cached(val graph: WeakReference<RoadGraph>, val ids: Set<Long>)

  @Volatile private var cache: Cached? = null

  fun ringWayIds(graph: RoadGraph): Set<Long> {
    cache?.let { if (it.graph.get() === graph) return it.ids }
    val ids = compute(graph)
    cache = Cached(WeakReference(graph), ids)
    return ids
  }

  private fun drivable(w: OsmWay): Boolean {
    val hw = w.tags.highway?.lowercase()?.trim() ?: return false
    return hw !in NON_DRIVING
  }

  private fun compute(graph: RoadGraph): Set<Long> {
    if (graph.ways.values.any(RoundaboutResolver::isTagRing)) return emptySet()
    val adj = HashMap<Long, MutableList<Edge>>()
    val hasIn = HashSet<Long>()
    for (w in graph.ways.values) {
      val dir = w.tags.effectiveOneway()
      if ((dir != "yes" && dir != "-1") || !drivable(w) || w.tags.highway!!.startsWith("motorway")) continue
      if (w.tags.bridge != null || w.tags.tunnel != null) continue
      val seq = if (dir == "-1") w.nodeIds.reversed() else w.nodeIds
      for (i in 0 until seq.size - 1) {
        val a = graph.nodes[seq[i]]?.point ?: continue
        val b = graph.nodes[seq[i + 1]]?.point ?: continue
        adj.getOrPut(seq[i]) { mutableListOf() } += Edge(seq[i + 1], w.id, GeoMath.haversineMeters(a, b))
        hasIn += seq[i + 1]
      }
    }
    val found = HashSet<Long>()
    var total = 0
    for ((s, out) in adj) {
      if (total >= STEPS_TOTAL) break
      if (s !in hasIn || out.all { it.wayId in found }) continue
      val sp = graph.nodes.getValue(s).point
      val path = ArrayList<Edge>()
      val onPath = hashSetOf(s)
      var steps = 0

      fun dfs(n: Long, dist: Double) {
        for (e in adj[n].orEmpty()) {
          if (++steps > STEPS_PER_START) return
          total++
          val nd = dist + e.len
          if (nd > MAX_M) continue
          path += e
          if (e.to == s) {
            if (nd >= MIN_M && looksLikeRing(graph, s, path)) path.forEach { found += it.wayId }
          } else if (e.to !in onPath && nd + GeoMath.haversineMeters(graph.nodes.getValue(e.to).point, sp) <= MAX_M) {
            onPath += e.to
            dfs(e.to, nd)
            onPath -= e.to
          }
          path.removeAt(path.lastIndex)
        }
      }
      dfs(s, 0.0)
    }
    return found
  }

  private fun looksLikeRing(graph: RoadGraph, start: Long, path: List<Edge>): Boolean {
    val nodeIds = listOf(start) + path.dropLast(1).map { it.to }
    val pts = nodeIds.map { graph.nodes.getValue(it).point }
    val wayIds = path.map { it.wayId }.toSet()
    // legs: distinct drivable ways touching the ring that are not part of it
    val legs = HashSet<Long>()
    for (n in nodeIds) for (wid in graph.nodeToWays[n].orEmpty()) {
      if (wid !in wayIds && graph.ways[wid]?.let(::drivable) == true) legs += wid
    }
    if (legs.size < MIN_LEGS) return false

    // consistent turn direction, total turning ~ 360 deg
    var sum = 0.0
    val turns = pts.indices.map { i ->
      val p = pts[(i + pts.size - 1) % pts.size]
      val q = pts[i]
      val r = pts[(i + 1) % pts.size]
      ((GeoMath.bearingDeg(q, r) - GeoMath.bearingDeg(p, q) + 540.0) % 360.0 - 180.0).also { sum += it }
    }
    if (abs(sum) !in 300.0..420.0 || turns.any { abs(it) >= 10.0 && it * sum < 0 }) return false

    // circularity: dense samples keep corner-only polygons (squares) from looking round
    val dense = ArrayList<GeoPoint>()
    for (i in pts.indices) {
      val a = pts[i]
      val b = pts[(i + 1) % pts.size]
      val n = ceil(GeoMath.haversineMeters(a, b) / SAMPLE_M).toInt().coerceAtLeast(1)
      for (k in 0 until n) dense += GeoPoint(a.lat + (b.lat - a.lat) * k / n, a.lon + (b.lon - a.lon) * k / n)
    }
    val c = GeoPoint(dense.sumOf { it.lat } / dense.size, dense.sumOf { it.lon } / dense.size)
    val d = dense.map { GeoMath.haversineMeters(it, c) }
    val min = d.min()
    return min > 0.0 && d.max() / min <= MAX_RADIUS_RATIO
  }
}
