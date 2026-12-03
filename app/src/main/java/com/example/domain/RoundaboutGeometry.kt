package com.example.domain

import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Untagged-roundabout fallback for tile-derived graphs (vector tiles carry no `junction` tag): a short
 * directed cycle of oneway ways (any convex-ish shape: circle, oval, rounded rectangle) that turns one way
 * ~360 deg without sharp corners, spans <= 300 m, has >= 3 legs and a leg at least every 120 m of ring.
 * Runs on every graph (tagged rings keep priority via isTagRing). Pure; result cached per graph instance.
 */
internal object RoundaboutGeometry {
  private const val MIN_M = 40.0
  private const val MAX_M = 1_500.0 // DFS bound = named-ring perimeter cap
  private const val MAX_PERIMETER_M = 900.0
  private const val MAX_DIAMETER_M = 300.0
  private const val MAX_NODE_TURN_DEG = 75.0
  private const val MAX_LEG_GAP_M = 120.0
  private const val NAMED_MAX_DIAMETER_M = 500.0
  private const val NAMED_MAX_NODE_TURN_DEG = 110.0
  private const val NAMED_MAX_LEG_GAP_M = 250.0
  private val SQUARE_NAME = Regex("ميدان|midan|maidan|square", RegexOption.IGNORE_CASE)
  private const val MIN_LEGS = 3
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
          } else if (e.to !in onPath && GeoMath.haversineMeters(graph.nodes.getValue(e.to).point, sp) <= NAMED_MAX_DIAMETER_M) {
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

    // consistent turn direction, total turning ~ 360 deg; shape-agnostic (circles, ovals, rounded rectangles)
    var sum = 0.0
    val turns = pts.indices.map { i ->
      val p = pts[(i + pts.size - 1) % pts.size]
      val q = pts[i]
      val r = pts[(i + 1) % pts.size]
      ((GeoMath.bearingDeg(q, r) - GeoMath.bearingDeg(p, q) + 540.0) % 360.0 - 180.0).also { sum += it }
    }
    if (abs(sum) !in 300.0..420.0 || turns.any { abs(it) >= 10.0 && it * sum < 0 }) return false
    // Name signal: ring ways called ميدان/Midan/Maidan/Square, or all one shared name, are a plaza even when
    // rectangular/large; unnamed rings must be rounded (a 90-degree corner node is a city block), <= 300 m.
    val ringTags = path.map { it.wayId }.distinct().map { graph.ways.getValue(it).tags }
    fun names(t: com.example.data.model.OsmTags) = listOfNotNull(t.name, t.nameAr, t.nameEn)
    val shared = ringTags.map { it.name?.trim() }.distinct().singleOrNull()?.takeIf { it.isNotEmpty() }
    // shared name only counts when it does not continue on a non-ring way at the ring nodes (else: through-street block loop)
    val continues = shared != null && nodeIds.any { n ->
      graph.nodeToWays[n].orEmpty().any { it !in wayIds && graph.ways[it]?.tags?.name?.trim() == shared }
    }
    val named = ringTags.any { t -> names(t).any { SQUARE_NAME.containsMatchIn(it) } } || (shared != null && !continues)
    val perimeter = path.sumOf { it.len }
    if (!named && perimeter > MAX_PERIMETER_M) return false
    if (turns.any { abs(it) > if (named) NAMED_MAX_NODE_TURN_DEG else MAX_NODE_TURN_DEG }) return false
    val diameter = pts.maxOf { a -> pts.maxOf { b -> GeoMath.haversineMeters(a, b) } }
    if (diameter > if (named) NAMED_MAX_DIAMETER_M else MAX_DIAMETER_M) return false

    // leg density: a junction has legs along its whole ring; a block loop has them only at far-apart corners
    val cum = DoubleArray(pts.size + 1)
    for (i in pts.indices) cum[i + 1] = cum[i] + path[i].len
    val at = nodeIds.indices.filter { i -> graph.nodeToWays[nodeIds[i]].orEmpty().any { it !in wayIds && graph.ways[it]?.let(::drivable) == true } }
    val gaps = at.mapIndexed { k, i -> if (k + 1 < at.size) cum[at[k + 1]] - cum[i] else cum[pts.size] - cum[i] + cum[at[0]] }
    return gaps.max() <= if (named) NAMED_MAX_LEG_GAP_M else MAX_LEG_GAP_M
  }
}
