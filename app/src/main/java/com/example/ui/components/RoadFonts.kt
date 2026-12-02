package com.example.ui.components

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.example.R

/** Bold Noto Sans Arabic (same family as the HUD) for bitmap/canvas text; falls back to the system bold. */
internal object RoadFonts {
  @Volatile private var cached: Typeface? = null

  fun bold(context: Context): Typeface =
    cached
      ?: run {
        val base = runCatching { ResourcesCompat.getFont(context.applicationContext, R.font.noto_sans_arabic) }.getOrNull()
        (if (base != null) Typeface.create(base, Typeface.BOLD) else Typeface.DEFAULT_BOLD).also { cached = it }
      }
}
