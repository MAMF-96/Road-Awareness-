package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.DistanceKind
import com.example.data.model.GeoPoint
import com.example.data.model.SearchPlaceResult
import com.example.data.offline.search.OfflineNameDao
import com.example.data.offline.search.OfflineNameEntity
import com.example.data.offline.search.OfflineNameIndexBuilder
import com.example.data.offline.search.OfflineNameSearch
import com.example.data.offline.search.OfflineSearchDatabase
import com.example.data.remote.MvtDecoder
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Offline name search (Part B): index builder, FTS query text, ranking, fallback decision, Room FTS round trip. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineSearchTest {

  private fun feature(
    id: Long,
    type: MvtDecoder.GeomType,
    tags: Map<String, String>,
    vararg points: GeoPoint,
  ) = MvtDecoder.MvtFeature(id, type, tags, listOf(points.toList()))

  private fun tile(x: Int, y: Int, vararg layers: Pair<String, List<MvtDecoder.MvtFeature>>) =
    MvtDecoder.MvtTile(14, x, y, layers.associate { (name, feats) -> name to MvtDecoder.MvtLayer(name, 4096, feats) })

  private val tahrirTags = mapOf("name" to "شارع التحرير", "name:en" to "Tahrir Street", "class" to "secondary")

  @Test
  fun builder_streetsPoisPlaces() {
    val line = MvtDecoder.GeomType.LINESTRING
    // Same street, two adjacent tiles, same 0.02 degree cell -> one row.
    val tileA =
      tile(
        9617,
        6800,
        "transportation_name" to listOf(feature(1, line, tahrirTags, GeoPoint(30.0441, 31.2351), GeoPoint(30.0445, 31.2360))),
        "poi" to
          listOf(
            feature(
              7,
              MvtDecoder.GeomType.POINT,
              mapOf("name" to "محطة أحمد", "name:en" to "Ahmed Fuel", "class" to "fuel", "subclass" to "fuel"),
              GeoPoint(30.0443, 31.2355),
            )
          ),
      )
    val tileB =
      tile(
        9618,
        6800,
        "transportation_name" to listOf(feature(2, line, tahrirTags, GeoPoint(30.0446, 31.2361), GeoPoint(30.0450, 31.2370))),
        "place" to
          listOf(
            feature(
              9,
              MvtDecoder.GeomType.POINT,
              mapOf("name" to "الزمالك", "name:en" to "Zamalek", "class" to "suburb"),
              GeoPoint(30.0600, 31.2200),
            )
          ),
      )
    // Same name about 10 km north -> a second street row.
    val tileC =
      tile(
        9617,
        6790,
        "transportation_name" to listOf(feature(3, line, tahrirTags, GeoPoint(30.1341, 31.2351), GeoPoint(30.1345, 31.2360))),
      )

    val rows = OfflineNameIndexBuilder.entriesForTiles("r1", listOf(tileA, tileB, tileC))

    val streets = rows.filter { it.kind == OfflineNameIndexBuilder.KIND_STREET }
    assertEquals("cross-tile segments merge; the far one stays apart", 2, streets.size)
    val near = streets.minByOrNull { it.lat }!!
    assertEquals("شارع التحرير", near.nameAr)
    assertEquals("Tahrir Street", near.nameEn)
    assertEquals("secondary", near.placeType)
    assertTrue(near.searchText, near.searchText.split(' ').containsAll(listOf("التحرير", "tahrir")))
    assertTrue("merged street keeps both segments", near.linesJson.length > 20)

    val pois = rows.filter { it.kind == OfflineNameIndexBuilder.KIND_POI }
    assertEquals(1, pois.size)
    assertEquals("fuel", pois[0].placeType)
    assertTrue("alef folding: " + pois[0].searchText, pois[0].searchText.split(' ').contains("احمد"))
    assertTrue(pois[0].searchText.split(' ').contains("ahmed"))

    val places = rows.filter { it.kind == OfflineNameIndexBuilder.KIND_PLACE }
    assertEquals(1, places.size)
    assertEquals("suburb", places[0].placeType)
    assertEquals("Zamalek", places[0].nameEn)
    assertTrue(places[0].searchText.split(' ').containsAll(listOf("الزمالك", "zamalek")))

    assertTrue(rows.all { it.regionId == "r1" })
    assertEquals(4, rows.size)
  }

  @Test
  fun buildMatch_normalizesAndEscapes() {
    assertEquals("احمد* عرابي*", OfflineNameSearch.buildMatch("  أحمد   عرابي "))
    assertNull(OfflineNameSearch.buildMatch("  ?!.,- \"*: "))
    assertNull(OfflineNameSearch.buildMatch(""))
    assertEquals("3*", OfflineNameSearch.buildMatch("٣"))
    assertEquals("tahrir*", OfflineNameSearch.buildMatch("Tahrir Street"))
    // FTS syntax characters never reach MATCH.
    assertEquals("a* b*", OfflineNameSearch.buildMatch("a\"*b"))
    assertEquals(6, OfflineNameSearch.buildMatch("a1 b2 c3 d4 e5 f6 g7 h8")!!.split(' ').size)
    // Index text and query text use the same cleanup (non-ASCII punctuation splits words).
    assertEquals("x y", OfflineNameIndexBuilder.ftsText("x«y»"))
  }

  private fun row(id: Long, name: String, lat: Double, lon: Double, kind: String = OfflineNameIndexBuilder.KIND_POI) =
    OfflineNameEntity(
      id = id,
      regionId = "r1",
      kind = kind,
      nameAr = null,
      nameEn = name,
      primaryName = name,
      secondaryName = null,
      placeType = "cafe",
      lat = lat,
      lon = lon,
      linesJson = "[]",
      searchText = OfflineNameIndexBuilder.ftsText(name),
    )

  private class FakeDao(private val rows: List<OfflineNameEntity>, private val fail: Boolean = false) : OfflineNameDao {
    var lastMatch: String? = null

    override suspend fun insertAll(rows: List<OfflineNameEntity>) = Unit

    override suspend fun deleteRegion(regionId: String) = Unit

    override suspend fun match(match: String, limit: Int): List<OfflineNameEntity> {
      lastMatch = match
      if (fail) throw IOException("db")
      return rows.take(limit)
    }

    override suspend fun matchNear(match: String, lat: Double, lon: Double, limit: Int): List<OfflineNameEntity> = match(match, limit)

    override suspend fun countRegion(regionId: String): Int = rows.count { it.regionId == regionId }

    override suspend fun count(): Int = rows.size
  }

  @Test
  fun search_rankingAndPlaceIds() = runBlocking {
    val here = GeoPoint(30.0444, 31.2357)
    val rows =
      listOf(
        row(1, "Tahrir Square Mall", 30.0445, 31.2358), // prefix match, nearest
        row(2, "Tahrir", 30.1344, 31.2357), // exact, ~10 km
        row(3, "Tahrir", 30.0544, 31.2357), // exact, ~1 km
      )
    val dao = FakeDao(rows)
    val results = OfflineNameSearch(dao).search("tahrir", here, limit = 8)
    assertEquals("tahrir*", dao.lastMatch)
    assertEquals(
      listOf(OfflineNameSearch.placeIdFor(3), OfflineNameSearch.placeIdFor(2), OfflineNameSearch.placeIdFor(1)),
      results.map { it.placeId },
    )
    assertTrue(results.all { it.placeId < -5_000_000_000L })
    assertTrue(results.all { it.distanceKind == DistanceKind.UNAVAILABLE && it.distanceMeters == null })
    assertEquals(2, OfflineNameSearch(dao).search("tahrir", here, limit = 2).size)

    // Never throws; nothing to search -> no DB call.
    assertTrue(OfflineNameSearch(FakeDao(rows, fail = true)).search("tahrir", here).isEmpty())
    val idle = FakeDao(rows)
    assertTrue(OfflineNameSearch(idle).search(" ?! ", here).isEmpty())
    assertNull(idle.lastMatch)
  }

  @Test
  fun chooseSearchResults_fallbackRules() {
    val online = listOf(SearchPlaceResult(1L, "Online", null, GeoPoint(1.0, 1.0), null, DistanceKind.UNAVAILABLE))
    val offline = listOf(SearchPlaceResult(-5_000_000_001L, "Offline", null, GeoPoint(1.0, 1.0), null, DistanceKind.UNAVAILABLE))

    val a = OfflineNameSearch.chooseSearchResults(Result.success(online), offline)
    assertEquals(online, a.results)
    assertFalse(a.offline)
    assertFalse(a.failed)

    val b = OfflineNameSearch.chooseSearchResults(Result.failure(IOException("net")), offline)
    assertEquals(offline, b.results)
    assertTrue(b.offline)
    assertFalse(b.failed)

    val c = OfflineNameSearch.chooseSearchResults(Result.success(emptyList()), offline)
    assertTrue(c.offline)

    val d = OfflineNameSearch.chooseSearchResults(Result.failure(IOException("net")), emptyList())
    assertTrue(d.failed)
    assertTrue(d.results.isEmpty())

    val e = OfflineNameSearch.chooseSearchResults(Result.success(emptyList()), emptyList())
    assertFalse(e.failed)
    assertFalse(e.offline)
  }

  /** Skips (not fails) only when this SQLite build has no FTS4; Room/schema bugs still fail. */
  private fun sqliteHasFts4(): Boolean =
    runCatching {
        val db = SQLiteDatabase.create(null)
        try {
          db.execSQL("CREATE VIRTUAL TABLE probe USING fts4(x)")
        } finally {
          db.close()
        }
      }
      .isSuccess

  @Test
  fun fts_roundTrip_robolectric() = runBlocking {
    assumeTrue("SQLite without FTS4 in this test runtime", sqliteHasFts4())
    val app = ApplicationProvider.getApplicationContext<Application>()
    val db = Room.inMemoryDatabaseBuilder(app, OfflineSearchDatabase::class.java).allowMainThreadQueries().build()
    try {
      val dao = db.dao()
      dao.insertAll(
        listOf(
          row(0, "Tahrir Street", 30.0444, 31.2357, kind = OfflineNameIndexBuilder.KIND_STREET).copy(regionId = "a"),
          row(0, "Zamalek", 30.06, 31.22, kind = OfflineNameIndexBuilder.KIND_PLACE).copy(regionId = "b"),
        )
      )
      assertEquals(2, dao.count())
      val hits = dao.match("tahr*", 10)
      assertEquals(listOf("Tahrir Street"), hits.map { it.primaryName })
      assertEquals(1, dao.matchNear("tahr*", 30.0, 31.0, 10).size)

      val search = OfflineNameSearch(dao).search("tahr", GeoPoint(30.0, 31.0))
      assertEquals(1, search.size)
      assertTrue(search[0].isStreet)

      dao.deleteRegion("a")
      assertTrue("FTS follows the content table on delete", dao.match("tahr*", 10).isEmpty())
      assertEquals(1, dao.match("zama*", 10).size)
      assertEquals(0, dao.countRegion("a"))
    } finally {
      db.close()
    }
  }

  @Test
  fun search_hungDaoTimesOutToEmpty() = runBlocking {
    val hung =
      object : OfflineNameDao {
        override suspend fun insertAll(rows: List<OfflineNameEntity>) = Unit

        override suspend fun deleteRegion(regionId: String) = Unit

        override suspend fun match(match: String, limit: Int): List<OfflineNameEntity> = kotlinx.coroutines.awaitCancellation()

        override suspend fun matchNear(match: String, lat: Double, lon: Double, limit: Int): List<OfflineNameEntity> =
          kotlinx.coroutines.awaitCancellation()

        override suspend fun countRegion(regionId: String): Int = 0

        override suspend fun count(): Int = 0
      }
    assertTrue(OfflineNameSearch(hung, timeoutMs = 50L).search("cairo", GeoPoint(30.0, 31.0)).isEmpty())
    assertTrue(OfflineNameSearch(hung, timeoutMs = 50L).search("cairo", null).isEmpty())
  }
}
