package com.jagapathi.immichtv.ui.search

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
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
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

@Immutable
sealed interface PlaceUiState {
    data object Loading : PlaceUiState
    data class Error(val message: UiText, val isSessionExpired: Boolean = false) : PlaceUiState
    data class Ready(
        val assets: List<TimelineAsset>,
        val apiBaseUrl: String,
        val totalCount: Int,
        val nextCursor: String? = null,
        val nextPage: Int? = null,
        val reachedPageLimit: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loadMoreError: UiText? = null,
        val loadMoreSessionExpired: Boolean = false
    ) : PlaceUiState {
        val hasMore: Boolean get() = nextCursor != null || nextPage != null
    }
}

/**
 * Loads paginated photos and videos taken in [city] via `POST /api/search/metadata`, supporting
 * both Immich v4 cursor pagination and v2/v3 numeric page pagination.
 */
@HiltViewModel(assistedFactory = PlaceViewModel.Factory::class)
class PlaceViewModel @AssistedInject constructor(
    @Assisted val city: String,
    private val apiService: ImmichApiService,
    private val repository: PreferenceRepository,
    private val videoPlayerFactory: VideoPlayerFactory
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(city: String): PlaceViewModel
    }

    val viewerPreferences = repository.viewerPreferences
    val slideshowPreferences = repository.slideshowPreferences

    private val _state = MutableStateFlow<PlaceUiState>(PlaceUiState.Loading)
    val state = _state.asStateFlow()

    private val retryRequests = MutableStateFlow(0)
    private val loadLock = Any()
    private var loadGeneration = 0
    private var pagesLoaded = 0
    private var seenCursors = HashSet<String>()
    private var loadMoreJob: Job? = null

    internal val activeLoadMoreJob: Job?
        get() = synchronized(loadLock) { loadMoreJob }

    init {
        viewModelScope.launch {
            combine(repository.activeProfile.map { it?.id }.distinctUntilChanged(), retryRequests) { id, _ -> id }
                .collectLatest { profileId ->
                    val generation = synchronized(loadLock) {
                        loadMoreJob?.cancel()
                        loadMoreJob = null
                        pagesLoaded = 0
                        seenCursors = HashSet()
                        _state.value = PlaceUiState.Loading
                        ++loadGeneration
                    }
                    if (profileId != null) {
                        val next = loadFirstPage()
                        synchronized(loadLock) {
                            if (loadGeneration != generation) return@collectLatest
                            if (next is PlaceUiState.Ready) pagesLoaded = 1
                            _state.value = next
                        }
                    }
                }
        }
    }

    private suspend fun loadFirstPage(): PlaceUiState = try {
        val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
        val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
        val response = apiService.searchMetadata(city = city, page = 1)
        val items = withContext(Dispatchers.Default) {
            val seen = HashSet<String>(response.assets.items.size)
            response.assets.items.mapNotNull { dto ->
                if (!seen.add(dto.id)) return@mapNotNull null
                dto.toTimelineAsset()
            }
        }
        val nextCursor = response.assets.nextCursor?.takeIf { it.isNotBlank() && items.isNotEmpty() }
        val nextPage = if (nextCursor == null && items.isNotEmpty()) {
            response.assets.nextPage?.toIntOrNull()?.takeIf { it > 1 && it <= MAX_PLACE_PAGES }
        } else {
            null
        }
        PlaceUiState.Ready(
            assets = items,
            apiBaseUrl = apiBaseUrl,
            totalCount = maxOf(response.assets.total, items.size),
            nextCursor = nextCursor,
            nextPage = nextPage
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load place photos", e)
        PlaceUiState.Error(UiText(R.string.error_load_place, city, e.toUserMessage()), e.isSessionExpired())
    }

    fun retry() {
        retryRequests.value++
    }

    fun loadMore() {
        val job = synchronized(loadLock) {
            if (loadMoreJob?.isActive == true) return
            val current = _state.value as? PlaceUiState.Ready ?: return
            if (pagesLoaded >= MAX_PLACE_PAGES) return
            val cursor = current.nextCursor
            val page = current.nextPage
            if (cursor == null && page == null) return
            if (cursor != null && cursor in seenCursors) return
            val expectedGeneration = loadGeneration
            _state.value = current.copy(isLoadingMore = true, loadMoreError = null, loadMoreSessionExpired = false)
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val response = apiService.searchMetadata(
                        city = city,
                        page = if (cursor != null) null else page,
                        cursor = cursor
                    )
                    val nextItems = withContext(Dispatchers.Default) {
                        response.assets.items.mapNotNull { it.toTimelineAsset() }
                    }
                    synchronized(loadLock) {
                        if (loadGeneration != expectedGeneration || loadMoreJob !== self) return@launch
                        val latest = _state.value as? PlaceUiState.Ready ?: return@launch
                        if (cursor != null) seenCursors.add(cursor)
                        pagesLoaded++
                        val existingIds = latest.assets.mapTo(HashSet(latest.assets.size)) { it.id }
                        val uniqueNew = nextItems.filter { existingIds.add(it.id) }
                        val merged = if (uniqueNew.isEmpty()) latest.assets else latest.assets + uniqueNew
                        val rawNextCursor = response.assets.nextCursor?.takeIf { it.isNotBlank() && it !in seenCursors }
                        val rawNextPage = if (rawNextCursor == null && page != null) {
                            response.assets.nextPage?.toIntOrNull()?.takeIf { it > page }
                        } else {
                            null
                        }
                        val canContinue = uniqueNew.isNotEmpty() && pagesLoaded < MAX_PLACE_PAGES
                        val nextCursor = if (canContinue) rawNextCursor else null
                        val nextPage = if (canContinue) rawNextPage?.takeIf { it <= MAX_PLACE_PAGES } else null
                        val reachedLimit = uniqueNew.isNotEmpty() &&
                            pagesLoaded >= MAX_PLACE_PAGES &&
                            (rawNextCursor != null || rawNextPage != null)
                        _state.value = latest.copy(
                            assets = merged,
                            totalCount = maxOf(latest.totalCount, response.assets.total, merged.size),
                            nextCursor = nextCursor,
                            nextPage = nextPage,
                            reachedPageLimit = reachedLimit,
                            isLoadingMore = false,
                            loadMoreError = null,
                            loadMoreSessionExpired = false
                        )
                        loadMoreJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load more place photos", e)
                    val message = UiText(R.string.error_load_more_photos, e.toUserMessage())
                    val sessionExpired = e.isSessionExpired()
                    synchronized(loadLock) {
                        if (loadGeneration != expectedGeneration || loadMoreJob !== self) return@launch
                        val latest = _state.value as? PlaceUiState.Ready ?: return@launch
                        _state.value = latest.copy(
                            isLoadingMore = false,
                            loadMoreError = message,
                            loadMoreSessionExpired = sessionExpired
                        )
                        loadMoreJob = null
                    }
                } finally {
                    synchronized(loadLock) {
                        if (loadMoreJob === self) loadMoreJob = null
                    }
                }
            }.also { loadMoreJob = it }
        }
        job.start()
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
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Thumbnail.value}" }

    fun previewUrl(assetId: String): String? =
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Preview.value}" }

    fun fullsizeUrl(assetId: String): String? =
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Fullsize.value}" }

    fun videoUrl(assetId: String): String? =
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/video/playback" }

    fun createVideoPlayer(): Player = videoPlayerFactory.create()

    private fun loadedApiBaseUrl(): String? = (_state.value as? PlaceUiState.Ready)?.apiBaseUrl?.takeIf { it.isNotEmpty() }

    private companion object {
        const val TAG = "PlaceViewModel"
        const val MAX_PLACE_PAGES = 50
    }
}
