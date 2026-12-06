package com.example.ui.components

import com.example.ui.ds.hudColors
import com.example.ui.ds.HudSign
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.HudType
import com.example.ui.ds.hudLine
import com.example.ui.ds.hudSp
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import com.example.domain.ordinalFor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.ui.theme.RoadSemanticColors
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.AheadTimelineEntry
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.FeatureType
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.NameOrder
import com.example.data.model.PassByRelation
import com.example.data.model.RelativeDirection
import com.example.data.model.RoadFeature
import com.example.data.model.UnitSystem
import com.example.domain.GeoMath
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.theme.LocalRoadColors
import com.example.ui.theme.NotoArabicFontFamily
import com.example.ui.theme.RoadColors
import com.example.ui.theme.RobotoFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt

/** Roundabout name + every exit (ordinal + street) in one block; passed exits are dimmed. */
@Composable
internal fun RoundaboutExitsBlock(
  overview: com.example.domain.RoundaboutOverview,
  passedExits: Int,
  nameOrder: NameOrder,
  nameSp: Float,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("roundabout_exits_block")) {
    val title = overview.name?.let { inlineBilingualName(it, nameOrder) }
    Text(
      text = if (title != null) stringResource(R.string.roundabout_named, title) else stringResource(R.string.feature_roundabout),
      fontSize = hudSp(nameSp.sp, HudRole.PRIMARY),
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
    )
    for (e in overview.exits) {
      Text(
        text = stringResource(R.string.roundabout_exit_line, e.ordinal, inlineBilingualName(e.name, nameOrder)),
        fontSize = hudSp((nameSp - 2f).sp, HudRole.SECONDARY),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.alpha(if (e.ordinal <= passedExits) 0.45f else 1f),
      )
    }
  }
}

/**
 * Extra hint under a row: bridge / tunnel without exits, sharp curve angle.
 * "No exit" is claimed only for the known span; past the loaded data it says so instead.
 */
@Composable
internal fun ladderRowNote(row: RoadLadderRow, unitSystem: UnitSystem): String? {
  val end = row.spanEndMeters
  val angle = row.curveAngleDeg
  return when {
    end != null && row.noExitInSpan && row.spanBeyondLoaded -> stringResource(R.string.ladder_no_exit_loaded_range)
    end != null && row.noExitInSpan ->
      stringResource(R.string.ladder_no_exit_for, formatRoadDistance(end - row.distanceMeters.coerceAtLeast(0.0), unitSystem))
    angle != null -> stringResource(R.string.ladder_curve_angle, angle.roundToInt())
    row.slowLaneEntryMeters != null -> stringResource(R.string.enter_slow_lane_in, formatRoadDistance(row.slowLaneEntryMeters, unitSystem))
    else -> null
  }
}

@Composable
internal fun blockedReasonText(branch: RoadLadderBranch?): String =
  stringResource(
    when (branch?.blockedReason) {
      BlockedReason.NO_ACCESS -> R.string.blocked_no_access
      BlockedReason.ACROSS_MEDIAN -> R.string.relation_across_median
      else -> R.string.branch_blocked_reason
    },
  )

/** Title for a row without a branch: its own name, else the feature type (Bridge, Sharp curve, ...). */
@Composable
internal fun ladderRowTitle(row: RoadLadderRow, nameOrder: NameOrder): String =
  if (row.centerName?.hasAny == true) inlineBilingualName(row.centerName, nameOrder) else featureTypeTitle(row.featureType)

/** "R2" / "L1" (localized) for a street on [side], or null when not numbered. */
@Composable
internal fun sideOrdinalLabel(side: RelativeDirection, name: BilingualName?, distanceMeters: Double): String? {
  val n = LocalSideCounting.current.ordinals.ordinalFor(side, name, distanceMeters) ?: return null
  return when (side) {
    RelativeDirection.LEFT -> stringResource(R.string.side_ordinal_left, n)
    RelativeDirection.RIGHT -> stringResource(R.string.side_ordinal_right, n)
    else -> null
  }
}

/** "R2" drawn as a small street-sign plate (light plate, dark letters), then the street name. */
internal fun sidePlated(ordinal: String?, rest: String): androidx.compose.ui.text.AnnotatedString =
  androidx.compose.ui.text.buildAnnotatedString {
    if (ordinal != null) {
      withStyle(
        androidx.compose.ui.text.SpanStyle(
          background = HudSign.plateBg,
          color = HudSign.plateFg,
          fontWeight = FontWeight.SemiBold,
        ),
      ) { append("\u2009$ordinal\u2009") }
      append("  ")
    }
    append(rest)
  }

@Composable
internal fun VerticalBranchNameBlock(
  branch: RoadLadderBranch,
  alignEndSide: Boolean,
  row: RoadLadderRow,
  showTypeLabel: Boolean,
  typeTitle: String,
  showExtras: Boolean,
  unitSystem: UnitSystem,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  maxPrimaryLines: Int,
  primaryColor: Color,
  secondaryColor: Color,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val unnamedFallback =
    if (branch.highway != null) unnamedRoadWithClassText(branch.highway)
    else stringResource(R.string.ladder_unnamed_street)
  val unknownDest = stringResource(R.string.ladder_unknown_dest)

  val (resolvedPrimary, resolvedSecondary) =
    if (row.isSlowRoadStretch) {
      val sideLabel =
        if (alignEndSide) stringResource(R.string.ladder_slow_road_left)
        else stringResource(R.string.ladder_slow_road_right)
      val (nFirst, nSecond) = resolveDisplayLines(branch.name, nameOrder)
      val subName = nFirst ?: nSecond
      val endRange = row.slowRoadEndDistMeters?.let { "→ ${formatRoadDistance(it, unitSystem)}" }
      val sub = listOfNotNull(subName, endRange).joinToString(" · ").takeIf { it.isNotBlank() }
      sideLabel to sub
    } else if (branch.isExitRamp) {
      val (destFirst, destSecond) = resolveDisplayLines(branch.name, nameOrder)
      val dest = branch.leadsTo?.takeIf { it.isNotBlank() } ?: destFirst ?: destSecond ?: unknownDest
      stringResource(R.string.ladder_ramp_to_format, dest) to null
    } else if (branch.name.hasAny) {
      resolveDisplayLines(branch.name, nameOrder)
    } else {
      unnamedFallback to null
    }

  val primaryLine = resolvedPrimary ?: resolvedSecondary ?: unnamedFallback
  val secondaryLine = if (resolvedPrimary != null) resolvedSecondary else null

  val relSuffix =
    when (branch.passByRelation) {
      PassByRelation.DIRECT -> stringResource(R.string.relation_direct)
      PassByRelation.VIA_FRONTAGE_OR_RAMP -> stringResource(R.string.relation_via_slow_road)
      PassByRelation.ACROSS_MEDIAN -> stringResource(R.string.relation_across_median)
      PassByRelation.GRADE_SEPARATED -> branch.leadsTo ?: stringResource(R.string.relation_overpass)
      PassByRelation.NOT_CONNECTED -> stringResource(R.string.relation_not_connected)
      null -> null
    }

  val (statusTint, statusWord) =
    when (branch.status) {
      BranchStatus.OPEN -> roadColors.openText to stringResource(R.string.entry_open)
      BranchStatus.BLOCKED -> roadColors.blockedText to stringResource(R.string.entry_blocked)
      BranchStatus.UNVERIFIED -> roadColors.unverifiedText to stringResource(R.string.entry_unverified)
    }

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    val primaryDir = if (GeoMath.isRtlScript(primaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides primaryDir) {
      WordWrapNoEllipsisText(
        text = primaryLine,
        preferredSp = metrics.primarySp,
        minSp = 16f,
        fontWeight = FontWeight.Bold,
        color = primaryColor,
        fontFamily = if (BilingualName.containsArabic(primaryLine)) NotoArabicFontFamily else RobotoFontFamily,
        maxLines = Int.MAX_VALUE,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (!secondaryLine.isNullOrBlank()) {
      val secDir = if (GeoMath.isRtlScript(secondaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides secDir) {
        WordWrapNoEllipsisText(
          text = secondaryLine,
          preferredSp = metrics.secondarySp,
          minSp = 13f,
          fontWeight = FontWeight.Normal,
          color = secondaryColor,
          fontFamily = if (BilingualName.containsArabic(secondaryLine)) NotoArabicFontFamily else RobotoFontFamily,
          maxLines = Int.MAX_VALUE,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    if (showExtras) {
      ExtraRowContextText(
        row = row,
        nameOrder = nameOrder,
        primaryColor = primaryColor,
      )
    }

    val metaPrefix = listOfNotNull(if (showTypeLabel) typeTitle else null, relSuffix).joinToString(" · ")
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (metaPrefix.isNotEmpty()) {
        Text(
          text = metaPrefix,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
          fontWeight = FontWeight.Medium,
          color = secondaryColor,
          style = TextStyle(lineBreak = LineBreak.Simple),
        )
        Text(
          text = "·",
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          color = secondaryColor,
        )
      }
      if (branch.status == BranchStatus.BLOCKED) {
        BlockedChip(text = blockedReasonText(branch))
      } else {
        Text(
          text = statusWord,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = statusTint,
        )
      }
    }
  }
}

@Composable
internal fun CenterEventNameBlock(
  row: RoadLadderRow,
  showTypeLabel: Boolean,
  typeTitle: String,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  maxPrimaryLines: Int,
  primaryColor: Color,
  secondaryColor: Color,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val contName = row.continuesAsName
  val (resolvedPrimary, resolvedSecondary) =
    if (contName != null && contName.hasAny) {
      val (cPrimary, cSec) = resolveDisplayLines(contName, nameOrder)
      val contDisplay = cPrimary ?: cSec ?: typeTitle
      stringResource(R.string.ladder_road_continues_as, contDisplay) to null
    } else {
      resolveDisplayLines(row.centerName, nameOrder)
    }
  val primaryLine = resolvedPrimary ?: resolvedSecondary ?: typeTitle
  val secondaryLine = if (resolvedPrimary != null) resolvedSecondary else null

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    val primaryDir = if (GeoMath.isRtlScript(primaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides primaryDir) {
      WordWrapNoEllipsisText(
        text = primaryLine,
        preferredSp = metrics.primarySp,
        minSp = 16f,
        fontWeight = FontWeight.Bold,
        color = primaryColor,
        fontFamily = if (BilingualName.containsArabic(primaryLine)) NotoArabicFontFamily else RobotoFontFamily,
        maxLines = Int.MAX_VALUE,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    if (!secondaryLine.isNullOrBlank()) {
      val secDir = if (GeoMath.isRtlScript(secondaryLine)) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides secDir) {
        WordWrapNoEllipsisText(
          text = secondaryLine,
          preferredSp = metrics.secondarySp,
          minSp = 13f,
          fontWeight = FontWeight.Normal,
          color = secondaryColor,
          fontFamily = if (BilingualName.containsArabic(secondaryLine)) NotoArabicFontFamily else RobotoFontFamily,
          maxLines = Int.MAX_VALUE,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    ExtraRowContextText(
      row = row.copy(continuesAsName = null),
      nameOrder = nameOrder,
      primaryColor = primaryColor,
    )

    val isBlockedFeature = row.featureType == FeatureType.DEAD_END || row.featureType == FeatureType.BARRIER || row.featureType == FeatureType.ROAD_WORKS
    val statusText = if (isBlockedFeature) stringResource(R.string.entry_blocked) else stringResource(R.string.entry_open)
    val statusColor = if (isBlockedFeature) roadColors.blockedText else roadColors.openText
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (showTypeLabel) {
        Text(
          text = typeTitle,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
          fontWeight = FontWeight.Medium,
          color = secondaryColor,
        )
        Text(text = "·", fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY), color = secondaryColor)
      }
      if (isBlockedFeature) {
        BlockedChip(text = statusText)
      } else {
        Text(
          text = statusText,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = statusColor,
        )
      }
    }
  }
}

@Composable
private fun ExtraRowContextText(
  row: RoadLadderRow,
  nameOrder: NameOrder,
  primaryColor: Color,
) {
  val contName = row.continuesAsName
  if (contName != null && contName.hasAny) {
    val (cPrimary, cSec) = resolveDisplayLines(contName, nameOrder)
    val contDisplay = cPrimary ?: cSec ?: ""
    if (contDisplay.isNotBlank()) {
      Text(
        text = stringResource(R.string.ladder_road_continues_as, contDisplay),
        fontFamily = if (BilingualName.containsArabic(contDisplay)) NotoArabicFontFamily else RobotoFontFamily,
        fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
        lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        color = primaryColor,
        style = TextStyle(lineBreak = LineBreak.Simple),
      )
    }
  }

  val fMain = row.forkMainName
  if (row.featureType == FeatureType.FORK && fMain != null) {
    val (mPrimary, mSec) = resolveDisplayLines(fMain, nameOrder)
    val mainText = mPrimary ?: mSec
    val mainBadge = stringResource(R.string.ladder_main_branch_tag)
    val combined = if (!mainText.isNullOrBlank()) "$mainBadge · $mainText" else mainBadge
    Text(
      text = combined,
      fontFamily = if (BilingualName.containsArabic(combined)) NotoArabicFontFamily else RobotoFontFamily,
      fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
      lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.primary,
      style = TextStyle(lineBreak = LineBreak.Simple),
    )
  }
}

/**
 * Renders text wrapping strictly on word boundaries (LineBreak.Simple) with zero mid-word breaks
 * and zero ellipsis. Shrinks slightly down to [minSp] only if a single word or [maxLines] would overflow.
 */
@Composable
private fun WordWrapNoEllipsisText(
  text: String,
  preferredSp: Float,
  minSp: Float,
  fontWeight: FontWeight,
  color: Color,
  fontFamily: FontFamily,
  maxLines: Int,
  modifier: Modifier = Modifier,
) {
  val textMeasurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val words = remember(text) { text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }

  BoxWithConstraints(modifier = modifier) {
    val maxWidthPx = with(density) { maxWidth.toPx() }.toInt().coerceAtLeast(1)
    val chosenSizeSp =
      remember(text, maxWidthPx, preferredSp, minSp, fontWeight, fontFamily, maxLines) {
        var sizeSp = preferredSp
        val floorSp = minSp.coerceAtMost(preferredSp)
        var found = floorSp
        while (sizeSp >= floorSp - 0.01f) {
          val candidateSp = sizeSp.coerceAtLeast(floorSp)
          val style =
            TextStyle(
              fontFamily = fontFamily,
              fontSize = candidateSp.sp,
              lineHeight = (candidateSp * 1.15f).sp,
              fontWeight = fontWeight,
              lineBreak = LineBreak.Simple,
            )
          val fullRes =
            textMeasurer.measure(
              text = text,
              style = style,
              maxLines = maxLines,
              softWrap = true,
              overflow = TextOverflow.Clip,
              constraints = Constraints(maxWidth = maxWidthPx),
            )
          val anyWordSplit =
            words.any { w ->
              val wRes =
                textMeasurer.measure(
                  text = w,
                  style = style,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Clip,
                  constraints = Constraints(maxWidth = maxWidthPx),
                )
              wRes.hasVisualOverflow || wRes.lineCount > 1
            }
          if (!fullRes.hasVisualOverflow && !anyWordSplit) {
            found = candidateSp
            break
          }
          sizeSp -= 1f
        }
        found
      }

    Text(
      text = text,
      style =
        TextStyle(
          fontFamily = fontFamily,
          fontSize = chosenSizeSp.sp,
          lineHeight = (chosenSizeSp * 1.15f).sp,
          fontWeight = fontWeight,
          color = color,
          lineBreak = LineBreak.Simple,
        ),
      maxLines = maxLines,
      softWrap = true,
      overflow = TextOverflow.Clip,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

internal fun ladderTypeIcon(type: FeatureType): ImageVector =
  when (type) {
    FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT -> Icons.Default.Loop
    FeatureType.FORK -> Icons.AutoMirrored.Filled.CallSplit
    FeatureType.MERGE, FeatureType.ENTRY, FeatureType.SLOW_ENTRY -> Icons.AutoMirrored.Filled.MergeType
    FeatureType.OFF_RAMP, FeatureType.ON_RAMP,
    FeatureType.INTERCHANGE, FeatureType.CLOVERLEAF,
    FeatureType.DIAMOND, FeatureType.TRUMPET, FeatureType.DIRECTIONAL -> Icons.AutoMirrored.Filled.AltRoute
    FeatureType.SHARP_CURVE, FeatureType.HAIRPIN, FeatureType.WINDING_ROAD -> Icons.Default.TurnLeft
    FeatureType.U_TURN, FeatureType.MEDIAN_OPENING -> Icons.Default.UTurnLeft
    FeatureType.DEAD_END, FeatureType.BARRIER, FeatureType.ROAD_WORKS, FeatureType.SPEED_BUMP -> Icons.Default.Warning
    FeatureType.BRIDGE, FeatureType.OVERPASS_ABOVE, FeatureType.UNDERPASS_BELOW, FeatureType.TUNNEL -> Icons.Default.ArrowUpward
    FeatureType.SERVICE_ROAD, FeatureType.FRONTAGE_ROAD -> Icons.Default.Home
    else -> Icons.Default.Directions
  }

/** Red "Blocked" chip (audit 12): never tiny coloured text; 16dp warning icon so state is not colour-only. */
@Composable
internal fun BlockedChip(text: String, modifier: Modifier = Modifier) {
  val c = hudColors().danger
  Row(
    modifier = modifier.clip(HudShape.pill).background(c.copy(alpha = HudAlpha.subtle), HudShape.pill).padding(horizontal = HudSpace.sm, vertical = HudSpace.xs / 2),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(HudSpace.xs),
  ) {
    Icon(Icons.Default.Warning, contentDescription = null, tint = c, modifier = Modifier.size(16.dp))
    HudText(text = text, role = HudTextRole.FOOTNOTE, color = c, weight = FontWeight.Bold, maxLines = 1)
  }
}
