package com.jagapathi.immichtv.network

import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichAlbumDto
import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import com.jagapathi.immichtv.model.ImmichAssetDto
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ImmichLoginRequestDto
import com.jagapathi.immichtv.model.ImmichLoginResponseDto
import com.jagapathi.immichtv.model.ImmichMemoryDto
import com.jagapathi.immichtv.model.ImmichMetadataSearchRequestDto
import com.jagapathi.immichtv.model.ImmichPeopleDto
import com.jagapathi.immichtv.model.ImmichPersonResponseDto
import com.jagapathi.immichtv.model.ImmichPersonStatisticsDto
import com.jagapathi.immichtv.model.ImmichPingResponseDto
import com.jagapathi.immichtv.model.ImmichSearchResponseDto
import com.jagapathi.immichtv.model.ImmichServerAboutDto
import com.jagapathi.immichtv.model.ImmichServerVersionDto
import com.jagapathi.immichtv.model.ImmichSmartSearchRequestDto
import com.jagapathi.immichtv.model.ImmichStackDto
import com.jagapathi.immichtv.model.ImmichUserDto
import com.jagapathi.immichtv.model.TimeBucketAssetsDto
import com.jagapathi.immichtv.model.TimeBucketDto
import com.jagapathi.immichtv.model.TimelineQuery
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.encodeURLQueryComponent
import io.ktor.serialization.kotlinx.json.*
import io.ktor.util.AttributeKey
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ImmichApiService(
    private val client: HttpClient = createDefaultClient(),
    private val config: ImmichApiConfig,
    private val deviceModel: String = ""
) {
    val baseUrl: String? get() = config.baseUrl
    val accessToken: String? get() = config.accessToken

    private fun getFullUrl(baseUrl: String, endpoint: String): String =
        "${apiBaseUrl(baseUrl)}/${endpoint.trimStart('/')}"

    private fun requireBaseUrl(override: String?): String {
        return override ?: config.baseUrl ?: throw IllegalStateException("Server URL not configured")
    }

    private fun requireCredentials(
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): ImmichCredentials {
        if (credentials != null) return credentials
        if (serverUrl != null && accessToken != null) return ImmichCredentials(serverUrl, accessToken)
        // Snapshot serverUrl, token, authMethod, and customHeaders together so a profile switch can't mix them.
        val snapshot = config.credentials
        if (serverUrl == null && accessToken == null && snapshot != null) return snapshot
        val url = serverUrl ?: snapshot?.serverUrl ?: throw IllegalStateException("Server URL not configured")
        val token = accessToken ?: snapshot?.accessToken ?: throw IllegalStateException("Access token not configured")
        return if (snapshot != null && url == snapshot.serverUrl && token == snapshot.accessToken) {
            snapshot
        } else {
            ImmichCredentials(url, token)
        }
    }

    private fun HttpRequestBuilder.applyAuth(credentials: ImmichCredentials) {
        when (credentials.authMethod) {
            AuthMethod.SessionToken -> header(HttpHeaders.Authorization, AuthInterceptor.bearer(credentials.accessToken))
            AuthMethod.ApiKey -> header(AuthInterceptor.API_KEY_HEADER, credentials.accessToken)
        }
        applyCustomHeaders(credentials.customHeaders)
    }

    private fun HttpRequestBuilder.applyCustomHeaders(customHeaders: List<CustomHeader>) {
        val valid = sanitizeCustomHeaders(customHeaders)
        if (valid.isEmpty()) return
        val sensitiveNames = mutableSetOf<String>()
        for (entry in valid) {
            header(entry.name, entry.value)
            sensitiveNames.add(entry.name)
        }
        attributes.put(SensitiveHeadersKey, sensitiveNames)
    }

    /** Public liveness check (`GET /api/server/ping`). Returns true when the server responds `"pong"`. */
    suspend fun pingServer(
        serverUrl: String,
        customHeaders: List<CustomHeader> = emptyList()
    ): Boolean = withContext(Dispatchers.IO) {
        val dto: ImmichPingResponseDto = client.get(getFullUrl(serverUrl, "server/ping")) {
            applyCustomHeaders(customHeaders)
        }.body()
        dto.res.equals("pong", ignoreCase = true)
    }

    /** Fetches the Immich server version (`GET /api/server/version`). */
    suspend fun getServerVersion(
        serverUrl: String,
        customHeaders: List<CustomHeader> = emptyList()
    ): ImmichServerVersionDto = withContext(Dispatchers.IO) {
        client.get(getFullUrl(serverUrl, "server/version")) {
            applyCustomHeaders(customHeaders)
        }.body()
    }

    /** Fetches server build/version info (`GET /api/server/about`). */
    suspend fun getServerAbout(credentials: ImmichCredentials? = null): ImmichServerAboutDto {
        val creds = requireCredentials(credentials = credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "server/about")) {
                applyAuth(creds)
            }.body()
        }
    }

    /** Signs in with email and password and returns a server session token. */
    suspend fun login(
        serverUrl: String,
        email: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList()
    ): ImmichLoginResponseDto = withContext(Dispatchers.IO) {
        client.post(getFullUrl(serverUrl, "auth/login")) {
            applyCustomHeaders(customHeaders)
            contentType(ContentType.Application.Json)
            // Shown under Account Settings -> Devices on the Immich server.
            if (deviceModel.isNotBlank()) header("devicemodel", deviceModel)
            header("devicetype", "Android TV")
            setBody(ImmichLoginRequestDto(email, password))
        }.body()
    }

    /** Revokes the current session on the server. */
    suspend fun logout(
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ) {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        withContext(Dispatchers.IO) {
            client.post(getFullUrl(creds.serverUrl, "auth/logout")) {
                applyAuth(creds)
            }
        }
    }

    suspend fun getUserMe(
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): ImmichUserDto {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "users/me")) {
                applyAuth(creds)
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

    /**
     * Downloads a profile image using explicit credentials, refusing to attach auth or custom
     * headers unless [profileImageUrl] shares the same origin as [serverUrl] and skipping responses
     * larger than [maxBytes].
     */
    suspend fun downloadProfileImage(
        profileImageUrl: String,
        serverUrl: String,
        accessToken: String,
        maxBytes: Int = MAX_PROFILE_IMAGE_BYTES
    ): ByteArray? = downloadProfileImage(
        profileImageUrl = profileImageUrl,
        credentials = ImmichCredentials(serverUrl, accessToken),
        maxBytes = maxBytes
    )

    suspend fun downloadProfileImage(
        profileImageUrl: String,
        credentials: ImmichCredentials,
        maxBytes: Int = MAX_PROFILE_IMAGE_BYTES
    ): ByteArray? {
        if (maxBytes <= 0) return null
        val target = runCatching { Url(profileImageUrl) }.getOrNull() ?: return null
        val origin = runCatching { Url(credentials.serverUrl.trim()) }.getOrNull() ?: return null
        if (!target.hasSameOrigin(origin)) return null
        val limit = maxBytes.toLong() + 1L
        return withContext(Dispatchers.IO) {
            client.prepareGet(profileImageUrl) {
                applyAuth(credentials)
            }.execute { response ->
                val declaredLength = response.contentLength()
                if (declaredLength != null && declaredLength > maxBytes) return@execute null
                val bytes = response.bodyAsChannel().readBuffer(limit).readByteArray()
                bytes.takeIf { it.size <= maxBytes }
            }
        }
    }

    suspend fun getAlbums(
        shared: Boolean? = null,
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): List<ImmichAlbumDto> {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "albums")) {
                applyAuth(creds)
                parameter("shared", shared)
            }.body()
        }
    }

    /**
     * Fetches every album the user can see: their own and those shared with them. Immich v3 lists
     * both by default and ignores `shared`. Older servers list only the user's own albums unless
     * asked for shared ones, so both lists are fetched and merged.
     */
    suspend fun getAllAlbums(): List<ImmichAlbumDto> {
        val creds = requireCredentials()
        return coroutineScope {
            val owned = async { getAlbums(credentials = creds) }
            val shared = async { getAlbums(shared = true, credentials = creds) }
            (owned.await() + shared.await()).distinctBy { it.id }
        }
    }

    suspend fun getAlbum(id: String): ImmichAlbumDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "albums/$id")) {
                applyAuth(creds)
                // Servers before Immich v3 send every asset in the album unless told not to.
                parameter("withoutAssets", true)
            }.body()
        }
    }

    suspend fun getPeople(
        page: Int = 1,
        size: Int = PEOPLE_PAGE_SIZE,
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): ImmichPeopleDto {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "people")) {
                applyAuth(creds)
                parameter("page", page)
                parameter("size", size)
            }.body()
        }
    }

    /** Fetches every page of visible people. */
    suspend fun getAllPeople(): List<ImmichPersonResponseDto> {
        val creds = requireCredentials()
        val people = mutableListOf<ImmichPersonResponseDto>()
        val seenIds = mutableSetOf<String>()
        var page = 1
        while (page <= MAX_PEOPLE_PAGES) {
            val response = getPeople(page, credentials = creds)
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
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "people/$id")) {
                applyAuth(creds)
            }.body()
        }
    }

    /** Counts the photos and videos of a person, leaving out archived ones as the timeline does. */
    suspend fun getPersonStatistics(id: String): ImmichPersonStatisticsDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "people/$id/statistics")) {
                applyAuth(creds)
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
    suspend fun getTimeBuckets(
        query: TimelineQuery,
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): List<TimeBucketDto> {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "timeline/buckets")) {
                applyAuth(creds)
                timelineFilters(query)
            }.body()
        }
    }

    /** Fetches the assets of one month, newest first. [timeBucket] comes from [getTimeBuckets]. */
    suspend fun getTimeBucket(
        timeBucket: String,
        query: TimelineQuery,
        serverUrl: String? = null,
        accessToken: String? = null,
        credentials: ImmichCredentials? = null
    ): TimeBucketAssetsDto {
        val creds = requireCredentials(serverUrl, accessToken, credentials)
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "timeline/bucket")) {
                applyAuth(creds)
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

    /** Fetches full EXIF, stack, and tagged-people metadata for a single asset. */
    suspend fun getAssetInfo(id: String): ImmichAssetDetailDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "assets/$id")) {
                applyAuth(creds)
            }.body()
        }
    }

    /** Fetches all assets belonging to a stack (`GET /api/stacks/{id}`). */
    suspend fun getStack(id: String): ImmichStackDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "stacks/$id")) {
                applyAuth(creds)
            }.body()
        }
    }

    /**
     * Fetches memories visible on [forDate] (`YYYY-MM-DD`, matching Immich v3.0.3+'s `date`
     * `for` parameter and Immich v2.x). If the server rejects the date-only format with HTTP 400
     * (Immich v3.0.0–v3.0.2 temporarily validated `for` as a full ISO-8601 `date-time`), retries
     * once with a noon-UTC ISO-8601 timestamp for the same calendar date.
     */
    suspend fun getMemories(forDate: LocalDate? = null): List<ImmichMemoryDto> {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            try {
                fetchMemories(creds, forDate?.toString())
            } catch (e: ClientRequestException) {
                if (forDate != null && e.response.status == HttpStatusCode.BadRequest) {
                    fetchMemories(creds, forDate.atTime(12, 0).toInstant(ZoneOffset.UTC).toString())
                } else {
                    throw e
                }
            }
        }
    }

    private suspend fun fetchMemories(creds: ImmichCredentials, forParam: String?): List<ImmichMemoryDto> =
        client.get(getFullUrl(creds.serverUrl, "memories")) {
            applyAuth(creds)
            parameter("for", forParam)
        }.body()

    /** Returns one representative asset per city present in the user's library. */
    suspend fun getAssetsByCity(): List<ImmichAssetDto> {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.get(getFullUrl(creds.serverUrl, "search/cities")) {
                applyAuth(creds)
            }.body()
        }
    }

    /** Runs a CLIP/ML smart search query against timeline-visible assets. */
    suspend fun searchSmart(
        query: String,
        page: Int = 1,
        size: Int = SEARCH_PAGE_SIZE
    ): ImmichSearchResponseDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.post(getFullUrl(creds.serverUrl, "search/smart")) {
                applyAuth(creds)
                contentType(ContentType.Application.Json)
                setBody(
                    ImmichSmartSearchRequestDto(
                        query = query,
                        page = page,
                        size = size,
                        visibility = "timeline",
                        withExif = true
                    )
                )
            }.body()
        }
    }

    /** Searches timeline-visible assets by metadata filters (e.g. city), supporting cursor or page pagination. */
    suspend fun searchMetadata(
        city: String? = null,
        state: String? = null,
        country: String? = null,
        page: Int? = 1,
        cursor: String? = null,
        size: Int = SEARCH_PAGE_SIZE,
        order: String = "desc"
    ): ImmichSearchResponseDto {
        val creds = requireCredentials()
        return withContext(Dispatchers.IO) {
            client.post(getFullUrl(creds.serverUrl, "search/metadata")) {
                applyAuth(creds)
                contentType(ContentType.Application.Json)
                setBody(
                    ImmichMetadataSearchRequestDto(
                        visibility = "timeline",
                        withExif = true,
                        size = size,
                        order = order,
                        city = city,
                        state = state,
                        country = country,
                        page = if (cursor != null) null else page,
                        cursor = cursor
                    )
                )
            }.body()
        }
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
        Preview("preview"),

        /** Full-resolution generated image for 4K TV displays. */
        Fullsize("fullsize")
    }

    companion object {
        const val PEOPLE_PAGE_SIZE = 500
        const val SEARCH_PAGE_SIZE = 100
        const val MAX_PROFILE_IMAGE_BYTES = 5 * 1024 * 1024
        private const val MAX_PEOPLE_PAGES = 100
        private val AuthOriginKey = AttributeKey<String>("ImmichAuthOrigin")
        private val SensitiveHeadersKey = AttributeKey<Set<String>>("ImmichSensitiveHeaders")

        /** Normalizes a configured server URL once to its `/api` base without a trailing slash. */
        internal fun apiBaseUrl(serverUrl: String): String {
            val normalizedBase = serverUrl.trim().trimEnd('/')
            return if (normalizedBase.endsWith("/api")) normalizedBase else "$normalizedBase/api"
        }

        private fun Url.hasSameOrigin(other: Url): Boolean =
            protocol.name.equals(other.protocol.name, ignoreCase = true) &&
                host.equals(other.host, ignoreCase = true) &&
                effectivePort() == other.effectivePort()

        private fun Url.effectivePort(): Int = specifiedPort.takeIf { it != 0 } ?: protocol.defaultPort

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
         * Strips `Authorization`, `x-api-key`, and any attached custom headers if a redirect sends
         * a request to a different origin, as defense in depth alongside Ktor's redirect handling.
         */
        internal fun HttpClient.installAuthRedirectGuard(): HttpClient = apply {
            sendPipeline.intercept(HttpSendPipeline.State) {
                val customNames = context.attributes.getOrNull(SensitiveHeadersKey).orEmpty()
                val hasSensitive = context.headers.contains(HttpHeaders.Authorization) ||
                    context.headers.contains(AuthInterceptor.API_KEY_HEADER) ||
                    customNames.any { context.headers.contains(it) }
                if (!hasSensitive) return@intercept
                val port = context.url.port.takeIf { it != 0 } ?: context.url.protocol.defaultPort
                val origin = "${context.url.protocol.name}://${context.url.host.lowercase()}:$port"
                val original = context.attributes.getOrNull(AuthOriginKey)
                if (original == null) {
                    context.attributes.put(AuthOriginKey, origin)
                } else if (original != origin) {
                    context.headers.remove(HttpHeaders.Authorization)
                    context.headers.remove(AuthInterceptor.API_KEY_HEADER)
                    for (name in customNames) {
                        context.headers.remove(name)
                    }
                }
            }
        }
    }
}
