package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
import com.jagapathi.immichtv.util.MonotonicClock
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModelTest {

    private lateinit var immich: FakeImmich
    private var nowMillis = 1_000L

    @Before
    fun setUp() {
        nowMillis = 1_000L
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData
    ): TimelineViewModel {
        immich = FakeImmich(handler)
        return TimelineViewModel(
            TimelineQuery.Library,
            immich.apiService,
            immich.repository,
            VideoPlayerFactory { throw UnsupportedOperationException("Not used in these tests") },
            MonotonicClock { nowMillis }
        )
    }

    private suspend fun TimelineViewModel.awaitLayout(predicate: (TimelineLayout) -> Boolean = { true }) =
        (state.await { it is TimelineUiState.Ready && predicate(it.layout) } as TimelineUiState.Ready).layout

    private val buckets = """[{"timeBucket": "2024-05-01", "count": 2}, {"timeBucket": "2024-04-01", "count": 1}]"""

    private fun bucket(vararg ids: String) = """
        {"id": [${ids.joinToString { "\"$it\"" }}],
         "fileCreatedAt": [${ids.joinToString { "\"2024-05-01T10:00:00\"" }}],
         "localOffsetHours": [${ids.joinToString { "0" }}],
         "isImage": [${ids.joinToString { "true" }}],
         "isFavorite": [${ids.joinToString { "false" }}],
         "duration": [${ids.joinToString { "null" }}],
         "thumbhash": [${ids.joinToString { "null" }}]}
    """

    @Test
    fun `lists months first and loads their assets on demand`() = runBlocking {
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson(buckets)
                else -> respondJson(bucket("a1", "a2"))
            }
        }

        val listed = viewModel.awaitLayout()
        assertEquals(listOf("2024-05-01", "2024-04-01"), listed.months.map { it.bucket })
        assertTrue(listed.months.all { it.assets == null })

        viewModel.loadMonths(0..0)
        val loaded = viewModel.awaitLayout { it.months[0].assets != null }
        assertEquals(listOf("a1", "a2"), loaded.months[0].assets?.map { it.id })
        assertNull(loaded.months[1].assets)

        val listRequest = immich.requests.first { it.url.encodedPath == "/api/timeline/buckets" }
        assertEquals("timeline", listRequest.url.parameters["visibility"])
        assertEquals("true", listRequest.url.parameters["withPartners"])
        assertEquals("true", listRequest.url.parameters["withStacked"])
        assertEquals("Bearer token", listRequest.headers["Authorization"])
        val bucketRequest = immich.requests.first { it.url.encodedPath == "/api/timeline/bucket" }
        assertEquals("2024-05-01T00:00:00.000Z", bucketRequest.url.parameters["timeBucket"])

        assertEquals(
            "http://immich.local/api/assets/a1/thumbnail?size=thumbnail",
            viewModel.thumbnailUrl("a1")
        )
        assertEquals("http://immich.local/api/assets/a1/thumbnail?size=preview", viewModel.previewUrl("a1"))
        assertEquals("http://immich.local/api/assets/a1/video/playback", viewModel.videoUrl("a1"))
    }

    @Test
    fun `a month that fails to load reports why and loads when asked again`() = runBlocking<Unit> {
        var failNext = true
        val viewModel = viewModel { request ->
            when {
                request.url.encodedPath == "/api/timeline/buckets" -> respondJson(buckets)
                failNext -> {
                    failNext = false
                    respondJson("""{"message": "boom"}""", HttpStatusCode.InternalServerError)
                }
                else -> respondJson(bucket("a1", "a2"))
            }
        }
        viewModel.awaitLayout()

        viewModel.loadMonths(0..0)
        val error = viewModel.monthError.await { it != null }
        assertEquals(
            MonthError(UiText(R.string.error_load_some_photos, UiText(R.string.error_server, 500)), isSessionExpired = false),
            error
        )
        assertNull((viewModel.state.value as TimelineUiState.Ready).layout.months[0].assets)

        viewModel.loadMonths(0..0)
        assertNotNull(viewModel.awaitLayout { it.months[0].assets != null }.months[0].assets)
        viewModel.monthError.await { it == null }
    }

    @Test
    fun `month load returning 401 flags session expiration`() = runBlocking {
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson(buckets)
                else -> respondJson("{}", HttpStatusCode.Unauthorized)
            }
        }
        viewModel.awaitLayout()

        viewModel.loadMonths(0..0)
        val error = viewModel.monthError.await { it != null }
        assertEquals(
            MonthError(UiText(R.string.error_load_some_photos, UiText(R.string.error_session_expired)), isSessionExpired = true),
            error
        )
    }

    @Test
    fun `a failed timeline shows an error until a retry succeeds`() = runBlocking {
        var fail = true
        val viewModel = viewModel {
            if (fail) respondJson("{}", HttpStatusCode.Unauthorized) else respondJson(buckets)
        }

        val error = viewModel.state.await { it is TimelineUiState.Error } as TimelineUiState.Error
        assertEquals(
            UiText(R.string.error_load_photos, UiText(R.string.error_session_expired)),
            error.message
        )
        assertTrue(error.isSessionExpired)

        fail = false
        viewModel.retry()
        assertEquals(2, viewModel.awaitLayout().months.size)
    }

    @Test
    fun `retryFailedMonths reloads failed months and full retry clears monthError`() = runBlocking<Unit> {
        var failMonth = true
        val viewModel = viewModel { request ->
            when {
                request.url.encodedPath == "/api/timeline/buckets" -> respondJson(buckets)
                failMonth -> respondJson("{}", HttpStatusCode.InternalServerError)
                else -> respondJson(bucket("a1", "a2"))
            }
        }
        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready

        viewModel.loadMonths(0..0)
        assertNotNull(viewModel.monthError.await { it != null })

        // Full reload resets the stale month error even when the month itself stays unloaded.
        viewModel.retry()
        viewModel.monthError.await { it == null }
        viewModel.state.await { it is TimelineUiState.Ready && it.loadId > initial.loadId && it.layout.months[0].assets == null }

        viewModel.loadMonths(0..0)
        assertNotNull(viewModel.monthError.await { it != null })

        failMonth = false
        viewModel.retryFailedMonths()
        assertNotNull(viewModel.awaitLayout { it.months[0].assets != null }.months[0].assets)
        viewModel.monthError.await { it == null }
    }

    @Test
    fun `loadId increments on full reload so resumed grids re-request unloaded months`() = runBlocking {
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson("""[{"timeBucket": "2024-05-01", "count": 1}]""")
                "/api/timeline/bucket" -> respondJson(
                    """{"id": ["a1"], "isImage": [true], "isFavorite": [false], "fileCreatedAt": ["2024-05-01T00:00:00Z"]}"""
                )
                else -> error("Unexpected ${request.url}")
            }
        }

        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready
        viewModel.loadMonths(0..0)
        val populated = viewModel.state.await {
            it is TimelineUiState.Ready && it.layout.months[0].assets != null
        } as TimelineUiState.Ready
        assertEquals(initial.loadId, populated.loadId)

        viewModel.retry()
        val reloaded = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId != initial.loadId
        } as TimelineUiState.Ready
        assertEquals(initial.loadId + 1, reloaded.loadId)
        assertNull(reloaded.layout.months[0].assets)
    }

    @Test
    fun `in-flight month load from a previous loadId cannot populate a reloaded timeline or set monthError`() = runBlocking {
        val firstBucketStarted = CompletableDeferred<Unit>()
        val releaseFirstBucket = CompletableDeferred<Unit>()
        var bucketCalls = 0
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson("""[{"timeBucket": "2024-05-01", "count": 1}]""")
                "/api/timeline/bucket" -> {
                    bucketCalls++
                    if (bucketCalls == 1) {
                        firstBucketStarted.complete(Unit)
                        releaseFirstBucket.await()
                    }
                    respondJson(bucket("a1"))
                }
                else -> error("Unexpected ${request.url}")
            }
        }

        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready
        viewModel.loadMonths(0..0)
        firstBucketStarted.await()

        viewModel.retry()
        val reloaded = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId != initial.loadId
        } as TimelineUiState.Ready
        releaseFirstBucket.complete(Unit)

        assertNull(reloaded.layout.months[0].assets)
        assertNull(viewModel.monthError.value)
    }

    @Test
    fun `refreshIfStale skips when fresh, preserves loaded months when unchanged, and reloads when buckets change`() = runBlocking {
        var bucketResponse = """[{"timeBucket": "2024-05-01", "count": 1}]"""
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson(bucketResponse)
                "/api/timeline/bucket" -> respondJson(bucket("a1"))
                else -> error("Unexpected ${request.url}")
            }
        }

        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready
        viewModel.loadMonths(0..0)
        viewModel.awaitLayout { it.months[0].assets != null }
        val bucketRequestsAfterInit = immich.requests.count { it.url.encodedPath == "/api/timeline/buckets" }

        // Below staleness threshold: no network request.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshIfStale()
        assertEquals(bucketRequestsAfterInit, immich.requests.count { it.url.encodedPath == "/api/timeline/buckets" })

        // Past staleness threshold with identical buckets: fetches silently without resetting loadId or loaded assets.
        nowMillis += 1L
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertEquals(bucketRequestsAfterInit + 1, immich.requests.count { it.url.encodedPath == "/api/timeline/buckets" })
        val afterUnchanged = viewModel.state.value as TimelineUiState.Ready
        assertEquals(initial.loadId, afterUnchanged.loadId)
        assertNotNull(afterUnchanged.layout.months[0].assets)
        assertFalse(viewModel.isRefreshing.value)

        // Past staleness threshold with new photo count: reloads with a new loadId.
        bucketResponse = """[{"timeBucket": "2024-05-01", "count": 2}]"""
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val updated = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId != initial.loadId
        } as TimelineUiState.Ready
        assertEquals(2, updated.layout.months[0].count)
        assertNull(updated.layout.months[0].assets)
    }

    @Test
    fun `refreshIfStale keeps ready content on transient error but surfaces 401 session expiration`() = runBlocking {
        var nextStatus: HttpStatusCode? = null
        val viewModel = viewModel {
            when (val status = nextStatus) {
                null -> respondJson(buckets)
                else -> respondJson("{}", status)
            }
        }
        viewModel.awaitLayout()

        // Transient server error while waking from sleep shouldn't wipe already-loaded photos.
        nextStatus = HttpStatusCode.ServiceUnavailable
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertTrue(viewModel.state.value is TimelineUiState.Ready)

        // Explicit HTTP 401 should surface the Sign in again error screen.
        nextStatus = HttpStatusCode.Unauthorized
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val error = viewModel.state.await { it is TimelineUiState.Error } as TimelineUiState.Error
        assertTrue(error.isSessionExpired)
    }

    @Test
    fun `manual refresh reloads even when bucket counts match and reports errors`() = runBlocking {
        var fail = false
        val viewModel = viewModel {
            if (fail) respondJson("{}", HttpStatusCode.InternalServerError) else respondJson(buckets)
        }
        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready

        viewModel.refresh()
        val refreshed = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId == initial.loadId + 1
        } as TimelineUiState.Ready
        assertEquals(initial.loadId + 1, refreshed.loadId)
        assertFalse(viewModel.isRefreshing.value)

        fail = true
        viewModel.refresh()
        val error = viewModel.state.await { it is TimelineUiState.Error } as TimelineUiState.Error
        assertFalse(error.isSessionExpired)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `manual refresh supersedes an in-flight silent refreshIfStale`() = runBlocking {
        val silentStarted = CompletableDeferred<Unit>()
        val releaseSilent = CompletableDeferred<Unit>()
        var calls = 0
        val viewModel = viewModel {
            calls++
            when (calls) {
                1 -> respondJson("""[{"timeBucket": "2024-05-01", "count": 1}]""")
                2 -> {
                    silentStarted.complete(Unit)
                    releaseSilent.await()
                    respondJson("""[{"timeBucket": "2024-05-01", "count": 99}]""")
                }
                else -> respondJson("""[{"timeBucket": "2024-05-01", "count": 2}]""")
            }
        }
        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready

        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        val silentJob = viewModel.activeRefreshJob
        silentStarted.await()

        viewModel.refresh()
        val manualJob = viewModel.activeRefreshJob
        manualJob?.join()
        val afterManual = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId == initial.loadId + 1
        } as TimelineUiState.Ready
        assertEquals(2, afterManual.layout.months.single().count)
        assertFalse(viewModel.isRefreshing.value)

        // Letting the superseded silent request finish must not overwrite the newer manual result.
        releaseSilent.complete(Unit)
        silentJob?.join()
        val finalState = viewModel.state.value as TimelineUiState.Ready
        assertEquals(initial.loadId + 1, finalState.loadId)
        assertEquals(2, finalState.layout.months.single().count)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `refreshIfStale retries transient error when stale but does not auto-retry 401`() = runBlocking {
        var nextStatus: HttpStatusCode? = HttpStatusCode.InternalServerError
        val viewModel = viewModel {
            when (val status = nextStatus) {
                null -> respondJson(buckets)
                else -> respondJson("{}", status)
            }
        }
        val transientError = viewModel.state.await { it is TimelineUiState.Error } as TimelineUiState.Error
        assertFalse(transientError.isSessionExpired)
        val requestsAfterTransient = immich.requests.size

        // Fresh transient error: not retried yet.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshIfStale()
        assertEquals(requestsAfterTransient, immich.requests.size)

        // Stale transient error: retries automatically and hits 401.
        nextStatus = HttpStatusCode.Unauthorized
        nowMillis += 1L
        viewModel.refreshIfStale()
        val expiredError = viewModel.state.await {
            it is TimelineUiState.Error && it.isSessionExpired
        } as TimelineUiState.Error
        assertTrue(expiredError.isSessionExpired)
        val requestsAfter401 = immich.requests.size

        // Stale 401 error: must not auto-retry without user re-authentication.
        nextStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        assertEquals(requestsAfter401, immich.requests.size)
        assertTrue((viewModel.state.value as TimelineUiState.Error).isSessionExpired)
    }

    @Test
    fun `retry cancels an in-flight manual refresh and resets isRefreshing`() = runBlocking {
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        var calls = 0
        val viewModel = viewModel {
            calls++
            when (calls) {
                1 -> respondJson("""[{"timeBucket": "2024-05-01", "count": 1}]""")
                2 -> {
                    refreshStarted.complete(Unit)
                    releaseRefresh.await()
                    respondJson("""[{"timeBucket": "2024-05-01", "count": 99}]""")
                }
                else -> respondJson("""[{"timeBucket": "2024-05-01", "count": 3}]""")
            }
        }
        val initial = viewModel.state.await { it is TimelineUiState.Ready } as TimelineUiState.Ready

        viewModel.refresh()
        val refreshJob = viewModel.activeRefreshJob
        refreshStarted.await()
        assertTrue(viewModel.isRefreshing.value)

        viewModel.retry()
        assertFalse(viewModel.isRefreshing.await { !it })
        val reloaded = viewModel.state.await {
            it is TimelineUiState.Ready && it.loadId == initial.loadId + 1
        } as TimelineUiState.Ready
        assertEquals(3, reloaded.layout.months.single().count)

        releaseRefresh.complete(Unit)
        refreshJob?.join()
        val finalState = viewModel.state.value as TimelineUiState.Ready
        assertEquals(3, finalState.layout.months.single().count)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `fullsizeUrl uses loaded API base and loadStack filters out non-timeline assets`() = runBlocking {
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson(buckets)
                "/api/stacks/stk-1" -> respondJson(
                    """{
                        "id": "stk-1",
                        "primaryAssetId": "ok-1",
                        "assets": [
                            {"id": "ok-1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"},
                            {"id": "trashed", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:01.000Z", "isTrashed": true},
                            {"id": "archived", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:02.000Z", "isArchived": true},
                            {"id": "locked", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:03.000Z", "visibility": "locked"},
                            {"id": "ok-2", "type": "VIDEO", "localDateTime": "2024-05-01T10:00:04.000Z", "duration": 4000}
                        ]
                    }"""
                )
                else -> respondJson("{}", HttpStatusCode.NotFound)
            }
        }
        viewModel.state.await { it is TimelineUiState.Ready }

        assertEquals(
            "http://immich.local/api/assets/ok-1/thumbnail?size=fullsize",
            viewModel.fullsizeUrl("ok-1")
        )
        val stackAssets = viewModel.loadStack("stk-1")
        assertEquals(listOf("ok-1", "ok-2"), stackAssets.map { it.id })
    }

    @Test
    fun `refreshIfStale retries failed months even when time buckets are unchanged`() = runBlocking {
        var failMonthBucket = true
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> respondJson("""[{"timeBucket": "2024-05-01", "count": 1}]""")
                "/api/timeline/bucket" -> if (failMonthBucket) {
                    respondJson("{}", HttpStatusCode.InternalServerError)
                } else {
                    respondJson(bucket("a1"))
                }
                else -> respondJson("{}", HttpStatusCode.NotFound)
            }
        }
        viewModel.state.await { it is TimelineUiState.Ready }

        // Initial month load fails -> monthError banner is shown and month 0 stays unloaded.
        viewModel.loadMonths(0..0)
        assertNotNull(viewModel.monthError.await { it != null })

        // Connectivity recovers and staleness window passes with identical bucket counts.
        failMonthBucket = false
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()

        val recovered = viewModel.state.await {
            it is TimelineUiState.Ready && it.layout.months.single().assets != null
        } as TimelineUiState.Ready
        assertEquals(listOf("a1"), recovered.layout.months.single().assets!!.map { it.id })
        assertNull(viewModel.monthError.value)
    }
}
