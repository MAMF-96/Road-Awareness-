package com.example.ui.components

import com.example.ui.ds.HudType
import com.example.util.DevMode
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudButton
import com.example.ui.ds.components.HudButtonStyle
import com.example.ui.ds.components.HudMaterialKind
import com.example.ui.ds.components.HudMenuItem
import com.example.ui.ds.components.HudSurface
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.components.ContextMenu
import com.example.ui.ds.components.LargeTitle
import com.example.ui.ds.components.ListRow
import com.example.ui.ds.components.ListSection
import com.example.ui.ds.components.Segmented
import com.example.ui.ds.components.hudColors
import com.example.ui.ds.components.hudTarget
import com.example.BuildConfig
import com.example.R
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DeveloperOrientation
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandscapePanelSide
import com.example.data.model.NameOrder
import com.example.data.model.PanelStyle
import com.example.data.model.QualitySetting
import com.example.data.model.ThemePreference
import com.example.data.model.UnitPreference
import com.example.ui.RoadHudUiState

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
  val layoutDir = LocalLayoutDirection.current
  val effectiveLandscapeSide =
    uiState.settings.landscapePanelSide
      ?: if (layoutDir == LayoutDirection.Rtl) LandscapePanelSide.RIGHT else LandscapePanelSide.LEFT
  val s = uiState.settings
  val c = hudColors()
  val pad = Modifier.padding(horizontal = HudSpace.lg)

  // Stays on ModalBottomSheet (not HudSheet): it handles the keyboard for the API-key / area-name fields.
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = c.surface,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(HudSpace.md),
    ) {
      LargeTitle(stringResource(R.string.settings_title))

      SettingsSection(stringResource(R.string.settings_section_map), "settings_section_map", pad) {
        ListSection {
          EnumOptionRow(
            title = stringResource(R.string.settings_theme),
            values = listOf(ThemePreference.AUTO, ThemePreference.LIGHT, ThemePreference.DARK),
            labels = listOf(stringResource(R.string.theme_auto), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)),
            tags = listOf("theme_auto_chip", "theme_light_chip", "theme_dark_chip"),
            selected = s.themePreference,
            onSelect = onSelectTheme,
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_street_display),
            values =
              listOf(
                com.example.data.model.StreetDisplayMode.MAP_LABELS,
                com.example.data.model.StreetDisplayMode.LADDER,
                com.example.data.model.StreetDisplayMode.BOTH,
              ),
            labels =
              listOf(
                stringResource(R.string.street_display_map_labels),
                stringResource(R.string.street_display_ladder),
                stringResource(R.string.street_display_both),
              ),
            tags = listOf("street_display_map", "street_display_ladder", "street_display_both"),
            selected = s.streetDisplayMode,
            onSelect = onSelectStreetDisplay,
            divider = false,
          )
        }
      }

      SettingsSection(stringResource(R.string.settings_section_display), "settings_section_display", pad) {
        ListSection {
          EnumOptionRow(
            title = stringResource(R.string.settings_units),
            values = listOf(UnitPreference.AUTO, UnitPreference.METRIC, UnitPreference.IMPERIAL),
            labels = listOf(stringResource(R.string.units_auto), stringResource(R.string.units_metric), stringResource(R.string.units_imperial)),
            tags = listOf("units_auto_chip", "units_metric_chip", "units_imperial_chip"),
            selected = s.unitPreference,
            onSelect = onSelectUnitPreference,
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_landscape_panel_side),
            values = listOf(LandscapePanelSide.LEFT, LandscapePanelSide.RIGHT),
            labels = listOf(stringResource(R.string.side_left), stringResource(R.string.side_right)),
            tags = listOf("layout_side_left", "layout_side_right"),
            selected = effectiveLandscapeSide,
            onSelect = onSelectLandscapePanelSide,
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_ladder_text_size),
            values = listOf(LadderTextSize.NORMAL, LadderTextSize.LARGE, LadderTextSize.EXTRA_LARGE),
            labels =
              listOf(
                stringResource(R.string.text_size_normal),
                stringResource(R.string.text_size_large),
                stringResource(R.string.text_size_extra_large),
              ),
            tags = listOf("ladder_text_normal", "ladder_text_large", "ladder_text_xl"),
            selected = s.ladderTextSize,
            onSelect = onSelectLadderTextSize,
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_name_order),
            values = listOf(NameOrder.AUTO, NameOrder.ARABIC_FIRST, NameOrder.ENGLISH_FIRST),
            labels =
              listOf(
                stringResource(R.string.name_order_auto),
                stringResource(R.string.name_order_ar_first),
                stringResource(R.string.name_order_en_first),
              ),
            tags = listOf("name_order_auto", "name_order_ar", "name_order_en"),
            selected = s.nameOrder,
            onSelect = onSelectNameOrder,
          )
          SwitchRow(
            title = stringResource(R.string.settings_keep_screen_on),
            subtitle = stringResource(R.string.settings_keep_screen_on_sub),
            checked = s.keepScreenOn,
            onCheckedChange = onToggleKeepScreenOn,
            tag = "keep_screen_on_switch",
          )
          // Optional Arabic TTS (default OFF)
          SwitchRow(
            title = stringResource(R.string.settings_tts_title),
            subtitle = stringResource(R.string.settings_tts_subtitle),
            checked = s.arabicTtsEnabled,
            onCheckedChange = onToggleArabicTts,
            tag = "tts_switch",
            divider = false,
          )
        }
      }

      SettingsSection(stringResource(R.string.settings_section_ladder), "settings_section_ladder", pad) {
        val cfg = LocalConfiguration.current
        val schematicOn = s.showSchematic(isLandscape = cfg.screenWidthDp > cfg.screenHeightDp)
        ListSection {
          EnumOptionRow(
            title = stringResource(R.string.ladder_order_label),
            values = listOf(LadderOrder.NEAREST_AT_BOTTOM, LadderOrder.NEAREST_AT_TOP),
            labels = listOf(stringResource(R.string.ladder_nearest_bottom), stringResource(R.string.ladder_nearest_top)),
            tags = listOf("ladder_order_bottom", "ladder_order_top"),
            selected = s.ladderOrder,
            onSelect = onSelectLadderOrder,
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_show_schematic),
            values = listOf(true, false),
            labels = listOf(stringResource(R.string.toggle_on), stringResource(R.string.toggle_off)),
            tags = listOf("show_schematic_on", "show_schematic_off"),
            selected = schematicOn,
            onSelect = onSetShowSchematic,
          )
          SwitchRow(
            title = stringResource(R.string.settings_show_minor_junctions),
            subtitle = stringResource(R.string.settings_show_minor_junctions_sub),
            checked = s.showMinorJunctions,
            onCheckedChange = onToggleShowMinorJunctions,
            tag = "show_minor_junctions_switch",
          )
          SwitchRow(
            title = stringResource(R.string.settings_show_passed),
            subtitle = stringResource(R.string.settings_show_passed_sub),
            checked = s.showPassedStreets,
            onCheckedChange = onToggleShowPassedStreets,
            tag = "show_passed_streets_switch",
          )
          SwitchRow(
            title = stringResource(R.string.settings_landmarks_ahead),
            subtitle = stringResource(R.string.settings_landmarks_ahead_sub),
            checked = s.landmarksAheadEnabled,
            onCheckedChange = onToggleLandmarksAhead,
            tag = "landmarks_ahead_switch",
            divider = false,
          )
        }
      }

      SettingsSection(stringResource(R.string.settings_section_data), "settings_section_data", pad) {
        val junctionLabels = LocalJunctionLabels.current
        ListSection {
          SwitchRow(
            title = stringResource(R.string.settings_background_tracking),
            subtitle = stringResource(R.string.settings_background_tracking_sub),
            checked = s.backgroundTrackingWhileDriving,
            onCheckedChange = onToggleBackgroundTracking,
            tag = "background_tracking_switch",
          )
          ListRow(
            title = stringResource(R.string.learned_u_turns_clear),
            onClick = onClearLearnedUTurns,
            modifier = Modifier.testTag("clear_learned_u_turns_button"),
          )
          // No FileProvider in the app yet, so no export: the JSONL stays in filesDir (pull via adb).
          ListRow(
            title = stringResource(R.string.jl_saved_count, junctionLabels.count),
            modifier = Modifier.testTag("junction_labels_count"),
          )
          ListRow(
            title = stringResource(R.string.jl_clear),
            onClick = junctionLabels.onClear,
            modifier = Modifier.testTag("clear_junction_labels_button"),
          )
          ListRow(
            title = stringResource(R.string.settings_show_intro),
            onClick = onShowIntro,
            modifier = Modifier.testTag("show_intro_button"),
          )
          HudText(
            formatCacheStatsText(uiState),
            Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.sm).testTag("settings_cache_stats"),
            role = HudTextRole.FOOTNOTE,
            color = c.onSurfaceSecondary,
            maxLines = 3,
          )
          ListRow(
            title = stringResource(R.string.settings_clear_cache),
            onClick = {
              TouchTelemetry.recordControlHandled("clear_cache_button")
              onClearCache()
            },
            modifier = Modifier.testTag("clear_cache_button"),
            divider = false,
          )
        }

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
          selected = s.mapService,
          apiKey = s.protomapsApiKey,
          fileName = s.protomapsFileName,
          actions = mapServiceActions,
        )

        // Trip history (opt-in, device only): recording switch + entry to its own screen.
        TripHistorySection(
          enabled = s.tripHistoryEnabled,
          onToggle = onToggleTripHistory,
          onOpen = onOpenTripHistory,
        )
      }

      SettingsSection(
        stringResource(R.string.settings_section_advanced),
        "settings_section_advanced",
        pad,
        initiallyExpanded = false,
      ) {
        val chaseOn = s.chaseCameraEnabled
        val lowEnd = com.example.util.DeviceClass.isLowEnd(LocalContext.current)
        val distances =
          listOf(
            ChaseCameraDistance.VERY_CLOSE to stringResource(R.string.camera_dist_very_close),
            ChaseCameraDistance.CLOSE to stringResource(R.string.camera_dist_close),
            ChaseCameraDistance.NORMAL to stringResource(R.string.camera_dist_normal),
            ChaseCameraDistance.FAR to stringResource(R.string.camera_dist_far),
          )
        var distanceMenu by remember { mutableStateOf(false) }
        ListSection(footer = if (lowEnd) stringResource(R.string.settings_low_memory_detected) else null) {
          SwitchRow(
            title = stringResource(R.string.settings_chase_camera_title),
            subtitle = stringResource(R.string.settings_chase_camera_sub),
            checked = chaseOn,
            onCheckedChange = onToggleChaseCamera,
            tag = "chase_camera_switch",
          )
          Box {
            ListRow(
              title = stringResource(R.string.settings_camera_distance),
              value = distances.firstOrNull { it.first == s.chaseCameraDistance }?.second,
              chevron = true,
              enabled = chaseOn,
              onClick = { distanceMenu = true },
              modifier = Modifier.testTag("chase_dist_row"),
            )
            ContextMenu(
              expanded = distanceMenu,
              onDismiss = { distanceMenu = false },
              items =
                distances.map { (d, label) ->
                  HudMenuItem(label, onClick = { onSelectChaseCameraDistance(d) })
                },
            )
          }
          ListRow(
            title = stringResource(R.string.action_tune_camera),
            chevron = true,
            enabled = chaseOn,
            onClick = {
              TouchTelemetry.recordControlHandled("tune_camera_button")
              onOpenTuneCamera()
            },
            modifier = Modifier.testTag("tune_camera_button"),
          )
          EnumOptionRow(
            title = stringResource(R.string.settings_quality_label),
            values = listOf(QualitySetting.AUTO, QualitySetting.HIGH, QualitySetting.LOW),
            labels = listOf(stringResource(R.string.quality_auto), stringResource(R.string.quality_high), stringResource(R.string.quality_low)),
            tags = listOf("quality_auto_chip", "quality_high_chip", "quality_low_chip"),
            selected = s.qualitySetting,
            onSelect = onSelectQualitySetting,
          )
          SwitchRow(
            title = stringResource(R.string.settings_performance_mode),
            subtitle = stringResource(R.string.settings_performance_mode_sub),
            checked = s.performanceModeEnabled,
            onCheckedChange = onTogglePerformanceMode,
            tag = "performance_mode_switch",
            divider = false,
          )
        }

        // Debug-only Developer section (not compiled into release UI)
        if (DevMode.isOn) {
          ListSection(
            header = stringResource(R.string.settings_developer_title),
            modifier = Modifier.testTag("settings_developer_section"),
          ) {
            SwitchRow(
              title = stringResource(R.string.settings_show_inspector),
              subtitle = stringResource(R.string.settings_inspector_subtitle),
              checked = uiState.isInspectorOpen,
              onCheckedChange = onToggleShowInspector,
              tag = "show_inspector_switch",
            )
            SwitchRow(
              title = stringResource(R.string.settings_mock_mode),
              subtitle = null,
              checked = uiState.isMockModeActive,
              onCheckedChange = onToggleMockMode,
              tag = "mock_mode_switch",
            )
            SwitchRow(
              title = stringResource(R.string.settings_offline_mode),
              subtitle = null,
              checked = uiState.debugOffline,
              onCheckedChange = onOfflineOverrideChange,
              tag = "settings_offline_switch",
            )
            SwitchRow(
              title = stringResource(R.string.inspector_show_graph_edges),
              subtitle = null,
              checked = s.showGraphEdges,
              onCheckedChange = onToggleShowGraphEdges,
              tag = "inspector_show_graph_edges",
            )
            SwitchRow(
              title = stringResource(R.string.settings_show_data_source_chips),
              subtitle = null,
              checked = s.showDataSourceChips,
              onCheckedChange = onToggleShowDataSourceChips,
              tag = "show_data_source_chips_switch",
            )
            EnumOptionRow(
              title = stringResource(R.string.settings_dev_orientation),
              values = listOf(DeveloperOrientation.AUTO, DeveloperOrientation.LANDSCAPE, DeveloperOrientation.PORTRAIT),
              labels =
                listOf(
                  stringResource(R.string.orientation_auto),
                  stringResource(R.string.orientation_landscape),
                  stringResource(R.string.orientation_portrait),
                ),
              tags = listOf("dev_orientation_auto", "dev_orientation_landscape", "dev_orientation_portrait"),
              selected = s.developerOrientation,
              onSelect = onSelectDeveloperOrientation,
            )
            ListRow(
              title = stringResource(R.string.settings_reset_overrides),
              enabled = uiState.hasAnyDebugOverride,
              onClick = {
                TouchTelemetry.recordControlHandled("reset_overrides_button")
                onResetDebugOverrides()
              },
              modifier = Modifier.testTag("reset_overrides_button"),
              divider = false,
            )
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
            SelectionContainer {
              HudText(
                stringResource(R.string.inspector_last_exit) + "\n" + exitSummary,
                Modifier.fillMaxWidth().testTag("settings_last_exit"),
                role = HudTextRole.FOOTNOTE,
                color = c.onSurfaceSecondary,
                maxLines = 40,
              )
            }
          }
      }

      // Build identity: which code is actually running (version + git commit).
      // Tapping it 7 times opens the developer-options password (release / Play tester builds).
      DeveloperUnlockBuildInfo(
        text = stringResource(R.string.settings_build_info, com.example.BuildConfig.VERSION_NAME, com.example.BuildConfig.VERSION_CODE, com.example.BuildConfig.GIT_SHA),
        modifier = pad,
      )

      Spacer(modifier = Modifier.height(HudSpace.lg))
    }
  }
}

/** Collapsible settings group: touch-sized header row toggles the content (one or more [ListSection]s). */
@Composable
private fun SettingsSection(
  title: String,
  tag: String,
  modifier: Modifier = Modifier,
  initiallyExpanded: Boolean = true,
  content: @Composable ColumnScope.() -> Unit,
) {
  var expanded by rememberSaveable(tag) { mutableStateOf(initiallyExpanded) }
  val c = hudColors()
  Column(modifier = modifier.fillMaxWidth().testTag(tag)) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .hudTarget()
          .clickable(role = Role.Button) { expanded = !expanded }
          .testTag(tag + "_header"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      HudText(title, Modifier.weight(1f), role = HudTextRole.SUBHEADLINE, color = c.onSurfaceSecondary, weight = FontWeight.SemiBold)
      Icon(
        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = null,
        tint = c.onSurfaceSecondary,
      )
    }
    if (expanded) {
      Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HudSpace.md), content = content)
    }
  }
}

/** Switch row for a settings key; [tag] lands on the whole row, which is the toggle. */
@Composable
private fun SwitchRow(
  title: String,
  subtitle: String?,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
  divider: Boolean = true,
) {
  ListRow(
    title = title,
    subtitle = subtitle?.takeIf { it.isNotBlank() },
    switchChecked = checked,
    onSwitchChange = {
      TouchTelemetry.recordControlHandled(tag)
      onCheckedChange(it)
    },
    modifier = Modifier.testTag(tag),
    divider = divider,
  )
}

/** Title above a [Segmented] control, inside a list section. Segments carry [tags]. */
@Composable
private fun SegmentedRow(
  title: String,
  labels: List<String>,
  tags: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  divider: Boolean,
) {
  val c = hudColors()
  Column(Modifier.fillMaxWidth()) {
    Column(
      Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
      verticalArrangement = Arrangement.spacedBy(HudSpace.sm),
    ) {
      HudText(title, role = HudTextRole.BODY, color = c.onSurface)
      Segmented(labels, selectedIndex, onSelect, Modifier.fillMaxWidth(), optionTags = tags)
    }
    if (divider) Box(Modifier.padding(start = HudSpace.lg).fillMaxWidth().height(HudSpace.xs / 4).background(c.separator))
  }
}

@Composable
private fun <T> EnumOptionRow(
  title: String,
  values: List<T>,
  labels: List<String>,
  tags: List<String>,
  selected: T,
  onSelect: (T) -> Unit,
  divider: Boolean = true,
) {
  SegmentedRow(
    title = title,
    labels = labels,
    tags = tags,
    selectedIndex = values.indexOf(selected),
    onSelect = {
      TouchTelemetry.recordControlHandled(tags[it])
      onSelect(values[it])
    },
    divider = divider,
  )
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
private fun DeveloperUnlockBuildInfo(text: String, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val c = hudColors()
  var taps by remember { mutableIntStateOf(0) }
  var lastTapMs by remember { mutableStateOf(0L) }
  var showPasswordDialog by remember { mutableStateOf(false) }
  val onMsg = stringResource(R.string.dev_mode_on)
  val offMsg = stringResource(R.string.dev_mode_off)
  HudText(
    text,
    modifier
      .fillMaxWidth()
      .hudTarget()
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
    role = HudTextRole.FOOTNOTE,
    color = c.onSurfaceSecondary,
    maxLines = 3,
  )
  if (showPasswordDialog) {
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    // HudAlert has no text-field slot, so this is the same surface (HudSurface in a Dialog) with a field in it.
    Dialog(onDismissRequest = { showPasswordDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
      HudSurface(Modifier.widthIn(max = 480.dp).fillMaxWidth(0.9f), HudShape.lg, HudMaterialKind.SOLID) {
        Column(Modifier.padding(HudSpace.lg), verticalArrangement = Arrangement.spacedBy(HudSpace.md)) {
          HudText(
            stringResource(R.string.dev_mode_password_title),
            Modifier.fillMaxWidth(),
            role = HudTextRole.HEADLINE,
            maxLines = 3,
            textAlign = TextAlign.Center,
          )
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
            modifier = Modifier.fillMaxWidth().testTag("dev_mode_password"),
          )
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
            HudButton(
              stringResource(R.string.dev_mode_cancel),
              { showPasswordDialog = false },
              Modifier.weight(1f),
              style = HudButtonStyle.TINTED,
            )
            HudButton(
              stringResource(R.string.dev_mode_unlock),
              {
                if (DevMode.tryUnlock(context, password)) {
                  showPasswordDialog = false
                  android.widget.Toast.makeText(context, onMsg, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                  wrong = true
                }
              },
              Modifier.weight(1f).testTag("dev_mode_unlock"),
            )
          }
        }
      }
    }
  }
}
