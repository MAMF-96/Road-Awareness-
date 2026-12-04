package com.example.data.model

import androidx.compose.runtime.Immutable

enum class LaneArrow {
  LEFT,
  SLIGHT_LEFT,
  THROUGH,
  SLIGHT_RIGHT,
  RIGHT,
  MERGE_LEFT,
  MERGE_RIGHT,
  REVERSE,
  NONE,
}

/** One lane, listed left to right in the direction of travel. */
@Immutable
data class Lane(val arrows: List<LaneArrow>) {
  /** True when this lane is marked for a branch leaving in [dir] (slight turns count as that side). */
  fun serves(dir: RelativeDirection): Boolean =
    arrows.any {
      when (dir) {
        RelativeDirection.LEFT -> it == LaneArrow.LEFT || it == LaneArrow.SLIGHT_LEFT || it == LaneArrow.MERGE_LEFT
        RelativeDirection.RIGHT -> it == LaneArrow.RIGHT || it == LaneArrow.SLIGHT_RIGHT || it == LaneArrow.MERGE_RIGHT
        RelativeDirection.AHEAD -> it == LaneArrow.THROUGH
      }
    }
}

private fun arrowOf(token: String): LaneArrow? =
  when (token.trim().lowercase()) {
    "left", "sharp_left" -> LaneArrow.LEFT
    "slight_left" -> LaneArrow.SLIGHT_LEFT
    "through" -> LaneArrow.THROUGH
    "slight_right" -> LaneArrow.SLIGHT_RIGHT
    "right", "sharp_right" -> LaneArrow.RIGHT
    "merge_to_left" -> LaneArrow.MERGE_LEFT
    "merge_to_right" -> LaneArrow.MERGE_RIGHT
    "reverse" -> LaneArrow.REVERSE
    else -> null // "none", "", unknown values
  }

/** Parses "left|through|through;right|right". Empty when absent or when no lane carries an arrow. */
fun parseTurnLanes(raw: String?): List<Lane> {
  if (raw.isNullOrBlank()) return emptyList()
  val lanes =
    raw.split('|').map { part ->
      Lane(part.split(';').mapNotNull(::arrowOf).ifEmpty { listOf(LaneArrow.NONE) })
    }
  return if (lanes.all { it.arrows == listOf(LaneArrow.NONE) }) emptyList() else lanes
}

/**
 * Lanes for travel along [tags]' way: forward = with the way's node order. Plain turn:lanes is used
 * only on one-way roads, where it is unambiguous.
 */
fun parseLanesFor(tags: OsmTags, forward: Boolean): List<Lane> {
  val oneway = tags.effectiveOneway()
  val plain = tags.turnLanes?.takeIf { (oneway == "yes" && forward) || (oneway == "-1" && !forward) }
  return parseTurnLanes(if (forward) tags.turnLanesForward ?: plain else tags.turnLanesBackward ?: plain)
}
