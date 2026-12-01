package com.example.data.offline.search

import com.example.data.offline.OfflineAreaMath
import com.example.data.remote.MvtDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Builds the offline name index of one area from its pinned raw z14 tiles. Runs on IO, one area at a
 * time, cancellable between tiles. [readPinnedRaw] returns a pinned tile's raw MVT bytes, or null.
 */
class OfflineNameIndexer(
  private val dao: OfflineNameDao,
  private val readPinnedRaw: (String) -> ByteArray?,
) {
  private val mutex = Mutex()

  /** Replaces the area's rows. Returns the number of rows written. */
  suspend fun indexRegion(regionId: String, tileKeys: List<String>): Int =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        dao.deleteRegion(regionId)
        var written = 0
        for (chunk in tileKeys.chunked(CHUNK_TILES)) {
          val tiles = ArrayList<MvtDecoder.MvtTile>(chunk.size)
          for (key in chunk) {
            ensureActive()
            val t = OfflineAreaMath.parseTileKey(key) ?: continue
            val raw = readPinnedRaw(key) ?: continue
            val decoded =
              try {
                MvtDecoder.decode(raw, t.z, t.x, t.y, OfflineNameIndexBuilder.LAYERS)
              } catch (e: Exception) {
                null
              } ?: continue
            tiles += decoded
          }
          ensureActive()
          val rows = OfflineNameIndexBuilder.entriesForTiles(regionId, tiles)
          if (rows.isNotEmpty()) {
            dao.insertAll(rows)
            written += rows.size
          }
        }
        written
      }
    }

  suspend fun deleteRegion(regionId: String) {
    withContext(Dispatchers.IO) { dao.deleteRegion(regionId) }
  }

  suspend fun hasRows(regionId: String): Boolean = withContext(Dispatchers.IO) { dao.countRegion(regionId) > 0 }

  companion object {
    const val CHUNK_TILES = 32
  }
}
