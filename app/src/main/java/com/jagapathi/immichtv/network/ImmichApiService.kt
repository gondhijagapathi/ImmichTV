package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.ImmichAlbumDto
import com.jagapathi.immichtv.model.ImmichLoginRequestDto
import com.jagapathi.immichtv.model.ImmichLoginResponseDto
import com.jagapathi.immichtv.model.ImmichPeopleDto
import com.jagapathi.immichtv.model.ImmichPersonResponseDto
import com.jagapathi.immichtv.model.ImmichPersonStatisticsDto
import com.jagapathi.immichtv.model.ImmichUserDto
import com.jagapathi.immichtv.model.TimeBucketAssetsDto
import com.jagapathi.immichtv.model.TimeBucketDto
import com.jagapathi.immichtv.model.TimelineQuery
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLQueryComponent
import io.ktor.serialization.kotlinx.json.*
import io.ktor.util.AttributeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.time.Instant

class ImmichApiService(
    private val client: HttpClient = createDefaultClient(),
    private val config: ImmichApiConfig,
    private val deviceModel: String = ""
) {
    val baseUrl: String? get() = config.baseUrl
    val accessToken: String? get() = config.accessToken

    private fun getFullUrl(baseUrl: String, endpoint: String): String {
        val normalizedBase = baseUrl.trim().trimEnd('/')
        // If the URL already contains /api at the end, don't add it again
        val urlWithApi = if (normalizedBase.endsWith("/api")) {
            normalizedBase
        } else {
            "$normalizedBase/api"
        }
        return "$urlWithApi/${endpoint.trimStart('/')}"
    }

    private fun requireBaseUrl(override: String?): String {
        return override ?: config.baseUrl ?: throw IllegalStateException("Server URL not configured")
    }

    private fun requireAccessToken(override: String?): String {
        return override ?: config.accessToken ?: throw IllegalStateException("Access token not configured")
    }

    private fun HttpRequestBuilder.bearerAuth(token: String) {
        header(HttpHeaders.Authorization, AuthInterceptor.bearer(token))
    }

    /** Signs in with email and password and returns a server session token. */
    suspend fun login(serverUrl: String, email: String, password: String): ImmichLoginResponseDto =
        withContext(Dispatchers.IO) {
            client.post(getFullUrl(serverUrl, "auth/login")) {
                contentType(ContentType.Application.Json)
                // Shown under Account Settings -> Devices on the Immich server.
                if (deviceModel.isNotBlank()) header("devicemodel", deviceModel)
                header("devicetype", "Android TV")
                setBody(ImmichLoginRequestDto(email, password))
            }.body()
        }

    /** Revokes the current session on the server. */
    suspend fun logout(serverUrl: String? = null, accessToken: String? = null) {
        val url = requireBaseUrl(serverUrl)
        val token = requireAccessToken(accessToken)
        withContext(Dispatchers.IO) {
            client.post(getFullUrl(url, "auth/logout")) {
                bearerAuth(token)
            }
        }
    }

    suspend fun getUserMe(serverUrl: String? = null, accessToken: String? = null): ImmichUserDto {
        val url = requireBaseUrl(serverUrl)
        val token = requireAccessToken(accessToken)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "users/me")) {
                bearerAuth(token)
            }.body()
        }
    }

    fun getProfileImageUrl(
        userId: String,
        serverUrl: String? = null,
        updatedAt: Instant? = null
    ): String {
        val url = requireBaseUrl(serverUrl)
        val imageUrl = getFullUrl(url, "users/$userId/profile-image")
        return if (updatedAt == null) imageUrl else "$imageUrl?updatedAt=${updatedAt.toString().encodeURLQueryComponent()}"
    }

    suspend fun getAlbums(shared: Boolean? = null): List<ImmichAlbumDto> {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "albums")) {
                bearerAuth(token)
                parameter("shared", shared)
            }.body()
        }
    }

    /**
     * Fetches every album the user can see: their own and those shared with them. Immich v3 lists
     * both by default and ignores `shared`. Older servers list only the user's own albums unless
     * asked for shared ones, so both lists are fetched and merged.
     */
    suspend fun getAllAlbums(): List<ImmichAlbumDto> = coroutineScope {
        val owned = async { getAlbums() }
        val shared = async { getAlbums(shared = true) }
        (owned.await() + shared.await()).distinctBy { it.id }
    }

    suspend fun getAlbum(id: String): ImmichAlbumDto {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "albums/$id")) {
                bearerAuth(token)
                // Servers before Immich v3 send every asset in the album unless told not to.
                parameter("withoutAssets", true)
            }.body()
        }
    }

    suspend fun getPeople(page: Int = 1, size: Int = PEOPLE_PAGE_SIZE): ImmichPeopleDto {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people")) {
                bearerAuth(token)
                parameter("page", page)
                parameter("size", size)
            }.body()
        }
    }

    /** Fetches every page of visible people. */
    suspend fun getAllPeople(): List<ImmichPersonResponseDto> {
        val people = mutableListOf<ImmichPersonResponseDto>()
        val seenIds = mutableSetOf<String>()
        var page = 1
        while (page <= MAX_PEOPLE_PAGES) {
            val response = getPeople(page)
            var added = false
            for (person in response.people) {
                if (seenIds.add(person.id)) {
                    people += person
                    added = true
                }
            }
            // Servers that predate pagination omit hasNextPage and return everyone at once.
            // Stop as well if a server repeats the same page while reporting hasNextPage = true.
            if (!response.hasNextPage || !added) break
            page++
        }
        return people
    }

    suspend fun getPerson(id: String): ImmichPersonResponseDto {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people/$id")) {
                bearerAuth(token)
            }.body()
        }
    }

    /** Counts the photos and videos of a person, leaving out archived ones as the timeline does. */
    suspend fun getPersonStatistics(id: String): ImmichPersonStatisticsDto {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people/$id/statistics")) {
                bearerAuth(token)
            }.body()
        }
    }

    /**
     * [updatedAt] changes the URL when the person's face photo does, so a cached copy isn't shown.
     * The Immich web app does the same.
     */
    fun getPersonThumbnailUrl(
        id: String,
        updatedAt: Instant? = null,
        serverUrl: String? = null
    ): String {
        val url = requireBaseUrl(serverUrl)
        val thumbnailUrl = getFullUrl(url, "people/$id/thumbnail")
        return if (updatedAt == null) thumbnailUrl else "$thumbnailUrl?updatedAt=${updatedAt.toString().encodeURLQueryComponent()}"
    }

    /** Lists the months that have assets matching [query], newest first. */
    suspend fun getTimeBuckets(query: TimelineQuery): List<TimeBucketDto> {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "timeline/buckets")) {
                bearerAuth(token)
                timelineFilters(query)
            }.body()
        }
    }

    /** Fetches the assets of one month, newest first. [timeBucket] comes from [getTimeBuckets]. */
    suspend fun getTimeBucket(timeBucket: String, query: TimelineQuery): TimeBucketAssetsDto {
        val url = requireBaseUrl(null)
        val token = requireAccessToken(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "timeline/bucket")) {
                bearerAuth(token)
                timelineFilters(query)
                // Buckets are listed as dates, but this endpoint documents a full timestamp.
                parameter("timeBucket", if ('T' in timeBucket) timeBucket else "${timeBucket}T00:00:00.000Z")
            }.body()
        }
    }

    private fun HttpRequestBuilder.timelineFilters(query: TimelineQuery) {
        parameter("albumId", query.albumId)
        parameter("personId", query.personId)
        parameter("isFavorite", query.isFavorite)
        parameter("visibility", query.visibility)
        if (query.withPartners) parameter("withPartners", true)
        if (query.withStacked) parameter("withStacked", true)
        parameter("order", query.order)
    }

    fun getAssetThumbnailUrl(assetId: String, size: ThumbnailSize, serverUrl: String? = null): String {
        val url = requireBaseUrl(serverUrl)
        return getFullUrl(url, "assets/$assetId/thumbnail?size=${size.value}")
    }

    /**
     * Streams a video: the copy the server transcoded for playback if it made one, otherwise the
     * original. Supports byte ranges, so players can seek.
     */
    fun getVideoPlaybackUrl(assetId: String, serverUrl: String? = null): String {
        val url = requireBaseUrl(serverUrl)
        return getFullUrl(url, "assets/$assetId/video/playback")
    }

    enum class ThumbnailSize(val value: String) {
        /** Small, for grids (250px by default). */
        Thumbnail("thumbnail"),

        /** Large enough to fill a screen (1440px by default). */
        Preview("preview")
    }

    companion object {
        const val PEOPLE_PAGE_SIZE = 500
        private const val MAX_PEOPLE_PAGES = 100
        private val AuthOriginKey = AttributeKey<String>("ImmichAuthOrigin")

        fun createDefaultClient(okHttpClient: OkHttpClient = OkHttpClient()) = HttpClient(OkHttp) {
            expectSuccess = true
            engine {
                preconfigured = okHttpClient
            }
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                })
            }
        }.installAuthRedirectGuard()

        /**
         * Strips `Authorization` if a redirect sends a request to a different origin, as defense in
         * depth alongside Ktor's redirect handling.
         */
        internal fun HttpClient.installAuthRedirectGuard(): HttpClient = apply {
            sendPipeline.intercept(HttpSendPipeline.State) {
                if (!context.headers.contains(HttpHeaders.Authorization)) return@intercept
                val port = context.url.port.takeIf { it != 0 } ?: context.url.protocol.defaultPort
                val origin = "${context.url.protocol.name}://${context.url.host.lowercase()}:$port"
                val original = context.attributes.getOrNull(AuthOriginKey)
                if (original == null) {
                    context.attributes.put(AuthOriginKey, origin)
                } else if (original != origin) {
                    context.headers.remove(HttpHeaders.Authorization)
                }
            }
        }
    }
}
