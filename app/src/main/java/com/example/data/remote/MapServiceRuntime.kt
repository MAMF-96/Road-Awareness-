package com.example.data.remote

import android.content.Context
import com.example.data.model.MapService
import com.example.util.CrashDiagnostics
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pure service / fallback choice, unit-tested. */
object MapServicePolicy {
  fun protomapsDisplayAvailable(apiKey: String, hasFile: Boolean): Boolean = hasFile || apiKey.isNotBlank()

  /** Road tiles cannot be read from a .pmtiles file (no reader), so only the online key counts. */
  fun protomapsRoadsAvailable(apiKey: String): Boolean = apiKey.isNotBlank()

  /** Selected service unless it is unavailable or failed this session; then the other one. Both bad -> OpenFreeMap. */
  fun choose(
    selected: MapService,
    selectedAvailable: Boolean,
    failed: Set<MapService>,
    otherAvailable: Boolean = true,
  ): MapService {
    val other = if (selected == MapService.PROTOMAPS) MapService.OPENFREEMAP else MapService.PROTOMAPS
    if (selectedAvailable && selected !in failed) return selected
    if (otherAvailable && other !in failed) return other
    return MapService.OPENFREEMAP
  }

  /** Full decision for one purpose (display or roads) given whether Protomaps is usable for it. */
  fun effective(selected: MapService, protomapsAvailable: Boolean, failed: Set<MapService>): MapService =
    choose(
      selected = selected,
      selectedAvailable = selected == MapService.OPENFREEMAP || protomapsAvailable,
      failed = failed,
      otherAvailable = selected == MapService.PROTOMAPS || protomapsAvailable,
    )
}

/** Process-wide holder of the map-service settings plus this session's failure set. */
object MapServiceRuntime {
  data class State(
    val selected: MapService = MapService.OPENFREEMAP,
    val apiKey: String = "",
    val pmtilesPath: String? = null,
    val failed: Set<MapService> = emptySet(),
    val notice: String? = null,
  ) {
    val display: MapService
      get() = MapServicePolicy.effective(selected, MapServicePolicy.protomapsDisplayAvailable(apiKey, pmtilesPath != null), failed)
    val roads: MapService
      get() = MapServicePolicy.effective(selected, MapServicePolicy.protomapsRoadsAvailable(apiKey), failed)
  }

  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state.asStateFlow()
  @Volatile private var appContext: Context? = null

  fun displayService(): MapService = _state.value.display
  fun roadService(): MapService = _state.value.roads

  /** Called when settings change; a changed choice, key or file gives the services a fresh chance. */
  fun update(context: Context, selected: MapService, apiKey: String, pmtilesFile: File?) {
    appContext = context.applicationContext
    val path = pmtilesFile?.takeIf { it.isFile && it.length() > 0L }?.absolutePath
    val key = apiKey.trim()
    val old = _state.value
    if (old.selected == selected && old.apiKey == key && old.pmtilesPath == path) return
    _state.value = State(selected = selected, apiKey = key, pmtilesPath = path)
  }

  /** Marks [service] failed for this session and logs it. Returns true when the effective display or road service changed. */
  fun reportFailure(service: MapService, reason: String): Boolean {
    val before = _state.value
    if (service in before.failed) return false
    // No network (tunnel, airplane mode) is not the service's fault; don't stick the session on the other one.
    if (!hasInternet()) return false
    val next = before.copy(failed = before.failed + service)
    val msg = "Map service $service failed ($reason); using ${next.display}"
    _state.value = next.copy(notice = msg)
    appContext?.let { CrashDiagnostics.recordNonFatal(it, IOException(msg)) }
    return next.display != before.display || next.roads != before.roads
  }

  private fun hasInternet(): Boolean {
    val ctx = appContext ?: return true
    return try {
      val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
      val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
      caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
      true
    }
  }
}
