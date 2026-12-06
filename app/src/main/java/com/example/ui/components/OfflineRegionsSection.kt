package com.example.ui.components

import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.data.model.GeoPoint
import com.example.data.offline.OfflineAreaMath
import com.example.data.offline.OfflineDownloadProgress
import com.example.data.offline.OfflineRegion
import com.example.data.offline.OfflineRegionManager
import com.example.data.offline.OfflineRegionStatus
import com.example.data.offline.OfflineRegionsUiState
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings -> Offline areas: download roads + map around the current position (5/10/20 km),
 * progress with Cancel (pause and keep), and the list of areas with Resume/Update and Delete.
 */
@Composable
internal fun OfflineRegionsSection(
  center: GeoPoint?,
  state: OfflineRegionsUiState,
  onDownload: (radiusKm: Int, name: String) -> Unit,
  onCancel: () -> Unit,
  onResume: (String) -> Unit,
  onDelete: (String) -> Unit,
  currentTileTemplate: String? = null,
) {
  var radiusKm by rememberSaveable { mutableIntStateOf(OfflineAreaMath.DEFAULT_RADIUS_KM) }
  var name by rememberSaveable { mutableStateOf("") }
  var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
  // Keyed on the center rounded to ~100 m, so a GPS fix does not recompute the tile list every second.
  val roundedCenter =
    center?.let { GeoPoint(Math.round(it.lat * 1000.0) / 1000.0, Math.round(it.lon * 1000.0) / 1000.0) }
  val estimate =
    remember(roundedCenter, radiusKm) {
      roundedCenter?.let { c ->
        val tiles = OfflineAreaMath.graphTiles(OfflineAreaMath.bboxAround(c, radiusKm)).size
        tiles to OfflineAreaMath.estimateBytes(tiles)
      }
    }
  val tooLarge = estimate != null && estimate.first > OfflineAreaMath.MAX_GRAPH_TILES
  val active = state.active

  Column(
    modifier = Modifier.fillMaxWidth().testTag("offline_section"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = stringResource(R.string.offline_areas_title),
      fontSize = HudType.callout.fontSize,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
      text = stringResource(R.string.offline_areas_sub),
      fontSize = HudType.footnote.fontSize,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      for (r in OfflineAreaMath.RADIUS_CHOICES_KM) {
        ThemeOptionChip(
          label = stringResource(R.string.offline_radius_km, r),
          selected = radiusKm == r,
          enabled = active == null,
          onClick = { radiusKm = r },
          modifier = Modifier.weight(1f).testTag("offline_radius_$r"),
        )
      }
    }

    OutlinedTextField(
      value = name,
      onValueChange = { name = it },
      placeholder = { Text(text = stringResource(R.string.offline_name_hint), fontSize = HudType.callout.fontSize) },
      singleLine = true,
      enabled = active == null,
      shape = HudShape.sm,
      modifier = Modifier.fillMaxWidth().testTag("offline_name_input"),
    )

    val infoText =
      when {
        center == null || estimate == null -> stringResource(R.string.offline_need_location)
        tooLarge -> stringResource(R.string.offline_too_large)
        else -> stringResource(R.string.offline_estimate, estimate.first, bytesToMb(estimate.second))
      }
    Text(
      text = infoText,
      fontSize = HudType.footnote.fontSize,
      color = if (tooLarge) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag("offline_estimate"),
    )

    FilledTonalButton(
      onClick = {
        TouchTelemetry.recordControlHandled("offline_download_button")
        onDownload(radiusKm, name)
      },
      enabled = center != null && active == null && !tooLarge,
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline_download_button"),
    ) {
      Text(text = stringResource(R.string.offline_download_here), fontSize = HudType.subheadline.fontSize)
    }

    val errorRes =
      when (state.lastError) {
        OfflineRegionManager.ERROR_TOO_LARGE -> R.string.offline_too_large
        OfflineRegionManager.ERROR_NO_CONNECTION -> R.string.offline_no_connection
        else -> null
      }
    if (errorRes != null && active == null) {
      Text(
        text = stringResource(errorRes),
        fontSize = HudType.footnote.fontSize,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag("offline_error"),
      )
    }

    if (active != null) {
      OfflineProgressBlock(progress = active, onCancel = onCancel)
    }

    if (state.regions.isEmpty()) {
      Text(
        text = stringResource(R.string.offline_empty),
        fontSize = HudType.badge.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      val dateFormat = remember { DateFormat.getDateInstance(DateFormat.SHORT) }
      for (region in state.regions) {
        OfflineRegionRow(
          region = region,
          isActive = active?.regionId == region.id,
          anyActive = active != null,
          updateAvailable = OfflineRegionManager.isUpdateAvailable(region, currentTileTemplate),
          dateText = dateFormat.format(Date(region.createdAtMs)),
          onResume = { onResume(region.id) },
          onDeleteRequest = { pendingDeleteId = region.id },
        )
      }
    }

    Text(
      text = stringResource(R.string.offline_attribution),
      fontSize = HudType.footnote.fontSize,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  val deleteId = pendingDeleteId
  if (deleteId != null) {
    AlertDialog(
      onDismissRequest = { pendingDeleteId = null },
      text = { Text(text = stringResource(R.string.offline_delete_confirm), fontSize = HudType.callout.fontSize) },
      confirmButton = {
        TextButton(
          onClick = {
            pendingDeleteId = null
            onDelete(deleteId)
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("offline_delete_confirm"),
        ) {
          Text(text = stringResource(R.string.offline_delete_yes), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
          onClick = { pendingDeleteId = null },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(text = stringResource(R.string.offline_cancel))
        }
      },
    )
  }
}

@Composable
private fun OfflineProgressBlock(progress: OfflineDownloadProgress, onCancel: () -> Unit) {
  val graphFraction =
    if (progress.graphTotal > 0) progress.graphDone.toFloat() / progress.graphTotal.toFloat() else 0f
  val mapFraction =
    if (progress.mapTotal > 0L) (progress.mapDone.toDouble() / progress.mapTotal.toDouble()).toFloat() else 0f
  val overall = (graphFraction * 0.5f + mapFraction * 0.5f).coerceIn(0f, 1f)
  Column(
    modifier = Modifier.fillMaxWidth().testTag("offline_progress"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    LinearProgressIndicator(
      progress = { overall },
      modifier = Modifier.fillMaxWidth(),
    )
    Text(
      text = stringResource(R.string.offline_progress_roads, progress.graphDone, progress.graphTotal),
      fontSize = HudType.footnote.fontSize,
      color = MaterialTheme.colorScheme.onSurface,
    )
    if (progress.mapTotal > 0L) {
      Text(
        text = stringResource(R.string.offline_progress_map, (mapFraction * 100f).toInt().coerceIn(0, 100)),
        fontSize = HudType.footnote.fontSize,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
    OutlinedButton(
      onClick = {
        TouchTelemetry.recordControlHandled("offline_cancel_button")
        onCancel()
      },
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline_cancel_button"),
    ) {
      Text(text = stringResource(R.string.offline_cancel))
    }
  }
}

@Composable
private fun OfflineRegionRow(
  region: OfflineRegion,
  isActive: Boolean,
  anyActive: Boolean,
  updateAvailable: Boolean,
  dateText: String,
  onResume: () -> Unit,
  onDeleteRequest: () -> Unit,
) {
  val displayName =
    region.name.ifBlank {
      stringResource(
        R.string.offline_area_default_name,
        OfflineAreaMath.coordLabel(GeoPoint(region.centerLat, region.centerLon)),
      )
    }
  val needsResume =
    !isActive &&
      (region.status == OfflineRegionStatus.PAUSED ||
        region.status == OfflineRegionStatus.FAILED ||
        region.status == OfflineRegionStatus.DOWNLOADING)
  val statusText =
    when {
      isActive -> null
      region.status == OfflineRegionStatus.FAILED -> stringResource(R.string.offline_status_failed)
      needsResume -> stringResource(R.string.offline_status_paused)
      updateAvailable -> stringResource(R.string.offline_update_available)
      else -> null
    }
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("offline_region_${region.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      // Names: >= 16sp, wrap (never ellipsized).
      Text(
        text = displayName,
        fontSize = HudType.callout.fontSize,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        softWrap = true,
      )
      Text(
        text = stringResource(R.string.offline_region_meta, mbLabel(region.totalBytes), dateText, region.tileCount),
        fontSize = HudType.footnote.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (statusText != null) {
        Text(
          text = statusText,
          fontSize = HudType.footnote.fontSize,
          fontWeight = FontWeight.Medium,
          color =
            if (region.status == OfflineRegionStatus.FAILED) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.primary,
        )
      }
    }
    if (needsResume || (updateAvailable && region.status == OfflineRegionStatus.COMPLETE && !isActive)) {
      TextButton(
        onClick = {
          TouchTelemetry.recordControlHandled("offline_resume_${region.id}")
          onResume()
        },
        enabled = !anyActive,
        modifier = Modifier.heightIn(min = 48.dp).testTag("offline_resume_${region.id}"),
      ) {
        Text(text = stringResource(if (needsResume) R.string.offline_resume else R.string.offline_update))
      }
    }
    IconButton(
      onClick = onDeleteRequest,
      modifier = Modifier.testTag("offline_delete_${region.id}"),
    ) {
      Icon(
        imageVector = Icons.Default.Delete,
        contentDescription = stringResource(R.string.offline_delete),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private fun bytesToMb(bytes: Long): Int = ((bytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)

private fun mbLabel(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes / (1024.0 * 1024.0))
