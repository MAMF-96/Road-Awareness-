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

@Composable
internal fun FoundTargetOffScreenIndicator(
  found: FoundRoadMatch,
  unitSystem: com.example.data.model.UnitSystem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = rememberPressHapticInteractionSource()
  val distText =
    found.alongRoadDistanceMeters?.let { formatRoadDistance(it, unitSystem) }
      ?: stringResource(R.string.found_match_badge)
  FilledTonalButton(
    onClick = {
      TouchTelemetry.recordControlHandled("offscreen_found_indicator")
      onClick()
    },
    interactionSource = interactionSource,
    colors =
      ButtonDefaults.filledTonalButtonColors(
        containerColor = RoadColors.PinPurple,
        contentColor = Color.White,
      ),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("offscreen_found_indicator"),
  ) {
    Row(
      modifier = Modifier.innerPressScale(interactionSource),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Map,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = stringResource(R.string.found_target_offscreen_format, distText),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
  }
}

/** Fix Pass 4: OSM attribution as a tiny "i" icon inside the bottom row. */
@Composable
internal fun AttributionInfoIcon(onClick: () -> Unit) {
  IconButton(
    onClick = {
      TouchTelemetry.recordControlHandled("map_attribution_button")
      onClick()
    },
    modifier = Modifier.size(36.dp).testTag("map_attribution_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.Info,
      contentDescription = stringResource(R.string.map_attribution_info),
      tint = Color.White.copy(alpha = 0.85f),
      modifier = Modifier.size(20.dp),
    )
  }
}

@Composable
private fun MapAttributionChip(
  narrow: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val currentGlass = LocalGlassConfig.current
  val darkChipGlass = remember(currentGlass) { currentGlass.copy(isDark = true) }
  val interaction = rememberPressHapticInteractionSource()
  val pressed by interaction.collectIsPressedAsState()

  Button(
    onClick = {
      TouchTelemetry.recordControlHandled("map_attribution_button")
      onClick()
    },
    interactionSource = interaction,
    shape = RoundedCornerShape(14.dp),
    colors =
      ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = RoadColors.DarkTextSecondary,
      ),
    elevation = null,
    contentPadding = PaddingValues(0.dp),
    modifier =
      modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .testTag("map_attribution_button"),
  ) {
    CompositionLocalProvider(LocalGlassConfig provides darkChipGlass) {
      GlassSurface(
        shape = RoundedCornerShape(14.dp),
        isLighterInner = true,
        withShadow = false,
        tintOverlay = if (pressed) Color.White.copy(alpha = 0.14f) else Color.Transparent,
        modifier = Modifier.innerPressScale(interaction),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Info,
            contentDescription = stringResource(R.string.attribution_content_desc),
            tint = RoadColors.DarkTextSecondary,
            modifier = Modifier.size(11.dp),
          )
          Text(
            text = stringResource(R.string.attribution_compact),
            color = RoadColors.DarkTextSecondary,
            fontSize = if (narrow) 8.5.sp else 9.5.sp,
            lineHeight = if (narrow) 10.sp else 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = if (narrow) 2 else 1,
          )
        }
      }
    }
  }
}
