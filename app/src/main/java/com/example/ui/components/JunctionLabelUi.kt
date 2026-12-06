package com.example.ui.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.RoadFeature

/** Wiring for junction labelling; set once at the screen root (like [LocalSideCounting]). */
class JunctionLabelActions(
  val count: Int = 0,
  val onLabel: (feature: RoadFeature, label: String) -> Unit = { _, _ -> },
  val onClear: () -> Unit = {},
)

val LocalJunctionLabels = compositionLocalOf { JunctionLabelActions() }

/** Label keys written to the store; "confirm" is replaced by the predicted type name. */
internal val JUNCTION_LABEL_CHOICES: List<Pair<String, Int>> =
  listOf(
    "U_TURN" to R.string.jl_u_turn,
    "FORK" to R.string.jl_fork,
    "JUNCTION" to R.string.jl_junction,
    "SLOW_EXIT" to R.string.jl_slow_exit,
    "ENTRY" to R.string.jl_entry,
    "SLOW_ENTRY" to R.string.jl_slow_entry,
    "RAMP" to R.string.jl_ramp,
    "NOT_REAL" to R.string.jl_not_real,
    "CONFIRM" to R.string.jl_confirm,
  )

/** "Fix" button (48dp) + compact dropdown chooser for the selected feature. */
@Composable
internal fun JunctionLabelFixRow(feature: RoadFeature, modifier: Modifier = Modifier.fillMaxWidth()) {
  val actions = LocalJunctionLabels.current
  var open by remember(feature.index, feature.anchor) { mutableStateOf(false) }
  Row(modifier = modifier, horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
    Box {
      TextButton(
        onClick = { open = true },
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("junction_label_fix_button"),
      ) { Text(stringResource(R.string.jl_fix)) }
      JunctionLabelMenu(open, feature, onDismiss = { open = false })
    }
  }
}

/** Label chooser shared by the Fix button and the map-callout tap. [onSaved] runs after a choice is stored. */
@Composable
internal fun JunctionLabelMenu(expanded: Boolean, feature: RoadFeature, onDismiss: () -> Unit, onSaved: () -> Unit = {}) {
  val actions = LocalJunctionLabels.current
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    for ((key, res) in JUNCTION_LABEL_CHOICES) {
      DropdownMenuItem(
        text = { Text(stringResource(res)) },
        onClick = {
          onDismiss()
          actions.onLabel(feature, key)
          onSaved()
        },
        modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp).testTag("junction_label_$key"),
      )
    }
  }
}
