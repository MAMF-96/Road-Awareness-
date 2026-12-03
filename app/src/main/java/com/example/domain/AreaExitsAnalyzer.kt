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
)

data class AreaSpot(
  val rank: Int,
  val point: GeoPoint,
  /** Mean drive distance to all exits, or the drive distance to the selected exit. */
  val scoreMeters: Double,
  val exit: AreaExit,
  val driveMeters: Double,
  val walkMeters: Double,
)

data class SpotCandidate(val point: GeoPoint, val walkMeters: Double, val driveToExit: DoubleArray)

data class AreaAnalysis(
  val center: GeoPoint,
  val radiusMeters: Double,
  val mainRoads: List<AreaMainRoad>,
  val exits: List<AreaExit>,
  val candidates: List<SpotCandidate>,
) {
  /** Top spots, at least [MIN_SPOT_SPACING_M] apart; re-ranks for [selectedExitId] when it is not null. */
  fun topSpots(selectedExitId: Int? = null, count: Int = 3): List<AreaSpot> {
    val selIdx = selectedExitId?.let { id -> exits.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val scored = ArrayList<AreaSpot>()
    for (c in candidates) {
      val reach = c.driveToExit.indices.filter { c.driveToExit[it].isFinite() }
      if (reach.isEmpty()) continue
      val spot =
        if (selIdx != null) {
          val d = c.driveToExit[selIdx]
          if (!d.isFinite()) continue
          AreaSpot(0, c.point, d, exits[selIdx], d, c.walkMeters)
        } else {
          val best = reach.minBy { c.driveToExit[it] }
          AreaSpot(0, c.point, reach.sumOf { c.driveToExit[it] } / reach.size, exits[best], c.driveToExit[best], c.walkMeters)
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
  const val MAX_EXITS = 12

  private val MAIN = setOf("trunk", "primary", "secondary", "tertiary")
  private val DRIVABLE =
    setOf(
      "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "service", "living_street",
      "trunk_link", "primary_link", "secondary_link", "tertiary_link",
    )
  private val WAIT = setOf("residential", "unclassified", "service", "living_street", "tertiary")
  private val MAIN_RANK = mapOf("trunk" to 4, "primary" to 3, "secondary" to 2, "tertiary" to 1)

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

  suspend fun analyze(graph: RoadGraph, center: GeoPoint, radiusMeters: Double): AreaAnalysis {
    val ways = graph.ways.values.toList()
    fun inside(p: GeoPoint) = GeoMath.haversineMeters(center, p) <= radiusMeters

    // Node index + junction degree (distinct ways per node, any road type: a footway crossing is still a junction).
    val nodeIdx = HashMap<Long, Int>()
    val nodePts = ArrayList<GeoPoint>()
    val nodeWayCount = HashMap<Long, Int>()
    for (w in ways) {
      for (id in w.nodeIds.distinct()) nodeWayCount[id] = (nodeWayCount[id] ?: 0) + 1
    }
    fun idxOf(id: Long, p: GeoPoint): Int =
      nodeIdx.getOrPut(id) { nodePts.add(p); nodePts.size - 1 }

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

    // Exits: legal arcs leaving the circle, or entering a main road inside it.
    data class RawExit(val key: String, val tags: OsmTags, val point: GeoPoint, val bearing: Double, val leads: AreaMainRoad?, val arc: Int, val dist: Double)
    val raw = ArrayList<RawExit>()
    for ((ai, a) in arcs.withIndex()) {
      val way = ways[a.way]
      val u = nodePts[a.from]
      val v = nodePts[a.to]
      val isMainWay = way.tags.highway?.lowercase() in MAIN
      val uIn = inside(u)
      val vIn = inside(v)
      val ownMain = if (isMainWay) mainByKey[nameKey(way.tags)] else null
      val leads: AreaMainRoad?
      val at: GeoPoint
      when {
        uIn && !vIn -> { leads = ownMain ?: nodeOnMain[a.to]; at = v }
        uIn && vIn && !isMainWay && nodeOnMain[a.to] != null -> { leads = nodeOnMain[a.to]; at = v }
        else -> continue
      }
      raw += RawExit(nameKey(way.tags), way.tags, at, GeoMath.bearingDeg(center, at), leads, ai, GeoMath.haversineMeters(center, at))
    }
    val exits =
      raw.groupBy { "${it.key}|${Compass8.of(it.bearing)}" }.values
        .map { g -> g.minBy { it.dist }.let { r -> r to g.map { it.arc } } }
        .sortedBy { it.first.dist }
        .take(MAX_EXITS)
        .sortedBy { it.first.bearing }
        .mapIndexed { i, (r, targets) ->
          AreaExit(i, r.key, r.tags, r.point, Compass8.of(r.bearing), r.bearing, r.leads, targets)
        }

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
        if (inside(p) && juncS.none { kotlin.math.abs(it - s) < MIN_JUNCTION_GAP_M }) cands += Triple(p, wi, seg to (s - cum[seg]))
        s += SPOT_STEP_M
      }
    }
    val thinned =
      if (cands.size <= MAX_CANDIDATES) cands
      else List(MAX_CANDIDATES) { cands[floor(it * cands.size.toDouble() / MAX_CANDIDATES).toInt()] }

    // Outgoing arcs per node for Dijkstra over arcs (state = last arc, so turns can be penalised).
    val out = Array(nodePts.size) { ArrayList<Int>(3) }
    for ((ai, a) in arcs.withIndex()) out[a.from] += ai
    val isTarget = BooleanArray(arcs.size)
    exits.forEach { e -> e.targetArcs.forEach { isTarget[it] = true } }
    val targetCount = isTarget.count { it }

    val result = ArrayList<SpotCandidate>(thinned.size)
    for ((p, wi, so) in thinned) {
      coroutineContext.ensureActive()
      val dist = DoubleArray(arcs.size) { Double.POSITIVE_INFINITY }
      val pq = PriorityQueue<Pair<Double, Int>>(compareBy<Pair<Double, Int>> { it.first })
      val (seg, off) = so
      val segLen = GeoMath.haversineMeters(ways[wi].points[seg], ways[wi].points[seg + 1])
      fwdArc[wi]?.getOrNull(seg)?.takeIf { it >= 0 }?.let { dist[it] = segLen - off; pq += (segLen - off) to it }
      bwdArc[wi]?.getOrNull(seg)?.takeIf { it >= 0 }?.let { dist[it] = off; pq += off to it }
      var remaining = targetCount
      while (pq.isNotEmpty() && remaining > 0) {
        val (c, ai) = pq.poll()!!
        if (c > dist[ai]) continue
        if (isTarget[ai]) remaining--
        val a = arcs[ai]
        for (bi in out[a.to]) {
          val b = arcs[bi]
          if (b.to == a.from) continue
          val turn = if (GeoMath.absAngleDiff(a.bearing, b.bearing) > TURN_PENALTY_ANGLE_DEG) TURN_PENALTY_M else 0.0
          val nc = c + b.len + turn
          if (nc < dist[bi]) {
            dist[bi] = nc
            pq += nc to bi
          }
        }
      }
      val perExit = DoubleArray(exits.size) { k -> exits[k].targetArcs.minOf { dist[it] } }
      result += SpotCandidate(p, GeoMath.haversineMeters(center, p), perExit)
    }
    return AreaAnalysis(center, radiusMeters, mainRoads, exits, result)
  }
}
