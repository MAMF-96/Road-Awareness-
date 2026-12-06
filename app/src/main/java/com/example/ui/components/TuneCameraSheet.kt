package com.example.ui.components

import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.LocalHudWindow
import com.example.ui.ds.components.HudSheet
import com.example.ui.ds.components.HudSlider
import com.example.ui.ds.components.LocalHudInputsLocked
import com.example.ui.ds.components.SheetDetent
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
import androidx.compose.foundation.layout.ColumnScope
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
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.LocalRoadColors
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)

@Composable
fun TuneCameraSheet(
  uiState: RoadHudUiState,
  maxScreenHeight: Dp,
  onUpdateTuning: (
    zoomTrim: Double?,
    tiltOverrideDeg: Double?,
    vehiclePosFraction: Double?,
    curveLeanPercent: Int?,
  ) -> Unit,
  onReset: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val roadColors = LocalRoadColors.current
  val settings = uiState.settings
  val maxSheetHeight = (maxScreenHeight * 0.45f).coerceAtLeast(180.dp)
  val defaultTilt =
    when (settings.chaseCameraDistance) {
      ChaseCameraDistance.VERY_CLOSE -> 68.0
      ChaseCameraDistance.CLOSE -> 66.0
      ChaseCameraDistance.NORMAL -> 62.0
      ChaseCameraDistance.FAR -> 60.0
    }
  val defaultPosPct =
    when (settings.chaseCameraDistance) {
      ChaseCameraDistance.VERY_CLOSE -> 86f
      ChaseCameraDistance.CLOSE -> 84f
      ChaseCameraDistance.NORMAL -> 80f
      ChaseCameraDistance.FAR -> 78f
    }

  val curTilt = (settings.chaseTiltOverrideDeg ?: defaultTilt).toFloat().coerceIn(40f, 75f)
  val curPosPct = ((settings.chaseVehiclePosFraction ?: (defaultPosPct / 100.0)) * 100.0).toFloat().coerceIn(65f, 90f)
  val curZoomTrim = settings.chaseZoomTrim.toFloat().coerceIn(-3.0f, 3.0f)
  val curLean = settings.chaseCurveLeanPercent.toFloat().coerceIn(0f, 100f)

  val window = LocalHudWindow.current
  val landscape = window.widthDp > window.heightDp
  val locked = uiState.showSearchSpeedCaution
  val body: @Composable ColumnScope.() -> Unit = {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = stringResource(R.string.tune_camera_title),
        fontSize = HudType.subheadline.fontSize,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      val resetInteraction = rememberPressHapticInteractionSource()
      TextButton(
        onClick = {
          TouchTelemetry.recordControlHandled("tune_camera_reset_button")
          onReset()
        },
        enabled = !LocalHudInputsLocked.current,
        interactionSource = resetInteraction,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tune_camera_reset_button"),
      ) {
        Text(
          text = stringResource(R.string.action_reset),
          fontSize = HudType.footnote.fontSize,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.innerPressScale(resetInteraction),
        )
      }
      val closeInteraction = rememberPressHapticInteractionSource()
      IconButton(
        onClick = {
          TouchTelemetry.recordControlHandled("tune_camera_close_button")
          onClose()
        },
        interactionSource = closeInteraction,
        modifier = Modifier.size(48.dp).testTag("tune_camera_close_button"),
      ) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = stringResource(R.string.action_close),
          modifier = Modifier.innerPressScale(closeInteraction).size(20.dp),
        )
      }
    }

    HorizontalDivider(color = roadColors.divider)

    Column(
      modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      TuneSliderRow(
        label = stringResource(R.string.tune_camera_distance),
        valueText = String.format(Locale.US, "%+.1f", curZoomTrim),
        value = curZoomTrim,
        valueRange = -3.0f..3.0f,
        onValueChange = { v ->
          val stepped = ((v * 10f).roundToInt() / 10.0)
          onUpdateTuning(stepped, null, null, null)
        },
        testTag = "tune_camera_distance_slider",
      )
      TuneSliderRow(
        label = stringResource(R.string.tune_camera_tilt),
        valueText = "${curTilt.roundToInt()}°",
        value = curTilt,
        valueRange = 40f..75f,
        onValueChange = { v ->
          onUpdateTuning(null, v.roundToInt().toDouble(), null, null)
        },
        testTag = "tune_camera_tilt_slider",
      )
      TuneSliderRow(
        label = stringResource(R.string.tune_camera_vehicle_pos),
        valueText = "${curPosPct.roundToInt()}%",
        value = curPosPct,
        valueRange = 65f..90f,
        onValueChange = { v ->
          onUpdateTuning(null, null, v.roundToInt() / 100.0, null)
        },
        testTag = "tune_camera_pos_slider",
      )
      TuneSliderRow(
        label = stringResource(R.string.tune_camera_curve_lean),
        valueText = "${curLean.roundToInt()}%",
        value = curLean,
        valueRange = 0f..100f,
        onValueChange = { v ->
          onUpdateTuning(null, null, null, v.roundToInt())
        },
        testTag = "tune_camera_lean_slider",
      )
    }
  }
  if (landscape) {
    // Landscape keeps the anchored card over the free map area (see RoadAwarenessScreen landscape mount).
    GlassSurface(
      shape = HudShape.md,
      highOpacity = true,
      modifier = modifier.fillMaxWidth().heightIn(max = maxSheetHeight).testTag("tune_camera_sheet"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = body,
      )
    }
  } else {
    var detent by rememberSaveable { mutableStateOf(SheetDetent.MEDIUM) }
    HudSheet(
      detent = detent,
      onDetentChange = { detent = it },
      modifier = modifier,
      lockedWhileDriving = locked,
      sheetModifier = Modifier.testTag("tune_camera_sheet"),
      content = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp), content = body)
      },
    )
  }
}

@Composable
internal fun TuneSliderRow(
  label: String,
  valueText: String,
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  onValueChange: (Float) -> Unit,
  testTag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = label,
      fontSize = HudType.footnote.fontSize,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.width(104.dp),
    )
    HudSlider(
      value = value,
      onValueChange = {
        TouchTelemetry.recordControlHandled(testTag)
        onValueChange(it)
      },
      valueLabel = valueText,
      modifier = Modifier.weight(1f),
      valueRange = valueRange,
      sliderModifier = Modifier.testTag(testTag),
    )
  }
}
