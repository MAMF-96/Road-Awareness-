package com.example.data.offline

import android.content.Context
import android.util.Log
import com.example.config.AppConfig
import com.example.data.remote.GeoBbox
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import org.maplibre.android.offline.OfflineRegion as MlOfflineRegion
import org.maplibre.android.offline.OfflineRegionStatus as MlOfflineRegionStatus

/**
 * Map-display half of an offline area. An interface so Robolectric tests never touch native MapLibre.
 * Every method must be called on the main thread; every callback arrives on the main thread.
 */
interface OfflineMapDownloader {
  /**
   * Creates and starts one MapLibre region per box. [onCreated] gets the ids as soon as they exist
   * (persist them so Resume/Delete work after a process death). [onProgress] = (done, total, bytes)
   * summed over all boxes. [onDone] = (ok, ids, bytes, error), called at most once.
   */
  fun start(
    boxes: List<GeoBbox>,
    metadata: ByteArray,
    onCreated: (List<Long>) -> Unit,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  )

  /** Re-activates existing regions. onDone(false, emptyList(), 0, …) when none of [ids] exists any more. */
  fun resume(
    ids: List<Long>,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  )

  /**
   * Update: invalidates the regions (MapLibre re-checks every resource against the server) and downloads
   * again. Same callbacks and "missing" rule as [resume].
   */
  fun refresh(
    ids: List<Long>,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  )

  /**
   * Stops downloading these regions. The current run ends with onDone(false, …, "cancelled") when it
   * owns any of [ids], or when [ids] is empty and the run has not created a region yet.
   */
  fun pause(ids: List<Long>)

  fun delete(ids: List<Long>, onDone: () -> Unit)

  companion object {
    const val ERROR_MISSING = "missing"
    const val ERROR_LIMIT = "limit"
    const val ERROR_CANCELLED = "cancelled"
  }
}

/** MapLibre implementation: one tile pyramid on the light style, zoom 6..14 (covers light, soft-light and dark). */
class MapLibreOfflineMapDownloader(context: Context) : OfflineMapDownloader {
  private val appContext: Context = context.applicationContext

  // Native code is touched lazily (never in the constructor): Robolectric tests build this class.
  private val offlineManager: OfflineManager by lazy {
    MapLibre.getInstance(appContext)
    OfflineManager.getInstance(appContext)
  }

  /** Strong references to downloading regions (OfflineRegion has a native finalize()). Main thread only. */
  private val live = HashMap<Long, MlOfflineRegion>()
  private var session: Session? = null

  private inner class Session(
    private val expected: Int,
    private val onProgress: (Long, Long, Long) -> Unit,
    private val onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  ) {
    val ids = ArrayList<Long>()
    private val done = HashMap<Long, Long>()
    private val total = HashMap<Long, Long>()
    private val bytes = HashMap<Long, Long>()
    private val completed = HashSet<Long>()
    var finished = false
      private set

    fun track(id: Long) {
      if (id !in ids) ids += id
    }

    fun update(id: Long, d: Long, t: Long, b: Long) {
      if (finished) return
      done[id] = d
      total[id] = t
      bytes[id] = b
      onProgress(done.values.sum(), total.values.sum(), bytes.values.sum())
    }

    fun complete(id: Long) {
      if (finished) return
      completed += id
      if (completed.size >= expected) finish(true, null)
    }

    fun finish(ok: Boolean, error: String?) {
      if (finished) return
      finished = true
      if (session === this) session = null
      for (id in ids) {
        if (!ok) live[id]?.let { r -> runCatching { r.setDownloadState(MlOfflineRegion.STATE_INACTIVE) } }
        live.remove(id)
      }
      onDone(ok, ids.toList(), bytes.values.sum(), error)
    }

    /** True when this run owns one of [other], or (empty [other]) has not created a region yet. */
    fun owns(other: List<Long>): Boolean = if (other.isEmpty()) ids.isEmpty() else ids.any { it in other }
  }

  override fun start(
    boxes: List<GeoBbox>,
    metadata: ByteArray,
    onCreated: (List<Long>) -> Unit,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  ) {
    session?.finish(false, OfflineMapDownloader.ERROR_CANCELLED)
    if (boxes.isEmpty()) {
      onDone(false, emptyList(), 0L, "no area")
      return
    }
    val s = Session(boxes.size, onProgress, onDone)
    session = s
    try {
      val density = appContext.resources.displayMetrics.density
      for (b in boxes) {
        val definition =
          OfflineTilePyramidRegionDefinition(
            AppConfig.MAP_STYLE_LIGHT_URL,
            LatLngBounds.from(b.north, b.east, b.south, b.west),
            MIN_ZOOM,
            MAX_ZOOM,
            density,
            false,
          )
        offlineManager.createOfflineRegion(
          definition,
          metadata,
          object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: MlOfflineRegion) {
              s.track(offlineRegion.id)
              // Always report the id (so Resume/Delete can find it), even if the run was cancelled meanwhile.
              onCreated(s.ids.toList())
              if (!s.finished) attach(offlineRegion, s)
            }

            override fun onError(error: String) {
              Log.w(TAG, "createOfflineRegion failed: $error")
              s.finish(false, error)
            }
          },
        )
      }
    } catch (t: Throwable) {
      Log.w(TAG, "start failed", t)
      s.finish(false, t.message ?: t::class.java.simpleName)
    }
  }

  override fun resume(
    ids: List<Long>,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  ) {
    reactivate(ids, invalidateFirst = false, onProgress = onProgress, onDone = onDone)
  }

  override fun refresh(
    ids: List<Long>,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  ) {
    reactivate(ids, invalidateFirst = true, onProgress = onProgress, onDone = onDone)
  }

  private fun reactivate(
    ids: List<Long>,
    invalidateFirst: Boolean,
    onProgress: (Long, Long, Long) -> Unit,
    onDone: (Boolean, List<Long>, Long, String?) -> Unit,
  ) {
    session?.finish(false, OfflineMapDownloader.ERROR_CANCELLED)
    if (ids.isEmpty()) {
      onDone(false, emptyList(), 0L, OfflineMapDownloader.ERROR_MISSING)
      return
    }
    try {
      offlineManager.listOfflineRegions(
        object : OfflineManager.ListOfflineRegionsCallback {
          override fun onList(offlineRegions: Array<MlOfflineRegion>?) {
            val found = offlineRegions.orEmpty().filter { it.id in ids }
            if (found.isEmpty()) {
              onDone(false, emptyList(), 0L, OfflineMapDownloader.ERROR_MISSING)
              return
            }
            val s = Session(found.size, onProgress, onDone)
            session = s
            for (r in found) {
              s.track(r.id)
              if (invalidateFirst) {
                r.invalidate(
                  object : MlOfflineRegion.OfflineRegionInvalidateCallback {
                    override fun onInvalidate() {
                      if (!s.finished) attach(r, s)
                    }

                    override fun onError(error: String) {
                      Log.w(TAG, "invalidate failed: $error")
                      if (!s.finished) attach(r, s)
                    }
                  },
                )
              } else {
                attach(r, s)
              }
            }
          }

          override fun onError(error: String) {
            Log.w(TAG, "listOfflineRegions failed: $error")
            onDone(false, ids, 0L, error)
          }
        },
      )
    } catch (t: Throwable) {
      Log.w(TAG, "resume failed", t)
      onDone(false, ids, 0L, t.message ?: t::class.java.simpleName)
    }
  }

  override fun pause(ids: List<Long>) {
    val s = session
    if (s != null && s.owns(ids)) s.finish(false, OfflineMapDownloader.ERROR_CANCELLED)
    deactivate(ids)
  }

  /** Stops only these regions; another area's running session is left alone. */
  private fun deactivate(ids: List<Long>) {
    for (id in ids) {
      val r = live.remove(id) ?: continue
      runCatching { r.setDownloadState(MlOfflineRegion.STATE_INACTIVE) }
    }
  }

  override fun delete(ids: List<Long>, onDone: () -> Unit) {
    if (ids.isEmpty()) {
      onDone()
      return
    }
    val s = session
    if (s != null && ids.isNotEmpty() && s.ids.any { it in ids }) s.finish(false, OfflineMapDownloader.ERROR_CANCELLED)
    deactivate(ids)
    try {
      offlineManager.listOfflineRegions(
        object : OfflineManager.ListOfflineRegionsCallback {
          override fun onList(offlineRegions: Array<MlOfflineRegion>?) {
            val targets = offlineRegions.orEmpty().filter { it.id in ids }
            if (targets.isEmpty()) {
              onDone()
              return
            }
            var remaining = targets.size
            for (r in targets) {
              r.delete(
                object : MlOfflineRegion.OfflineRegionDeleteCallback {
                  override fun onDelete() {
                    remaining -= 1
                    if (remaining == 0) onDone()
                  }

                  override fun onError(error: String) {
                    Log.w(TAG, "delete failed: $error")
                    remaining -= 1
                    if (remaining == 0) onDone()
                  }
                },
              )
            }
          }

          override fun onError(error: String) {
            Log.w(TAG, "listOfflineRegions failed: $error")
            onDone()
          }
        },
      )
    } catch (t: Throwable) {
      Log.w(TAG, "delete failed", t)
      onDone()
    }
  }

  private fun attach(region: MlOfflineRegion, s: Session) {
    live[region.id] = region
    region.setObserver(
      object : MlOfflineRegion.OfflineRegionObserver {
        override fun onStatusChanged(status: MlOfflineRegionStatus) {
          if (s.finished) return
          s.update(region.id, status.completedResourceCount, status.requiredResourceCount, status.completedResourceSize)
          if (status.isComplete) {
            runCatching { region.setDownloadState(MlOfflineRegion.STATE_INACTIVE) }
            s.complete(region.id)
          }
        }

        override fun onError(error: OfflineRegionError) {
          // MapLibre retries transient errors itself; the user can Cancel.
          Log.w(TAG, "offline region error: ${error.reason} ${error.message}")
        }

        override fun mapboxTileCountLimitExceeded(limit: Long) {
          Log.w(TAG, "tile count limit exceeded: $limit")
          s.finish(false, OfflineMapDownloader.ERROR_LIMIT)
        }
      },
    )
    region.setDownloadState(MlOfflineRegion.STATE_ACTIVE)
  }

  companion object {
    private const val TAG = "OfflineMap"
    private const val MIN_ZOOM = 6.0
    private const val MAX_ZOOM = 14.0
  }
}
