package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.ds.components.ListRow
import com.example.ui.ds.components.ListSection

/**
 * Trip history rows inside Settings: the recording switch plus the entry to the Trip history
 * screen. Kept apart from the HUD and the ladder on purpose: the driving UI shows no trip list.
 */
@Composable
internal fun TripHistorySection(
  enabled: Boolean,
  onToggle: (Boolean) -> Unit,
  onOpen: () -> Unit,
) {
  ListSection(modifier = Modifier.testTag("trip_history_section")) {
    ListRow(
      title = stringResource(R.string.trip_history_title),
      subtitle = stringResource(R.string.trip_history_sub),
      switchChecked = enabled,
      onSwitchChange = onToggle,
      modifier = Modifier.testTag("trip_history_switch"),
    )
    ListRow(
      title = stringResource(R.string.trip_history_open),
      chevron = true,
      onClick = onOpen,
      modifier = Modifier.testTag("trip_history_open"),
      divider = false,
    )
  }
}
