package com.example.ui.components

import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudType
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.Role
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
import androidx.compose.runtime.collectAsState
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
fun SettingsBottomSheet(
  uiState: RoadHudUiState,
  onSelectTheme: (ThemePreference) -> Unit,
  @Suppress("UNUSED_PARAMETER") onSelectPanelStyle: (PanelStyle) -> Unit = {}, // UI is always dark; kept for call-site compatibility
  onToggleExperimentalBlur: (Boolean) -> Unit,
  onToggleReduceTransparency: (Boolean) -> Unit,
  onToggleArabicTts: (Boolean) -> Unit,
  onToggleShowInspector: (Boolean) -> Unit,
  onToggleMockMode: (Boolean) -> Unit,
  onOfflineOverrideChange: (Boolean) -> Unit = {},
  onSelectDeveloperOrientation: (DeveloperOrientation) -> Unit = {},
  onSelectLandscapePanelSide: (LandscapePanelSide) -> Unit = {},
  onSelectUnitPreference: (UnitPreference) -> Unit = {},
  onToggleShowMinorJunctions: (Boolean) -> Unit = {},
  onToggleShowPassedStreets: (Boolean) -> Unit = {},
  onToggleLandmarksAhead: (Boolean) -> Unit = {},
  onSelectLadderOrder: (LadderOrder) -> Unit = {},
  onSelectStreetDisplay: (com.example.data.model.StreetDisplayMode) -> Unit = {},
  onSetShowSchematic: (Boolean) -> Unit = {},
  mapServiceActions: MapServiceActions = MapServiceActions(),
  onToggleTripHistory: (Boolean) -> Unit = {},
  @Suppress("UNUSED_PARAMETER") onClearTripHistory: () -> Unit = {},
  onOpenTripHistory: () -> Unit = {},
  onClearLearnedUTurns: () -> Unit = {},
  onShowIntro: () -> Unit = {},
  onToggleChaseCamera: (Boolean) -> Unit = {},
  onSelectChaseCameraDistance: (ChaseCameraDistance) -> Unit = {},
  onOpenTuneCamera: () -> Unit = {},
  onTogglePerformanceMode: (Boolean) -> Unit = {},
  onSelectQualitySetting: (QualitySetting) -> Unit = {},
  onToggleKeepScreenOn: (Boolean) -> Unit = {},
  onToggleBackgroundTracking: (Boolean) -> Unit = {},
  onSelectLadderTextSize: (LadderTextSize) -> Unit = {},
  onSelectNameOrder: (NameOrder) -> Unit = {},
  onToggleShowDataSourceChips: (Boolean) -> Unit = {},
  onToggleShowGraphEdges: (Boolean) -> Unit = {},
  onResetDebugOverrides: () -> Unit,
  onClearCache: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val roadColors = LocalRoadColors.current
  val layoutDir = LocalLayoutDirection.current
  val effectiveLandscapeSide =
    uiState.settings.landscapePanelSide
      ?: if (layoutDir == LayoutDirection.Rtl) LandscapePanelSide.RIGHT else LandscapePanelSide.LEFT

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = if (roadColors.isDark) BottomSheetDefaults.ContainerColor else GlassTokens.LightSolidSurface,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = stringResource(R.string.settings_title),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )

      // Map / Display / Ladder / Data & offline / Advanced (collapsed)
      SettingsSection(
        title = stringResource(R.string.settings_section_map),
        tag = "settings_section_map",
      ) {
        Text(
          text = stringResource(R.string.settings_theme),
          fontSize = HudType.callout.fontSize,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.theme_auto),
            selected = uiState.settings.themePreference == ThemePreference.AUTO,
            onClick = { onSelectTheme(ThemePreference.AUTO) },
            modifier = Modifier.weight(1f).testTag("theme_auto_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.theme_light),
            selected = uiState.settings.themePreference == ThemePreference.LIGHT,
            onClick = { onSelectTheme(ThemePreference.LIGHT) },
            modifier = Modifier.weight(1f).testTag("theme_light_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.theme_dark),
            selected = uiState.settings.themePreference == ThemePreference.DARK,
            onClick = { onSelectTheme(ThemePreference.DARK) },
            modifier = Modifier.weight(1f).testTag("theme_dark_chip"),
          )
        }

        Text(
          text = stringResource(R.string.settings_street_display),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val sdm = uiState.settings.streetDisplayMode
          ThemeOptionChip(
            label = stringResource(R.string.street_display_map_labels),
            selected = sdm == com.example.data.model.StreetDisplayMode.MAP_LABELS,
            onClick = { onSelectStreetDisplay(com.example.data.model.StreetDisplayMode.MAP_LABELS) },
            modifier = Modifier.weight(1f).testTag("street_display_map"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.street_display_ladder),
            selected = sdm == com.example.data.model.StreetDisplayMode.LADDER,
            onClick = { onSelectStreetDisplay(com.example.data.model.StreetDisplayMode.LADDER) },
            modifier = Modifier.weight(1f).testTag("street_display_ladder"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.street_display_both),
            selected = sdm == com.example.data.model.StreetDisplayMode.BOTH,
            onClick = { onSelectStreetDisplay(com.example.data.model.StreetDisplayMode.BOTH) },
            modifier = Modifier.weight(1f).testTag("street_display_both"),
          )
        }

      }

      SettingsSection(
        title = stringResource(R.string.settings_section_display),
        tag = "settings_section_display",
      ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(R.string.settings_units),
          fontSize = HudType.callout.fontSize,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.units_auto),
            selected = uiState.settings.unitPreference == UnitPreference.AUTO,
            onClick = { onSelectUnitPreference(UnitPreference.AUTO) },
            modifier = Modifier.weight(1f).testTag("units_auto_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.units_metric),
            selected = uiState.settings.unitPreference == UnitPreference.METRIC,
            onClick = { onSelectUnitPreference(UnitPreference.METRIC) },
            modifier = Modifier.weight(1f).testTag("units_metric_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.units_imperial),
            selected = uiState.settings.unitPreference == UnitPreference.IMPERIAL,
            onClick = { onSelectUnitPreference(UnitPreference.IMPERIAL) },
            modifier = Modifier.weight(1f).testTag("units_imperial_chip"),
          )
        }
      }

        Text(
          text = stringResource(R.string.settings_landscape_panel_side),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.side_left),
            selected = effectiveLandscapeSide == LandscapePanelSide.LEFT,
            onClick = { onSelectLandscapePanelSide(LandscapePanelSide.LEFT) },
            modifier = Modifier.weight(1f).testTag("layout_side_left"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.side_right),
            selected = effectiveLandscapeSide == LandscapePanelSide.RIGHT,
            onClick = { onSelectLandscapePanelSide(LandscapePanelSide.RIGHT) },
            modifier = Modifier.weight(1f).testTag("layout_side_right"),
          )
        }

        Text(
          text = stringResource(R.string.settings_ladder_text_size),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.text_size_normal),
            selected = uiState.settings.ladderTextSize == LadderTextSize.NORMAL,
            onClick = { onSelectLadderTextSize(LadderTextSize.NORMAL) },
            modifier = Modifier.weight(1f).testTag("ladder_text_normal"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.text_size_large),
            selected = uiState.settings.ladderTextSize == LadderTextSize.LARGE,
            onClick = { onSelectLadderTextSize(LadderTextSize.LARGE) },
            modifier = Modifier.weight(1f).testTag("ladder_text_large"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.text_size_extra_large),
            selected = uiState.settings.ladderTextSize == LadderTextSize.EXTRA_LARGE,
            onClick = { onSelectLadderTextSize(LadderTextSize.EXTRA_LARGE) },
            modifier = Modifier.weight(1f).testTag("ladder_text_xl"),
          )
        }

        Text(
          text = stringResource(R.string.settings_name_order),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.name_order_auto),
            selected = uiState.settings.nameOrder == NameOrder.AUTO,
            onClick = { onSelectNameOrder(NameOrder.AUTO) },
            modifier = Modifier.weight(1f).testTag("name_order_auto"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.name_order_ar_first),
            selected = uiState.settings.nameOrder == NameOrder.ARABIC_FIRST,
            onClick = { onSelectNameOrder(NameOrder.ARABIC_FIRST) },
            modifier = Modifier.weight(1f).testTag("name_order_ar"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.name_order_en_first),
            selected = uiState.settings.nameOrder == NameOrder.ENGLISH_FIRST,
            onClick = { onSelectNameOrder(NameOrder.ENGLISH_FIRST) },
            modifier = Modifier.weight(1f).testTag("name_order_en"),
          )
        }

        SettingsSwitchRow(
          title = stringResource(R.string.settings_keep_screen_on),
          subtitle = stringResource(R.string.settings_keep_screen_on_sub),
          checked = uiState.settings.keepScreenOn,
          onCheckedChange = onToggleKeepScreenOn,
          switchTestTag = "keep_screen_on_switch",
        )

        // Optional Arabic TTS (Default OFF)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.settings_tts_title),
              fontSize = HudType.body.fontSize,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = stringResource(R.string.settings_tts_subtitle),
              fontSize = HudType.footnote.fontSize,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          val ttsInteraction = rememberPressHapticInteractionSource()
          Switch(
            checked = uiState.settings.arabicTtsEnabled,
            onCheckedChange = {
              TouchTelemetry.recordControlHandled("tts_switch")
              onToggleArabicTts(it)
            },
            interactionSource = ttsInteraction,
            modifier = Modifier.testTag("tts_switch"),
          )
        }
      }

      SettingsSection(
        title = stringResource(R.string.settings_section_ladder),
        tag = "settings_section_ladder",
      ) {
        Text(
          text = stringResource(R.string.ladder_order_label),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.ladder_nearest_bottom),
            selected = uiState.settings.ladderOrder == LadderOrder.NEAREST_AT_BOTTOM,
            onClick = { onSelectLadderOrder(LadderOrder.NEAREST_AT_BOTTOM) },
            modifier = Modifier.weight(1f).testTag("ladder_order_bottom"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.ladder_nearest_top),
            selected = uiState.settings.ladderOrder == LadderOrder.NEAREST_AT_TOP,
            onClick = { onSelectLadderOrder(LadderOrder.NEAREST_AT_TOP) },
            modifier = Modifier.weight(1f).testTag("ladder_order_top"),
          )
        }

        Text(
          text = stringResource(R.string.settings_show_schematic),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val cfg = LocalConfiguration.current
          val schematicOn = uiState.settings.showSchematic(isLandscape = cfg.screenWidthDp > cfg.screenHeightDp)
          ThemeOptionChip(
            label = stringResource(R.string.toggle_on),
            selected = schematicOn,
            onClick = { onSetShowSchematic(true) },
            modifier = Modifier.weight(1f).testTag("show_schematic_on"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.toggle_off),
            selected = !schematicOn,
            onClick = { onSetShowSchematic(false) },
            modifier = Modifier.weight(1f).testTag("show_schematic_off"),
          )
        }

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSwitchRow(
          title = stringResource(R.string.settings_show_minor_junctions),
          subtitle = stringResource(R.string.settings_show_minor_junctions_sub),
          checked = uiState.settings.showMinorJunctions,
          onCheckedChange = onToggleShowMinorJunctions,
          switchTestTag = "show_minor_junctions_switch",
        )

        SettingsSwitchRow(
          title = stringResource(R.string.settings_show_passed),
          subtitle = stringResource(R.string.settings_show_passed_sub),
          checked = uiState.settings.showPassedStreets,
          onCheckedChange = onToggleShowPassedStreets,
          switchTestTag = "show_passed_streets_switch",
        )

        SettingsSwitchRow(
          title = stringResource(R.string.settings_landmarks_ahead),
          subtitle = stringResource(R.string.settings_landmarks_ahead_sub),
          checked = uiState.settings.landmarksAheadEnabled,
          onCheckedChange = onToggleLandmarksAhead,
          switchTestTag = "landmarks_ahead_switch",
        )
      }
      }

      SettingsSection(
        title = stringResource(R.string.settings_section_data),
        tag = "settings_section_data",
      ) {
        SettingsSwitchRow(
          title = stringResource(R.string.settings_background_tracking),
          subtitle = stringResource(R.string.settings_background_tracking_sub),
          checked = uiState.settings.backgroundTrackingWhileDriving,
          onCheckedChange = onToggleBackgroundTracking,
          switchTestTag = "background_tracking_switch",
        )

        // Offline areas: roads + map around the current position (pinned tiles survive Clear cache).
        val offlineCtx = LocalContext.current
        val offlineMgr = remember { com.example.data.offline.OfflineRegionManager.getInstance(offlineCtx) }
        val offlineState by offlineMgr.state.collectAsState()
        val offlineTileUrlInfo by offlineMgr.tileSource.tileUrlInfo.collectAsState()
        OfflineRegionsSection(
          center = uiState.location?.point,
          state = offlineState,
          onDownload = { radiusKm, name ->
            uiState.location?.point?.let { offlineMgr.downloadAround(it, radiusKm, name) }
          },
          onCancel = { offlineMgr.cancel() },
          onResume = { offlineMgr.resume(it) },
          onDelete = { offlineMgr.delete(it) },
          currentTileTemplate = offlineTileUrlInfo.template,
        )

        MapServiceSection(
          selected = uiState.settings.mapService,
          apiKey = uiState.settings.protomapsApiKey,
          fileName = uiState.settings.protomapsFileName,
          actions = mapServiceActions,
        )

        // Trip history (opt-in, device only): recording switch + entry to its own screen.
        TripHistorySection(
          enabled = uiState.settings.tripHistoryEnabled,
          onToggle = onToggleTripHistory,
          onOpen = onOpenTripHistory,
        )

        TextButton(
          onClick = onClearLearnedUTurns,
          modifier = Modifier.heightIn(min = 48.dp).testTag("clear_learned_u_turns_button"),
        ) { Text(stringResource(R.string.learned_u_turns_clear)) }

        // No FileProvider in the app yet, so no export: the JSONL stays in filesDir (pull via adb).
        val junctionLabels = LocalJunctionLabels.current
        Text(
          stringResource(R.string.jl_saved_count, junctionLabels.count),
          modifier = Modifier.testTag("junction_labels_count"),
        )
        TextButton(
          onClick = junctionLabels.onClear,
          modifier = Modifier.heightIn(min = 48.dp).testTag("clear_junction_labels_button"),
        ) { Text(stringResource(R.string.jl_clear)) }

        TextButton(
          onClick = onShowIntro,
          modifier = Modifier.heightIn(min = 48.dp).testTag("show_intro_button"),
        ) { Text(stringResource(R.string.settings_show_intro)) }

        // Cache clear
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = formatCacheStatsText(uiState),
            fontSize = HudType.footnote.fontSize,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 8.dp).testTag("settings_cache_stats"),
          )
          val clearCacheInteraction = rememberPressHapticInteractionSource()
          OutlinedButton(
            onClick = {
              TouchTelemetry.recordControlHandled("clear_cache_button")
              onClearCache()
            },
            interactionSource = clearCacheInteraction,
            modifier = Modifier.heightIn(min = 48.dp).testTag("clear_cache_button"),
          ) {
            Row(
              modifier = Modifier.innerPressScale(clearCacheInteraction),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Default.DeleteSweep, contentDescription = null)
              Text(
                text = stringResource(R.string.settings_clear_cache),
                modifier = Modifier.padding(start = 6.dp),
              )
            }
          }
        }
      }

      SettingsSection(
        title = stringResource(R.string.settings_section_advanced),
        tag = "settings_section_advanced",
        initiallyExpanded = false,
      ) {
        SettingsSwitchRow(
          title = stringResource(R.string.settings_chase_camera_title),
          subtitle = stringResource(R.string.settings_chase_camera_sub),
          checked = uiState.settings.chaseCameraEnabled,
          onCheckedChange = onToggleChaseCamera,
          switchTestTag = "chase_camera_switch",
        )

        Text(
          text = stringResource(R.string.settings_camera_distance),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color =
            if (uiState.settings.chaseCameraEnabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ThemeOptionChip(
              label = stringResource(R.string.camera_dist_very_close),
              selected = uiState.settings.chaseCameraDistance == ChaseCameraDistance.VERY_CLOSE,
              enabled = uiState.settings.chaseCameraEnabled,
              onClick = { onSelectChaseCameraDistance(ChaseCameraDistance.VERY_CLOSE) },
              modifier = Modifier.weight(1f).testTag("chase_dist_very_close"),
            )
            ThemeOptionChip(
              label = stringResource(R.string.camera_dist_close),
              selected = uiState.settings.chaseCameraDistance == ChaseCameraDistance.CLOSE,
              enabled = uiState.settings.chaseCameraEnabled,
              onClick = { onSelectChaseCameraDistance(ChaseCameraDistance.CLOSE) },
              modifier = Modifier.weight(1f).testTag("chase_dist_close"),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ThemeOptionChip(
              label = stringResource(R.string.camera_dist_normal),
              selected = uiState.settings.chaseCameraDistance == ChaseCameraDistance.NORMAL,
              enabled = uiState.settings.chaseCameraEnabled,
              onClick = { onSelectChaseCameraDistance(ChaseCameraDistance.NORMAL) },
              modifier = Modifier.weight(1f).testTag("chase_dist_normal"),
            )
            ThemeOptionChip(
              label = stringResource(R.string.camera_dist_far),
              selected = uiState.settings.chaseCameraDistance == ChaseCameraDistance.FAR,
              enabled = uiState.settings.chaseCameraEnabled,
              onClick = { onSelectChaseCameraDistance(ChaseCameraDistance.FAR) },
              modifier = Modifier.weight(1f).testTag("chase_dist_far"),
            )
          }
        }

        val tuneInteraction = rememberPressHapticInteractionSource()
        OutlinedButton(
          onClick = {
            TouchTelemetry.recordControlHandled("tune_camera_button")
            onOpenTuneCamera()
          },
          enabled = uiState.settings.chaseCameraEnabled,
          interactionSource = tuneInteraction,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tune_camera_button"),
        ) {
          Row(
            modifier = Modifier.innerPressScale(tuneInteraction),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(text = stringResource(R.string.action_tune_camera))
          }
        }

        Text(
          text = stringResource(R.string.settings_quality_label),
          fontSize = HudType.badge.fontSize,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ThemeOptionChip(
            label = stringResource(R.string.quality_auto),
            selected = uiState.settings.qualitySetting == QualitySetting.AUTO,
            onClick = { onSelectQualitySetting(QualitySetting.AUTO) },
            modifier = Modifier.weight(1f).testTag("quality_auto_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.quality_high),
            selected = uiState.settings.qualitySetting == QualitySetting.HIGH,
            onClick = { onSelectQualitySetting(QualitySetting.HIGH) },
            modifier = Modifier.weight(1f).testTag("quality_high_chip"),
          )
          ThemeOptionChip(
            label = stringResource(R.string.quality_low),
            selected = uiState.settings.qualitySetting == QualitySetting.LOW,
            onClick = { onSelectQualitySetting(QualitySetting.LOW) },
            modifier = Modifier.weight(1f).testTag("quality_low_chip"),
          )
        }

        SettingsSwitchRow(
          title = stringResource(R.string.settings_performance_mode),
          subtitle = stringResource(R.string.settings_performance_mode_sub),
          checked = uiState.settings.performanceModeEnabled,
          onCheckedChange = onTogglePerformanceMode,
          switchTestTag = "performance_mode_switch",
        )
        if (com.example.util.DeviceClass.isLowEnd(LocalContext.current)) {
          Text(
            text = stringResource(R.string.settings_low_memory_detected),
            fontSize = HudType.footnote.fontSize,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }


      // Debug-only Developer section (not compiled into release UI)
      if (DevMode.isOn) {

          Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.testTag("settings_developer_section"),
          ) {
            Text(
              text = stringResource(R.string.settings_developer_title),
              fontSize = HudType.callout.fontSize,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
            )

            SettingsSwitchRow(
              title = stringResource(R.string.settings_show_inspector),
              subtitle = stringResource(R.string.settings_inspector_subtitle),
              checked = uiState.isInspectorOpen,
              onCheckedChange = onToggleShowInspector,
              switchTestTag = "show_inspector_switch",
            )

            SettingsSwitchRow(
              title = stringResource(R.string.settings_mock_mode),
              subtitle = null,
              checked = uiState.isMockModeActive,
              onCheckedChange = onToggleMockMode,
              switchTestTag = "mock_mode_switch",
            )

            SettingsSwitchRow(
              title = stringResource(R.string.settings_offline_mode),
              subtitle = null,
              checked = uiState.debugOffline,
              onCheckedChange = onOfflineOverrideChange,
              switchTestTag = "settings_offline_switch",
            )

            SettingsSwitchRow(
              title = stringResource(R.string.inspector_show_graph_edges),
              subtitle = null,
              checked = uiState.settings.showGraphEdges,
              onCheckedChange = onToggleShowGraphEdges,
              switchTestTag = "inspector_show_graph_edges",
            )

            SettingsSwitchRow(
              title = stringResource(R.string.settings_show_data_source_chips),
              subtitle = null,
              checked = uiState.settings.showDataSourceChips,
              onCheckedChange = onToggleShowDataSourceChips,
              switchTestTag = "show_data_source_chips_switch",
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                text = stringResource(R.string.settings_dev_orientation),
                fontSize = HudType.badge.fontSize,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                ThemeOptionChip(
                  label = stringResource(R.string.orientation_auto),
                  selected = uiState.settings.developerOrientation == DeveloperOrientation.AUTO,
                  onClick = { onSelectDeveloperOrientation(DeveloperOrientation.AUTO) },
                  modifier = Modifier.weight(1f).testTag("dev_orientation_auto"),
                )
                ThemeOptionChip(
                  label = stringResource(R.string.orientation_landscape),
                  selected = uiState.settings.developerOrientation == DeveloperOrientation.LANDSCAPE,
                  onClick = { onSelectDeveloperOrientation(DeveloperOrientation.LANDSCAPE) },
                  modifier = Modifier.weight(1f).testTag("dev_orientation_landscape"),
                )
                ThemeOptionChip(
                  label = stringResource(R.string.orientation_portrait),
                  selected = uiState.settings.developerOrientation == DeveloperOrientation.PORTRAIT,
                  onClick = { onSelectDeveloperOrientation(DeveloperOrientation.PORTRAIT) },
                  modifier = Modifier.weight(1f).testTag("dev_orientation_portrait"),
                )
              }
            }

            val resetInteraction = rememberPressHapticInteractionSource()
            OutlinedButton(
              onClick = {
                TouchTelemetry.recordControlHandled("reset_overrides_button")
                onResetDebugOverrides()
              },
              enabled = uiState.hasAnyDebugOverride,
              interactionSource = resetInteraction,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reset_overrides_button"),
            ) {
              Text(
                text = stringResource(R.string.settings_reset_overrides),
                modifier = Modifier.innerPressScale(resetInteraction),
              )
            }
          }
      }

        // Last crash / ANR, visible in release builds too so a field drive can be diagnosed from a screenshot.
        uiState.lastExitSummary
          ?.lines()
          // Normal exits (user swiped away, update) are not problems: keep crashes, ANRs and caught errors.
          ?.filter { it.startsWith("Crash:") || it.startsWith("Caught error:") || "| ANR" in it || "| CRASH" in it }
          ?.joinToString("\n")
          ?.takeIf { DevMode.isOn && it.isNotBlank() }
          ?.let { exitSummary ->
          androidx.compose.foundation.text.selection.SelectionContainer {
            Text(
              text = stringResource(R.string.inspector_last_exit) + "\n" + exitSummary,
              fontSize = HudType.footnote.fontSize,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.fillMaxWidth().testTag("settings_last_exit"),
            )
          }
        }
      }

      // Build identity: which code is actually running (version + git commit).
      // Tapping it 7 times opens the developer-options password (release / Play tester builds).
      DeveloperUnlockBuildInfo(
        text = stringResource(R.string.settings_build_info, com.example.BuildConfig.VERSION_NAME, com.example.BuildConfig.VERSION_CODE, com.example.BuildConfig.GIT_SHA),
      )

      Spacer(modifier = Modifier.height(16.dp))
    }
  }
}

/** Collapsible settings group: 48dp header row toggles the content. */
@Composable
private fun SettingsSection(
  title: String,
  tag: String,
  initiallyExpanded: Boolean = true,
  content: @Composable ColumnScope.() -> Unit,
) {
  var expanded by rememberSaveable(tag) { mutableStateOf(initiallyExpanded) }
  Column(modifier = Modifier.fillMaxWidth().testTag(tag)) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .clickable(role = Role.Button) { expanded = !expanded }
          .testTag(tag + "_header"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = title,
        fontSize = HudType.callout.fontSize,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Icon(
        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (expanded) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
      )
    }
    HorizontalDivider(color = LocalRoadColors.current.divider)
  }
}

@Composable
internal fun SettingsSwitchRow(
  title: String,
  subtitle: String?,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  switchTestTag: String,
) {
  val switchInteraction = rememberPressHapticInteractionSource()
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        fontSize = HudType.callout.fontSize,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          fontSize = HudType.footnote.fontSize,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Switch(
      checked = checked,
      onCheckedChange = {
        TouchTelemetry.recordControlHandled(switchTestTag)
        onCheckedChange(it)
      },
      interactionSource = switchInteraction,
      modifier = Modifier.testTag(switchTestTag),
    )
  }
}

@Composable
internal fun CompactDebugSwitchRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  switchTestTag: String,
) {
  val switchInteraction = rememberPressHapticInteractionSource()
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      fontSize = HudType.footnote.fontSize,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Switch(
      checked = checked,
      onCheckedChange = {
        TouchTelemetry.recordControlHandled(switchTestTag)
        onCheckedChange(it)
      },
      interactionSource = switchInteraction,
      modifier = Modifier.testTag(switchTestTag),
    )
  }
}

@Composable
internal fun ThemeOptionChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val interactionSource = rememberPressHapticInteractionSource()
  val pressed by interactionSource.collectIsPressedAsState()
  val bg =
    when {
      !enabled && selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
      !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
      selected && pressed -> MaterialTheme.colorScheme.primary.copy(alpha = HudAlpha.opaque)
      selected -> MaterialTheme.colorScheme.primary
      pressed -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
      else -> MaterialTheme.colorScheme.surfaceVariant
    }
  val fg =
    when {
      !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
      selected -> MaterialTheme.colorScheme.onPrimary
      else -> MaterialTheme.colorScheme.onSurface
    }
  Button(
    onClick = {
      TouchTelemetry.recordControlHandled("theme_or_layout_chip_$label")
      onClick()
    },
    enabled = enabled,
    interactionSource = interactionSource,
    shape = CircleShape,
    colors =
      ButtonDefaults.buttonColors(
        containerColor = bg,
        contentColor = fg,
        disabledContainerColor = bg,
        disabledContentColor = fg,
      ),
    elevation = null,
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    modifier = modifier.heightIn(min = 48.dp),
  ) {
    Text(
      text = label,
      color = fg,
      fontWeight = FontWeight.SemiBold,
      fontSize = HudType.badge.fontSize,
      textAlign = androidx.compose.ui.text.style.TextAlign.Center,
      modifier = Modifier.innerPressScale(interactionSource),
    )
  }
}

/** Fix Pass 4 / I: Details lines for ladder, merges, map labels, horizon and missing-street diagnostics. */
internal fun fixPass4HealthLines(uiState: com.example.ui.RoadHudUiState): List<String> {
  val ladder =
    RoadLadderBuilder.buildLadder(
      features = uiState.features,
      timelineEntries = uiState.timelineEntries,
      selectedFeatureIndex = uiState.selectedFeatureIndex,
      ladderOrder = com.example.data.model.LadderOrder.NEAREST_AT_TOP,
      horizonStoppedAtUnloadedBorder = uiState.horizonStoppedAtUnloadedBorder,
    )
  val required = minOf(uiState.lookaheadMeters, com.example.config.AppConfig.AHEAD_PREFETCH_MAX_M)
  val ah = uiState.analysisHealth
  return listOf(
    RoadLadderBuilder.healthLine(ladder),
    ah.mergedLine(),
    com.example.domain.StreetLabelTelemetry.line(),
    "Horizon: loaded=${uiState.loadedCorridorMeters.toInt()}/required=${required.toInt()}${if (uiState.isLoadingAhead) " (loading ahead)" else ""}",
    "Unnamed streets kept: ${ah.unnamedKept}",
    ah.excludedLine(),
  )
}

@Composable
private fun DeveloperUnlockBuildInfo(text: String) {
  val context = LocalContext.current
  var taps by remember { mutableIntStateOf(0) }
  var lastTapMs by remember { mutableStateOf(0L) }
  var showPasswordDialog by remember { mutableStateOf(false) }
  val onMsg = stringResource(R.string.dev_mode_on)
  val offMsg = stringResource(R.string.dev_mode_off)
  Text(
    text = text,
    fontSize = HudType.footnote.fontSize,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable {
          val now = System.currentTimeMillis()
          taps = if (now - lastTapMs > 1_500L) 1 else taps + 1
          lastTapMs = now
          if (taps >= DevMode.TAPS_TO_UNLOCK) {
            taps = 0
            when {
              com.example.BuildConfig.DEBUG -> Unit
              DevMode.unlocked -> {
                DevMode.lock(context)
                android.widget.Toast.makeText(context, offMsg, android.widget.Toast.LENGTH_SHORT).show()
              }
              else -> showPasswordDialog = true
            }
          }
        }
        .testTag("settings_build_info"),
  )
  if (showPasswordDialog) {
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
      onDismissRequest = { showPasswordDialog = false },
      title = { Text(stringResource(R.string.dev_mode_password_title), fontSize = HudType.secondaryName.fontSize) },
      text = {
        OutlinedTextField(
          value = password,
          onValueChange = {
            password = it
            wrong = false
          },
          singleLine = true,
          isError = wrong,
          label = { Text(stringResource(R.string.dev_mode_password_label), fontSize = HudType.footnote.fontSize) },
          supportingText =
            if (wrong) {
              { Text(stringResource(R.string.dev_mode_password_wrong), fontSize = HudType.footnote.fontSize) }
            } else {
              null
            },
          visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
          keyboardOptions =
            androidx.compose.foundation.text.KeyboardOptions(
              keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
            ),
          modifier = Modifier.testTag("dev_mode_password"),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (DevMode.tryUnlock(context, password)) {
              showPasswordDialog = false
              android.widget.Toast.makeText(context, onMsg, android.widget.Toast.LENGTH_SHORT).show()
            } else {
              wrong = true
            }
          },
          modifier = Modifier.testTag("dev_mode_unlock"),
        ) {
          Text(stringResource(R.string.dev_mode_unlock))
        }
      },
      dismissButton = {
        TextButton(onClick = { showPasswordDialog = false }) { Text(stringResource(R.string.dev_mode_cancel)) }
      },
    )
  }
}
