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
import com.example.domain.AheadGraphAnalyzer.isSquareOrRoundabout

internal object AnalyzerTags {
  internal val WALKING_PATH_HIGHWAYS = setOf("footway", "path", "pedestrian", "steps")
  internal val NON_DRIVING_HIGHWAYS =
    setOf("footway", "path", "pedestrian", "steps", "cycleway", "corridor", "raceway", "bus_guideway")
  private val NON_WALKING_HIGHWAYS = setOf("motorway", "motorway_link", "raceway", "bus_guideway")
  internal val IGNORED_DRIVING_SERVICES = setOf("driveway", "parking_aisle", "drive-through")
  internal val LINK_HIGHWAYS =
    setOf("motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link")
  internal val BARRIER_BLOCKING_TYPES = setOf("gate", "lift_gate", "bollard")
  internal val CHECKPOINT_BARRIER_TYPES = setOf("border_control", "checkpoint")
  internal const val BUMP_CLUSTER_M = 25.0
  internal val SPEED_BUMP_VALUES = setOf("bump", "hump", "table", "cushion", "yes", "dip", "rumble_strip", "speed_bump", "speed_hump")
  internal val ONEWAY_VALUES = setOf("yes", "-1")

  fun effectiveLayer(tags: OsmTags): Int {
    tags.layer?.trim()?.toIntOrNull()?.let { return it }
    if (tags.bridge != null && tags.bridge != "no") return 1
    if (tags.tunnel != null && tags.tunnel != "no") return -1
    return 0
  }

  internal fun isRoadWorksWay(way: OsmWay): Boolean {
    val hw = way.tags.highway?.lowercase()
    val acc = way.tags.access?.lowercase()
    return hw == "construction" || acc == "no"
  }

  internal fun isRelevantForMode(way: OsmWay, mode: TravelMode): Boolean {
    val hw = way.tags.highway?.lowercase()?.trim() ?: return false
    return when (mode) {
      TravelMode.DRIVING -> hw !in NON_DRIVING_HIGHWAYS
      TravelMode.WALKING -> hw !in NON_WALKING_HIGHWAYS
    }
  }

  internal fun isGradeSeparatedWay(w: OsmWay): Boolean =
    (w.tags.bridge != null && w.tags.bridge != "no") || (w.tags.layer?.trim()?.toIntOrNull()?.let { it != 0 } == true)

  internal fun hasSameRefOrName(tagsA: OsmTags, tagsB: OsmTags): Boolean {
    val refA = tagsA.ref?.trim()
    val refB = tagsB.ref?.trim()
    if (!refA.isNullOrEmpty() && !refB.isNullOrEmpty() && refA.equals(refB, ignoreCase = true)) return true
    return anyTrimmedNameEquals(tagsA.name, tagsB) ||
      anyTrimmedNameEquals(tagsA.nameEn, tagsB) ||
      anyTrimmedNameEquals(tagsA.nameAr, tagsB)
  }

  private fun anyTrimmedNameEquals(rawA: String?, tagsB: OsmTags): Boolean {
    val a = rawA?.trim()
    if (a.isNullOrEmpty()) return false
    tagsB.name?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    tagsB.nameEn?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    tagsB.nameAr?.trim()?.let { if (it.isNotEmpty() && a.equals(it, ignoreCase = true)) return true }
    return false
  }

  /** Two ways of one named square / roundabout (OSM splits a ring into several ways with the same name). */
  internal fun isSameNamedSquare(tagsA: OsmTags, tagsB: OsmTags): Boolean =
    (isSquareOrRoundabout(tagsA) || isSquareOrRoundabout(tagsB)) &&
      (anyTrimmedNameEquals(tagsA.name, tagsB) || anyTrimmedNameEquals(tagsA.nameEn, tagsB) || anyTrimmedNameEquals(tagsA.nameAr, tagsB))

  internal fun highwayRank(highway: String?): Int =
    when (highway?.lowercase()?.trim()) {
      "motorway" -> 7
      "trunk" -> 6
      "primary" -> 5
      "secondary" -> 4
      "tertiary" -> 3
      "unclassified", "residential", "living_street", "road" -> 2
      "service" -> 1
      else -> 0
    }

  private val DIRECTIONAL_CARRIAGEWAY_SUFFIX_REGEX =
    Regex("(?:\\s+|\\s*[-/()]\\s*)(nb|sb|eb|wb|northbound|southbound|eastbound|westbound|north|south|east|west)\\)?$")

  internal fun stripDirectionalCarriagewaySuffix(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase()
    val lastCh = lower[lower.length - 1]
    if (lastCh != 'b' && lastCh != 'd' && lastCh != 'h' && lastCh != 't' && lastCh != ')') {
      return lower
    }
    return lower.replace(DIRECTIONAL_CARRIAGEWAY_SUFFIX_REGEX, "").trim()
  }

  internal fun hasAnyNameOrRef(tags: OsmTags): Boolean =
    !tags.ref.isNullOrBlank() ||
      !tags.name.isNullOrBlank() ||
      !tags.nameEn.isNullOrBlank() ||
      !tags.nameAr.isNullOrBlank()
}
