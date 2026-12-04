package com.example.data.remote

import com.example.data.remote.OverpassMapDataSource.Companion.buildBboxQuery
import com.example.data.remote.OverpassMapDataSource.Companion.halveBboxMin200m
import android.util.Log
import com.example.config.AppConfig
import com.example.data.model.GeoPoint
import com.example.data.model.OverpassEndpointStats
import com.example.data.model.OverpassRequestLog
import com.example.data.model.TravelMode
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class OverpassEndpointClient(
  private val client: OkHttpClient,
  private val endpoints: List<String>,
  private val clockMs: () -> Long,
  private val hedgeDelayMs: Long,
  private val inFlightSemaphore: Semaphore,
  private val endpointCooldownUntilMs: ConcurrentHashMap<String, Long>,
  private val endpointFailureStreak: ConcurrentHashMap<String, Int>,
  private val endpointScore: ConcurrentHashMap<String, Double>,
  private val endpointStatsMap: ConcurrentHashMap<String, OverpassEndpointStats>,
  private val currentAttemptStartMs: AtomicLong,
  private val lastCellSizeMeters: AtomicInteger,
  private val activeHttpCalls: AtomicInteger,
  private val maxObservedConcurrentHttpCalls: AtomicInteger,
  private val _requestLogs: MutableStateFlow<List<OverpassRequestLog>>,
) {
  internal suspend fun executeOverpassHedged(
    initialBbox: GeoBbox,
    center: GeoPoint,
    mode: TravelMode,
    cellsCached: Int,
    cellsRequested: Int,
    servicePassOnly: Boolean = false,
    extraNodesOnly: Boolean = false,
    priorFailures: List<String> = emptyList(),
    logOnResult: Boolean = true,
  ): NetworkOutcome = coroutineScope {
    val startMs = clockMs()
    val ordered = rankEndpoints()
    val failures = priorFailures.toMutableList()
    var activeBbox = initialBbox
    var halvedOnce = false
    var cellMeters = 400
    lastCellSizeMeters.set(400)
    var lastError: Throwable? = null
    var lastEndpoint = ordered.firstOrNull() ?: AppConfig.OVERPASS_PRIMARY_URL
    var lastFailLog: OverpassRequestLog? = null

    if (ordered.isEmpty()) {
      return@coroutineScope NetworkOutcome(
        endpoint = lastEndpoint,
        rawJson = null,
        durationMs = 1L,
        failures = listOf("No endpoints configured"),
        error = IOException("No Overpass endpoints configured"),
        winningLog = null,
        cellMeters = cellMeters,
      )
    }

    val epA = ordered[0]
    val epB = ordered.getOrNull(1)
    lastEndpoint = epA

    val queryA = buildBboxQuery(activeBbox, mode, AppConfig.OVERPASS_QUERY_TIMEOUT_SEC, servicePassOnly, extraNodesOnly)
    val jobA =
      async {
        executeSingleHttpAttempt(
          url = epA,
          query = queryA,
          hedged = false,
          cellsCached = cellsCached,
          cellsFetchedOnSuccess = cellsRequested,
          logOnResult = logOnResult,
          cellMeters = cellMeters,
        )
      }

    val earlyA =
      if (epB != null && epB != epA) {
        withTimeoutOrNull(hedgeDelayMs) { jobA.await() }
      } else {
        jobA.await()
      }

    if (earlyA != null) {
      if (earlyA.rawJson != null) {
        return@coroutineScope NetworkOutcome(
          endpoint = earlyA.endpoint,
          rawJson = earlyA.rawJson,
          durationMs = (clockMs() - startMs).coerceAtLeast(1L),
          failures = failures,
          error = null,
          winningLog = attachPriorFailuresToLatestLog(earlyA.log, failures),
          cellMeters = cellMeters,
        )
      }
      val fEntry = "${shortHost(earlyA.endpoint)}: ${earlyA.status}"
      if (fEntry !in failures) failures += fEntry
      lastError = earlyA.error
      lastFailLog = earlyA.log
      if (earlyA.shouldHalveBbox && !halvedOnce) {
        activeBbox = halveBboxMin200m(activeBbox, center)
        halvedOnce = true
        cellMeters = 200
        lastCellSizeMeters.set(200)
      }
    } else if (epB != null) {
      // Hedge after hedgeDelayMs (default 2s) on epB; max 2 in flight via semaphore
      val queryB = buildBboxQuery(activeBbox, mode, AppConfig.OVERPASS_QUERY_TIMEOUT_SEC, servicePassOnly, extraNodesOnly)
      val jobB =
        async {
          executeSingleHttpAttempt(
            url = epB,
            query = queryB,
            hedged = true,
            cellsCached = cellsCached,
            cellsFetchedOnSuccess = cellsRequested,
            logOnResult = logOnResult,
            cellMeters = cellMeters,
          )
        }

      val (firstOutcome, secondJob) =
        select {
          jobA.onAwait { res -> res to jobB }
          jobB.onAwait { res -> res to jobA }
        }

      if (firstOutcome.rawJson != null) {
        secondJob.cancel(CancellationException("Hedge lost race"))
        return@coroutineScope NetworkOutcome(
          endpoint = firstOutcome.endpoint,
          rawJson = firstOutcome.rawJson,
          durationMs = (clockMs() - startMs).coerceAtLeast(1L),
          failures = failures,
          error = null,
          winningLog = attachPriorFailuresToLatestLog(firstOutcome.log, failures),
          cellMeters = cellMeters,
        )
      }

      val f1 = "${shortHost(firstOutcome.endpoint)}: ${firstOutcome.status}"
      if (f1 !in failures) failures += f1
      lastError = firstOutcome.error
      lastFailLog = firstOutcome.log

      val secondOutcome = secondJob.await()
      if (secondOutcome.rawJson != null) {
        return@coroutineScope NetworkOutcome(
          endpoint = secondOutcome.endpoint,
          rawJson = secondOutcome.rawJson,
          durationMs = (clockMs() - startMs).coerceAtLeast(1L),
          failures = failures,
          error = null,
          winningLog = attachPriorFailuresToLatestLog(secondOutcome.log, failures),
          cellMeters = cellMeters,
        )
      }

      val f2 = "${shortHost(secondOutcome.endpoint)}: ${secondOutcome.status}"
      if (f2 !in failures) failures += f2
      lastError = secondOutcome.error
      lastFailLog = secondOutcome.log
      if ((firstOutcome.shouldHalveBbox || secondOutcome.shouldHalveBbox) && !halvedOnce) {
        activeBbox = halveBboxMin200m(activeBbox, center)
        halvedOnce = true
        cellMeters = 200
        lastCellSizeMeters.set(200)
      }
    }

    // Try remaining endpoints sequentially if first/hedged endpoints failed
    val startRemainingIdx = if (earlyA == null && epB != null) 2 else 1
    for (idx in startRemainingIdx until ordered.size) {
      val url = ordered[idx]
      lastEndpoint = url
      val q = buildBboxQuery(activeBbox, mode, AppConfig.OVERPASS_QUERY_TIMEOUT_SEC, servicePassOnly, extraNodesOnly)
      val attempt =
        executeSingleHttpAttempt(
          url = url,
          query = q,
          hedged = false,
          cellsCached = cellsCached,
          cellsFetchedOnSuccess = cellsRequested,
          logOnResult = logOnResult,
          cellMeters = cellMeters,
        )
      if (attempt.rawJson != null) {
        return@coroutineScope NetworkOutcome(
          endpoint = attempt.endpoint,
          rawJson = attempt.rawJson,
          durationMs = (clockMs() - startMs).coerceAtLeast(1L),
          failures = failures,
          error = null,
          winningLog = attachPriorFailuresToLatestLog(attempt.log, failures),
          cellMeters = cellMeters,
        )
      }
      val fEntry = "${shortHost(attempt.endpoint)}: ${attempt.status}"
      if (fEntry !in failures) failures += fEntry
      lastError = attempt.error
      lastFailLog = attempt.log
      if (attempt.shouldHalveBbox && !halvedOnce) {
        activeBbox = halveBboxMin200m(activeBbox, center)
        halvedOnce = true
        cellMeters = 200
        lastCellSizeMeters.set(200)
      }
    }

    NetworkOutcome(
      endpoint = lastEndpoint,
      rawJson = null,
      durationMs = (clockMs() - startMs).coerceAtLeast(1L),
      failures = failures,
      error = lastError ?: IOException("Overpass mirrors exhausted"),
      winningLog = lastFailLog,
      cellMeters = cellMeters,
    )
  }

  internal fun attachPriorFailuresToLatestLog(
    winLog: OverpassRequestLog?,
    failures: List<String>,
  ): OverpassRequestLog? {
    if (winLog == null || failures.isEmpty()) return winLog
    val updated = winLog.copy(failures = failures.distinct())
    val cur = _requestLogs.value
    if (cur.isNotEmpty() && cur.first() == winLog) {
      _requestLogs.value = listOf(updated) + cur.drop(1)
    }
    return updated
  }

  internal suspend fun executeSingleHttpAttempt(
    url: String,
    query: String,
    hedged: Boolean,
    cellsCached: Int,
    cellsFetchedOnSuccess: Int,
    respectCooldownUpdate: Boolean = true,
    logOnResult: Boolean = true,
    cellMeters: Int = 400,
  ): AttemptOutcome {
    inFlightSemaphore.acquire()
    val startMs = clockMs()
    currentAttemptStartMs.set(startMs)
    val concurrent = activeHttpCalls.incrementAndGet()
    maxObservedConcurrentHttpCalls.updateAndGet { prev -> maxOf(prev, concurrent) }

    val encodedData = URLEncoder.encode(query, "UTF-8")
    val payload = "data=$encodedData"
    val requestHeaders =
      linkedMapOf(
        "User-Agent" to AppConfig.USER_AGENT,
        "Accept" to "*/*",
        "Content-Type" to "application/x-www-form-urlencoded",
      )

    val timing = TimingCapture()
    val request =
      Request.Builder()
        .url(url)
        .header("User-Agent", AppConfig.USER_AGENT)
        .header("Accept", "*/*")
        .header("Content-Type", "application/x-www-form-urlencoded")
        .tag(TimingCapture::class.java, timing)
        .post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        .build()

    val host = shortHost(url)
    try {
      client.newCall(request).awaitExecute().use { response ->
        val dur = (clockMs() - startMs).coerceAtLeast(1L)
        val proto = response.protocol.toString()
        val bodyStr = response.body?.string()
        val sizeKb = (bodyStr?.toByteArray(Charsets.UTF_8)?.size ?: 0) / 1024.0
        val respHeadersSummary =
          listOfNotNull(
            response.header("Server")?.takeIf { it.isNotBlank() }?.let { "srv=${it.take(24)}" },
            response.header("Content-Type")?.takeIf { it.isNotBlank() }?.let { "ct=${it.substringBefore(';').take(24)}" },
            response.header("Retry-After")?.takeIf { it.isNotBlank() }?.let { "ra=$it" },
          ).joinToString(" ").takeIf { it.isNotBlank() }

        if (response.isSuccessful && !bodyStr.isNullOrBlank()) {
          if (respectCooldownUpdate) {
            recordEndpointSuccess(url)
          }
          val log =
            OverpassRequestLog(
              endpoint = url,
              durationMs = dur,
              cellsFetched = cellsFetchedOnSuccess,
              cellsCached = cellsCached,
              succeeded = true,
              timestampMs = clockMs(),
              source = "overpass",
              method = "POST",
              protocol = proto,
              requestHeaders = requestHeaders,
              queryText = query,
              encodedLength = payload.length,
              status = response.code.toString(),
              responseSizeKb = sizeKb,
              hedged = hedged,
              cancelled = false,
              cooldownSummary = formatCooldownSummary(),
              dnsMs = timing.dnsMs,
              connectMs = timing.connectMs,
              tlsMs = timing.tlsMs,
              firstByteMs = timing.firstByteMs,
              responseHeadersSummary = respHeadersSummary,
            )
          if (logOnResult) appendLog(log)
          return AttemptOutcome(
            endpoint = url,
            rawJson = bodyStr,
            durationMs = dur,
            status = response.code.toString(),
            shouldHalveBbox = false,
            rateLimited429 = false,
            retryAfterMs = null,
            error = null,
            log = log,
          )
        }

        val code = response.code
        val statusLabel = if (response.isSuccessful) "EMPTY" else "HTTP $code"
        val snippet = bodyStr?.take(300)
        var retryAfterMs: Long? = null
        var shouldHalve = false

        endpointStatsMap[host] =
          OverpassEndpointStats(
            host = host,
            lastStatus = statusLabel,
            durationMs = dur,
            cellMeters = cellMeters,
            edgesAdded = 0,
          )

        if (respectCooldownUpdate) {
          when {
            code == 406 -> {
              val backoff = maxOf(AppConfig.OVERPASS_REJECT_406_COOLDOWN_MS, recordEndpointPenalty(url))
              endpointCooldownUntilMs[url] = clockMs() + backoff
              Log.w(
                TAG,
                "Overpass 406 from $host; headers=$requestHeaders body=${snippet.orEmpty()}",
              )
            }
            code == 429 -> {
              val raHeader = response.header("Retry-After")?.trim()?.toLongOrNull()
              retryAfterMs = (raHeader?.times(1000L) ?: AppConfig.OVERPASS_DEFAULT_429_WAIT_MS).coerceAtLeast(500L)
              val backoff = recordEndpointPenalty(url)
              val cooldown = maxOf(retryAfterMs, backoff)
              endpointCooldownUntilMs[url] = clockMs() + cooldown
            }
            code == 504 -> {
              endpointCooldownUntilMs[url] = clockMs() + recordEndpointPenalty(url)
              shouldHalve = true
            }
            code in 500..599 -> {
              endpointCooldownUntilMs[url] = clockMs() + recordEndpointPenalty(url)
              shouldHalve = true
            }
          }
        }

        val log =
          OverpassRequestLog(
            endpoint = url,
            durationMs = dur,
            cellsFetched = 0,
            cellsCached = cellsCached,
            failures = listOf("$host: $statusLabel"),
            succeeded = false,
            timestampMs = clockMs(),
            source = "overpass",
            method = "POST",
            protocol = proto,
            requestHeaders = requestHeaders,
            queryText = query,
            encodedLength = payload.length,
            status = code.toString(),
            responseSizeKb = sizeKb,
            responseSnippet = if (code == 406 || !snippet.isNullOrBlank()) snippet else null,
            hedged = hedged,
            cancelled = false,
            cooldownSummary = formatCooldownSummary(),
            dnsMs = timing.dnsMs,
            connectMs = timing.connectMs,
            tlsMs = timing.tlsMs,
            firstByteMs = timing.firstByteMs,
            responseHeadersSummary = respHeadersSummary,
          )
        if (logOnResult) appendLog(log)
        return AttemptOutcome(
          endpoint = url,
          rawJson = null,
          durationMs = dur,
          status = statusLabel,
          shouldHalveBbox = shouldHalve,
          rateLimited429 = code == 429,
          retryAfterMs = retryAfterMs,
          error = IOException("Overpass $statusLabel"),
          log = log,
        )
      }
    } catch (ce: CancellationException) {
      val dur = (clockMs() - startMs).coerceAtLeast(1L)
      if (logOnResult) {
        appendLog(
          OverpassRequestLog(
            endpoint = url,
            durationMs = dur,
            cellsFetched = 0,
            cellsCached = cellsCached,
            failures = listOf("$host: Cancelled"),
            succeeded = false,
            timestampMs = clockMs(),
            source = "overpass",
            method = "POST",
            protocol = "http/1.1",
            requestHeaders = requestHeaders,
            queryText = query,
            encodedLength = payload.length,
            status = "CANCELLED",
            hedged = hedged,
            cancelled = true,
            cooldownSummary = formatCooldownSummary(),
            dnsMs = timing.dnsMs,
            connectMs = timing.connectMs,
            tlsMs = timing.tlsMs,
            firstByteMs = timing.firstByteMs,
          )
        )
      }
      throw ce
    } catch (t: Throwable) {
      val dur = (clockMs() - startMs).coerceAtLeast(1L)
      val isTimeout = t is SocketTimeoutException || (t.message?.contains("timeout", ignoreCase = true) == true)
      if (respectCooldownUpdate) {
        endpointCooldownUntilMs[url] = clockMs() + recordEndpointPenalty(url)
      }
      val statusStr = if (isTimeout) "TIMEOUT" else (t::class.java.simpleName)
      endpointStatsMap[host] =
        OverpassEndpointStats(
          host = host,
          lastStatus = statusStr,
          durationMs = dur,
          cellMeters = cellMeters,
          edgesAdded = 0,
        )
      val log =
        OverpassRequestLog(
          endpoint = url,
          durationMs = dur,
          cellsFetched = 0,
          cellsCached = cellsCached,
          failures = listOf("$host: ${t.message ?: statusStr}"),
          succeeded = false,
          timestampMs = clockMs(),
          source = "overpass",
          method = "POST",
          protocol = "http/1.1",
          requestHeaders = requestHeaders,
          queryText = query,
          encodedLength = payload.length,
          status = statusStr,
          responseSnippet = t.message?.take(300),
          hedged = hedged,
          cancelled = false,
          cooldownSummary = formatCooldownSummary(),
          dnsMs = timing.dnsMs,
          connectMs = timing.connectMs,
          tlsMs = timing.tlsMs,
          firstByteMs = timing.firstByteMs,
        )
      if (logOnResult) appendLog(log)
      Log.w(TAG, "Overpass attempt failed on $host: ${t.message}")
      return AttemptOutcome(
        endpoint = url,
        rawJson = null,
        durationMs = dur,
        status = statusStr,
        shouldHalveBbox = isTimeout,
        rateLimited429 = false,
        retryAfterMs = null,
        error = t,
        log = log,
      )
    } finally {
      if (activeHttpCalls.decrementAndGet() <= 0) {
        currentAttemptStartMs.compareAndSet(startMs, 0L)
      }
      inFlightSemaphore.release()
    }
  }

  internal suspend fun Call.awaitExecute(): Response =
    suspendCancellableCoroutine { cont ->
      cont.invokeOnCancellation { cancel() }
      enqueue(
        object : Callback {
          override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
          }

          override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) {
              cont.resume(response)
            } else {
              response.close()
            }
          }
        }
      )
    }

  internal fun rankEndpoints(): List<String> {
    if (endpoints.isEmpty()) return emptyList()
    val now = clockMs()
    val (ready, cooled) = endpoints.partition { (endpointCooldownUntilMs[it] ?: 0L) <= now }
    val sortedReady =
      ready.sortedWith(
        compareByDescending<String> { endpointScore[it] ?: 0.0 }
          .thenBy { endpoints.indexOf(it) }
      )
    val sortedCooled =
      cooled.sortedBy { endpointCooldownUntilMs[it] ?: 0L }
    return sortedReady + sortedCooled
  }

  internal fun recordEndpointSuccess(url: String) {
    endpointCooldownUntilMs.remove(url)
    endpointFailureStreak.remove(url)
    endpointScore[url] = ((endpointScore[url] ?: 0.0) + 1.0).coerceAtMost(10.0)
  }

  internal fun recordEndpointPenalty(url: String): Long {
    val streak = (endpointFailureStreak[url] ?: 0) + 1
    endpointFailureStreak[url] = streak
    endpointScore[url] = ((endpointScore[url] ?: 0.0) - 1.5).coerceAtLeast(-5.0)
    val shift = (streak - 1).coerceIn(0, 4)
    return minOf(AppConfig.OVERPASS_ENDPOINT_COOLDOWN_MS * (1L shl shift), AppConfig.OVERPASS_MAX_BACKOFF_MS)
  }

  internal fun formatCooldownSummary(): String {
    val now = clockMs()
    val active =
      endpointCooldownUntilMs.entries
        .mapNotNull { (url, until) ->
          val remSec = (until - now) / 1000L
          if (remSec > 0L) "${shortHost(url)}=${remSec}s" else null
        }
    return if (active.isEmpty()) "" else active.joinToString(",")
  }

  internal fun shortHost(url: String): String =
    runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)

  internal fun appendLog(log: OverpassRequestLog) {
    _requestLogs.value = (listOf(log) + _requestLogs.value).take(24)
  }
}

internal data class AttemptOutcome(
  val endpoint: String,
  val rawJson: String?,
  val durationMs: Long,
  val status: String,
  val shouldHalveBbox: Boolean,
  val rateLimited429: Boolean,
  val retryAfterMs: Long?,
  val error: Throwable?,
  val log: OverpassRequestLog?,
)

internal data class NetworkOutcome(
  val endpoint: String,
  val rawJson: String?,
  val durationMs: Long,
  val failures: List<String>,
  val error: Throwable?,
  val winningLog: OverpassRequestLog?,
  val cellMeters: Int,
)

internal class TimingCapture {
  @Volatile var callStartMs: Long = 0L
  @Volatile var dnsStartMs: Long = 0L
  @Volatile var dnsMs: Long? = null
  @Volatile var connectStartMs: Long = 0L
  @Volatile var connectMs: Long? = null
  @Volatile var tlsStartMs: Long = 0L
  @Volatile var tlsMs: Long? = null
  @Volatile var firstByteMs: Long? = null
}

private const val TAG = "OverpassData"
