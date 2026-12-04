package com.example.domain

import com.example.data.model.FeatureType
import com.example.data.model.GeoPoint
import com.example.data.model.PoiCategory
import com.example.data.model.PoiItem
import com.example.data.model.RoadFeature

/** Distances (m) along the path ahead; null = none found. */
data class HighwayInfo(
  val fuelM: Double?,
  val restM: Double?,
  val uTurnM: Double?,
  /** brand/operator/name when tagged; the card shows a generic label otherwise. */
  val fuelLabel: String? = null,
  val restLabel: String? = null,
) {
  val isEmpty: Boolean get() = fuelM == null && restM == null && uTurnM == null
}

/** Pure rules for the highway card: next same-side fuel / rest area and next U-turn along the corridor. */
object HighwayInfoCalculator {
  private const val MAX_SEARCH_M = 30_000.0
  private const val MAX_RIGHT_M = 40.0
  // shortcut: left tolerance only covers an undivided road; a median-separated opposite carriageway is further left.
  private const val MAX_LEFT_M = 8.0
  private val HIGHWAY_CLASSES = setOf("motorway", "trunk", "primary")

  fun isHighway(wayHighway: String?, speedMps: Double): Boolean =
    speedMps * 3.6 > 60.0 || (wayHighway in HIGHWAY_CLASSES && speedMps * 3.6 >= 40.0)

  private fun isRest(p: PoiItem): Boolean =
    listOf(p.osmTags["highway"], p.osmTags["class"], p.osmTags["subclass"]).any { it == "services" || it == "rest_area" }

  private fun label(p: PoiItem): String? =
    listOf(p.osmTags["brand"], p.osmTags["operator"], p.osmTags["name:ar"], p.osmTags["name"]).firstOrNull { !it.isNullOrBlank() }

  private fun isFuel(p: PoiItem): Boolean = p.category == PoiCategory.FUEL || p.osmTags["amenity"] == "fuel"

  /** [corridor] is the travel-ordered polyline starting at the user. Behind-start and opposite-side POIs are ignored. */
  fun compute(corridor: List<GeoPoint>, pois: List<PoiItem>, features: List<RoadFeature>): HighwayInfo {
    val uTurn = features.filter { it.type == FeatureType.U_TURN && it.distanceMeters > 0 }.minOfOrNull { it.distanceMeters }
    var fuel: Double? = null
    var rest: Double? = null
    var fuelP: PoiItem? = null
    var restP: PoiItem? = null
    if (corridor.size >= 2 && pois.isNotEmpty()) {
      val cum = DoubleArray(corridor.size)
      for (i in 1 until corridor.size) cum[i] = cum[i - 1] + GeoMath.haversineMeters(corridor[i - 1], corridor[i])
      for (p in pois) {
        val f = isFuel(p)
        val r = isRest(p)
        if (!f && !r) continue
        val s = GeoMath.snapToPolyline(p.point, corridor)
        if (s.distanceMeters > MAX_RIGHT_M) continue
        val i = s.segmentIndex
        val along = cum[i] + GeoMath.haversineMeters(corridor[i], s.snappedPoint)
        if (along <= 0.0 || along > MAX_SEARCH_M) continue
        // Positive = right of travel (Egypt drives on the right).
        val rel = GeoMath.signedAngleDelta(s.segmentBearingDeg, GeoMath.bearingDeg(s.snappedPoint, p.point))
        val lateral = if (rel >= 0.0) s.distanceMeters else -s.distanceMeters
        if (lateral < -MAX_LEFT_M) continue
        if (f && (fuel == null || along < fuel)) { fuel = along; fuelP = p }
        if (r && !f && (rest == null || along < rest)) { rest = along; restP = p }
      }
    }
    return HighwayInfo(fuel, rest, uTurn, fuelP?.let(::label), restP?.let(::label))
  }
}
