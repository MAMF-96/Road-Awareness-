package com.example.data.offline

import com.example.data.remote.GeoBbox

enum class OfflineRegionStatus { DOWNLOADING, PAUSED, COMPLETE, FAILED }

/** One downloaded (or partly downloaded) offline area: pinned z14 graph tiles + MapLibre map region(s). */
data class OfflineRegion(
  /** UUID.randomUUID().toString() */
  val id: String,
  /** User text, or "" (the UI then shows offline_area_default_name with the center coordinates). */
  val name: String,
  val centerLat: Double,
  val centerLon: Double,
  /** One of [OfflineAreaMath.RADIUS_CHOICES_KM]. */
  val radiusKm: Int,
  /** West/east normalized to [-180, 180]; an antimeridian-crossing box has west > east. */
  val bbox: GeoBbox,
  /** z14 "14_x_y" keys this region pins (ref-counted on delete). */
  val tileKeys: List<String>,
  val graphTilesDone: Int,
  /** Sum of pinned .bin + .pbf/.empty bytes for this region's tiles (measured at the end of a run). */
  val graphBytes: Long,
  /** MapLibre offline region ids (2 when the bbox crosses the antimeridian). */
  val mapRegionIds: List<Long>,
  /** MapLibre completedResourceSize. */
  val mapBytes: Long,
  val mapComplete: Boolean,
  /** TileRoadGraphSource.tileUrlInfo.value.template at download time (drives "Update available"). */
  val tileUrlTemplate: String?,
  val status: OfflineRegionStatus,
  val createdAtMs: Long,
) {
  val totalBytes: Long get() = graphBytes + mapBytes
  val tileCount: Int get() = tileKeys.size
}

data class OfflineDownloadProgress(
  val regionId: String,
  val graphDone: Int,
  val graphTotal: Int,
  val mapDone: Long,
  /** 0 until MapLibre knows. */
  val mapTotal: Long,
  val bytesSoFar: Long,
)

data class OfflineRegionsUiState(
  val regions: List<OfflineRegion> = emptyList(),
  val active: OfflineDownloadProgress? = null,
  /** One of the OfflineRegionManager.ERROR_* codes, or null. */
  val lastError: String? = null,
)
