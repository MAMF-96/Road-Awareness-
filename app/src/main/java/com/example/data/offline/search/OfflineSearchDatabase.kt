package com.example.data.offline.search

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Offline name search index ("offline_search.db"), separate from RoadAwarenessDatabase. It is fully
 * rebuildable from the pinned tiles, so schema changes may wipe it (destructive migration).
 */
@Database(entities = [OfflineNameEntity::class, OfflineNameFts::class], version = 1, exportSchema = false)
abstract class OfflineSearchDatabase : RoomDatabase() {
  abstract fun dao(): OfflineNameDao

  companion object {
    const val FILE_NAME = "offline_search.db"

    @Volatile private var instance: OfflineSearchDatabase? = null

    fun getInstance(context: Context): OfflineSearchDatabase =
      instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(context.applicationContext, OfflineSearchDatabase::class.java, FILE_NAME)
              // WAL: searches read while an index build writes (the default falls back to TRUNCATE on low-RAM devices).
              .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
              .fallbackToDestructiveMigration(dropAllTables = true)
              .build()
              .also { instance = it }
        }
  }
}
