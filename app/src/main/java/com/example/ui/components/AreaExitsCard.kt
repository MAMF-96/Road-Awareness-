package com.example.ui.components

import com.example.ui.ds.HudColors
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudType
import com.example.ui.ds.HudSpace
import com.example.ui.ds.hudTouch
import com.example.ui.ds.components.HudSurface
import com.example.ui.ds.components.hudColors
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.ds.HudIcons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.GeoPoint
import com.example.data.model.NameOrder
import com.example.data.model.OsmTags
import com.example.data.model.SearchPlaceResult
import com.example.data.model.UnitSystem
import com.example.domain.AreaExit
import com.example.domain.Compass8
import com.example.domain.RoadAxis
import com.example.ui.AreaExitsError
import com.example.ui.AreaExitsUiState
import com.example.ui.AreaSheetDetent
import java.util.Locale

val AreaAmber = HudColors.Dark.warning // amber fill on both day and night maps (text-safe day variant is HudColors.Light.warning)

/** Road name for the user's name order, falling back to ref / [unnamed]. */
fun areaRoadName(tags: OsmTags, nameOrder: NameOrder, unnamed: String): String {
  val first = if (nameOrder == NameOrder.ENGLISH_FIRST) tags.nameEn else tags.nameAr
  val second = if (nameOrder == NameOrder.ENGLISH_FIRST) tags.nameAr else tags.nameEn
  return listOf(first, second, tags.name, tags.ref).firstOrNull { !it.isNullOrBlank() } ?: unnamed
}

fun compassArrow(d: Compass8): String = "↑↗→↘↓↙←↖"[d.ordinal].toString()

@StringRes
fun compassNameRes(d: Compass8): Int =
  when (d) {
    Compass8.N -> R.string.area_dir_n
    Compass8.NE -> R.string.area_dir_ne
    Compass8.E -> R.string.area_dir_e
    Compass8.SE -> R.string.area_dir_se
    Compass8.S -> R.string.area_dir_s
    Compass8.SW -> R.string.area_dir_sw
    Compass8.W -> R.string.area_dir_w
    Compass8.NW -> R.string.area_dir_nw
  }

@StringRes
private fun axisRes(a: RoadAxis): Int =
  when (a) {
    RoadAxis.N_S -> R.string.area_axis_ns
    RoadAxis.NE_SW -> R.string.area_axis_ne_sw
    RoadAxis.E_W -> R.string.area_axis_e_w
    RoadAxis.NW_SE -> R.string.area_axis_nw_se
  }

private fun shareSpot(context: Context, point: GeoPoint, text: String) {
  val link = String.format(Locale.US, "https://www.google.com/maps?q=%.6f,%.6f", point.lat, point.lon)
  val send =
    Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_TEXT, text.replace("%LINK%", link))
    }
  runCatching {
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }
}

/** Draggable bottom sheet of the Area exits feature: collapsed summary, half (exits + spots), expanded (search, chips, roads). */
@Composable
fun AreaExitsCard(
  state: AreaExitsUiState,
  nameOrder: NameOrder,
  unitSystem: UnitSystem,
  totalHeight: Dp,
  isLandscape: Boolean,
  onRadius: (Int) -> Unit,
  onSelectExit: (Int?) -> Unit,
  onSelectSpot: (Int?) -> Unit,
  onSearch: (String) -> Unit,
  onPickPlace: (SearchPlaceResult) -> Unit,
  onDrawStart: () -> Unit,
  onDrawUndo: () -> Unit,
  onDrawClear: () -> Unit,
  onDrawAnalyze: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val unnamed = stringResource(R.string.area_unnamed)
  var query by rememberSaveable { mutableStateOf("") }
  val keyboard = LocalSoftwareKeyboardController.current
  val search = {
    keyboard?.hide()
    onSearch(query)
  }
  val context = LocalContext.current
  var detent by rememberSaveable { mutableStateOf(state.defaultDetent) }
  // Snap when results arrive (collapse) or the chooser/draw/error is shown again (half).
  LaunchedEffect(state.defaultDetent) { detent = state.defaultDetent }
  LaunchedEffect(state.selectedExitId, state.selectedSpotRank) {
    if (state.selectedExitId != null || state.selectedSpotRank != null) detent = detent.onSelection()
  }
  val maxHeight = totalHeight * (if (isLandscape) detent.landscapeFraction else detent.portraitFraction)
  val collapsed = detent == AreaSheetDetent.COLLAPSED
  val expanded = detent == AreaSheetDetent.EXPANDED
  val analysis = state.analysis
  val errorRes =
    state.error?.let {
      when (it) {
        AreaExitsError.NO_DATA -> R.string.area_error_no_data
        AreaExitsError.TOO_BIG -> R.string.area_error_too_big
        else -> R.string.area_error_no_exits
      }
    }
  var dragPx by remember { mutableFloatStateOf(0f) }
  HudSurface(
    shape = HudShape.lg,
    modifier = modifier.fillMaxWidth().then(if (collapsed) Modifier else Modifier.heightIn(max = maxHeight)).testTag("area_exits_card"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (collapsed) 14.dp else 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      // Same grabber pill as HudSheet; the whole header (pill + title row) drags between detents.
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .draggable(
              orientation = Orientation.Vertical,
              state = rememberDraggableState { dragPx += it },
              onDragStopped = {
                if (dragPx < -48f) detent = detent.up() else if (dragPx > 48f) detent = detent.down()
                dragPx = 0f
              },
            )
            .testTag("area_sheet_handle"),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(Modifier.padding(bottom = HudSpace.xs).width(hudTouch(48.dp)).height(HudSpace.xs).background(hudColors().onSurfaceTertiary, HudShape.pill))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.area_title),
            fontSize = HudType.secondaryName.fontSize,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          val summary =
            when {
              collapsed && state.isLoading -> stringResource(R.string.area_loading)
              collapsed && errorRes != null -> stringResource(errorRes)
              analysis != null -> stringResource(R.string.area_summary, analysis.exits.size, state.spots.size)
              else -> null
            }
          if (summary != null) {
            Text(
              summary,
              fontSize = HudType.badge.fontSize,
              maxLines = 1,
              color = if (collapsed && errorRes != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("area_summary"),
            )
          }
        }
        IconButton(
          onClick = { detent = if (collapsed) AreaSheetDetent.HALF else AreaSheetDetent.COLLAPSED },
          modifier = Modifier.size(hudTouch(48.dp)).testTag("area_sheet_toggle"),
        ) {
          Icon(
            if (collapsed) HudIcons.ExpandLess else HudIcons.ExpandMore,
            contentDescription = stringResource(if (collapsed) R.string.area_sheet_expand else R.string.area_sheet_collapse),
          )
        }
        IconButton(onClick = onClose, modifier = Modifier.size(hudTouch(48.dp)).testTag("area_exits_close")) {
          Icon(HudIcons.Close, contentDescription = stringResource(R.string.action_close))
        }
        }
      }
      val draw = state.drawPoints
      // Choosing an area (no result yet) shows the search at half; once results exist it needs the expanded sheet. The chip row (radius, draw) always shows.
      val showChooser = !collapsed && (expanded || analysis == null)
      if (collapsed) {
        // summary row only
      } else if (draw != null) {
        Text(
          stringResource(R.string.area_draw_hint, draw.size),
          fontSize = HudType.badge.fontSize,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = onDrawUndo,
            enabled = draw.isNotEmpty(),
            modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_draw_undo"),
          ) { Text(stringResource(R.string.area_draw_undo)) }
          OutlinedButton(
            onClick = onDrawClear,
            enabled = draw.isNotEmpty(),
            modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_draw_clear"),
          ) { Text(stringResource(R.string.area_draw_clear)) }
          Button(
            onClick = onDrawAnalyze,
            enabled = draw.size >= 3,
            modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_draw_analyze"),
          ) { Text(stringResource(R.string.area_draw_analyze)) }
        }
      } else {
        if (showChooser) Row(verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.area_search_hint), fontSize = HudType.badge.fontSize) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_search_field"),
          )
          IconButton(onClick = { search() }, modifier = Modifier.size(hudTouch(48.dp)).testTag("area_search_go")) {
            Icon(HudIcons.Search, contentDescription = stringResource(R.string.area_search_action))
          }
        }
        if (showChooser && state.isSearching) {
          Text(stringResource(R.string.area_loading), fontSize = HudType.footnote.fontSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (showChooser && state.searchFailed) {
          Text(stringResource(R.string.area_search_failed), fontSize = HudType.footnote.fontSize, color = MaterialTheme.colorScheme.error)
        }
        if (showChooser && state.searchResults.isNotEmpty()) {
          Column(modifier = Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState())) {
            for (place in state.searchResults) {
              Column(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = hudTouch(48.dp))
                    .clickable { onPickPlace(place) }
                    .padding(vertical = 6.dp)
                    .testTag("area_place_${place.placeId}"),
              ) {
                Text(place.primaryName, fontSize = HudType.subheadline.fontSize, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                // The type keeps a hotel from being mistaken for a district.
                Text(
                  stringResource(if (place.isArea) R.string.area_result_area else R.string.area_result_point, place.placeType),
                  fontSize = HudType.footnote.fontSize,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          for (r in AreaExitsUiState.RADII) {
            FilterChip(
              selected = r == state.radiusMeters && state.polygon == null,
              onClick = { onRadius(r) },
              label = { Text(formatRoadDistance(r.toDouble(), unitSystem), fontSize = HudType.badge.fontSize) },
              modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_radius_$r"),
            )
          }
          FilterChip(
            selected = false,
            onClick = onDrawStart,
            label = { Text(stringResource(R.string.area_draw), fontSize = HudType.badge.fontSize) },
            modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_draw_start"),
          )
        }
      }
      when {
        collapsed -> Unit
        state.isLoading ->
          Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = hudTouch(48.dp)).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.area_loading), fontSize = HudType.subheadline.fontSize, color = MaterialTheme.colorScheme.onSurface)
          }
        errorRes != null ->
          Text(
            text = stringResource(errorRes),
            fontSize = HudType.subheadline.fontSize,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(vertical = 8.dp).testTag("area_exits_error"),
          )
        analysis != null -> {
          LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (expanded) item { SectionTitle(R.string.area_main_roads) }
            if (expanded) items(analysis.mainRoads) { road ->
              Text(
                text = "${areaRoadName(road.tags, nameOrder, unnamed)} · ${stringResource(axisRes(road.axis))}",
                fontSize = HudType.subheadline.fontSize,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 3.dp),
              )
            }
            item { SectionTitle(R.string.area_exits) }
            item {
              Text(
                stringResource(R.string.area_exits_hint),
                fontSize = HudType.footnote.fontSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            items(analysis.exits) { exit ->
              val dim = state.selectedExitId != null && state.selectedExitId != exit.id
              Text(
                text = exitLine(exit, nameOrder, unnamed),
                fontSize = HudType.callout.fontSize,
                fontWeight = if (state.selectedExitId == exit.id) FontWeight.Bold else FontWeight.Normal,
                color = if (state.selectedExitId == exit.id) AreaAmber else MaterialTheme.colorScheme.onSurface,
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = hudTouch(48.dp))
                    .alpha(if (dim) 0.45f else 1f)
                    .clickable { onSelectExit(exit.id) }
                    .padding(vertical = 12.dp)
                    .testTag("area_exit_${exit.id}"),
              )
            }
            item { SectionTitle(R.string.area_spots) }
            items(state.spots) { spot ->
              val sel = state.selectedSpotRank == spot.rank
              Text(
                text =
                  stringResource(
                    R.string.area_spot_row,
                    stringResource(R.string.area_spot_label, spot.rank),
                    formatRoadDistance(spot.driveMeters, unitSystem),
                    formatRoadDistance(spot.walkMeters, unitSystem),
                  ),
                fontSize = HudType.callout.fontSize,
                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = hudTouch(48.dp))
                    .clickable { onSelectSpot(if (sel) null else spot.rank) }
                    .padding(vertical = 12.dp)
                    .testTag("area_spot_${spot.rank}"),
              )
            }
          }
          state.selectedSpot?.let { spot ->
            val via = areaRoadName(spot.exit.tags, nameOrder, unnamed)
            val toward =
              spot.exit.leadsTo?.let { areaRoadName(it.tags, nameOrder, unnamed) }
                ?: stringResource(compassNameRes(spot.exit.direction))
            val line =
              stringResource(
                R.string.area_leave_line,
                via,
                toward,
                formatRoadDistance(spot.driveMeters, unitSystem),
                formatRoadDistance(spot.walkMeters, unitSystem),
              )
            val shareText = stringResource(R.string.area_share_text, "%LINK%")
            Text(line, fontSize = HudType.subheadline.fontSize, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("area_leave_line"))
            val facing = Compass8.of(spot.headingDeg)
            Text(
              "${compassArrow(facing)} ${stringResource(R.string.area_park_facing, stringResource(compassNameRes(facing)))}",
              fontSize = HudType.subheadline.fontSize,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.testTag("area_park_facing"),
            )
            Button(
              onClick = { shareSpot(context, spot.point, shareText) },
              modifier = Modifier.defaultMinSize(minHeight = hudTouch(48.dp)).testTag("area_share"),
            ) {
              Icon(HudIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(8.dp))
              Text(stringResource(R.string.area_share))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SectionTitle(@StringRes res: Int) {
  Text(
    text = stringResource(res),
    fontSize = HudType.badge.fontSize,
    fontWeight = FontWeight.Medium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
  )
}

@Composable
private fun exitLine(exit: AreaExit, nameOrder: NameOrder, unnamed: String): String {
  val name = areaRoadName(exit.tags, nameOrder, unnamed)
  val dir = stringResource(compassNameRes(exit.direction))
  val to = exit.leadsTo?.takeIf { it.key != exit.key }?.let { " → ${areaRoadName(it.tags, nameOrder, unnamed)}" }.orEmpty()
  val uTurn = stringResource(if (exit.needsUTurn) R.string.area_uturn_needed else R.string.area_uturn_none)
  val dead = if (exit.deadEnd) " · ${stringResource(R.string.area_dead_end)}" else ""
  return "${compassArrow(exit.direction)} $name · $dir$to · $uTurn$dead"
}
