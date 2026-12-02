package com.example.util

import android.app.ActivityManager
import android.content.Context

/** Low-end detection for cheap head units/tablets (1-2 GB RAM). Computed once per process. */
object DeviceClass {
  private const val LOW_MEMORY_CLASS_MB = 192
  private const val LOW_TOTAL_RAM_BYTES = 3L * 1024 * 1024 * 1024

  @Volatile private var cached: Boolean? = null

  fun isLowEnd(context: Context): Boolean =
    cached ?: compute(context.applicationContext).also { cached = it }

  private fun compute(context: Context): Boolean = runCatching {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val total = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    am.isLowRamDevice || am.memoryClass <= LOW_MEMORY_CLASS_MB || total in 1 until LOW_TOTAL_RAM_BYTES
  }.getOrDefault(false)
}
