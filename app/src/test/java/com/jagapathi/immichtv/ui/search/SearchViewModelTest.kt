package com.jagapathi.immichtv.ui.search

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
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
import io.ktor.http.content.TextContent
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
class SearchViewModelTest {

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
    ): SearchViewModel {
        immich = FakeImmich(handler)
        return SearchViewModel(
            apiService = immich.apiService,
            repository = immich.repository,
            videoPlayerFactory = VideoPlayerFactory { throw UnsupportedOperationException("Not used") },
            clock = MonotonicClock { nowMillis }
        )
    }

    private fun cityAsset(
        id: String,
        city: String?,
        state: String? = null,
        country: String? = null,
        trashed: Boolean = false,
        archived: Boolean = false,
        visibility: String? = "timeline"
    ) = """
        {
          "id": "$id",
          "type": "IMAGE",
          "localDateTime": "2024-05-01T10:00:00.000Z",
          "isTrashed": $trashed,
          "isArchived": $archived,
          "visibility": ${visibility?.let { "\"$it\"" } ?: "null"},
          "exifInfo": {
            "city": ${city?.let { "\"$it\"" } ?: "null"},
            "state": ${state?.let { "\"$it\"" } ?: "null"},
            "country": ${country?.let { "\"$it\"" } ?: "null"}
          }
        }
    """

    @Test
    fun `loads places sorted alphabetically, deduplicated, and excluding hidden, archived, trashed, or blank cities`() = runBlocking {
        val viewModel = viewModel {
            respondJson(
                """[
                    ${cityAsset("a1", "Tokyo", state = "Tokyo", country = "Japan")},
                    ${cityAsset("a2", "Bengaluru", state = "Karnataka", country = "India")},
                    ${cityAsset("a3", "tokyo", country = "Japan")},
                    ${cityAsset("a4", "  ")},
                    ${cityAsset("a5", "Paris", country = "France", trashed = true)},
                    ${cityAsset("a6", "Rome", country = "Italy", archived = true)},
                    ${cityAsset("a7", "SecretCity", country = "Nowhere", visibility = "locked")}
                ]"""
            )
        }

        val ready = viewModel.placesState.await { it is PlacesUiState.Ready } as PlacesUiState.Ready
        assertEquals(listOf("Bengaluru", "Tokyo"), ready.places.map { it.city })
        assertEquals("Karnataka, India", ready.places[0].subtitle)
        assertEquals("Japan", ready.places[1].subtitle)
        assertEquals(
            "http://immich.local/api/assets/a2/thumbnail?size=thumbnail",
            ready.places[0].coverUrl
        )

        val rows = placeRows(ready.places, columns = 5)
        assertEquals(0, rows.columnOf("bengaluru"))
        assertEquals(1, rows.columnOf("tokyo"))
        assertNull(rows.below("bengaluru", 0))
    }

    @Test
    fun `smart search paginates, retries loadMore errors, stops on repeated pages, and blank query clears`() = runBlocking {
        var failPage2Once = true
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> respondJson("[]")
                "/api/search/smart" -> {
                    val body = (request.body as TextContent).text
                    when {
                        "\"page\":1" in body -> respondJson(
                            """{
                              "assets": {
                                "count": 2, "total": 3, "nextPage": "2",
                                "items": [
                                  {"id": "s1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"},
                                  {"id": "s1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"}
                                ]
                              }
                            }"""
                        )
                        "\"page\":2" in body -> if (failPage2Once) {
                            failPage2Once = false
                            respondJson("{}", HttpStatusCode.Unauthorized)
                        } else {
                            respondJson(
                                """{
                                  "assets": {
                                    "count": 1, "total": 3, "nextPage": "3",
                                    "items": [
                                      {"id": "s2", "type": "VIDEO", "duration": 5000, "localDateTime": "2024-05-02T10:00:00.000Z"}
                                    ]
                                  }
                                }"""
                            )
                        }
                        else -> respondJson(
                            """{
                              "assets": {
                                "count": 1, "total": 3, "nextPage": "4",
                                "items": [
                                  {"id": "s2", "type": "VIDEO", "duration": 5000, "localDateTime": "2024-05-02T10:00:00.000Z"}
                                ]
                              }
                            }"""
                        )
                    }
                }
                else -> error("Unexpected ${request.url}")
            }
        }
        viewModel.placesState.await { it is PlacesUiState.Ready }

        viewModel.onQueryChange("  sunset  ")
        viewModel.submitSearch()
        val page1 = viewModel.searchState.await { it is SearchResultsUiState.Ready } as SearchResultsUiState.Ready
        assertEquals("sunset", page1.query)
        assertEquals(listOf("s1"), page1.assets.map { it.id })
        assertTrue(page1.hasMore)

        // loadMore hitting 401 preserves page 1 and sets loadMoreSessionExpired.
        viewModel.loadMoreResults()
        val loadMore401 = viewModel.searchState.await {
            it is SearchResultsUiState.Ready && it.loadMoreError != null
        } as SearchResultsUiState.Ready
        assertTrue(loadMore401.loadMoreSessionExpired)
        assertEquals(listOf("s1"), loadMore401.assets.map { it.id })

        // Retrying loadMore succeeds.
        viewModel.loadMoreResults()
        val page2 = viewModel.searchState.await {
            it is SearchResultsUiState.Ready && it.assets.size == 2 && !it.isLoadingMore
        } as SearchResultsUiState.Ready
        assertEquals(listOf("s1", "s2"), page2.assets.map { it.id })
        assertFalse(page2.assets[1].isImage)
        assertNull(page2.loadMoreError)
        assertTrue(page2.hasMore)

        // Repeated page stops pagination cleanly.
        viewModel.loadMoreResults()
        viewModel.activeSearchJob?.join()
        val page3 = viewModel.searchState.value as SearchResultsUiState.Ready
        assertEquals(listOf("s1", "s2"), page3.assets.map { it.id })
        assertFalse(page3.hasMore)

        // Blank/whitespace submit clears active search back to Idle.
        viewModel.submitSearch("   ")
        assertEquals("", viewModel.query.value)
        assertNull(viewModel.submittedQuery.value)
        assertEquals(SearchResultsUiState.Idle, viewModel.searchState.value)
    }

    @Test
    fun `retryPlaces while Smart Search is in flight does not freeze search results`() = runBlocking {
        val searchStarted = CompletableDeferred<Unit>()
        val releaseSearch = CompletableDeferred<Unit>()
        var failPlaces = true
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> if (failPlaces) {
                    respondJson("{}", HttpStatusCode.ServiceUnavailable)
                } else {
                    respondJson("[${cityAsset("c1", "Goa", country = "India")}]")
                }
                "/api/search/smart" -> {
                    searchStarted.complete(Unit)
                    releaseSearch.await()
                    respondJson(
                        """{"assets": {"items": [{"id": "s1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"}]}}"""
                    )
                }
                else -> error("Unexpected ${request.url}")
            }
        }
        viewModel.placesState.await { it is PlacesUiState.Error }

        viewModel.submitSearch("beach")
        searchStarted.await()

        // Places retry runs while Smart Search is still in flight (e.g. ON_START after voice dialog).
        failPlaces = false
        viewModel.retryPlaces()
        val placesReady = viewModel.placesState.await { it is PlacesUiState.Ready } as PlacesUiState.Ready
        assertEquals(listOf("Goa"), placesReady.places.map { it.city })

        // Releasing the in-flight search must still publish Ready rather than hanging on Loading.
        releaseSearch.complete(Unit)
        val searchReady = viewModel.searchState.await { it is SearchResultsUiState.Ready } as SearchResultsUiState.Ready
        assertEquals(listOf("s1"), searchReady.assets.map { it.id })
    }

    @Test
    fun `newer search supersedes older search and submitSearch does not clear manual Places refresh indicator`() = runBlocking {
        val placesRefreshStarted = CompletableDeferred<Unit>()
        val releasePlacesRefresh = CompletableDeferred<Unit>()
        val firstSearchStarted = CompletableDeferred<Unit>()
        val releaseFirstSearch = CompletableDeferred<Unit>()
        var placesCalls = 0
        var searchCalls = 0
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> {
                    placesCalls++
                    if (placesCalls == 2) {
                        placesRefreshStarted.complete(Unit)
                        releasePlacesRefresh.await()
                    }
                    respondJson("[${cityAsset("c$placesCalls", "City$placesCalls", country = "India")}]")
                }
                "/api/search/smart" -> {
                    searchCalls++
                    if (searchCalls == 1) {
                        firstSearchStarted.complete(Unit)
                        releaseFirstSearch.await()
                        respondJson("""{"assets": {"items": [{"id": "stale", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"}]}}""")
                    } else {
                        respondJson("""{"assets": {"items": [{"id": "fresh", "type": "IMAGE", "localDateTime": "2024-05-02T10:00:00.000Z"}]}}""")
                    }
                }
                else -> error("Unexpected ${request.url}")
            }
        }
        viewModel.placesState.await { it is PlacesUiState.Ready }

        // Start a manual Places refresh (sets isRefreshing = true).
        viewModel.refresh()
        val placesJob = viewModel.activeRefreshJob
        placesRefreshStarted.await()
        assertTrue(viewModel.isRefreshing.value)

        // Start a slow search, then supersede it with a fast second search.
        viewModel.submitSearch("first")
        val firstSearchJob = viewModel.activeSearchJob
        firstSearchStarted.await()

        viewModel.submitSearch("second")
        val secondReady = viewModel.searchState.await {
            it is SearchResultsUiState.Ready && it.query == "second"
        } as SearchResultsUiState.Ready
        assertEquals(listOf("fresh"), secondReady.assets.map { it.id })
        // Completing submitSearch must not clear the still-running manual Places refresh indicator.
        assertTrue(viewModel.isRefreshing.value)

        // Releasing superseded first search must not overwrite second search.
        releaseFirstSearch.complete(Unit)
        firstSearchJob?.join()
        val afterStale = viewModel.searchState.value as SearchResultsUiState.Ready
        assertEquals("second", afterStale.query)
        assertEquals(listOf("fresh"), afterStale.assets.map { it.id })

        // Finishing the manual Places refresh clears isRefreshing.
        releasePlacesRefresh.complete(Unit)
        placesJob?.join()
        assertFalse(viewModel.isRefreshing.value)
        assertEquals(listOf("City2"), (viewModel.placesState.value as PlacesUiState.Ready).places.map { it.city })
    }

    @Test
    fun `smart search surfaces unavailable message on 404 or disabled 400 and flags 401 session expiration`() = runBlocking {
        var nextStatus = HttpStatusCode.NotFound
        var nextBody = """{"message": "Not Found"}"""
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> respondJson("[]")
                "/api/search/smart" -> respondJson(nextBody, nextStatus)
                else -> error("Unexpected ${request.url}")
            }
        }
        viewModel.placesState.await { it is PlacesUiState.Ready }

        viewModel.submitSearch("dogs")
        val notFound = viewModel.searchState.await { it is SearchResultsUiState.Error } as SearchResultsUiState.Error
        assertEquals(UiText(R.string.search_smart_unavailable), notFound.message)
        assertFalse(notFound.isSessionExpired)

        nextStatus = HttpStatusCode.BadRequest
        nextBody = """{"message": "Smart search is disabled"}"""
        viewModel.submitSearch("cats")
        val disabled = viewModel.searchState.await {
            it is SearchResultsUiState.Error && it.query == "cats"
        } as SearchResultsUiState.Error
        assertEquals(UiText(R.string.search_smart_unavailable), disabled.message)
        assertFalse(disabled.isSessionExpired)

        nextStatus = HttpStatusCode.Unauthorized
        nextBody = "{}"
        viewModel.submitSearch("mountains")
        val expired = viewModel.searchState.await {
            it is SearchResultsUiState.Error && it.isSessionExpired
        } as SearchResultsUiState.Error
        assertTrue(expired.isSessionExpired)
    }

    @Test
    fun `places refresh handles staleness, 401 expiration, and profile switch cancels in-flight search`() = runBlocking {
        var placesStatus: HttpStatusCode? = null
        var cityName = "Hyderabad"
        val searchStarted = CompletableDeferred<Unit>()
        val releaseSearch = CompletableDeferred<Unit>()
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> if (placesStatus != null) {
                    respondJson("{}", placesStatus!!)
                } else {
                    respondJson("[${cityAsset("c1", cityName, country = "India")}]")
                }
                "/api/search/smart" -> {
                    searchStarted.complete(Unit)
                    releaseSearch.await()
                    respondJson("""{"assets": {"items": [{"id": "s1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"}]}}""")
                }
                else -> error("Unexpected ${request.url}")
            }
        }
        val initial = viewModel.placesState.await { it is PlacesUiState.Ready } as PlacesUiState.Ready
        assertEquals(listOf("Hyderabad"), initial.places.map { it.city })
        val countAfterInit = immich.requests.size

        // Fresh: skipped.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshPlacesIfStale()
        assertEquals(countAfterInit, immich.requests.size)

        // Stale + transient error keeps ready places.
        placesStatus = HttpStatusCode.BadGateway
        nowMillis += 1L
        viewModel.refreshPlacesIfStale()
        viewModel.activeRefreshJob?.join()
        assertTrue(viewModel.placesState.value is PlacesUiState.Ready)

        // Stale + 401 surfaces session expired and skips auto-retry.
        placesStatus = HttpStatusCode.Unauthorized
        viewModel.refreshPlacesIfStale()
        viewModel.activeRefreshJob?.join()
        val expired = viewModel.placesState.await { it is PlacesUiState.Error } as PlacesUiState.Error
        assertTrue(expired.isSessionExpired)
        val countAfter401 = immich.requests.size

        placesStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshPlacesIfStale()
        assertEquals(countAfter401, immich.requests.size)

        // Start a search, then switch profiles while it's in flight -> search is cancelled & cleared.
        viewModel.submitSearch("beach")
        val inFlightSearch = viewModel.activeSearchJob
        searchStarted.await()

        cityName = "Goa"
        val secondProfile = UserProfile(
            id = "profile-2",
            name = "Other",
            profilePictureUrl = null,
            credentials = ImmichCredentials("http://immich.local", "token-2"),
            email = "other@example.com",
            userId = "user-2"
        )
        immich.repository.saveProfile(secondProfile, setActive = true)
        val switchedPlaces = viewModel.placesState.await {
            it is PlacesUiState.Ready && it.places.singleOrNull()?.city == "Goa"
        } as PlacesUiState.Ready
        assertEquals(listOf("Goa"), switchedPlaces.places.map { it.city })

        releaseSearch.complete(Unit)
        inFlightSearch?.join()
        assertNull(viewModel.submittedQuery.value)
        assertEquals("", viewModel.query.value)
        assertEquals(SearchResultsUiState.Idle, viewModel.searchState.value)
        assertNotNull(switchedPlaces.apiBaseUrl)
    }

    @Test
    fun `submitSearch assigns distinct incrementing searchId per search`() = runBlocking {
        val viewModel = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/search/cities" -> respondJson("[]")
                "/api/search/smart" -> respondJson(
                    """{"assets":{"items":[{"id":"a1","type":"IMAGE","localDateTime":"2024-05-01T10:00:00.000Z"}]}}"""
                )
                else -> error("Unexpected ${request.url}")
            }
        }
        viewModel.placesState.await { it is PlacesUiState.Ready }

        viewModel.submitSearch("beach")
        val first = viewModel.searchState.await { it is SearchResultsUiState.Ready } as SearchResultsUiState.Ready
        viewModel.submitSearch("beach")
        val second = viewModel.searchState.await {
            it is SearchResultsUiState.Ready && it.searchId != first.searchId
        } as SearchResultsUiState.Ready
        assertTrue(second.searchId > first.searchId)
    }
}
