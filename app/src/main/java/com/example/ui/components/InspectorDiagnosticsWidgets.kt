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

@Composable
internal fun OrientationDiagnosticsCard(
  uiState: RoadHudUiState,
  windowWidthDp: Int,
  windowHeightDp: Int,
  windowSizeClassSummary: String,
) {
  val context = LocalContext.current
  val config = LocalConfiguration.current
  val roadColors = LocalRoadColors.current
  val activity = remember(context) { context.findActivity() }
  val manifestScreenOrientation =
    remember(activity) {
      runCatching {
        activity?.let { act ->
          val pm = act.packageManager
          pm.getActivityInfo(act.componentName, 0).screenOrientation
        } ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
      }.getOrDefault(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }
  val reqOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
  val configOrientationLabel =
    when (config.orientation) {
      Configuration.ORIENTATION_LANDSCAPE -> "LANDSCAPE"
      Configuration.ORIENTATION_PORTRAIT -> "PORTRAIT"
      else -> "UNDEFINED(${config.orientation})"
    }
  val wDp = if (windowWidthDp > 0) windowWidthDp else config.screenWidthDp
  val hDp = if (windowHeightDp > 0) windowHeightDp else config.screenHeightDp
  val sizeClassLabel = windowSizeClassSummary.ifBlank { "${wDp}x${hDp}dp" }

  val requestedIsLandscape =
    reqOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE ||
      reqOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ||
      reqOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE ||
      uiState.settings.developerOrientation == DeveloperOrientation.LANDSCAPE
  val landscapeMismatch = requestedIsLandscape && config.orientation != Configuration.ORIENTATION_LANDSCAPE

  GlassSurface(
    shape = HudShape.sm,
    isLighterInner = true,
    withShadow = false,
    modifier = Modifier.fillMaxWidth().testTag("inspector_orientation_section"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = stringResource(R.string.inspector_orientation_title),
        fontSize = HudType.footnote.fontSize,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = "cfg=$configOrientationLabel · win=${wDp}x${hDp}dp · $sizeClassLabel",
        fontFamily = FontFamily.Monospace,
        fontSize = HudType.footnote.fontSize,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text =
          "requested=${orientationConstantName(reqOrientation)}($reqOrientation) · " +
            "manifest=${orientationConstantName(manifestScreenOrientation)}($manifestScreenOrientation)",
        fontFamily = FontFamily.Monospace,
        fontSize = HudType.footnote.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (landscapeMismatch) {
        Text(
          text = stringResource(R.string.inspector_orientation_warning),
          fontSize = HudType.footnote.fontSize,
          fontWeight = FontWeight.SemiBold,
          color = roadColors.unverifiedText,
          modifier = Modifier.testTag("inspector_orientation_warning"),
        )
      }
    }
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

internal fun orientationConstantName(code: Int): String =
  when (code) {
    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED -> "unspecified"
    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> "landscape"
    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> "portrait"
    ActivityInfo.SCREEN_ORIENTATION_USER -> "user"
    ActivityInfo.SCREEN_ORIENTATION_BEHIND -> "behind"
    ActivityInfo.SCREEN_ORIENTATION_SENSOR -> "sensor"
    ActivityInfo.SCREEN_ORIENTATION_NOSENSOR -> "nosensor"
    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> "sensorLandscape"
    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> "sensorPortrait"
    ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> "reverseLandscape"
    ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT -> "reversePortrait"
    ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR -> "fullSensor"
    ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE -> "userLandscape"
    ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT -> "userPortrait"
    ActivityInfo.SCREEN_ORIENTATION_FULL_USER -> "fullUser"
    ActivityInfo.SCREEN_ORIENTATION_LOCKED -> "locked"
    else -> "code_$code"
  }

@Composable
internal fun InspectorReportFullScreenDialog(
  reportText: String,
  onCopy: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().safeDrawingPadding().testTag("inspector_report_dialog"),
      color = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.inspector_report_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OutlinedButton(
              onClick = onCopy,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
              modifier = Modifier.height(48.dp).testTag("report_copy_button"),
            ) {
              Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
              Text(
                text = stringResource(R.string.inspector_copy_report),
                fontSize = HudType.footnote.fontSize,
                modifier = Modifier.padding(start = 4.dp),
              )
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.size(48.dp).testTag("report_close_button"),
            ) {
              Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
            }
          }
        }

        Surface(
          color = LocalRoadColors.current.unverifiedBg,
          shape = HudShape.sm,
          modifier = Modifier.fillMaxWidth().testTag("report_clipboard_note"),
        ) {
          Text(
            text = stringResource(R.string.inspector_report_clipboard_note),
            fontSize = HudType.footnote.fontSize,
            fontWeight = FontWeight.Medium,
            color = LocalRoadColors.current.unverifiedText,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          )
        }

        HorizontalDivider(color = LocalRoadColors.current.divider)

        SelectionContainer(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = reportText,
            fontFamily = FontFamily.Monospace,
            fontSize = HudType.footnote.fontSize,
            lineHeight = 16.sp,
            softWrap = true,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().testTag("inspector_report_text"),
          )
        }
      }
    }
  }
}

@Composable
internal fun DebugOverrideBadge() {
  val roadColors = LocalRoadColors.current
  Box(
    modifier =
      Modifier
        .clip(CircleShape)
        .background(roadColors.unverifiedBg)
        .padding(horizontal = 7.dp, vertical = 2.dp)
        .testTag("debug_override_badge"),
  ) {
    Text(
      text = stringResource(R.string.inspector_debug_override),
      color = roadColors.unverifiedText,
      fontSize = HudType.footnote.fontSize,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
    )
  }
}

@Composable
internal fun DebugTouchTelemetryLine() {
  val action by TouchTelemetry.debugLastTouchAction
  val latencyMs by TouchTelemetry.debugLastTouchLatencyMs
  val controlId by TouchTelemetry.debugLastControlId
  Text(
    text = "Last touch: $action · ${latencyMs}ms · id=$controlId",
    fontFamily = FontFamily.Monospace,
    fontSize = HudType.footnote.fontSize,
    fontWeight = FontWeight.Medium,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.fillMaxWidth().testTag("inspector_touch_telemetry"),
  )
}

@Composable
internal fun InspectorTapTestSection() {
  val tapCounts = remember { mutableStateListOf(0, 0, 0, 0, 0, 0, 0, 0, 0) }
  var tapTestSlider by remember { mutableFloatStateOf(50f) }
  val sliderInteraction = rememberPressHapticInteractionSource()

  GlassSurface(
    shape = HudShape.sm,
    isLighterInner = true,
    withShadow = false,
    modifier = Modifier.fillMaxWidth().testTag("inspector_tap_test_section"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Tap test",
          fontSize = HudType.footnote.fontSize,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = "slider=${tapTestSlider.roundToInt()}",
          fontFamily = FontFamily.Monospace,
          fontSize = HudType.footnote.fontSize,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("tap_test_slider_value"),
        )
      }

      for (rowIdx in 0 until 3) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          for (colIdx in 0 until 3) {
            val index = rowIdx * 3 + colIdx
            val btnNum = index + 1
            val btnTag = "tap_test_btn_$btnNum"
            val interactionSource = rememberPressHapticInteractionSource()
            val pressed by interactionSource.collectIsPressedAsState()
            Button(
              onClick = {
                tapCounts[index] = tapCounts[index] + 1
                TouchTelemetry.recordControlHandled(btnTag)
              },
              interactionSource = interactionSource,
              colors =
                ButtonDefaults.buttonColors(
                  containerColor =
                    if (pressed) MaterialTheme.colorScheme.primary.copy(alpha = HudAlpha.opaque)
                    else MaterialTheme.colorScheme.primaryContainer,
                  contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
              contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
              modifier = Modifier.weight(1f).height(52.dp).testTag(btnTag),
            ) {
              Text(
                text = "#$btnNum (${tapCounts[index]})",
                fontSize = HudType.footnote.fontSize,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.innerPressScale(interactionSource),
              )
            }
          }
        }
      }

      Slider(
        value = tapTestSlider,
        onValueChange = {
          tapTestSlider = it
          TouchTelemetry.recordControlHandled("tap_test_slider")
        },
        valueRange = 0f..100f,
        interactionSource = sliderInteraction,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tap_test_slider"),
      )
    }
  }
}

@Composable
internal fun InspectorMiniChip(
  label: String,
  active: Boolean,
  enabled: Boolean = true,
  controlId: String = "inspector_chip_$label",
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()
  val bg =
    when {
      !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = HudAlpha.medium)
      active && pressed -> MaterialTheme.colorScheme.primary.copy(alpha = HudAlpha.opaque)
      active -> MaterialTheme.colorScheme.primary
      pressed -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = HudAlpha.opaque)
      else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = HudAlpha.strong)
    }
  val fg =
    when {
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
      active -> MaterialTheme.colorScheme.onPrimary
      else -> MaterialTheme.colorScheme.onSurface
    }
  FilledTonalButton(
    onClick = {
      TouchTelemetry.recordControlHandled(controlId)
      onClick()
    },
    enabled = enabled,
    interactionSource = interactionSource,
    shape = CircleShape,
    colors =
      ButtonDefaults.filledTonalButtonColors(
        containerColor = bg,
        contentColor = fg,
        disabledContainerColor = bg,
        disabledContentColor = fg,
      ),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
    modifier = modifier.defaultMinSize(minWidth = 44.dp, minHeight = 40.dp).heightIn(min = 40.dp),
  ) {
    Text(
      text = label,
      color = fg,
      fontSize = HudType.footnote.fontSize,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      modifier = Modifier.innerPressScale(interactionSource),
    )
  }
}
