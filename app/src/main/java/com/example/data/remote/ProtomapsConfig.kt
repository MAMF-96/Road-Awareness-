package com.example.data.remote

import java.io.File

/** URL builders for Protomaps. The API key is only ever passed in, never stored in code. */
object ProtomapsConfig {
  const val TILES_MAX_ZOOM = 15
  const val GLYPHS_URL = "https://protomaps.github.io/basemaps-assets/fonts/{fontstack}/{range}.pbf"

  fun tileUrlTemplate(apiKey: String): String =
    "https://api.protomaps.com/tiles/v4/{z}/{x}/{y}.mvt?key=$apiKey"

  /** Hosted style. Unverified (host was unreachable when written); failure falls back to the in-code style. */
  fun hostedStyleUrl(isDark: Boolean, lang: String, apiKey: String): String =
    "https://api.protomaps.com/styles/v5/${if (isDark) "dark" else "light"}/$lang.json?key=$apiKey"

  fun pmtilesUrl(path: String): String = "pmtiles://file://$path"

  fun importFile(filesDir: File): File = File(File(filesDir, "protomaps"), "import.pmtiles")

  /** Hides the key in anything shown or logged. */
  fun redact(url: String): String = url.replace(Regex("([?&]key=)[^&]*"), "$1***")
}
