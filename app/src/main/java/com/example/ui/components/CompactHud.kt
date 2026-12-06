package com.example.ui.components

import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudSign
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.hudColors
import com.example.ui.ds.hudLine
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudSp
import androidx.compose.foundation.background
import com.example.ui.ds.LocalHudWindow
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import com.example.data.model.BranchStatus
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.TravelMode
import com.example.ui.RoadHudUiState

/**
 * Fix Pass 4 / B + C: thin top HUD.
 * Line 1: road name "EN · AR" (+ small position arrow) + Driving/Walking toggle.
 * Line 2: NEXT card (distance >= 24sp, side icon, nearest upcoming street >= 18sp) + "L n · R n" (next 500 m).
 * Optional: 2-row ladder (Ladder/Both modes), schematic strip, pull-down handle (opens the full ladder sheet).
 */
@Composable
internal fun CompactHudContent(
  uiState: RoadHudUiState,
  isLandscape: Boolean,
  windowWidthDp: Int,
  maxScreenHeight: Dp,
  onSelectFeature: (Int) -> Unit,
  onOpenWholeRoad: () -> Unit,
  onOpenInspectorSpots: () -> Unit,
  onModeSelected: ((TravelMode) -> Unit)?,
  modifier: Modifier = Modifier,
  emptyContent: @Composable () -> Unit = {},
  /** Off-road with a chosen road: clear / direction controls (else they would only live in the expanded panel). */
  offRoadControls: (@Composable () -> Unit)? = null,
) {
  val displayMode = uiState.settings.streetDisplayMode
  val showLadderPanel = displayMode.showsLadderPanel
  // Car head units / tablets: wide (>= 960 dp) screens get bigger text + touch targets; big landscape ones a persistent ladder.
  val hudWindow = LocalHudWindow.current
  val wide = hudWindow.wide
  val bigScreen = hudWindow.bigScreen
  val bigLandscape = isLandscape && bigScreen
  // Short landscape (< 520 dp, e.g. 1024x600 head units at 480 dp usable): essentials only, no optional schematic.
  val shortLandscape = isLandscape && hudWindow.shortHeight
  val showSchematic = uiState.settings.showSchematic(isLandscape) && !shortLandscape
  val displayRoadCandidate = uiState.matchResult.primary ?: uiState.offRoadState.selectedCandidate?.candidate
  val unit = uiState.effectiveUnitSystem
  val nameOrder = LocalNameOrder.current

  val ladder =
    remember(uiState.features, uiState.timelineEntries, uiState.selectedFeatureIndex, uiState.horizonStoppedAtUnloadedBorder) {
      RoadLadderBuilder.buildLadder(
        features = uiState.features,
        timelineEntries = uiState.timelineEntries,
        selectedFeatureIndex = uiState.selectedFeatureIndex,
        ladderOrder = com.example.data.model.LadderOrder.NEAREST_AT_TOP,
        horizonStoppedAtUnloadedBorder = uiState.horizonStoppedAtUnloadedBorder,
      )
    }
  // NEXT = nearest real street. A slow-road stretch beside you is not a street to take, so it
  // only shows when nothing else is ahead (otherwise it read as "you are on Slow road").
  val nextRow =
    ladder.rows.firstOrNull { !it.isLoadingContinues && !it.isSlowRoadStretch }
      ?: ladder.rows.firstOrNull { !it.isLoadingContinues }
  // L/R counts cover the whole fixed horizon (~3 km), not a speed-based range (project brief).
  val lrRange = uiState.settings.horizonDistanceMeters
  val (leftNear, rightNear) =
    remember(ladder, lrRange) {
      var l = 0
      var r = 0
      for (row in ladder.rows) {
        if (row.isLoadingContinues || row.distanceMeters > lrRange) continue
        l += row.leftBranches.size
        r += row.rightBranches.size
      }
      l to r
    }

  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).testTag("compact_hud"),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    // Line 1: position arrow + "EN · AR" + Driving/Walking toggle (inside the HUD row)
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Navigation,
        contentDescription = stringResource(R.string.ladder_you_are_here),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
      HeaderRoadNameSlot(
        uiState = uiState,
        displayRoadCandidate = displayRoadCandidate,
        maxArabicFontSize = hudSp(18.sp, HudRole.PRIMARY),
        minArabicFontSize = hudSp(16.sp, HudRole.PRIMARY),
        maxEnglishFontSize = hudSp(17.sp, HudRole.PRIMARY),
        minEnglishFontSize = hudSp(16.sp, HudRole.PRIMARY),
        onOpenInspectorSpots = onOpenInspectorSpots,
        inline = true,
        modifier = Modifier.weight(1f),
      )
      val limitKmh = displayRoadCandidate?.way?.tags?.maxspeedKmh
      if (limitKmh != null && uiState.travelMode == TravelMode.DRIVING) {
        SpeedLimitBadge(
          limitKmh = limitKmh,
          speedKmh = (uiState.location?.speedMps ?: 0.0) * 3.6,
          imperial = unit == com.example.data.model.UnitSystem.IMPERIAL,
        )
      }
      if (onModeSelected != null) {
        CompactModeSegmentedControl(
          selectedMode = uiState.travelMode,
          compactHeight = hudTouch(36.dp),
          onSelect = onModeSelected,
        )
      }
    }

    offRoadControls?.invoke()

    // Line 2: NEXT card
    if (nextRow != null) {
      // Fix action sits beside the card so labelling never needs the expanded panel.
      val nextFeature = uiState.features.firstOrNull { it.index == nextRow.featureIndex }
      Row(verticalAlignment = Alignment.CenterVertically) {
      Box(modifier = Modifier.weight(1f)) {
      HudNextCard(
        row = nextRow,
        stacked = isLandscape,
        big = bigScreen,
        leftCount = leftNear,
        rightCount = rightNear,
        unitText = formatRoadDistance(nextRow.distanceMeters, unit),
        nameText =
          if (nextRow.isSlowRoadStretch) {
            val side =
              if (nextRow.leftBranches.isNotEmpty()) stringResource(R.string.ladder_slow_road_left)
              else stringResource(R.string.ladder_slow_road_right)
            androidx.compose.ui.text.AnnotatedString(side)
          } else {
            val br = nextRow.leftBranches.firstOrNull() ?: nextRow.rightBranches.firstOrNull() ?: nextRow.aheadBranch
            val brSide =
              when {
                nextRow.leftBranches.isNotEmpty() -> com.example.data.model.RelativeDirection.LEFT
                nextRow.rightBranches.isNotEmpty() -> com.example.data.model.RelativeDirection.RIGHT
                else -> com.example.data.model.RelativeDirection.AHEAD
              }
            val ord = if (br != null) sideOrdinalLabel(brSide, br.name, nextRow.distanceMeters) else null
            val title = if (br != null) stackedBilingualName(br.name.takeIf { it.hasAny } ?: nextRow.centerName, nameOrder) else if (nextRow.centerName?.hasAny == true) stackedBilingualName(nextRow.centerName, nameOrder) else ladderRowTitle(nextRow, nameOrder)
            val note = ladderRowNote(nextRow, unit)
            sidePlated(ord, if (note != null) "$title · $note" else title)
          },
        onClick = { nextRow.featureIndex?.let(onSelectFeature) },
      )
      }
      if (nextFeature != null && nextFeature.branches.isNotEmpty()) JunctionLabelFixRow(nextFeature, Modifier)
      }
    } else {
      emptyContent()
    }

    // "Counting from: <bridge>" with a clear button (set by long-pressing a ladder row).
    LocalSideCounting.current.anchorLabel?.let { label ->
      val counting = LocalSideCounting.current
      Row(
        modifier = Modifier.fillMaxWidth().testTag("hud_count_anchor"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = stringResource(R.string.count_from_label, label),
          fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
          fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.IconButton(
          onClick = counting.onClearAnchor,
          modifier = Modifier.size(hudTouch(40.dp)).testTag("hud_count_anchor_clear"),
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = stringResource(R.string.count_from_clear),
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    if (uiState.isLoadingAhead) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Default.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Text(
          text = stringResource(R.string.hud_loading_ahead),
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.testTag("hud_loading_ahead"),
        )
      }
    }

    if ((showLadderPanel || bigLandscape) && ladder.rows.size > 1) {
      RoadLadderSection(
        features = uiState.features,
        timelineEntries = uiState.timelineEntries,
        selectedFeatureIndex = uiState.selectedFeatureIndex,
        ladderOrder = uiState.settings.ladderOrder,
        unitSystem = unit,
        horizonStoppedAtUnloadedBorder = uiState.horizonStoppedAtUnloadedBorder,
        compactMode = true,
        onSelectFeature = onSelectFeature,
        onExpandRequest = onOpenWholeRoad,
        textSize = uiState.settings.ladderTextSize,
        nameOrder = uiState.settings.nameOrder,
        isLandscape = isLandscape,
        windowWidthDp = windowWidthDp,
        isUpdatingState = uiState.isLadderUpdatingState,
        roundabout = uiState.roundabout,
        roundaboutPassedExits = uiState.roundaboutPassedExits,
        visibleRowCount = if (bigLandscape) 40 else if (isLandscape) 4 else 2,
        limitToVisibleRows = !bigLandscape,
        nameSpOverride = if (bigScreen) 18f else null,
        // Landscape panel height is bounded: the ladder takes what is left, so NEXT card + pull handle always stay visible.
        modifier = if (isLandscape) Modifier.fillMaxWidth().weight(1f, fill = false) else Modifier.fillMaxWidth(),
      )
    }

    if (showSchematic) {
      val schematicFeature = uiState.selectedFeature ?: uiState.features.firstOrNull { it.distanceMeters >= 0.0 }
      // Portrait: thin strip (<= 72 dp); landscape keeps the taller illustration.
      val stripMax = if (isLandscape) minOf(maxScreenHeight * 0.26f, 110.dp) else 72.dp
      RoadSchematicCanvas(
        feature = schematicFeature,
        travelMode = uiState.travelMode,
        offRoadState = uiState.offRoadState,
        dividedRoadSideOffsetMeters = uiState.dividedRoadSideOffsetMeters,
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = stripMax).height(stripMax).testTag("hud_schematic_strip"),
      )
    }

    HudPullHandle(onOpen = onOpenWholeRoad, minHeight = hudTouch(48.dp))
  }
}

@Composable
private fun HudNextCard(
  row: RoadLadderRow,
  /** Narrow side panel (landscape): distance row on top, the name gets the full card width below. */
  stacked: Boolean,
  big: Boolean,
  leftCount: Int,
  rightCount: Int,
  unitText: String,
  nameText: androidx.compose.ui.text.AnnotatedString,
  onClick: () -> Unit,
) {
  val accent = MaterialTheme.colorScheme.primary
  val icon =
    when {
      row.isSlowRoadStretch -> Icons.Filled.MergeType
      row.leftBranches.isNotEmpty() -> Icons.Default.TurnLeft
      row.rightBranches.isNotEmpty() -> Icons.Default.TurnRight
      else -> Icons.Default.Navigation
    }
  val nextLabel = stringResource(R.string.hud_next)
  val cardModifier =
    Modifier
      .fillMaxWidth()
      .heightIn(min = hudTouch(48.dp))
      .clip(HudShape.sm)
      .background(hudColors().onSurface.copy(alpha = HudAlpha.faint))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 6.dp)
      .semantics { contentDescription = "$nextLabel $unitText $nameText" }
      .testTag("hud_next_card")
  val distance: @Composable () -> Unit = {
    Text(
      text = unitText,
      fontSize = hudSp(if (big) 40.sp else 32.sp, HudRole.DISTANCE),
      lineHeight = hudLine(if (big) 40.sp else 32.sp, if (big) 46.sp else 38.sp, HudRole.DISTANCE),
      fontWeight = FontWeight.ExtraBold,
      style = TextStyle(fontFeatureSettings = "tnum"),
      color = accent,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.widthIn(min = 64.dp).testTag("hud_next_distance"),
    )
  }
  val arrow: @Composable () -> Unit = {
    Icon(imageVector = icon, contentDescription = null, tint = hudColors().onSurface, modifier = Modifier.size(26.dp))
  }
  val name: @Composable (Modifier) -> Unit = { mod ->
    ShrinkToFitName(text = nameText, startSp = if (big) 20 else 18, modifier = mod.testTag("hud_next_name"))
  }
  val branch = row.leftBranches.firstOrNull() ?: row.rightBranches.firstOrNull() ?: row.aheadBranch
  val blocked = !row.isSlowRoadStretch && branch?.status == BranchStatus.BLOCKED
  val entryChip: @Composable () -> Unit = {
    if (blocked) {
      Text(
        text = blockedReasonText(branch),
        fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
        fontWeight = FontWeight.Bold,
        color = hudColors().danger,
        maxLines = 1,
        softWrap = false,
        modifier =
          Modifier
            .clip(HudShape.xs)
            .background(hudColors().danger.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("hud_entry_chip"),
      )
    }
  }
  val lrCd = stringResource(R.string.hud_lr_counts_cd, leftCount, rightCount)
  val lrChip: @Composable () -> Unit = {
    if (leftCount + rightCount > 0) {
      Text(
        text = stringResource(R.string.hud_lr_counts, leftCount, rightCount),
        fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        color = hudColors().onSurface.copy(alpha = HudAlpha.opaque),
        maxLines = 1,
        softWrap = false,
        modifier =
          Modifier
            .clip(HudShape.xs)
            .background(hudColors().onSurface.copy(alpha = HudAlpha.faint))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics { contentDescription = lrCd }
            .testTag("hud_lr_chip"),
      )
    }
  }
  if (stacked) {
    Column(modifier = cardModifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        distance()
        arrow()
        Spacer(modifier = Modifier.weight(1f))
        entryChip()
        lrChip()
      }
      name(Modifier.fillMaxWidth())
    }
  } else {
    val bigText = LocalDensity.current.fontScale >= 1.3f
    Row(
      modifier = cardModifier,
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      distance()
      arrow()
      if (bigText) {
        // Large font scale: L/R counts drop to a second line so the name keeps the width.
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          name(Modifier.fillMaxWidth())
          lrChip()
        }
        entryChip()
      } else {
        name(Modifier.weight(1f))
        entryChip()
        lrChip()
      }
    }
  }
}

/** One line from 18sp down to 16sp; wraps to a 2nd line only if still too long. Never ellipsis, never mid-word. */
@Composable
private fun ShrinkToFitName(text: androidx.compose.ui.text.AnnotatedString, startSp: Int = 18, modifier: Modifier = Modifier) {
  val measurer = rememberTextMeasurer()
  val sizeClass = LocalHudSizeClass.current
  val start = sizeClass.glanceSp(startSp.toFloat(), HudRole.PRIMARY).toInt()
  val floorSp = sizeClass.glanceSp(16f, HudRole.PRIMARY).toInt()
  val nameLines = text.text.count { it == '\n' } + 1 // stacked names: each line must fit on its own
  BoxWithConstraints(modifier = modifier) {
    val maxWidthPx = constraints.maxWidth
    val size =
      remember(text, maxWidthPx, start, floorSp) {
        var sp = start
        while (sp > floorSp) {
          val r =
            measurer.measure(
              text = text,
              style = TextStyle(fontSize = sp.sp, fontWeight = FontWeight.Bold),
              softWrap = false,
              maxLines = nameLines,
              constraints = Constraints(maxWidth = maxWidthPx),
            )
          if (!r.hasVisualOverflow) break
          sp--
        }
        sp
      }
    Text(
      text = text,
      fontSize = size.sp,
      lineHeight = (size + 4).sp,
      fontWeight = FontWeight.Bold,
      color = hudColors().onSurface,
      maxLines = nameLines * 2,
      softWrap = true,
      overflow = TextOverflow.Clip,
      style = TextStyle(lineBreak = LineBreak.Heading),
    )
  }
}

/** Slim pull-down handle: tap or drag down opens the full ladder sheet. */
@Composable
private fun HudPullHandle(onOpen: () -> Unit, minHeight: Dp = 48.dp) {
  var drag by remember { mutableFloatStateOf(0f) }
  val label = stringResource(R.string.hud_open_ladder)
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = minHeight) // only way into the ladder: full in-car touch target (audit 17)
        .clickable(role = Role.Button, onClickLabel = label) {
          TouchTelemetry.recordControlHandled("hud_pull_handle")
          onOpen()
        }
        .pointerInput(Unit) {
          detectVerticalDragGestures(
            onDragStart = { drag = 0f },
            onDragEnd = {
              if (drag > 18f) {
                TouchTelemetry.recordControlHandled("hud_pull_handle")
                onOpen()
              }
              drag = 0f
            },
            onDragCancel = { drag = 0f },
            onVerticalDrag = { _, amount -> drag += amount },
          )
        }
        .semantics { contentDescription = label }
        .testTag("hud_pull_handle"),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier
          .size(width = 36.dp, height = 4.dp)
          .clip(HudShape.pill)
          .background(hudColors().onSurfaceTertiary),
    )
  }
}

/** Fix #7: OSM maxspeed of the matched road; turns red when driving > limit + 5 km/h. */
@Composable
private fun SpeedLimitBadge(limitKmh: Int, speedKmh: Double, imperial: Boolean) {
  val over = speedKmh > limitKmh + SPEED_LIMIT_TOLERANCE_KMH
  val shown = if (imperial) (limitKmh / 1.609344).roundToInt() else limitKmh
  val label = stringResource(if (over) R.string.speed_limit_over_cd else R.string.speed_limit_cd, shown)
  val red = HudSign.red
  Box(
    modifier =
      Modifier
        .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
        .clip(CircleShape)
        .background(if (over) red else Color.White)
        .border(3.dp, red, CircleShape)
        .semantics {
          contentDescription = label
          liveRegion = LiveRegionMode.Polite
        }
        .testTag(if (over) "speed_limit_badge_over" else "speed_limit_badge"),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = shown.toString(),
      fontSize = hudSp(HudType.subheadline.fontSize, HudRole.SECONDARY),
      fontWeight = FontWeight.ExtraBold,
      color = if (over) Color.White else Color.Black,
      maxLines = 1,
      softWrap = false,
    )
  }
}

const val SPEED_LIMIT_TOLERANCE_KMH = 5.0
