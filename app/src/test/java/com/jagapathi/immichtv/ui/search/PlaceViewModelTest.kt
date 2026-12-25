package com.jagapathi.immichtv.ui.search

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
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
class PlaceViewModelTest {

    private lateinit var immich: FakeImmich

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        city: String = "Tokyo",
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData
    ): PlaceViewModel {
        immich = FakeImmich(handler)
        return PlaceViewModel(
            city = city,
            apiService = immich.apiService,
            repository = immich.repository,
            videoPlayerFactory = VideoPlayerFactory { throw UnsupportedOperationException("Not used") }
        )
    }

    @Test
    fun `loads city assets with cursor pagination, handles 401 load-more error and retry, and guards cursor loops`() = runBlocking {
        var page2Attempts = 0
        val viewModel = viewModel("Tokyo") { request ->
            val body = (request.body as TextContent).text
            when {
                "\"cursor\":\"cur-2\"" in body -> {
                    page2Attempts++
                    when (page2Attempts) {
                        1 -> respondJson("{}", HttpStatusCode.Unauthorized)
                        else -> respondJson(
                            // Server returns the exact same cursor again -> loop guard stops pagination.
                            """{
                              "assets": {
                                "count": 1, "total": 2, "nextCursor": "cur-2", "nextPage": null,
                                "items": [{"id": "a2", "type": "IMAGE", "localDateTime": "2024-05-02T10:00:00.000Z"}]
                              }
                            }"""
                        )
                    }
                }
                else -> respondJson(
                    """{
                      "assets": {
                        "count": 1, "total": 2, "nextCursor": "cur-2", "nextPage": "2",
                        "items": [{"id": "a1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z"}]
                      }
                    }"""
                )
            }
        }

        val page1 = viewModel.state.await { it is PlaceUiState.Ready } as PlaceUiState.Ready
        assertEquals(listOf("a1"), page1.assets.map { it.id })
        assertEquals(2, page1.totalCount)
        assertTrue(page1.hasMore)

        // First loadMore hits 401 -> surfaces inline session-expired error while keeping page 1.
        viewModel.loadMore()
        val withError = viewModel.state.await {
            it is PlaceUiState.Ready && it.loadMoreError != null
        } as PlaceUiState.Ready
        assertEquals(listOf("a1"), withError.assets.map { it.id })
        assertTrue(withError.loadMoreSessionExpired)
        assertNotNull(withError.loadMoreError)

        // Retrying loadMore succeeds and stops pagination because nextCursor repeated "cur-2".
        viewModel.loadMore()
        val page2 = viewModel.state.await {
            it is PlaceUiState.Ready && it.assets.size == 2 && !it.isLoadingMore
        } as PlaceUiState.Ready
        assertEquals(listOf("a1", "a2"), page2.assets.map { it.id })
        assertNull(page2.loadMoreError)
        assertFalse(page2.loadMoreSessionExpired)
        assertFalse(page2.hasMore)
    }

    @Test
    fun `supports numeric nextPage pagination, stops on duplicate pages, and flags 401 session expiration`() = runBlocking {
        var nextStatus: HttpStatusCode? = HttpStatusCode.Unauthorized
        val viewModel = viewModel("Paris") { request ->
            val body = (request.body as TextContent).text
            when {
                nextStatus != null -> respondJson("{}", nextStatus!!)
                "\"page\":2" in body -> respondJson(
                    // Returns only an already-seen item while claiming nextPage=3 -> stops pagination.
                    """{
                      "assets": {
                        "count": 1, "total": 2, "nextPage": "3",
                        "items": [{"id": "p1", "type": "IMAGE", "localDateTime": "2024-06-01T10:00:00.000Z"}]
                      }
                    }"""
                )
                else -> respondJson(
                    """{
                      "assets": {
                        "count": 1, "total": 2, "nextPage": "2",
                        "items": [{"id": "p1", "type": "IMAGE", "localDateTime": "2024-06-01T10:00:00.000Z"}]
                      }
                    }"""
                )
            }
        }

        val expired = viewModel.state.await { it is PlaceUiState.Error } as PlaceUiState.Error
        assertTrue(expired.isSessionExpired)
        assertEquals(
            UiText(R.string.error_load_place, "Paris", UiText(R.string.error_session_expired)),
            expired.message
        )

        nextStatus = null
        viewModel.retry()
        val page1 = viewModel.state.await { it is PlaceUiState.Ready } as PlaceUiState.Ready
        assertEquals(listOf("p1"), page1.assets.map { it.id })
        assertTrue(page1.hasMore)

        viewModel.loadMore()
        viewModel.activeLoadMoreJob?.join()
        val afterDup = viewModel.state.value as PlaceUiState.Ready
        assertEquals(listOf("p1"), afterDup.assets.map { it.id })
        assertFalse(afterDup.hasMore)
    }

    @Test
    fun `retry and profile switch cancel in-flight loadMore and discard stale results`() = runBlocking {
        val loadMoreStarted = CompletableDeferred<Unit>()
        val releaseLoadMore = CompletableDeferred<Unit>()
        var page1Id = "p1-v1"
        val viewModel = viewModel("London") { request ->
            val body = (request.body as TextContent).text
            if ("\"page\":2" in body) {
                loadMoreStarted.complete(Unit)
                releaseLoadMore.await()
                respondJson("""{"assets": {"items": [{"id": "stale-page2", "type": "IMAGE", "localDateTime": "2024-06-02T10:00:00.000Z"}]}}""")
            } else {
                respondJson(
                    """{
                      "assets": {
                        "count": 1, "total": 2, "nextPage": "2",
                        "items": [{"id": "$page1Id", "type": "IMAGE", "localDateTime": "2024-06-01T10:00:00.000Z"}]
                      }
                    }"""
                )
            }
        }
        viewModel.state.await { it is PlaceUiState.Ready }

        viewModel.loadMore()
        val loadMoreJob = viewModel.activeLoadMoreJob
        loadMoreStarted.await()

        page1Id = "p1-v2"
        viewModel.retry()
        val reloaded = viewModel.state.await {
            it is PlaceUiState.Ready && it.assets.singleOrNull()?.id == "p1-v2"
        } as PlaceUiState.Ready
        releaseLoadMore.complete(Unit)
        loadMoreJob?.join()
        assertEquals(listOf("p1-v2"), (viewModel.state.value as PlaceUiState.Ready).assets.map { it.id })
        assertFalse(reloaded.isLoadingMore)

        // Profile switch reloads with the new profile's assets.
        page1Id = "p1-profile2"
        val secondProfile = UserProfile(
            id = "profile-2",
            name = "Other",
            profilePictureUrl = null,
            credentials = ImmichCredentials("http://immich.local", "token-2"),
            email = "other@example.com",
            userId = "user-2"
        )
        immich.repository.saveProfile(secondProfile, setActive = true)
        val switched = viewModel.state.await {
            it is PlaceUiState.Ready && it.assets.singleOrNull()?.id == "p1-profile2"
        } as PlaceUiState.Ready
        assertEquals(listOf("p1-profile2"), switched.assets.map { it.id })
    }

    @Test
    fun `flags reachedPageLimit when pagination hits MAX_PLACE_PAGES with more pages available`() = runBlocking {
        var pageCounter = 0
        val viewModel = viewModel("Kyoto") {
            pageCounter++
            respondJson(
                """{
                  "assets": {
                    "count": 1, "total": 9999, "nextCursor": "cur-${pageCounter + 1}",
                    "items": [{"id": "k-$pageCounter", "type": "IMAGE", "localDateTime": "2024-06-01T10:00:00.000Z"}]
                  }
                }"""
            )
        }
        viewModel.state.await { it is PlaceUiState.Ready }

        repeat(49) {
            viewModel.loadMore()
            viewModel.activeLoadMoreJob?.join()
        }
        val capped = viewModel.state.value as PlaceUiState.Ready
        assertEquals(50, capped.assets.size)
        assertFalse(capped.hasMore)
        assertTrue(capped.reachedPageLimit)
    }
}
