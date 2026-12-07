package com.example.ui.components

import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.hudTouch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.ds.HudIcons
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudAlert
import com.example.ui.ds.components.HudButton
import com.example.ui.ds.components.HudButtonStyle
import com.example.ui.ds.components.HudIconButton
import com.example.ui.ds.components.HudSurface
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.LargeTitle
import com.example.ui.ds.components.ListRow
import com.example.ui.ds.components.hudColors
import com.example.data.local.TripRecord
import com.example.data.local.TripSegment
import com.example.data.model.NameOrder
import com.example.data.model.UnitSystem
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassTokens
import com.example.ui.theme.LocalRoadColors
import java.text.DateFormat
import java.util.Date

/** Trips having any recorded street (EN or AR) matching [query]; blank query returns all. Uses search normalization. */
fun filterTripsByStreet(trips: List<TripRecord>, query: String): List<TripRecord> {
  val q = com.example.domain.LocalRoadSearchIndex.normalizeSearchText(query)
  if (q.isEmpty()) return trips
  return trips.filter { t ->
    t.segments.any { s ->
      listOfNotNull(s.nameEn, s.nameAr).any { com.example.domain.LocalRoadSearchIndex.normalizeSearchText(it).contains(q) }
    }
  }
}

/** Trip history screen: recorded trips, newest first. Tapping one shows it on the map. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripHistorySheet(
  trips: List<TripRecord>,
  unitSystem: UnitSystem,
  isLandscape: Boolean,
  maxSheetHeight: Dp,
  onOpenTrip: (TripRecord) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = LocalRoadColors.current.isDark
  if (isLandscape) {
    GlassSurface(
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 24.dp, bottomEnd = 24.dp),
      highOpacity = true,
      modifier = modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxSheetHeight).testTag("trip_history_sheet"),
    ) {
      TripListContent(trips, unitSystem, onOpenTrip, onClearAll, onDismiss)
    }
  } else {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = sheetState,
      containerColor = if (isDark) BottomSheetDefaults.ContainerColor else GlassTokens.LightSolidSurface,
      modifier = Modifier.testTag("trip_history_sheet"),
    ) {
      TripListContent(trips, unitSystem, onOpenTrip, onClearAll, onDismiss)
    }
  }
}

@Composable
private fun TripListContent(
  trips: List<TripRecord>,
  unitSystem: UnitSystem,
  onOpenTrip: (TripRecord) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  var confirmClear by rememberSaveable { mutableStateOf(false) }
  val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
  val arFirst = isArabicFirst()
  val unnamed = stringResource(R.string.trip_unnamed_road)
  var query by rememberSaveable { mutableStateOf("") }
  val shown = remember(trips, query) { filterTripsByStreet(trips, query) }
  val c = hudColors()
  Column(
    modifier = Modifier.fillMaxWidth().padding(vertical = HudSpace.sm),
    verticalArrangement = Arrangement.spacedBy(HudSpace.sm),
  ) {
    LargeTitle(stringResource(R.string.trip_history_title)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
        if (trips.isNotEmpty()) {
          HudButton(
            stringResource(R.string.trip_history_clear),
            { confirmClear = true },
            Modifier.testTag("trip_history_clear"),
            style = HudButtonStyle.PLAIN,
            destructive = true,
          )
        }
        HudIconButton(
          HudIcons.Close,
          stringResource(R.string.action_close),
          onDismiss,
          Modifier.testTag("trip_history_close"),
        )
      }
    }
    Column(
      Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg),
      verticalArrangement = Arrangement.spacedBy(HudSpace.sm),
    ) {
      if (trips.isNotEmpty()) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          singleLine = true,
          label = { Text(stringResource(R.string.trip_history_search), fontSize = HudType.footnote.fontSize) },
          textStyle = androidx.compose.ui.text.TextStyle(fontSize = HudType.callout.fontSize),
          modifier = Modifier.fillMaxWidth().testTag("trip_history_search"),
        )
      }
      if (shown.isEmpty()) {
        HudText(
          stringResource(if (trips.isEmpty()) R.string.trip_history_empty else R.string.trip_history_no_match),
          Modifier.fillMaxWidth().padding(vertical = HudSpace.xl).testTag("trip_history_empty"),
          color = c.onSurfaceSecondary,
          maxLines = 3,
        )
      } else {
        // Lazy list inside an inset-grouped card (ListSection is not lazy).
        HudSurface(Modifier.fillMaxWidth(), HudShape.md) {
          LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            itemsIndexed(shown, key = { _, t -> t.id }) { index, trip ->
              ListRow(
                title = tripFromTo(trip, arFirst, unnamed),
                subtitle =
                  dateFmt.format(Date(trip.startedAtMs)) + "\n" +
                    "${formatTripDuration(trip.durationMs)} · ${formatRoadDistance(trip.distanceMeters, unitSystem)}",
                chevron = true,
                onClick = { onOpenTrip(trip) },
                modifier = Modifier.testTag("trip_row_${trip.id}"),
                divider = index < shown.lastIndex,
              )
            }
          }
        }
      }
    }
  }
  if (confirmClear) {
    HudAlert(
      title = stringResource(R.string.trip_history_clear_confirm),
      onConfirm = {
        confirmClear = false
        onClearAll()
      },
      confirmText = stringResource(R.string.trip_history_clear),
      onDismiss = { confirmClear = false },
      modifier = Modifier.testTag("trip_history_clear_confirm"),
      dismissText = stringResource(R.string.action_cancel),
      destructive = true,
    )
  }
}

/** Bottom panel shown while one trip is drawn on the map: summary + streets with times. */
@Composable
fun TripDetailPanel(
  trip: TripRecord,
  unitSystem: UnitSystem,
  maxHeight: Dp,
  onBack: () -> Unit,
  onDelete: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
  val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
  val arFirst = isArabicFirst()
  val unnamed = stringResource(R.string.trip_unnamed_road)
  GlassSurface(
    shape = HudShape.md,
    highOpacity = true,
    modifier = modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("trip_detail_panel"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = hudTouch(48.dp)).testTag("trip_detail_back")) {
          Text(stringResource(R.string.trip_back), fontSize = HudType.subheadline.fontSize)
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onDelete, modifier = Modifier.size(hudTouch(48.dp)).testTag("trip_detail_delete")) {
          Icon(HudIcons.Delete, contentDescription = stringResource(R.string.trip_delete))
        }
        IconButton(onClick = onClose, modifier = Modifier.size(hudTouch(48.dp)).testTag("trip_detail_close")) {
          Icon(HudIcons.Close, contentDescription = stringResource(R.string.action_close))
        }
      }
      Text(
        text = tripFromTo(trip, arFirst, unnamed),
        fontSize = HudType.body.fontSize,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text =
          "${dateFmt.format(Date(trip.startedAtMs))} · ${formatTripDuration(trip.durationMs)} · " +
            formatRoadDistance(trip.distanceMeters, unitSystem),
        fontSize = HudType.badge.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      HorizontalDivider(color = LocalRoadColors.current.divider)
      Text(
        text = stringResource(R.string.trip_streets_title),
        fontSize = HudType.badge.fontSize,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (trip.segments.isEmpty()) {
        Text(stringResource(R.string.trip_no_streets), fontSize = HudType.callout.fontSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
      } else {
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
          items(trip.segments) { seg ->
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${timeFmt.format(Date(seg.enteredAtMs))}–${timeFmt.format(Date(seg.leftAtMs))}",
                fontSize = HudType.footnote.fontSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = segmentName(seg, arFirst) ?: unnamed,
                fontSize = HudType.callout.fontSize,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = formatRoadDistance(seg.distanceMeters, unitSystem),
                fontSize = HudType.badge.fontSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

/** AUTO and ARABIC_FIRST put Arabic first, like the rest of the app's bilingual names. */
@Composable
private fun isArabicFirst(): Boolean = LocalNameOrder.current != NameOrder.ENGLISH_FIRST

/** Both names when they differ, in the user's name order. */
private fun segmentName(seg: TripSegment, arFirst: Boolean): String? {
  val names = if (arFirst) listOfNotNull(seg.nameAr, seg.nameEn) else listOfNotNull(seg.nameEn, seg.nameAr)
  return names.distinct().joinToString(" · ").ifBlank { null }
}

@Composable
private fun tripFromTo(trip: TripRecord, arFirst: Boolean, unnamed: String): String {
  val from = trip.segments.firstOrNull()?.let { segmentName(it, arFirst) } ?: unnamed
  val to = trip.segments.lastOrNull()?.let { segmentName(it, arFirst) } ?: unnamed
  return if (trip.segments.size <= 1 || from == to) from else stringResource(R.string.trip_from_to, from, to)
}

@Composable
private fun formatTripDuration(durationMs: Long): String {
  val totalMin = ((durationMs + 30_000L) / 60_000L).coerceAtLeast(1L).toInt()
  return if (totalMin < 60) {
    stringResource(R.string.trip_duration_min, totalMin)
  } else {
    stringResource(R.string.trip_duration_h_min, totalMin / 60, totalMin % 60)
  }
}
