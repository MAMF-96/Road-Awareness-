package com.example.domain

import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.OsmWay
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode

data class RoundaboutExit(
  /** 1-based, counted from the entry point in driving direction. */
  val ordinal: Int,
  val ringNodeId: Long,
  /** Position of [ringNodeId] in [RoundaboutOverview.ringNodeIds] (the entry node's own exits come last). */
  val ringIndex: Int,
  val wayId: Long,
  val labelPoint: GeoPoint,
  val name: BilingualName?,
)

data class RoundaboutOverview(
  /** Smallest ring way id: stable cache key. */
  val id: Long,
  val ringWayIds: Set<Long>,
  /** Ring nodes in driving order starting at [entryNodeId]. */
  val ringNodeIds: List<Long>,
  val ringPoints: List<GeoPoint>,
  val center: GeoPoint,
  val name: BilingualName?,
  val entryNodeId: Long,
  val exits: List<RoundaboutExit>,
)

/** Resolves a whole roundabout (all ring ways + all exits) in one pass. Pure: no Android, no I/O. */
object RoundaboutResolver {
  private val NON_DRIVING = setOf("footway", "path", "pedestrian", "steps", "cycleway", "corridor", "raceway", "bus_guideway")
  private val IGNORED_SERVICES = setOf("driveway", "parking_aisle", "drive-through")
  private const val LABEL_ALONG_M = 25.0
  private const val NAME_FOLLOW_M = 150.0
  private const val NAME_FOLLOW_HOPS = 3
  private const val ARC_MAX_M = 800.0
  private val SQUARE_NAME = Regex("ميدان|midan|maidan|square", RegexOption.IGNORE_CASE)

  private fun normAr(s: String): String =
    s.trim().lowercase()
      .replace(Regex("[\u064B-\u0652\u0640]"), "")
      .replace(Regex("[أإآٱ]"), "ا")
      .replace('ة', 'ه')
      .replace('ى', 'ي')

  private fun names(w: OsmWay): List<String> = listOfNotNull(w.tags.name, w.tags.nameAr, w.tags.nameEn).filter { it.isNotBlank() }

  /**
   * Square drawn as an OPEN oneway arc (no closed ring): a oneway way named ميدان/Midan/Maidan/Square.
   * Two-way streets with such a name are NOT arcs: there is no single travel direction to order exits
   * by, and ميدان is also commonly part of ordinary two-way street names.
   */
  fun isSquareArc(w: OsmWay): Boolean {
    val dir = w.tags.effectiveOneway()
    if (dir != "yes" && dir != "-1") return false
    if (!navigable(w, TravelMode.DRIVING) || w.tags.highway?.lowercase()?.trim()?.startsWith("motorway") == true) return false
    return names(w).any { SQUARE_NAME.containsMatchIn(normAr(it)) }
  }

  private fun isArcOnly(graph: RoadGraph, w: OsmWay): Boolean =
    isSquareArc(w) && !isTagRing(w) && w.id !in RoundaboutGeometry.ringWayIds(graph)

  private fun sameSquare(a: OsmWay, b: OsmWay): Boolean {
    val bn = names(b).map(::normAr)
    return names(a).map(::normAr).any { it in bn }
  }

  fun isTagRing(w: OsmWay): Boolean = w.tags.junction?.lowercase()?.trim().let { it == "roundabout" || it == "circular" }

  /** Tagged ring, or (tile graphs without any junction tag) a ring found by geometry. */
  fun isRingWay(graph: RoadGraph, w: OsmWay): Boolean = isTagRing(w) || w.id in RoundaboutGeometry.ringWayIds(graph) || isSquareArc(w)

  fun ringWayAtNode(graph: RoadGraph, nodeId: Long): OsmWay? =
    graph.nodeToWays[nodeId].orEmpty().mapNotNull { graph.ways[it] }.firstOrNull { isRingWay(graph, it) }

  private fun navigable(w: OsmWay, mode: TravelMode): Boolean {
    val hw = w.tags.highway?.lowercase()?.trim() ?: return false
    if (hw == "construction" || w.tags.access?.lowercase()?.trim() == "no") return false
    if (mode != TravelMode.DRIVING) return true
    if (hw in NON_DRIVING) return false
    return !(hw == "service" && w.tags.service?.lowercase()?.trim() in IGNORED_SERVICES)
  }

  private fun nameOf(w: OsmWay): BilingualName? = BilingualName.fromOsmTags(w.tags).takeIf { it.hasAny }

  private fun pathLength(pts: List<GeoPoint>): Double = pts.zipWithNext().sumOf { (a, b) -> GeoMath.haversineMeters(a, b) }

  /** [entryNodeId] (else the ring node nearest [entryPoint]) is where exit ordinals start counting. */
  fun resolve(
    graph: RoadGraph,
    seed: OsmWay,
    mode: TravelMode,
    entryNodeId: Long? = null,
    entryPoint: GeoPoint? = null,
  ): RoundaboutOverview? {
    if (!isRingWay(graph, seed)) return null
    val arc = isArcOnly(graph, seed)
    // 1) every connected ring way (closed or split into several): flood over shared nodes.
    val ring = LinkedHashMap<Long, OsmWay>()
    val queue = ArrayDeque<OsmWay>()
    ring[seed.id] = seed
    queue.add(seed)
    while (queue.isNotEmpty()) {
      for (nid in queue.removeFirst().nodeIds) {
        for (wid in graph.nodeToWays[nid].orEmpty()) {
          val w = graph.ways[wid] ?: continue
          if (wid !in ring && isRingWay(graph, w) && isArcOnly(graph, w) == arc && (!arc || sameSquare(seed, w))) {
            ring[wid] = w
            queue.add(w)
          }
        }
      }
    }
    // 2) successor map in driving direction. shortcut: oneway=no ring ways are walked as drawn.
    val next = HashMap<Long, MutableList<Long>>()
    val allNodes = LinkedHashSet<Long>()
    for (w in ring.values) {
      val seq = if (w.tags.effectiveOneway() == "-1") w.nodeIds.reversed() else w.nodeIds
      for (n in seq) if (graph.nodes.containsKey(n)) allNodes += n
      for (i in 0 until seq.size - 1) next.getOrPut(seq[i]) { mutableListOf() } += seq[i + 1]
    }
    if (allNodes.isEmpty()) return null
    val start =
      entryNodeId?.takeIf { it in allNodes }
        ?: entryPoint?.let { p -> allNodes.minByOrNull { n -> GeoMath.haversineMeters(graph.nodes.getValue(n).point, p) } }
        ?: allNodes.first()
    val order = ArrayList<Long>()
    val seen = HashSet<Long>()
    var cur: Long? = start
    while (cur != null && seen.add(cur)) {
      order += cur
      cur = next[cur]?.firstOrNull { it !in seen && it in allNodes }
    }
    if (arc) {
      // open arc: keep only the chain ahead of the entry, capped at ARC_MAX_M of travel.
      var cum = 0.0
      var keep = order.size
      for (i in 1 until order.size) {
        cum += GeoMath.haversineMeters(graph.nodes.getValue(order[i - 1]).point, graph.nodes.getValue(order[i]).point)
        if (cum > ARC_MAX_M) {
          keep = i
          break
        }
      }
      while (order.size > keep) order.removeAt(order.lastIndex)
      allNodes.retainAll(order.toSet())
      ring.entries.removeAll { e -> e.value.nodeIds.none { it in allNodes } }
    } else {
      for (n in allNodes) if (seen.add(n)) order += n // incomplete ring: keep stray nodes' exits
    }

    // 3) exits; the entry node is visited last so ordinals count from the entry.
    val visit = if (arc) order.indices.toList() else order.indices.drop(1) + 0
    val exits = ArrayList<RoundaboutExit>()
    for (ringIdx in visit) {
      val node = order[ringIdx]
      val sortedWays = graph.nodeToWays[node].orEmpty().sorted()
      for (wid in sortedWays) {
        val w = graph.ways[wid] ?: continue
        if (isRingWay(graph, w) || !navigable(w, mode)) continue
        val oneway = if (mode == TravelMode.DRIVING) w.tags.effectiveOneway() else "no"
        // Two-way street at the entry node is the entry leg itself, not an exit.
        if (ringIdx == 0 && oneway != "yes" && oneway != "-1") continue
        for (idx in w.nodeIds.indices) {
          if (w.nodeIds[idx] != node) continue
          if (idx < w.nodeIds.lastIndex && oneway != "-1") exits += buildExit(graph, w, idx, true, node, ringIdx, mode)
          if (idx > 0 && oneway != "yes") exits += buildExit(graph, w, idx, false, node, ringIdx, mode)
        }
      }
    }
    val numbered = exits.mapIndexed { i, e -> e.copy(ordinal = i + 1) }

    // 4) name: seed way, then a named ring node (place/square), then the most common ring-way name.
    val name =
      nameOf(seed)
        ?: allNodes.firstNotNullOfOrNull { n -> BilingualName.fromOsmTags(graph.nodes.getValue(n).tags).takeIf { it.hasAny } }
        ?: ring.values.mapNotNull(::nameOf).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val pts = order.map { graph.nodes.getValue(it).point }
    return RoundaboutOverview(
      id = ring.keys.min(),
      ringWayIds = ring.keys.toSet(),
      ringNodeIds = order,
      ringPoints = pts,
      center = if (arc) midpoint(pts) else GeoPoint(pts.sumOf { it.lat } / pts.size, pts.sumOf { it.lon } / pts.size),
      name = name,
      entryNodeId = start,
      exits = numbered,
    )
  }

  /** Point halfway along the polyline (an arc's centroid can fall off the road). */
  private fun midpoint(pts: List<GeoPoint>): GeoPoint {
    var half = pathLength(pts) / 2
    for ((a, b) in pts.zipWithNext()) {
      val d = GeoMath.haversineMeters(a, b)
      if (d >= half && d > 0) return GeoPoint(a.lat + (b.lat - a.lat) * half / d, a.lon + (b.lon - a.lon) * half / d)
      half -= d
    }
    return pts.last()
  }

  private fun buildExit(graph: RoadGraph, w: OsmWay, idx: Int, forward: Boolean, node: Long, ringIdx: Int, mode: TravelMode): RoundaboutExit {
    val path = if (forward) w.points.subList(idx, w.points.size) else w.points.subList(0, idx + 1).reversed()
    var label = path.last()
    var cum = 0.0
    for (i in 1 until path.size) {
      cum += GeoMath.haversineMeters(path[i - 1], path[i])
      if (cum >= LABEL_ALONG_M) {
        label = path[i]
        break
      }
    }
    val endNode = if (forward) w.nodeIds.last() else w.nodeIds.first()
    val name = nameOf(w) ?: followName(graph, w.id, endNode, pathLength(path), mode, NAME_FOLLOW_HOPS)
    return RoundaboutExit(0, node, ringIdx, w.id, label, name)
  }

  /** Unnamed exit: look a little further down the road for a named continuation. */
  private fun followName(graph: RoadGraph, fromWayId: Long, node: Long, walkedM: Double, mode: TravelMode, hops: Int): BilingualName? {
    if (hops == 0 || walkedM > NAME_FOLLOW_M) return null
    val cands =
      graph.nodeToWays[node].orEmpty().sorted().mapNotNull { graph.ways[it] }
        .filter { it.id != fromWayId && !isRingWay(graph, it) && navigable(it, mode) }
    cands.firstNotNullOfOrNull(::nameOf)?.let { return it }
    for (c in cands) {
      val far = if (c.nodeIds.first() == node) c.nodeIds.last() else c.nodeIds.first()
      followName(graph, c.id, far, walkedM + pathLength(c.points), mode, hops - 1)?.let { return it }
    }
    return null
  }
}

/**
 * Keeps one [RoundaboutOverview] stable while the car is on (or just left / about to enter) the ring,
 * so alternating map-match samples never make it flicker.
 */
class RoundaboutTracker(
  private val holdMs: Long = 4_000L,
  private val holdMeters: Double = 30.0,
) {
  var current: RoundaboutOverview? = null
    private set

  /** Exits already driven past (monotonic while the same ring stays current). */
  var passedExits: Int = 0
    private set
  private var lastEvidenceMs = 0L
  private var graphRef: RoadGraph? = null

  fun reset() {
    current = null
    passedExits = 0
    graphRef = null
  }

  /** [aheadAnchorNodeId] = ring node of a ROUNDABOUT feature in the lookahead (entry about to happen). */
  fun update(
    graph: RoadGraph,
    matchedWayId: Long?,
    point: GeoPoint?,
    aheadAnchorNodeId: Long?,
    mode: TravelMode,
    nowMs: Long,
  ): RoundaboutOverview? {
    val wayId = matchedWayId?.let { graph.wayAliases[it] ?: it }
    val matchedRing = wayId?.let { graph.ways[it] }?.takeIf { RoundaboutResolver.isRingWay(graph, it) }
    var cur = current
    if (cur != null) {
      val onCur = wayId != null && wayId in cur.ringWayIds
      val aheadCur = aheadAnchorNodeId != null && aheadAnchorNodeId in cur.ringNodeIds
      if (onCur || aheadCur) lastEvidenceMs = nowMs
      val near = point != null && cur.ringPoints.any { GeoMath.haversineMeters(it, point) <= holdMeters }
      if (matchedRing != null && !onCur) {
        // Matched onto a different ring: handled below by re-resolving.
      } else if (!onCur && !aheadCur && !near && nowMs - lastEvidenceMs > holdMs) {
        reset()
        cur = null
      }
    }
    if (cur != null && graphRef !== graph) {
      // New map data: refresh ring/exits but keep the entry node so ordinals do not shift.
      graphRef = graph
      val seed = cur.ringWayIds.firstNotNullOfOrNull { graph.ways[it] }
      val fresh = seed?.let { RoundaboutResolver.resolve(graph, it, mode, cur!!.entryNodeId) }
      if (fresh != null && fresh.id == cur.id) {
        current = fresh
        cur = fresh
      }
    }
    val seed =
      when {
        matchedRing != null && (cur == null || matchedRing.id !in cur.ringWayIds) -> matchedRing
        cur == null -> aheadAnchorNodeId?.let { RoundaboutResolver.ringWayAtNode(graph, it) }
        else -> null
      }
    if (seed != null) {
      RoundaboutResolver.resolve(graph, seed, mode, aheadAnchorNodeId, point)?.let {
        current = it
        cur = it
        passedExits = 0
        lastEvidenceMs = nowMs
        graphRef = graph
      }
    }
    val c = cur
    if (c != null && point != null && wayId != null && wayId in c.ringWayIds) {
      val nearestIdx = c.ringPoints.indices.minByOrNull { GeoMath.haversineMeters(c.ringPoints[it], point) } ?: 0
      passedExits = maxOf(passedExits, c.exits.count { it.ringIndex in 1 until nearestIdx })
    }
    return current
  }
}
