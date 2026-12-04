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
import com.example.domain.AnalyzerCurves.detectWayCurvesForCensus
import com.example.domain.AnalyzerCycles.detectGeometricCycles
import com.example.domain.AnalyzerDividedRoad.measureParallelOverlap
import com.example.domain.AnalyzerDividedRoad.sameRoadIdentityForDivided
import com.example.domain.AnalyzerDividedRoad.sliceWorldPath
import com.example.domain.AnalyzerGeometry.bboxesOverlap
import com.example.domain.AnalyzerGeometry.directedWayPoints
import com.example.domain.AnalyzerGeometry.segmentIntersection
import com.example.domain.AnalyzerInterchanges.buildLogicalRamps
import com.example.domain.AnalyzerInterchanges.classifyInterchangeCluster
import com.example.domain.AnalyzerInterchanges.collectReachableLinkChainIds
import com.example.domain.AnalyzerInterchanges.findInterchangeCrossingWays
import com.example.domain.AnalyzerJunctions.classifyJunctionOrEndpoint
import com.example.domain.AnalyzerJunctions.classifyOverpassNodeTag
import com.example.domain.AnalyzerJunctions.extractOutgoingEdges
import com.example.domain.AnalyzerJunctions.isWayCountedAtNode
import com.example.domain.AnalyzerTags.IGNORED_DRIVING_SERVICES
import com.example.domain.AnalyzerTags.LINK_HIGHWAYS
import com.example.domain.AnalyzerTags.ONEWAY_VALUES
import com.example.domain.AnalyzerTags.WALKING_PATH_HIGHWAYS
import com.example.domain.AnalyzerTags.effectiveLayer
import com.example.domain.AnalyzerTags.highwayRank
import com.example.domain.AnalyzerTags.isRelevantForMode
import com.example.domain.AnalyzerTags.isRoadWorksWay

internal object AnalyzerCensus {
  internal data class CensusHit(
    val type: FeatureType,
    val distFromCenter: Double,
    val anchor: GeoPoint,
    val jumpPoint: GeoPoint,
    val jumpHeadingDeg: Double,
    val dedupKey: String,
  )

  /**
   * Computes counts per [FeatureType] within [radiusMeters] (default 1.5 km) of [center],
   * and for each type provides a mock jump position 150 m before the nearest instance, facing it.
   */
  fun computeFeatureCensus(
    graph: RoadGraph,
    center: GeoPoint,
    mode: TravelMode,
    radiusMeters: Double = 1500.0,
  ): List<FeatureCensusEntry> {
    if (graph.ways.isEmpty()) return emptyList()

    val hits = mutableListOf<CensusHit>()
    val seenKeys = HashSet<String>()
    val roundaboutInfo = detectGeometricCycles(graph)

    fun addHit(hit: CensusHit) {
      if (hit.distFromCenter > radiusMeters) return
      if (seenKeys.add(hit.dedupKey)) {
        hits += hit
      }
    }

    // Helper: walk backwards along road graph from (way, nodeIdx, forward) up to 150m
    fun computeJumpBefore(way: OsmWay, nodeIdx: Int, forwardToFeature: Boolean, anchor: GeoPoint): Pair<GeoPoint, Double> {
      var curWay = way
      var curIdx = nodeIdx
      var walkBackFwd = !forwardToFeature // direction AWAY from feature
      var prevPt = anchor
      var remaining = 150.0
      val visited = mutableSetOf(curWay.id)
      var hops = 0
      var lastPtTowardFeature = anchor

      while (remaining > 0.5 && hops++ < 10) {
        val step = if (walkBackFwd) 1 else -1
        var i = curIdx + step
        while (i in curWay.points.indices) {
          val nextPt = curWay.points[i]
          val seg = GeoMath.haversineMeters(prevPt, nextPt)
          if (seg >= remaining && seg > 0.1) {
            val frac = remaining / seg
            val jp =
              GeoPoint(
                lat = prevPt.lat + (nextPt.lat - prevPt.lat) * frac,
                lon = prevPt.lon + (nextPt.lon - prevPt.lon) * frac,
              )
            val hdg = GeoMath.bearingDeg(jp, prevPt)
            return jp to hdg
          }
          remaining -= seg
          lastPtTowardFeature = prevPt
          prevPt = nextPt
          curIdx = i
          i += step
        }

        val endNodeId = curWay.nodeIds.getOrNull(curIdx) ?: break
        val incomingBearingAway =
          if (GeoMath.haversineMeters(lastPtTowardFeature, prevPt) > 0.5) {
            GeoMath.bearingDeg(lastPtTowardFeature, prevPt)
          } else {
            0.0
          }
        // Pick straightest connected way continuing backwards
        var bestNext: Triple<OsmWay, Int, Boolean>? = null
        var bestDiff = 100.0
        for (wId in graph.nodeToWays[endNodeId].orEmpty()) {
          if (wId in visited) continue
          val cand = graph.ways[wId] ?: continue
          if (!isRelevantForMode(cand, mode)) continue
          val idxOnCand = cand.nodeIds.indexOf(endNodeId)
          if (idxOnCand < 0) continue
          if (idxOnCand + 1 < cand.points.size) {
            val d = GeoMath.absAngleDiff(incomingBearingAway, GeoMath.bearingDeg(cand.points[idxOnCand], cand.points[idxOnCand + 1]))
            if (d < bestDiff) {
              bestDiff = d
              bestNext = Triple(cand, idxOnCand, true)
            }
          }
          if (idxOnCand - 1 >= 0) {
            val d = GeoMath.absAngleDiff(incomingBearingAway, GeoMath.bearingDeg(cand.points[idxOnCand], cand.points[idxOnCand - 1]))
            if (d < bestDiff) {
              bestDiff = d
              bestNext = Triple(cand, idxOnCand, false)
            }
          }
        }
        if (bestNext == null) break
        visited += bestNext.first.id
        curWay = bestNext.first
        curIdx = bestNext.second
        walkBackFwd = bestNext.third
      }

      val hdg =
        if (GeoMath.haversineMeters(prevPt, lastPtTowardFeature) > 0.5) {
          GeoMath.bearingDeg(prevPt, lastPtTowardFeature)
        } else if (GeoMath.haversineMeters(prevPt, anchor) > 0.5) {
          GeoMath.bearingDeg(prevPt, anchor)
        } else {
          0.0
        }
      return prevPt to hdg
    }

    // 1) Scan ways & nodes within 1.5 km
    for (way in graph.ways.values) {
      if (way.points.size < 2) continue
      val relevant = isRelevantForMode(way, mode)
      if (!relevant && !isRoadWorksWay(way)) continue
      val midPt = way.points[way.points.size / 2]
      val approxWayDist = GeoMath.haversineMeters(center, midPt)
      if (approxWayDist > radiusMeters + 600.0) continue

      // Road works
      if (isRoadWorksWay(way)) {
        val anchor = way.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(way, 0, forwardToFeature = true, anchor = anchor)
          addHit(CensusHit(FeatureType.ROAD_WORKS, d, anchor, jp, hdg, "RW_${way.id}"))
        }
      }

      // Bridge / Tunnel / Footbridge way-level census
      val wayIsBridge = way.tags.bridge != null && way.tags.bridge != "no"
      val wayIsTunnel = way.tags.tunnel != null && way.tags.tunnel != "no"
      if (wayIsBridge || wayIsTunnel) {
        val anchor = way.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val fType =
            when {
              wayIsBridge && mode == TravelMode.WALKING && way.tags.highway in WALKING_PATH_HIGHWAYS -> FeatureType.FOOTBRIDGE
              wayIsBridge -> FeatureType.BRIDGE
              else -> FeatureType.TUNNEL
            }
          val (jp, hdg) = computeJumpBefore(way, 0, forwardToFeature = true, anchor = anchor)
          addHit(CensusHit(fType, d, anchor, jp, hdg, "${fType.name}_${way.id}"))
        }
      }

      // Path-based curves & S-bends on this way
      val wayCurves = detectWayCurvesForCensus(way)
      for (wc in wayCurves) {
        val anchor = wc.anchor
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(way, 0, true, anchor)
          addHit(CensusHit(wc.type, d, anchor, jp, hdg, "${wc.type.name}_${way.id}_${(wc.distanceMeters / 20.0).toInt()}"))
        }
      }

      for (idx in way.points.indices) {
        val pt = way.points[idx]
        val d = GeoMath.haversineMeters(center, pt)
        if (d > radiusMeters) continue
        val nid = way.nodeIds.getOrNull(idx)

        // Determine approaching direction along this way
        val (approachFwd, approachBearing) =
          if (idx > 0) {
            true to GeoMath.bearingDeg(way.points[idx - 1], pt)
          } else {
            false to GeoMath.bearingDeg(way.points[1], pt)
          }

        // Node-level Overpass tags
        if (nid != null) {
          val node = graph.nodes[nid]
          if (node != null) {
            if (mode == TravelMode.WALKING && (node.tags.highway == "crossing" || node.tags.crossing != null)) {
              val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
              addHit(CensusHit(FeatureType.CROSSWALK, d, pt, jp, hdg, "CW_$nid"))
            }
            if (way.source != GraphDataSource.TILES && nid > 0L) {
              val nodeFeat = classifyOverpassNodeTag(node.tags)
              if (nodeFeat != null) {
                val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
                addHit(CensusHit(nodeFeat.type, d, pt, jp, hdg, "${nodeFeat.type.name}_$nid"))
              }
            }
          }
        }

        val connected =
          if (nid != null) {
            graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }.filter { isWayCountedAtNode(it, way.id, mode) }
          } else {
            emptyList()
          }

        // Junctions & Endpoints
        if (nid != null) {
          val isEndpoint = idx == 0 || idx == way.points.lastIndex
          val hasOther = connected.any { it.id != way.id }
          if (hasOther || (isEndpoint && connected.size <= 1)) {
            val includeAhead = !isEndpoint
            val edges =
              extractOutgoingEdges(
                graph = graph,
                junctionNodeId = nid,
                incomingWay = way,
                incomingForward = approachFwd,
                incomingBearing = approachBearing,
                includeCurrentAhead = includeAhead,
                currentIdx = idx,
                mode = mode,
              )
            if (edges.isNotEmpty() || isEndpoint) {
              val visitedCyclesLocal = mutableSetOf<Int>()
              val feat =
                classifyJunctionOrEndpoint(
                  graph = graph,
                  roundaboutInfo = roundaboutInfo,
                  visitedRoundaboutCycles = visitedCyclesLocal,
                  featureIndex = 1,
                  distance = d,
                  junctionPoint = pt,
                  junctionNodeId = nid,
                  incomingWay = way,
                  incomingBearing = approachBearing,
                  incomingWorld = sliceWorldPath(way, idx, approachFwd, takeBack = true, maxMeters = 50.0),
                  edges = edges,
                  includeCurrentAhead = includeAhead,
                  mode = mode,
                  incomingForward = approachFwd,
                )
              if (feat != null) {
                val dedup =
                  if (feat.type == FeatureType.ROUNDABOUT && roundaboutInfo.roundaboutNodeToCycle.containsKey(nid)) {
                    "RB_CYCLE_${roundaboutInfo.roundaboutNodeToCycle[nid]}"
                  } else {
                    "${feat.type.name}_$nid"
                  }
                val (jp, hdg) = computeJumpBefore(way, idx, approachFwd, pt)
                addHit(CensusHit(feat.type, d, pt, jp, hdg, dedup))
              }
            }
          }
        }
      }
    }

    // 2) Grade-separated crossings within 1.5 km
    val waysList = graph.ways.values.filter { it.points.size >= 2 && it.tags.highway != null }
    for (i in waysList.indices) {
      val w1 = waysList[i]
      if (!isRelevantForMode(w1, mode)) continue
      if (GeoMath.haversineMeters(center, w1.points[w1.points.size / 2]) > radiusMeters + 400.0) continue
      val w1Nodes = w1.nodeIds.toHashSet()
      val l1 = effectiveLayer(w1.tags)

      for (j in i + 1 until waysList.size) {
        val w2 = waysList[j]
        val l2 = effectiveLayer(w2.tags)
        if (l1 == l2) continue
        val shared = w1Nodes.intersect(w2.nodeIds.toHashSet())
        if (!bboxesOverlap(w1.points, w2.points)) continue

        for (s1 in 0 until w1.points.lastIndex) {
          val a1 = w1.points[s1]
          val a2 = w1.points[s1 + 1]
          for (s2 in 0 until w2.points.lastIndex) {
            val b1 = w2.points[s2]
            val b2 = w2.points[s2 + 1]
            val inter = segmentIntersection(a1, a2, b1, b2) ?: continue
            val (t, _, crossPt) = inter
            val nearShared =
              shared.any { sn ->
                val sPt = graph.nodes[sn]?.point ?: return@any false
                GeoMath.haversineMeters(crossPt, sPt) < 3.0
              }
            if (nearShared) continue
            val dist = GeoMath.haversineMeters(center, crossPt)
            if (dist > radiusMeters) continue
            val fType = if (l2 > l1) FeatureType.OVERPASS_ABOVE else FeatureType.UNDERPASS_BELOW
            val (jp, hdg) = computeJumpBefore(w1, s1 + 1, forwardToFeature = true, anchor = crossPt)
            // Adjust distance roughly to crossPt from s1
            val segBearing = GeoMath.bearingDeg(a1, a2)
            val crossJp =
              if (GeoMath.haversineMeters(jp, crossPt) < 20.0) GeoMath.offsetPoint(crossPt, (segBearing + 180.0) % 360.0, 150.0) to segBearing
              else jp to hdg
            addHit(CensusHit(fType, dist, crossPt, crossJp.first, crossJp.second, "${fType.name}_${w1.id}_${w2.id}"))
            break
          }
        }
      }
    }

    // 3) Composite features census within 1.5 km (Staggered, Divided Road, Median Opening, Frontage Road, Interchanges)
    appendCompositeCensusHits(
      graph = graph,
      center = center,
      mode = mode,
      radiusMeters = radiusMeters,
      hits = hits,
      addHit = { addHit(it) },
      computeJumpBefore = { way, idx, fwd, anchor -> computeJumpBefore(way, idx, fwd, anchor) },
    )

    return hits
      .groupBy { it.type }
      .map { (type, list) ->
        val nearest = list.minBy { it.distFromCenter }
        FeatureCensusEntry(
          type = type,
          count = list.size,
          nearestDistanceMeters = nearest.distFromCenter,
          jumpPoint = nearest.jumpPoint,
          jumpHeadingDeg = nearest.jumpHeadingDeg,
        )
      }
      .sortedBy { it.nearestDistanceMeters }
  }

  private fun appendCompositeCensusHits(
    graph: RoadGraph,
    center: GeoPoint,
    mode: TravelMode,
    radiusMeters: Double,
    hits: MutableList<CensusHit>,
    addHit: (CensusHit) -> Unit,
    computeJumpBefore: (OsmWay, Int, Boolean, GeoPoint) -> Pair<GeoPoint, Double>,
  ) {
    // 1) STAGGERED_JUNCTION census from T_JUNCTION pairs in raw hits
    val tHits = hits.filter { it.type == FeatureType.T_JUNCTION }
    val maxStaggerM = if (mode == TravelMode.DRIVING) 80.0 else 40.0
    if (tHits.size >= 2) {
      val roadNodes = HashMap<Long, MutableList<OsmWay>>()
      for (w in graph.ways.values) {
        if (!isRelevantForMode(w, mode)) continue
        for (nid in w.nodeIds) roadNodes.getOrPut(nid) { mutableListOf() }.add(w)
      }
      val paired = HashSet<Int>()
      for (i in 0 until tHits.lastIndex) {
        if (i in paired) continue
        val h1 = tHits[i]
        for (j in i + 1 until tHits.size) {
          if (j in paired) continue
          val h2 = tHits[j]
          val distApart = GeoMath.haversineMeters(h1.anchor, h2.anchor)
          if (distApart !in 1.0..maxStaggerM) continue
          val mainBearing = GeoMath.bearingDeg(h1.anchor, h2.anchor)
          // Find minor branches at h1 & h2
          val w1Minor =
            graph.ways.values.firstOrNull { w ->
              isRelevantForMode(w, mode) &&
                w.points.size >= 2 &&
                GeoMath.haversineMeters(w.points.first(), h1.anchor) < 2.0 &&
                GeoMath.absAngleDiff(mainBearing, GeoMath.bearingDeg(w.points[0], w.points[1])) in 45.0..135.0
            } ?: continue
          val w2Minor =
            graph.ways.values.firstOrNull { w ->
              w.id != w1Minor.id &&
                isRelevantForMode(w, mode) &&
                w.points.size >= 2 &&
                GeoMath.haversineMeters(w.points.first(), h2.anchor) < 2.0 &&
                GeoMath.absAngleDiff(mainBearing, GeoMath.bearingDeg(w.points[0], w.points[1])) in 45.0..135.0
            } ?: continue
          val b1 = GeoMath.bearingDeg(w1Minor.points[0], w1Minor.points[1])
          val b2 = GeoMath.bearingDeg(w2Minor.points[0], w2Minor.points[1])
          val s1 = GeoMath.signedAngleDelta(mainBearing, b1)
          val s2 = GeoMath.signedAngleDelta(mainBearing, b2)
          if (s1 * s2 >= 0.0) continue
          if (GeoMath.absAngleDiff(b1, (b2 + 180.0) % 360.0) > 20.0) continue

          paired += i
          paired += j
          val jp = GeoMath.offsetPoint(h1.anchor, (mainBearing + 180.0) % 360.0, 150.0)
          addHit(
            CensusHit(
              FeatureType.STAGGERED_JUNCTION,
              h1.distFromCenter,
              h1.anchor,
              jp,
              mainBearing,
              "STAGGER_${i}_$j",
            ),
          )
          break
        }
      }
    }

    // 2) DIVIDED_ROAD & MEDIAN_OPENING census
    val onewayWays =
      graph.ways.values.filter { w ->
        w.points.size >= 2 &&
          w.tags.effectiveOneway() in ONEWAY_VALUES &&
          w.tags.highway?.lowercase() !in LINK_HIGHWAYS &&
          isRelevantForMode(w, mode) &&
          GeoMath.haversineMeters(center, w.points[w.points.size / 2]) <= radiusMeters + 300.0
      }
    val pairedDividedWays = HashSet<Long>()
    val partnerWayIds = HashSet<Long>()
    for (i in onewayWays.indices) {
      val w1 = onewayWays[i]
      if (w1.id in pairedDividedWays) continue
      val p1 = directedWayPoints(w1) ?: continue
      val mid1 = p1[p1.size / 2]
      for (j in i + 1 until onewayWays.size) {
        val w2 = onewayWays[j]
        val mid2 = w2.points[w2.points.size / 2]
        if (abs(mid1.lat - mid2.lat) > 0.015 || abs(GeoMath.unwrapLonDelta(mid1.lon - mid2.lon)) > 0.018) continue
        if (!sameRoadIdentityForDivided(w1.tags, w2.tags)) continue
        val p2 = directedWayPoints(w2) ?: continue
        val meas = measureParallelOverlap(p1, p2, maxLateralMeters = 60.0) ?: continue
        if (meas.lateralMeters in 3.0..60.0 && meas.oppositeDirectedDiffDeg < 20.0 && meas.overlapMeters > 100.0) {
          pairedDividedWays += w1.id
          pairedDividedWays += w2.id
          partnerWayIds += w1.id
          partnerWayIds += w2.id
          val mid = p1[p1.size / 2]
          val d = GeoMath.haversineMeters(center, mid)
          val (jp, hdg) = computeJumpBefore(w1, 0, true, w1.points.first())
          addHit(CensusHit(FeatureType.DIVIDED_ROAD, d, mid, jp, hdg, "DIV_${w1.id}_${w2.id}"))
          break
        }
      }
    }

    if (partnerWayIds.isNotEmpty()) {
      val partnerNodes =
        partnerWayIds.flatMapTo(HashSet()) { id -> graph.ways[id]?.nodeIds.orEmpty() }
      for (conn in graph.ways.values) {
        if (conn.id in partnerWayIds || conn.points.size < 2 || !isRelevantForMode(conn, mode)) continue
        if (GeoMath.polylineLengthMeters(conn.points) > 80.0) continue
        val sharedCount = conn.nodeIds.count { it in partnerNodes }
        if (sharedCount >= 2) {
          val anchor = conn.points.first()
          val d = GeoMath.haversineMeters(center, anchor)
          if (d <= radiusMeters) {
            val n0 = conn.nodeIds.firstOrNull()
            val hostWay = n0?.let { nid -> graph.nodeToWays[nid].orEmpty().mapNotNull { graph.ways[it] }.firstOrNull { it.id in partnerWayIds } } ?: conn
            val (jp, hdg) = computeJumpBefore(hostWay, 0, true, anchor)
            addHit(CensusHit(FeatureType.MEDIAN_OPENING, d, anchor, jp, hdg, "MED_${conn.id}"))
          }
        }
      }
    }

    // 3) FRONTAGE_ROAD census
    val mainHighways =
      graph.ways.values.filter { w ->
        w.points.size >= 2 &&
          isRelevantForMode(w, mode) &&
          highwayRank(w.tags.highway) >= 3 &&
          GeoMath.haversineMeters(center, w.points[w.points.size / 2]) <= radiusMeters + 300.0
      }
    for (par in graph.ways.values) {
      if (par.points.size < 2 || !isRelevantForMode(par, mode)) continue
      val hw = par.tags.highway?.lowercase() ?: continue
      if (hw in LINK_HIGHWAYS) continue
      val rPar = highwayRank(hw)
      if (hw == "service" && mode == TravelMode.DRIVING && par.tags.service?.lowercase() in IGNORED_DRIVING_SERVICES) continue
      val parNodes = par.nodeIds.toHashSet()
      val host =
        mainHighways.firstOrNull { mh ->
          mh.id != par.id &&
            (hw == "service" || rPar in 1 until highwayRank(mh.tags.highway)) &&
            measureParallelOverlap(mh.points, par.points, 40.0)?.let { m ->
              m.lateralMeters in 2.0..40.0 && m.undirectedBearingDiffDeg < 15.0 && m.overlapMeters > 80.0
            } == true &&
            (parNodes.any { it in mh.nodeIds } ||
              graph.ways.values.any { c ->
                c.id != par.id && c.id != mh.id && c.points.size >= 2 &&
                  GeoMath.polylineLengthMeters(c.points) <= 80.0 &&
                  c.nodeIds.any { it in parNodes } && c.nodeIds.any { it in mh.nodeIds }
              })
        }
      if (host != null) {
        val anchor = par.points.first()
        val d = GeoMath.haversineMeters(center, anchor)
        if (d <= radiusMeters) {
          val (jp, hdg) = computeJumpBefore(host, 0, true, host.points.first())
          addHit(CensusHit(FeatureType.FRONTAGE_ROAD, d, anchor, jp, hdg, "FR_${par.id}"))
        }
      }
    }

    // 4) INTERCHANGE cluster census (Driving)
    if (mode == TravelMode.DRIVING) {
      val linkWays = graph.ways.values.filter { it.tags.highway?.lowercase() in LINK_HIGHWAYS && it.points.size >= 2 }
      val gradeWays =
        graph.ways.values.filter { w ->
          w.points.size >= 2 &&
            (effectiveLayer(w.tags) != 0 || (w.tags.bridge != null && w.tags.bridge != "no") || (w.tags.tunnel != null && w.tags.tunnel != "no"))
        }
      val seenClusterKeys = HashSet<Long>()
      for (gw in gradeWays) {
        if (gw.id in seenClusterKeys) continue
        val gwMid = gw.points[gw.points.size / 2]
        val d = GeoMath.haversineMeters(center, gwMid)
        if (d > radiusMeters) continue
        val gwNodes = gw.nodeIds.associateWith { 0.0 }
        val directSeedLinks =
          linkWays.filter { lw -> lw.nodeIds.any { it in gwNodes } }
        val reachableIds =
          collectReachableLinkChainIds(
            graph = graph,
            directSeeds = directSeedLinks,
            corridorNodeDists = gwNodes,
            consumedLinkIds = emptySet(),
            maxHops = 3,
          )
        val nearbyLinks = linkWays.filter { it.id in reachableIds }
        if (nearbyLinks.size < 2) continue
        seenClusterKeys += gw.id
        val ramps =
          buildLogicalRamps(
            graph = graph,
            clusterLinks = nearbyLinks,
            corridorTimeline = emptyList(),
            corridorWayIds = hashSetOf(gw.id),
            fallbackCenterPt = gwMid,
            fallbackDist = d,
          )
        if (ramps.size < 2) continue
        val crossing =
          findInterchangeCrossingWays(
            graph = graph,
            gradeSepFeatures = emptyList(),
            clusterLinks = nearbyLinks,
            corridorWayIds = hashSetOf(gw.id),
            centerPt = gwMid,
          )
        val outcome = classifyInterchangeCluster(graph, ramps, crossing, gwMid)
        val effectiveType =
          if (outcome.type != FeatureType.INTERCHANGE && outcome.confidence < 0.8) FeatureType.INTERCHANGE else outcome.type
        val (jp, hdg) = computeJumpBefore(gw, 0, true, gw.points.first())
        addHit(CensusHit(effectiveType, d, gwMid, jp, hdg, "IC_${gw.id}"))
      }
    }
  }
}
