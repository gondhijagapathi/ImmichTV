package com.jagapathi.immichtv.ui.timeline

import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class MemoriesViewModelTest {

    private lateinit var immich: FakeImmich
    private var nowMillis = 1_000L
    private var nowInstant = Instant.parse("2026-12-23T18:30:00Z")
    private val testZone: ZoneId = ZoneId.of("America/New_York")

    @Before
    fun setUp() {
        nowMillis = 1_000L
        nowInstant = Instant.parse("2026-12-23T18:30:00Z")
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData
    ): MemoriesViewModel {
        immich = FakeImmich(handler)
        return MemoriesViewModel(
            apiService = immich.apiService,
            repository = immich.repository,
            videoPlayerFactory = VideoPlayerFactory { throw UnsupportedOperationException("Not used") },
            clock = MonotonicClock { nowMillis },
            nowProvider = { nowInstant },
            zoneProvider = { testZone }
        )
    }

    private fun memoryJson(
        id: String,
        year: Int? = 2023,
        assetId: String = "a1",
        type: String = "on_this_day",
        personName: String? = null
    ) = """
        {
          "id": "$id",
          "type": "$type",
          "data": {
            ${year?.let { "\"year\": $it" } ?: ""}
            ${if (year != null && personName != null) "," else ""}
            ${personName?.let { "\"personName\": \"$it\"" } ?: ""}
          },
          "memoryAt": "${year ?: 2021}-12-23T00:00:00.000Z",
          "assets": [
            {
              "id": "$assetId",
              "type": "IMAGE",
              "localDateTime": "${year ?: 2021}-12-23T14:30:00.000Z",
              "fileCreatedAt": "${year ?: 2021}-12-23T09:00:00.000Z",
              "isFavorite": true,
              "thumbhash": "th-1",
              "visibility": "timeline",
              "exifInfo": {"city": "Goa", "country": "India"}
            },
            {
              "id": "trashed-$assetId",
              "type": "IMAGE",
              "localDateTime": "2023-12-23T15:00:00.000Z",
              "isTrashed": true
            },
            {
              "id": "locked-$assetId",
              "type": "IMAGE",
              "localDateTime": "2023-12-23T15:00:00.000Z",
              "visibility": "locked"
            },
            {
              "id": "audio-$assetId",
              "type": "AUDIO",
              "localDateTime": "2023-12-23T15:00:00.000Z"
            }
          ]
        }
    """

    @Test
    fun `loads memories with local ISO date, parses birthday and year fallback, filters unusable assets`() = runBlocking {
        // 20:30 EST on Dec 23 (already Dec 24 in UTC) should still request Dec 23.
        nowInstant = Instant.parse("2026-12-24T01:30:00Z")
        val viewModel = viewModel {
            respondJson(
                "[${memoryJson("m1", 2023, "a1")}, ${memoryJson("m2", year = null, assetId = "a2", type = "birthday", personName = "Asha")}, {\"id\": \"empty\", \"assets\": []}]"
            )
        }

        val state = viewModel.state.await { it.memories.size == 2 }
        val onThisDay = state.memories[0]
        assertEquals("m1", onThisDay.id)
        assertEquals(2023, onThisDay.year)
        assertEquals("a1", onThisDay.coverAssetId)
        val asset = onThisDay.assets.single()
        assertEquals(LocalDateTime.of(2023, 12, 23, 14, 30, 0), asset.takenAt)
        assertTrue(asset.isImage)
        assertTrue(asset.isFavorite)
        assertEquals("Goa", asset.city)
        assertEquals("2026-12-23", immich.requests.single().url.parameters["for"])

        val birthday = state.memories[1]
        assertEquals("birthday", birthday.type)
        assertEquals("Asha", birthday.personName)
        assertEquals(2021, birthday.year)

        val layout = onThisDay.toViewerLayout()
        assertEquals(1, layout.assetCount)
        assertEquals("a1", layout.assetAt(AssetPosition(0, 0))?.id)
        assertEquals("http://immich.local/api/assets/a1/thumbnail?size=preview", viewModel.previewUrl("a1"))
        assertEquals("http://immich.local/api/assets/a1/video/playback", viewModel.videoUrl("a1"))
    }

    @Test
    fun `falls back gracefully to empty memories on older servers returning 404`() = runBlocking {
        val viewModel = viewModel {
            respondJson("""{"message": "Not found"}""", HttpStatusCode.NotFound)
        }
        viewModel.activeRefreshJob?.join()
        assertEquals(1, immich.requests.size)
        assertTrue(viewModel.state.value.memories.isEmpty())
    }

    @Test
    fun `refreshIfStale handles staleness, local date rollover, and stops polling after 401`() = runBlocking {
        var year = 2023
        var failStatus: HttpStatusCode? = null
        val viewModel = viewModel {
            if (failStatus != null) {
                respondJson("{}", failStatus!!)
            } else {
                respondJson("[${memoryJson("m-$year", year, "a-$year")}]")
            }
        }
        viewModel.state.await { it.memories.singleOrNull()?.year == 2023 }

        // Fresh on the same local calendar date (still Dec 23 in America/New_York): skipped.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        nowInstant = Instant.parse("2026-12-24T04:59:00Z") // 23:59 EST on Dec 23
        viewModel.refreshIfStale()
        assertEquals(1, immich.requests.size)

        // Local midnight rollover in America/New_York triggers refresh even before 5 min elapse.
        nowInstant = Instant.parse("2026-12-24T05:01:00Z") // 00:01 EST on Dec 24
        year = 2024
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertEquals(2024, viewModel.state.value.memories.single().year)
        assertEquals("2026-12-24", immich.requests.last().url.parameters["for"])

        // Transient error on stale refresh keeps existing memories intact.
        failStatus = HttpStatusCode.ServiceUnavailable
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertEquals(2024, viewModel.state.value.memories.single().year)

        // HTTP 401 clears memories and stops refreshIfStale from polling repeatedly.
        failStatus = HttpStatusCode.Unauthorized
        viewModel.refresh()
        viewModel.activeRefreshJob?.join()
        assertTrue(viewModel.state.value.memories.isEmpty())
        val requestsAfter401 = immich.requests.size

        failStatus = null
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        nowInstant = nowInstant.plusSeconds(86_400)
        viewModel.refreshIfStale()
        assertEquals(requestsAfter401, immich.requests.size)
    }

    @Test
    fun `manual refresh supersedes an in-flight initial load and profile switch discards stale responses`() = runBlocking {
        val initStarted = CompletableDeferred<Unit>()
        val releaseInit = CompletableDeferred<Unit>()
        var calls = 0
        val viewModel = viewModel {
            calls++
            when (calls) {
                1 -> {
                    initStarted.complete(Unit)
                    releaseInit.await()
                    respondJson("[${memoryJson("m-stale-init", 2020, "a-stale")}]")
                }
                2 -> respondJson("[${memoryJson("m-manual", 2025, "a-manual")}]")
                else -> respondJson("[${memoryJson("m-profile2", 2024, "a-p2")}]")
            }
        }
        val initJob = viewModel.activeRefreshJob
        initStarted.await()

        viewModel.refresh()
        val manualJob = viewModel.activeRefreshJob
        manualJob?.join()
        assertEquals("m-manual", viewModel.state.value.memories.single().id)

        // Releasing the superseded initial load must not overwrite the manual refresh.
        releaseInit.complete(Unit)
        initJob?.join()
        assertEquals("m-manual", viewModel.state.value.memories.single().id)
        assertFalse(viewModel.state.value.memories.any { it.id == "m-stale-init" })

        // Switching profiles reloads memories for the new profile.
        val secondProfile = UserProfile(
            id = "profile-2",
            name = "Other",
            profilePictureUrl = null,
            credentials = ImmichCredentials("http://immich.local", "token-2"),
            email = "other@example.com",
            userId = "user-2"
        )
        immich.repository.saveProfile(secondProfile, setActive = true)
        viewModel.activeRefreshJob?.join()
        assertEquals("m-profile2", viewModel.state.value.memories.single().id)
    }

    @Test
    fun `refreshIfStale still triggers after a manual refresh supersedes initial load and fails`() = runBlocking {
        val initStarted = CompletableDeferred<Unit>()
        val releaseInit = CompletableDeferred<Unit>()
        var calls = 0
        val viewModel = viewModel {
            calls++
            when (calls) {
                1 -> {
                    initStarted.complete(Unit)
                    releaseInit.await()
                    respondJson("[]")
                }
                2 -> respondJson("{}", HttpStatusCode.InternalServerError)
                else -> respondJson("[${memoryJson("m-recovered", 2023, "a-rec")}]")
            }
        }
        initStarted.await()

        // Manual refresh supersedes initial load and fails with 500 (IgnoredError).
        viewModel.refresh()
        viewModel.activeRefreshJob?.join()
        releaseInit.complete(Unit)
        assertTrue(viewModel.state.value.memories.isEmpty())

        // After staleness window elapses, refreshIfStale must still fire and recover.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS
        viewModel.refreshIfStale()
        viewModel.activeRefreshJob?.join()
        assertEquals(listOf("m-recovered"), viewModel.state.value.memories.map { it.id })
    }
}
