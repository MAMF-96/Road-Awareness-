package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.data.local.TileCacheDao
import com.example.data.local.TileCacheEntity
import com.example.data.model.DecodedTileArtifact
import com.example.data.model.GeoPoint
import com.example.data.model.GraphDataSource
import com.example.data.model.RoadGraph
import com.example.data.model.TravelMode
import com.example.data.offline.OfflineAreaMath
import com.example.data.offline.OfflineMapDownloader
import com.example.data.offline.OfflineRegion
import com.example.data.offline.OfflineRegionManager
import com.example.data.offline.OfflineRegionStatus
import com.example.data.offline.OfflineRegionStore
import com.example.data.offline.OfflineRegionsUiState
import com.example.data.remote.DarkMapStyleGenerator
import com.example.data.remote.DebugNetworkSimulator
import com.example.data.remote.GeoBbox
import com.example.data.remote.OfflineTileResult
import com.example.data.remote.TileBinaryCodec
import com.example.data.remote.TileRoadGraphSource
import com.example.data.remote.ZxyTile
import com.example.ui.components.OfflineRegionsSection
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Offline areas, Part A: pinned tile codec, offline download path, store, area math, manager, UI. No network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineRegionsTest {
  @get:Rule val composeRule = createComposeRule()

  @Before
  fun resetSimulatorBefore() {
    DebugNetworkSimulator.reset()
  }

  @After
  fun resetSimulatorAfter() {
    DebugNetworkSimulator.reset()
  }

  private class InMemoryTileDao : TileCacheDao {
    private val map = ConcurrentHashMap<String, TileCacheEntity>()
    override suspend fun getTile(tileKey: String): TileCacheEntity? = map[tileKey]
    override suspend fun getTiles(tileKeys: List<String>): List<TileCacheEntity> = tileKeys.mapNotNull { map[it] }
    override suspend fun upsertTiles(entities: List<TileCacheEntity>) { entities.forEach { map[it.tileKey] = it } }
    override suspend fun countTiles(): Int = map.size
    override suspend fun getOldestFetchedAtMs(): Long? = map.values.minOfOrNull { it.fetchedAtMs }
    override suspend fun clearAll() { map.clear() }
    override suspend fun deleteOlderThan(cutoffMs: Long): Int { val old = map.filterValues { it.fetchedAtMs < cutoffMs }.keys; old.forEach { map.remove(it) }; return old.size }
  }

  /** Records calls only; never touches native MapLibre. Completes synchronously. */
  private class FakeOfflineMapDownloader : OfflineMapDownloader {
    val started = CopyOnWriteArrayList<Int>()
    val deleted = CopyOnWriteArrayList<Long>()
    val refreshed = CopyOnWriteArrayList<Long>()
    private var nextId = 10L

    override fun start(
      boxes: List<GeoBbox>,
      metadata: ByteArray,
      onCreated: (List<Long>) -> Unit,
      onProgress: (Long, Long, Long) -> Unit,
      onDone: (Boolean, List<Long>, Long, String?) -> Unit,
    ) {
      started += boxes.size
      val ids = boxes.map { nextId++ }
      onCreated(ids)
      onProgress(5L, 5L, 1234L)
      onDone(true, ids, 1234L, null)
    }

    override fun resume(
      ids: List<Long>,
      onProgress: (Long, Long, Long) -> Unit,
      onDone: (Boolean, List<Long>, Long, String?) -> Unit,
    ) {
      onDone(true, ids, 1234L, null)
    }

    override fun refresh(
      ids: List<Long>,
      onProgress: (Long, Long, Long) -> Unit,
      onDone: (Boolean, List<Long>, Long, String?) -> Unit,
    ) {
      refreshed += ids
      onDone(true, ids, 1234L, null)
    }

    override fun pause(ids: List<Long>) {}

    override fun delete(ids: List<Long>, onDone: () -> Unit) {
      deleted += ids
      onDone()
    }
  }

  private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

  private fun artifact(key: String, fetchedAtMs: Long, empty: Boolean = false): DecodedTileArtifact {
    val parts = key.split('_').map { it.toInt() }
    val bounds = TileRoadGraphSource.computeTileBounds(parts[0], parts[1], parts[2])
    return DecodedTileArtifact(
      tileKey = key,
      z = parts[0],
      x = parts[1],
      y = parts[2],
      bounds = bounds,
      graph = RoadGraph(emptyMap(), emptyMap(), emptyMap(), fetchedAtMs, fromCache = false, GraphDataSource.TILES, listOf(bounds)),
      labels = emptyList(),
      pois = emptyList(),
      fetchedAtMs = fetchedAtMs,
      isEmptyDecoded = empty,
    )
  }

  private fun region(id: String, tiles: List<String>, createdAtMs: Long, status: OfflineRegionStatus = OfflineRegionStatus.COMPLETE): OfflineRegion =
    OfflineRegion(
      id = id,
      name = if (id == "a") "Home" else "",
      centerLat = 10.0,
      centerLon = 20.0,
      radiusKm = 10,
      bbox = GeoBbox(9.9, 19.9, 10.1, 20.1),
      tileKeys = tiles,
      graphTilesDone = tiles.size,
      graphBytes = 2048L,
      mapRegionIds = listOf(3L, 4L),
      mapBytes = 4096L,
      mapComplete = true,
      tileUrlTemplate = "https://tiles.test/v1/{z}/{x}/{y}.pbf",
      status = status,
      createdAtMs = createdAtMs,
    )

  private fun waitUntil(timeoutMs: Long = 10_000L, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
      if (System.currentTimeMillis() > deadline) throw AssertionError("condition not met in ${timeoutMs}ms")
      Thread.sleep(20L)
    }
  }

  private fun okResponse(chain: okhttp3.Interceptor.Chain, code: Int, body: String, type: String): Response =
    Response.Builder()
      .request(chain.request())
      .protocol(Protocol.HTTP_1_1)
      .code(code)
      .message(if (code == 200) "OK" else "Not Found")
      .body(body.toResponseBody(type.toMediaType()))
      .build()

  private val styleJson =
    """
    {
      "sources": {
        "openmaptiles": {
          "type": "vector",
          "tiles": ["https://tiles.test/{z}/{x}/{y}.pbf"],
          "vector_layers": [{"id": "transportation"}]
        }
      }
    }
    """.trimIndent()

  // 1
  @Test
  fun codec_pinnedIgnoresTtl() {
    var now = 1_000_000L
    val codec = TileBinaryCodec(tempDir("codec1"), clockMs = { now })
    codec.writePinned(artifact("14_100_200", now), byteArrayOf(1, 2, 3))
    codec.write(artifact("14_101_200", now), TravelMode.DRIVING)
    assertNotNull(codec.readIfValid("14_101_200", TravelMode.DRIVING))
    now += 60L * 24L * 60L * 60L * 1000L
    assertNotNull("pinned tile must ignore the 30-day TTL", codec.readIfValid("14_100_200", TravelMode.DRIVING))
    assertNull("rolling-cache tile must expire", codec.readIfValid("14_101_200", TravelMode.DRIVING))
  }

  // 2
  @Test
  fun codec_evictionSparesPinned() {
    val dir = tempDir("codec2")
    val codec = TileBinaryCodec(dir, maxBytes = 1L)
    codec.writePinned(artifact("14_1_1", 5L), byteArrayOf(9))
    codec.writePinned(artifact("14_1_2", 5L), byteArrayOf(9))
    codec.write(artifact("14_2_1", 5L), TravelMode.DRIVING)
    codec.write(artifact("14_2_2", 5L), TravelMode.DRIVING)
    codec.write(artifact("14_2_3", 5L), TravelMode.DRIVING)
    assertEquals("over-budget rolling cache is evicted", 0, codec.getDiskStats().fileCount)
    assertTrue(File(dir, "offline_z14/14_1_1.bin").exists())
    assertTrue(File(dir, "offline_z14/14_1_2.bin").exists())
    assertNotNull(codec.readPinned("14_1_1"))
    assertEquals(2, codec.pinnedStats().fileCount)
  }

  // 3
  @Test
  fun codec_clearAllKeepsPinned() {
    val codec = TileBinaryCodec(tempDir("codec3"))
    codec.writePinned(artifact("14_3_3", 5L), byteArrayOf(7, 7))
    codec.write(artifact("14_3_4", 5L), TravelMode.DRIVING)
    codec.clearAll()
    assertEquals(0, codec.getDiskStats().fileCount)
    assertNotNull(codec.readPinned("14_3_3"))
    assertTrue(codec.hasPinned("14_3_3"))
    assertEquals(2, codec.readPinnedRaw("14_3_3")?.size)
  }

  // 4
  @Test
  fun codec_writeRefreshesPinnedCopy() {
    val codec = TileBinaryCodec(tempDir("codec4"))
    codec.writePinned(artifact("14_4_4", 1L), byteArrayOf(1))
    codec.write(artifact("14_4_4", 2L), TravelMode.DRIVING)
    assertEquals(2L, codec.readPinned("14_4_4")?.fetchedAtMs)
  }

  // 5
  @Test
  fun codec_emptyMarkerReadsAsEmptyArtifact() {
    val dir = tempDir("codec5")
    val codec = TileBinaryCodec(dir)
    val fetchedAt = 1_700_000_000_000L
    codec.writePinned(artifact("14_5_5", fetchedAt, empty = true), null)
    val marker = File(dir, "offline_z14/14_5_5.empty")
    assertTrue(marker.exists())
    // Simulate a DECODER_VERSION bump: only the marker is left.
    assertTrue(File(dir, "offline_z14/14_5_5.bin").delete())
    assertTrue(codec.hasPinned("14_5_5"))
    assertNull(codec.readPinnedRaw("14_5_5"))
    val art = codec.readPinned("14_5_5")
    assertNotNull(art)
    assertTrue(art!!.isEmptyDecoded)
    assertEquals("14_5_5", art.tileKey)
    assertEquals(marker.lastModified(), art.fetchedAtMs)
    assertTrue(art.graph.fromCache)
    assertNotNull(codec.readIfValid("14_5_5", TravelMode.DRIVING))
    codec.deletePinned(listOf("14_5_5"))
    assertFalse(codec.hasPinned("14_5_5"))
  }

  // 6
  @Test
  fun store_roundTrip_and_markInterrupted() {
    val file = File(tempDir("store"), OfflineRegionStore.FILE_NAME)
    val store = OfflineRegionStore(file)
    assertTrue(store.load().isEmpty())
    store.upsert(region("a", listOf("14_1_1", "14_1_2"), createdAtMs = 1L))
    store.upsert(region("b", listOf("14_1_2"), createdAtMs = 2L, status = OfflineRegionStatus.DOWNLOADING))
    val loaded = OfflineRegionStore(file).load()
    assertEquals(listOf("b", "a"), loaded.map { it.id })
    val a = loaded[1]
    assertEquals(region("a", listOf("14_1_1", "14_1_2"), createdAtMs = 1L), a)
    assertEquals(listOf(3L, 4L), a.mapRegionIds)
    assertEquals(2048L + 4096L, a.totalBytes)

    val after = store.markInterruptedAsPaused()
    assertEquals(OfflineRegionStatus.PAUSED, after.first { it.id == "b" }.status)
    assertEquals(OfflineRegionStatus.COMPLETE, after.first { it.id == "a" }.status)

    // update never re-adds a removed region
    store.remove("b")
    store.update("b") { it.copy(name = "x") }
    assertEquals(listOf("a"), store.load().map { it.id })

    // unknown format version or garbage -> empty, no crash
    file.writeText("{\"v\": 99, \"regions\": []}")
    assertTrue(store.load().isEmpty())
    file.writeText("not json")
    assertTrue(store.load().isEmpty())
  }

  // 7
  @Test
  fun math_bboxAndTiles() {
    val bands = mapOf(0.0 to 64..121, 30.0 to 81..144, 60.0 to 225..400)
    for ((lat, band) in bands) {
      val center = GeoPoint(lat, 10.0)
      val bbox = OfflineAreaMath.bboxAround(center, 10)
      val tiles = OfflineAreaMath.graphTiles(bbox)
      assertTrue("lat $lat: ${tiles.size} tiles not in $band", tiles.size in band)
      assertTrue(bbox.west < bbox.east && bbox.south < bbox.north)
      for (t in tiles) {
        val b = TileRoadGraphSource.computeTileBounds(t.z, t.x, t.y)
        val intersects = b.west <= bbox.east && b.east >= bbox.west && b.south <= bbox.north && b.north >= bbox.south
        assertTrue("tile ${t.key} must intersect the bbox", intersects)
      }
      val counts = OfflineAreaMath.RADIUS_CHOICES_KM.map { OfflineAreaMath.graphTiles(OfflineAreaMath.bboxAround(center, it)).size }
      assertTrue("tile count must grow with radius: $counts", counts[0] < counts[1] && counts[1] < counts[2])
      assertTrue(counts[2] <= OfflineAreaMath.MAX_GRAPH_TILES)
    }
    assertEquals("30.044, 31.236", OfflineAreaMath.coordLabel(GeoPoint(30.0444, 31.2357)))
    assertTrue(OfflineAreaMath.estimateBytes(100) > 0L)
  }

  // 8
  @Test
  fun math_antimeridian() {
    val bbox = OfflineAreaMath.bboxAround(GeoPoint(0.0, 179.95), 10)
    assertTrue("crossing bbox keeps west > east", bbox.west > bbox.east)
    assertTrue(bbox.west in -180.0..180.0 && bbox.east in -180.0..180.0)
    val boxes = OfflineAreaMath.mapBoxes(bbox)
    assertEquals(2, boxes.size)
    assertTrue(boxes.all { it.west <= it.east })
    val xs = OfflineAreaMath.graphTiles(bbox).map { it.x }.toSet()
    assertTrue(0 in xs)
    assertTrue((1 shl 14) - 1 in xs)
  }

  // 9
  @Test
  fun manager_keysSafeToDelete_refCounted() {
    val a = region("a", listOf("14_1_1", "14_1_2", "14_1_3"), 1L)
    val b = region("b", listOf("14_1_3", "14_1_4"), 2L)
    assertEquals(setOf("14_1_1", "14_1_2"), OfflineRegionManager.keysSafeToDelete(a, listOf(a, b)))
    assertEquals(setOf("14_1_4"), OfflineRegionManager.keysSafeToDelete(b, listOf(a, b)))
    assertEquals(setOf("14_1_3", "14_1_4"), OfflineRegionManager.keysSafeToDelete(b, listOf(b)))
    assertTrue(OfflineRegionManager.isUpdateAvailable(a, "https://tiles.test/v2/{z}/{x}/{y}.pbf"))
    assertFalse(OfflineRegionManager.isUpdateAvailable(a, a.tileUrlTemplate))
    assertFalse(OfflineRegionManager.isUpdateAvailable(a, ""))
  }

  // 10
  @Test
  fun downloader_skipsPinned_pinsEmpty_retries404(): Unit = runBlocking {
    val styleDir = tempDir("offline_src")
    val styleHits = AtomicInteger(0)
    val tileHits = ConcurrentHashMap<String, AtomicInteger>()
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          val path = chain.request().url.encodedPath
          if (chain.request().url.host == "style.test") {
            styleHits.incrementAndGet()
            okResponse(chain, 200, styleJson, "application/json")
          } else {
            val n = tileHits.getOrPut(path) { AtomicInteger(0) }.incrementAndGet()
            if (path == "/14/101/200.pbf" && n == 1) {
              okResponse(chain, 404, "", "text/plain")
            } else {
              okResponse(chain, 200, "", "application/x-protobuf")
            }
          }
        }
        .build()
    val source = TileRoadGraphSource(InMemoryTileDao(), styleDir, client = client, styleUrl = "https://style.test/style.json")
    val tiles = listOf(ZxyTile(14, 100, 200), ZxyTile(14, 101, 200))

    val first = CopyOnWriteArrayList<OfflineTileResult>()
    source.downloadTilesForOffline(tiles) { first += it }
    assertEquals(2, first.size)
    assertTrue("both tiles pinned: $first", first.all { it is OfflineTileResult.Pinned && it.fromNetwork })
    assertEquals(1, tileHits["/14/100/200.pbf"]?.get())
    assertEquals("404 retried once", 2, tileHits["/14/101/200.pbf"]?.get())
    assertEquals("initial style + one TileJSON refresh", 2, styleHits.get())
    assertTrue(File(styleDir, "offline_z14/14_100_200.empty").exists())
    assertTrue(File(styleDir, "offline_z14/14_101_200.empty").exists())
    assertTrue(source.pinnedBytesFor(tiles.map { it.key }) > 0L)

    val second = CopyOnWriteArrayList<OfflineTileResult>()
    source.downloadTilesForOffline(tiles) { second += it }
    assertEquals(2, second.size)
    assertTrue(second.all { it is OfflineTileResult.Pinned && !it.fromNetwork })
    assertEquals("second pass makes no HTTP call", 3, tileHits.values.sumOf { it.get() })
    assertEquals(2, styleHits.get())

    source.deletePinnedTiles(tiles.map { it.key })
    assertEquals(0L, source.pinnedBytesFor(tiles.map { it.key }))
  }

  // 11
  @Test
  fun fetchMissingTileKeys_servesPinnedWhenDebugOffline(): Unit = runBlocking {
    val styleDir = tempDir("offline_missing")
    val httpCalls = AtomicInteger(0)
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          httpCalls.incrementAndGet()
          okResponse(chain, 500, "", "text/plain")
        }
        .build()
    // Pin through a second codec on the same dir (the source's codec reads the same files).
    TileBinaryCodec(styleDir).writePinned(artifact("14_7_7", 1_000L), byteArrayOf(1, 2))
    val source = TileRoadGraphSource(InMemoryTileDao(), styleDir, client = client, styleUrl = "https://style.test/style.json")
    DebugNetworkSimulator.setOffline(true)
    assertTrue("debug build expected in unit tests", DebugNetworkSimulator.isOfflineBlocked())
    val out = source.fetchMissingTileKeys(setOf("14_7_7", "14_7_8"), TravelMode.DRIVING)
    assertEquals(listOf("14_7_7"), out.map { it.tileKey })
    assertEquals(0, httpCalls.get())
  }

  // 12
  @Test
  fun style_transformKeepsSourcesSpriteGlyphs() {
    val input =
      """
      {
        "version": 8,
        "sources": {"openmaptiles": {"type": "vector", "url": "https://tiles.test/planet"}},
        "sprite": "https://tiles.test/sprites/ofm_f384/ofm",
        "glyphs": "https://tiles.test/fonts/{fontstack}/{range}.pbf",
        "layers": [
          {"id": "background", "type": "background", "paint": {"background-color": "#f8f4f0"}},
          {"id": "water", "type": "fill", "source": "openmaptiles", "source-layer": "water", "paint": {"fill-color": "rgb(158,189,255)"}},
          {"id": "road_label", "type": "symbol", "source": "openmaptiles", "source-layer": "transportation_name",
           "layout": {"text-field": "{name}"}, "paint": {"text-color": "#333333", "text-halo-width": 1}}
        ]
      }
      """.trimIndent()
    val inRoot = JSONObject(input)
    for (out in listOf(DarkMapStyleGenerator.transformLightStyleToDarkJson(input), DarkMapStyleGenerator.transformLightStyleToSoftLightJson(input))) {
      val outRoot = JSONObject(out)
      assertEquals(inRoot.getJSONObject("sources").toString(), outRoot.getJSONObject("sources").toString())
      assertEquals(inRoot.getString("sprite"), outRoot.getString("sprite"))
      assertEquals(inRoot.getString("glyphs"), outRoot.getString("glyphs"))
    }
  }

  // Manager flow with fake map downloader + fake tile server: download -> COMPLETE -> delete.
  @Test
  fun manager_downloadCompletesThenDeleteRemovesPinned() {
    val dir = tempDir("offline_mgr")
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          if (chain.request().url.host == "style.test") okResponse(chain, 200, styleJson, "application/json")
          else okResponse(chain, 200, "", "application/x-protobuf")
        }
        .build()
    val source = TileRoadGraphSource(InMemoryTileDao(), dir, client = client, styleUrl = "https://style.test/style.json")
    val fakeMap = FakeOfflineMapDownloader()
    val manager =
      OfflineRegionManager(
        tileSource = source,
        store = OfflineRegionStore(File(dir, OfflineRegionStore.FILE_NAME)),
        mapDownloader = fakeMap,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        mainDispatcher = Dispatchers.Unconfined,
      )
    assertTrue(manager.downloadAround(GeoPoint(30.0444, 31.2357), 5, " Home "))
    assertFalse("one download at a time", manager.downloadAround(GeoPoint(30.0444, 31.2357), 5, ""))
    waitUntil { manager.state.value.active == null && manager.state.value.regions.firstOrNull()?.status == OfflineRegionStatus.COMPLETE }
    val r = manager.state.value.regions.single()
    assertEquals("Home", r.name)
    assertEquals(r.tileCount, r.graphTilesDone)
    assertEquals(listOf(10L), r.mapRegionIds)
    assertTrue(r.mapComplete)
    assertEquals("https://tiles.test/{z}/{x}/{y}.pbf", r.tileUrlTemplate)
    assertTrue(r.graphBytes > 0L)
    assertEquals(listOf(1), fakeMap.started)

    manager.delete(r.id)
    waitUntil { manager.state.value.regions.isEmpty() }
    assertEquals(0L, source.pinnedBytesFor(r.tileKeys))
    assertEquals(listOf(10L), fakeMap.deleted)
  }

  // Review 2: Update (COMPLETE + template changed) re-downloads every tile and invalidates the map region.
  @Test
  fun manager_updateForcesRedownloadAndRestampsTemplate() {
    val dir = tempDir("offline_upd")
    val tileHits = AtomicInteger(0)
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          if (chain.request().url.host == "style.test") {
            okResponse(chain, 200, styleJson, "application/json")
          } else {
            tileHits.incrementAndGet()
            okResponse(chain, 200, "", "application/x-protobuf")
          }
        }
        .build()
    val source = TileRoadGraphSource(InMemoryTileDao(), dir, client = client, styleUrl = "https://style.test/style.json")
    val fakeMap = FakeOfflineMapDownloader()
    val storeFile = File(dir, OfflineRegionStore.FILE_NAME)
    val manager =
      OfflineRegionManager(
        tileSource = source,
        store = OfflineRegionStore(storeFile),
        mapDownloader = fakeMap,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        mainDispatcher = Dispatchers.Unconfined,
      )
    assertTrue(manager.downloadAround(GeoPoint(30.0444, 31.2357), 5, ""))
    waitUntil { manager.state.value.active == null && manager.state.value.regions.firstOrNull()?.status == OfflineRegionStatus.COMPLETE }
    val r = manager.state.value.regions.single()
    val firstHits = tileHits.get()
    assertEquals(r.tileCount, firstHits)

    // A plain Resume of a complete, current area downloads no tile again.
    assertTrue(manager.resume(r.id))
    waitUntil { manager.state.value.active == null }
    assertEquals(firstHits, tileHits.get())
    assertTrue(fakeMap.refreshed.isEmpty())

    // The server template changed since the download: Update.
    OfflineRegionStore(storeFile).update(r.id) { it.copy(tileUrlTemplate = "https://tiles.test/old/{z}/{x}/{y}.pbf") }
    assertTrue(manager.resume(r.id))
    waitUntil { manager.state.value.active == null && manager.state.value.regions.single().tileUrlTemplate == "https://tiles.test/{z}/{x}/{y}.pbf" }
    assertEquals("every tile downloaded again", firstHits * 2, tileHits.get())
    assertEquals(listOf(10L), fakeMap.refreshed)
    assertEquals(OfflineRegionStatus.COMPLETE, manager.state.value.regions.single().status)
  }

  // Review 17: a real outage (IOException everywhere) reads as "no connection", and the map is not started.
  @Test
  fun manager_networkOutageReportsNoConnection() {
    val dir = tempDir("offline_outage")
    val client =
      OkHttpClient.Builder()
        .addInterceptor { _ -> throw java.net.UnknownHostException("no network") }
        .build()
    val fakeMap = FakeOfflineMapDownloader()
    val manager =
      OfflineRegionManager(
        tileSource = TileRoadGraphSource(InMemoryTileDao(), dir, client = client, styleUrl = "https://style.test/style.json"),
        store = OfflineRegionStore(File(dir, OfflineRegionStore.FILE_NAME)),
        mapDownloader = fakeMap,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        mainDispatcher = Dispatchers.Unconfined,
      )
    assertTrue(manager.downloadAround(GeoPoint(30.0444, 31.2357), 5, ""))
    waitUntil { manager.state.value.active == null && manager.state.value.regions.firstOrNull()?.status == OfflineRegionStatus.FAILED }
    assertEquals(OfflineRegionManager.ERROR_NO_CONNECTION, manager.state.value.lastError)
    assertTrue(fakeMap.started.isEmpty())
  }

  // Review 4: Cancel does not wait for an in-flight tile request.
  @Test
  fun downloader_cancelDoesNotWaitForInFlightCall(): Unit = runBlocking {
    val dir = tempDir("offline_cancel")
    val release = java.util.concurrent.CountDownLatch(1)
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          if (chain.request().url.host == "style.test") {
            okResponse(chain, 200, styleJson, "application/json")
          } else {
            release.await(20, java.util.concurrent.TimeUnit.SECONDS)
            okResponse(chain, 200, "", "application/x-protobuf")
          }
        }
        .build()
    val source = TileRoadGraphSource(InMemoryTileDao(), dir, client = client, styleUrl = "https://style.test/style.json")
    val job = launch(Dispatchers.IO) { source.downloadTilesForOffline(listOf(ZxyTile(14, 1, 1), ZxyTile(14, 1, 2))) { } }
    Thread.sleep(300L)
    val t0 = System.currentTimeMillis()
    job.cancelAndJoin()
    val waited = System.currentTimeMillis() - t0
    release.countDown()
    assertTrue("cancel took ${waited}ms", waited < 3_000L)
    assertFalse(TileBinaryCodec(dir).hasPinned("14_1_1"))
  }

  // Review 3: online, a pinned tile older than the TTL is served and also refetched.
  @Test
  fun corridor_refetchesExpiredPinnedTileWhileServingIt(): Unit = runBlocking {
    val dir = tempDir("offline_refetch")
    val tileHits = ConcurrentHashMap<String, AtomicInteger>()
    val client =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          if (chain.request().url.host == "style.test") {
            okResponse(chain, 200, styleJson, "application/json")
          } else {
            tileHits.getOrPut(chain.request().url.encodedPath) { AtomicInteger(0) }.incrementAndGet()
            okResponse(chain, 200, "", "application/x-protobuf")
          }
        }
        .build()
    val source = TileRoadGraphSource(InMemoryTileDao(), dir, client = client, styleUrl = "https://style.test/style.json")
    val center = GeoPoint(30.0444, 31.2357)
    val (_, needed) = source.computeRequiredTiles(center, 0.0, TravelMode.DRIVING, 3_000.0)
    val oldTile = needed[1]
    val freshTile = needed[2]
    val now = System.currentTimeMillis()
    val codec = TileBinaryCodec(dir)
    codec.writePinned(artifact(oldTile.key, now - 40L * 24L * 60L * 60L * 1000L), byteArrayOf(1))
    codec.writePinned(artifact(freshTile.key, now - 60_000L), byteArrayOf(1))
    val inMemory = needed.map { it.key }.toSet() - setOf(oldTile.key, freshTile.key)
    val emissions =
      source.fetchCorridorStreamWithWindow(center, 0.0, TravelMode.DRIVING, 3_000.0, alreadyInMemoryFreshKeys = inMemory).toList()
    val servedKeys = emissions.mapNotNull { it.getOrNull()?.tileKey }
    assertTrue("pinned copies served: $servedKeys", oldTile.key in servedKeys && freshTile.key in servedKeys)
    assertEquals(1, tileHits["/${oldTile.z}/${oldTile.x}/${oldTile.y}.pbf"]?.get())
    assertNull("fresh pinned tile is not refetched", tileHits["/${freshTile.z}/${freshTile.x}/${freshTile.y}.pbf"])
  }

  @Test
  fun manager_refusesWhenDebugOffline() {
    val dir = tempDir("offline_mgr_off")
    val manager =
      OfflineRegionManager(
        tileSource = TileRoadGraphSource(InMemoryTileDao(), dir, client = OkHttpClient()),
        store = OfflineRegionStore(File(dir, OfflineRegionStore.FILE_NAME)),
        mapDownloader = FakeOfflineMapDownloader(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        mainDispatcher = Dispatchers.Unconfined,
      )
    DebugNetworkSimulator.setOffline(true)
    assertFalse(manager.downloadAround(GeoPoint(30.0444, 31.2357), 5, ""))
    assertEquals(OfflineRegionManager.ERROR_NO_CONNECTION, manager.state.value.lastError)
  }

  // 13
  @Test
  fun section_downloadDisabledWithoutLocation_showsRows() {
    val state =
      OfflineRegionsUiState(
        regions =
          listOf(
            region("a", listOf("14_1_1"), 2L),
            region("b", listOf("14_1_2"), 1L, status = OfflineRegionStatus.PAUSED),
          ),
      )
    composeRule.setContent {
      MaterialTheme {
        OfflineRegionsSection(
          center = null,
          state = state,
          onDownload = { _, _ -> },
          onCancel = {},
          onResume = {},
          onDelete = {},
        )
      }
    }
    composeRule.onNodeWithTag("offline_section").assertExists()
    composeRule.onNodeWithTag("offline_download_button").assertIsNotEnabled()
    composeRule.onNodeWithTag("offline_region_a").assertExists()
    composeRule.onNodeWithTag("offline_region_b").assertExists()
    composeRule.onNodeWithTag("offline_delete_a").assertExists()
    composeRule.onNodeWithTag("offline_resume_b").assertExists()
  }

  @Test
  fun codec_refreshWithRawBytesUpdatesPbf() {
    val codec = TileBinaryCodec(tempDir("codec_pbf"))
    codec.writePinned(artifact("14_6_6", 1L), byteArrayOf(1))
    codec.write(artifact("14_6_6", 2L), TravelMode.DRIVING, byteArrayOf(5, 6))
    assertEquals(2, codec.readPinnedRaw("14_6_6")?.size)
    assertEquals(2L, codec.pinnedFetchedAtMs("14_6_6"))
  }

  @Test
  fun codec_refreshNeverResurrectsDeletedPinned() {
    val dir = tempDir("codec_resurrect")
    val codec = TileBinaryCodec(dir)
    codec.writePinned(artifact("14_7_7", 1L), byteArrayOf(1))
    codec.deletePinned(listOf("14_7_7"))
    codec.write(artifact("14_7_7", 2L), TravelMode.DRIVING, byteArrayOf(5))
    codec.refreshPinnedIfPresent(artifact("14_7_7", 3L), byteArrayOf(5))
    assertFalse(codec.hasPinned("14_7_7"))
    assertNull(codec.readPinnedRaw("14_7_7"))
  }

  @Test
  fun codec_sweepOrphanPinnedKeepsOwned() {
    val codec = TileBinaryCodec(tempDir("codec_orphan"))
    codec.writePinned(artifact("14_8_1", 1L), byteArrayOf(1))
    codec.writePinned(artifact("14_8_2", 1L), byteArrayOf(1))
    codec.writePinned(artifact("14_8_3", 1L, empty = true), null)
    assertEquals(4, codec.sweepOrphanPinned(setOf("14_8_1")))
    assertTrue(codec.hasPinned("14_8_1"))
    assertNotNull(codec.readPinnedRaw("14_8_1"))
    assertFalse(codec.hasPinned("14_8_2"))
    assertFalse(codec.hasPinned("14_8_3"))
  }
}
