package com.jagapathi.immichtv.screensaver

import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ImmichApiConfig
import com.jagapathi.immichtv.network.ImmichApiService
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ScreensaverFeedLoaderTest {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun apiWithHandler(
        activeCreds: ImmichCredentials? = null,
        handler: (HttpRequestData) -> Pair<HttpStatusCode, String>
    ): ImmichApiService {
        val client = HttpClient(MockEngine) {
            expectSuccess = true
            engine {
                addHandler { request ->
                    val (status, body) = handler(request)
                    respond(body, status, jsonHeaders)
                }
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; coerceInputValues = true })
            }
        }
        val config = object : ImmichApiConfig {
            override val credentials: ImmichCredentials? = activeCreds
            override val baseUrl: String? = activeCreds?.serverUrl
            override val accessToken: String? = activeCreds?.accessToken
        }
        return ImmichApiService(client, config)
    }

    private fun unlockedProfile(id: String = "p1", url: String = "https://immich.local", token: String = "tok-p1") =
        UserProfile(id = id, name = "User $id", profilePictureUrl = null, credentials = ImmichCredentials(url, token))

    private fun lockedProfile(id: String = "p-locked", url: String = "https://locked.local", token: String = "tok-locked") =
        UserProfile(
            id = id,
            name = "Locked User",
            profilePictureUrl = null,
            credentials = ImmichCredentials(url, token),
            pinHash = ProfilePin.create("1234", iterations = 1_000)
        )

    @Test
    fun `disabled or missing profile blocks screensaver without any network requests`() = runBlocking {
        var calls = 0
        val loader = ScreensaverFeedLoader(apiWithHandler { calls++; HttpStatusCode.OK to "[]" })
        val p1 = unlockedProfile()

        val disabled = AppSettings(profiles = listOf(p1), activeProfileId = p1.id, screensaver = ScreensaverPreferences(enabled = false, profileId = p1.id))
        assertEquals(ScreensaverFeedResult.Disabled, loader.loadFeed(disabled))

        val missingProfile = AppSettings(profiles = listOf(p1), activeProfileId = p1.id, screensaver = ScreensaverPreferences(enabled = true, profileId = "deleted"))
        assertEquals(ScreensaverFeedResult.Disabled, loader.loadFeed(missingProfile))
        assertEquals(0, calls)
    }

    @Test
    fun `PIN-locked profile is blocked by default without network requests and allowed only on explicit opt-in`() = runBlocking {
        var calls = 0
        val loader = ScreensaverFeedLoader(apiWithHandler { request ->
            calls++
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-05-01","count":2}]"""
                "/api/timeline/bucket" -> HttpStatusCode.OK to """{
                    "id":["img1","vid1"],
                    "fileCreatedAt":["2025-05-10T10:00:00.000","2025-05-10T11:00:00.000"],
                    "localOffsetHours":[0.0,0.0],
                    "isImage":[true,false],
                    "isFavorite":[true,true]
                }"""
                else -> HttpStatusCode.NotFound to "{}"
            }
        })
        val locked = lockedProfile()

        // Default: PIN-locked profile must never load or leak photos.
        val blockedSettings = AppSettings(
            profiles = listOf(locked),
            activeProfileId = locked.id,
            screensaver = ScreensaverPreferences(enabled = true, profileId = locked.id, allowWhenPinLocked = false)
        )
        assertEquals(ScreensaverFeedResult.PinLocked, loader.loadFeed(blockedSettings))
        assertEquals(0, calls)

        // Explicit opt-in while unlocked allows loading still photos only.
        val allowedSettings = blockedSettings.copy(
            screensaver = blockedSettings.screensaver.copy(allowWhenPinLocked = true)
        )
        val result = loader.loadFeed(allowedSettings, Random(1)) as ScreensaverFeedResult.Ready
        assertEquals(listOf("img1"), result.slides.map { it.asset.id })
        assertEquals(locked.credentials, result.credentials)
    }

    @Test
    fun `screensaver uses bound profile credentials even when a different profile is active`() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val dad = unlockedProfile(id = "dad", url = "https://dad.immich.local", token = "dad-token")
        val mom = lockedProfile(id = "mom", url = "https://mom.immich.local", token = "mom-token")
        val loader = ScreensaverFeedLoader(apiWithHandler(activeCreds = mom.credentials) { request ->
            requests += request
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-04-01","count":1}]"""
                "/api/timeline/bucket" -> HttpStatusCode.OK to """{
                    "id":["dad-photo"],
                    "fileCreatedAt":["2025-04-05T10:00:00.000"],
                    "localOffsetHours":[0.0],
                    "isImage":[true],
                    "isFavorite":[true]
                }"""
                else -> HttpStatusCode.NotFound to "{}"
            }
        })

        val settings = AppSettings(
            profiles = listOf(dad, mom),
            activeProfileId = mom.id,
            viewer = ViewerPreferences(photoQuality = PhotoQuality.Fullsize),
            screensaver = ScreensaverPreferences(
                enabled = true,
                profileId = dad.id,
                source = ScreensaverSource.Favorites
            )
        )

        val result = loader.loadFeed(settings, Random(1)) as ScreensaverFeedResult.Ready
        assertEquals(dad.credentials, result.credentials)
        assertTrue(requests.all { it.url.host == "dad.immich.local" })
        assertTrue(requests.all { it.headers[HttpHeaders.Authorization] == "Bearer dad-token" })
        assertEquals("true", requests[0].url.parameters["isFavorite"])
        assertEquals("timeline", requests[0].url.parameters["visibility"])
        assertEquals(
            "https://dad.immich.local/api/assets/dad-photo/thumbnail?size=fullsize",
            result.slides.single().imageUrl
        )
        assertEquals(
            "https://dad.immich.local/api/assets/dad-photo/thumbnail?size=preview",
            result.slides.single().fallbackUrl
        )
    }

    @Test
    fun `recent source fetches only the newest buckets and recovers from partial bucket failures`() = runBlocking {
        val fetchedBuckets = mutableListOf<String>()
        val p1 = unlockedProfile()
        val loader = ScreensaverFeedLoader(apiWithHandler { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[
                    {"timeBucket":"2025-06-01","count":1},
                    {"timeBucket":"2025-05-01","count":1},
                    {"timeBucket":"2025-04-01","count":1},
                    {"timeBucket":"2025-03-01","count":1}
                ]"""
                "/api/timeline/bucket" -> {
                    val bucket = request.url.parameters["timeBucket"]!!.take(7)
                    fetchedBuckets += bucket
                    if (bucket == "2025-05") {
                        HttpStatusCode.InternalServerError to """{"message":"boom"}"""
                    } else {
                        HttpStatusCode.OK to """{
                            "id":["$bucket-a"],
                            "fileCreatedAt":["$bucket-10T10:00:00.000"],
                            "localOffsetHours":[0.0],
                            "isImage":[true],
                            "isFavorite":[false]
                        }"""
                    }
                }
                else -> HttpStatusCode.NotFound to "{}"
            }
        })

        val settings = AppSettings(
            profiles = listOf(p1),
            activeProfileId = p1.id,
            screensaver = ScreensaverPreferences(enabled = true, profileId = p1.id, source = ScreensaverSource.Recent)
        )

        val result = loader.loadFeed(settings, Random(1)) as ScreensaverFeedResult.Ready
        assertEquals(listOf("2025-06", "2025-05", "2025-04"), fetchedBuckets)
        assertEquals(setOf("2025-06-a", "2025-04-a"), result.slides.map { it.asset.id }.toSet())
    }

    @Test
    fun `all source caps slides and deduplicates, video-only returns Empty, all-bucket errors return Error`() = runBlocking {
        val p1 = unlockedProfile()

        // All source with > MAX_SLIDES photos + duplicates -> deduplicated & capped at MAX_SLIDES.
        val ids = (1..150).map { "\"img-$it\"" } + "\"img-1\""
        val dates = List(151) { "\"2025-05-10T10:00:00.000\"" }
        val offsets = List(151) { "0.0" }
        val isImages = List(151) { "true" }
        val isFavs = List(151) { "false" }
        val cappedLoader = ScreensaverFeedLoader(apiWithHandler { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-05-01","count":151}]"""
                "/api/timeline/bucket" -> HttpStatusCode.OK to """{
                    "id":[${ids.joinToString(",")}],
                    "fileCreatedAt":[${dates.joinToString(",")}],
                    "localOffsetHours":[${offsets.joinToString(",")}],
                    "isImage":[${isImages.joinToString(",")}],
                    "isFavorite":[${isFavs.joinToString(",")}]
                }"""
                else -> HttpStatusCode.NotFound to "{}"
            }
        })
        val ready = cappedLoader.loadSlidesForProfile(
            profile = p1,
            preferences = ScreensaverPreferences(source = ScreensaverSource.All),
            photoQuality = PhotoQuality.Preview,
            random = Random(3)
        ) as ScreensaverFeedResult.Ready
        assertEquals(ScreensaverFeedLoader.MAX_SLIDES, ready.slides.size)
        assertEquals(ready.slides.size, ready.slides.map { it.asset.id }.toSet().size)

        // Video-only bucket -> Empty.
        val videoOnlyLoader = ScreensaverFeedLoader(apiWithHandler { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-05-01","count":1}]"""
                "/api/timeline/bucket" -> HttpStatusCode.OK to """{
                    "id":["vid-1"],"fileCreatedAt":["2025-05-10T10:00:00.000"],"localOffsetHours":[0.0],"isImage":[false],"isFavorite":[true]
                }"""
                else -> HttpStatusCode.NotFound to "{}"
            }
        })
        assertEquals(
            ScreensaverFeedResult.Empty,
            videoOnlyLoader.loadSlidesForProfile(p1, ScreensaverPreferences(), PhotoQuality.Preview)
        )

        // All bucket fetches fail -> Error.
        val failingBucketsLoader = ScreensaverFeedLoader(apiWithHandler { request ->
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-05-01","count":2}]"""
                else -> HttpStatusCode.InternalServerError to """{"message":"down"}"""
            }
        })
        assertEquals(
            ScreensaverFeedResult.Error,
            failingBucketsLoader.loadSlidesForProfile(p1, ScreensaverPreferences(), PhotoQuality.Preview)
        )
    }

    @Test
    fun `forwards x-api-key and custom headers on bucket requests for API key profiles`() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val apiKeyProfile = UserProfile(
            id = "api-profile",
            name = "SSO User",
            profilePictureUrl = null,
            credentials = ImmichCredentials(
                serverUrl = "https://sso.immich.local",
                accessToken = "api-key-secret",
                authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                customHeaders = listOf(
                    com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid-99")
                )
            )
        )
        val loader = ScreensaverFeedLoader(apiWithHandler { request ->
            requests += request
            when (request.url.encodedPath) {
                "/api/timeline/buckets" -> HttpStatusCode.OK to """[{"timeBucket":"2025-07-01","count":1}]"""
                "/api/timeline/bucket" -> HttpStatusCode.OK to """{
                    "id":["sso-photo"],
                    "fileCreatedAt":["2025-07-02T10:00:00.000"],
                    "localOffsetHours":[0.0],
                    "isImage":[true],
                    "isFavorite":[true]
                }"""
                else -> HttpStatusCode.NotFound to "{}"
            }
        })

        val settings = AppSettings(
            profiles = listOf(apiKeyProfile),
            activeProfileId = apiKeyProfile.id,
            screensaver = ScreensaverPreferences(enabled = true, profileId = apiKeyProfile.id)
        )
        val ready = loader.loadFeed(settings, Random(1)) as ScreensaverFeedResult.Ready
        assertEquals(listOf("sso-photo"), ready.slides.map { it.asset.id })
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.headers[com.jagapathi.immichtv.network.AuthInterceptor.API_KEY_HEADER] == "api-key-secret" })
        assertTrue(requests.all { it.headers[HttpHeaders.Authorization] == null })
        assertTrue(requests.all { it.headers["CF-Access-Client-Id"] == "cid-99" })
    }
}
