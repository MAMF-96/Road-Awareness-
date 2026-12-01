package com.example.data.offline.search

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One searchable name from a downloaded offline area: a street (merged across tiles), a POI or a place.
 * Typed columns live here; [OfflineNameFts] is the text-only full-text index over [searchText].
 */
@Entity(tableName = "offline_names", indices = [Index("regionId")])
data class OfflineNameEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val regionId: String,
  /** [OfflineNameIndexBuilder.KIND_STREET], [OfflineNameIndexBuilder.KIND_POI] or [OfflineNameIndexBuilder.KIND_PLACE]. */
  val kind: String,
  val nameAr: String?,
  val nameEn: String?,
  val primaryName: String,
  val secondaryName: String?,
  /** e.g. "residential", "fuel", "suburb". */
  val placeType: String,
  val lat: Double,
  val lon: Double,
  /** Street polylines as SavedPinRepository.serializeStreetLines JSON (capped); "[]" for points. */
  val linesJson: String,
  /** Distinct FTS tokens of every name variant (see [OfflineNameIndexBuilder.ftsText]), space separated. */
  val searchText: String,
)

/** External-content FTS4 table over [OfflineNameEntity.searchText]; Room keeps it in sync with triggers. */
@Fts4(contentEntity = OfflineNameEntity::class)
@Entity(tableName = "offline_names_fts")
data class OfflineNameFts(val searchText: String)
