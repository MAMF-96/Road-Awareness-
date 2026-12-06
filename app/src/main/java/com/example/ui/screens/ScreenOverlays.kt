package com.example.ui.screens

import com.example.util.DevMode
import android.Manifest
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.model.ChaseCameraDistance
import com.example.data.model.DeveloperOrientation
import com.example.data.model.FeatureCensusEntry
import com.example.data.model.FoundRoadMatch
import com.example.data.model.GeoPoint
import com.example.data.model.LadderOrder
import com.example.data.model.LadderTextSize
import com.example.data.model.LandscapePanelSide
import com.example.data.model.NameOrder
import com.example.data.model.PanelStyle
import com.example.data.model.QualitySetting
import com.example.data.model.SavedPin
import com.example.data.model.SearchPlaceResult
import com.example.data.model.SearchScope
import com.example.data.model.TestSpot
import com.example.data.model.ThemePreference
import com.example.data.model.TravelMode
import com.example.data.model.UnitPreference
import com.example.ui.FrameQualityMonitorEffect
import com.example.ui.InspectorSheetDetent
import com.example.ui.RoadAwarenessViewModel
import com.example.ui.RoadHudUiState
import com.example.ui.components.CompactModeSegmentedControl
import com.example.ui.components.DebugTouchRingsOverlay
import com.example.ui.components.FloatingActionPill
import com.example.ui.components.FloatingTripsButton
import com.example.ui.components.FloatingPinsButton
import com.example.ui.components.FloatingStatusChipsStrip
import com.example.ui.components.OnboardingOverlay
import com.example.ui.components.FoundRoadCalloutCard
import com.example.ui.components.GraphInspectorBottomSheet
import com.example.ui.components.IllustrationPanel
import com.example.ui.components.LocalNameOrder
import com.example.ui.components.MapLibreHudView
import com.example.ui.components.AreaExitsCard
import com.example.ui.components.TripDetailPanel
import com.example.ui.components.MapServiceActions
import com.example.ui.components.TripHistorySheet
import com.example.ui.components.PinCalloutCard
import com.example.ui.components.PinsBottomSheet
import com.example.ui.components.SearchBottomSheet
import com.example.ui.components.SettingsBottomSheet
import com.example.ui.components.TouchTelemetry
import com.example.ui.components.TuneCameraSheet
import com.example.ui.ds.components.HudToast
import com.example.ui.components.WholeRoadSheet
import com.example.ui.components.formatRoadDistance
import com.example.ui.components.innerPressScale
import com.example.ui.components.rememberPressHapticInteractionSource
import com.example.ui.theme.GlassRenderConfig
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalGlassConfig
import com.example.ui.theme.LocalRoadColors
import com.example.ui.theme.RoadColors
import com.example.ui.theme.isSystemReduceTransparencyEnabled
import com.example.ui.theme.resolveIsMapDark
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Info

/** Trip history list, viewed-trip panel and area-exits card (moved verbatim from RoadAwarenessScreenContent; z-order kept by call position). */
@Composable
internal fun BoxScope.ScreenTripAndAreaOverlays(
  uiState: RoadHudUiState,
  isLandscape: Boolean,
  totalHeight: Dp,
  onViewTrip: (com.example.data.local.TripRecord) -> Unit,
  onClearTripHistory: () -> Unit,
  onOpenTripHistory: (Boolean) -> Unit,
  onCloseTripView: (Boolean) -> Unit,
  onDeleteTrip: (Long) -> Unit,
  onAreaRadius: (Int) -> Unit,
  onAreaSelectExit: (Int?) -> Unit,
  onAreaSelectSpot: (Int?) -> Unit,
  onAreaSearch: (String) -> Unit,
  onAreaPickPlace: (com.example.data.model.SearchPlaceResult) -> Unit,
  onAreaDrawStart: () -> Unit,
  onAreaDrawUndo: () -> Unit,
  onAreaDrawClear: () -> Unit,
  onAreaDrawAnalyze: () -> Unit,
  onCloseArea: () -> Unit,
  onAreaSheetTop: (Float) -> Unit = {},
) {
  // Trip history screen (list), then one trip drawn on the map with its detail panel.
  if (uiState.isTripHistoryOpen) {
    TripHistorySheet(
      trips = uiState.trips,
      unitSystem = uiState.effectiveUnitSystem,
      isLandscape = isLandscape,
      maxSheetHeight = (totalHeight * 0.85f).coerceAtLeast(200.dp),
      onOpenTrip = onViewTrip,
      onClearAll = onClearTripHistory,
      onDismiss = { onOpenTripHistory(false) },
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
          .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
    )
  }
  uiState.viewedTrip?.let { trip ->
    TripDetailPanel(
      trip = trip,
      unitSystem = uiState.effectiveUnitSystem,
      maxHeight = totalHeight * 0.42f,
      onBack = { onCloseTripView(true) },
      onDelete = { onDeleteTrip(trip.id) },
      onClose = { onCloseTripView(false) },
      modifier =
        Modifier
          .align(Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
          .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
          .widthIn(max = 600.dp),
    )
  }

  uiState.areaExits?.let { area ->
    AreaExitsCard(
      state = area,
      nameOrder = uiState.settings.nameOrder,
      unitSystem = uiState.effectiveUnitSystem,
      totalHeight = totalHeight,
      isLandscape = isLandscape,
      onRadius = onAreaRadius,
      onSelectExit = onAreaSelectExit,
      onSelectSpot = onAreaSelectSpot,
      onSearch = onAreaSearch,
      onPickPlace = onAreaPickPlace,
      onDrawStart = onAreaDrawStart,
      onDrawUndo = onAreaDrawUndo,
      onDrawClear = onAreaDrawClear,
      onDrawAnalyze = onAreaDrawAnalyze,
      onClose = onCloseArea,
      modifier =
        Modifier
          .align(if (isLandscape) Alignment.BottomEnd else Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
          .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
          .widthIn(max = if (isLandscape) 420.dp else 600.dp)
          .onGloballyPositioned { onAreaSheetTop(it.boundsInRoot().top) },
    )
  }
}

/**
 * Snackbar state (queue, durations, action result) drawn as a ds toast capsule.
 * The SnackbarHost keeps timing the toast, so repeated identical messages and the offline "settings" action keep working.
 */
@Composable
internal fun ScreenToastHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
  SnackbarHost(hostState = hostState, modifier = modifier) { data ->
    val action = data.visuals.actionLabel
    HudToast(
      message = data.visuals.message,
      actionLabel = action,
      onAction = if (action != null) ({ data.performAction() }) else null,
    )
  }
}

/**
 * Search and Pins sheets. Portrait mounts them as modal ds sheets (no modifier needed); landscape passes the
 * anchored placement over the free map area plus [maxSheetHeight]. Both branches used to be copied in RoadAwarenessScreen.
 */
@Composable
internal fun ScreenSearchAndPinsSheets(
  uiState: RoadHudUiState,
  isLandscape: Boolean,
  onSearchQueryChange: (String) -> Unit,
  onExecuteSearch: () -> Unit,
  onSelectPlace: (SearchPlaceResult) -> Unit,
  onSearchScopeChange: (SearchScope) -> Unit,
  onSelectFoundMatch: (FoundRoadMatch) -> Unit,
  onSelectRecentQuery: (String) -> Unit,
  onOpenSearch: (Boolean) -> Unit,
  onTogglePinSort: () -> Unit,
  onFocusPin: (SavedPin) -> Unit,
  onTogglePinRoute: (Long) -> Unit,
  onRemovePin: (Long) -> Unit,
  onClearAllPins: () -> Unit,
  onOpenPins: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  maxSheetHeight: Dp = 420.dp,
) {
  if (uiState.isSearchOpen) {
    SearchBottomSheet(
      uiState = uiState,
      onQueryChange = onSearchQueryChange,
      onExecuteSearch = onExecuteSearch,
      onSelectPlace = onSelectPlace,
      onSelectScope = onSearchScopeChange,
      onSelectFoundMatch = onSelectFoundMatch,
      onSelectRecentQuery = onSelectRecentQuery,
      onDismiss = { onOpenSearch(false) },
      isLandscape = isLandscape,
      maxSheetHeight = maxSheetHeight,
      modifier = modifier,
    )
  }
  if (uiState.isPinsSheetOpen) {
    PinsBottomSheet(
      pins = uiState.savedPins,
      sortOrder = uiState.pinSortOrder,
      activeRoutePinId = uiState.activeRoutePinId,
      isLoadingRoute = uiState.isLoadingRoute,
      onToggleSort = onTogglePinSort,
      onFocusPin = onFocusPin,
      onToggleRoute = onTogglePinRoute,
      onRemovePin = onRemovePin,
      onClearAll = onClearAllPins,
      onDismiss = { onOpenPins(false) },
      isLandscape = isLandscape,
      maxSheetHeight = maxSheetHeight,
      unitSystem = uiState.effectiveUnitSystem,
      modifier = modifier,
    )
  }
}
