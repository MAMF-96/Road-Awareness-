package com.example.domain

import com.example.config.AppConfig
import com.example.data.model.AheadAnalysisResult
import com.example.data.model.parseLanesFor
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.AnalysisHealthInfo
import com.example.data.model.BandRelationCounts
import com.example.data.model.BandRoadDiagnostic
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.DividedRoadInfo
import com.example.data.model.EmptyCorridorReason
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.LandmarkAheadItem
import com.example.data.model.LocalPoint
import com.example.data.model.OsmTags
import com.example.data.model.OsmWay
import com.example.data.model.PassByRelation
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadBranch
import com.example.data.model.RoadCandidate
import com.example.data.model.RoadFeature
import com.example.data.model.RoadGraph
import com.example.data.model.TileNameLabelRecord
import com.example.data.model.TracedPathSegment
import com.example.data.model.TravelMode
import com.example.data.model.UnnamedStreetLabelAudit
import com.example.data.remote.TileRoadGraphSource
import com.example.data.repository.RoadGraphRepository
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import com.example.domain.AheadGraphAnalyzer.compositeCacheLock
import com.example.domain.AheadGraphAnalyzer.computeWaysSignatureHash
import com.example.domain.AnalyzerGeometry.waysInBox
import com.example.domain.AnalyzerTags.NON_DRIVING_HIGHWAYS

internal object AnalyzerCycles {
  internal data class CycleCacheKey(
    val fetchedAtMs: Long,
    val wayCount: Int,
    val nodeCount: Int,
    val source: GraphDataSource,
    val waysSignatureHash: Int,
    val hasBeenPlanarized: Boolean,
  )

  internal val roundaboutCycleCache =
    object : LinkedHashMap<CycleCacheKey, RoundaboutCycleInfo>(2, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CycleCacheKey, RoundaboutCycleInfo>?): Boolean =
        size > 2
    }

  internal data class TopoEdge(
    val id: Int,
    val u: Long,
    val v: Long,
    val wayId: Long,
    val points: List<GeoPoint>,
    val lengthMeters: Double,
  )

  internal data class RoundaboutCycleInfo(
    val roundaboutNodeToCycle: Map<Long, Int>,
    val culDeSacLoopNodes: Set<Long>,
  )

  /**
   * Detects geometric roundabouts (3-12 edges, total length 25-400m, all turning same direction,
   * mean radius 8-60m, 3+ attached external roads) and cul-de-sac loops (radius < 25m, 1 stem road).
   */
  internal fun detectGeometricCycles(graph: RoadGraph): RoundaboutCycleInfo =
    detectGeometricCyclesLocal(graph, center = null, maxRadiusMeters = Double.MAX_VALUE, deadlineNs = Long.MAX_VALUE)

  internal fun detectGeometricCyclesLocal(
    graph: RoadGraph,
    center: GeoPoint?,
    maxRadiusMeters: Double,
    deadlineNs: Long,
    spatialIndex: SpatialGraphIndex? = null,
  ): RoundaboutCycleInfo {
    val cycleCacheKey =
      if (center == null) {
        CycleCacheKey(
          fetchedAtMs = graph.fetchedAtMs,
          wayCount = graph.ways.size,
          nodeCount = graph.nodes.size,
          source = graph.source,
          waysSignatureHash = computeWaysSignatureHash(graph),
          hasBeenPlanarized = graph.hasBeenPlanarized,
        )
      } else {
        null
      }
    if (cycleCacheKey != null) {
      synchronized(compositeCacheLock) {
        roundaboutCycleCache[cycleCacheKey]?.let { return it }
      }
    }

    val topoEdges = mutableListOf<TopoEdge>()
    val adj = HashMap<Long, MutableList<TopoEdge>>()
    var edgeIdSeq = 0
    val degPad = if (center != null) ((maxRadiusMeters + 350.0) / 111_000.0) else 180.0
    // Index box = the mid/first-point filter box below (lon pad is 1.3 x degPad degrees).
    val cycleWays =
      if (center == null) graph.ways.values
      else waysInBox(graph, spatialIndex, center.lat - degPad, center.lat + degPad, center.lon - degPad * 1.3, center.lon + degPad * 1.3, 50.0)

    for (way in cycleWays) {
      val hw = way.tags.highway?.lowercase() ?: continue
      if (hw in NON_DRIVING_HIGHWAYS) continue
      if (way.nodeIds.size < 2 || way.points.size != way.nodeIds.size) continue
      if (center != null) {
        val mid = way.points[way.points.size / 2]
        if (abs(mid.lat - center.lat) > degPad && abs(way.points.first().lat - center.lat) > degPad) continue
        if (abs(GeoMath.unwrapLonDelta(mid.lon - center.lon)) > degPad * 1.3 &&
          abs(GeoMath.unwrapLonDelta(way.points.first().lon - center.lon)) > degPad * 1.3
        ) continue
      }

      var segStart = 0
      for (i in 1 until way.nodeIds.size) {
        val nid = way.nodeIds[i]
        val isSplit = i == way.nodeIds.lastIndex || (graph.nodeToWays[nid]?.size ?: 0) >= 2
        if (isSplit) {
          val u = way.nodeIds[segStart]
          val v = way.nodeIds[i]
          val subPts = way.points.subList(segStart, i + 1)
          val len = GeoMath.polylineLengthMeters(subPts)
          if (len > 0.5 && u != v) {
            val edge = TopoEdge(edgeIdSeq++, u, v, way.id, subPts, len)
            topoEdges += edge
            adj.getOrPut(u) { mutableListOf() }.add(edge)
            adj.getOrPut(v) { mutableListOf() }.add(edge)
          }
          segStart = i
        }
      }
    }

    if (topoEdges.isEmpty()) {
      val emptyRes = RoundaboutCycleInfo(emptyMap(), emptySet())
      if (cycleCacheKey != null) {
        synchronized(compositeCacheLock) {
          roundaboutCycleCache[cycleCacheKey] = emptyRes
        }
      }
      return emptyRes
    }

    val roundaboutNodeToCycle = HashMap<Long, Int>()
    val culDeSacLoopNodes = HashSet<Long>()
    val seenCycleSignatures = HashSet<Long>()
    var cycleSeq = 1

    // Preallocated primitive DFS stack (zero Long/Int boxing during traversal)
    val stackNodes = LongArray(13)
    val stackEdges = arrayOfNulls<TopoEdge>(12)
    val sortedNodes =
      if (center != null) {
        val cLat = center.lat
        val cLon = center.lon
        val cosLat = cos(Math.toRadians(cLat)).coerceAtLeast(0.15)
        adj.keys.sortedBy { nid ->
          val pt = graph.nodes[nid]?.point
          if (pt == null) {
            Double.MAX_VALUE
          } else {
            val dLat = pt.lat - cLat
            val dLon = GeoMath.unwrapLonDelta(pt.lon - cLon) * cosLat
            dLat * dLat + dLon * dLon
          }
        }
      } else {
        adj.keys.sorted()
      }
    val mPerDegLat = 111_320.0
    val maxDfsVisitsPerStart = 256
    val maxStartRadiusM = 180.0
    val maxStartRadiusSq = maxStartRadiusM * maxStartRadiusM

    var checkedStarts = 0
    for (startNode in sortedNodes) {
      if ((checkedStarts++ and 31) == 0 && System.nanoTime() > deadlineNs) break
      val startNeighbors = adj[startNode] ?: continue
      if (startNeighbors.size < 2) continue

      val firstEdge = startNeighbors[0]
      val startPt = if (firstEdge.u == startNode) firstEdge.points.first() else firstEdge.points.last()
      val mPerDegLon = 111_320.0 * cos(Math.toRadians(startPt.lat)).coerceAtLeast(0.15)
      stackNodes[0] = startNode
      var visitsForStart = 0

      fun dfs(curr: Long, depth: Int, accumLen: Double) {
        if (depth >= 12 || visitsForStart >= maxDfsVisitsPerStart) return
        visitsForStart++
        val edges = adj[curr] ?: return
        for (ei in edges.indices) {
          val edge = edges[ei]
          var edgeUsed = false
          for (k in 0 until depth) {
            if (stackEdges[k]?.id == edge.id) {
              edgeUsed = true
              break
            }
          }
          if (edgeUsed) continue

          val next = if (edge.u == curr) edge.v else edge.u
          val nextLen = accumLen + edge.lengthMeters
          if (nextLen > 400.0) continue

          if (next == startNode && depth in 2..11) {
            // Canonical orientation guard: avoid duplicate clockwise/counter-clockwise traversals
            if (nextLen >= 25.0 && stackNodes[1] <= curr) {
              // Fast FNV-1a-like order-independent 64-bit signature of sorted edge IDs
              val edgeIds = IntArray(depth + 1)
              for (k in 0 until depth) edgeIds[k] = stackEdges[k]!!.id
              edgeIds[depth] = edge.id
              edgeIds.sort()
              var sigHash = -3750763034362895579L
              for (eid in edgeIds) {
                sigHash = (sigHash xor eid.toLong()) * 1099511628211L
              }
              if (seenCycleSignatures.add(sigHash)) {
                val cycleNodes = ArrayList<Long>(depth + 1)
                val totalEdges = ArrayList<TopoEdge>(depth + 1)
                for (k in 0..depth) cycleNodes += stackNodes[k]
                for (k in 0 until depth) totalEdges += stackEdges[k]!!
                totalEdges += edge
                val ringPts = buildCycleRingPoints(cycleNodes, totalEdges)
                val geomOk = evaluateCycleGeometry(ringPts)
                if (geomOk != null) {
                  val externalEdges = HashSet<Int>(8)
                  for (cn in cycleNodes) {
                    val incList = adj[cn] ?: continue
                    for (inc in incList) {
                      var inCycle = false
                      for (ce in totalEdges) {
                        if (ce.id == inc.id) {
                          inCycle = true
                          break
                        }
                      }
                      if (!inCycle) externalEdges += inc.id
                    }
                  }
                  if (geomOk.meanRadius in 8.0..60.0 && externalEdges.size >= 3) {
                    val cid = cycleSeq++
                    for (cn in cycleNodes) {
                      roundaboutNodeToCycle[cn] = cid
                    }
                  } else if (geomOk.meanRadius < 25.0 && externalEdges.size <= 1) {
                    culDeSacLoopNodes.addAll(cycleNodes)
                  }
                }
              }
            }
          } else if (next > startNode && depth < 11) {
            var alreadyVisited = false
            for (k in 0..depth) {
              if (stackNodes[k] == next) {
                alreadyVisited = true
                break
              }
            }
            if (alreadyVisited) continue

            val nextPt = if (edge.u == next) edge.points.first() else edge.points.last()
            val dx = GeoMath.unwrapLonDelta(nextPt.lon - startPt.lon) * mPerDegLon
            val dy = (nextPt.lat - startPt.lat) * mPerDegLat
            val distSq = dx * dx + dy * dy
            if (distSq > maxStartRadiusSq) continue
            val straightBack = kotlin.math.sqrt(distSq)
            if (nextLen + straightBack > 405.0) continue

            stackNodes[depth + 1] = next
            stackEdges[depth] = edge
            dfs(next, depth + 1, nextLen)
            stackEdges[depth] = null
          }
        }
      }

      dfs(startNode, 0, 0.0)
    }

    val result = RoundaboutCycleInfo(roundaboutNodeToCycle, culDeSacLoopNodes)
    if (cycleCacheKey != null) {
      synchronized(compositeCacheLock) {
        roundaboutCycleCache[cycleCacheKey] = result
      }
    }
    return result
  }

  private fun buildCycleRingPoints(nodes: List<Long>, edges: List<TopoEdge>): List<GeoPoint> {
    val ring = ArrayList<GeoPoint>(edges.size * 4)
    for (i in edges.indices) {
      val e = edges[i]
      val fromNode = nodes[i]
      val pts = if (e.u == fromNode) e.points else e.points.reversed()
      for (p in pts) {
        if (ring.isEmpty() || GeoMath.haversineMeters(ring.last(), p) > 0.5) {
          ring += p
        }
      }
    }
    if (ring.size >= 2 && GeoMath.haversineMeters(ring.first(), ring.last()) < 0.5) {
      ring.removeAt(ring.lastIndex)
    }
    return ring
  }

  internal data class CycleGeomStats(val meanRadius: Double)

  private fun evaluateCycleGeometry(ringPts: List<GeoPoint>): CycleGeomStats? {
    if (ringPts.size < 3) return null
    val turns = ArrayList<Double>(ringPts.size)
    val n = ringPts.size
    for (i in 0 until n) {
      val pPrev = ringPts[(i - 1 + n) % n]
      val pCurr = ringPts[i]
      val pNext = ringPts[(i + 1) % n]
      val b1 = GeoMath.bearingDeg(pPrev, pCurr)
      val b2 = GeoMath.bearingDeg(pCurr, pNext)
      val delta = GeoMath.signedAngleDelta(b1, b2)
      if (abs(delta) >= 2.0) {
        turns += delta
      }
    }
    if (turns.size < 3) return null
    val allPositive = turns.all { it > -4.0 } && turns.any { it > 8.0 }
    val allNegative = turns.all { it < 4.0 } && turns.any { it < -8.0 }
    if (!allPositive && !allNegative) return null

    val cLat = ringPts.map { it.lat }.average()
    val cLon = ringPts.map { it.lon }.average()
    val centroid = GeoPoint(cLat, cLon)
    val radii = ringPts.map { GeoMath.haversineMeters(centroid, it) }
    val meanR = radii.average()
    val minR = radii.minOrNull() ?: 0.0
    if (meanR < 4.0 || minR < meanR * 0.42) return null

    return CycleGeomStats(meanR)
  }
}
