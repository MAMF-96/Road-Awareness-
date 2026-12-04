package com.example.ui.components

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

data class RoadLadderBranch(
  val name: BilingualName,
  val isUnnamed: Boolean,
  val isExitRamp: Boolean,
  val leadsTo: String?,
  val status: BranchStatus,
  val highway: String?,
  val passByRelation: PassByRelation? = null,
  val blockedReason: BlockedReason = BlockedReason.ONE_WAY,
)

/** Plain-words reason a street cannot be entered. */
enum class BlockedReason { ONE_WAY, NO_ACCESS, ACROSS_MEDIAN }

/** Across median wins, then explicit access=no/private, else one-way against the driver. */
fun blockedReasonOf(acrossMedian: Boolean, access: String?): BlockedReason =
  when {
    acrossMedian -> BlockedReason.ACROSS_MEDIAN
    access?.lowercase() in setOf("no", "private") -> BlockedReason.NO_ACCESS
    else -> BlockedReason.ONE_WAY
  }

/**
 * Distance from the car to where the slow lane starts, for a row reached via the slow lane: the nearest
 * slow-road stretch row that starts ahead of the car and covers this row. Null when unknown or already on it.
 */
fun slowLaneEntryMeters(row: RoadLadderRow, rows: List<RoadLadderRow>): Double? {
  val via = (row.leftBranches + row.rightBranches + listOfNotNull(row.aheadBranch)).any { it.passByRelation == PassByRelation.VIA_FRONTAGE_OR_RAMP }
  if (!via || row.isSlowRoadStretch) return null
  return rows
    .filter { it.isSlowRoadStretch && it.distanceMeters > 0.0 && it.distanceMeters <= row.distanceMeters && (it.slowRoadEndDistMeters ?: Double.MAX_VALUE) >= row.distanceMeters }
    .maxByOrNull { it.distanceMeters }?.distanceMeters
}

data class RoadLadderRow(
  val id: String,
  val distanceMeters: Double,
  val featureIndex: Int?,
  val featureType: FeatureType,
  val leftBranches: List<RoadLadderBranch>,
  val rightBranches: List<RoadLadderBranch>,
  val aheadBranch: RoadLadderBranch?,
  val centerName: BilingualName?,
  val isPassByStreet: Boolean,
  val isLoadingContinues: Boolean = false,
  val isSelected: Boolean = false,
  val continuesAsName: BilingualName? = null,
  val forkMainName: BilingualName? = null,
  val isSlowRoadStretch: Boolean = false,
  val slowRoadEndDistMeters: Double? = null,
  /** Meters from the car to the slow-lane entry, for streets reached only via the slow lane. */
  val slowLaneEntryMeters: Double? = null,
  /** Bridge / tunnel: end of the span (signed along-road meters). */
  val spanEndMeters: Double? = null,
  /** Bridge / tunnel: true when no street leaves the road inside the span. */
  val noExitInSpan: Boolean = false,
  /** Bridge / tunnel: span reaches past the loaded data, so "no exit" is only known for the loaded part. */
  val spanBeyondLoaded: Boolean = false,
  /** Sharp curve / hairpin angle in degrees. */
  val curveAngleDeg: Double? = null,
  /** Street already passed this many meters ago (dimmed row; never NEXT, never counted). */
  val passedMetersAgo: Double? = null,
)

internal data class LadderDisplayMetrics(
  val primarySp: Float,
  val secondarySp: Float,
  val distanceSp: Float,
  val minRowHeightDp: Int,
)

internal fun resolveLadderMetrics(
  textSize: LadderTextSize,
  isLandscape: Boolean,
  windowWidthDp: Int,
  forceLargeMinimum: Boolean = false,
): LadderDisplayMetrics {
  val largeMode = isLandscape || windowWidthDp >= 800
  return when {
    largeMode ->
      LadderDisplayMetrics(
        primarySp = maxOf(textSize.primarySp.toFloat(), 22f),
        secondarySp = maxOf(textSize.secondarySp.toFloat(), 18f),
        distanceSp = maxOf(textSize.distanceSp.toFloat(), 26f),
        minRowHeightDp = 76,
      )
    forceLargeMinimum ->
      LadderDisplayMetrics(
        primarySp = maxOf(textSize.primarySp.toFloat(), 18f),
        secondarySp = maxOf(textSize.secondarySp.toFloat(), 14f),
        distanceSp = maxOf(textSize.distanceSp.toFloat(), 24f),
        minRowHeightDp = 72,
      )
    else ->
      LadderDisplayMetrics(
        primarySp = maxOf(textSize.primarySp.toFloat(), 18f),
        secondarySp = maxOf(textSize.secondarySp.toFloat(), 14f),
        distanceSp = maxOf(textSize.distanceSp.toFloat(), 24f),
        minRowHeightDp = 72,
      )
  }
}

data class LadderBuildResult(
  val rows: List<RoadLadderRow>,
  val sideMarks: List<RoadLadderRow>,
  val droppedPassed: Int,
)

/** Per-side street numbers + "count from here" (long-press a row), provided by the screen. */
data class SideCountingContext(
  val ordinals: List<com.example.domain.SideOrdinal> = emptyList(),
  val anchorLabel: String? = null,
  val onSetAnchor: (label: String, distanceMeters: Double) -> Unit = { _, _ -> },
  val onClearAnchor: () -> Unit = {},
)
