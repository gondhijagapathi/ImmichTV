package com.jagapathi.immichtv.ui.albums

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.network.isSessionExpired
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.util.MonotonicClock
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
import javax.inject.Inject

sealed interface AlbumsUiState {
    data object Loading : AlbumsUiState
    data class Error(val message: UiText, val isSessionExpired: Boolean = false) : AlbumsUiState
    data class Ready(val groups: List<AlbumGroup>) : AlbumsUiState
}

/** Loads the albums for the Albums tab: the user's own and those shared with them. */
@HiltViewModel
class AlbumsViewModel @Inject constructor(
    private val apiService: ImmichApiService,
    repository: PreferenceRepository,
    private val clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
) : ViewModel() {

    private val _state = MutableStateFlow<AlbumsUiState>(AlbumsUiState.Loading)
    val state = _state.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing = _isRefreshing.asStateFlow()

    internal val activeRefreshJob: Job?
        get() = synchronized(refreshLock) { refreshJob }

    private val refreshRequests = MutableStateFlow(0)
    private val refreshLock = Any()
    private var loadGeneration = 0
    private var activeUserId: String? = null
    private var lastLoadCompletedAtMillis: Long? = null
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            // collectLatest cancels an in-flight load when the profile changes or a retry starts.
            combine(
                repository.activeProfile.map { it?.let { p -> p.id to p.immichUserId } }.distinctUntilChanged(),
                refreshRequests
            ) { ids, _ -> ids }
                .collectLatest { ids ->
                    val generation = synchronized(refreshLock) {
                        refreshJob?.cancel()
                        refreshJob = null
                        _isRefreshing.value = false
                        activeUserId = ids?.second
                        lastLoadCompletedAtMillis = null
                        _state.value = AlbumsUiState.Loading
                        ++loadGeneration
                    }
                    // Without a profile we're mid-logout and about to leave.
                    if (ids != null) {
                        val next = loadAlbums(ids.second)
                        synchronized(refreshLock) {
                            if (loadGeneration != generation) return@collectLatest
                            lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                            _state.value = next
                        }
                    }
                }
        }
    }

    private suspend fun fetchAlbumGroups(userId: String): List<AlbumGroup> {
        val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
        val raw = apiService.getAllAlbums()
        return withContext(Dispatchers.Default) {
            val apiBase = ImmichApiService.apiBaseUrl(serverUrl)
            val albums = raw.map { album ->
                album.toAlbumUi(userId) { "$apiBase/assets/$it/thumbnail?size=${ThumbnailSize.Thumbnail.value}" }
            }
            groupByYear(albums)
        }
    }

    private suspend fun loadAlbums(userId: String): AlbumsUiState = try {
        AlbumsUiState.Ready(fetchAlbumGroups(userId))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load albums", e)
        AlbumsUiState.Error(UiText(R.string.error_load_albums, e.toUserMessage()), e.isSessionExpired())
    }

    fun retry() {
        refreshRequests.value++
    }

    /** Manually refreshes albums while keeping current albums on screen until the response arrives. */
    fun refresh() {
        val userId = synchronized(refreshLock) { activeUserId } ?: return
        when (_state.value) {
            AlbumsUiState.Loading -> return
            is AlbumsUiState.Error -> retry()
            is AlbumsUiState.Ready -> startBackgroundRefresh(userId, showIndicator = true, surfaceTransientErrors = true)
        }
    }

    /** Silently refreshes albums when returning after [MonotonicClock.STALE_REFRESH_MILLIS]. */
    fun refreshIfStale() {
        val userId = synchronized(refreshLock) {
            val id = activeUserId ?: return@synchronized null
            if (refreshJob?.isActive == true) return@synchronized null
            val completedAt = lastLoadCompletedAtMillis ?: return@synchronized null
            if (clock.elapsedRealtimeMillis() - completedAt < MonotonicClock.STALE_REFRESH_MILLIS) {
                return@synchronized null
            }
            id
        } ?: return
        when (val current = _state.value) {
            AlbumsUiState.Loading -> return
            is AlbumsUiState.Error -> if (!current.isSessionExpired) retry()
            is AlbumsUiState.Ready -> startBackgroundRefresh(userId, showIndicator = false, surfaceTransientErrors = false)
        }
    }

    private fun startBackgroundRefresh(
        userId: String,
        showIndicator: Boolean,
        surfaceTransientErrors: Boolean
    ) {
        val job = synchronized(refreshLock) {
            if (showIndicator) {
                if (_isRefreshing.value) return
                refreshJob?.cancel()
                _isRefreshing.value = true
            } else if (refreshJob?.isActive == true) {
                return
            }
            val expectedGeneration = loadGeneration
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val groups = fetchAlbumGroups(userId)
                    synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || refreshJob !== self) return@launch
                        lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                        if (showIndicator) _isRefreshing.value = false
                        _state.value = AlbumsUiState.Ready(groups)
                        refreshJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val sessionExpired = e.isSessionExpired()
                    val shouldPublishError = surfaceTransientErrors || sessionExpired
                    val error = if (shouldPublishError) {
                        AlbumsUiState.Error(UiText(R.string.error_load_albums, e.toUserMessage()), sessionExpired)
                    } else {
                        null
                    }
                    val reported = synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || refreshJob !== self) return@launch
                        if (showIndicator) _isRefreshing.value = false
                        if (error != null) {
                            lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                            _state.value = error
                        }
                        refreshJob = null
                        true
                    }
                    if (reported) Log.w(TAG, "Failed to refresh albums", e)
                } finally {
                    synchronized(refreshLock) {
                        if (refreshJob === self) {
                            refreshJob = null
                            if (showIndicator) _isRefreshing.value = false
                        }
                    }
                }
            }.also { refreshJob = it }
        }
        job.start()
    }

    private companion object {
        const val TAG = "AlbumsViewModel"
    }
}
