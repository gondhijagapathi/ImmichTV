package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.ImmichAlbumDto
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
    private val config: ImmichApiConfig
) {
    val baseUrl: String? get() = config.baseUrl
    val apiKey: String? get() = config.apiKey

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

    private fun requireApiKey(override: String?): String {
        return override ?: config.apiKey ?: throw IllegalStateException("API Key not configured")
    }

    suspend fun getUserMe(serverUrl: String? = null, apiKey: String? = null): ImmichUserDto {
        val url = requireBaseUrl(serverUrl)
        val key = requireApiKey(apiKey)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "users/me")) {
                header("x-api-key", key)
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
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "albums")) {
                header("x-api-key", key)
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
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "albums/$id")) {
                header("x-api-key", key)
                // Servers before Immich v3 send every asset in the album unless told not to.
                parameter("withoutAssets", true)
            }.body()
        }
    }

    suspend fun getPeople(page: Int = 1, size: Int = PEOPLE_PAGE_SIZE): ImmichPeopleDto {
        val url = requireBaseUrl(null)
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people")) {
                header("x-api-key", key)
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
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people/$id")) {
                header("x-api-key", key)
            }.body()
        }
    }

    /** Counts the photos and videos of a person, leaving out archived ones as the timeline does. */
    suspend fun getPersonStatistics(id: String): ImmichPersonStatisticsDto {
        val url = requireBaseUrl(null)
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "people/$id/statistics")) {
                header("x-api-key", key)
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
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "timeline/buckets")) {
                header("x-api-key", key)
                timelineFilters(query)
            }.body()
        }
    }

    /** Fetches the assets of one month, newest first. [timeBucket] comes from [getTimeBuckets]. */
    suspend fun getTimeBucket(timeBucket: String, query: TimelineQuery): TimeBucketAssetsDto {
        val url = requireBaseUrl(null)
        val key = requireApiKey(null)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(url, "timeline/bucket")) {
                header("x-api-key", key)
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
        private val ApiKeyOriginKey = AttributeKey<String>("ImmichApiKeyOrigin")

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
        }.installApiKeyRedirectGuard()

        /**
         * Strips `x-api-key` if a redirect sends a request to a different origin, since Ktor only
         * strips `Authorization` automatically.
         */
        internal fun HttpClient.installApiKeyRedirectGuard(): HttpClient = apply {
            sendPipeline.intercept(HttpSendPipeline.State) {
                if (!context.headers.contains(ApiKeyInterceptor.API_KEY_HEADER)) return@intercept
                val port = context.url.port.takeIf { it != 0 } ?: context.url.protocol.defaultPort
                val origin = "${context.url.protocol.name}://${context.url.host.lowercase()}:$port"
                val original = context.attributes.getOrNull(ApiKeyOriginKey)
                if (original == null) {
                    context.attributes.put(ApiKeyOriginKey, origin)
                } else if (original != origin) {
                    context.headers.remove(ApiKeyInterceptor.API_KEY_HEADER)
                }
            }
        }
    }
}
