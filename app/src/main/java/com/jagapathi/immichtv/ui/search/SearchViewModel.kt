package com.jagapathi.immichtv.ui.search

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.network.isSessionExpired
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.timeline.TimelineAsset
import com.jagapathi.immichtv.ui.timeline.toTimelineAsset
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
import com.jagapathi.immichtv.util.MonotonicClock
import dagger.hilt.android.lifecycle.HiltViewModel
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface PlacesUiState {
    data object Loading : PlacesUiState
    data class Error(val message: UiText, val isSessionExpired: Boolean = false) : PlacesUiState
    data class Ready(val places: List<PlaceUi>, val apiBaseUrl: String = "") : PlacesUiState
}

@Immutable
sealed interface SearchResultsUiState {
    data object Idle : SearchResultsUiState
    data class Loading(val query: String, val searchId: Int = 0) : SearchResultsUiState
    data class Error(
        val query: String,
        val message: UiText,
        val isSessionExpired: Boolean = false,
        val searchId: Int = 0
    ) : SearchResultsUiState
    data class Ready(
        val query: String,
        val assets: List<TimelineAsset>,
        val apiBaseUrl: String,
        val nextPage: Int? = null,
        val isLoadingMore: Boolean = false,
        val loadMoreError: UiText? = null,
        val loadMoreSessionExpired: Boolean = false,
        val searchId: Int = 0
    ) : SearchResultsUiState {
        val hasMore: Boolean get() = nextPage != null
    }
}

/**
 * Backs the Search & Places tab: loads Places (`GET /api/search/cities`) when idle and runs
 * paginated Smart Search (`POST /api/search/smart`) when the user submits a text or voice query.
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val apiService: ImmichApiService,
    private val repository: PreferenceRepository,
    private val videoPlayerFactory: VideoPlayerFactory,
    private val clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
) : ViewModel() {

    val viewerPreferences = repository.viewerPreferences
    val slideshowPreferences = repository.slideshowPreferences

    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()

    private val _submittedQuery = MutableStateFlow<String?>(null)
    val submittedQuery = _submittedQuery.asStateFlow()

    private val _placesState = MutableStateFlow<PlacesUiState>(PlacesUiState.Loading)
    val placesState = _placesState.asStateFlow()

    private val _searchState = MutableStateFlow<SearchResultsUiState>(SearchResultsUiState.Idle)
    val searchState = _searchState.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing = _isRefreshing.asStateFlow()

    private val placesRetryRequests = MutableStateFlow(0)
    private val stateLock = Any()
    private var profileGeneration = 0
    private var placesGeneration = 0
    private var searchGeneration = 0
    private var activeProfileId: String? = null
    private var lastPlacesCompletedAtMillis: Long? = null
    private var isPlacesRefreshing = false
    private var placesRefreshJob: Job? = null
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null

    internal val activeRefreshJob: Job?
        get() = synchronized(stateLock) { placesRefreshJob }

    internal val activeSearchJob: Job?
        get() = synchronized(stateLock) { searchJob ?: loadMoreJob }

    init {
        viewModelScope.launch {
            combine(
                repository.activeProfile.map { it?.id }.distinctUntilChanged(),
                placesRetryRequests
            ) { id, _ -> id }
                .collectLatest { profileId ->
                    val generation = synchronized(stateLock) {
                        val profileChanged = activeProfileId != profileId
                        placesRefreshJob?.cancel()
                        placesRefreshJob = null
                        isPlacesRefreshing = false
                        _isRefreshing.value = false
                        activeProfileId = profileId
                        lastPlacesCompletedAtMillis = null
                        _placesState.value = PlacesUiState.Loading
                        if (profileChanged) {
                            ++profileGeneration
                            searchJob?.cancel()
                            searchJob = null
                            loadMoreJob?.cancel()
                            loadMoreJob = null
                            ++searchGeneration
                            _query.value = ""
                            _submittedQuery.value = null
                            _searchState.value = SearchResultsUiState.Idle
                        }
                        ++placesGeneration
                    }
                    if (profileId != null) {
                        val next = loadPlaces()
                        synchronized(stateLock) {
                            if (placesGeneration != generation) return@collectLatest
                            lastPlacesCompletedAtMillis = clock.elapsedRealtimeMillis()
                            _placesState.value = next
                        }
                    }
                }
        }
    }

    fun onQueryChange(value: String) {
        _query.value = value
    }

    /** Submits [rawQuery] (defaulting to the current text box value) to Immich Smart Search. */
    fun submitSearch(rawQuery: String = _query.value) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            clearSearch()
            return
        }
        val job = synchronized(stateLock) {
            if (activeProfileId == null) return
            _query.value = trimmed
            searchJob?.cancel()
            loadMoreJob?.cancel()
            loadMoreJob = null
            val expectedProfileGen = profileGeneration
            val expectedSearchGen = ++searchGeneration
            _submittedQuery.value = trimmed
            _searchState.value = SearchResultsUiState.Loading(trimmed, searchId = expectedSearchGen)
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
                    val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
                    val response = apiService.searchSmart(query = trimmed, page = 1)
                    val items = withContext(Dispatchers.Default) {
                        val seen = HashSet<String>(response.assets.items.size)
                        response.assets.items.mapNotNull { dto ->
                            if (!seen.add(dto.id)) return@mapNotNull null
                            dto.toTimelineAsset()
                        }
                    }
                    val nextPage = parseNextPage(response.assets.nextPage, currentPage = 1, addedCount = items.size)
                    synchronized(stateLock) {
                        if (profileGeneration != expectedProfileGen || searchGeneration != expectedSearchGen || searchJob !== self) {
                            return@launch
                        }
                        _searchState.value = SearchResultsUiState.Ready(
                            query = trimmed,
                            assets = items,
                            apiBaseUrl = apiBaseUrl,
                            nextPage = nextPage,
                            searchId = expectedSearchGen
                        )
                        searchJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Smart search failed", e)
                    val message = smartSearchErrorMessage(e)
                    val sessionExpired = e.isSessionExpired()
                    synchronized(stateLock) {
                        if (profileGeneration != expectedProfileGen || searchGeneration != expectedSearchGen || searchJob !== self) {
                            return@launch
                        }
                        _searchState.value = SearchResultsUiState.Error(
                            query = trimmed,
                            message = message,
                            isSessionExpired = sessionExpired,
                            searchId = expectedSearchGen
                        )
                        searchJob = null
                    }
                } finally {
                    synchronized(stateLock) {
                        if (searchJob === self) searchJob = null
                    }
                }
            }.also { searchJob = it }
        }
        job.start()
    }

    /** Loads the next page of results for the active Smart Search query, if any. */
    fun loadMoreResults() {
        val job = synchronized(stateLock) {
            if (activeProfileId == null || loadMoreJob?.isActive == true) return
            val current = _searchState.value as? SearchResultsUiState.Ready ?: return
            val targetPage = current.nextPage ?: return
            if (targetPage > MAX_SEARCH_PAGES) return
            val expectedProfileGen = profileGeneration
            val expectedSearchGen = searchGeneration
            _searchState.value = current.copy(isLoadingMore = true, loadMoreError = null, loadMoreSessionExpired = false)
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val response = apiService.searchSmart(query = current.query, page = targetPage)
                    val nextItems = withContext(Dispatchers.Default) {
                        response.assets.items.mapNotNull { it.toTimelineAsset() }
                    }
                    synchronized(stateLock) {
                        if (profileGeneration != expectedProfileGen || searchGeneration != expectedSearchGen || loadMoreJob !== self) {
                            return@launch
                        }
                        val latest = _searchState.value as? SearchResultsUiState.Ready ?: return@launch
                        val existingIds = latest.assets.mapTo(HashSet(latest.assets.size)) { it.id }
                        val uniqueNew = nextItems.filter { existingIds.add(it.id) }
                        val nextPage = parseNextPage(
                            rawNextPage = response.assets.nextPage,
                            currentPage = targetPage,
                            addedCount = uniqueNew.size
                        )
                        _searchState.value = latest.copy(
                            assets = if (uniqueNew.isEmpty()) latest.assets else latest.assets + uniqueNew,
                            nextPage = nextPage,
                            isLoadingMore = false,
                            loadMoreError = null,
                            loadMoreSessionExpired = false
                        )
                        loadMoreJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load more search results", e)
                    val message = UiText(R.string.error_load_more_photos, e.toUserMessage())
                    val sessionExpired = e.isSessionExpired()
                    synchronized(stateLock) {
                        if (profileGeneration != expectedProfileGen || searchGeneration != expectedSearchGen || loadMoreJob !== self) {
                            return@launch
                        }
                        val latest = _searchState.value as? SearchResultsUiState.Ready ?: return@launch
                        _searchState.value = latest.copy(
                            isLoadingMore = false,
                            loadMoreError = message,
                            loadMoreSessionExpired = sessionExpired
                        )
                        loadMoreJob = null
                    }
                } finally {
                    synchronized(stateLock) {
                        if (loadMoreJob === self) loadMoreJob = null
                    }
                }
            }.also { loadMoreJob = it }
        }
        job.start()
    }

    /** Clears active search query/results and returns the tab to Places. */
    fun clearSearch() {
        synchronized(stateLock) {
            searchJob?.cancel()
            searchJob = null
            loadMoreJob?.cancel()
            loadMoreJob = null
            ++searchGeneration
            _query.value = ""
            _submittedQuery.value = null
            _searchState.value = SearchResultsUiState.Idle
        }
    }

    fun retryPlaces() {
        placesRetryRequests.value++
    }

    /** Manually refreshes either the active search results or the Places grid. */
    fun refresh() {
        val activeQuery = _submittedQuery.value
        if (activeQuery != null) {
            submitSearch(activeQuery)
            return
        }
        val hasProfile = synchronized(stateLock) { activeProfileId != null }
        if (!hasProfile) return
        when (_placesState.value) {
            PlacesUiState.Loading -> return
            is PlacesUiState.Error -> retryPlaces()
            is PlacesUiState.Ready -> startPlacesBackgroundRefresh(showIndicator = true, surfaceTransientErrors = true)
        }
    }

    /** Silently refreshes Places when returning after [MonotonicClock.STALE_REFRESH_MILLIS]. */
    fun refreshPlacesIfStale() {
        val shouldCheck = synchronized(stateLock) {
            if (activeProfileId == null || placesRefreshJob?.isActive == true) return@synchronized false
            val completedAt = lastPlacesCompletedAtMillis ?: return@synchronized false
            clock.elapsedRealtimeMillis() - completedAt >= MonotonicClock.STALE_REFRESH_MILLIS
        }
        if (!shouldCheck) return
        when (val current = _placesState.value) {
            PlacesUiState.Loading -> return
            is PlacesUiState.Error -> if (!current.isSessionExpired) retryPlaces()
            is PlacesUiState.Ready -> startPlacesBackgroundRefresh(showIndicator = false, surfaceTransientErrors = false)
        }
    }

    private fun startPlacesBackgroundRefresh(showIndicator: Boolean, surfaceTransientErrors: Boolean) {
        val job = synchronized(stateLock) {
            if (showIndicator) {
                if (isPlacesRefreshing) return
                placesRefreshJob?.cancel()
                isPlacesRefreshing = true
                _isRefreshing.value = true
            } else if (placesRefreshJob?.isActive == true) {
                return
            }
            val expectedGeneration = placesGeneration
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val (places, apiBaseUrl) = fetchPlaces()
                    synchronized(stateLock) {
                        if (placesGeneration != expectedGeneration || placesRefreshJob !== self) return@launch
                        lastPlacesCompletedAtMillis = clock.elapsedRealtimeMillis()
                        if (showIndicator) {
                            isPlacesRefreshing = false
                            _isRefreshing.value = false
                        }
                        _placesState.value = PlacesUiState.Ready(places, apiBaseUrl)
                        placesRefreshJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val sessionExpired = e.isSessionExpired()
                    val shouldPublishError = surfaceTransientErrors || sessionExpired
                    val error = if (shouldPublishError) {
                        PlacesUiState.Error(UiText(R.string.error_load_places, e.toUserMessage()), sessionExpired)
                    } else {
                        null
                    }
                    val reported = synchronized(stateLock) {
                        if (placesGeneration != expectedGeneration || placesRefreshJob !== self) return@launch
                        if (showIndicator) {
                            isPlacesRefreshing = false
                            _isRefreshing.value = false
                        }
                        if (error != null) {
                            lastPlacesCompletedAtMillis = clock.elapsedRealtimeMillis()
                            _placesState.value = error
                        }
                        placesRefreshJob = null
                        true
                    }
                    if (reported) Log.w(TAG, "Failed to refresh places", e)
                } finally {
                    synchronized(stateLock) {
                        if (placesRefreshJob === self) {
                            placesRefreshJob = null
                            if (showIndicator) {
                                isPlacesRefreshing = false
                                _isRefreshing.value = false
                            }
                        }
                    }
                }
            }.also { placesRefreshJob = it }
        }
        job.start()
    }

    private suspend fun fetchPlaces(): Pair<List<PlaceUi>, String> {
        val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
        val raw = apiService.getAssetsByCity()
        return withContext(Dispatchers.Default) {
            val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
            val places = raw.toPlaces { "$apiBaseUrl/assets/$it/thumbnail?size=${ThumbnailSize.Thumbnail.value}" }
            places to apiBaseUrl
        }
    }

    private suspend fun loadPlaces(): PlacesUiState = try {
        val (places, apiBaseUrl) = fetchPlaces()
        PlacesUiState.Ready(places, apiBaseUrl)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load places", e)
        PlacesUiState.Error(UiText(R.string.error_load_places, e.toUserMessage()), e.isSessionExpired())
    }

    private suspend fun smartSearchErrorMessage(error: Exception): UiText {
        if (error is ClientRequestException) {
            val status = error.response.status
            if (status == HttpStatusCode.NotFound || status == HttpStatusCode.NotImplemented) {
                return UiText(R.string.search_smart_unavailable)
            }
            if (status == HttpStatusCode.BadRequest) {
                val body = try {
                    error.response.bodyAsText().lowercase()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if ("smart" in body || "machine learning" in body || "disabled" in body) {
                    return UiText(R.string.search_smart_unavailable)
                }
            }
        }
        return UiText(R.string.search_error, error.toUserMessage())
    }

    private fun parseNextPage(rawNextPage: String?, currentPage: Int, addedCount: Int): Int? {
        if (addedCount <= 0) return null
        val parsed = rawNextPage?.toIntOrNull() ?: return null
        if (parsed <= currentPage || parsed > MAX_SEARCH_PAGES) return null
        return parsed
    }

    fun updateSlideshowPreferences(transform: (com.jagapathi.immichtv.data.SlideshowPreferences) -> com.jagapathi.immichtv.data.SlideshowPreferences) {
        viewModelScope.launch {
            try {
                repository.updateSlideshowPreferences(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save slideshow preferences", e)
            }
        }
    }

    suspend fun loadAssetInfo(assetId: String): com.jagapathi.immichtv.model.ImmichAssetDetailDto =
        apiService.getAssetInfo(assetId)

    suspend fun loadStack(stackId: String): List<TimelineAsset> =
        apiService.getStack(stackId).assets.mapNotNull { it.toTimelineAsset() }

    fun thumbnailUrl(assetId: String): String? =
        searchApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Thumbnail.value}" }

    fun previewUrl(assetId: String): String? =
        searchApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Preview.value}" }

    fun fullsizeUrl(assetId: String): String? =
        searchApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Fullsize.value}" }

    fun videoUrl(assetId: String): String? =
        searchApiBaseUrl()?.let { "$it/assets/$assetId/video/playback" }

    fun createVideoPlayer(): Player = videoPlayerFactory.create()

    private fun searchApiBaseUrl(): String? =
        (_searchState.value as? SearchResultsUiState.Ready)?.apiBaseUrl?.takeIf { it.isNotEmpty() }
            ?: (_placesState.value as? PlacesUiState.Ready)?.apiBaseUrl?.takeIf { it.isNotEmpty() }

    private companion object {
        const val TAG = "SearchViewModel"
        const val MAX_SEARCH_PAGES = 20
    }
}
