package com.example.data.offline.search

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface OfflineNameDao {
  @Insert suspend fun insertAll(rows: List<OfflineNameEntity>)

  @Query("DELETE FROM offline_names WHERE regionId = :regionId")
  suspend fun deleteRegion(regionId: String)

  /** Atomic: a killed build must not leave a partial index that the backfill then treats as done. */
  @Transaction
  suspend fun replaceRegion(regionId: String, rows: List<OfflineNameEntity>) {
    deleteRegion(regionId)
    if (rows.isNotEmpty()) insertAll(rows)
  }

  /** FTS matches in no particular order (used when there is no reference point). */
  @Query(
    "SELECT offline_names.* FROM offline_names JOIN offline_names_fts ON offline_names.id = offline_names_fts.rowid " +
      "WHERE offline_names_fts MATCH :match LIMIT :limit"
  )
  suspend fun match(match: String, limit: Int): List<OfflineNameEntity>

  /** FTS matches, nearest to (lat, lon) first (planar degrees: only a pre-filter, re-ranked in Kotlin). */
  @Query(
    "SELECT offline_names.* FROM offline_names JOIN offline_names_fts ON offline_names.id = offline_names_fts.rowid " +
      "WHERE offline_names_fts MATCH :match " +
      "ORDER BY (offline_names.lat - :lat) * (offline_names.lat - :lat) + (offline_names.lon - :lon) * (offline_names.lon - :lon) " +
      "LIMIT :limit"
  )
  suspend fun matchNear(match: String, lat: Double, lon: Double, limit: Int): List<OfflineNameEntity>

  @Query("SELECT COUNT(*) FROM offline_names WHERE regionId = :regionId")
  suspend fun countRegion(regionId: String): Int

  @Query("SELECT COUNT(*) FROM offline_names")
  suspend fun count(): Int
}
