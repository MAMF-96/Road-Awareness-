package com.example.ui.components

import com.example.ui.ds.hudColors
import com.example.ui.ds.HudColors
import com.example.ui.ds.hudTouch
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudRole
import com.example.ui.ds.HudShape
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

private fun rowPrimaryBranch(row: RoadLadderRow): Pair<RoadLadderBranch?, RelativeDirection> =
  when {
    row.leftBranches.isNotEmpty() -> row.leftBranches.first() to RelativeDirection.LEFT
    row.rightBranches.isNotEmpty() -> row.rightBranches.first() to RelativeDirection.RIGHT
    else -> row.aheadBranch to RelativeDirection.AHEAD
  }

/**
 * One compact line: [distance] [turn icon] [EN · AR] [small trailing tag]. Height ~<= 44dp, no card.
 * A junction with several streets lists each one on its own sub-line (never "+N").
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CompactLadderRowItem(
  row: RoadLadderRow,
  isNearest: Boolean,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
  nameSp: Float,
  onClick: () -> Unit,
) {
  val roadColors = LocalRoadColors.current
  if (row.isLoadingContinues) {
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = hudTouch(36.dp)).padding(horizontal = 6.dp).testTag("ladder_loading_row"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(Icons.Default.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
      Text(
        text = stringResource(R.string.ladder_continues_loading),
        fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    return
  }

  val accent = MaterialTheme.colorScheme.primary
  val counting = LocalSideCounting.current
  val (branch, dir) = rowPrimaryBranch(row)
  val anchorLabel = if (branch != null) inlineBilingualName(branch.name, nameOrder) else ladderRowTitle(row, nameOrder)
  val textColor = hudColors().onSurface
  val distColor = if (isNearest) accent else textColor
  // Every street of the junction is listed (left, ahead, right) -- never "+N", never ellipsis.
  val subLines: List<Triple<ImageVector, androidx.compose.ui.text.AnnotatedString, String?>> =
    if (row.isSlowRoadStretch) {
      val sideLabel =
        if (dir == RelativeDirection.LEFT) stringResource(R.string.ladder_slow_road_left)
        else stringResource(R.string.ladder_slow_road_right)
      listOf(
        Triple(
          Icons.AutoMirrored.Filled.MergeType,
          androidx.compose.ui.text.AnnotatedString(stringResource(R.string.ladder_slow_road_ends_in, sideLabel, formatRoadDistance(row.distanceMeters, unitSystem))),
          null,
        ),
      )
    } else if (branch == null) {
      listOf(Triple(ladderTypeIcon(row.featureType), androidx.compose.ui.text.AnnotatedString(ladderRowTitle(row, nameOrder)), null))
    } else {
      buildList {
        row.leftBranches.forEach {
          val ord = sideOrdinalLabel(RelativeDirection.LEFT, it.name, row.distanceMeters)
          add(Triple(Icons.Default.TurnLeft, sidePlated(ord, inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null))
        }
        row.aheadBranch?.let { add(Triple(Icons.Default.Navigation, androidx.compose.ui.text.AnnotatedString(inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null)) }
        row.rightBranches.forEach {
          val ord = sideOrdinalLabel(RelativeDirection.RIGHT, it.name, row.distanceMeters)
          add(Triple(Icons.Default.TurnRight, sidePlated(ord, inlineBilingualName(it.name, nameOrder)), if (it.status == BranchStatus.BLOCKED) blockedReasonText(it) else null))
        }
      }
    }

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = hudTouch(40.dp))
        .then(if (isNearest) Modifier.background(accent.copy(alpha = HudAlpha.subtle), HudShape.xs) else Modifier)
        .combinedClickable(
          enabled = true,
          onClick = { if (row.featureIndex != null) onClick() },
          // Long-press: count side streets from this point ("2nd right after the bridge").
          onLongClick = { counting.onSetAnchor(anchorLabel, row.distanceMeters) },
        )
        .padding(horizontal = 6.dp, vertical = 3.dp)
        .testTag("ladder_row_${row.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = formatRoadDistance(row.distanceMeters, unitSystem),
      fontSize = hudSp(HudType.secondaryName.fontSize, HudRole.SECONDARY),
      lineHeight = hudLine(HudType.secondaryName.fontSize, 20.sp, HudRole.SECONDARY),
      fontWeight = FontWeight.Bold,
      color = distColor,
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.widthIn(min = 58.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      subLines.forEach { (icon, text, blockedText) ->
        val blocked = blockedText != null
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (blocked) roadColors.blockedText else textColor,
            modifier = Modifier.size(22.dp),
          )
          Text(
            text = text,
            fontSize = hudSp(nameSp.sp, HudRole.PRIMARY),
            lineHeight = hudLine(nameSp.sp, (nameSp + 3f).sp, HudRole.PRIMARY),
            fontWeight = if (isNearest) FontWeight.Bold else FontWeight.SemiBold,
            color = textColor,
            softWrap = true,
            overflow = TextOverflow.Clip,
            style = TextStyle(lineBreak = LineBreak.Simple),
            modifier = Modifier.weight(1f),
          )
          if (blocked) {
            BlockedChip(text = blockedText.orEmpty())
          }
        }
      }
      ladderRowNote(row, unitSystem)?.let { note ->
        Text(
          text = note,
          fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
          lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = roadColors.unverifiedText,
          modifier = Modifier.padding(start = 28.dp).testTag("ladder_row_note_${row.id}"),
        )
      }
    }
  }
}

@Composable
internal fun PassedStreetRow(
  row: RoadLadderRow,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
  primaryColor: Color,
  secondaryColor: Color,
) {
  val branch = (row.leftBranches + row.rightBranches).firstOrNull()
  val name = branch?.name?.primaryText ?: row.centerName?.primaryText ?: stringResource(R.string.trip_unnamed_road)
  val side = if (row.leftBranches.isNotEmpty()) RelativeDirection.LEFT else RelativeDirection.RIGHT
  val sideLabel = stringResource(if (side == RelativeDirection.LEFT) R.string.passed_side_left else R.string.passed_side_right)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = hudTouch(56.dp))
        .alpha(0.5f)
        .padding(horizontal = 16.dp, vertical = 6.dp)
        .testTag("ladder_passed_${row.id}"),
  ) {
    Text(text = "$sideLabel  $name", fontSize = hudSp(HudType.callout.fontSize, HudRole.SECONDARY), fontWeight = FontWeight.SemiBold, color = primaryColor, maxLines = 2, overflow = TextOverflow.Clip)
    Text(
      text = stringResource(R.string.passed_ago, formatRoadDistance(row.passedMetersAgo ?: 0.0, unitSystem)),
      fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
      color = secondaryColor,
    )
  }
}

@Composable
internal fun DistanceTickDivider(
  tickMeters: Double,
  unitSystem: UnitSystem,
  textColor: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    HorizontalDivider(modifier = Modifier.weight(1f), color = textColor.copy(alpha = 0.25f))
    Text(
      text = formatRoadDistance(tickMeters, unitSystem),
      color = textColor,
      fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
    HorizontalDivider(modifier = Modifier.weight(1f), color = textColor.copy(alpha = 0.25f))
  }
}

@Composable
internal fun LadderDividedRoadBanner(modifier: Modifier = Modifier) {
  val isDark = LocalGlassConfig.current.isDark
  Surface(
    shape = CircleShape,
    color = if (isDark) RoadColors.DarkCardElevated else MaterialTheme.colorScheme.secondaryContainer,
    modifier = modifier.testTag("ladder_divided_road_banner"),
  ) {
    Text(
      text = stringResource(R.string.ladder_divided_road_note),
      color = if (isDark) HudColors.Dark.onSurface else MaterialTheme.colorScheme.onSecondaryContainer,
      fontSize = hudSp(HudType.badge.fontSize, HudRole.SECONDARY),
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    )
  }
}

@Composable
internal fun LadderUpdatingBanner(modifier: Modifier = Modifier) {
  val roadColors = LocalRoadColors.current
  Row(
    modifier =
      modifier
        .clip(CircleShape)
        .background(roadColors.unverifiedText.copy(alpha = 0.16f))
        .padding(horizontal = 10.dp, vertical = 3.dp)
        .testTag("ladder_updating_banner"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = Icons.Default.Sync,
      contentDescription = stringResource(R.string.ladder_updating),
      tint = roadColors.unverifiedText,
      modifier = Modifier.size(13.dp),
    )
    Text(
      text = stringResource(R.string.ladder_updating),
      color = roadColors.unverifiedText,
      fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

@Composable
internal fun LadderYouHereThinLine(
  pointingDown: Boolean,
  modifier: Modifier = Modifier,
) {
  val accent = MaterialTheme.colorScheme.primary
  Row(
    modifier = modifier.padding(horizontal = 4.dp, vertical = 1.dp).testTag("ladder_you_here"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.5.dp, color = accent.copy(alpha = HudAlpha.strong))
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = if (pointingDown) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
        contentDescription = stringResource(R.string.ladder_you_are_here),
        tint = accent,
        modifier = Modifier.size(13.dp),
      )
      Text(
        text = stringResource(R.string.ladder_you_are_here),
        color = accent,
        fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
        lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.5.dp, color = accent.copy(alpha = HudAlpha.strong))
  }
}

private data class VerticalBranchEntry(
  val branch: RoadLadderBranch,
  val direction: RelativeDirection,
  val alignEndSide: Boolean,
)

@Composable
internal fun RoadLadderRowItem(
  row: RoadLadderRow,
  rowIndex: Int,
  isNearest: Boolean,
  unitSystem: UnitSystem,
  metrics: LadderDisplayMetrics,
  nameOrder: NameOrder,
  isLandscape: Boolean,
  compactMode: Boolean,
  onClick: () -> Unit,
) {
  val isDark = LocalGlassConfig.current.isDark

  if (row.isLoadingContinues) {
    GlassSurface(
      shape = HudShape.sm,
      isLighterInner = true,
      withShadow = false,
      modifier = Modifier.fillMaxWidth().heightIn(min = hudTouch(56.dp)).testTag("ladder_loading_row"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Default.Sync,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.ladder_continues_loading),
          fontSize = hudSp(HudType.subheadline.fontSize, HudRole.SECONDARY),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 2,
          overflow = TextOverflow.Clip,
        )
      }
    }
    return
  }

  val pinColor =
    if (row.featureIndex != null) RoadColors.pinColorForIndex(row.featureIndex)
    else MaterialTheme.colorScheme.primary
  val borderMod =
    when {
      isNearest -> Modifier.border(2.dp, pinColor, HudShape.sm)
      row.isSelected -> Modifier.border(1.5.dp, pinColor.copy(alpha = HudAlpha.opaque), HudShape.sm)
      else -> Modifier
    }

  val baseDarkAlpha = if (rowIndex % 2 == 0) 0.08f else 0.04f
  val overlayColor =
    if (isDark) {
      val extra = (if (isNearest) 0.06f else 0f) + (if (row.isSelected) 0.04f else 0f)
      Color.White.copy(alpha = (baseDarkAlpha + extra).coerceAtMost(0.18f))
    } else {
      val baseLight = if (rowIndex % 2 == 0) 0.05f else 0.02f
      val extra = (if (isNearest) 0.05f else 0f) + (if (row.isSelected) 0.04f else 0f)
      pinColor.copy(alpha = (baseLight + extra).coerceAtMost(0.16f))
    }

  val minHeightDp = hudTouch(metrics.minRowHeightDp.dp)
  val rowModifier =
    if (row.featureIndex != null) {
      Modifier
        .fillMaxWidth()
        .heightIn(min = minHeightDp)
        .then(borderMod)
        .clip(HudShape.sm)
        .clickable(onClick = onClick)
        .testTag("ladder_row_${row.id}")
    } else {
      Modifier
        .fillMaxWidth()
        .heightIn(min = minHeightDp)
        .then(borderMod)
        .testTag("ladder_row_${row.id}")
    }

  val hc = HudColors.forDark(isDark)
  val primaryTextColor = hc.onSurface
  val secondaryTextColor = hc.onSurfaceSecondary
  val distFull = formatRoadDistance(row.distanceMeters, unitSystem)
  val distParts = distFull.trim().split(' ')
  val distValue = distParts.firstOrNull() ?: distFull
  val distUnit = if (distParts.size > 1) distParts.drop(1).joinToString(" ") else ""
  val typeTitle = featureTypeTitle(row.featureType)
  val showJunctionType =
    when (row.featureType) {
      FeatureType.FORK, FeatureType.ROUNDABOUT, FeatureType.MINI_ROUNDABOUT,
      FeatureType.INTERCHANGE, FeatureType.CLOVERLEAF, FeatureType.DIAMOND,
      FeatureType.TRUMPET, FeatureType.DIRECTIONAL -> true
      else -> false
    }

  val branchEntries =
    remember(row) {
      buildList {
        row.leftBranches.forEach { add(VerticalBranchEntry(it, RelativeDirection.LEFT, alignEndSide = true)) }
        row.aheadBranch?.let { add(VerticalBranchEntry(it, RelativeDirection.AHEAD, alignEndSide = false)) }
        row.rightBranches.forEach { add(VerticalBranchEntry(it, RelativeDirection.RIGHT, alignEndSide = false)) }
      }
    }

  GlassSurface(
    shape = HudShape.sm,
    isLighterInner = true,
    withShadow = false,
    tintOverlay = overlayColor,
    modifier = rowModifier,
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      val innerW = maxWidth
      val col1Width = if (isLandscape) 96.dp else 84.dp
      val gap1 = 8.dp
      val col2Size = 40.dp
      val gap2 = 10.dp
      val col3Available = (innerW - col1Width - gap1 - col2Size - gap2).coerceAtLeast(0.dp)
      val moveTypeUnderDistance = col3Available < innerW * 0.55f

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap1),
      ) {
        // Col 1: distance + unit on ONE line; junction-type label only for fork/roundabout/interchange.
        Column(
          modifier = Modifier.widthIn(min = col1Width),
          horizontalAlignment = Alignment.Start,
          verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
          Text(
            text =
              buildAnnotatedString {
                append(distValue)
                if (distUnit.isNotBlank()) {
                  append(" ")
                  withStyle(SpanStyle(fontSize = HudType.badge.fontSize, fontWeight = FontWeight.SemiBold, color = secondaryTextColor)) { append(distUnit) }
                }
              },
            fontSize = hudSp(metrics.distanceSp.sp, HudRole.DISTANCE),
            lineHeight = hudLine(metrics.distanceSp.sp, (metrics.distanceSp + 2f).sp, HudRole.DISTANCE),
            style = TextStyle(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = if (isNearest || row.isSelected) pinColor else primaryTextColor,
            softWrap = false,
          )
          if (moveTypeUnderDistance && showJunctionType) {
            Text(
              text = typeTitle,
              fontSize = hudSp(HudType.footnote.fontSize, HudRole.SECONDARY),
              lineHeight = hudLine(HudType.footnote.fontSize, 16.sp, HudRole.SECONDARY),
              fontWeight = FontWeight.Medium,
              color = secondaryTextColor,
              style = TextStyle(lineBreak = LineBreak.Simple),
            )
          }
        }

        // Col 2 + Col 3: Either one or multiple branch entries, or center-only event
        if (branchEntries.isNotEmpty()) {
          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            branchEntries.forEachIndexed { idx, entry ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap2),
              ) {
                DirectionCircleBadge(
                  direction = entry.direction,
                  featureType = row.featureType,
                  status = entry.branch.status,
                  circleSize = col2Size,
                )
                VerticalBranchNameBlock(
                  branch = entry.branch,
                  alignEndSide = entry.alignEndSide,
                  row = row,
                  showTypeLabel = !moveTypeUnderDistance && showJunctionType,
                  typeTitle = typeTitle,
                  showExtras = idx == 0,
                  unitSystem = unitSystem,
                  metrics = metrics,
                  nameOrder = nameOrder,
                  maxPrimaryLines = if (compactMode) 2 else 3,
                  primaryColor = primaryTextColor,
                  secondaryColor = secondaryTextColor,
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        } else {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap2),
          ) {
            DirectionCircleBadge(
              direction = RelativeDirection.AHEAD,
              featureType = row.featureType,
              status = BranchStatus.OPEN,
              circleSize = col2Size,
              overrideIcon = ladderTypeIcon(row.featureType),
              overrideTint = pinColor,
            )
            CenterEventNameBlock(
              row = row,
              showTypeLabel = !moveTypeUnderDistance && showJunctionType,
              typeTitle = typeTitle,
              metrics = metrics,
              nameOrder = nameOrder,
              maxPrimaryLines = if (compactMode) 2 else 3,
              primaryColor = primaryTextColor,
              secondaryColor = secondaryTextColor,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DirectionCircleBadge(
  direction: RelativeDirection,
  featureType: FeatureType,
  status: BranchStatus,
  circleSize: androidx.compose.ui.unit.Dp,
  overrideIcon: ImageVector? = null,
  overrideTint: Color? = null,
) {
  val roadColors = LocalRoadColors.current
  val statusTint =
    overrideTint
      ?: when (status) {
        BranchStatus.OPEN -> roadColors.openText
        BranchStatus.BLOCKED -> roadColors.blockedText
        BranchStatus.UNVERIFIED -> roadColors.unverifiedText
      }
  val bg = statusTint.copy(alpha = 0.16f)
  val icon =
    overrideIcon
      ?: when (direction) {
        RelativeDirection.LEFT -> Icons.Default.TurnLeft
        RelativeDirection.RIGHT -> Icons.Default.TurnRight
        RelativeDirection.AHEAD ->
          if (featureType == FeatureType.U_TURN || featureType == FeatureType.MEDIAN_OPENING) {
            Icons.Default.UTurnLeft
          } else {
            Icons.Default.ArrowUpward
          }
      }
  val desc =
    when (direction) {
      RelativeDirection.LEFT -> stringResource(R.string.dir_left)
      RelativeDirection.RIGHT -> stringResource(R.string.dir_right)
      RelativeDirection.AHEAD -> stringResource(R.string.dir_ahead)
    }

  Box(
    modifier =
      Modifier
        .size(circleSize)
        .clip(CircleShape)
        .background(bg)
        .border(1.5.dp, statusTint.copy(alpha = HudAlpha.opaque), CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = desc,
      tint = statusTint,
      modifier = Modifier.size(22.dp),
    )
  }
}
