package com.example.ui.ds.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.ui.ds.HudMotion
import com.example.ui.ds.HudShape
import com.example.ui.ds.HudSpace
import com.example.ui.ds.LocalHudSizeClass
import com.example.ui.ds.LocalHudWindow
import com.example.ui.ds.minTouch

/**
 * Detent sheet. Place it in a Box that fills the screen area it may cover.
 *
 * - bottom placement (phone / portrait): height follows [detent]; drag the grabber to move between detents.
 * - side placement (tablet / car landscape, see [sheetOnSide]): docks to the end edge at [sidePanelWidthDp]; detents ignored.
 * - [modal] false = docked: touches outside the sheet reach what is underneath. true = outside touches are swallowed
 *   and call [onDismiss]; [scrim] dims the background.
 * - [lockedWhileDriving] caps to SMALL and disables input components inside (see [LocalHudInputsLocked]).
 */
@Composable
fun HudSheet(
  detent: SheetDetent,
  onDetentChange: (SheetDetent) -> Unit,
  modifier: Modifier = Modifier,
  modal: Boolean = false,
  scrim: Boolean = modal,
  onDismiss: (() -> Unit)? = null,
  lockedWhileDriving: Boolean = false,
  material: HudMaterialKind = HudMaterialKind.AUTO,
  /** Applied to the sheet surface itself (testTag, onGloballyPositioned); [modifier] sits on the full-size container. */
  sheetModifier: Modifier = Modifier,
  /** Side placement only: true docks to the left edge, false to the right, null (default) to the layout end edge. */
  dockLeft: Boolean? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  val window = LocalHudWindow.current
  val sc = LocalHudSizeClass.current
  val side = sheetOnSide(window)
  val allowed = allowedDetents(lockedWhileDriving)
  val effective = if (detent in allowed) detent else allowed.last()

  BoxWithConstraints(modifier.fillMaxSize()) {
    if (modal) {
      Box(
        Modifier.fillMaxSize()
          .then(if (scrim) Modifier.background(HudScrim) else Modifier)
          .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss?.invoke() },
      )
    }
    CompositionLocalProvider(LocalHudInputsLocked provides lockedWhileDriving) {
      if (side) {
        HudSurface(
          Modifier.align(when (dockLeft) { true -> AbsoluteAlignment.CenterLeft; false -> AbsoluteAlignment.CenterRight; null -> Alignment.CenterEnd }).width(sidePanelWidthDp(window).dp).fillMaxHeight().padding(HudSpace.sm).then(sheetModifier),
          HudShape.lg,
          material,
        ) {
          Column(Modifier.fillMaxSize().padding(HudSpace.lg), content = content)
        }
      } else {
        var drag by remember { mutableStateOf<Float?>(null) }
        val heightPx = with(LocalDensity.current) { maxHeight.toPx() }
        val target = drag ?: effective.fraction
        val frac by animateFloatAsState(
          target,
          // follow the finger exactly while dragging; otherwise short, none in car mode
          tween(if (drag != null) 0 else hudDurationMs(HudMotion.maxDurationMs, sc)),
          label = "sheetFraction",
        )
        val top = HudShape.lg.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)
        HudSurface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(maxHeight * frac).then(sheetModifier), top, material) {
          Column(Modifier.fillMaxSize()) {
            Box(
              Modifier.fillMaxWidth().height(sc.minTouch).draggable(
                orientation = Orientation.Vertical,
                enabled = allowed.size > 1 || onDismiss != null,
                state = rememberDraggableState { dy ->
                  drag = dragFraction(drag ?: effective.fraction, -dy / heightPx, allowed)
                },
                onDragStopped = { velocityPx ->
                  val f = drag ?: effective.fraction
                  val v = -velocityPx / heightPx
                  drag = null
                  val snapped = snapDetent(f, v, allowed)
                  if (onDismiss != null && effective == allowed.first() && velocityPx > DISMISS_FLING_PX_PER_SEC) onDismiss()
                  else onDetentChange(snapped)
                },
              ),
              contentAlignment = Alignment.Center,
            ) {
              Box(
                Modifier.width(sc.minTouch).height(HudSpace.xs)
                  .background(hudColors().onSurfaceTertiary, HudShape.pill),
              )
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = HudSpace.lg), content = content)
          }
        }
      }
    }
  }
}

private const val DISMISS_FLING_PX_PER_SEC = 1500f
