package com.example.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.BuildConfig

/**
 * Developer tools: always on in debug builds; in release (Play tester) builds they unlock by tapping
 * the version in Settings 7 times and entering the password. Kept on the device until locked again.
 */
object DevMode {
  private const val PREFS_NAME = "road_awareness_dev_mode"
  private const val KEY_UNLOCKED = "unlocked"

  // shortcut: a fixed password inside the APK only hides the tools from casual users; it is not security.
  private const val PASSWORD = "1996"
  const val TAPS_TO_UNLOCK = 7

  var unlocked by mutableStateOf(false)
    private set

  /** Read from Compose (recomposes on change) and from plain code alike. */
  val isOn: Boolean
    get() = BuildConfig.DEBUG || unlocked

  fun init(context: Context) {
    unlocked = runCatching { prefs(context).getBoolean(KEY_UNLOCKED, false) }.getOrDefault(false)
  }

  /** Returns true when the password is right; the tools stay on until [lock]. */
  fun tryUnlock(context: Context, password: String): Boolean {
    if (!isPasswordCorrect(password)) return false
    unlocked = true
    runCatching { prefs(context).edit().putBoolean(KEY_UNLOCKED, true).apply() }
    return true
  }

  fun lock(context: Context) {
    unlocked = false
    runCatching { prefs(context).edit().putBoolean(KEY_UNLOCKED, false).apply() }
  }

  fun isPasswordCorrect(password: String): Boolean = password.trim() == PASSWORD

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
