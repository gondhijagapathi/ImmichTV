package com.jagapathi.immichtv.ui.albums

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.components.UiText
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumsViewModelTest {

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

    private fun viewModel(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): AlbumsViewModel {
        immich = FakeImmich(handler)
        return AlbumsViewModel(immich.apiService, immich.repository, MonotonicClock { nowMillis })
    }

    private fun album(id: String, endDate: String?, owner: String = "user-1") = """
        {"id": "$id", "albumName": "Album $id", "albumThumbnailAssetId": "cover-$id", "assetCount": 3,
         "description": "", "shared": ${owner != "user-1"}, "hasSharedLink": false, "isActivityEnabled": true,
         "createdAt": "2024-01-01T00:00:00.000Z", "updatedAt": "2024-01-01T00:00:00.000Z",
         ${endDate?.let { "\"endDate\": \"$it\"," } ?: ""}
         "albumUsers": [{"user": {"id": "$owner", "name": "Name of $owner", "email": "$owner@example.com"},
                         "role": "owner"}]}
    """

    @Test
    fun `lists own and shared albums grouped by year`() = runBlocking {
        val viewModel = viewModel { request ->
            // An older server: own albums by default, shared ones when asked.
            if (request.url.parameters["shared"] == "true") {
                respondJson("[${album("shared", "2023-06-01T10:00:00.000Z", owner = "asha")}]")
            } else {
                respondJson("[${album("mine", "2024-06-01T10:00:00.000Z")}, ${album("empty", null)}]")
            }
        }

        val groups = (viewModel.state.await { it is AlbumsUiState.Ready } as AlbumsUiState.Ready).groups

        assertEquals(listOf(2024, 2023, null), groups.map { it.year })
        assertEquals(listOf("mine", "shared", "empty"), groups.flatMap { group -> group.albums.map { it.id } })
        val mine = groups[0].albums.single()
        assertFalse(mine.isShared)
        assertNull(mine.sharedBy)
        val shared = groups[1].albums.single()
        assertEquals("Name of asha", shared.sharedBy)
        assertEquals("http://immich.local/api/assets/cover-shared/thumbnail?size=thumbnail", shared.coverUrl)
    }

    @Test
    fun `a failed load shows an error until a retry succeeds`() = runBlocking {
        var fail = true
        val viewModel = viewModel {
            if (fail) respondJson("{}", HttpStatusCode.InternalServerError) else respondJson("[]")
        }

        val error = viewModel.state.await { it is AlbumsUiState.Error } as AlbumsUiState.Error
        assertEquals(
            UiText(R.string.error_load_albums, UiText(R.string.error_server, 500)),
            error.message
        )
        assertFalse(error.isSessionExpired)

        fail = false
        viewModel.retry()
        assertEquals(AlbumsUiState.Ready(emptyList()), viewModel.state.await { it is AlbumsUiState.Ready })
    }

    @Test
    fun `401 marks session expired and refreshIfStale updates in place when stale`() = runBlocking {
        var body = "[${album("a1", "2024-06-01T10:00:00.000Z")}]"
        var failStatus: HttpStatusCode? = null
        val viewModel = viewModel { request ->
            when {
                failStatus != null -> respondJson("{}", failStatus!!)
                request.url.parameters["shared"] == "true" -> respondJson("[]")
                else -> respondJson(body)
            }
        }

        val initial = viewModel.state.await { it is AlbumsUiState.Ready } as AlbumsUiState.Ready
        assertEquals(listOf("a1"), initial.groups.flatMap { it.albums }.map { it.id })
        val requestsAfterInit = immich.requests.size

        // Fresh: no request made.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshIfStale()
        assertEquals(requestsAfterInit, immich.requests.size)

        // Stale + transient failure: keep ready albums intact.
        failStatus = HttpStatusCode.BadGateway
        nowMillis += 1L
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertTrue(viewModel.state.value is AlbumsUiState.Ready)

        // Stale + new album added: updates in place.
        failStatus = null
        body = "[${album("a1", "2024-06-01T10:00:00.000Z")}, ${album("a2", "2024-07-01T10:00:00.000Z")}]"
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val refreshed = viewModel.state.await {
            it is AlbumsUiState.Ready && it.groups.flatMap { g -> g.albums }.size == 2
        } as AlbumsUiState.Ready
        assertEquals(listOf("a2", "a1"), refreshed.groups.flatMap { it.albums }.map { it.id })

        // Manual refresh hitting 401 surfaces session expiration.
        failStatus = HttpStatusCode.Unauthorized
        viewModel.refresh()
        val error = viewModel.state.await { it is AlbumsUiState.Error } as AlbumsUiState.Error
        assertTrue(error.isSessionExpired)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `silent refreshIfStale surfaces 401 and skips auto-retry after session expiration`() = runBlocking {
        var failStatus: HttpStatusCode? = null
        val viewModel = viewModel { request ->
            when {
                failStatus != null -> respondJson("{}", failStatus!!)
                request.url.parameters["shared"] == "true" -> respondJson("[]")
                else -> respondJson("[${album("a1", "2024-06-01T10:00:00.000Z")}]")
            }
        }
        viewModel.state.await { it is AlbumsUiState.Ready }

        // Silent refresh hitting 401 must surface the session-expired Error state.
        failStatus = HttpStatusCode.Unauthorized
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val error = viewModel.state.await { it is AlbumsUiState.Error } as AlbumsUiState.Error
        assertTrue(error.isSessionExpired)
        val requestsAfter401 = immich.requests.size

        // Stale 401 error must not auto-retry without re-authentication.
        failStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        assertEquals(requestsAfter401, immich.requests.size)
        assertTrue((viewModel.state.value as AlbumsUiState.Error).isSessionExpired)
    }

    @Test
    fun `refreshIfStale retries transient error when stale and manual refresh supersedes silent refresh`() = runBlocking {
        var failStatus: HttpStatusCode? = HttpStatusCode.InternalServerError
        var mode = "init"
        val silentStarted = CompletableDeferred<Unit>()
        val releaseSilent = CompletableDeferred<Unit>()
        val viewModel = viewModel { request ->
            if (failStatus != null) {
                respondJson("{}", failStatus!!)
            } else if (request.url.parameters["shared"] == "true") {
                respondJson("[]")
            } else {
                when (mode) {
                    "silent" -> {
                        silentStarted.complete(Unit)
                        releaseSilent.await()
                        respondJson("[${album("stale-silent", "2024-06-01T10:00:00.000Z")}]")
                    }
                    "manual" -> respondJson("[${album("fresh-manual", "2024-07-01T10:00:00.000Z")}]")
                    else -> respondJson("[${album("initial", "2024-05-01T10:00:00.000Z")}]")
                }
            }
        }

        val transientError = viewModel.state.await { it is AlbumsUiState.Error } as AlbumsUiState.Error
        assertFalse(transientError.isSessionExpired)

        // Stale transient error retries automatically and recovers.
        failStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        val recovered = viewModel.state.await { it is AlbumsUiState.Ready } as AlbumsUiState.Ready
        assertEquals(listOf("initial"), recovered.groups.flatMap { it.albums }.map { it.id })

        // Start a slow silent refresh, then supersede it with an explicit manual refresh.
        mode = "silent"
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        val silentJob = viewModel.activeRefreshJob
        silentStarted.await()

        mode = "manual"
        viewModel.refresh()
        val manualJob = viewModel.activeRefreshJob
        manualJob?.join()
        val afterManual = viewModel.state.await {
            it is AlbumsUiState.Ready && it.groups.flatMap { g -> g.albums }.map { a -> a.id } == listOf("fresh-manual")
        } as AlbumsUiState.Ready
        assertEquals(listOf("fresh-manual"), afterManual.groups.flatMap { it.albums }.map { it.id })
        assertFalse(viewModel.isRefreshing.value)

        // Releasing the superseded silent refresh must not clobber the manual result.
        releaseSilent.complete(Unit)
        silentJob?.join()
        val finalState = viewModel.state.value as AlbumsUiState.Ready
        assertEquals(listOf("fresh-manual"), finalState.groups.flatMap { it.albums }.map { it.id })
        assertFalse(viewModel.isRefreshing.value)
    }
}
