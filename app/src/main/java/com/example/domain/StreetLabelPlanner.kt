package com.example.domain

import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fix Pass 4 / D: map-anchored street signs.
 * 1) [collect] turns tracked features + pass-by entries into one sign per upcoming street,
 *    anchored at the real junction point, with a stable id (no flicker across updates).
 * 2) [place] resolves screen collisions: last frame's labels keep their spot; a colliding label
 *    slides outward (<= 60 px) or is left out (it is still listed in the HUD / ladder).
 */
object StreetLabelPlanner {
  /** Streets closer than this (or already passed) get no map sign; the HUD shows them. */
  const val MIN_SHOW_M = 10.0
  /** Signs only for the near road ahead; the full list lives in the ladder sheet. */
  const val MAX_SHOW_M = 600.0
  const val MAX_LABELS = 5
  const val MAX_LATERAL_SHIFT_PX = 60f
  private const val SAME_STREET_MERGE_M = 30.0

  data class LabelSpec(
    val id: String,
    val anchor: GeoPoint,
    val distanceMeters: Double,
    val name: BilingualName?,
    val side: RelativeDirection,
    val isSlowLane: Boolean,
    val featureIndex: Int?,
    /** Can the driver enter it: BLOCKED = one-way against / closed. */
    val status: com.example.data.model.BranchStatus? = null,
    /** How it is reached: across the median, via the slow lane, not connected... */
    val relation: com.example.data.model.PassByRelation? = null,
    /** Street geometry near the junction, drawn in the badge colour. */
    val streetPoints: List<GeoPoint> = emptyList(),
    /** Way id of the branch this callout names (null for pass-by streets without a feature branch). */
    val branchWayId: Long? = null,
  )

  /** Tap on a map callout -> its feature: by index, else the feature whose anchor is within ~15 m of the callout's. */
  fun resolveCalloutFeature(features: List<RoadFeature>, featureIndex: Int?, anchorLat: Double?, anchorLon: Double?): RoadFeature? {
    features.firstOrNull { featureIndex != null && it.index == featureIndex }?.let { return it }
    if (anchorLat == null || anchorLon == null) return null
    return features.firstOrNull { GeoMath.haversineMeters(it.anchor, GeoPoint(anchorLat, anchorLon)) <= 15.0 }
  }

  private val UNNAMED_PLACEHOLDERS = setOf("unnamed street", "شارع بلا اسم", "slow road", "طريق بطيء")
  private val BIDI_CONTROLS = Regex("[\u2066-\u2069\u200E\u200F\u202A-\u202E]")

  /**
   * One short line for a map label in the chosen language (no bidi control characters: MapLibre
   * shapes Arabic itself). Null for unnamed streets: callers show the localized "Unnamed street".
   */
  fun mapLabelName(name: BilingualName?, nameOrder: com.example.data.model.NameOrder): String? {
    if (name == null) return null
    fun clean(v: String?): String? =
      v?.replace(BIDI_CONTROLS, "")?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in UNNAMED_PLACEHOLDERS }
    val ar = clean(name.arabic)
    val en = clean(name.english)
    val ref = clean(name.ref)
    val picked =
      when (nameOrder) {
        com.example.data.model.NameOrder.ARABIC_FIRST -> ar ?: clean(name.localPrimary) ?: en
        com.example.data.model.NameOrder.ENGLISH_FIRST -> en ?: ar
        com.example.data.model.NameOrder.AUTO ->
          if (java.util.Locale.getDefault().language == "ar") ar ?: en else en ?: ar
      }
    return picked ?: ref
  }

  private fun normName(name: BilingualName?): String =
    (name?.english ?: name?.arabic ?: name?.ref ?: "").lowercase().trim()

  /**
   * Stable display id: name + ~55 m geo cell of the junction (not the way id, which can change
   * between analyses when another segment of the same street becomes the representative).
   */
  private fun stableId(name: BilingualName?, anchor: GeoPoint, fallback: String): String {
    val n = normName(name)
    val cell = "${(anchor.lat * 2000.0).roundToInt()}_${(anchor.lon * 2000.0).roundToInt()}"
    return if (n.isNotEmpty()) "n_${n}_$cell" else "u_$fallback"
  }

  fun collect(
    features: List<RoadFeature>,
    timelineEntries: List<AheadTimelineEntry>,
    minMeters: Double = MIN_SHOW_M,
    maxMeters: Double = MAX_SHOW_M,
    maxLabels: Int = MAX_LABELS,
    /** Map badges: on one side, a street closer than this to a nearer badge is left to the ladder (badges would stack). */
    minSameSideGapMeters: Double = 0.0,
  ): List<LabelSpec> {
    val raw = ArrayList<LabelSpec>()
    val seenWayIds = HashSet<Long>()
    for (feat in features) {
      if (feat.distanceMeters < minMeters || feat.distanceMeters > maxMeters) continue
      for (br in feat.branches) {
        if (br.isMainContinuation) continue // main road is never a branch
        seenWayIds += br.wayId
        raw +=
          LabelSpec(
            id = stableId(br.name, feat.anchor, "f_${feat.anchorNodeId ?: feat.index}_${br.wayId}"),
            anchor = feat.anchor,
            distanceMeters = feat.distanceMeters,
            name = br.name,
            side = br.relativeDirection,
            isSlowLane = false,
            featureIndex = feat.index,
            status = br.status,
            relation = if (br.isAcrossMedian) com.example.data.model.PassByRelation.ACROSS_MEDIAN else null,
            streetPoints = br.worldPoints,
            branchWayId = br.wayId,
          )
      }
    }
    for (e in timelineEntries) {
      if (!e.isPassByStreet) continue
      val wayId = e.primaryWayId
      if (wayId != null && wayId in seenWayIds) continue
      val dist =
        if (e.isSlowRoadStretch && e.slowRoadEndDistMeters != null && e.distanceMeters < minMeters) {
          e.slowRoadEndDistMeters
        } else {
          e.distanceMeters
        }
      if (dist < minMeters || dist > maxMeters) continue
      if (wayId != null) seenWayIds += wayId
      raw +=
        LabelSpec(
          id = stableId(e.title, e.anchor, "p_${wayId ?: e.anchor.hashCode()}"),
          anchor = e.anchor,
          distanceMeters = dist,
          name = e.title,
          side = e.passBySide ?: RelativeDirection.AHEAD,
          isSlowLane = e.isSlowRoadStretch || e.passByRelation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP,
          featureIndex = e.featureIndex,
          status = e.status,
          relation = e.passByRelation,
          streetPoints = e.streetPoints,
        )
    }
    // One sign per street per junction: same name within 30 m merges; a street crossing on
    // both sides becomes one centered sign.
    val merged = ArrayList<LabelSpec>()
    for (spec in raw.sortedBy { it.distanceMeters }) {
      val key = normName(spec.name)
      val idx =
        if (key.isEmpty()) -1
        else merged.indexOfFirst { normName(it.name) == key && abs(it.distanceMeters - spec.distanceMeters) <= SAME_STREET_MERGE_M }
      if (idx >= 0) {
        val m = merged[idx]
        if (m.side != spec.side) merged[idx] = m.copy(side = RelativeDirection.AHEAD)
        continue
      }
      if (merged.any { it.id == spec.id }) continue
      if (minSameSideGapMeters > 0.0 &&
        merged.any { it.side == spec.side && abs(it.distanceMeters - spec.distanceMeters) < minSameSideGapMeters }
      ) {
        continue
      }
      merged += spec
    }
    return merged.take(maxLabels)
  }

  /** How much of a labelled street is coloured on the map, each way from the junction. */
  const val STREET_TINT_METERS = 120.0

  /**
   * The part of [points] within [radiusM] (along the line) of the point nearest [anchor]:
   * the street right at the junction, so the coloured line sits where the badge points.
   */
  fun clipStreetNear(points: List<GeoPoint>, anchor: GeoPoint, radiusM: Double = STREET_TINT_METERS): List<GeoPoint> {
    if (points.size < 2) return emptyList()
    val snap = com.example.domain.GeoMath.snapToPolyline(anchor, points)
    if (snap.distanceMeters > 80.0) return emptyList()
    val i = snap.segmentIndex.coerceIn(0, points.size - 2)
    val start = snap.snappedPoint
    val forward = ArrayList<GeoPoint>()
    var left = radiusM
    var prev = start
    var k = i + 1
    while (k < points.size && left > 0.0) {
      val d = com.example.domain.GeoMath.haversineMeters(prev, points[k])
      if (d >= left) {
        val t = left / d
        forward += GeoPoint(prev.lat + (points[k].lat - prev.lat) * t, GeoMath.normalizeLon(prev.lon + GeoMath.unwrapLonDelta(points[k].lon - prev.lon) * t))
        break
      }
      forward += points[k]
      left -= d
      prev = points[k]
      k++
    }
    val backward = ArrayList<GeoPoint>()
    left = radiusM
    prev = start
    k = i
    while (k >= 0 && left > 0.0) {
      val d = com.example.domain.GeoMath.haversineMeters(prev, points[k])
      if (d >= left) {
        val t = left / d
        backward += GeoPoint(prev.lat + (points[k].lat - prev.lat) * t, GeoMath.normalizeLon(prev.lon + GeoMath.unwrapLonDelta(points[k].lon - prev.lon) * t))
        break
      }
      if (d > 0.0) backward += points[k]
      left -= d
      prev = points[k]
      k--
    }
    val out = backward.asReversed() + start + forward
    return if (out.size >= 2) out else emptyList()
  }

  data class ScreenCandidate(
    val id: String,
    val anchorX: Float,
    val anchorY: Float,
    val side: RelativeDirection,
    val width: Float,
    val height: Float,
    val distanceMeters: Double,
    val gapPx: Float,
  )

  data class Placement(
    val id: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val shiftedPx: Float,
  )

  data class PlaceResult(
    val placements: List<Placement>,
    val shown: Int,
    val hidden: Int,
    val collisions: Int,
  )

  private data class Rect(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun intersects(o: Rect): Boolean = l < o.r && o.l < r && t < o.b && o.t < b
  }

  private fun rectFor(c: ScreenCandidate, shift: Float): Rect {
    val top = c.anchorY - c.height / 2f
    return when (c.side) {
      RelativeDirection.LEFT -> {
        val right = c.anchorX - c.gapPx - shift
        Rect(right - c.width, top, right, top + c.height)
      }
      RelativeDirection.RIGHT -> {
        val left = c.anchorX + c.gapPx + shift
        Rect(left, top, left + c.width, top + c.height)
      }
      RelativeDirection.AHEAD -> {
        val bottom = c.anchorY - c.gapPx - shift
        Rect(c.anchorX - c.width / 2f, bottom - c.height, c.anchorX + c.width / 2f, bottom)
      }
    }
  }

  /**
   * Stable placement: labels shown last frame are placed first and try their previous shift first,
   * so they keep their spot while the camera moves. A label that still collides after sliding
   * outward (<= 60 px) is not drawn (it stays in the HUD / ladder), so signs never stack.
   */
  fun place(
    candidates: List<ScreenCandidate>,
    previousShift: Map<String, Float> = emptyMap(),
    maxShiftPx: Float = MAX_LATERAL_SHIFT_PX,
  ): PlaceResult {
    val ordered =
      candidates.sortedWith(
        compareBy<ScreenCandidate> { if (it.id in previousShift) 0 else 1 }.thenBy { it.distanceMeters },
      )
    val steps = listOf(0f, maxShiftPx / 3f, maxShiftPx * 2f / 3f, maxShiftPx)
    val placed = ArrayList<Rect>()
    val out = ArrayList<Placement>(ordered.size)
    var hidden = 0
    var collisions = 0
    for (c in ordered) {
      val prev = previousShift[c.id]
      val tries = if (prev != null) listOf(prev) + steps.filter { it != prev } else steps
      var chosen: Rect? = null
      var chosenShift = 0f
      for (shift in tries) {
        val r = rectFor(c, shift)
        if (placed.none { it.intersects(r) }) {
          chosen = r
          chosenShift = shift
          break
        }
      }
      if (chosen == null) {
        hidden++
        collisions++
        continue
      }
      if (chosenShift > 0f) collisions++
      placed += chosen
      out += Placement(c.id, chosen.l, chosen.t, chosen.r - chosen.l, chosen.b - chosen.t, chosenShift)
    }
    return PlaceResult(out, out.size, hidden, collisions)
  }

  /** A map badge's card on screen (px) with its stem at the shortest length (lift 0). */
  data class BadgeCandidate(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val distanceMeters: Double,
    /** Screen px per bitmap px at this anchor (MapLibre scales icons on a pitched map): stems scale too. */
    val scale: Float = 1f,
  )

  /** Badge id -> extra stem length (bitmap px) for shown badges; [hidden] = left to the ladder. */
  data class BadgeLayout(val lifts: Map<String, Float> = emptyMap(), val hidden: Set<String> = emptySet())

  /**
   * Screen-space de-overlap for map badges (MapLibre collision is off: it made badges blink).
   * Nearest first, a colliding card is lifted on a longer stem ([liftSteps], px) or dropped.
   * Hysteresis against toggling: last sync's shown badges keep their lift while they merely do
   * not touch; a new badge needs [marginPx] of free space; a lower stem or a badge hidden last
   * time needs 2 x [marginPx]. Anchor jitter under [marginPx] therefore never changes a decision.
   */
  fun placeBadges(
    candidates: List<BadgeCandidate>,
    previous: BadgeLayout,
    liftSteps: List<Float>,
    marginPx: Float,
    /** Cards may not rise above this screen y (the HUD panel). */
    topLimitPx: Float = Float.NEGATIVE_INFINITY,
  ): BadgeLayout {
    val ordered =
      candidates.sortedWith(compareBy<BadgeCandidate> { if (it.id in previous.lifts) 0 else 1 }.thenBy { it.distanceMeters }.thenBy { it.id })
    val placed = ArrayList<Rect>()
    val lifts = LinkedHashMap<String, Float>()
    val hidden = LinkedHashSet<String>()
    fun rectAt(c: BadgeCandidate, lift: Float) = Rect(c.left, c.top - lift * c.scale, c.right, c.bottom - lift * c.scale)
    fun fits(r: Rect, pad: Float): Boolean =
      r.t >= topLimitPx + pad && placed.none { Rect(it.l - pad, it.t - pad, it.r + pad, it.b + pad).intersects(r) }
    for (c in ordered) {
      val prev = previous.lifts[c.id]
      val tries: List<Pair<Float, Float>> =
        if (prev == null) {
          val pad = if (c.id in previous.hidden) 2f * marginPx else marginPx
          liftSteps.map { it to pad }
        } else {
          liftSteps.filter { it < prev }.map { it to 2f * marginPx } + (prev to 0f) +
            liftSteps.filter { it > prev }.map { it to marginPx }
        }
      val lift = tries.firstOrNull { (l, pad) -> fits(rectAt(c, l), pad) }?.first
      if (lift == null) {
        hidden += c.id
      } else {
        lifts[c.id] = lift
        placed += rectAt(c, lift)
      }
    }
    return BadgeLayout(lifts, hidden)
  }
}

/** Latest label stats for the Details / Analysis health panel. */
object StreetLabelTelemetry {
  @Volatile var shown: Int = 0
  @Volatile var hidden: Int = 0
  @Volatile var collisions: Int = 0

  fun line(): String = "Labels: shown=$shown, hidden=$hidden, collisions=$collisions"
}
