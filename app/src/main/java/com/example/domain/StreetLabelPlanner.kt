package com.example.domain

import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.GeoPoint
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature

/**
 * Fix Pass 4 / D: map-anchored street signs.
 * 1) [collect] turns tracked features + pass-by entries into one sign per upcoming street,
 *    anchored at the real junction point, with a stable id (no flicker across updates).
 * 2) [place] resolves screen collisions: nearest wins; a colliding farther label slides outward
 *    (<= 60 px), then becomes a small distance-only chip. Nothing is hidden silently.
 */
object StreetLabelPlanner {
  const val PASSED_CUTOFF_M = -25.0
  const val MAX_FULL_LABELS = 14
  const val MAX_LATERAL_SHIFT_PX = 60f

  data class LabelSpec(
    val id: String,
    val anchor: GeoPoint,
    val distanceMeters: Double,
    val name: BilingualName?,
    val side: RelativeDirection,
    val isSlowLane: Boolean,
    val featureIndex: Int?,
  )

  fun collect(
    features: List<RoadFeature>,
    timelineEntries: List<AheadTimelineEntry>,
    horizonMeters: Double = 3_000.0,
  ): List<LabelSpec> {
    val out = ArrayList<LabelSpec>()
    val seenWayIds = HashSet<Long>()
    for (feat in features) {
      if (feat.distanceMeters < PASSED_CUTOFF_M || feat.distanceMeters > horizonMeters) continue
      for (br in feat.branches) {
        if (br.isMainContinuation) continue // main road is never a branch
        seenWayIds += br.wayId
        out +=
          LabelSpec(
            id = "f_${feat.anchorNodeId ?: feat.index}_${br.wayId}",
            anchor = feat.anchor,
            distanceMeters = feat.distanceMeters,
            name = br.name,
            side = br.relativeDirection,
            isSlowLane = false,
            featureIndex = feat.index,
          )
      }
    }
    for (e in timelineEntries) {
      if (!e.isPassByStreet) continue
      val wayId = e.primaryWayId
      if (wayId != null && wayId in seenWayIds) continue
      val dist =
        if (e.isSlowRoadStretch && e.slowRoadEndDistMeters != null && e.distanceMeters < 0.0) {
          e.slowRoadEndDistMeters
        } else {
          e.distanceMeters
        }
      if (dist < PASSED_CUTOFF_M || dist > horizonMeters) continue
      if (wayId != null) seenWayIds += wayId
      out +=
        LabelSpec(
          id = "p_${wayId ?: e.anchor.hashCode()}_${e.passBySide?.name ?: "A"}",
          anchor = e.anchor,
          distanceMeters = dist,
          name = e.title,
          side = e.passBySide ?: RelativeDirection.AHEAD,
          isSlowLane = e.isSlowRoadStretch || e.passByRelation == com.example.data.model.PassByRelation.VIA_FRONTAGE_OR_RAMP,
          featureIndex = e.featureIndex,
        )
    }
    return out.sortedBy { it.distanceMeters }
  }

  data class ScreenCandidate(
    val id: String,
    val anchorX: Float,
    val anchorY: Float,
    val side: RelativeDirection,
    val width: Float,
    val height: Float,
    val chipWidth: Float,
    val chipHeight: Float,
    val distanceMeters: Double,
    val gapPx: Float,
  )

  data class Placement(
    val id: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val isChip: Boolean,
    val shiftedPx: Float,
  )

  data class PlaceResult(
    val placements: List<Placement>,
    val shown: Int,
    val chips: Int,
    val collisions: Int,
  )

  private data class Rect(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun intersects(o: Rect): Boolean = l < o.r && o.l < r && t < o.b && o.t < b
  }

  private fun rectFor(c: ScreenCandidate, w: Float, h: Float, shift: Float): Rect {
    val top = c.anchorY - h / 2f
    return when (c.side) {
      RelativeDirection.LEFT -> {
        val right = c.anchorX - c.gapPx - shift
        Rect(right - w, top, right, top + h)
      }
      RelativeDirection.RIGHT -> {
        val left = c.anchorX + c.gapPx + shift
        Rect(left, top, left + w, top + h)
      }
      RelativeDirection.AHEAD -> {
        val bottom = c.anchorY - c.gapPx - shift
        Rect(c.anchorX - w / 2f, bottom - h, c.anchorX + w / 2f, bottom)
      }
    }
  }

  /** Candidates must be sorted nearest-first; nearest wins every collision. */
  fun place(
    candidates: List<ScreenCandidate>,
    maxFull: Int = MAX_FULL_LABELS,
    maxShiftPx: Float = MAX_LATERAL_SHIFT_PX,
  ): PlaceResult {
    val placed = ArrayList<Rect>()
    val out = ArrayList<Placement>(candidates.size)
    var shown = 0
    var chips = 0
    var collisions = 0
    val shiftSteps = listOf(0f, maxShiftPx / 3f, maxShiftPx * 2f / 3f, maxShiftPx)
    for (c in candidates) {
      var chosen: Rect? = null
      var chosenShift = 0f
      if (shown < maxFull) {
        for (shift in shiftSteps) {
          val r = rectFor(c, c.width, c.height, shift)
          if (placed.none { it.intersects(r) }) {
            chosen = r
            chosenShift = shift
            break
          }
        }
      }
      if (chosen != null) {
        if (chosenShift > 0f) collisions++
        placed += chosen
        shown++
        out += Placement(c.id, chosen.l, chosen.t, chosen.r - chosen.l, chosen.b - chosen.t, isChip = false, shiftedPx = chosenShift)
        continue
      }
      collisions++
      // Distance-only chip: try outward slots; if all collide still place it (never hide silently).
      var chipRect = rectFor(c, c.chipWidth, c.chipHeight, 0f)
      for (shift in shiftSteps) {
        val r = rectFor(c, c.chipWidth, c.chipHeight, shift)
        chipRect = r
        if (placed.none { it.intersects(r) }) break
      }
      placed += chipRect
      chips++
      out += Placement(c.id, chipRect.l, chipRect.t, chipRect.r - chipRect.l, chipRect.b - chipRect.t, isChip = true, shiftedPx = 0f)
    }
    return PlaceResult(out, shown, chips, collisions)
  }
}

/** Latest label stats for the Details / Analysis health panel. */
object StreetLabelTelemetry {
  @Volatile var shown: Int = 0
  @Volatile var chips: Int = 0
  @Volatile var collisions: Int = 0

  fun line(): String = "Labels: shown=$shown, chips=$chips, collisions=$collisions"
}
