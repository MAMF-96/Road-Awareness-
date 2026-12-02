package com.example

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.data.local.SettingsRepository
import com.example.data.model.NameOrder
import com.example.data.model.UnitPreference
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDefaultsTest {
  @Test
  fun freshInstallDefaults_andSavedValuesAreKept() = runBlocking {
    val dir = java.nio.file.Files.createTempDirectory("settings_defaults").toFile()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val store = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "main.preferences_pb") }
    val repo = SettingsRepository(store)

    val fresh = repo.settingsFlow.first()
    assertEquals(UnitPreference.METRIC, fresh.unitPreference)
    assertEquals(NameOrder.ARABIC_FIRST, fresh.nameOrder)
    assertTrue(fresh.showMinorJunctions)
    assertFalse(fresh.performanceModeEnabled)
    assertFalse(fresh.chaseCameraEnabled)

    // Low-end device: fresh install defaults to performance mode; a saved value still wins.
    val lowStore = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "low.preferences_pb") }
    val lowRepo = SettingsRepository(lowStore, lowStore, true)
    val low = lowRepo.settingsFlow.first()
    assertTrue(low.performanceModeEnabled)
    assertFalse(low.chaseCameraEnabled)
    lowRepo.setPerformanceModeEnabled(false)
    assertFalse(lowRepo.settingsFlow.first().performanceModeEnabled)

    // A value the user already saved must win over the new defaults.
    repo.setUnitPreference(UnitPreference.AUTO)
    repo.setNameOrder(NameOrder.ENGLISH_FIRST)
    repo.setShowMinorJunctions(false)
    val saved = repo.settingsFlow.first()
    assertEquals(UnitPreference.AUTO, saved.unitPreference)
    assertEquals(NameOrder.ENGLISH_FIRST, saved.nameOrder)
    assertFalse(saved.showMinorJunctions)

    scope.coroutineContext[Job]?.cancel()
    dir.deleteRecursively()
    Unit
  }
}
