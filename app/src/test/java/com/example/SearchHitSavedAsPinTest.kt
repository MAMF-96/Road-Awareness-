package com.example

import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BilingualName
import com.example.data.model.DistanceKind
import com.example.data.model.EntryLegalityStatus
import com.example.data.model.FoundRoadMatch
import com.example.data.model.FoundRoadRelation
import com.example.data.model.GeoPoint
import com.example.data.model.SearchScope
import com.example.data.model.toSearchPlaceResult
import com.example.ui.RoadAwarenessViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Regression: a picked local search hit (Everywhere) must land in Pins like an online result did. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SearchHitSavedAsPinTest {
  private fun match(
    id: String,
    isStreet: Boolean,
    target: GeoPoint,
    polyline: List<GeoPoint> = emptyList(),
  ) = FoundRoadMatch(
    id = id,
    name = BilingualName(arabic = "ميدان التحرير", english = "El Tahrir Square", ref = null),
    wayId = null,
    poiId = null,
    isStreet = isStreet,
    placeType = if (isStreet) "Primary" else "Park",
    targetPoint = target,
    entryPoint = GeoPoint(target.lat + 0.001, target.lon),
    polyline = polyline,
    relation = FoundRoadRelation.AHEAD,
    alongRoadDistanceMeters = 4_000.0,
    distanceKind = DistanceKind.ROAD_SHORTEST,
    entryStatus = EntryLegalityStatus.OPEN,
  )

  @Test
  fun localHitMapsToStablePlaceInItsOwnIdRange() {
    val poi = match("poi_42", isStreet = false, target = GeoPoint(30.0444, 31.2357))
    val a = poi.toSearchPlaceResult()
    assertEquals(a.placeId, poi.toSearchPlaceResult().placeId)
    assertTrue("below offline (-5e9) range: ${a.placeId}", a.placeId <= -7_000_000_000L)
    assertNotEquals(a.placeId, match("poi_43", false, poi.targetPoint).toSearchPlaceResult().placeId)
    assertEquals(poi.targetPoint, a.point)
    assertEquals("ميدان التحرير", a.nameAr)
    assertEquals("El Tahrir Square", a.nameEn)
    assertFalse(a.isStreet)
    assertTrue(a.streetLines.isEmpty())

    val line = listOf(GeoPoint(30.0, 31.0), GeoPoint(30.001, 31.001))
    val street = match("street_x", isStreet = true, target = line.first(), polyline = line).toSearchPlaceResult()
    assertTrue(street.isStreet)
    assertEquals(listOf(line), street.streetLines)
  }

  @Test
  fun pickingLocalHitInEverywhereSavesPin() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = RoadAwarenessViewModel(app)
    vm.setSearchScope(SearchScope.EVERYWHERE)
    val hit = match("poi_tahrir_${System.nanoTime()}", isStreet = false, target = GeoPoint(30.0444, 31.2357))

    vm.selectFoundRoadMatch(hit)

    val deadline = System.currentTimeMillis() + 6_000L
    while (vm.uiState.value.savedPins.none { it.point == hit.targetPoint } && System.currentTimeMillis() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(25L)
    }
    val pin = vm.uiState.value.savedPins.firstOrNull { it.point == hit.targetPoint }
    assertNotNull("picked local hit must be saved to Pins", pin)
    assertEquals(hit.toSearchPlaceResult().placeId, pin!!.placeId)
    // The live pipeline may refresh distance/entry fields of the active match, so compare identity only.
    assertEquals(hit.id, vm.uiState.value.activeFoundRoad?.id)
    // Leaked view models keep the pipeline running and slow every later test in this JVM.
    vm.viewModelScope.cancel()
  }
}
