package com.example

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import com.example.data.local.SettingsRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsPositionStoreTest {
  private fun store(scope: CoroutineScope, dir: File, name: String): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(scope = scope) { File(dir, "$name.preferences_pb") }

  @Test
  fun position_isKeptOutOfBackedUpStore_andLegacyValuesMigrated() = runBlocking {
    val dir = java.nio.file.Files.createTempDirectory("pos_test").toFile()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val main = store(scope, dir, "main")
    val pos = store(scope, dir, "pos")
    val liveLat = doublePreferencesKey("last_live_lat")
    main.edit { it[liveLat] = 10.0; it[doublePreferencesKey("last_live_lon")] = 20.0 }

    val repo = SettingsRepository(main, pos)
    val s = repo.settingsFlow.first()
    assertEquals(10.0, s.lastLiveLat!!, 0.0)
    assertEquals(20.0, s.lastLiveLon!!, 0.0)
    assertFalse(liveLat in main.data.first())

    repo.setLastLivePoint(1.0, 2.0)
    repo.setLastMockState(3.0, 4.0, 90.0)
    val after = repo.settingsFlow.first()
    assertEquals(1.0, after.lastLiveLat!!, 0.0)
    assertEquals(3.0, after.lastMockLat!!, 0.0)
    assertEquals(90.0, after.lastMockHeadingDeg, 0.0)
    val m = main.data.first()
    assertNull(m[liveLat])
    assertNull(m[doublePreferencesKey("last_mock_lat")])
    assertEquals(1.0, pos.data.first()[liveLat]!!, 0.0)

    scope.coroutineContext[Job]?.cancel()
    dir.deleteRecursively()
    Unit
  }
}
