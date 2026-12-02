package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.MapService

/** Callbacks for the Map service settings block. */
data class MapServiceActions(
  val onSelect: (MapService) -> Unit = {},
  val onApiKey: (String) -> Unit = {},
  val onImport: (android.net.Uri) -> Unit = {},
  val onRemoveFile: () -> Unit = {},
)

/** Map service choice (OpenFreeMap / Protomaps), Protomaps API key and .pmtiles import. */
@Composable
internal fun MapServiceSection(
  selected: MapService,
  apiKey: String,
  fileName: String?,
  actions: MapServiceActions,
) {
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(actions.onImport) }
  var keyText by remember { mutableStateOf(apiKey) }
  Column(modifier = Modifier.fillMaxWidth().testTag("map_service_section"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(
      text = stringResource(R.string.map_service_title),
      fontSize = 16.sp,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurface,
    )
    for (service in MapService.values()) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected == service, role = Role.RadioButton, onClick = { actions.onSelect(service) }),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        RadioButton(selected = selected == service, onClick = null)
        Text(
          text =
            stringResource(
              if (service == MapService.OPENFREEMAP) R.string.map_service_openfreemap else R.string.map_service_protomaps,
            ),
          fontSize = 16.sp,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(start = 8.dp),
        )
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
      modifier = Modifier.fillMaxWidth().testTag("protomaps_api_key"),
    )
    if (fileName != null) {
      Text(
        text = stringResource(R.string.protomaps_file_current, fileName),
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Row {
      TextButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.heightIn(min = 48.dp).testTag("protomaps_import")) {
        Text(stringResource(R.string.protomaps_import_file), fontSize = 16.sp)
      }
      if (fileName != null) {
        TextButton(onClick = actions.onRemoveFile, modifier = Modifier.heightIn(min = 48.dp).testTag("protomaps_remove")) {
          Text(stringResource(R.string.protomaps_remove_file), fontSize = 16.sp)
        }
      }
    }
    Text(
      text = stringResource(R.string.map_service_note),
      fontSize = 13.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
