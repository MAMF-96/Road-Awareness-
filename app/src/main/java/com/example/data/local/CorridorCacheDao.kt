package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

private const val CORRIDOR_TTL_MS = 30L * 24L * 60L * 60L * 1000L
private const val CORRIDOR_MAX_ROWS = 2000
private const val CORRIDOR_PRUNE_INTERVAL_MS = 60L * 60L * 1000L
@Volatile private var lastCorridorPruneMs = 0L

@Dao
interface CorridorCacheDao {
  @Query("SELECT * FROM corridor_cache WHERE cellKey = :cellKey LIMIT 1")
  suspend fun getCell(cellKey: String): CorridorCacheEntity?

  @Query("SELECT * FROM corridor_cache WHERE cellKey IN (:cellKeys)")
  suspend fun getCells(cellKeys: List<String>): List<CorridorCacheEntity>

  @Query(
    """
    SELECT * FROM corridor_cache
    WHERE mode = :mode
      AND centerLat BETWEEN :lat - 0.2 AND :lat + 0.2
      AND centerLon BETWEEN :lon - 0.2 AND :lon + 0.2
    ORDER BY ((centerLat - :lat) * (centerLat - :lat) + (centerLon - :lon) * (centerLon - :lon)) ASC
    LIMIT 1
    """
  )
  suspend fun getNearestCell(mode: String, lat: Double, lon: Double): CorridorCacheEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCell(entity: CorridorCacheEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertCells(entities: List<CorridorCacheEntity>)

  /** Insert, then prune (TTL + row cap) at most once per hour so the table cannot grow forever. */
  @Transaction
  suspend fun upsertCells(entities: List<CorridorCacheEntity>) {
    insertCells(entities)
    val now = System.currentTimeMillis()
    if (now - lastCorridorPruneMs >= CORRIDOR_PRUNE_INTERVAL_MS) {
      lastCorridorPruneMs = now
      deleteOlderThan(now - CORRIDOR_TTL_MS)
      trimToNewest(CORRIDOR_MAX_ROWS)
    }
  }

  @Query("SELECT COUNT(*) FROM corridor_cache")
  suspend fun countCells(): Int

  @Query("SELECT MIN(fetchedAtMs) FROM corridor_cache")
  suspend fun getOldestFetchedAtMs(): Long?

  @Query("DELETE FROM corridor_cache")
  suspend fun clearAll()

  @Query("DELETE FROM corridor_cache WHERE fetchedAtMs < :cutoffMs")
  suspend fun deleteOlderThan(cutoffMs: Long): Int

  /** Keeps only the [keep] newest rows. */
  @Query(
    "DELETE FROM corridor_cache WHERE cellKey IN " +
      "(SELECT cellKey FROM corridor_cache ORDER BY fetchedAtMs DESC LIMIT -1 OFFSET :keep)"
  )
  suspend fun trimToNewest(keep: Int): Int
}
