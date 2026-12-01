package com.example.data.offline.search

import android.util.Log
import com.example.data.local.SavedPinRepository
import com.example.data.model.DistanceKind
import com.example.data.model.GeoPoint
import com.example.data.model.SearchPlaceResult
import com.example.domain.GeoMath
import com.example.domain.LocalRoadSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Offline place search over the names of downloaded areas ([OfflineSearchDatabase]). No network. */
class OfflineNameSearch(private val dao: OfflineNameDao, private val timeoutMs: Long = SEARCH_TIMEOUT_MS) {

  /** Returns [] when the index is empty, the query normalizes to nothing, or the database fails. Never throws (except cancellation). */
  suspend fun search(query: String, near: GeoPoint?, limit: Int = 8): List<SearchPlaceResult> {
    val match = buildMatch(query) ?: return emptyList()
    val rows =
      try {
        // Bounded: a spinner must never wait on a huge prefix match or a busy index database.
        withTimeoutOrNull(timeoutMs) {
          if (near != null) dao.matchNear(match, near.lat, near.lon, CANDIDATE_LIMIT) else dao.match(match, CANDIDATE_LIMIT)
        } ?: return emptyList()
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Log.w("OfflineNameSearch", "Offline name search failed", t)
        return emptyList()
      }
    return rank(query, near, rows, limit)
  }

  /** What executeSearch shows (Everywhere scope). */
  data class SearchChoice(
    val results: List<SearchPlaceResult>,
    /** Results come from the downloaded areas' index (caption shown, no road distances). */
    val offline: Boolean,
    /** Online failed and the offline index has nothing either. */
    val failed: Boolean,
  )

  companion object {
    /** FTS candidates fetched before the Kotlin re-rank. */
    const val CANDIDATE_LIMIT = 200

    /** Max wait for the offline index; empty result after that. */
    const val SEARCH_TIMEOUT_MS = 4_000L

    private const val MAX_TOKENS = 6
    private val FTS_KEYWORDS = setOf("OR", "AND", "NOT", "NEAR")

    /**
     * Query text -> FTS4 prefix query `tok1* tok2*` (implicit AND), using the same [OfflineNameIndexBuilder.ftsText]
     * as the index. Tokens are letters/digits/marks only; FTS keywords are dropped; max 6 tokens. Null when nothing remains.
     */
    fun buildMatch(query: String): String? {
      val text = OfflineNameIndexBuilder.ftsText(query)
      if (text.isEmpty()) return null
      val tokens =
        text.split(' ')
          .filter { it.isNotEmpty() }
          .filter { tok -> tok.none { it == '"' || it == '*' || it == '-' || it == ':' } }
          .filter { it !in FTS_KEYWORDS }
          .distinct()
          .take(MAX_TOKENS)
      if (tokens.isEmpty()) return null
      return tokens.joinToString(" ") { "$it*" }
    }

    /** Stable, negative, never collides with Nominatim ids or tile POI ids (-3e9 range). */
    fun placeIdFor(rowId: Long): Long = -(5_000_000_000L + rowId)

    /** Pure: name score desc, then distance to [near] asc, then row id; mapped to [SearchPlaceResult]. */
    fun rank(query: String, near: GeoPoint?, rows: List<OfflineNameEntity>, limit: Int): List<SearchPlaceResult> {
      if (rows.isEmpty() || limit <= 0) return emptyList()
      data class Scored(val row: OfflineNameEntity, val score: Int, val dist: Double)
      val scored =
        rows.distinctBy { it.id }.map { row ->
          val score =
            LocalRoadSearchIndex.scoreNameMatch(query, listOfNotNull(row.nameAr, row.nameEn, row.primaryName, row.secondaryName))
          val dist = if (near != null) GeoMath.haversineMeters(near, GeoPoint(row.lat, row.lon)) else 0.0
          Scored(row, score, dist)
        }
      return scored
        .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.dist }.thenBy { it.row.id })
        .take(limit)
        .map { toResult(it.row) }
    }

    fun toResult(row: OfflineNameEntity): SearchPlaceResult =
      SearchPlaceResult(
        placeId = placeIdFor(row.id),
        primaryName = row.primaryName,
        secondaryName = row.secondaryName,
        point = GeoPoint(row.lat, row.lon),
        distanceMeters = null,
        distanceKind = DistanceKind.UNAVAILABLE,
        nameAr = row.nameAr,
        nameEn = row.nameEn,
        placeType = row.placeType,
        isStreet = row.kind == OfflineNameIndexBuilder.KIND_STREET,
        streetLines = if (row.kind == OfflineNameIndexBuilder.KIND_STREET) SavedPinRepository.deserializeStreetLines(row.linesJson) else emptyList(),
      )

    /**
     * Pure "Everywhere" decision: online results when there are any; else the offline index results;
     * "failed" only when online failed and the offline index has nothing.
     */
    fun chooseSearchResults(online: Result<List<SearchPlaceResult>>, offline: List<SearchPlaceResult>): SearchChoice {
      val onlineList = online.getOrNull()
      return when {
        !onlineList.isNullOrEmpty() -> SearchChoice(onlineList, offline = false, failed = false)
        offline.isNotEmpty() -> SearchChoice(offline, offline = true, failed = false)
        onlineList == null -> SearchChoice(emptyList(), offline = false, failed = true)
        else -> SearchChoice(emptyList(), offline = false, failed = false)
      }
    }
  }
}
