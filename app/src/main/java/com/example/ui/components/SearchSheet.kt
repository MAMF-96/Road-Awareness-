package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.BilingualName
import com.example.data.model.DistanceKind
import com.example.data.model.EntryLegalityStatus
import com.example.data.model.FoundRoadMatch
import com.example.data.model.FoundRoadRelation
import com.example.data.model.NameOrder
import com.example.data.model.PinSortOrder
import com.example.data.model.SavedPin
import com.example.data.model.SearchPlaceResult
import com.example.data.model.SearchScope
import com.example.data.model.UnitSystem
import com.example.domain.ordinalFor
import com.example.ui.RoadHudUiState
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudIcons
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.HudType
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.components.HudButton
import com.example.ui.ds.components.HudButtonStyle
import com.example.ui.ds.components.HudCard
import com.example.ui.ds.components.HudChip
import com.example.ui.ds.components.HudIconButton
import com.example.ui.ds.components.HudSheet
import com.example.ui.ds.components.HudStatus
import com.example.ui.ds.components.HudSurface
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.components.LargeTitle
import com.example.ui.ds.components.ListSection
import com.example.ui.ds.components.Segmented
import com.example.ui.ds.components.SheetDetent
import com.example.ui.ds.components.hudColors
import com.example.ui.ds.components.hudTarget
import com.example.ui.ds.components.rememberHudHaptics

// ---------------------------------------------------------------- shared building blocks

/** Inset-grouped row with a free content slot (ListRow only takes plain strings; results need bilingual stacks). */
@Composable
private fun SheetRow(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  chevron: Boolean = true,
  content: @Composable RowScope.() -> Unit,
) {
  val c = hudColors()
  val haptics = rememberHudHaptics()
  Row(
    modifier
      .fillMaxWidth()
      .clickable(role = Role.Button) { haptics.tap(); onClick() }
      .hudTarget()
      .padding(horizontal = HudSpace.lg, vertical = HudSpace.sm),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(HudSpace.md),
  ) {
    content()
    if (chevron) {
      Icon(
        HudIcons.KeyboardArrowRight,
        contentDescription = null,
        Modifier.size((LocalHudSizeClass.current.minTouchDp / 2).dp),
        tint = c.onSurfaceTertiary,
      )
    }
  }
}

@Composable
private fun SheetDivider() {
  Box(Modifier.padding(start = HudSpace.lg).fillMaxWidth().height(HudSpace.xs / 4).background(hudColors().separator))
}

/** iOS-style filled pill search field. The leading magnifier submits; a trailing clear button shows when non-empty. */
@Composable
private fun HudSearchField(
  value: String,
  onValueChange: (String) -> Unit,
  onSubmit: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val c = hudColors()
  Row(
    modifier
      .fillMaxWidth()
      .clip(HudShape.pill)
      .background(c.onSurface.copy(alpha = HudAlpha.faint), HudShape.pill)
      .padding(horizontal = HudSpace.xs),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    HudIconButton(
      icon = HudIcons.Search,
      contentDescription = stringResource(R.string.action_search),
      onClick = {
        TouchTelemetry.recordControlHandled("search_submit_button")
        onSubmit()
      },
      modifier = Modifier.testTag("search_submit_button"),
    )
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = true,
      textStyle = HudType.body.copy(color = c.onSurface, textDirection = TextDirection.Content),
      cursorBrush = SolidColor(c.accent),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
      modifier = Modifier.weight(1f).testTag("search_query_input"),
      decorationBox = { inner ->
        Box(contentAlignment = Alignment.CenterStart) {
          if (value.isEmpty()) {
            HudText(stringResource(R.string.search_hint), color = c.onSurfaceSecondary, maxLines = 1)
          }
          inner()
        }
      },
    )
    if (value.isNotEmpty()) {
      HudIconButton(
        icon = HudIcons.Close,
        contentDescription = stringResource(R.string.action_clear),
        onClick = { onValueChange("") },
        modifier = Modifier.testTag("search_clear_button"),
      )
    }
  }
}

@Composable
private fun SheetCloseButton(tag: String, onDismiss: () -> Unit) {
  HudIconButton(
    icon = HudIcons.Close,
    contentDescription = stringResource(R.string.action_close),
    onClick = {
      TouchTelemetry.recordControlHandled(tag)
      onDismiss()
    },
    modifier = Modifier.testTag(tag),
  )
}

@Composable
private fun SheetNote(text: String, modifier: Modifier = Modifier) {
  HudText(
    text,
    modifier.fillMaxWidth().padding(horizontal = HudSpace.lg, vertical = HudSpace.md),
    color = hudColors().onSurfaceSecondary,
    maxLines = 4,
  )
}

@Composable
private fun PlaceIcon(isStreet: Boolean, description: String, size: Dp) {
  Icon(
    imageVector = if (isStreet) HudIcons.Route else HudIcons.Place,
    contentDescription = description,
    tint = hudColors().accent,
    modifier = Modifier.size(size),
  )
}

// ---------------------------------------------------------------- search sheet

@Composable
fun SearchBottomSheet(
  uiState: RoadHudUiState,
  onQueryChange: (String) -> Unit,
  onExecuteSearch: () -> Unit,
  onSelectPlace: (SearchPlaceResult) -> Unit,
  onDismiss: () -> Unit,
  isLandscape: Boolean = false,
  maxSheetHeight: Dp = 420.dp,
  onSelectScope: (SearchScope) -> Unit = {},
  onSelectFoundMatch: (FoundRoadMatch) -> Unit = {},
  onSelectRecentQuery: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  if (isLandscape) {
    HudSurface(
      shape = HudShape.lg,
      modifier =
        modifier
          .widthIn(max = 560.dp)
          .fillMaxWidth()
          .heightIn(max = maxSheetHeight)
          .testTag("search_anchored_sheet"),
    ) {
      SearchSheetContent(
        uiState = uiState,
        onQueryChange = onQueryChange,
        onExecuteSearch = onExecuteSearch,
        onSelectPlace = onSelectPlace,
        onSelectScope = onSelectScope,
        onSelectFoundMatch = onSelectFoundMatch,
        onSelectRecentQuery = onSelectRecentQuery,
        onDismiss = onDismiss,
        unitSystem = uiState.effectiveUnitSystem,
        showCloseButton = true,
      )
    }
  } else {
    // Modal ds sheet. imePadding on the container keeps the sheet above the keyboard (ModalBottomSheet did this in its own window).
    var detent by rememberSaveable { mutableStateOf(SheetDetent.LARGE) }
    HudSheet(
      detent = detent,
      onDetentChange = { detent = it },
      modifier = Modifier.imePadding(),
      modal = true,
      onDismiss = onDismiss,
    ) {
      SearchSheetContent(
        uiState = uiState,
        onQueryChange = onQueryChange,
        onExecuteSearch = onExecuteSearch,
        onSelectPlace = onSelectPlace,
        onSelectScope = onSelectScope,
        onSelectFoundMatch = onSelectFoundMatch,
        onSelectRecentQuery = onSelectRecentQuery,
        onDismiss = onDismiss,
        unitSystem = uiState.effectiveUnitSystem,
        showCloseButton = true,
        modifier = Modifier.navigationBarsPadding(),
      )
    }
  }
}

@Composable
private fun SearchSheetContent(
  uiState: RoadHudUiState,
  onQueryChange: (String) -> Unit,
  onExecuteSearch: () -> Unit,
  onSelectPlace: (SearchPlaceResult) -> Unit,
  onSelectScope: (SearchScope) -> Unit,
  onSelectFoundMatch: (FoundRoadMatch) -> Unit,
  onSelectRecentQuery: (String) -> Unit,
  onDismiss: () -> Unit,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  showCloseButton: Boolean,
  modifier: Modifier = Modifier,
) {
  val c = hudColors()
  val pad = Modifier.padding(horizontal = HudSpace.lg)

  Column(
    modifier = modifier.fillMaxWidth().padding(bottom = HudSpace.sm),
    verticalArrangement = Arrangement.spacedBy(HudSpace.md),
  ) {
    LargeTitle(
      stringResource(R.string.action_search),
      trailing = if (showCloseButton) ({ SheetCloseButton("search_close_button", onDismiss) }) else null,
    )

    HudSearchField(
      value = uiState.searchQuery,
      onValueChange = onQueryChange,
      onSubmit = onExecuteSearch,
      modifier = pad,
    )

    // Scope selector: [On my road | Everywhere]
    Segmented(
      options = listOf(stringResource(R.string.search_scope_on_road), stringResource(R.string.search_scope_everywhere)),
      selectedIndex = if (uiState.searchScope == SearchScope.ON_MY_ROAD) 0 else 1,
      onSelect = { i ->
        if (i == 0) {
          TouchTelemetry.recordControlHandled("search_scope_on_road")
          onSelectScope(SearchScope.ON_MY_ROAD)
        } else {
          TouchTelemetry.recordControlHandled("search_scope_everywhere")
          onSelectScope(SearchScope.EVERYWHERE)
        }
      },
      modifier = pad.fillMaxWidth(),
      optionTags = listOf("search_scope_on_road", "search_scope_everywhere"),
    )

    // Subtle caution banner when vehicle is moving (> 8 km/h)
    if (uiState.showSearchSpeedCaution) {
      Row(
        modifier =
          pad
            .fillMaxWidth()
            .clip(HudShape.sm)
            .background(c.warning.copy(alpha = HudAlpha.subtle), HudShape.sm)
            .border(1.dp, c.warning.copy(alpha = HudAlpha.medium), HudShape.sm)
            .padding(horizontal = HudSpace.md, vertical = HudSpace.sm)
            .testTag("search_moving_caution"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HudSpace.sm),
      ) {
        Icon(HudIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(16.dp))
        HudText(stringResource(R.string.search_moving_caution), role = HudTextRole.FOOTNOTE, color = c.warning, maxLines = 3)
      }
    }

    // Recent-10 searches quick-access row when query is blank
    if (uiState.searchQuery.isBlank() && uiState.settings.recentSearches.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
        HudText(
          stringResource(R.string.search_recent_title),
          Modifier.padding(horizontal = HudSpace.lg),
          role = HudTextRole.FOOTNOTE,
          color = c.onSurfaceSecondary,
        )
        LazyRow(
          modifier = Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = HudSpace.lg),
          horizontalArrangement = Arrangement.spacedBy(HudSpace.sm),
        ) {
          itemsIndexed(uiState.settings.recentSearches) { idx, recent ->
            HudChip(
              text = recent,
              modifier = Modifier.testTag("recent_search_chip_$idx"),
              onClick = {
                TouchTelemetry.recordControlHandled("recent_search_chip_$idx")
                onSelectRecentQuery(recent)
              },
            )
          }
        }
      }
    }

    val showLocalHits = uiState.localFoundResults.isNotEmpty()
    val showRemoteHits = uiState.searchScope == SearchScope.EVERYWHERE && uiState.searchResults.isNotEmpty()

    if (uiState.isSearchingPlaces && !showLocalHits) {
      Box(modifier = Modifier.fillMaxWidth().padding(HudSpace.xl), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = c.accent)
      }
    } else if (!showLocalHits && !showRemoteHits) {
      SheetNote(
        when {
          uiState.searchQuery.isBlank() -> stringResource(R.string.search_empty)
          uiState.searchFailed && uiState.searchScope == SearchScope.EVERYWHERE -> stringResource(R.string.search_failed)
          else -> stringResource(R.string.search_no_results)
        },
      )
    } else {
      // "Did I pass it?": one glanceable answer for the best local hit.
      uiState.localFoundResults.firstOrNull()?.let { best ->
        SearchQuickAnswer(match = best, unitSystem = unitSystem, nameOrder = uiState.settings.nameOrder)
      }
      if (showRemoteHits && uiState.searchResultsOffline) {
        HudText(
          stringResource(R.string.offline_results_caption),
          pad.testTag("offline_results_caption"),
          role = HudTextRole.FOOTNOTE,
          color = c.onSurfaceSecondary,
          maxLines = 2,
        )
      }
      val localCount = if (showLocalHits) uiState.localFoundResults.size else 0
      val remoteCount = if (showRemoteHits) uiState.searchResults.size else 0
      Column(
        Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(rememberScrollState()).then(pad),
      ) {
        ListSection {
          if (showLocalHits) {
            uiState.localFoundResults.forEachIndexed { i, match ->
              key("local_${match.id}") {
                FoundRoadResultRow(match = match, unitSystem = unitSystem, onClick = { onSelectFoundMatch(match) })
                val ahead = match.alongRoadDistanceMeters
                if (match.relation == FoundRoadRelation.AHEAD && ahead != null && ahead > 0.0) {
                  val counting = LocalSideCounting.current
                  val label = inlineBilingualName(match.name, uiState.settings.nameOrder)
                  HudButton(
                    text = stringResource(R.string.count_from_here),
                    onClick = { counting.onSetAnchor(label, ahead) },
                    style = HudButtonStyle.PLAIN,
                    modifier = Modifier.padding(horizontal = HudSpace.sm).testTag("count_from_here_${match.id}"),
                  )
                }
                if (i < localCount - 1 || remoteCount > 0) SheetDivider()
              }
            }
          }
          if (showRemoteHits) {
            uiState.searchResults.forEachIndexed { i, place ->
              key("remote_${place.placeId}") {
                SearchResultRow(place = place, unitSystem = unitSystem, onClick = { onSelectPlace(place) })
                if (i < remoteCount - 1) SheetDivider()
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FoundRoadResultRow(
  match: FoundRoadMatch,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  onClick: () -> Unit,
) {
  val c = hudColors()
  val tag = "found_result_${match.id}"
  SheetRow(
    onClick = {
      TouchTelemetry.recordControlHandled(tag)
      onClick()
    },
    modifier = Modifier.testTag(tag),
  ) {
    PlaceIcon(match.isStreet, match.placeType, 28.dp)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
      BilingualNameStack(
        name = match.name,
        fallbackText = match.name.primaryText ?: match.name.ref ?: match.placeType,
        arabicFontSize = HudType.primaryName.fontSize,
        englishFontSize = HudType.primaryName.fontSize,
        arabicWeight = FontWeight.Bold,
        englishWeight = FontWeight.Bold,
        primaryColor = c.onSurface,
        secondaryColor = c.onSurfaceSecondary,
        maxLinesPerScript = 2,
      )
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
        FoundRelationBadge(relation = match.relation, distanceMeters = match.alongRoadDistanceMeters, unitSystem = unitSystem)
        EntryLegalityBadge(status = match.entryStatus)
      }
    }
    DistanceMetricColumn(
      distanceMeters = match.alongRoadDistanceMeters,
      distanceKind = match.distanceKind,
      unitSystem = unitSystem,
    )
  }
}

@Composable
private fun FoundRelationBadge(
  relation: FoundRoadRelation,
  distanceMeters: Double?,
  unitSystem: UnitSystem,
) {
  val label =
    when (relation) {
      FoundRoadRelation.AHEAD -> stringResource(R.string.relation_ahead)
      FoundRoadRelation.PARALLEL -> stringResource(R.string.relation_parallel)
      FoundRoadRelation.BEHIND -> {
        val dText = distanceMeters?.let { formatRoadDistance(it, unitSystem) } ?: ""
        if (dText.isNotEmpty()) stringResource(R.string.relation_behind_passed_format, dText)
        else stringResource(R.string.dir_behind)
      }
    }
  HudChip(
    text = label,
    status =
      when (relation) {
        FoundRoadRelation.AHEAD -> HudStatus.SELECTED
        FoundRoadRelation.PARALLEL -> HudStatus.NEUTRAL
        FoundRoadRelation.BEHIND -> HudStatus.WARNING
      },
  )
}

@Composable
private fun EntryLegalityBadge(status: EntryLegalityStatus) {
  val (label, hudStatus) =
    when (status) {
      EntryLegalityStatus.OPEN -> stringResource(R.string.entry_open) to HudStatus.SUCCESS
      EntryLegalityStatus.INDIRECT -> stringResource(R.string.entry_indirect) to HudStatus.WARNING
      EntryLegalityStatus.BLOCKED -> stringResource(R.string.entry_blocked) to HudStatus.DANGER
      EntryLegalityStatus.UNVERIFIED -> stringResource(R.string.entry_unverified) to HudStatus.NEUTRAL
    }
  HudChip(text = label, status = hudStatus)
}

@Composable
private fun SearchResultRow(
  place: SearchPlaceResult,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  onClick: () -> Unit,
) {
  val c = hudColors()
  val bilingual =
    BilingualName(
      arabic = place.nameAr?.takeIf { it.isNotBlank() },
      english = place.nameEn?.takeIf { it.isNotBlank() } ?: place.primaryName.takeIf { it != place.nameAr },
      ref = null,
    )
  val tag = "search_result_${place.placeId}"
  val haptics = rememberHudHaptics()

  SheetRow(
    onClick = {
      TouchTelemetry.recordControlHandled(tag)
      haptics.confirm()
      onClick()
    },
    modifier = Modifier.testTag(tag),
  ) {
    PlaceIcon(place.isStreet, place.placeType, 26.dp)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
      BilingualNameStack(
        name = bilingual,
        fallbackText = place.primaryName,
        arabicFontSize = HudType.primaryName.fontSize,
        englishFontSize = HudType.secondaryName.fontSize,
        primaryColor = c.onSurface,
        secondaryColor = c.onSurfaceSecondary,
        maxLinesPerScript = 2,
      )
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
        HudChip(text = place.placeType, status = HudStatus.SELECTED)
        if (!place.secondaryName.isNullOrBlank() && place.secondaryName != place.nameAr && place.secondaryName != place.nameEn) {
          HudText(place.secondaryName, role = HudTextRole.FOOTNOTE, color = c.onSurfaceSecondary, maxLines = 1)
        }
      }
    }
    DistanceMetricColumn(
      distanceMeters = place.distanceMeters,
      distanceKind = place.distanceKind,
      unitSystem = unitSystem,
    )
  }
}

@Composable
private fun DistanceMetricColumn(
  distanceMeters: Double?,
  distanceKind: DistanceKind,
  unitSystem: UnitSystem = UnitSystem.METRIC,
) {
  val c = hudColors()
  Column(horizontalAlignment = Alignment.End) {
    when (distanceKind) {
      DistanceKind.LOADING -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
      DistanceKind.UNAVAILABLE ->
        HudText(stringResource(R.string.distance_label_unavailable), role = HudTextRole.FOOTNOTE, color = c.warning, maxLines = 1)
      DistanceKind.ROAD_SHORTEST,
      DistanceKind.FASTEST_ROUTE, -> {
        val distVal =
          distanceMeters?.let { formatRoadDistance(it, unitSystem) }
            ?: stringResource(R.string.distance_label_unavailable)
        HudText(
          distVal,
          role = HudTextRole.CALLOUT,
          color = c.accent,
          weight = FontWeight.Bold,
          maxLines = 1,
          textAlign = TextAlign.End,
        )
        HudText(
          if (distanceKind == DistanceKind.ROAD_SHORTEST) stringResource(R.string.distance_label_road)
          else stringResource(R.string.distance_label_fastest),
          role = HudTextRole.FOOTNOTE,
          color = c.onSurfaceSecondary,
          maxLines = 1,
          textAlign = TextAlign.End,
        )
      }
    }
  }
}

@Composable
private fun distanceLabel(kind: DistanceKind, meters: Double?, unitSystem: UnitSystem): String =
  when (kind) {
    DistanceKind.ROAD_SHORTEST ->
      "${meters?.let { formatRoadDistance(it, unitSystem) } ?: ""} · ${stringResource(R.string.distance_label_road)}"
    DistanceKind.FASTEST_ROUTE ->
      "${meters?.let { formatRoadDistance(it, unitSystem) } ?: ""} · ${stringResource(R.string.distance_label_fastest)}"
    DistanceKind.UNAVAILABLE -> stringResource(R.string.distance_label_unavailable)
    DistanceKind.LOADING -> stringResource(R.string.status_loading_graph)
  }

@Composable
private fun RouteButton(
  isRouteActive: Boolean,
  isLoadingRoute: Boolean,
  onClick: () -> Unit,
  tag: String,
) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
    if (isLoadingRoute && isRouteActive) {
      CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = hudColors().accent)
    }
    HudButton(
      text = if (isRouteActive) stringResource(R.string.action_clear_route) else stringResource(R.string.action_route),
      onClick = onClick,
      style = if (isRouteActive) HudButtonStyle.FILLED else HudButtonStyle.TINTED,
      modifier = Modifier.testTag(tag),
    )
  }
}

/**
 * Small callout opened when tapping a saved pin or street on the map:
 * name, type, road distance, "Route" / "Clear route" button, and "Remove" button.
 */
@Composable
fun PinCalloutCard(
  pin: SavedPin,
  isRouteActive: Boolean,
  isLoadingRoute: Boolean,
  onToggleRoute: () -> Unit,
  onRemove: () -> Unit,
  onDismiss: () -> Unit,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  modifier: Modifier = Modifier,
) {
  val c = hudColors()
  HudCard(modifier = modifier.fillMaxWidth().testTag("pin_callout_card")) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HudSpace.md)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(HudSpace.sm),
      ) {
        PlaceIcon(pin.isStreet, pin.placeType, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
          BilingualNameStack(
            name = pin.toBilingualName(),
            fallbackText = pin.primaryName,
            arabicFontSize = HudType.secondaryName.fontSize,
            englishFontSize = HudType.subheadline.fontSize,
            primaryColor = c.onSurface,
            secondaryColor = c.onSurfaceSecondary,
            maxLinesPerScript = 2,
          )
          HudText(
            "${pin.placeType} · ${distanceLabel(pin.distanceKind, pin.distanceMeters, unitSystem)}",
            role = HudTextRole.FOOTNOTE,
            color = c.onSurfaceSecondary,
            maxLines = 2,
          )
        }
        SheetCloseButton("pin_callout_close_button", onDismiss)
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HudSpace.sm), verticalAlignment = Alignment.CenterVertically) {
        RouteButton(
          isRouteActive = isRouteActive,
          isLoadingRoute = isLoadingRoute,
          onClick = {
            TouchTelemetry.recordControlHandled("pin_callout_route_button")
            onToggleRoute()
          },
          tag = "pin_callout_route_button",
        )
        HudButton(
          text = stringResource(R.string.action_remove),
          onClick = {
            TouchTelemetry.recordControlHandled("pin_callout_remove_button")
            onRemove()
          },
          style = HudButtonStyle.TINTED,
          destructive = true,
          modifier = Modifier.testTag("pin_callout_remove_button"),
        )
      }
    }
  }
}

/**
 * Callout card shown when a user selects a street or place from "Find on my road" local search.
 * Shows exact along-road distance, relation (Ahead / Passed X ago / Parallel), entry legality, Overview & explicit Route.
 */
@Composable
fun FoundRoadCalloutCard(
  found: FoundRoadMatch,
  isRouteActive: Boolean,
  isLoadingRoute: Boolean,
  onOverview: () -> Unit,
  onToggleRoute: () -> Unit,
  onClear: () -> Unit,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  modifier: Modifier = Modifier,
) {
  val c = hudColors()
  HudCard(modifier = modifier.fillMaxWidth().testTag("found_road_callout")) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HudSpace.md)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(HudSpace.sm),
      ) {
        PlaceIcon(found.isStreet, found.placeType, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
          BilingualNameStack(
            name = found.name,
            fallbackText = found.name.primaryText ?: found.name.ref ?: found.placeType,
            arabicFontSize = HudType.secondaryName.fontSize,
            englishFontSize = HudType.subheadline.fontSize,
            primaryColor = c.onSurface,
            secondaryColor = c.onSurfaceSecondary,
            maxLinesPerScript = 2,
          )
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
            FoundRelationBadge(relation = found.relation, distanceMeters = found.alongRoadDistanceMeters, unitSystem = unitSystem)
            EntryLegalityBadge(status = found.entryStatus)
          }
          HudText(
            "${found.placeType} · ${distanceLabel(found.distanceKind, found.alongRoadDistanceMeters, unitSystem)}",
            role = HudTextRole.FOOTNOTE,
            color = c.onSurfaceSecondary,
            maxLines = 2,
          )
        }
        SheetCloseButton("found_callout_close_button", onClear)
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HudSpace.sm), verticalAlignment = Alignment.CenterVertically) {
        HudButton(
          text = stringResource(R.string.action_overview),
          onClick = {
            TouchTelemetry.recordControlHandled("found_callout_overview_button")
            onOverview()
          },
          style = HudButtonStyle.TINTED,
          modifier = Modifier.testTag("found_callout_overview_button"),
        )
        RouteButton(
          isRouteActive = isRouteActive,
          isLoadingRoute = isLoadingRoute,
          onClick = {
            TouchTelemetry.recordControlHandled("found_callout_route_button")
            onToggleRoute()
          },
          tag = "found_callout_route_button",
        )
      }
    }
  }
}

// ---------------------------------------------------------------- pins sheet

/**
 * Saved Pins list bottom sheet (AR/EN name, type, matrix road distance, Route toggle, Remove, Sort, Clear all).
 */
@Composable
fun PinsBottomSheet(
  pins: List<SavedPin>,
  sortOrder: PinSortOrder,
  activeRoutePinId: Long?,
  isLoadingRoute: Boolean,
  onToggleSort: () -> Unit,
  onFocusPin: (SavedPin) -> Unit,
  onToggleRoute: (Long) -> Unit,
  onRemovePin: (Long) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
  isLandscape: Boolean = false,
  maxSheetHeight: Dp = 420.dp,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  modifier: Modifier = Modifier,
) {
  if (isLandscape) {
    HudSurface(
      shape = HudShape.lg,
      modifier =
        modifier
          .widthIn(max = 560.dp)
          .fillMaxWidth()
          .heightIn(max = maxSheetHeight)
          .testTag("pins_anchored_sheet"),
    ) {
      PinsSheetContent(
        pins = pins,
        sortOrder = sortOrder,
        activeRoutePinId = activeRoutePinId,
        isLoadingRoute = isLoadingRoute,
        onToggleSort = onToggleSort,
        onFocusPin = onFocusPin,
        onToggleRoute = onToggleRoute,
        onRemovePin = onRemovePin,
        onClearAll = onClearAll,
        onDismiss = onDismiss,
        unitSystem = unitSystem,
        showCloseButton = true,
      )
    }
  } else {
    var detent by rememberSaveable { mutableStateOf(SheetDetent.LARGE) }
    HudSheet(
      detent = detent,
      onDetentChange = { detent = it },
      modal = true,
      onDismiss = onDismiss,
    ) {
      PinsSheetContent(
        pins = pins,
        sortOrder = sortOrder,
        activeRoutePinId = activeRoutePinId,
        isLoadingRoute = isLoadingRoute,
        onToggleSort = onToggleSort,
        onFocusPin = onFocusPin,
        onToggleRoute = onToggleRoute,
        onRemovePin = onRemovePin,
        onClearAll = onClearAll,
        onDismiss = onDismiss,
        unitSystem = unitSystem,
        showCloseButton = true,
        modifier = Modifier.navigationBarsPadding(),
      )
    }
  }
}

@Composable
private fun PinsSheetContent(
  pins: List<SavedPin>,
  sortOrder: PinSortOrder,
  activeRoutePinId: Long?,
  isLoadingRoute: Boolean,
  onToggleSort: () -> Unit,
  onFocusPin: (SavedPin) -> Unit,
  onToggleRoute: (Long) -> Unit,
  onRemovePin: (Long) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
  unitSystem: UnitSystem = UnitSystem.METRIC,
  showCloseButton: Boolean,
  modifier: Modifier = Modifier,
) {
  val c = hudColors()
  val pad = Modifier.padding(horizontal = HudSpace.lg)

  Column(
    modifier = modifier.fillMaxWidth().padding(bottom = HudSpace.sm).testTag("pins_bottom_sheet"),
    verticalArrangement = Arrangement.spacedBy(HudSpace.md),
  ) {
    LargeTitle(
      "${stringResource(R.string.pins_title)} (${pins.size})",
      trailing = if (showCloseButton) ({ SheetCloseButton("pins_close_button", onDismiss) }) else null,
    )

    Row(pad.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      HudChip(
        text =
          if (sortOrder == PinSortOrder.NEAREST) stringResource(R.string.pins_sort_nearest)
          else stringResource(R.string.pins_sort_newest),
        status = HudStatus.SELECTED,
        modifier = Modifier.testTag("pins_sort_toggle"),
        onClick = {
          TouchTelemetry.recordControlHandled("pins_sort_toggle")
          onToggleSort()
        },
      )
    }

    if (pins.isEmpty()) {
      SheetNote(stringResource(R.string.pins_empty))
    } else {
      Column(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState()).then(pad)) {
        ListSection {
          pins.forEachIndexed { index, pin ->
            key(pin.id) {
              val routeActive = activeRoutePinId == pin.id
              val rowTag = "pin_row_${pin.id}"
              SheetRow(
                onClick = {
                  TouchTelemetry.recordControlHandled(rowTag)
                  onFocusPin(pin)
                },
                modifier = Modifier.testTag(rowTag),
                chevron = false,
              ) {
                PlaceIcon(pin.isStreet, pin.placeType, 24.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HudSpace.xs)) {
                  BilingualNameStack(
                    name = pin.toBilingualName(),
                    fallbackText = pin.primaryName,
                    arabicFontSize = HudType.secondaryName.fontSize,
                    englishFontSize = HudType.subheadline.fontSize,
                    primaryColor = c.onSurface,
                    secondaryColor = c.onSurfaceSecondary,
                    maxLinesPerScript = 2,
                  )
                  HudChip(text = pin.placeType, status = HudStatus.SELECTED)
                }
                DistanceMetricColumn(
                  distanceMeters = pin.distanceMeters,
                  distanceKind = pin.distanceKind,
                  unitSystem = unitSystem,
                )
              }
              Row(
                Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg),
                horizontalArrangement = Arrangement.spacedBy(HudSpace.sm, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                RouteButton(
                  isRouteActive = routeActive,
                  isLoadingRoute = isLoadingRoute,
                  onClick = {
                    TouchTelemetry.recordControlHandled("pin_row_route_${pin.id}")
                    onToggleRoute(pin.id)
                  },
                  tag = "pin_row_route_${pin.id}",
                )
                HudIconButton(
                  icon = HudIcons.Delete,
                  contentDescription = stringResource(R.string.action_remove),
                  onClick = {
                    TouchTelemetry.recordControlHandled("pin_row_remove_${pin.id}")
                    onRemovePin(pin.id)
                  },
                  modifier = Modifier.testTag("pin_row_remove_${pin.id}"),
                )
              }
              if (index < pins.size - 1) SheetDivider()
            }
          }
        }
      }

      HudButton(
        text = stringResource(R.string.pins_clear_all),
        onClick = {
          TouchTelemetry.recordControlHandled("pins_clear_all_button")
          onClearAll()
        },
        style = HudButtonStyle.TINTED,
        destructive = true,
        modifier = pad.fillMaxWidth().testTag("pins_clear_all_button"),
      )
    }
  }
}

@Composable
private fun SearchQuickAnswer(
  match: FoundRoadMatch,
  unitSystem: UnitSystem,
  nameOrder: NameOrder,
) {
  val c = hudColors()
  val name = inlineBilingualName(match.name, nameOrder)
  val dist = match.alongRoadDistanceMeters?.let { formatRoadDistance(kotlin.math.abs(it), unitSystem) }
  val ordinals = LocalSideCounting.current.ordinals
  val sideLabel =
    if (match.relation == FoundRoadRelation.AHEAD && match.alongRoadDistanceMeters != null) {
      val d = match.alongRoadDistanceMeters
      val right = ordinals.ordinalFor(com.example.data.model.RelativeDirection.RIGHT, match.name, d)
      val left = ordinals.ordinalFor(com.example.data.model.RelativeDirection.LEFT, match.name, d)
      when {
        right != null -> stringResource(R.string.side_ordinal_right, right)
        left != null -> stringResource(R.string.side_ordinal_left, left)
        else -> null
      }
    } else {
      null
    }
  val text =
    when {
      match.relation == FoundRoadRelation.BEHIND && dist != null -> stringResource(R.string.search_answer_passed, name, dist)
      match.relation == FoundRoadRelation.AHEAD && dist != null && sideLabel != null ->
        stringResource(R.string.search_answer_ahead_side, name, dist, sideLabel)
      match.relation == FoundRoadRelation.AHEAD && dist != null -> stringResource(R.string.search_answer_ahead, name, dist)
      match.relation == FoundRoadRelation.PARALLEL -> stringResource(R.string.search_answer_parallel, name)
      else -> return
    }
  val passed = match.relation == FoundRoadRelation.BEHIND
  HudText(
    text,
    Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg).testTag("search_quick_answer"),
    role = HudTextRole.HEADLINE,
    color = if (passed) c.danger else c.accent,
    maxLines = 3,
  )
}
