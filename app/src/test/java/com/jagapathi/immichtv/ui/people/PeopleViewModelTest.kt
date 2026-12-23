package com.jagapathi.immichtv.ui.people

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.TimelineQuery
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PeopleViewModelTest {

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

    private fun viewModel(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): PeopleViewModel {
        immich = FakeImmich(handler)
        return PeopleViewModel(immich.apiService, immich.repository, MonotonicClock { nowMillis })
    }

    private fun person(id: String, name: String?, isFavorite: Boolean = false, isHidden: Boolean = false) = """
        {"id": "$id", "name": ${name?.let { "\"$it\"" } ?: "null"}, "birthDate": null, "isFavorite": $isFavorite, "isHidden": $isHidden,
         "thumbnailPath": "/t/$id.jpeg", "updatedAt": "2024-05-01T10:00:00.000Z"}
    """

    @Test
    fun `lists named people who aren't hidden, favorites first`() = runBlocking {
        val viewModel = viewModel {
            respondJson(
                """{"hasNextPage": false, "people": [
                    ${person("most-photos", "Asha")}, ${person("unnamed", "")}, ${person("null-name", null)},
                    ${person("hidden", "Bo", isHidden = true)}, ${person("favorite", "Chen", isFavorite = true)}]}"""
            )
        }

        val people = (viewModel.state.await { it is PeopleUiState.Ready } as PeopleUiState.Ready).people

        assertEquals(listOf("favorite", "most-photos"), people.map { it.id })
        val asha = people[1]
        assertEquals("Asha", asha.name)
        assertEquals(
            "http://immich.local/api/people/most-photos/thumbnail?updatedAt=2024-05-01T10:00:00Z",
            asha.thumbnailUrl
        )
        assertEquals(TimelineQuery(personId = "most-photos", visibility = "timeline", withPartners = true), asha.timeline)
    }

    @Test
    fun `a failed load shows an error until a retry succeeds`() = runBlocking {
        var fail = true
        val viewModel = viewModel {
            if (fail) respondJson("{}", HttpStatusCode.InternalServerError) else respondJson("""{"people": []}""")
        }

        val error = viewModel.state.await { it is PeopleUiState.Error } as PeopleUiState.Error
        assertEquals(UiText(R.string.error_load_people, UiText(R.string.error_server, 500)), error.message)
        assertFalse(error.isSessionExpired)

        fail = false
        viewModel.retry()
        assertEquals(PeopleUiState.Ready(emptyList()), viewModel.state.await { it is PeopleUiState.Ready })
    }

    @Test
    fun `refreshIfStale updates in place when stale and 401 surfaces session expiration`() = runBlocking {
        var peopleJson = """{"hasNextPage": false, "people": [${person("p1", "Asha")}]}"""
        var failStatus: HttpStatusCode? = null
        val viewModel = viewModel {
            if (failStatus != null) respondJson("{}", failStatus!!) else respondJson(peopleJson)
        }

        val initial = viewModel.state.await { it is PeopleUiState.Ready } as PeopleUiState.Ready
        assertEquals(listOf("p1"), initial.people.map { it.id })
        val requestsAfterInit = immich.requests.size

        // Below threshold: ignored.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshIfStale()
        assertEquals(requestsAfterInit, immich.requests.size)

        // Past threshold + transient error: keeps Ready state intact.
        failStatus = HttpStatusCode.InternalServerError
        nowMillis += 1L
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertTrue(viewModel.state.value is PeopleUiState.Ready)

        // Past threshold + updated people: updates in place.
        failStatus = null
        peopleJson = """{"hasNextPage": false, "people": [${person("p1", "Asha")}, ${person("p2", "Chen")}]}"""
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val updated = viewModel.state.await { it is PeopleUiState.Ready && it.people.size == 2 } as PeopleUiState.Ready
        assertEquals(listOf("p1", "p2"), updated.people.map { it.id })

        // Manual refresh hitting 401 surfaces session expiration.
        failStatus = HttpStatusCode.Unauthorized
        viewModel.refresh()
        val error = viewModel.state.await { it is PeopleUiState.Error } as PeopleUiState.Error
        assertTrue(error.isSessionExpired)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `silent refreshIfStale surfaces 401 and skips auto-retry after session expiration`() = runBlocking {
        var failStatus: HttpStatusCode? = null
        val viewModel = viewModel {
            if (failStatus != null) {
                respondJson("{}", failStatus!!)
            } else {
                respondJson("""{"hasNextPage": false, "people": [${person("p1", "Asha")}]}""")
            }
        }
        viewModel.state.await { it is PeopleUiState.Ready }

        // Silent refresh hitting 401 must surface session expiration.
        failStatus = HttpStatusCode.Unauthorized
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        val error = viewModel.state.await { it is PeopleUiState.Error } as PeopleUiState.Error
        assertTrue(error.isSessionExpired)
        val requestsAfter401 = immich.requests.size

        // Stale 401 error must not auto-retry without re-authentication.
        failStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        assertEquals(requestsAfter401, immich.requests.size)
        assertTrue((viewModel.state.value as PeopleUiState.Error).isSessionExpired)
    }

    @Test
    fun `refreshIfStale retries transient error when stale and manual refresh supersedes silent refresh`() = runBlocking {
        var failStatus: HttpStatusCode? = HttpStatusCode.ServiceUnavailable
        var mode = "init"
        val silentStarted = CompletableDeferred<Unit>()
        val releaseSilent = CompletableDeferred<Unit>()
        val viewModel = viewModel {
            when {
                failStatus != null -> respondJson("{}", failStatus!!)
                mode == "silent" -> {
                    silentStarted.complete(Unit)
                    releaseSilent.await()
                    respondJson("""{"hasNextPage": false, "people": [${person("stale", "Stale")}]}""")
                }
                mode == "manual" -> respondJson("""{"hasNextPage": false, "people": [${person("fresh", "Fresh")}]}""")
                else -> respondJson("""{"hasNextPage": false, "people": [${person("init", "Init")}]}""")
            }
        }

        val transientError = viewModel.state.await { it is PeopleUiState.Error } as PeopleUiState.Error
        assertFalse(transientError.isSessionExpired)

        // Stale transient error retries automatically and recovers.
        failStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        val recovered = viewModel.state.await { it is PeopleUiState.Ready } as PeopleUiState.Ready
        assertEquals(listOf("init"), recovered.people.map { it.id })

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
            it is PeopleUiState.Ready && it.people.map { p -> p.id } == listOf("fresh")
        } as PeopleUiState.Ready
        assertEquals(listOf("fresh"), afterManual.people.map { it.id })
        assertFalse(viewModel.isRefreshing.value)

        // Releasing the superseded silent refresh must not clobber the manual result.
        releaseSilent.complete(Unit)
        silentJob?.join()
        val finalState = viewModel.state.value as PeopleUiState.Ready
        assertEquals(listOf("fresh"), finalState.people.map { it.id })
        assertFalse(viewModel.isRefreshing.value)
    }
}
