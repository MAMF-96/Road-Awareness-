package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.TripHistoryEntry
import java.text.DateFormat
import java.util.Date

/**
 * Opt-in trip history inside Settings. Kept apart from the HUD and the ladder on purpose:
 * the driving UI shows no passed-streets list.
 */
@Composable
internal fun TripHistorySection(
  enabled: Boolean,
  entries: List<TripHistoryEntry>,
  onToggle: (Boolean) -> Unit,
  onClear: () -> Unit,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  Column(modifier = Modifier.fillMaxWidth().testTag("trip_history_section"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stringResource(R.string.trip_history_title),
          fontSize = 16.sp,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(R.string.trip_history_sub),
          fontSize = 13.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(checked = enabled, onCheckedChange = onToggle, modifier = Modifier.testTag("trip_history_switch"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp).testTag("trip_history_toggle_list")) {
        Text(stringResource(if (expanded) R.string.trip_history_hide else R.string.trip_history_show))
      }
      if (entries.isNotEmpty()) {
        OutlinedButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp).testTag("trip_history_clear")) {
          Text(stringResource(R.string.trip_history_clear))
        }
      }
    }
    if (expanded) {
      if (entries.isEmpty()) {
        Text(
          text = stringResource(R.string.trip_history_empty),
          fontSize = 14.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        // Plain Column (inside the scrolling Settings sheet); capped to keep the sheet light.
        entries.take(50).forEach { e ->
          Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = fmt.format(Date(e.startedAtMs)),
              fontSize = 13.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = listOfNotNull(e.nameEn, e.nameAr).joinToString(" · "),
              fontSize = 15.sp,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}
