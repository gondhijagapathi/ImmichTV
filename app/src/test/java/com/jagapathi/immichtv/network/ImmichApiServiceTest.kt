package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ImmichUserDto
import com.jagapathi.immichtv.model.TimeBucketDto
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.ui.components.UiText
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import com.jagapathi.immichtv.network.ImmichApiService.Companion.installAuthRedirectGuard
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.util.Collections
import javax.net.ssl.SSLException

class ImmichApiServiceTest {

    private val mockConfig = object : ImmichApiConfig {
        override val baseUrl: String = "http://localhost"
        override val accessToken: String = "dummy-token"
    }

    private fun jsonClient(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun `getUserMe returns correctly mapped user`() = runBlocking {
        val client = jsonClient { request ->
            respond(
                content = Json.encodeToString(
                    ImmichUserDto(
                        id = "user-123",
                        name = "Immich User",
                        profileImagePath = "/path/to/image.jpg"
                    )
                ),
                status = HttpStatusCode.OK,
                headers = jsonHeaders
            )
        }

        val apiService = ImmichApiService(client, mockConfig)
        val user = apiService.getUserMe()

        assertEquals("user-123", user.id)
        assertEquals("Immich User", user.name)
    }

    @Test
    fun `getProfileImageUrl returns correct url`() {
        val apiService = ImmichApiService(jsonClient { respondOk() }, mockConfig)
        val url = apiService.getProfileImageUrl("u1", "http://immich.local/")
        assertEquals("http://immich.local/api/users/u1/profile-image", url)
    }

    @Test
    fun `getVideoPlaybackUrl points at the stream that supports seeking`() {
        val apiService = ImmichApiService(jsonClient { respondOk() }, mockConfig)
        val url = apiService.getVideoPlaybackUrl("a1", "http://immich.local/api/")
        assertEquals("http://immich.local/api/assets/a1/video/playback", url)
    }

    @Test
    fun `getAlbums parses album responses from Immich v2 and v3`() = runBlocking {
        val client = jsonClient {
            respond(
                content = """
                    [{
                      "albumName": "Holidays",
                      "albumThumbnailAssetId": "asset-1",
                      "albumUsers": [{"user": {"id": "user-2", "email": "b@b.c", "name": "B"}, "role": "editor"}],
                      "assetCount": 42,
                      "assets": [],
                      "createdAt": "2024-05-01T10:00:00.000Z",
                      "description": "Beach trip",
                      "startDate": "2024-04-28T08:00:00.000Z",
                      "endDate": "2024-05-01T18:30:00.000Z",
                      "hasSharedLink": false,
                      "id": "album-1",
                      "isActivityEnabled": true,
                      "order": "desc",
                      "owner": {"id": "user-1", "email": "a@b.c", "name": "A"},
                      "ownerId": "user-1",
                      "shared": true,
                      "updatedAt": "2024-05-02T10:00:00.000Z"
                    },
                    {
                      "albumName": "Shared with me",
                      "albumThumbnailAssetId": null,
                      "albumUsers": [
                        {"user": {"id": "user-2", "email": "b@b.c", "name": "B"}, "role": "owner"},
                        {"user": {"id": "user-1", "email": "a@b.c", "name": "A"}, "role": "viewer"}
                      ],
                      "assetCount": 0,
                      "contributorCounts": [],
                      "createdAt": "2024-05-01T10:00:00.000Z",
                      "description": null,
                      "hasSharedLink": false,
                      "id": "album-2",
                      "isActivityEnabled": true,
                      "order": "asc",
                      "shared": true,
                      "updatedAt": "2024-05-02T10:00:00.000Z"
                    }]
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = jsonHeaders
            )
        }

        val albums = ImmichApiService(client, mockConfig).getAlbums()

        assertEquals(2, albums.size)
        val (v2, v3) = albums
        assertEquals("Holidays", v2.albumName)
        assertEquals("asset-1", v2.albumThumbnailAssetId)
        assertEquals(42, v2.assetCount)
        assertEquals(Instant.parse("2024-04-28T08:00:00Z"), v2.startDate)
        assertEquals(Instant.parse("2024-05-01T18:30:00Z"), v2.endDate)
        // v2 sends the owner separately from the people the album is shared with.
        assertEquals("user-1", v2.albumOwner?.id)
        assertNull(v3.albumThumbnailAssetId)
        assertNull(v3.description)
        assertNull(v3.endDate)
        assertEquals("asc", v3.order)
        // v3 lists the owner first among the album's users.
        assertEquals("user-2", v3.albumOwner?.id)
    }

    @Test
    fun `getAllAlbums merges own and shared albums`() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<HttpRequestData>())
        fun album(id: String) = """{"id": "$id", "albumName": "$id"}"""
        val client = jsonClient { request ->
            requests += request
            // Like servers before v3; v3 ignores `shared` and lists every album both times.
            val body = when (request.url.parameters["shared"]) {
                "true" -> "[${album("shared-with-me")}, ${album("shared-by-me")}]"
                else -> "[${album("mine")}, ${album("shared-by-me")}]"
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }

        val albums = ImmichApiService(client, mockConfig).getAllAlbums()

        assertEquals(listOf("mine", "shared-by-me", "shared-with-me"), albums.map { it.id })
        assertEquals(setOf(null, "true"), requests.map { it.url.parameters["shared"] }.toSet())
    }

    @Test
    fun `getAlbum asks for the album without its assets`() = runBlocking {
        var request: HttpRequestData? = null
        val client = jsonClient {
            request = it
            respond("""{"id": "album-1", "albumName": "Tokyo"}""", HttpStatusCode.OK, jsonHeaders)
        }

        val album = ImmichApiService(client, mockConfig).getAlbum("album-1")

        assertEquals("Tokyo", album.albumName)
        assertEquals("http://localhost/api/albums/album-1?withoutAssets=true", request?.url.toString())
    }

    @Test
    fun `getAllPeople follows pagination and parses dates`() = runBlocking {
        val requestedPages = mutableListOf<String?>()
        val client = jsonClient { request ->
            val page = request.url.parameters["page"]
            requestedPages += page
            val body = when (page) {
                "1" -> """{"hasNextPage": true, "hidden": 0, "total": 2, "people": [
                    {"id": "p1", "name": "Alice", "birthDate": "1990-04-12", "isFavorite": true, "isHidden": false,
                     "thumbnailPath": "/t/1.jpeg", "updatedAt": "2024-05-01T10:00:00.123Z"}]}"""
                else -> """{"hasNextPage": false, "hidden": 0, "total": 2, "people": [
                    {"id": "p2", "name": "Bob", "birthDate": null, "isHidden": false,
                     "thumbnailPath": "/t/2.jpeg", "updatedAt": "2024-05-01T12:00:00+02:00"}]}"""
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }

        val people = ImmichApiService(client, mockConfig).getAllPeople()

        assertEquals(listOf("1", "2"), requestedPages)
        assertEquals(listOf("p1", "p2"), people.map { it.id })
        assertEquals(LocalDate.of(1990, 4, 12), people[0].birthDate)
        assertEquals(Instant.parse("2024-05-01T10:00:00.123Z"), people[0].updatedAt)
        assertNull(people[1].birthDate)
        assertEquals(Instant.parse("2024-05-01T10:00:00Z"), people[1].updatedAt)
    }

    @Test
    fun `getAllPeople handles servers without pagination`() = runBlocking {
        var requests = 0
        val client = jsonClient {
            requests++
            respond("""{"hidden": 0, "total": 1, "people": [{"id": "p1", "name": "Alice"}]}""", HttpStatusCode.OK, jsonHeaders)
        }

        val people = ImmichApiService(client, mockConfig).getAllPeople()

        assertEquals(1, requests)
        assertEquals(listOf("p1"), people.map { it.id })
    }

    @Test
    fun `getPerson and getPersonStatistics fetch one person`() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val client = jsonClient { request ->
            requests += request.url.toString()
            val body = if (request.url.encodedPath.endsWith("statistics")) {
                """{"assets": 42}"""
            } else {
                """{"id": "p1", "name": "Alice", "birthDate": null, "isHidden": false, "thumbnailPath": "/t/1.jpeg"}"""
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val apiService = ImmichApiService(client, mockConfig)

        assertEquals("Alice", apiService.getPerson("p1").name)
        assertEquals(42, apiService.getPersonStatistics("p1").assets)
        assertEquals(
            listOf("http://localhost/api/people/p1", "http://localhost/api/people/p1/statistics"),
            requests
        )
    }

    @Test
    fun `person thumbnail URLs change when the person is updated`() {
        val apiService = ImmichApiService(jsonClient { error("No requests expected") }, mockConfig)

        assertEquals("http://localhost/api/people/p1/thumbnail", apiService.getPersonThumbnailUrl("p1"))
        assertEquals(
            "http://localhost/api/people/p1/thumbnail?updatedAt=2024-05-01T10:00:00.123Z",
            apiService.getPersonThumbnailUrl("p1", Instant.parse("2024-05-01T10:00:00.123Z"))
        )
    }

    @Test
    fun `timeline requests send only the filters that are set`() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            requests += request
            val body = if (request.url.encodedPath.endsWith("buckets")) {
                """[{"timeBucket": "2024-05-01", "count": 3}]"""
            } else {
                """{"id": [], "fileCreatedAt": []}"""
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val apiService = ImmichApiService(client, mockConfig)
        val albumQuery = TimelineQuery(albumId = "album-1", order = "asc")

        val buckets = apiService.getTimeBuckets(albumQuery)
        // Older servers list buckets as full timestamps, which are passed back unchanged.
        apiService.getTimeBucket("2024-05-01T00:00:00.000Z", albumQuery)

        assertEquals(listOf(TimeBucketDto("2024-05-01", 3)), buckets)
        assertEquals(
            mapOf("albumId" to listOf("album-1"), "order" to listOf("asc")),
            requests[0].url.parameters.entries().associate { it.key to it.value }
        )
        assertEquals("2024-05-01T00:00:00.000Z", requests[1].url.parameters["timeBucket"])
    }

    @Test
    fun `failed requests map to readable messages`() = runBlocking {
        suspend fun messageFor(
            status: HttpStatusCode,
            contentType: String = "application/json",
            body: String = "{}",
            followRedirects: Boolean = true
        ): UiText {
            val client = HttpClient(
                MockEngine {
                    respond(body, status, headersOf(HttpHeaders.ContentType, contentType))
                }
            ) {
                expectSuccess = true
                this.followRedirects = followRedirects
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true })
                }
            }
            try {
                ImmichApiService(client, mockConfig).getUserMe()
                fail("Expected the request to fail")
            } catch (e: Exception) {
                return e.toUserMessage()
            }
            error("unreachable")
        }

        assertEquals(UiText(R.string.error_session_expired), messageFor(HttpStatusCode.Unauthorized))
        assertEquals(UiText(R.string.error_forbidden), messageFor(HttpStatusCode.Forbidden))
        assertEquals(UiText(R.string.error_server_not_found), messageFor(HttpStatusCode.NotFound))
        assertEquals(UiText(R.string.error_client_rejected, 429), messageFor(HttpStatusCode.TooManyRequests))
        assertEquals(
            UiText(R.string.error_redirect, 302),
            messageFor(HttpStatusCode.Found, followRedirects = false)
        )
        assertEquals(UiText(R.string.error_server, 502), messageFor(HttpStatusCode.BadGateway))
        assertEquals(
            UiText(R.string.error_unexpected_response),
            messageFor(HttpStatusCode.OK, "text/html", "<html>router login</html>")
        )
        assertEquals(UiText(R.string.error_unknown_host), UnknownHostException("immich.local").toUserMessage())
        assertEquals(UiText(R.string.error_timeout), SocketTimeoutException("timed out").toUserMessage())
        assertEquals(
            UiText(R.string.error_timeout),
            HttpRequestTimeoutException("http://localhost", 1_000L).toUserMessage()
        )
        assertEquals(UiText(R.string.error_connect), ConnectException("refused").toUserMessage())
        assertEquals(UiText(R.string.error_connect), NoRouteToHostException("unreachable").toUserMessage())
        assertEquals(UiText(R.string.error_connection_interrupted), SocketException("reset").toUserMessage())
        assertEquals(UiText(R.string.error_ssl), SSLException("handshake failed").toUserMessage())
        assertEquals(UiText(R.string.error_unexpected_response), SerializationException("bad json").toUserMessage())
        assertEquals(UiText(R.string.error_generic, "boom"), IllegalStateException("boom").toUserMessage())
        assertEquals(UiText(R.string.error_generic, "IllegalStateException"), IllegalStateException().toUserMessage())
        assertEquals(UiText(R.string.error_generic, "IllegalStateException"), IllegalStateException("   ").toUserMessage())
        val anonymous = object : RuntimeException() {}
        assertEquals(UiText(R.string.error_generic, anonymous.javaClass.name), anonymous.toUserMessage())
    }

    @Test
    fun `isSessionExpired matches only HTTP 401 responses`() = runBlocking {
        suspend fun exceptionFor(status: HttpStatusCode): Exception {
            val client = jsonClient { respond("{}", status, jsonHeaders) }
            try {
                ImmichApiService(client, mockConfig).getUserMe()
                fail("Expected failure")
            } catch (e: Exception) {
                return e
            }
            error("unreachable")
        }

        assertTrue(exceptionFor(HttpStatusCode.Unauthorized).isSessionExpired())
        assertFalse(exceptionFor(HttpStatusCode.Forbidden).isSessionExpired())
        assertFalse(exceptionFor(HttpStatusCode.NotFound).isSessionExpired())
        assertFalse(exceptionFor(HttpStatusCode.InternalServerError).isSessionExpired())
        assertFalse(SocketTimeoutException("timed out").isSessionExpired())
    }

    @Test
    fun `getProfileImageUrl appends updatedAt when provided`() {
        val apiService = ImmichApiService(jsonClient { error("No requests expected") }, mockConfig)
        assertEquals(
            "http://immich.local/api/users/u1/profile-image?updatedAt=2024-05-01T10:00:00Z",
            apiService.getProfileImageUrl("u1", "http://immich.local", Instant.parse("2024-05-01T10:00:00Z"))
        )
    }

    @Test
    fun `getAllPeople stops if a server repeats the same page forever`() = runBlocking {
        var requests = 0
        val client = jsonClient {
            requests++
            respond(
                """{"hasNextPage": true, "people": [{"id": "p1", "name": "Alice"}]}""",
                HttpStatusCode.OK,
                jsonHeaders
            )
        }

        val people = ImmichApiService(client, mockConfig).getAllPeople()

        assertEquals(2, requests)
        assertEquals(listOf("p1"), people.map { it.id })
    }

    @Test
    fun `login posts email and password with device headers`() = runBlocking {
        var captured: HttpRequestData? = null
        val client = jsonClient { request ->
            captured = request
            respond(
                """{"accessToken": "tok-1", "userId": "u1", "userEmail": "a@b.c", "name": "Asha"}""",
                HttpStatusCode.Created,
                jsonHeaders
            )
        }

        val response = ImmichApiService(client, mockConfig, deviceModel = "BRAVIA 4K")
            .login("http://immich.local/", "a@b.c", "secret")

        assertEquals("tok-1", response.accessToken)
        assertEquals("u1", response.userId)
        val request = captured!!
        assertEquals("http://immich.local/api/auth/login", request.url.toString())
        assertEquals(HttpMethod.Post, request.method)
        assertEquals(ContentType.Application.Json, request.body.contentType)
        assertEquals("BRAVIA 4K", request.headers["devicemodel"])
        assertEquals("Android TV", request.headers["devicetype"])
        val body = (request.body as TextContent).text
        assertTrue(body.contains("\"email\":\"a@b.c\""))
        assertTrue(body.contains("\"password\":\"secret\""))
    }

    @Test
    fun `logout posts bearer token to auth logout`() = runBlocking {
        var captured: HttpRequestData? = null
        val client = jsonClient { request ->
            captured = request
            respond("""{"successful": true, "redirectUri": "/auth/login"}""", HttpStatusCode.OK, jsonHeaders)
        }

        ImmichApiService(client, mockConfig).logout()

        val request = captured!!
        assertEquals("http://localhost/api/auth/logout", request.url.toString())
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("Bearer dummy-token", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `redirect guard strips auth header cross-origin and keeps it same-origin`() = runBlocking {
        val seen = mutableListOf<Pair<String, String?>>()
        val client = jsonClient { request ->
            seen += request.url.toString() to request.headers[HttpHeaders.Authorization]
            when (request.url.toString()) {
                "http://localhost/api/users/me" -> respond(
                    "",
                    HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "http://localhost/api/v2/users/me")
                )
                "http://localhost/api/v2/users/me" -> respond(
                    "",
                    HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "http://evil.example.com/api/users/me")
                )
                else -> respond("""{"id": "u1"}""", HttpStatusCode.OK, jsonHeaders)
            }
        }.installAuthRedirectGuard()

        ImmichApiService(client, mockConfig).getUserMe()

        assertEquals(
            listOf(
                "http://localhost/api/users/me" to "Bearer dummy-token",
                "http://localhost/api/v2/users/me" to "Bearer dummy-token",
                "http://evil.example.com/api/users/me" to null
            ),
            seen
        )
    }

    @Test
    fun `invalid dates fail as SerializationException`() {
        val json = Json { ignoreUnknownKeys = true }
        val instantError = runCatching {
            json.decodeFromString<ImmichUserDto>("""{"id": "u1", "profileChangedAt": "not-a-date"}""")
        }.exceptionOrNull()
        assertTrue(instantError is SerializationException)

        val dateError = runCatching {
            json.decodeFromString<com.jagapathi.immichtv.model.ImmichPersonResponseDto>(
                """{"id": "p1", "birthDate": "not-a-date"}"""
            )
        }.exceptionOrNull()
        assertTrue(dateError is SerializationException)
    }

    @Test
    fun `downloadProfileImage refuses cross-origin URLs and oversized responses`() = runBlocking {
        var called = false
        val client = jsonClient {
            called = true
            respond(byteArrayOf(1, 2, 3, 4), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val service = ImmichApiService(client, mockConfig)

        assertEquals(
            null,
            service.downloadProfileImage("https://evil.example.com/api/users/u1/profile-image", "https://photos.example.com", "tok")
        )
        assertEquals(false, called)

        assertEquals(
            null,
            service.downloadProfileImage("https://photos.example.com/api/users/u1/profile-image", "https://photos.example.com", "tok", maxBytes = 3)
        )
        assertEquals(true, called)

        assertEquals(
            listOf<Byte>(1, 2, 3, 4),
            service.downloadProfileImage("https://photos.example.com/api/users/u1/profile-image", "https://photos.example.com", "tok", maxBytes = 4)?.toList()
        )
        assertNull(
            service.downloadProfileImage("https://photos.example.com/api/users/u1/profile-image", "https://photos.example.com", "tok", maxBytes = 0)
        )
        assertEquals(
            listOf<Byte>(1, 2, 3, 4),
            service.downloadProfileImage("https://photos.example.com/api/users/u1/profile-image", "https://photos.example.com", "tok", maxBytes = Int.MAX_VALUE)?.toList()
        )
    }

    @Test
    fun `getAllPeople keeps the initial credentials across pages`() = runBlocking {
        var activeToken = "token-a"
        val dynamicConfig = object : ImmichApiConfig {
            override val baseUrl: String = "http://localhost"
            override val accessToken: String get() = activeToken
        }
        val seenTokens = mutableListOf<String?>()
        val client = jsonClient { request ->
            seenTokens += request.headers[HttpHeaders.Authorization]
            if (request.url.parameters["page"] == "1") {
                activeToken = "token-b"
                respond("""{"hasNextPage": true, "people": [{"id": "p1", "name": "Alice"}]}""", HttpStatusCode.OK, jsonHeaders)
            } else {
                respond("""{"hasNextPage": false, "people": [{"id": "p2", "name": "Bob"}]}""", HttpStatusCode.OK, jsonHeaders)
            }
        }

        val people = ImmichApiService(client, dynamicConfig).getAllPeople()
        assertEquals(listOf("p1", "p2"), people.map { it.id })
        assertEquals(listOf("Bearer token-a", "Bearer token-a"), seenTokens)
    }

    @Test
    fun `parses Immich v4 nullable fields across login, user, album, and person responses`() = runBlocking {
        val client = jsonClient { request ->
            val body = when (request.url.encodedPath) {
                "/api/auth/login" -> """{"accessToken": "tok-4", "userId": "u1", "userEmail": "a@b.c",
                    "name": null, "profileImagePath": null, "isAdmin": false, "isOnboarded": true,
                    "shouldChangePassword": false}"""
                "/api/users/me" -> """{"id": "u1", "email": "a@b.c", "name": null, "profileImagePath": null,
                    "profileChangedAt": "2026-12-21T00:00:00.000Z"}"""
                "/api/albums" -> """[{"id": "a1", "albumName": "Pinned", "albumThumbnailAssetId": null,
                    "assetCount": 0, "description": null, "shared": false, "hasSharedLink": false,
                    "isActivityEnabled": true, "isPinned": true, "albumUsers": [
                        {"role": "owner", "user": {"id": "u1", "email": "a@b.c", "name": null, "profileImagePath": null}}
                    ]}]"""
                "/api/people" -> """{"hasNextPage": false, "hidden": 0, "total": 1, "people": [
                    {"id": "p1", "name": null, "birthDate": null, "isFavorite": false, "isHidden": false,
                     "thumbnailPath": null, "updatedAt": "2026-12-21T00:00:00.000Z"}]}"""
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val apiService = ImmichApiService(client, mockConfig)

        val login = apiService.login("http://localhost", "a@b.c", "secret")
        assertNull(login.name)
        assertNull(login.profileImagePath)

        val me = apiService.getUserMe()
        assertNull(me.name)
        assertNull(me.profileImagePath)

        val album = apiService.getAlbums().single()
        assertNull(album.description)
        assertEquals("u1", album.albumOwner?.id)
        assertNull(album.albumOwner?.name)

        val person = apiService.getAllPeople().single()
        assertNull(person.name)
        assertNull(person.thumbnailPath)
        assertNull(person.birthDate)
    }

    @Test
    fun `favorites timeline query sends isFavorite, visibility, and withStacked`() = runBlocking {
        var captured: HttpRequestData? = null
        val client = jsonClient { request ->
            captured = request
            respond("""[{"timeBucket": "2025-01-01", "count": 4}]""", HttpStatusCode.OK, jsonHeaders)
        }

        val buckets = ImmichApiService(client, mockConfig).getTimeBuckets(TimelineQuery.Favorites)

        assertEquals(listOf(TimeBucketDto("2025-01-01", 4)), buckets)
        assertEquals(
            mapOf(
                "isFavorite" to listOf("true"),
                "visibility" to listOf("timeline"),
                "withStacked" to listOf("true")
            ),
            captured!!.url.parameters.entries().associate { it.key to it.value }
        )
    }

    @Test
    fun `getMemories sends ISO date parameter and omits it when null`() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            captured += request
            respond(
                """[{
                  "id": "mem-1",
                  "type": "on_this_day",
                  "data": {"year": 2023},
                  "memoryAt": "2023-12-23T00:00:00.000Z",
                  "assets": [{
                    "id": "a1",
                    "type": "IMAGE",
                    "localDateTime": "2023-12-23T15:30:00.000Z",
                    "fileCreatedAt": "2023-12-23T10:00:00.000Z",
                    "isFavorite": true,
                    "thumbhash": null,
                    "exifInfo": {"city": "Hyderabad", "country": "India"}
                  }]
                }]""",
                HttpStatusCode.OK,
                jsonHeaders
            )
        }
        val api = ImmichApiService(client, mockConfig)

        val memories = api.getMemories(LocalDate.of(2026, 12, 23))
        api.getMemories(forDate = null)

        assertEquals("2026-12-23", captured[0].url.parameters["for"])
        assertEquals("Bearer dummy-token", captured[0].headers[HttpHeaders.Authorization])
        assertNull(captured[1].url.parameters["for"])
        val memory = memories.single()
        assertEquals("mem-1", memory.id)
        assertEquals(2023, memory.data?.year)
        assertEquals("a1", memory.assets.single().id)
        assertEquals("Hyderabad", memory.assets.single().exifInfo?.city)
    }

    @Test
    fun `getMemories retries with ISO datetime on HTTP 400 and does not retry other errors`() = runBlocking {
        val captured = mutableListOf<String?>()
        val client = jsonClient { request ->
            val forParam = request.url.parameters["for"]
            captured += forParam
            if (forParam == "2026-12-23") {
                respond(
                    """{"message":"Validation failed"}""",
                    HttpStatusCode.BadRequest,
                    jsonHeaders
                )
            } else {
                respond(
                    """[{"id": "mem-legacy", "type": "on_this_day", "data": {"year": 2022}, "assets": []}]""",
                    HttpStatusCode.OK,
                    jsonHeaders
                )
            }
        }
        val api = ImmichApiService(client, mockConfig)

        val memories = api.getMemories(LocalDate.of(2026, 12, 23))

        assertEquals(listOf("2026-12-23", "2026-12-23T12:00:00Z"), captured)
        assertEquals("mem-legacy", memories.single().id)

        // Non-400 client errors (e.g. 404 on older servers) must not trigger a retry.
        val notFoundCaptured = mutableListOf<String?>()
        val notFoundClient = jsonClient { request ->
            notFoundCaptured += request.url.parameters["for"]
            respond("""{"message":"Not found"}""", HttpStatusCode.NotFound, jsonHeaders)
        }
        val notFoundApi = ImmichApiService(notFoundClient, mockConfig)
        try {
            notFoundApi.getMemories(LocalDate.of(2026, 12, 23))
            fail("Expected 404 exception")
        } catch (_: Exception) {
            // Expected
        }
        assertEquals(listOf("2026-12-23"), notFoundCaptured)
    }

    @Test
    fun `getAssetsByCity, searchSmart, and searchMetadata serialize filters and parse pages`() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            captured += request
            val body = when (request.url.encodedPath) {
                "/api/search/cities" -> """[
                    {"id": "c1", "type": "IMAGE", "localDateTime": "2024-05-01T10:00:00.000Z",
                     "exifInfo": {"city": "Tokyo", "state": "Tokyo", "country": "Japan"}}
                ]"""
                "/api/search/smart" -> """{
                    "assets": {
                        "count": 1, "total": 2, "nextPage": "2", "nextCursor": null,
                        "items": [{"id": "s1", "type": "VIDEO", "duration": 12000,
                                   "localDateTime": "2024-06-01T18:00:00.000Z",
                                   "exifInfo": {"city": "Paris", "country": "France"}}]
                    }
                }"""
                "/api/search/metadata" -> """{
                    "assets": {
                        "count": 1, "total": 1, "nextPage": null, "nextCursor": "cur-2",
                        "items": [{"id": "m1", "type": "IMAGE", "localDateTime": "2024-07-01T09:00:00.000Z"}]
                    }
                }"""
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val api = ImmichApiService(client, mockConfig)

        val cities = api.getAssetsByCity()
        assertEquals("Tokyo", cities.single().exifInfo?.city)

        val smart = api.searchSmart(query = "sunset", page = 1, size = 50)
        assertEquals("2", smart.assets.nextPage)
        assertEquals("s1", smart.assets.items.single().id)

        val metaPage = api.searchMetadata(city = "Tokyo", page = 1, size = 40)
        assertEquals("cur-2", metaPage.assets.nextCursor)
        api.searchMetadata(city = "Tokyo", cursor = "cur-2", size = 40)

        val smartBody = (captured[1].body as TextContent).text
        assertTrue(smartBody.contains("\"query\":\"sunset\""))
        assertTrue(smartBody.contains("\"visibility\":\"timeline\""))
        assertTrue(smartBody.contains("\"withExif\":true"))

        val metaPageBody = (captured[2].body as TextContent).text
        assertTrue(metaPageBody.contains("\"city\":\"Tokyo\""))
        assertTrue(metaPageBody.contains("\"visibility\":\"timeline\""))
        assertTrue(metaPageBody.contains("\"page\":1"))
        assertFalse(metaPageBody.contains("\"cursor\""))

        val metaCursorBody = (captured[3].body as TextContent).text
        assertTrue(metaCursorBody.contains("\"cursor\":\"cur-2\""))
        assertFalse(metaCursorBody.contains("\"page\""))
    }

    @Test
    fun `getAssetInfo, getStack, and Fullsize thumbnail URLs work and respect explicit timeline credentials`() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            captured += request
            val body = when (request.url.encodedPath) {
                "/api/assets/asset-1" -> """{
                    "id": "asset-1",
                    "originalFileName": "IMG_1234.JPG",
                    "type": "IMAGE",
                    "width": 4032,
                    "height": 3024,
                    "livePhotoVideoId": "live-1",
                    "stack": {"id": "stk-1", "assetCount": 2, "primaryAssetId": "asset-1"},
                    "exifInfo": {
                        "make": "Sony",
                        "model": "ILCE-7M4",
                        "lensModel": "FE 35mm F1.4 GM",
                        "fNumber": 1.4,
                        "focalLength": 35.0,
                        "iso": 200,
                        "exposureTime": "1/500",
                        "fileSizeInByte": 5242880,
                        "city": "Goa",
                        "country": "India"
                    },
                    "people": [{"id": "p1", "name": "Asha", "isHidden": false}]
                }"""
                "/api/stacks/stk-1" -> """{
                    "id": "stk-1",
                    "primaryAssetId": "asset-1",
                    "assets": [
                        {"id": "asset-1", "type": "IMAGE", "localDateTime": "2024-08-15T10:00:00.000Z"},
                        {"id": "asset-2", "type": "IMAGE", "localDateTime": "2024-08-15T10:00:01.000Z"}
                    ]
                }"""
                "/api/timeline/buckets" -> """[{"timeBucket": "2025-02-01", "count": 1}]"""
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val api = ImmichApiService(client, mockConfig)

        val detail = api.getAssetInfo("asset-1")
        assertEquals("IMG_1234.JPG", detail.originalFileName)
        assertEquals("Sony", detail.exifInfo?.make)
        assertEquals("live-1", detail.livePhotoVideoId)
        assertEquals(2, detail.stack?.assetCount)
        assertEquals("Asha", detail.people.single().name)

        val stack = api.getStack("stk-1")
        assertEquals("stk-1", stack.id)
        assertEquals(listOf("asset-1", "asset-2"), stack.assets.map { it.id })

        assertEquals(
            "http://localhost/api/assets/asset-1/thumbnail?size=fullsize",
            api.getAssetThumbnailUrl("asset-1", ImmichApiService.ThumbnailSize.Fullsize)
        )

        api.getTimeBuckets(TimelineQuery.Favorites, serverUrl = "https://other.local", accessToken = "other-tok")
        assertEquals("other.local", captured[2].url.host)
        assertEquals("Bearer other-tok", captured[2].headers[HttpHeaders.Authorization])
    }

    @Test
    fun `sends x-api-key and custom headers across endpoints and supports server ping and version`() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            captured += request
            val body = when (request.url.encodedPath) {
                "/api/server/ping" -> """{"res":"pong"}"""
                "/api/server/version" -> """{"major":2,"minor":4,"patch":0,"prerelease":"rc1"}"""
                "/api/server/about" -> """{"version":"v2.4.0","build":"123","licensed":true}"""
                "/api/users/me" -> """{"id":"u1","name":"Asha","email":"asha@example.com"}"""
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val apiKeyCreds = ImmichCredentials(
            serverUrl = "https://photos.example.com",
            accessToken = "key-xyz",
            authMethod = AuthMethod.ApiKey,
            customHeaders = listOf(CustomHeader("CF-Access-Client-Id", "cid-9"))
        )
        val api = ImmichApiService(
            client,
            object : ImmichApiConfig {
                override val baseUrl = apiKeyCreds.serverUrl
                override val accessToken = apiKeyCreds.accessToken
                override val credentials = apiKeyCreds
            }
        )

        assertTrue(api.pingServer(apiKeyCreds.serverUrl, apiKeyCreds.customHeaders))
        assertEquals("v2.4.0-rc1", api.getServerVersion(apiKeyCreds.serverUrl, apiKeyCreds.customHeaders).formatted())
        assertEquals("v2.4.0", api.getServerAbout().version)

        // Immich v3+ returns prerelease as a JSON integer (or null).
        val v3Client = jsonClient { request ->
            val body = when (request.url.encodedPath) {
                "/api/server/version" -> """{"major":3,"minor":1,"patch":0,"prerelease":2}"""
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val v3Api = ImmichApiService(
            v3Client,
            object : ImmichApiConfig {
                override val baseUrl = apiKeyCreds.serverUrl
                override val accessToken = apiKeyCreds.accessToken
                override val credentials = apiKeyCreds
            }
        )
        assertEquals("v3.1.0-2", v3Api.getServerVersion(apiKeyCreds.serverUrl).formatted())
        assertEquals("Asha", api.getUserMe().name)

        // All 4 requests carried the custom proxy header.
        for (req in captured) {
            assertEquals("cid-9", req.headers["CF-Access-Client-Id"])
        }
        // Authenticated requests used x-api-key and never Authorization.
        assertEquals("key-xyz", captured[2].headers[AuthInterceptor.API_KEY_HEADER])
        assertNull(captured[2].headers[HttpHeaders.Authorization])
        assertEquals("key-xyz", captured[3].headers[AuthInterceptor.API_KEY_HEADER])
        assertNull(captured[3].headers[HttpHeaders.Authorization])
    }

    @Test
    fun `redirect guard strips x-api-key and custom headers when redirected to another origin`() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val client = jsonClient { request ->
            captured += request
            if (request.url.host == "origin.example.com") {
                respond(
                    content = "",
                    status = HttpStatusCode.Found,
                    headers = headersOf(HttpHeaders.Location, "https://other.example.com/target")
                )
            } else {
                respond("""{"id":"u1","name":"Asha"}""", HttpStatusCode.OK, jsonHeaders)
            }
        }.installAuthRedirectGuard()

        val creds = ImmichCredentials(
            serverUrl = "https://origin.example.com",
            accessToken = "api-key-secret",
            authMethod = AuthMethod.ApiKey,
            customHeaders = listOf(CustomHeader("CF-Access-Client-Secret", "cf-secret"))
        )
        val api = ImmichApiService(
            client,
            object : ImmichApiConfig {
                override val baseUrl = creds.serverUrl
                override val accessToken = creds.accessToken
                override val credentials = creds
            }
        )

        api.getUserMe()
        assertEquals(2, captured.size)
        assertEquals("api-key-secret", captured[0].headers[AuthInterceptor.API_KEY_HEADER])
        assertEquals("cf-secret", captured[0].headers["CF-Access-Client-Secret"])
        assertNull(captured[1].headers[AuthInterceptor.API_KEY_HEADER])
        assertNull(captured[1].headers["CF-Access-Client-Secret"])
    }
}
