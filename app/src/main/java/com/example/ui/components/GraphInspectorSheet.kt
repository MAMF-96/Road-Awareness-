package com.example.ui.components

import com.example.util.DevMode
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.R
import com.example.data.model.BilingualName
import com.example.data.model.BranchStatus
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DeveloperOrientation
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FeatureType
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandscapePanelSide
import com.example.data.model.NameOrder
import com.example.data.model.PanelStyle
import com.example.data.model.QualitySetting
import com.example.data.model.RelativeDirection
import com.example.data.model.TestSpot
import com.example.data.model.ThemePreference
import com.example.data.model.TravelMode
import com.example.data.model.UnitPreference
import com.example.domain.GeoMath
import com.example.ui.InspectorSheetDetent
import com.example.ui.RoadHudUiState
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.LocalRoadColors
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Debug-only non-modal 3-state draggable Liquid Glass Graph Inspector bottom sheet:
 * - COLLAPSED (48dp): single summary bar
 * - HALF ("Controls"): heading slider + snap, along-road steppers, mode/flags + telemetry
 * - FULL ("Details"): touch telemetry, 3x3 Tap test grid & Slider, status, simulation, Overpass logs, features
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun GraphInspectorBottomSheet(
  uiState: RoadHudUiState,
  detent: InspectorSheetDetent,
  maxScreenHeight: Dp,
  windowWidthDp: Int = 0,
  windowHeightDp: Int = 0,
  windowSizeClassSummary: String = "",
  onDetentChange: (InspectorSheetDetent) -> Unit,
  onHeadingChange: (Double) -> Unit,
  onSnapHeadingToRoad: () -> Unit,
  onToggleMockMode: (Boolean) -> Unit,
  onStepAlongRoad: (Double) -> Unit = {},
  onToggleSimulateDrive: () -> Unit = {},
  onMockSpeedChange: (Double) -> Unit = {},
  onMockAccuracyChange: (Float) -> Unit = {},
  onMockJitterChange: (Boolean) -> Unit = {},
  onSaveSpot: (String) -> Unit = {},
  onLoadSpot: (TestSpot) -> Unit = {},
  onDeleteSpot: (String) -> Unit = {},
  onRestoreDefaultSpots: () -> Unit = {},
  onDebugFlagsChange: (poorGps: Boolean, offline: Boolean, uncertain: Boolean) -> Unit,
  onDebugNetworkSimulationChange: (
    blockOverpass: Boolean,
    blockTiles: Boolean,
    slowNetwork: Boolean,
    forceOverpassError: Int?,
  ) -> Unit = { _, _, _, _ -> },
  onClearCache: () -> Unit = {},
  onTestOverpass: () -> Unit = {},
  onPingOverpass: () -> Unit = {},
  onReloadRoadData: () -> Unit = {},
  onResetDebugOverrides: () -> Unit = {},
  onJumpToCensusFeature: (FeatureCensusEntry) -> Unit = {},
  onSaveCensusAsSpot: (FeatureCensusEntry) -> Unit = {},
  onReportCopied: () -> Unit = {},
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  maxFullFraction: Float = 0.72f,
) {
  val roadColors = LocalRoadColors.current
  val clipboardManager = LocalClipboardManager.current
  var copiedRecently by remember { mutableStateOf(false) }
  var showReportDialog by rememberSaveable { mutableStateOf(false) }
  var showSaveSpotDialog by rememberSaveable { mutableStateOf(false) }
  var spotNameInput by rememberSaveable { mutableStateOf("") }

  LaunchedEffect(copiedRecently) {
    if (copiedRecently) {
      delay(1500)
      copiedRecently = false
    }
  }

  val sheetMaxHeight =
    when (detent) {
      InspectorSheetDetent.COLLAPSED -> 48.dp
      InspectorSheetDetent.HALF -> (maxScreenHeight * 0.45f).coerceIn(212.dp, 340.dp)
      InspectorSheetDetent.FULL -> (maxScreenHeight * maxFullFraction).coerceAtLeast(minOf(260.dp, maxScreenHeight * maxFullFraction))
    }

  val headingDeg = ((uiState.location?.headingDeg ?: 0.0).roundToInt() + 360) % 360
  val primary = uiState.matchResult.primary
  val offRoad = uiState.offRoadState
  val selectedOffRoad = offRoad.selectedCandidate
  val currentRoadLabel =
    primary?.name?.let { displayNameOrRef(it) }
      ?: selectedOffRoad?.candidate?.name?.let { displayNameOrRef(it) }
      ?: if (offRoad.isOffRoad) "OFF-ROAD" else "unknown"
  val firstFeature = uiState.features.firstOrNull()
  val nextSummary =
    when {
      firstFeature != null -> "${shortFeatureTypeName(firstFeature.effectiveDisplayType())} ${firstFeature.distanceMeters.toInt()} m"
      offRoad.isOffRoad && selectedOffRoad == null -> "${offRoad.candidates.size} nearest"
      else -> "none"
    }
  val modeTag = if (uiState.isMockModeActive) "MOCK" else "LIVE"
  val (collapsedSpeedVal, collapsedSpeedUnit) =
    GeoMath.formatSpeedValueAndUnit(uiState.mockSpeedKmh, uiState.effectiveUnitSystem)
  val speedPart = if (uiState.isMockModeActive) " · $collapsedSpeedVal$collapsedSpeedUnit" else ""
  val collapsedLine = "$modeTag$speedPart · $headingDeg° · $currentRoadLabel · next: $nextSummary"
  val diagnosticReason = computeDiagnosticReason(uiState)

  var dragAccum by remember(detent) { mutableFloatStateOf(0f) }

  GlassSurface(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(max = sheetMaxHeight)
        .animateContentSize(animationSpec = spring(stiffness = 650f))
        .testTag("graph_inspector_sheet"),
    shape = RoundedCornerShape(24.dp),
    highOpacity = true,
  ) {
    when (detent) {
      InspectorSheetDetent.COLLAPSED -> {
        val barInteraction = rememberPressHapticInteractionSource()
        val closeInteraction = rememberPressHapticInteractionSource()
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .padding(start = 4.dp, end = 4.dp)
              .testTag("inspector_collapsed_bar"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          TextButton(
            onClick = {
              TouchTelemetry.recordControlHandled("inspector_collapsed_bar")
              onDetentChange(InspectorSheetDetent.HALF)
            },
            interactionSource = barInteraction,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().innerPressScale(barInteraction),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Default.ExpandLess,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              if (uiState.isMockModeActive) {
                Box(
                  modifier =
                    Modifier
                      .clip(CircleShape)
                      .background(MaterialTheme.colorScheme.primaryContainer)
                      .padding(horizontal = 7.dp, vertical = 2.dp)
                      .testTag("inspector_mock_badge"),
                ) {
                  Text(
                    text = stringResource(R.string.inspector_mode_mock),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                  )
                }
              }
              Text(
                text = collapsedLine,
                fontSize = HudType.footnote.fontSize,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
              )
              if (uiState.hasAnyDebugOverride) {
                DebugOverrideBadge()
              }
            }
          }
          IconButton(
            onClick = {
              TouchTelemetry.recordControlHandled("close_inspector_button")
              onClose()
            },
            interactionSource = closeInteraction,
            modifier = Modifier.size(48.dp).testTag("close_inspector_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = stringResource(R.string.action_close),
              modifier = Modifier.innerPressScale(closeInteraction).size(18.dp),
            )
          }
        }
      }

      InspectorSheetDetent.HALF -> {
        val handleInteraction = rememberPressHapticInteractionSource()
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 2.dp)
              .testTag("inspector_controls_container"),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          // 48dp drag handle (vertical drags restricted strictly to this handle)
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(
                  interactionSource = handleInteraction,
                  indication = null,
                ) {
                  TouchTelemetry.recordControlHandled("inspector_drag_handle")
                  onDetentChange(InspectorSheetDetent.FULL)
                }
                .pointerInput(detent) {
                  detectVerticalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onDragCancel = { dragAccum = 0f },
                    onDragEnd = {
                      when {
                        dragAccum < -18f -> {
                          TouchTelemetry.recordControlHandled("inspector_drag_handle")
                          onDetentChange(InspectorSheetDetent.FULL)
                        }
                        dragAccum > 18f -> {
                          TouchTelemetry.recordControlHandled("inspector_drag_handle")
                          onDetentChange(InspectorSheetDetent.COLLAPSED)
                        }
                      }
                      dragAccum = 0f
                    },
                    onVerticalDrag = { _, dy -> dragAccum += dy },
                  )
                }
                .testTag("inspector_drag_handle"),
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier =
                Modifier
                  .innerPressScale(handleInteraction)
                  .size(width = 40.dp, height = 4.dp)
                  .clip(RoundedCornerShape(2.dp))
                  .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = HudAlpha.strong)),
            )
          }

          // Row 1: Continuous heading Slider (0-359°) + current degree + Snap (48dp touch height, zero parent drag/scroll)
          var isDraggingSlider by remember { mutableStateOf(false) }
          var sliderFloat by remember { mutableFloatStateOf(headingDeg.toFloat()) }
          LaunchedEffect(headingDeg) {
            if (!isDraggingSlider) {
              sliderFloat = headingDeg.toFloat()
            }
          }
          val displayedHeading = sliderFloat.roundToInt().coerceIn(0, 359)
          val headingSliderInteraction = rememberPressHapticInteractionSource()

          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("inspector_heading_slider_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Slider(
              value = sliderFloat,
              onValueChange = { newVal ->
                isDraggingSlider = true
                sliderFloat = newVal
                TouchTelemetry.recordControlHandled("inspector_heading_slider")
                onHeadingChange(newVal.roundToInt().toDouble())
              },
              onValueChangeFinished = {
                isDraggingSlider = false
              },
              valueRange = 0f..359f,
              interactionSource = headingSliderInteraction,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("inspector_heading_slider"),
            )
            Text(
              text = "$displayedHeading°",
              fontSize = HudType.footnote.fontSize,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.width(36.dp).testTag("inspector_heading_value"),
            )
            InspectorMiniChip(
              label = stringResource(R.string.inspector_snap_road),
              active = false,
              enabled = primary != null || selectedOffRoad != null,
              controlId = "inspector_snap_road_button",
              onClick = onSnapHeadingToRoad,
              modifier = Modifier.testTag("inspector_snap_road_button"),
            )
          }

          // Row 2: Play/Pause + Speed preset + Along road (-50m -10m +10m +50m) + Save spot (FlowRow, no horizontalScroll)
          FlowRow(
            modifier = Modifier.fillMaxWidth().testTag("inspector_along_road_row"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            InspectorMiniChip(
              label = if (uiState.isSimulatingDrive) "⏸" else "▶",
              active = uiState.isSimulatingDrive,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_play_pause",
              onClick = onToggleSimulateDrive,
              modifier = Modifier.testTag("inspector_half_play_pause"),
            )
            val isImperial = uiState.effectiveUnitSystem == com.example.data.model.UnitSystem.IMPERIAL
            val (halfSpdVal, halfSpdUnit) =
              GeoMath.formatSpeedValueAndUnit(uiState.mockSpeedKmh, uiState.effectiveUnitSystem)
            InspectorMiniChip(
              label = "$halfSpdVal $halfSpdUnit",
              active = false,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_speed_cycle",
              onClick = {
                val presetsKmh =
                  if (isImperial) listOf(3, 20, 40, 55).map { it * 1.60934 }
                  else listOf(5.0, 30.0, 60.0, 90.0)
                val next = presetsKmh.firstOrNull { it > uiState.mockSpeedKmh + 1.5 } ?: presetsKmh.first()
                onMockSpeedChange(next)
              },
              modifier = Modifier.testTag("inspector_half_speed_cycle"),
            )
            InspectorMiniChip(
              label = "-50m",
              active = false,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_step_-50",
              onClick = { onStepAlongRoad(-50.0) },
              modifier = Modifier.testTag("inspector_half_step_-50"),
            )
            InspectorMiniChip(
              label = "-10m",
              active = false,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_step_-10",
              onClick = { onStepAlongRoad(-10.0) },
              modifier = Modifier.testTag("inspector_half_step_-10"),
            )
            InspectorMiniChip(
              label = "+10m",
              active = false,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_step_+10",
              onClick = { onStepAlongRoad(10.0) },
              modifier = Modifier.testTag("inspector_half_step_+10"),
            )
            InspectorMiniChip(
              label = "+50m",
              active = false,
              enabled = uiState.isMockModeActive,
              controlId = "inspector_half_step_+50",
              onClick = { onStepAlongRoad(50.0) },
              modifier = Modifier.testTag("inspector_half_step_+50"),
            )
            InspectorMiniChip(
              label = stringResource(R.string.inspector_spot_save_short),
              active = false,
              controlId = "inspector_half_save_spot",
              onClick = {
                spotNameInput = currentRoadLabel.takeIf { it != "unknown" && it != "OFF-ROAD" } ?: ""
                showSaveSpotDialog = true
              },
              modifier = Modifier.testTag("inspector_half_save_spot"),
            )
          }

          // Row 3: Mock/Live + Jitter + debug override chips (FlowRow) + Details + Copy + Close X
          Row(
            modifier = Modifier.fillMaxWidth().testTag("inspector_controls_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            FlowRow(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(4.dp),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              val mockSwitchInteraction = rememberPressHapticInteractionSource()
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text =
                    if (uiState.isMockModeActive) stringResource(R.string.inspector_mode_mock)
                    else stringResource(R.string.inspector_mode_live),
                  fontSize = HudType.footnote.fontSize,
                  fontWeight = FontWeight.Bold,
                  color =
                    if (uiState.isMockModeActive) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                )
                Switch(
                  checked = uiState.isMockModeActive,
                  onCheckedChange = {
                    TouchTelemetry.recordControlHandled("inspector_mock_toggle")
                    onToggleMockMode(it)
                  },
                  interactionSource = mockSwitchInteraction,
                  modifier = Modifier.testTag("inspector_mock_toggle"),
                )
              }

              InspectorMiniChip(
                label = stringResource(R.string.inspector_jitter),
                active = uiState.mockJitterEnabled,
                enabled = uiState.isMockModeActive,
                controlId = "inspector_flag_jitter",
                onClick = { onMockJitterChange(!uiState.mockJitterEnabled) },
                modifier = Modifier.testTag("inspector_flag_jitter"),
              )
              InspectorMiniChip(
                label = "GPS>15m",
                active = uiState.debugPoorGps,
                controlId = "inspector_flag_gps",
                onClick = {
                  onDebugFlagsChange(!uiState.debugPoorGps, uiState.debugOffline, uiState.debugUncertain)
                },
                modifier = Modifier.testTag("inspector_flag_gps"),
              )
              InspectorMiniChip(
                label = "Offline",
                active = uiState.debugOffline,
                controlId = "inspector_flag_offline",
                onClick = {
                  onDebugFlagsChange(uiState.debugPoorGps, !uiState.debugOffline, uiState.debugUncertain)
                },
                modifier = Modifier.testTag("inspector_flag_offline"),
              )
              InspectorMiniChip(
                label = "Uncertain",
                active = uiState.debugUncertain,
                controlId = "inspector_flag_uncertain",
                onClick = {
                  onDebugFlagsChange(uiState.debugPoorGps, uiState.debugOffline, !uiState.debugUncertain)
                },
                modifier = Modifier.testTag("inspector_flag_uncertain"),
              )
              if (uiState.hasAnyDebugOverride) {
                DebugOverrideBadge()
              }
            }

            val detailsBtnInteraction = rememberPressHapticInteractionSource()
            IconButton(
              onClick = {
                TouchTelemetry.recordControlHandled("inspector_details_button")
                onDetentChange(InspectorSheetDetent.FULL)
              },
              interactionSource = detailsBtnInteraction,
              modifier = Modifier.size(48.dp).testTag("inspector_details_button"),
            ) {
              Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(R.string.inspector_details_tab),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.innerPressScale(detailsBtnInteraction).size(20.dp),
              )
            }

            val copyBtnInteraction = rememberPressHapticInteractionSource()
            IconButton(
              onClick = {
                TouchTelemetry.recordControlHandled("inspector_copy_report_button")
                clipboardManager.setText(AnnotatedString(buildInspectorPlainText(uiState)))
                copiedRecently = true
                onReportCopied()
                showReportDialog = true
              },
              interactionSource = copyBtnInteraction,
              modifier = Modifier.size(48.dp).testTag("inspector_copy_report_button"),
            ) {
              Icon(
                imageVector = if (copiedRecently) Icons.Default.Check else Icons.Default.ContentCopy,
                contentDescription = stringResource(R.string.inspector_copy_report),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.innerPressScale(copyBtnInteraction).size(18.dp),
              )
            }

            val closeHalfInteraction = rememberPressHapticInteractionSource()
            IconButton(
              onClick = {
                TouchTelemetry.recordControlHandled("close_inspector_button")
                onClose()
              },
              interactionSource = closeHalfInteraction,
              modifier = Modifier.size(48.dp).testTag("close_inspector_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.action_close),
                modifier = Modifier.innerPressScale(closeHalfInteraction).size(18.dp),
              )
            }
          }

          if (DevMode.isOn) {
            DebugTouchTelemetryLine()
          }
        }
      }

      InspectorSheetDetent.FULL -> {
        val expandedFeatureKeys = remember { mutableStateMapOf<Int, Boolean>() }
        val expandedBranchKeys = remember { mutableStateMapOf<String, Boolean>() }
        val fullHandleInteraction = rememberPressHapticInteractionSource()
        val spotsBringIntoViewRequester = remember { BringIntoViewRequester() }
        LaunchedEffect(uiState.inspectorScrollToSpotsSignal) {
          if (uiState.inspectorScrollToSpotsSignal > 0) {
            delay(80L)
            spotsBringIntoViewRequester.bringIntoView()
          }
        }

        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 4.dp)
              .testTag("inspector_details_container"),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          // 48dp Drag handle (tap or drag down -> Controls)
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(
                  interactionSource = fullHandleInteraction,
                  indication = null,
                ) {
                  TouchTelemetry.recordControlHandled("inspector_drag_handle")
                  onDetentChange(InspectorSheetDetent.HALF)
                }
                .pointerInput(detent) {
                  detectVerticalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onDragCancel = { dragAccum = 0f },
                    onDragEnd = {
                      if (dragAccum > 18f) {
                        TouchTelemetry.recordControlHandled("inspector_drag_handle")
                        onDetentChange(InspectorSheetDetent.HALF)
                      }
                      dragAccum = 0f
                    },
                    onVerticalDrag = { _, dy -> dragAccum += dy },
                  )
                }
                .testTag("inspector_drag_handle"),
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier =
                Modifier
                  .innerPressScale(fullHandleInteraction)
                  .size(width = 40.dp, height = 4.dp)
                  .clip(RoundedCornerShape(2.dp))
                  .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = HudAlpha.strong)),
            )
          }

          // Details header row
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.weight(1f),
            ) {
              Text(
                text = stringResource(R.string.inspector_details_tab),
                fontSize = HudType.badge.fontSize,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
              )
              if (uiState.hasAnyDebugOverride) {
                DebugOverrideBadge()
              }
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              val copyInteraction = rememberPressHapticInteractionSource()
              FilledTonalButton(
                onClick = {
                  TouchTelemetry.recordControlHandled("inspector_copy_report_button")
                  clipboardManager.setText(AnnotatedString(buildInspectorPlainText(uiState)))
                  copiedRecently = true
                  onReportCopied()
                  showReportDialog = true
                },
                interactionSource = copyInteraction,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("inspector_copy_report_button"),
              ) {
                Row(
                  modifier = Modifier.innerPressScale(copyInteraction),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(
                    imageVector = if (copiedRecently) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = stringResource(R.string.inspector_copy_report),
                    modifier = Modifier.size(14.dp),
                  )
                  Text(
                    text =
                      if (copiedRecently) stringResource(R.string.inspector_copied)
                      else stringResource(R.string.inspector_copy_report),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }

              val collapseBtnInteraction = rememberPressHapticInteractionSource()
              IconButton(
                onClick = {
                  TouchTelemetry.recordControlHandled("inspector_expand_toggle_button")
                  onDetentChange(InspectorSheetDetent.HALF)
                },
                interactionSource = collapseBtnInteraction,
                modifier = Modifier.size(48.dp).testTag("inspector_expand_toggle_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.ExpandMore,
                  contentDescription = null,
                  modifier = Modifier.innerPressScale(collapseBtnInteraction).size(20.dp),
                )
              }

              val closeFullInteraction = rememberPressHapticInteractionSource()
              IconButton(
                onClick = {
                  TouchTelemetry.recordControlHandled("close_inspector_button")
                  onClose()
                },
                interactionSource = closeFullInteraction,
                modifier = Modifier.size(48.dp).testTag("close_inspector_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = stringResource(R.string.action_close),
                  modifier = Modifier.innerPressScale(closeFullInteraction).size(20.dp),
                )
              }
            }
          }

          HorizontalDivider(color = roadColors.divider)

          // Scrollable Details body
          Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            val health = uiState.analysisHealth
            GlassSurface(
              shape = HudShape.sm,
              isLighterInner = true,
              withShadow = false,
              modifier = Modifier.fillMaxWidth().testTag("inspector_analysis_health"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = "Analysis health",
                  fontSize = HudType.footnote.fontSize,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
                val aliasPart = health.resolvedFromAliasWayId?.let { " alias->$it" } ?: ""
                val fallbackPart = health.fallbackNearestWayId?.let { " fallback->$it" } ?: ""
                Text(
                  text = "matchedWay=${health.matchedWayId ?: "none"} (${health.matchedWaySource}) inGraph=${health.matchedWayInGraph}$aliasPart$fallbackPart",
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color = if (health.matchedWayInGraph || health.fallbackNearestWayId != null) MaterialTheme.colorScheme.onSurface else roadColors.blockedText,
                )
                val dupStr =
                  if (health.duplicateMatchedIds.isEmpty()) "none"
                  else health.duplicateMatchedIds.joinToString(", ")
                Text(
                  text = "duplicates=$dupStr",
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text =
                    String.format(
                      Locale.US,
                      "traced=%d segs (%.0fm) | chunks=%d (c1=%dms) | reason=%s",
                      health.tracedSegmentsCount,
                      health.tracedMeters,
                      health.chunkCountPublished,
                      health.chunk1Ms,
                      health.emptyCorridorReason.name,
                    ),
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color =
                    if (health.tracedSegmentsCount > 0) MaterialTheme.colorScheme.onSurfaceVariant
                    else roadColors.unverifiedText,
                )
                val stepStr =
                  if (health.stepTimingsMs.isEmpty()) "none"
                  else health.stepTimingsMs.entries.joinToString(" ") { "${it.key}=${it.value}ms" }
                Text(
                  text = "steps: $stepStr | budgetHit=${health.budgetHitStep ?: "none"}",
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color =
                    if (health.budgetHitStep != null) roadColors.unverifiedText
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val bandWhy = health.bandScanReason?.let { " ($it)" } ?: ""
                Text(
                  text = "bandScan=${health.bandScanStatus}$bandWhy",
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color =
                    if (health.bandScanStatus == "ran") MaterialTheme.colorScheme.onSurfaceVariant
                    else roadColors.unverifiedText,
                )
                Text(
                  text =
                    "tracker: kept=${health.trackerKept} add=${health.trackerAdded} drop=${health.trackerDropped}(${health.trackerDropReason}) noCorridorSeq=${health.consecutiveNoCorridor}",
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color =
                    if (health.consecutiveNoCorridor >= 3) roadColors.unverifiedText
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Fix Pass 4 / I: ladder, merge, label and horizon health
                fixPass4HealthLines(uiState).forEach { line ->
                  Text(
                    text = line,
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("inspector_fp4_health"),
                  )
                }
                if (uiState.unnamedLabelAudits.isNotEmpty()) {
                  Text(
                    text = "Unnamed <=25m label audit (${uiState.unnamedLabelAudits.size}):",
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("inspector_unnamed_label_audit"),
                  )
                  uiState.unnamedLabelAudits.take(5).forEach { audit ->
                    Text(
                      text = "  ${audit.toReportLine()}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            if (DevMode.isOn && uiState.pipelineDiagnostics.stages.isNotEmpty()) {
              val summaryPrefix = stringResource(R.string.inspector_pipeline_summary_prefix)
              val summaryAnnotated =
                buildAnnotatedString {
                  withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)) {
                    append(summaryPrefix)
                  }
                  uiState.pipelineDiagnostics.stages.forEach { st ->
                    append(" ")
                    val icon = if (st.ok) "✓" else "✗"
                    val tint = if (st.ok) roadColors.openText else roadColors.blockedText
                    withStyle(SpanStyle(color = tint, fontWeight = FontWeight.Bold)) {
                      append("${st.stageId}$icon")
                    }
                  }
                  val colCount = uiState.pipelineDiagnostics.idCollisions
                  val dangCount = uiState.pipelineDiagnostics.danglingNodeRefs
                  val integrityTint =
                    if (colCount == 0 && dangCount == 0) roadColors.openText else roadColors.blockedText
                  withStyle(SpanStyle(color = integrityTint, fontWeight = FontWeight.Bold)) {
                    append(" | col=$colCount dang=$dangCount")
                  }
                }
              Text(
                text = summaryAnnotated,
                fontFamily = FontFamily.Monospace,
                fontSize = HudType.footnote.fontSize,
                lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().testTag("inspector_pipeline_summary"),
              )
            }

            // Single status + match summary line (shown ONCE)
            val statusSummary = buildSingleStatusSummary(uiState, currentRoadLabel, diagnosticReason)
            Text(
              text = statusSummary,
              fontSize = HudType.footnote.fontSize,
              fontWeight = FontWeight.SemiBold,
              color =
                if (diagnosticReason != null) roadColors.unverifiedText
                else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.testTag("inspector_diagnostic_reason"),
            )

            // Name source & Quality
            val tileInfo =
              uiState.tileFallbackRoad?.let { " | tileClass=${it.roadClass ?: "?"}" } ?: ""
            val qualityModeStr =
              "${if (uiState.isEffectiveLowQuality) "low" else "high"} (${uiState.settings.qualitySetting.name.lowercase(Locale.US)})"
            Text(
              text = "Name source: ${uiState.roadNameSource}$tileInfo | stale10s=${uiState.isDataStaleOver10s} | Quality: $qualityModeStr",
              fontFamily = FontFamily.Monospace,
              fontSize = HudType.footnote.fontSize,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("inspector_name_source"),
            )

            if (uiState.isDividedRoad) {
              Text(
                text =
                  String.format(
                    Locale.US,
                    "Divided road · sep=%dm · rule=%s (%.2f)",
                    uiState.dividedRoadSeparationMeters?.roundToInt() ?: 0,
                    uiState.dividedRoadRuleId ?: "divided",
                    uiState.dividedRoadConfidence,
                  ),
                fontFamily = FontFamily.Monospace,
                fontSize = HudType.footnote.fontSize,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("inspector_divided_road"),
              )
            }

            // Top-3 match candidates & hysteresis notes (Part 2)
            val matchDiag = uiState.matchResult.diagnostics
            if (matchDiag.topCandidates.isNotEmpty() || matchDiag.hysteresisNote != null) {
              GlassSurface(
                shape = HudShape.sm,
                isLighterInner = true,
                withShadow = false,
                modifier = Modifier.fillMaxWidth().testTag("inspector_match_candidates_section"),
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = "Match candidates (top ${matchDiag.topCandidates.size}):",
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  matchDiag.hysteresisNote?.let { note ->
                    Text(
                      text = "Hysteresis: $note",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      fontWeight = FontWeight.SemiBold,
                      color = roadColors.unverifiedText,
                      modifier = Modifier.testTag("inspector_match_hysteresis_note"),
                    )
                  }
                  matchDiag.topCandidates.take(3).forEachIndexed { idx, cand ->
                    Text(
                      text = "#${idx + 1} ${cand.toReportLine()}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = if (idx == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            // Last exit / crash diagnostics (Part 6)
            GlassSurface(
              shape = HudShape.sm,
              isLighterInner = true,
              withShadow = false,
              modifier = Modifier.fillMaxWidth().testTag("inspector_last_exit_section"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = stringResource(R.string.inspector_last_exit),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  val copyLastExitInteraction = rememberPressHapticInteractionSource()
                  TextButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_copy_last_exit_button")
                      val text = uiState.lastExitSummary ?: "none"
                      clipboardManager.setText(AnnotatedString(text))
                      onReportCopied()
                    },
                    enabled = uiState.lastExitSummary != null,
                    interactionSource = copyLastExitInteraction,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 36.dp).testTag("inspector_copy_last_exit_button"),
                  ) {
                    Text(
                      text = stringResource(R.string.inspector_copy_report),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(copyLastExitInteraction),
                    )
                  }
                }
                Text(
                  text = uiState.lastExitSummary ?: stringResource(R.string.inspector_last_exit_none),
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  lineHeight = 16.sp,
                  color =
                    if (uiState.lastExitSummary != null) roadColors.unverifiedText
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            if (uiState.pipelineDiagnostics.stages.isNotEmpty()) {
              GlassSurface(
                shape = HudShape.sm,
                isLighterInner = true,
                withShadow = false,
                modifier = Modifier.fillMaxWidth().testTag("inspector_pipeline_stages"),
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = "Pipeline (a–i) · v${uiState.pipelineDiagnostics.graphVersion} · ${uiState.pipelineDiagnostics.nearestEdgeSummary}",
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  if (uiState.pipelineDiagnostics.rollingWindowSummary.isNotBlank()) {
                    Text(
                      text = "Window: ${uiState.pipelineDiagnostics.rollingWindowSummary}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.testTag("inspector_rolling_window"),
                    )
                  }
                  if (uiState.pipelineDiagnostics.horizonStatsSummary.isNotBlank()) {
                    Text(
                      text = "Horizon: ${uiState.pipelineDiagnostics.horizonStatsSummary}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.testTag("inspector_horizon_stats"),
                    )
                  }
                  if (uiState.pipelineDiagnostics.trackerStatsSummary.isNotBlank()) {
                    Text(
                      text = "Tracker: ${uiState.pipelineDiagnostics.trackerStatsSummary}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.testTag("inspector_tracker_stats"),
                    )
                  }
                  if (uiState.pipelineDiagnostics.isInconsistentMatch && uiState.pipelineDiagnostics.inconsistentBannerText != null) {
                    Text(
                      text = uiState.pipelineDiagnostics.inconsistentBannerText,
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      fontWeight = FontWeight.Bold,
                      color = roadColors.blockedText,
                      modifier = Modifier.testTag("inspector_inconsistent_banner"),
                    )
                  }
                  uiState.pipelineDiagnostics.stages.forEach { stage ->
                    Text(
                      text = stage.toReportLine(),
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = if (stage.ok) MaterialTheme.colorScheme.onSurface else roadColors.unverifiedText,
                      modifier = Modifier.testTag("pipeline_stage_${stage.stageId}"),
                    )
                  }
                  if (uiState.pipelineDiagnostics.nearbyTileLabels.isNotEmpty()) {
                    Text(
                      text = "Labels <=20m: " + uiState.pipelineDiagnostics.nearbyTileLabels.take(3).joinToString(" | ") { it.toReportString() },
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.testTag("inspector_nearby_tile_labels"),
                    )
                  }
                  val borderStats = uiState.pipelineDiagnostics.borderStitchStats
                  if (borderStats.totalBorderEndpoints > 0) {
                    Text(
                      text = "Borders: total=${borderStats.totalBorderEndpoints} conn=${borderStats.connectedBorderEndpoints} unconn=${borderStats.unconnectedBorderEndpoints}",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.testTag("inspector_border_stats"),
                    )
                    borderStats.worstUnconnected.take(5).forEachIndexed { bIdx, ep ->
                      Text(
                        text = String.format(Locale.US, "  unconn[%d]: %.5f,%.5f %s @%s", bIdx + 1, ep.lat, ep.lon, ep.roadClass, ep.tileKey),
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        lineHeight = 16.sp,
                        color = roadColors.unverifiedText,
                      )
                    }
                  }
                  if (uiState.tracedPathSegments.isNotEmpty()) {
                    Text(
                      text = "Main path trace (${uiState.tracedPathSegments.size} segs):",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      fontWeight = FontWeight.Bold,
                      color = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.testTag("inspector_path_trace"),
                    )
                    uiState.tracedPathSegments.take(8).forEach { seg ->
                      val ow = seg.oneway ?: "-"
                      val fork = seg.forkReason?.let { " [$it]" } ?: ""
                      Text(
                        text = String.format(Locale.US, "  way=%d %s (%s 1w=%s) %.0f..%.0fm%s", seg.wayId, seg.name.take(20), seg.highway, ow, seg.startDistMeters, seg.endDistMeters, fork),
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                  if (uiState.nearbyUnreachableLinks.isNotEmpty()) {
                    Text(
                      text = "Links skipped: " + uiState.nearbyUnreachableLinks.take(5).joinToString(" | "),
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = roadColors.unverifiedText,
                      modifier = Modifier.testTag("inspector_unreachable_links"),
                    )
                  }
                  val bCounts = uiState.bandCounts
                  Text(
                    text =
                      String.format(
                        Locale.US,
                        "Band <=80m: direct=%d viaSlow=%d median=%d over=%d noLink=%d (total=%d)",
                        bCounts.direct,
                        bCounts.viaSlowRoad,
                        bCounts.acrossMedian,
                        bCounts.overpass,
                        bCounts.notConnected,
                        uiState.bandDiagnostics.size,
                      ),
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("inspector_band_80m_summary"),
                  )
                  uiState.bandDiagnostics.forEach { bd ->
                    Text(
                      text =
                        String.format(
                          Locale.US,
                          "  [%s] %s (%s) @%.0fm lat=%.0fm ang=%.0f° · %s",
                          if (bd.included) "IN" else "EX",
                          bd.name.take(26),
                          bd.highway,
                          bd.alongDistMeters,
                          bd.lateralMeters,
                          bd.angleDeg,
                          bd.reason,
                        ),
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = if (bd.included) MaterialTheme.colorScheme.onSurfaceVariant else roadColors.unverifiedText,
                    )
                  }
                  val pStats = uiState.pipelineDiagnostics.planarizeStats
                  Text(
                    text =
                      String.format(
                        Locale.US,
                        "Planarize: merges=%d splits=%d layerReject=%d unsnapped30m=%d%s",
                        pStats.vertexMerges,
                        pStats.segmentSplits,
                        pStats.rejectedLayerMismatches,
                        pStats.unsnappedCorridorEndpoints,
                        if (uiState.pipelineDiagnostics.isReducedHorizon) " · reduced horizon" else "",
                      ),
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    lineHeight = 16.sp,
                    color =
                      if (pStats.unsnappedCorridorEndpoints > 0) roadColors.unverifiedText
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("inspector_planarize_stats"),
                  )
                  pStats.unsnappedSamples.take(3).forEachIndexed { sIdx, sample ->
                    Text(
                      text = "  unsnapped[${sIdx + 1}]: $sample",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = roadColors.unverifiedText,
                    )
                  }
                  val diag = uiState.pipelineDiagnostics
                  Text(
                    text =
                      String.format(
                        Locale.US,
                        "Main watchdog: stalls>200ms=%d max=%dms lockWait=%.2fms lockHold=%.2fms",
                        diag.watchdogBlockedCount,
                        diag.watchdogMaxBlockMs,
                        diag.repoLockMaxWaitMs,
                        diag.repoLockMaxHoldMs,
                      ),
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    lineHeight = 16.sp,
                    color = if (diag.watchdogBlockedCount > 0) roadColors.blockedText else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("inspector_watchdog_stats"),
                  )
                  diag.watchdogTopOffenders.take(5).forEachIndexed { oIdx, offender ->
                    Text(
                      text = "  offender[${oIdx + 1}]: $offender",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      lineHeight = 16.sp,
                      color = roadColors.blockedText,
                    )
                  }
                }
              }
            }

            if (DevMode.isOn) {
              DebugTouchTelemetryLine()
              InspectorTapTestSection()
            }

            // Controllable Mock Position, Simulate Drive, Signal & Test Spots
            GlassSurface(
              shape = HudShape.sm,
              isLighterInner = true,
              withShadow = false,
              modifier = Modifier.fillMaxWidth().testTag("inspector_mock_controls_section"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = stringResource(R.string.inspector_along_road),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    listOf(-50.0, -10.0, 10.0, 50.0).forEach { delta ->
                      val lbl = if (delta > 0) "+${delta.toInt()}m" else "${delta.toInt()}m"
                      val stepId = "inspector_step_${delta.toInt()}"
                      InspectorMiniChip(
                        label = lbl,
                        active = false,
                        enabled = uiState.isMockModeActive,
                        controlId = stepId,
                        onClick = { onStepAlongRoad(delta) },
                        modifier = Modifier.testTag(stepId),
                      )
                    }
                  }
                }

                // Simulate Drive Play/Pause + Speed Slider (0-120 km/h) + presets 5/30/60/90
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  val simBtnInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_sim_play_pause")
                      onToggleSimulateDrive()
                    },
                    enabled = uiState.isMockModeActive,
                    interactionSource = simBtnInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_sim_play_pause"),
                  ) {
                    Row(
                      modifier = Modifier.innerPressScale(simBtnInteraction),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Icon(
                        imageVector = if (uiState.isSimulatingDrive) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                      )
                      Text(
                        text =
                          if (uiState.isSimulatingDrive) stringResource(R.string.inspector_sim_pause)
                          else stringResource(R.string.inspector_sim_play),
                        fontSize = HudType.footnote.fontSize,
                        modifier = Modifier.padding(start = 4.dp),
                      )
                    }
                  }
                  val (simSpdVal, simSpdUnit) =
                    GeoMath.formatSpeedValueAndUnit(uiState.mockSpeedKmh, uiState.effectiveUnitSystem)
                  Text(
                    text =
                      if (simSpdUnit == "mph") stringResource(R.string.inspector_sim_speed_mph_format, simSpdVal)
                      else stringResource(R.string.inspector_sim_speed_format, simSpdVal),
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  if (uiState.simulationStatusMessage != null) {
                    Text(
                      text = uiState.simulationStatusMessage,
                      fontSize = HudType.footnote.fontSize,
                      fontWeight = FontWeight.SemiBold,
                      color = roadColors.unverifiedText,
                      maxLines = 1,
                      modifier = Modifier.weight(1f),
                    )
                  }
                }

                val isImperial = uiState.effectiveUnitSystem == com.example.data.model.UnitSystem.IMPERIAL
                val displayMaxSpeed = if (isImperial) 75f else 120f
                var isDraggingSpeed by remember { mutableStateOf(false) }
                var speedSliderFloat by remember {
                  mutableFloatStateOf(
                    if (isImperial) (uiState.mockSpeedKmh / 1.60934).toFloat().coerceIn(0f, 75f)
                    else uiState.mockSpeedKmh.toFloat().coerceIn(0f, 120f),
                  )
                }
                LaunchedEffect(uiState.mockSpeedKmh, isImperial) {
                  if (!isDraggingSpeed) {
                    speedSliderFloat =
                      if (isImperial) (uiState.mockSpeedKmh / 1.60934).toFloat().coerceIn(0f, 75f)
                      else uiState.mockSpeedKmh.toFloat().coerceIn(0f, 120f)
                  }
                }
                val speedSliderInteraction = rememberPressHapticInteractionSource()
                Row(
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Slider(
                    value = speedSliderFloat.coerceIn(0f, displayMaxSpeed),
                    onValueChange = {
                      isDraggingSpeed = true
                      speedSliderFloat = it
                      TouchTelemetry.recordControlHandled("inspector_speed_slider")
                      val kmh = if (isImperial) it.roundToInt() * 1.60934 else it.roundToInt().toDouble()
                      onMockSpeedChange(kmh)
                    },
                    onValueChangeFinished = { isDraggingSpeed = false },
                    valueRange = 0f..displayMaxSpeed,
                    enabled = uiState.isMockModeActive,
                    interactionSource = speedSliderInteraction,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("inspector_speed_slider"),
                  )
                  val presetsDisplay = if (isImperial) listOf(3, 20, 40, 55) else listOf(5, 30, 60, 90)
                  val curDisplayVal = if (isImperial) (uiState.mockSpeedKmh / 1.60934).roundToInt() else uiState.mockSpeedKmh.roundToInt()
                  presetsDisplay.forEach { preset ->
                    val presetTag = "inspector_speed_preset_$preset"
                    InspectorMiniChip(
                      label = "$preset",
                      active = curDisplayVal == preset,
                      enabled = uiState.isMockModeActive,
                      controlId = presetTag,
                      onClick = {
                        val kmh = if (isImperial) preset * 1.60934 else preset.toDouble()
                        onMockSpeedChange(kmh)
                      },
                      modifier = Modifier.testTag(presetTag),
                    )
                  }
                }

                // Accuracy slider (3-50 m) + Jitter switch
                var isDraggingAcc by remember { mutableStateOf(false) }
                var accSliderFloat by remember { mutableFloatStateOf(uiState.mockAccuracyMeters) }
                LaunchedEffect(uiState.mockAccuracyMeters) {
                  if (!isDraggingAcc) accSliderFloat = uiState.mockAccuracyMeters
                }
                val accSliderInteraction = rememberPressHapticInteractionSource()
                val jitterSwitchInteraction = rememberPressHapticInteractionSource()
                Row(
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = stringResource(R.string.inspector_accuracy_format, accSliderFloat.roundToInt()),
                    fontFamily = FontFamily.Monospace,
                    fontSize = HudType.footnote.fontSize,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Slider(
                    value = accSliderFloat,
                    onValueChange = {
                      isDraggingAcc = true
                      accSliderFloat = it
                      TouchTelemetry.recordControlHandled("inspector_accuracy_slider")
                      onMockAccuracyChange(it.roundToInt().toFloat())
                    },
                    onValueChangeFinished = { isDraggingAcc = false },
                    valueRange = 3f..50f,
                    enabled = uiState.isMockModeActive,
                    interactionSource = accSliderInteraction,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("inspector_accuracy_slider"),
                  )
                  Text(
                    text = stringResource(R.string.inspector_jitter),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Switch(
                    checked = uiState.mockJitterEnabled,
                    onCheckedChange = {
                      TouchTelemetry.recordControlHandled("inspector_jitter_switch")
                      onMockJitterChange(it)
                    },
                    enabled = uiState.isMockModeActive,
                    interactionSource = jitterSwitchInteraction,
                    modifier = Modifier.testTag("inspector_jitter_switch"),
                  )
                }

                // Test Spots (Save / Load / Delete / Restore defaults)
                Column(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .bringIntoViewRequester(spotsBringIntoViewRequester)
                      .testTag("inspector_spots_section"),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(
                      text = stringResource(R.string.inspector_spots_title),
                      fontSize = HudType.footnote.fontSize,
                      fontWeight = FontWeight.Bold,
                      color = MaterialTheme.colorScheme.primary,
                    )
                    val saveSpotInteraction = rememberPressHapticInteractionSource()
                    OutlinedButton(
                      onClick = {
                        TouchTelemetry.recordControlHandled("inspector_save_spot_button")
                        spotNameInput = currentRoadLabel.takeIf { it != "unknown" && it != "OFF-ROAD" } ?: ""
                        showSaveSpotDialog = true
                      },
                      enabled = uiState.location != null,
                      interactionSource = saveSpotInteraction,
                      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                      modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_save_spot_button"),
                    ) {
                      Row(
                        modifier = Modifier.innerPressScale(saveSpotInteraction),
                        verticalAlignment = Alignment.CenterVertically,
                      ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text(
                          text = stringResource(R.string.inspector_save_spot),
                          fontSize = HudType.footnote.fontSize,
                          modifier = Modifier.padding(start = 4.dp),
                        )
                      }
                    }
                  }
                  if (uiState.savedTestSpots.isEmpty()) {
                    Text(
                      text = stringResource(R.string.inspector_spots_empty),
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (DevMode.isOn) {
                      val restoreInteraction = rememberPressHapticInteractionSource()
                      OutlinedButton(
                        onClick = {
                          TouchTelemetry.recordControlHandled("inspector_restore_default_spots_button")
                          onRestoreDefaultSpots()
                        },
                        interactionSource = restoreInteraction,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_restore_default_spots_button"),
                      ) {
                        Text(
                          text = stringResource(R.string.inspector_restore_default_spots),
                          fontSize = HudType.footnote.fontSize,
                          modifier = Modifier.innerPressScale(restoreInteraction),
                        )
                      }
                    }
                  } else {
                  uiState.savedTestSpots.forEach { spot ->
                    val loadInteraction = rememberPressHapticInteractionSource()
                    val deleteInteraction = rememberPressHapticInteractionSource()
                    Row(
                      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("test_spot_row_${spot.id}"),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      TextButton(
                        onClick = {
                          TouchTelemetry.recordControlHandled("test_spot_load_${spot.id}")
                          onLoadSpot(spot)
                        },
                        interactionSource = loadInteraction,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_spot_load_${spot.id}"),
                      ) {
                        Text(
                          text =
                            String.format(
                              Locale.US,
                              "%s · %.0f° · %s",
                              spot.name,
                              spot.headingDeg,
                              if (spot.travelMode == TravelMode.DRIVING) "Drive" else "Walk",
                            ),
                          fontSize = HudType.footnote.fontSize,
                          fontWeight = FontWeight.Medium,
                          color = MaterialTheme.colorScheme.primary,
                          modifier = Modifier.fillMaxWidth().innerPressScale(loadInteraction),
                        )
                      }
                      IconButton(
                        onClick = {
                          TouchTelemetry.recordControlHandled("test_spot_delete_${spot.id}")
                          onDeleteSpot(spot.id)
                        },
                        interactionSource = deleteInteraction,
                        modifier = Modifier.size(48.dp).testTag("test_spot_delete_${spot.id}"),
                      ) {
                        Icon(
                          imageVector = Icons.Default.Delete,
                          contentDescription = stringResource(R.string.action_clear),
                          tint = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.innerPressScale(deleteInteraction).size(18.dp),
                        )
                      }
                    }
                  }
                }
              }
            }
          }

            // Network Simulation & Cache Controls (Part D)
            GlassSurface(
              shape = HudShape.sm,
              isLighterInner = true,
              withShadow = false,
              modifier = Modifier.fillMaxWidth().testTag("inspector_simulation_section"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                CompactDebugSwitchRow(
                  label = stringResource(R.string.settings_offline_mode),
                  checked = uiState.debugOffline,
                  onCheckedChange = {
                    onDebugFlagsChange(uiState.debugPoorGps, it, uiState.debugUncertain)
                  },
                  switchTestTag = "inspector_details_offline_switch",
                )
                CompactDebugSwitchRow(
                  label = stringResource(R.string.inspector_block_overpass),
                  checked = uiState.debugBlockOverpass,
                  onCheckedChange = {
                    onDebugNetworkSimulationChange(
                      it,
                      uiState.debugBlockTiles,
                      uiState.debugSlowNetwork,
                      uiState.debugForceOverpassError,
                    )
                  },
                  switchTestTag = "inspector_block_overpass_switch",
                )
                CompactDebugSwitchRow(
                  label = stringResource(R.string.inspector_block_tiles),
                  checked = uiState.debugBlockTiles,
                  onCheckedChange = {
                    onDebugNetworkSimulationChange(
                      uiState.debugBlockOverpass,
                      it,
                      uiState.debugSlowNetwork,
                      uiState.debugForceOverpassError,
                    )
                  },
                  switchTestTag = "inspector_block_tiles_switch",
                )
                CompactDebugSwitchRow(
                  label = stringResource(R.string.inspector_slow_network),
                  checked = uiState.debugSlowNetwork,
                  onCheckedChange = {
                    onDebugNetworkSimulationChange(
                      uiState.debugBlockOverpass,
                      uiState.debugBlockTiles,
                      it,
                      uiState.debugForceOverpassError,
                    )
                  },
                  switchTestTag = "inspector_slow_network_switch",
                )

                // Force Overpass error dropdown: Off / 406 / 429 / 502 / 504
                var errorMenuExpanded by remember { mutableStateOf(false) }
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = stringResource(R.string.inspector_force_overpass_error),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Box {
                    val errorMenuInteraction = rememberPressHapticInteractionSource()
                    FilledTonalButton(
                      onClick = {
                        TouchTelemetry.recordControlHandled("inspector_force_error_dropdown")
                        errorMenuExpanded = true
                      },
                      interactionSource = errorMenuInteraction,
                      shape = CircleShape,
                      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                      modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("inspector_force_error_dropdown"),
                    ) {
                      Row(
                        modifier = Modifier.innerPressScale(errorMenuInteraction),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                      ) {
                        Text(
                          text =
                            uiState.debugForceOverpassError?.toString()
                              ?: stringResource(R.string.inspector_error_none),
                          fontSize = HudType.footnote.fontSize,
                          fontWeight = FontWeight.Bold,
                          color =
                            if (uiState.debugForceOverpassError != null) roadColors.unverifiedText
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(
                          imageVector = Icons.Default.ArrowDropDown,
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                        )
                      }
                    }
                    DropdownMenu(
                      expanded = errorMenuExpanded,
                      onDismissRequest = { errorMenuExpanded = false },
                    ) {
                      val options: List<Int?> = listOf(null, 406, 429, 502, 504)
                      options.forEach { code ->
                        DropdownMenuItem(
                          text = {
                            Text(
                              text = code?.toString() ?: stringResource(R.string.inspector_error_none),
                              fontSize = HudType.footnote.fontSize,
                            )
                          },
                          onClick = {
                            errorMenuExpanded = false
                            TouchTelemetry.recordControlHandled("inspector_force_error_opt_${code ?: "off"}")
                            onDebugNetworkSimulationChange(
                              uiState.debugBlockOverpass,
                              uiState.debugBlockTiles,
                              uiState.debugSlowNetwork,
                              code,
                            )
                          },
                          modifier = Modifier.testTag("inspector_force_error_opt_${code ?: "off"}"),
                        )
                      }
                    }
                  }
                }

                // One-line Cache stats
                Text(
                  text = formatCacheStatsText(uiState),
                  fontFamily = FontFamily.Monospace,
                  fontSize = HudType.footnote.fontSize,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  modifier = Modifier.testTag("inspector_cache_stats"),
                )

                // Action buttons: Clear caches | Test Overpass | Reset debug overrides (FlowRow, no horizontalScroll)
                FlowRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  val clearCachesInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_clear_caches_button")
                      onClearCache()
                    },
                    interactionSource = clearCachesInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_clear_caches_button"),
                  ) {
                    Text(
                      text = stringResource(R.string.inspector_clear_caches),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(clearCachesInteraction),
                    )
                  }
                  val testOvpInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_test_overpass_button")
                      onTestOverpass()
                    },
                    enabled = !uiState.isTestingOverpass,
                    interactionSource = testOvpInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_test_overpass_button"),
                  ) {
                    Text(
                      text =
                        if (uiState.isTestingOverpass) stringResource(R.string.inspector_testing_overpass)
                        else stringResource(R.string.inspector_test_overpass),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(testOvpInteraction),
                    )
                  }
                  val pingOvpInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_ping_overpass_button")
                      onPingOverpass()
                    },
                    enabled = !uiState.isTestingOverpass,
                    interactionSource = pingOvpInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_ping_overpass_button"),
                  ) {
                    Text(
                      text = stringResource(R.string.inspector_ping_overpass),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(pingOvpInteraction),
                    )
                  }
                  val reloadRoadInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_reload_road_data_button")
                      onReloadRoadData()
                    },
                    interactionSource = reloadRoadInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_reload_road_data_button"),
                  ) {
                    Text(
                      text = stringResource(R.string.inspector_reload_road_data),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(reloadRoadInteraction),
                    )
                  }
                  val resetOvrInteraction = rememberPressHapticInteractionSource()
                  OutlinedButton(
                    onClick = {
                      TouchTelemetry.recordControlHandled("inspector_reset_overrides_button")
                      onResetDebugOverrides()
                    },
                    enabled = uiState.hasAnyDebugOverride,
                    interactionSource = resetOvrInteraction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("inspector_reset_overrides_button"),
                  ) {
                    Text(
                      text = stringResource(R.string.settings_reset_overrides),
                      fontSize = HudType.footnote.fontSize,
                      modifier = Modifier.innerPressScale(resetOvrInteraction),
                    )
                  }
                }

                // Test Overpass results
                if (uiState.overpassTestResults.isNotEmpty()) {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("inspector_test_overpass_results"),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                  ) {
                    uiState.overpassTestResults.forEach { res ->
                      val host = extractHost(res.endpoint)
                      Text(
                        text = "$host · tiny=${res.tinyStatus}(${res.tinyDurationMs}ms) · road=${res.roadStatus}(${res.roadDurationMs}ms)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
              }
            }

            // Recent Request Logs (Overpass + Tiles)
            if (uiState.recentOverpassLogs.isNotEmpty()) {
              GlassSurface(
                shape = HudShape.sm,
                isLighterInner = true,
                withShadow = false,
                modifier = Modifier.fillMaxWidth().testTag("inspector_overpass_logs"),
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                  verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  Text(
                    text = "Requests (latest ${uiState.recentOverpassLogs.take(5).size})",
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  uiState.recentOverpassLogs.take(5).forEach { log ->
                    val host = extractHost(log.endpoint)
                    val flags =
                      listOfNotNull(
                        if (log.hedged) "hedged" else null,
                        if (log.cancelled) "cancelled" else null,
                      ).joinToString(",")
                    val flagSuffix = if (flags.isNotEmpty()) " [$flags]" else ""
                    Text(
                      text =
                        String.format(
                          Locale.US,
                          "[%s] %s · %s %s · %s · %.1fKB · %dms · f=%d c=%d%s",
                          log.source,
                          host,
                          log.method,
                          log.protocol,
                          log.status,
                          log.responseSizeKb,
                          log.durationMs,
                          log.cellsFetched,
                          log.cellsCached,
                          flagSuffix,
                        ),
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = if (log.succeeded) MaterialTheme.colorScheme.onSurface else roadColors.unverifiedText,
                    )
                    val extra =
                      listOfNotNull(
                        listOfNotNull(
                          log.dnsMs?.let { "dns=${it}ms" },
                          log.connectMs?.let { "tcp=${it}ms" },
                          log.tlsMs?.let { "tls=${it}ms" },
                          log.firstByteMs?.let { "ttfb=${it}ms" },
                        ).takeIf { it.isNotEmpty() }?.joinToString(" "),
                        log.responseHeadersSummary?.takeIf { it.isNotBlank() },
                        log.cooldownSummary.takeIf { it.isNotBlank() },
                        log.failures.takeIf { it.isNotEmpty() }?.joinToString("; ")?.let { "err=$it" },
                        log.responseSnippet?.takeIf { !log.succeeded && it.isNotBlank() }?.let { "body=$it" },
                      ).joinToString(" | ")
                    if (extra.isNotEmpty()) {
                      Text(
                        text = extra,
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                      )
                    }
                  }
                }
              }
            }

            // Off-road diagnostics
            if (offRoad.isOffRoad) {
              GlassSurface(
                shape = HudShape.sm,
                isLighterInner = true,
                withShadow = false,
                modifier = Modifier.fillMaxWidth().testTag("inspector_offroad_section"),
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text =
                      "OFF-ROAD: ${offRoad.reason ?: "outside road match"} · radius=${offRoad.matchRadiusMeters.toInt()}m -> ${offRoad.searchRadiusMeters.toInt()}m",
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = roadColors.unverifiedText,
                  )
                  Text(
                    text =
                      if (selectedOffRoad != null) {
                        "Selected: ${selectedOffRoad.badgeId} · way=${selectedOffRoad.candidate.way.id} (${displayNameOrRef(selectedOffRoad.candidate.name)}) · fwd=${offRoad.chosenForwardAlongWay}"
                      } else {
                        "Selected: none"
                      },
                    fontSize = HudType.footnote.fontSize,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  offRoad.candidates.forEach { c ->
                    Text(
                      text =
                        "${c.badgeId} ${c.side.name} · way=${c.candidate.way.id} · ${displayNameOrRef(c.candidate.name)} · ${c.distanceMeters.toInt()}m closest",
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            // Features, branches & raw tags with [tiles]/[overpass] source
            val top5 = uiState.features.take(5)
            if (top5.isEmpty()) {
              Text(
                text =
                  stringResource(
                    R.string.no_features_ahead,
                    formatRoadDistance(uiState.lookaheadMeters, uiState.effectiveUnitSystem),
                  ),
                fontSize = HudType.footnote.fontSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp),
              )
            } else {
              top5.forEach { feat ->
                val isFeatExpanded = expandedFeatureKeys[feat.index] != false
                val featName = displayNameOrRef(BilingualName.fromOsmTags(feat.osmTags))
                val featLeads = feat.branches.firstOrNull { !it.leadsTo.isNullOrBlank() }?.leadsTo ?: "?"
                val featStatus = feat.branches.firstOrNull()?.status?.let { shortStatusWord(it) } ?: "Open"
                val srcLabel = feat.source.name.lowercase(Locale.US)
                val rulePart =
                  if (feat.ruleId.isNotBlank()) {
                    String.format(Locale.US, " · %s (%.2f)", feat.ruleId, feat.confidence)
                  } else {
                    ""
                  }
                val featLine =
                  "${feat.index} ${shortFeatureTypeName(feat.effectiveDisplayType())} · ${feat.distanceMeters.toInt()} m · $featName · leads to $featLeads · $featStatus [$srcLabel]$rulePart"

                GlassSurface(
                  shape = HudShape.sm,
                  isLighterInner = true,
                  withShadow = false,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                  ) {
                    val featInteraction = rememberPressHapticInteractionSource()
                    Surface(
                      onClick = {
                        TouchTelemetry.recordControlHandled("inspector_feature_row_${feat.index}")
                        expandedFeatureKeys[feat.index] = !isFeatExpanded
                      },
                      interactionSource = featInteraction,
                      shape = HudShape.xs,
                      color = Color.Transparent,
                      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("inspector_feature_row_${feat.index}"),
                    ) {
                      Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(
                          text = featLine,
                          fontSize = HudType.footnote.fontSize,
                          fontWeight = FontWeight.SemiBold,
                          color = MaterialTheme.colorScheme.onSurface,
                          maxLines = 2,
                          modifier = Modifier.fillMaxWidth().innerPressScale(featInteraction),
                        )
                      }
                    }

                    if (isFeatExpanded) {
                      val extraGeo =
                        buildList {
                          feat.staggerOffsetMeters?.let { add("stagger=${it.roundToInt()}m") }
                          feat.dualCarriagewayOffsetMeters?.let { add("dualOff=${it.roundToInt()}m") }
                          feat.frontageSide?.let { add("side=${it.name}") }
                        }.joinToString(" ")
                      val ruleConf =
                        String.format(
                          Locale.US,
                          "rule=%s conf=%.2f | node=%s %s %s",
                          feat.ruleId.ifBlank { "none" },
                          feat.confidence,
                          feat.anchorNodeId?.toString() ?: "none",
                          extraGeo,
                          feat.osmTags.toDisplayMap(),
                        )
                      Text(
                        text = ruleConf,
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp).testTag("inspector_feature_tags_${feat.index}"),
                      )
                      feat.hiddenSubFeatures.forEachIndexed { hIdx, hidden ->
                        Text(
                          text =
                            String.format(
                              Locale.US,
                              "  grouped[%d]: %s · %dm · %s (%.2f)",
                              hIdx + 1,
                              shortFeatureTypeName(hidden.effectiveDisplayType()),
                              hidden.distanceMeters.toInt(),
                              hidden.ruleId.ifBlank { "raw" },
                              hidden.confidence,
                            ),
                          fontFamily = FontFamily.Monospace,
                          fontSize = HudType.footnote.fontSize,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.padding(start = 10.dp).testTag("inspector_hidden_sub_${feat.index}_$hIdx"),
                        )
                      }
                    }

                    if (expectsMultipleBranches(feat.type) && feat.branches.size == 1) {
                      Text(
                        text = "⚠ only 1 branch found",
                        fontSize = HudType.footnote.fontSize,
                        fontWeight = FontWeight.Medium,
                        color = roadColors.unverifiedText,
                        modifier = Modifier.padding(start = 6.dp),
                      )
                    }

                    feat.branches.forEach { br ->
                      val brKey = "${feat.index}_${br.badgeId}"
                      val isBrExpanded = expandedBranchKeys[brKey] != false
                      val brName = displayNameOrRef(br.name, fallback = "unnamed")
                      val brLeads = br.leadsTo ?: "?"
                      val brLine =
                        "${br.badgeId} ${shortDirName(br.relativeDirection)} · ${br.distanceMeters.toInt()} m · $brName · leads to $brLeads · ${shortStatusWord(br.status)}"
                      val brInteraction = rememberPressHapticInteractionSource()

                      Surface(
                        onClick = {
                          TouchTelemetry.recordControlHandled("inspector_branch_row_$brKey")
                          expandedBranchKeys[brKey] = !isBrExpanded
                        },
                        interactionSource = brInteraction,
                        shape = HudShape.xs,
                        color = Color.Transparent,
                        modifier =
                          Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(start = 10.dp)
                            .testTag("inspector_branch_row_$brKey"),
                      ) {
                        Box(contentAlignment = Alignment.CenterStart) {
                          Text(
                            text = brLine,
                            fontSize = HudType.footnote.fontSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth().innerPressScale(brInteraction),
                          )
                        }
                      }

                      if (isBrExpanded) {
                        Text(
                          text = "way=${br.wayId} ${br.osmTags.toDisplayMap()}",
                          fontFamily = FontFamily.Monospace,
                          fontSize = HudType.footnote.fontSize,
                          lineHeight = 16.sp,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.padding(start = 16.dp).testTag("inspector_branch_tags_$brKey"),
                        )
                      }
                    }
                  }
                }
              }
            }

            // Feature Census within 1.5 km + Jump buttons (150 m before nearest instance, facing it)
            GlassSurface(
              shape = HudShape.sm,
              isLighterInner = true,
              withShadow = false,
              modifier = Modifier.fillMaxWidth().testTag("inspector_feature_census_section"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text = stringResource(R.string.inspector_feature_census),
                  fontSize = HudType.footnote.fontSize,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
                if (uiState.featureCensus.isEmpty()) {
                  Text(
                    text = stringResource(R.string.inspector_census_empty),
                    fontSize = HudType.footnote.fontSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                } else {
                  uiState.featureCensus.forEach { entry ->
                    val jumpInteraction = rememberPressHapticInteractionSource()
                    val saveCensusInteraction = rememberPressHapticInteractionSource()
                    Row(
                      modifier = Modifier.fillMaxWidth().testTag("census_row_${entry.type.name}"),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(
                        text = "${shortFeatureTypeName(entry.type)} × ${entry.count} · ${entry.nearestDistanceMeters.toInt()} m",
                        fontFamily = FontFamily.Monospace,
                        fontSize = HudType.footnote.fontSize,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).padding(end = 6.dp),
                      )
                      OutlinedButton(
                        onClick = {
                          TouchTelemetry.recordControlHandled("census_jump_${entry.type.name}")
                          onJumpToCensusFeature(entry)
                        },
                        interactionSource = jumpInteraction,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("census_jump_${entry.type.name}"),
                      ) {
                        Text(
                          text = stringResource(R.string.inspector_jump),
                          fontSize = HudType.footnote.fontSize,
                          modifier = Modifier.innerPressScale(jumpInteraction),
                        )
                      }
                      Spacer(modifier = Modifier.width(4.dp))
                      OutlinedButton(
                        onClick = {
                          TouchTelemetry.recordControlHandled("census_save_${entry.type.name}")
                          onSaveCensusAsSpot(entry)
                        },
                        interactionSource = saveCensusInteraction,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("census_save_${entry.type.name}"),
                      ) {
                        Text(
                          text = stringResource(R.string.inspector_spot_save_short),
                          fontSize = HudType.footnote.fontSize,
                          modifier = Modifier.innerPressScale(saveCensusInteraction),
                        )
                      }
                    }
                  }
                }
              }
            }

            // Ignored Live Jumps (>500m in <2s)
            if (uiState.ignoredLiveJumps.isNotEmpty()) {
              GlassSurface(
                shape = HudShape.sm,
                isLighterInner = true,
                withShadow = false,
                modifier = Modifier.fillMaxWidth().testTag("inspector_live_jumps_section"),
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = stringResource(R.string.inspector_live_jumps_title),
                    fontSize = HudType.footnote.fontSize,
                    fontWeight = FontWeight.Bold,
                    color = roadColors.unverifiedText,
                  )
                  uiState.ignoredLiveJumps.take(5).forEach { jumpLine ->
                    Text(
                      text = jumpLine,
                      fontFamily = FontFamily.Monospace,
                      fontSize = HudType.footnote.fontSize,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }

            // Orientation & Window Diagnostics
            OrientationDiagnosticsCard(
              uiState = uiState,
              windowWidthDp = windowWidthDp,
              windowHeightDp = windowHeightDp,
              windowSizeClassSummary = windowSizeClassSummary,
            )
          }
        }
      }
    }
  }

  if (showSaveSpotDialog) {
    AlertDialog(
      onDismissRequest = { showSaveSpotDialog = false },
      title = { Text(text = stringResource(R.string.inspector_save_spot_title)) },
      text = {
        OutlinedTextField(
          value = spotNameInput,
          onValueChange = { spotNameInput = it },
          placeholder = { Text(text = stringResource(R.string.inspector_spot_name_hint)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("save_spot_name_input"),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            onSaveSpot(spotNameInput)
            showSaveSpotDialog = false
          },
          modifier = Modifier.testTag("save_spot_confirm_button"),
        ) {
          Text(text = stringResource(R.string.action_save))
        }
      },
      dismissButton = {
        TextButton(onClick = { showSaveSpotDialog = false }) {
          Text(text = stringResource(R.string.action_cancel))
        }
      },
    )
  }

  if (showReportDialog) {
    val reportText = remember(uiState) { buildInspectorPlainText(uiState) }
    InspectorReportFullScreenDialog(
      reportText = reportText,
      onCopy = {
        clipboardManager.setText(AnnotatedString(reportText))
        copiedRecently = true
        onReportCopied()
      },
      onDismiss = { showReportDialog = false },
    )
  }
}
