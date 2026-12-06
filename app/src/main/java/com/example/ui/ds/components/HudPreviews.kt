package com.example.ui.ds.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.example.ui.ds.HudSpace
import com.example.ui.ds.HudWindow
import com.example.ui.ds.ProvideHudWindow
import com.example.ui.theme.GlassRenderConfig
import com.example.ui.theme.LocalGlassConfig

@Composable
private fun PreviewHost(window: HudWindow, dark: Boolean, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalGlassConfig provides GlassRenderConfig(isDark = dark, isMapDark = dark)) {
    ProvideHudWindow(window) {
      Box(Modifier.fillMaxSize().background(hudColors().surface)) { content() }
    }
  }
}

@Composable
private fun Gallery() {
  var seg by remember { mutableStateOf(0) }
  var sw by remember { mutableStateOf(true) }
  var slider by remember { mutableStateOf(0.4f) }
  Column(Modifier.padding(HudSpace.lg), verticalArrangement = Arrangement.spacedBy(HudSpace.md)) {
    LargeTitle("Settings", trailing = { HudIconButton(Icons.Filled.Settings, "Settings", {}, tinted = true) })
    HudCard { BilingualName(ar = "شارع الملك فهد", en = "King Fahd Road") }
    Row(horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
      HudChip("Neutral")
      HudChip("Selected", status = HudStatus.SELECTED)
      HudChip("Blocked", status = HudStatus.DANGER)
      HudChip("Slow", status = HudStatus.WARNING)
      HudChip("Clear", status = HudStatus.SUCCESS)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
      HudButton("Filled", {})
      HudButton("Tinted", {}, style = HudButtonStyle.TINTED)
      HudButton("Plain", {}, style = HudButtonStyle.PLAIN)
    }
    Segmented(listOf("Map", "List", "Both"), seg, { seg = it })
    ListSection(header = "General", footer = "Footer text") {
      ListRow("Sound", switchChecked = sw, onSwitchChange = { sw = it })
      ListRow("Language", value = "English", chevron = true, onClick = {})
      ListRow("Version", subtitle = "Build info", divider = false)
    }
    HudSlider(slider, { slider = it }, "${(slider * 100).toInt()}%")
    Callout("Checkpoint", subtitle = "400 m", status = HudStatus.WARNING)
    HudToast("Route updated", actionLabel = "Undo", onAction = {})
  }
}

@Preview(name = "phone light", widthDp = 400, heightDp = 800, showBackground = true)
@Composable
private fun PhoneLight() = PreviewHost(HudWindow(400, 800), dark = false) { Gallery() }

@Preview(name = "phone dark", widthDp = 400, heightDp = 800, showBackground = true)
@Composable
private fun PhoneDark() = PreviewHost(HudWindow(400, 800), dark = true) { Gallery() }

@Preview(name = "tablet", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable
private fun Tablet() = PreviewHost(HudWindow(800, 1280), dark = true) { Gallery() }

@Preview(name = "car 1280x720", widthDp = 1280, heightDp = 720, showBackground = true)
@Composable
private fun Car() =
  PreviewHost(HudWindow(1280, 720), dark = true) {
    var d by remember { mutableStateOf(SheetDetent.MEDIUM) }
    Gallery()
    HudSheet(d, { d = it }) { HudText("Side panel sheet") }
  }

@Preview(name = "sheet phone", widthDp = 400, heightDp = 800, showBackground = true)
@Composable
private fun SheetPhone() =
  PreviewHost(HudWindow(400, 800), dark = false) {
    var d by remember { mutableStateOf(SheetDetent.MEDIUM) }
    HudSheet(d, { d = it }, modal = true) { HudText("Bottom sheet") }
  }
