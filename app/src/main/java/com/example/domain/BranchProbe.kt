package com.example.domain

import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.RoadBranch
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import java.lang.ref.WeakReference
import java.util.PriorityQueue

/**
 * Bounded Dijkstra over the loaded graph that proves a candidate branch is drivable and says where it leads
 * (rejoins the road ahead / hits the opposite carriageway / leads away). No turn restrictions: the graph model has none.
 */
internal object BranchProbe {
  enum class Outcome { RETURNS_AHEAD, RETURNS_OPPOSITE, REAL_EXIT, ILLEGAL, DEAD_END, INCONCLUSIVE }

  /** The road being driven: traced node order (travel direction), its way ids/tags and known opposite-carriageway ways. */
  class Corridor(
    val order: Map<Long, Int>,
    val wayIds: Set<Long>,
    val tags: OsmTags,
    val oppositeWayIds: Set<Long> = emptySet(),
  )

  const val MAX_METERS = 2_000.0
  const val MAX_NODES = 2_000
  const val EXIT_AWAY_METERS = 300.0
  private val PROBED_TYPES = setOf(FeatureType.T_JUNCTION, FeatureType.Y_JUNCTION, FeatureType.OFF_RAMP, FeatureType.SERVICE_ROAD, FeatureType.U_TURN)

  private data class Key(val wayId: Long, val entryNode: Long, val forward: Boolean)

  private const val CACHE_SIZE = 512 // each entry keeps its search signature (up to ~2000 nodes), so keep the LRU small
  private const val EDGE_MARGIN_M = 20.0

  /** Outcome plus the graph that produced it: an inconclusive entry is only reused for that same graph instance. */
  private class Entry(val outcome: Outcome, val graph: WeakReference<RoadGraph>, val sig: Sig)

  /**
   * Topology the verdict was derived from. Synthetic graphs (and OSM edits) reuse way/node ids with different topology, so a
   * conclusive verdict is reused only while the new graph agrees: every way seen is prefix-compatible (a truncated way is fine,
   * a way leading elsewhere is not) and no settled node gained a way. Truncation only removes things, so it still matches.
   */
  private class Sig(val ways: HashMap<Long, List<Long>> = HashMap(), val adj: HashMap<Long, Set<Long>> = HashMap()) {
    fun matches(g: RoadGraph) =
      ways.all { (id, ids) -> g.ways[id]?.nodeIds?.let { cur -> val n = minOf(cur.size, ids.size); cur.subList(0, n) == ids.subList(0, n) } ?: true } &&
        adj.all { (id, stored) -> g.nodeToWays[id]?.all { it in stored } ?: true }
  }

  // Process-lifetime LRU keyed by stable OSM ids, so the verdict survives graph/chunk reloads (same branch must not flip type).
  private val cache =
    object : LinkedHashMap<Key, Entry>(256, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>) = size > CACHE_SIZE
    }

  @Volatile var lastNodesVisited = 0
  @Volatile var searchesRun = 0

  internal fun clearCache() = synchronized(cache) { cache.clear() }

  private fun conclusive(o: Outcome) = o != Outcome.INCONCLUSIVE

  /** True when [id] sits at the edge of the loaded tiles, so "nothing beyond it" proves nothing. */
  private fun atLoadedEdge(graph: RoadGraph, id: Long): Boolean {
    if (graph.loadedTiles.isEmpty()) return false
    val p = graph.nodes[id]?.point ?: return true
    return listOf(0.0, 90.0, 180.0, 270.0).any { b ->
      val q = GeoMath.offsetPoint(p, b, EDGE_MARGIN_M)
      graph.loadedTiles.none { q.lat in it.south..it.north && q.lon in it.west..it.east }
    }
  }

  /** Legal to drive along [w] in the given direction (oneway, access, construction). */
  private fun legal(w: OsmWay, forward: Boolean): Boolean {
    if (AnalyzerTags.isRoadWorksWay(w) || w.tags.access?.lowercase() == "private") return false
    if (!AnalyzerTags.isRelevantForMode(w, TravelMode.DRIVING)) return false
    return when (w.tags.effectiveOneway()) {
      "yes" -> forward
      "-1" -> !forward
      else -> true
    }
  }

  private fun blockedNode(graph: RoadGraph, id: Long) =
    graph.nodes[id]?.tags?.barrier?.lowercase() in AnalyzerTags.BARRIER_BLOCKING_TYPES

  private fun slowish(w: OsmWay, c: Corridor): Boolean {
    val hw = w.tags.highway?.lowercase()
    return hw == "service" || hw?.endsWith("_link") == true || AnalyzerTags.hasSameRefOrName(c.tags, w.tags)
  }

  private fun isOpposite(w: OsmWay, c: Corridor) =
    w.id in c.oppositeWayIds || (w.id !in c.wayIds && w.tags.effectiveOneway() != null && AnalyzerTags.hasSameRefOrName(c.tags, w.tags))

  fun probe(graph: RoadGraph, c: Corridor, entryNode: Long, branchWay: OsmWay, forward: Boolean): Outcome =
    Key(branchWay.id, entryNode, forward).let { k ->
      val hit = synchronized(cache) { cache[k] }
      if (hit != null && if (conclusive(hit.outcome)) hit.sig.matches(graph) else hit.graph.get() === graph) return hit.outcome
      val sig = Sig()
      val o = search(graph, c, entryNode, branchWay, forward, sig)
      // A conclusive verdict is never overwritten by an inconclusive one (truncated graph / budget).
      synchronized(cache) { if (cache[k]?.outcome?.let(::conclusive) != true) cache[k] = Entry(o, WeakReference(graph), sig) }
      o
    }

  private fun search(graph: RoadGraph, c: Corridor, entry: Long, bw: OsmWay, forward: Boolean, sig: Sig): Outcome {
    searchesRun++
    sig.ways[bw.id] = bw.nodeIds
    val i = bw.nodeIds.indexOf(entry)
    val j = if (forward) i + 1 else i - 1
    if (i < 0 || j !in bw.nodeIds.indices || !legal(bw, forward)) return Outcome.ILLEGAL
    val entryPt = graph.nodes[entry]?.point ?: return Outcome.INCONCLUSIVE
    val mainPts = c.order.keys.mapNotNull { graph.nodes[it]?.point }
    val entryOrder = c.order[entry] ?: -1
    val dist = HashMap<Long, Double>()
    val slow = HashMap<Long, Boolean>()
    val pq = PriorityQueue<Pair<Long, Double>>(compareBy { it.second })
    fun relax(v: Long, d: Double, s: Boolean) {
      if (d > MAX_METERS || blockedNode(graph, v) || (dist[v] ?: Double.MAX_VALUE) <= d) return
      dist[v] = d
      slow[v] = s
      pq.add(v to d)
    }
    relax(bw.nodeIds[j], GeoMath.haversineMeters(bw.points[i], bw.points[j]), slowish(bw, c))
    val settled = HashSet<Long>()
    var capped = false
    while (pq.isNotEmpty()) {
      val (u, d) = pq.poll()!!
      if (d > (dist[u] ?: d) || !settled.add(u)) continue
      if (settled.size > MAX_NODES) { capped = true; break }
      sig.adj[u] = graph.nodeToWays[u].orEmpty().toSet()
      val uo = c.order[u]
      if (uo != null) {
        // Touching the road ahead: only a slow/service/parallel path counts as a rejoin; upstream or other loops are ignored.
        if (uo > entryOrder && slow[u] == true) { lastNodesVisited = settled.size; return Outcome.RETURNS_AHEAD }
        continue
      }
      val ways = graph.nodeToWays[u].orEmpty().mapNotNull { graph.ways[it] }
      ways.forEach { sig.ways[it.id] = it.nodeIds }
      if (ways.any { isOpposite(it, c) }) { lastNodesVisited = settled.size; return Outcome.RETURNS_OPPOSITE }
      val up = graph.nodes[u]?.point
      if (up != null && GeoMath.haversineMeters(entryPt, up) >= EXIT_AWAY_METERS &&
        mainPts.none { GeoMath.haversineMeters(it, up) < EXIT_AWAY_METERS }
      ) { lastNodesVisited = settled.size; return Outcome.REAL_EXIT }
      val su = slow[u] == true
      for (w in ways) {
        if (w.id in c.wayIds) continue
        val s = su && slowish(w, c)
        for (k in w.nodeIds.indices) {
          if (w.nodeIds[k] != u) continue
          if (k + 1 < w.nodeIds.size && legal(w, true)) relax(w.nodeIds[k + 1], d + GeoMath.haversineMeters(w.points[k], w.points[k + 1]), s)
          if (k > 0 && legal(w, false)) relax(w.nodeIds[k - 1], d + GeoMath.haversineMeters(w.points[k], w.points[k - 1]), s)
        }
      }
    }
    lastNodesVisited = settled.size
    // A frontier cut by the node budget or length cap means "not proven".
    return if (capped || dist.keys.any { it !in settled } || settled.any { atLoadedEdge(graph, it) }) Outcome.INCONCLUSIVE else Outcome.DEAD_END
  }

  /** Probes every branch of [feat]: drops undrivable ones and reclassifies a single-branch feature when the probe disagrees. */
  fun refine(graph: RoadGraph, feat: RoadFeature, branches: List<RoadBranch>, c: Corridor): RoadFeature {
    val entry = feat.anchorNodeId
    if (entry == null || feat.type !in PROBED_TYPES || branches.isEmpty()) return feat.copy(branches = branches)
    val outcomes = HashMap<RoadBranch, Outcome>()
    val kept =
      branches.filter { br ->
        val w = graph.ways[br.wayId]
        val i = w?.nodeIds?.indexOf(entry) ?: -1
        if (w == null || i < 0 || br.status == BranchStatus.BLOCKED) return@filter true
        val dirs = listOf(true, false).filter { (if (it) i + 1 else i - 1) in w.nodeIds.indices }
        val tgt = br.worldPoints.getOrNull(1) ?: br.worldPoints.lastOrNull()
        val fwd =
          if (dirs.size == 2 && tgt != null) {
            GeoMath.haversineMeters(w.points[i + 1], tgt) <= GeoMath.haversineMeters(w.points[i - 1], tgt)
          } else {
            dirs.firstOrNull() ?: return@filter true
          }
        val o = probe(graph, c, entry, w, fwd)
        outcomes[br] = o
        // shortcut: DEAD_END is kept (tile borders / partial graphs make "dead end" unreliable); only illegal entry drops.
        o != Outcome.ILLEGAL
      }
    val only = kept.singleOrNull()?.takeIf { branches.size == 1 }
    val o = only?.let { outcomes[it] } ?: return feat.copy(branches = kept)
    val hw = graph.ways[only.wayId]?.tags?.highway?.lowercase()
    val t = feat.type
    val newType =
      when (o) {
        Outcome.RETURNS_AHEAD -> FeatureType.SERVICE_ROAD
        Outcome.RETURNS_OPPOSITE -> FeatureType.U_TURN
        Outcome.REAL_EXIT ->
          when {
            t == FeatureType.SERVICE_ROAD && hw?.endsWith("_link") == true -> FeatureType.OFF_RAMP
            t == FeatureType.SERVICE_ROAD && hw != "service" -> FeatureType.T_JUNCTION
            t == FeatureType.U_TURN -> FeatureType.T_JUNCTION
            else -> t
          }
        else -> t
      }
    return if (newType == t) feat.copy(branches = kept) else feat.copy(type = newType, branches = kept, ruleId = "probe_${o.name.lowercase()}")
  }
}
