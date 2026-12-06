package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.MapService
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.components.ListRow
import com.example.ui.ds.components.ListSection
import com.example.ui.ds.components.hudColors
import com.example.ui.ds.components.hudTarget
import com.example.ui.ds.components.rememberHudHaptics

/** Callbacks for the Map service settings block. */
data class MapServiceActions(
  val onSelect: (MapService) -> Unit = {},
  val onApiKey: (String) -> Unit = {},
  val onImport: (android.net.Uri) -> Unit = {},
  val onRemoveFile: () -> Unit = {},
)

/** Map service choice (OpenFreeMap / Protomaps), Protomaps API key and .pmtiles import. The key is entry-only (masked, never defaulted). */
@Composable
internal fun MapServiceSection(
  selected: MapService,
  apiKey: String,
  fileName: String?,
  actions: MapServiceActions,
) {
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(actions.onImport) }
  var keyText by remember { mutableStateOf(apiKey) }
  val c = hudColors()
  val haptics = rememberHudHaptics()
  ListSection(
    modifier = Modifier.testTag("map_service_section"),
    header = stringResource(R.string.map_service_title),
    footer = stringResource(R.string.map_service_note),
  ) {
    for (service in MapService.values()) {
      val isSelected = selected == service
      Column(Modifier.fillMaxWidth()) {
        Row(
          Modifier
            .fillMaxWidth()
            .hudTarget()
            .selectable(selected = isSelected, role = Role.RadioButton) {
              if (!isSelected) haptics.selection()
              actions.onSelect(service)
            }
            .padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(HudSpace.md),
        ) {
          HudText(
            stringResource(
              if (service == MapService.OPENFREEMAP) R.string.map_service_openfreemap else R.string.map_service_protomaps,
            ),
            Modifier.weight(1f),
            role = HudTextRole.BODY,
          )
          if (isSelected) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(24.dp), tint = c.accent)
        }
        Box(Modifier.padding(start = HudSpace.lg).fillMaxWidth().height(HudSpace.xs / 4).background(c.separator))
      }
    }
    OutlinedTextField(
      value = keyText,
      onValueChange = {
        keyText = it
        actions.onApiKey(it)
      },
      label = { Text(stringResource(R.string.protomaps_api_key)) },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      modifier = Modifier.fillMaxWidth().padding(HudSpace.lg).testTag("protomaps_api_key"),
    )
    if (fileName != null) {
      HudText(
        stringResource(R.string.protomaps_file_current, fileName),
        Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
        role = HudTextRole.FOOTNOTE,
        color = c.onSurfaceSecondary,
        maxLines = 3,
      )
    }
    ListRow(
      title = stringResource(R.string.protomaps_import_file),
      onClick = { picker.launch(arrayOf("*/*")) },
      modifier = Modifier.testTag("protomaps_import"),
      divider = fileName != null,
    )
    if (fileName != null) {
      ListRow(
        title = stringResource(R.string.protomaps_remove_file),
        onClick = actions.onRemoveFile,
        modifier = Modifier.testTag("protomaps_remove"),
        divider = false,
      )
    }
  }
}
