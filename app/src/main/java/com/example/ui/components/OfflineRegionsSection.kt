package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.example.R
import com.example.data.model.GeoPoint
import com.example.data.offline.OfflineAreaMath
import com.example.data.offline.OfflineDownloadProgress
import com.example.data.offline.OfflineRegion
import com.example.data.offline.OfflineRegionManager
import com.example.data.offline.OfflineRegionStatus
import com.example.data.offline.OfflineRegionsUiState
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.HudType
import com.example.ui.ds.components.HudAlert
import com.example.ui.ds.components.HudButton
import com.example.ui.ds.components.HudButtonStyle
import com.example.ui.ds.components.HudIconButton
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.components.ListSection
import com.example.ui.ds.components.Segmented
import com.example.ui.ds.components.hudColors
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
  val c = hudColors()
  // Keyed on the center rounded to ~100 m, so a GPS fix does not recompute the tile list every second.
  val roundedCenter =
    center?.let { GeoPoint(Math.round(it.lat * 1000.0) / 1000.0, Math.round(it.lon * 1000.0) / 1000.0) }
  val estimate =
    remember(roundedCenter, radiusKm) {
      roundedCenter?.let { pt ->
        val tiles = OfflineAreaMath.graphTiles(OfflineAreaMath.bboxAround(pt, radiusKm)).size
        tiles to OfflineAreaMath.estimateBytes(tiles)
      }
    }
  val tooLarge = estimate != null && estimate.first > OfflineAreaMath.MAX_GRAPH_TILES
  val active = state.active
  val radii = OfflineAreaMath.RADIUS_CHOICES_KM.toList()

  Column(
    modifier = Modifier.fillMaxWidth().testTag("offline_section"),
    verticalArrangement = Arrangement.spacedBy(HudSpace.md),
  ) {
    ListSection(
      header = stringResource(R.string.offline_areas_title),
      footer = stringResource(R.string.offline_areas_sub),
    ) {
      Column(
        Modifier.fillMaxWidth().padding(HudSpace.lg),
        verticalArrangement = Arrangement.spacedBy(HudSpace.md),
      ) {
        Segmented(
          options = radii.map { stringResource(R.string.offline_radius_km, it) },
          selectedIndex = radii.indexOf(radiusKm),
          onSelect = { radiusKm = radii[it] },
          modifier = Modifier.fillMaxWidth(),
          enabled = active == null,
          optionTags = radii.map { "offline_radius_$it" },
        )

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
        HudText(
          infoText,
          Modifier.fillMaxWidth().testTag("offline_estimate"),
          role = HudTextRole.FOOTNOTE,
          color = if (tooLarge) c.danger else c.onSurfaceSecondary,
          maxLines = 3,
        )

        HudButton(
          text = stringResource(R.string.offline_download_here),
          onClick = {
            TouchTelemetry.recordControlHandled("offline_download_button")
            onDownload(radiusKm, name)
          },
          modifier = Modifier.fillMaxWidth().testTag("offline_download_button"),
          enabled = center != null && active == null && !tooLarge,
        )

        val errorRes =
          when (state.lastError) {
            OfflineRegionManager.ERROR_TOO_LARGE -> R.string.offline_too_large
            OfflineRegionManager.ERROR_NO_CONNECTION -> R.string.offline_no_connection
            else -> null
          }
        if (errorRes != null && active == null) {
          HudText(
            stringResource(errorRes),
            Modifier.fillMaxWidth().testTag("offline_error"),
            role = HudTextRole.FOOTNOTE,
            color = c.danger,
            maxLines = 3,
          )
        }
      }
    }

    if (active != null) {
      ListSection { OfflineProgressBlock(progress = active, onCancel = onCancel) }
    }

    ListSection(footer = stringResource(R.string.offline_attribution)) {
      if (state.regions.isEmpty()) {
        HudText(
          stringResource(R.string.offline_empty),
          Modifier.fillMaxWidth().padding(HudSpace.lg),
          role = HudTextRole.SUBHEADLINE,
          color = c.onSurfaceSecondary,
          maxLines = 3,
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
    }
  }

  val deleteId = pendingDeleteId
  if (deleteId != null) {
    HudAlert(
      title = stringResource(R.string.offline_delete_confirm),
      onConfirm = {
        pendingDeleteId = null
        onDelete(deleteId)
      },
      confirmText = stringResource(R.string.offline_delete_yes),
      onDismiss = { pendingDeleteId = null },
      modifier = Modifier.testTag("offline_delete_alert"),
      dismissText = stringResource(R.string.offline_cancel),
      destructive = true,
    )
  }
}

@Composable
private fun OfflineProgressBlock(progress: OfflineDownloadProgress, onCancel: () -> Unit) {
  val c = hudColors()
  val graphFraction =
    if (progress.graphTotal > 0) progress.graphDone.toFloat() / progress.graphTotal.toFloat() else 0f
  val mapFraction =
    if (progress.mapTotal > 0L) (progress.mapDone.toDouble() / progress.mapTotal.toDouble()).toFloat() else 0f
  val overall = (graphFraction * 0.5f + mapFraction * 0.5f).coerceIn(0f, 1f)
  Column(
    modifier = Modifier.fillMaxWidth().padding(HudSpace.lg).testTag("offline_progress"),
    verticalArrangement = Arrangement.spacedBy(HudSpace.sm),
  ) {
    LinearProgressIndicator(
      progress = { overall },
      modifier = Modifier.fillMaxWidth(),
      color = c.accent,
    )
    HudText(
      stringResource(R.string.offline_progress_roads, progress.graphDone, progress.graphTotal),
      role = HudTextRole.FOOTNOTE,
      maxLines = 2,
    )
    if (progress.mapTotal > 0L) {
      HudText(
        stringResource(R.string.offline_progress_map, (mapFraction * 100f).toInt().coerceIn(0, 100)),
        role = HudTextRole.FOOTNOTE,
        maxLines = 2,
      )
    }
    HudButton(
      text = stringResource(R.string.offline_cancel),
      onClick = {
        TouchTelemetry.recordControlHandled("offline_cancel_button")
        onCancel()
      },
      modifier = Modifier.fillMaxWidth().testTag("offline_cancel_button"),
      style = HudButtonStyle.TINTED,
    )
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
  val c = hudColors()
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
    modifier = Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.xs).testTag("offline_region_${region.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(HudSpace.xs),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      // Names wrap, never ellipsized.
      HudText(displayName, role = HudTextRole.BODY, maxLines = 3, weight = FontWeight.SemiBold)
      HudText(
        stringResource(R.string.offline_region_meta, mbLabel(region.totalBytes), dateText, region.tileCount),
        role = HudTextRole.FOOTNOTE,
        color = c.onSurfaceSecondary,
        maxLines = 2,
      )
      if (statusText != null) {
        HudText(
          statusText,
          role = HudTextRole.FOOTNOTE,
          color = if (region.status == OfflineRegionStatus.FAILED) c.danger else c.accent,
          weight = FontWeight.Medium,
          maxLines = 2,
        )
      }
    }
    if (needsResume || (updateAvailable && region.status == OfflineRegionStatus.COMPLETE && !isActive)) {
      HudButton(
        text = stringResource(if (needsResume) R.string.offline_resume else R.string.offline_update),
        onClick = {
          TouchTelemetry.recordControlHandled("offline_resume_${region.id}")
          onResume()
        },
        modifier = Modifier.testTag("offline_resume_${region.id}"),
        style = HudButtonStyle.PLAIN,
        enabled = !anyActive,
      )
    }
    HudIconButton(
      icon = Icons.Default.Delete,
      contentDescription = stringResource(R.string.offline_delete),
      onClick = onDeleteRequest,
      modifier = Modifier.testTag("offline_delete_${region.id}"),
    )
  }
}

private fun bytesToMb(bytes: Long): Int = ((bytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)

private fun mbLabel(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes / (1024.0 * 1024.0))
