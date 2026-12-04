package com.example.domain

import com.example.data.model.GeoPoint
import com.example.data.model.OsmTags
import com.example.data.model.RoadGraph
import java.util.PriorityQueue
import kotlin.coroutines.coroutineContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.ensureActive

/** Area exits: finds the roads out of a circle and the best places to wait (pure Kotlin, no Android). */
enum class Compass8 {
  N, NE, E, SE, S, SW, W, NW;

  companion object {
    fun of(bearingDeg: Double): Compass8 = entries[(((bearingDeg % 360.0) + 360.0) / 45.0).roundToInt() % 8]
  }
}

/** Undirected axis of a road; [index] 0 = N-S, 1 = NE-SW, 2 = E-W, 3 = NW-SE. */
enum class RoadAxis { N_S, NE_SW, E_W, NW_SE }

data class AreaMainRoad(
  val key: String,
  val tags: OsmTags,
  val highway: String,
  val axis: RoadAxis,
  val lines: List<List<GeoPoint>> = emptyList(),
)

data class AreaExit(
  val id: Int,
  val key: String,
  val tags: OsmTags,
  val point: GeoPoint,
  val direction: Compass8,
  val bearingDeg: Double,
  /** Main road this exit reaches (its own road when it is one), null when none is known. */
  val leadsTo: AreaMainRoad?,
  internal val targetArcs: List<Int>,
  /** Reaching it from the best spot needs a U-turn (see [uTurnPoint]). */
  val needsUTurn: Boolean = false,
  val uTurnPoint: GeoPoint? = null,
  /** The street beyond this exit dead-ends (tagged turning circle / noexit). */
  val deadEnd: Boolean = false,
  val kind: ExitKind = ExitKind.EXIT,
)

/** EXIT = traffic can only leave, ENTRY = only enter (oneway inbound), BOTH = two-way or both carriageways. */
enum class ExitKind { EXIT, ENTRY, BOTH }

data class AreaSpot(
  val rank: Int,
  val point: GeoPoint,
  /** Mean drive distance to all exits, or the drive distance to the selected exit. */
  val scoreMeters: Double,
  val exit: AreaExit,
  val driveMeters: Double,
  val walkMeters: Double,
  /** Bearing the parked car should face so it can leave without a U-turn. */
  val headingDeg: Double = 0.0,
)

data class SpotCandidate(
  val point: GeoPoint,
  val walkMeters: Double,
  val driveToExit: DoubleArray,
  /** Bearing of the street's digitised direction here; [faceFwd] per exit says which way to face. */
  val bearingFwd: Double = 0.0,
  val faceFwd: BooleanArray = BooleanArray(0),
  internal val seedArcs: IntArray = IntArray(0),
  internal val seedCosts: DoubleArray = DoubleArray(0),
) {
  fun headingTo(exitIdx: Int): Double = if (faceFwd.getOrElse(exitIdx) { true }) bearingFwd else (bearingFwd + 180.0) % 360.0
}

data class AreaAnalysis(
  val shape: AreaShape,
  val mainRoads: List<AreaMainRoad>,
  val exits: List<AreaExit>,
  val candidates: List<SpotCandidate>,
  /** Dead-end street pieces inside the area (drawn muted). */
  val deadEnds: List<List<GeoPoint>> = emptyList(),
  /** Entry-only crossings (inbound oneways, bridge ramps into the area); not targets for parking spots. */
  val entries: List<AreaExit> = emptyList(),
) {
  val center: GeoPoint get() = shape.center

  /** Top spots, at least [MIN_SPOT_SPACING_M] apart; re-ranks for [selectedExitId] when it is not null. */
  fun topSpots(selectedExitId: Int? = null, count: Int = 3): List<AreaSpot> {
    val selIdx = selectedExitId?.let { id -> exits.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val scored = ArrayList<AreaSpot>()
    for (c in candidates) {
      if (AreaShapes.outsideMeters(shape, c.point) > AreaShapes.SPOT_OUTSIDE_TOL_M) continue
      val reach = c.driveToExit.indices.filter { c.driveToExit[it].isFinite() }
      if (reach.isEmpty()) continue
      val spot =
        if (selIdx != null) {
          val d = c.driveToExit[selIdx]
          if (!d.isFinite()) continue
          AreaSpot(0, c.point, d, exits[selIdx], d, c.walkMeters, c.headingTo(selIdx))
        } else {
          val best = reach.minBy { c.driveToExit[it] }
          AreaSpot(0, c.point, reach.sumOf { c.driveToExit[it] } / reach.size, exits[best], c.driveToExit[best], c.walkMeters, c.headingTo(best))
        }
      scored += spot
    }
    val picked = ArrayList<AreaSpot>()
    for (s in scored.sortedWith(compareBy<AreaSpot>({ it.scoreMeters }, { it.walkMeters }))) {
      if (picked.none { GeoMath.haversineMeters(it.point, s.point) < MIN_SPOT_SPACING_M }) {
        picked += s.copy(rank = picked.size + 1)
        if (picked.size == count) break
      }
    }
    return picked
  }

  companion object {
    const val MIN_SPOT_SPACING_M = 60.0
  }
}

object AreaExitsAnalyzer {
  const val SPOT_STEP_M = 30.0
  const val MIN_JUNCTION_GAP_M = 20.0
  const val TURN_PENALTY_M = 25.0
  const val TURN_PENALTY_ANGLE_DEG = 60.0
  const val MAX_CANDIDATES = 120
  const val MAX_EXITS = 64
  /** Crossings of one named road closer than this are one exit. */
  const val MERGE_M = 80.0
  const val UTURN_PENALTY_M = 50.0
  const val UTURN_RADIUS_M = 80.0
  /** A U-turn is announced when it saves at least this much (or the exit is unreachable without one). */
  const val UTURN_SAVING_M = 300.0
  private const val UTURN_GRID_DEG = 0.002

  private val MAIN = setOf("motorway", "trunk", "primary", "secondary", "tertiary")
  private val DRIVABLE =
    setOf(
      "motorway", "motorway_link", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "service", "living_street",
      "trunk_link", "primary_link", "secondary_link", "tertiary_link",
    )
  private val WAIT = setOf("residential", "unclassified", "service", "living_street", "tertiary")
  private val MAIN_RANK = mapOf("motorway" to 5, "trunk" to 4, "primary" to 3, "secondary" to 2, "tertiary" to 1)

  // shortcut: no landuse data, so "compound" = a hard barrier (gate/bollard...) not tagged open; upgrade by fetching landuse=* polygons.
  private val HARD_BARRIERS = setOf("gate", "lift_gate", "swing_gate", "sliding_gate", "bollard", "block", "chain", "jersey_barrier")
  private val OPEN_ACCESS = setOf("yes", "permissive", "designated", "destination")

  private fun isBlocked(t: OsmTags?): Boolean {
    val b = t?.barrier?.lowercase() ?: return false
    return b in HARD_BARRIERS && t?.access?.lowercase() !in OPEN_ACCESS
  }

  private fun isTurningEnd(t: OsmTags?): Boolean =
    t?.highway?.lowercase() in setOf("turning_circle", "turning_loop") || t?.noexit?.lowercase() == "yes"

  private fun isDrivable(t: OsmTags): Boolean {
    val hw = t.highway?.lowercase() ?: return false
    if (hw !in DRIVABLE) return false
    val acc = t.access?.lowercase()
    if (acc == "no" || acc == "private") return false
    return t.service?.lowercase() !in setOf("parking_aisle", "driveway", "drive-through")
  }

  private fun isStructure(t: OsmTags): Boolean =
    (t.bridge != null && t.bridge != "no") || (t.tunnel != null && t.tunnel != "no")

  private fun nameKey(t: OsmTags): String =
    t.nameAr ?: t.nameEn ?: t.name ?: t.ref ?: "#${t.highway}"

  private class Arc(val from: Int, val to: Int, val len: Double, val bearing: Double, val way: Int)

  suspend fun analyze(graph: RoadGraph, center: GeoPoint, radiusMeters: Double): AreaAnalysis =
    analyze(graph, CircleArea(center, radiusMeters))

  suspend fun analyze(graph: RoadGraph, shape: AreaShape): AreaAnalysis {
    val ways = graph.ways.values.toList()
    val center = shape.center
    fun inside(p: GeoPoint) = shape.contains(p)

    // Node index + junction degree (distinct ways per node, any road type: a footway crossing is still a junction).
    val nodeIdx = HashMap<Long, Int>()
    val nodePts = ArrayList<GeoPoint>()
    val nodeIds = ArrayList<Long>()
    val nodeWayCount = HashMap<Long, Int>()
    for (w in ways) {
      for (id in w.nodeIds.distinct()) nodeWayCount[id] = (nodeWayCount[id] ?: 0) + 1
    }
    fun idxOf(id: Long, p: GeoPoint): Int =
      nodeIdx.getOrPut(id) { nodePts.add(p); nodeIds.add(id); nodePts.size - 1 }

    // Directed arcs, one per polyline segment and legal direction.
    val arcs = ArrayList<Arc>()
    val fwdArc = HashMap<Int, IntArray>()
    val bwdArc = HashMap<Int, IntArray>()
    val nodeOnMain = HashMap<Int, AreaMainRoad>()
    val drivableWays = ArrayList<Int>()
    for ((wi, w) in ways.withIndex()) {
      if (!isDrivable(w.tags) || w.nodeIds.size < 2 || w.points.size != w.nodeIds.size) continue
      drivableWays += wi
      val ow = w.tags.effectiveOneway()
      val n = w.nodeIds.size
      val f = IntArray(n - 1) { -1 }
      val b = IntArray(n - 1) { -1 }
      for (i in 0 until n - 1) {
        val a = idxOf(w.nodeIds[i], w.points[i])
        val c = idxOf(w.nodeIds[i + 1], w.points[i + 1])
        if (a == c) continue
        val len = GeoMath.haversineMeters(w.points[i], w.points[i + 1])
        // A closed gate/bollard cuts the street: no arc touches it, so spots behind it reach no exit.
        val cut = isBlocked(graph.nodes[w.nodeIds[i]]?.tags) || isBlocked(graph.nodes[w.nodeIds[i + 1]]?.tags)
        if (cut) continue
        if (ow != "-1") {
          f[i] = arcs.size
          arcs += Arc(a, c, len, GeoMath.bearingDeg(w.points[i], w.points[i + 1]), wi)
        }
        if (ow != "yes") {
          b[i] = arcs.size
          arcs += Arc(c, a, len, GeoMath.bearingDeg(w.points[i + 1], w.points[i]), wi)
        }
      }
      fwdArc[wi] = f
      bwdArc[wi] = b
    }

    // Undirected street graph (links only where an arc exists) for dead-end detection.
    val nbr = Array(nodePts.size) { HashSet<Int>(3) }
    for (a in arcs) {
      nbr[a.from].add(a.to)
      nbr[a.to].add(a.from)
    }
    // Follows degree-2 nodes from [from] (arrived from [via]); returns the dead-end node, or null at a junction.
    fun terminalOf(from: Int, via: Int): Int? {
      var prev = via
      var cur = from
      repeat(1000) {
        val nb = nbr[cur]
        if (nb.size == 1) return cur
        if (nb.size != 2) return null
        val nxt = nb.first { it != prev }
        prev = cur
        cur = nxt
      }
      return null
    }
    // Dead-end street piece = a chain ending (inside the area) at a node with no other way on.
    fun isDeadSegment(a: Int, c: Int): Boolean =
      (terminalOf(c, a)?.let { inside(nodePts[it]) } == true) || (terminalOf(a, c)?.let { inside(nodePts[it]) } == true)
    val deadSegs = HashMap<Int, BooleanArray>()
    val deadLines = ArrayList<List<GeoPoint>>()
    for (wi in drivableWays) {
      val w = ways[wi]
      val dead = BooleanArray(w.points.size - 1) { i -> nodeIdx[w.nodeIds[i]]!!.let { a -> nodeIdx[w.nodeIds[i + 1]]!!.let { c -> a != c && isDeadSegment(a, c) } } }
      deadSegs[wi] = dead
      var run: ArrayList<GeoPoint>? = null
      for (i in dead.indices) {
        if (dead[i] && (inside(w.points[i]) || inside(w.points[i + 1]))) {
          val r = run ?: arrayListOf(w.points[i]).also { run = it }
          r.add(w.points[i + 1])
        } else {
          run?.let { deadLines += it }
          run = null
        }
      }
      run?.let { deadLines += it }
    }

    // Main roads touching the circle, grouped by name.
    val groups = LinkedHashMap<String, MutableList<Int>>()
    for ((wi, w) in ways.withIndex()) {
      val hw = w.tags.highway?.lowercase() ?: continue
      if (hw !in MAIN || w.points.none(::inside)) continue
      groups.getOrPut(nameKey(w.tags)) { mutableListOf() }.add(wi)
    }
    val mainRoads = ArrayList<AreaMainRoad>()
    for ((key, wis) in groups) {
      val top = wis.maxBy { MAIN_RANK[ways[it].tags.highway?.lowercase()] ?: 0 }
      var sx = 0.0
      var sy = 0.0
      for (wi in wis) {
        val pts = ways[wi].points
        for (i in 0 until pts.size - 1) {
          if (!inside(pts[i]) && !inside(pts[i + 1])) continue
          val len = GeoMath.haversineMeters(pts[i], pts[i + 1])
          val th = Math.toRadians(GeoMath.bearingDeg(pts[i], pts[i + 1]))
          sx += len * cos(2 * th)
          sy += len * sin(2 * th)
        }
      }
      val axisDeg = (Math.toDegrees(atan2(sy, sx)) / 2.0 + 180.0) % 180.0
      val axis = RoadAxis.entries[(axisDeg / 45.0).roundToInt() % 4]
      val road = AreaMainRoad(key, ways[top].tags, ways[top].tags.highway!!.lowercase(), axis, wis.map { ways[it].points })
      mainRoads += road
      for (wi in wis) for (id in ways[wi].nodeIds) nodeIdx[id]?.let { nodeOnMain.putIfAbsent(it, road) }
    }
    val mainByKey = mainRoads.associateBy { it.key }

    // Crossings: legal arcs leaving the area (exit) or entering it (entry), plus side streets joining a main road inside a circle.
    // A bridge/tunnel only counts when it joins the street network inside (a viaduct passing over has no node to turn off at).
    val wayAtNode = HashMap<Long, MutableList<Int>>()
    for ((wi, w) in ways.withIndex()) for (id in w.nodeIds.distinct()) wayAtNode.getOrPut(id) { mutableListOf() }.add(wi)
    fun hasName(t: OsmTags) = t.nameAr != null || t.name != null || t.nameEn != null || t.ref != null
    // Unnamed ramps/links take the name of the nearest named road reached by walking outward through unnamed ones.
    fun resolved(wi: Int, outsideNode: Long): OsmTags {
      if (hasName(ways[wi].tags)) return ways[wi].tags
      val seen = hashSetOf(wi)
      var frontier = listOf(outsideNode, ways[wi].nodeIds.first(), ways[wi].nodeIds.last()).distinct()
      repeat(5) {
        val next = ArrayList<Long>()
        for (n in frontier) for (o in wayAtNode[n].orEmpty()) {
          if (!seen.add(o) || !isDrivable(ways[o].tags)) continue
          val t = ways[o].tags
          if (hasName(t)) return ways[wi].tags.copy(name = t.name, nameAr = t.nameAr, nameEn = t.nameEn, ref = t.ref)
          next += ways[o].nodeIds.first()
          next += ways[o].nodeIds.last()
        }
        frontier = next
      }
      return ways[wi].tags
    }
    fun crossing(u: GeoPoint, v: GeoPoint): GeoPoint {
      var lo = 0.0
      var hi = 1.0
      repeat(24) {
        val m = (lo + hi) / 2
        if (inside(GeoPoint(u.lat + (v.lat - u.lat) * m, u.lon + (v.lon - u.lon) * m))) lo = m else hi = m
      }
      return GeoPoint(u.lat + (v.lat - u.lat) * hi, u.lon + (v.lon - u.lon) * hi)
    }
    data class RawX(val key: String, val tags: OsmTags, val point: GeoPoint, val leads: AreaMainRoad?, val arc: Int, val isExit: Boolean) {
      val dist = GeoMath.haversineMeters(center, point)
    }
    val joinsInside = HashMap<Int, Boolean>()
    val raw = ArrayList<RawX>()
    for ((ai, a) in arcs.withIndex()) {
      val way = ways[a.way]
      val u = nodePts[a.from]
      val v = nodePts[a.to]
      val isMainWay = way.tags.highway?.lowercase() in MAIN
      val uIn = inside(u)
      val vIn = inside(v)
      if (uIn == vIn && !(shape is CircleArea && uIn && !isMainWay && nodeOnMain[a.to] != null)) continue
      if (isStructure(way.tags) && !joinsInside.getOrPut(a.way) { way.nodeIds.indices.any { i -> inside(way.points[i]) && (wayAtNode[way.nodeIds[i]]?.size ?: 0) >= 2 } }) continue
      val ownMain = if (isMainWay) mainByKey[nameKey(way.tags)] else null
      val tags = resolved(a.way, nodeIds[if (uIn) a.to else a.from])
      val at = if (uIn != vIn) (if (uIn) crossing(u, v) else crossing(v, u)) else v
      val leads = if (uIn) (ownMain ?: nodeOnMain[a.to]) else null
      raw += RawX(nameKey(tags), tags, at, leads, ai, isExit = uIn)
    }
    // Same road within MERGE_M = one exit (both carriageways of a bridge); different roads never merge.
    val clusters = ArrayList<List<RawX>>()
    for (g in raw.groupBy { it.key }.values) {
      val comp = IntArray(g.size) { it }
      fun find(i: Int): Int { var x = i; while (comp[x] != x) x = comp[x]; return x }
      for (i in g.indices) for (j in i + 1 until g.size) {
        if (GeoMath.haversineMeters(g[i].point, g[j].point) <= MERGE_M) comp[find(i)] = find(j)
      }
      clusters += g.indices.groupBy { find(it) }.values.map { ix -> ix.map { g[it] } }
    }
    fun toExit(cl: List<RawX>, id: Int): AreaExit {
      val outs = cl.filter { it.isExit }
      val r = (outs.ifEmpty { cl }).minBy { it.dist }
      val kind = if (outs.isEmpty()) ExitKind.ENTRY else if (outs.size < cl.size) ExitKind.BOTH else ExitKind.EXIT
      val end = if (outs.isEmpty()) null else terminalOf(arcs[r.arc].to, arcs[r.arc].from)
      val b = GeoMath.bearingDeg(center, r.point)
      return AreaExit(
        id, r.key, r.tags, r.point, Compass8.of(b), b, outs.firstNotNullOfOrNull { it.leads }, outs.map { it.arc }, kind = kind,
        deadEnd = end != null && isTurningEnd(graph.nodes[nodeIds[end]]?.tags),
      )
    }
    val exits =
      clusters.filter { c -> c.any { it.isExit } }.sortedBy { c -> c.minOf { it.dist } }.take(MAX_EXITS)
        .map { toExit(it, 0) }.sortedBy { it.bearingDeg }.mapIndexed { i, e -> e.copy(id = i) }
    val entries =
      clusters.filter { c -> c.none { it.isExit } }.sortedBy { c -> c.minOf { it.dist } }.take(MAX_EXITS)
        .map { toExit(it, 0) }.sortedBy { it.bearingDeg }.mapIndexed { i, e -> e.copy(id = exits.size + i) }

    // Wait-spot candidates.
    val cands = ArrayList<Triple<GeoPoint, Int, Pair<Int, Double>>>() // point, wayIdx, (segment, offset in segment)
    for (wi in drivableWays) {
      val w = ways[wi]
      val hw = w.tags.highway?.lowercase()
      if (hw !in WAIT || isStructure(w.tags)) continue
      val cum = DoubleArray(w.points.size)
      for (i in 1 until w.points.size) cum[i] = cum[i - 1] + GeoMath.haversineMeters(w.points[i - 1], w.points[i])
      val juncS = w.nodeIds.indices.filter { (nodeWayCount[w.nodeIds[it]] ?: 0) >= 2 }.map { cum[it] }
      var s = SPOT_STEP_M / 2
      var seg = 0
      while (s < cum.last()) {
        while (seg < cum.size - 2 && cum[seg + 1] < s) seg++
        val segLen = cum[seg + 1] - cum[seg]
        val t = if (segLen > 0) (s - cum[seg]) / segLen else 0.0
        val p =
          GeoPoint(
            w.points[seg].lat + (w.points[seg + 1].lat - w.points[seg].lat) * t,
            w.points[seg].lon + (w.points[seg + 1].lon - w.points[seg].lon) * t,
          )
        if (inside(p) && deadSegs[wi]?.getOrNull(seg) != true && juncS.none { kotlin.math.abs(it - s) < MIN_JUNCTION_GAP_M }) cands += Triple(p, wi, seg to (s - cum[seg]))
        s += SPOT_STEP_M
      }
    }
    val thinned =
      if (cands.size <= MAX_CANDIDATES) cands
      else List(MAX_CANDIDATES) { cands[floor(it * cands.size.toDouble() / MAX_CANDIDATES).toInt()] }

    // Arcs per node. Distances come from one reverse Dijkstra per exit (state = arc, so turns are penalised and
    // reversals forbidden): rev[k][a] = cost after finishing arc a until an arc of exit k is finished.
    val out = Array(nodePts.size) { ArrayList<Int>(3) }
    val inc = Array(nodePts.size) { ArrayList<Int>(3) }
    for ((ai, a) in arcs.withIndex()) {
      out[a.from].add(ai)
      inc[a.to].add(ai)
    }
    fun turn(a: Arc, b: Arc) = if (GeoMath.absAngleDiff(a.bearing, b.bearing) > TURN_PENALTY_ANGLE_DEG) TURN_PENALTY_M else 0.0

    val inf = Double.POSITIVE_INFINITY
    val rev = ArrayList<DoubleArray>(exits.size)
    for (e in exits) {
      coroutineContext.ensureActive()
      val d = DoubleArray(arcs.size) { inf }
      val pq = PriorityQueue<Pair<Double, Int>>(compareBy<Pair<Double, Int>> { it.first })
      for (t in e.targetArcs) {
        d[t] = 0.0
        pq += 0.0 to t
      }
      var pops = 0
      while (pq.isNotEmpty()) {
        if (pops++ % 4096 == 0) coroutineContext.ensureActive()
        val (c, bi) = pq.poll()!!
        if (c > d[bi]) continue
        val b = arcs[bi]
        for (ai in inc[b.from]) {
          val a = arcs[ai]
          if (a.from == b.to) continue
          val nc = c + b.len + turn(a, b)
          if (nc < d[ai]) {
            d[ai] = nc
            pq += nc to ai
          }
        }
      }
      rev += d
    }

    val result = ArrayList<SpotCandidate>(thinned.size)
    for ((p, wi, so) in thinned) {
      val (seg, off) = so
      val segLen = GeoMath.haversineMeters(ways[wi].points[seg], ways[wi].points[seg + 1])
      val fa = fwdArc[wi]?.getOrNull(seg)?.takeIf { it >= 0 }
      val ba = bwdArc[wi]?.getOrNull(seg)?.takeIf { it >= 0 }
      val perExit = DoubleArray(exits.size)
      val faceFwd = BooleanArray(exits.size)
      for (k in exits.indices) {
        val f = if (fa != null) segLen - off + rev[k][fa] else inf
        val b = if (ba != null) off + rev[k][ba] else inf
        perExit[k] = minOf(f, b)
        faceFwd[k] = f <= b
      }
      val seeds = listOfNotNull(fa?.let { it to segLen - off }, ba?.let { it to off })
      result +=
        SpotCandidate(
          p, GeoMath.haversineMeters(center, p), perExit,
          GeoMath.bearingDeg(ways[wi].points[seg], ways[wi].points[seg + 1]), faceFwd,
          seeds.map { it.first }.toIntArray(), seeds.map { it.second }.toDoubleArray(),
        )
    }

    val base = AreaAnalysis(shape, mainRoads, exits, result, deadLines, entries)
    val bestSpot = base.topSpots(null, 1).firstOrNull()
    val best = bestSpot?.let { s -> result.firstOrNull { it.point == s.point } }
    if (best == null || exits.isEmpty()) return base

    // U-turns: forward Dijkstra from the best spot that may also reverse onto the opposite carriageway of a
    // major road (or at a tagged turning node) within UTURN_RADIUS_M. An exit "needs a U-turn" when that is
    // the only way, or saves at least UTURN_SAVING_M over the no-reversal route.
    fun isMajor(wi: Int): Boolean = ways[wi].tags.highway?.lowercase().let { it in MAIN || it?.endsWith("_link") == true }
    fun gridKey(la: Long, lo: Long) = (la shl 32) xor (lo and 0xFFFFFFFFL)
    val grid = HashMap<Long, MutableList<Int>>()
    for (i in nodePts.indices) {
      val key = gridKey(floor(nodePts[i].lat / UTURN_GRID_DEG).toLong(), floor(nodePts[i].lon / UTURN_GRID_DEG).toLong())
      grid.getOrPut(key) { mutableListOf() }.add(i)
    }
    fun uTargets(ai: Int): List<Int> {
      val a = arcs[ai]
      val turning = isTurningEnd(graph.nodes[nodeIds[a.to]]?.tags)
      if (!turning && !isMajor(a.way)) return emptyList()
      val la = floor(nodePts[a.to].lat / UTURN_GRID_DEG).toLong()
      val lo = floor(nodePts[a.to].lon / UTURN_GRID_DEG).toLong()
      val res = ArrayList<Int>()
      for (dy in -1L..1L) for (dx in -1L..1L) {
        for (m in grid[gridKey(la + dy, lo + dx)].orEmpty()) {
          if (GeoMath.haversineMeters(nodePts[a.to], nodePts[m]) > UTURN_RADIUS_M) continue
          for (bi in out[m]) {
            val b = arcs[bi]
            if ((turning || isMajor(b.way)) && GeoMath.absAngleDiff(a.bearing, b.bearing) >= 150.0) res.add(bi)
          }
        }
      }
      return res
    }

    val dist = DoubleArray(arcs.size) { inf }
    val prev = IntArray(arcs.size) { -1 }
    val viaU = BooleanArray(arcs.size)
    val pq = PriorityQueue<Pair<Double, Int>>(compareBy<Pair<Double, Int>> { it.first })
    fun relax(from: Int, bi: Int, nc: Double, u: Boolean) {
      if (nc < dist[bi]) {
        dist[bi] = nc
        prev[bi] = from
        viaU[bi] = u
        pq += nc to bi
      }
    }
    for (i in best.seedArcs.indices) {
      dist[best.seedArcs[i]] = best.seedCosts[i]
      pq += best.seedCosts[i] to best.seedArcs[i]
    }
    var pops = 0
    while (pq.isNotEmpty()) {
      if (pops++ % 4096 == 0) coroutineContext.ensureActive()
      val (c, ai) = pq.poll()!!
      if (c > dist[ai]) continue
      val a = arcs[ai]
      for (bi in out[a.to]) {
        val b = arcs[bi]
        if (b.to != a.from) relax(ai, bi, c + b.len + turn(a, b), false)
      }
      for (bi in uTargets(ai)) relax(ai, bi, c + arcs[bi].len + UTURN_PENALTY_M, true)
    }
    val withU =
      exits.mapIndexed { k, e ->
        val t = e.targetArcs.minByOrNull { dist[it] } ?: return@mapIndexed e
        val du = dist[t]
        val plain = best.driveToExit[k]
        if (!du.isFinite() || (plain.isFinite() && plain - du <= UTURN_SAVING_M)) return@mapIndexed e
        var cur = t
        var at: GeoPoint? = null
        while (cur >= 0) {
          if (viaU[cur]) at = nodePts[arcs[prev[cur]].to] // keeps the earliest U-turn on the route
          cur = prev[cur]
        }
        if (at == null) e else e.copy(needsUTurn = true, uTurnPoint = at)
      }
    return base.copy(exits = withU)
  }
}

