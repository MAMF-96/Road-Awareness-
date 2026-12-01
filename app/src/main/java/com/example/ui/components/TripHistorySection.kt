package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

/**
 * Trip history row inside Settings: the recording switch plus the entry to the Trip history
 * screen. Kept apart from the HUD and the ladder on purpose: the driving UI shows no trip list.
 */
@Composable
internal fun TripHistorySection(
  enabled: Boolean,
  onToggle: (Boolean) -> Unit,
  onOpen: () -> Unit,
) {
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
    TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp).testTag("trip_history_open")) {
      Text(stringResource(R.string.trip_history_open), fontSize = 16.sp)
    }
  }
}
