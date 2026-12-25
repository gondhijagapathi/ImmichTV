package com.jagapathi.immichtv.ui.timeline

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.SlideshowPreferences
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.ImmichAssetDetailDto
import com.jagapathi.immichtv.model.TimeBucketDto
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.network.isSessionExpired
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
import com.jagapathi.immichtv.util.MonotonicClock
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.DateTimeParseException

sealed interface TimelineUiState {
    data object Loading : TimelineUiState
    data class Error(val message: UiText, val isSessionExpired: Boolean = false) : TimelineUiState
    data class Ready(val layout: TimelineLayout, val loadId: Int = 0, val apiBaseUrl: String = "") : TimelineUiState
}

/** Why a timeline month failed to load, including whether re-authentication is required. */
@Immutable
data class MonthError(
    val message: UiText,
    val isSessionExpired: Boolean = false
)

/**
 * Loads a timeline for [query]: first the list of months, then each month's assets as it comes
 * into view (see [loadMonths]), so even a huge library opens quickly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = TimelineViewModel.Factory::class)
class TimelineViewModel @AssistedInject constructor(
    @Assisted private val query: TimelineQuery,
    private val apiService: ImmichApiService,
    private val repository: PreferenceRepository,
    private val videoPlayerFactory: VideoPlayerFactory,
    private val clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(query: TimelineQuery): TimelineViewModel
    }

    private sealed interface Months {
        data object Loading : Months
        data class Error(val message: UiText, val isSessionExpired: Boolean) : Months
        data class Loaded(val loadId: Int, val apiBaseUrl: String, val months: List<TimelineMonth>) : Months
    }

    private val months = MutableStateFlow<Months>(Months.Loading)
    private val refreshRequests = MutableStateFlow(0)
    // Lock order is strictly refreshLock -> monthLoadsLock whenever both are held.
    private val refreshLock = Any()
    private val monthLoadsLock = Any()
    private val monthLoads = mutableMapOf<Int, Job>()
    private val failedMonths = mutableSetOf<Int>()
    private var nextLoadId = 0
    private var loadGeneration = 0
    private var activeProfileId: String? = null
    private var lastLoadCompletedAtMillis: Long? = null
    private var refreshJob: Job? = null

    val state: StateFlow<TimelineUiState> = run {
        var lastLayout: TimelineLayout? = null
        var lastLoadId: Int? = null
        months
            .mapLatest { months ->
                when (months) {
                    Months.Loading -> {
                        lastLayout = null
                        lastLoadId = null
                        TimelineUiState.Loading
                    }
                    is Months.Error -> {
                        lastLayout = null
                        lastLoadId = null
                        TimelineUiState.Error(months.message, months.isSessionExpired)
                    }
                    is Months.Loaded -> {
                        val previous = if (months.loadId == lastLoadId) lastLayout else null
                        val layout = TimelineLayout(months.months, TimelineDefaults.Columns, previous = previous)
                        lastLayout = layout
                        lastLoadId = months.loadId
                        TimelineUiState.Ready(layout, months.loadId, months.apiBaseUrl)
                    }
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, TimelineUiState.Loading)
    }

    private val _monthError = MutableStateFlow<MonthError?>(null)

    /** Why the last month failed to load, until one loads successfully. */
    val monthError = _monthError.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)

    /** True while a user-initiated manual refresh is fetching fresh data in the background. */
    val isRefreshing = _isRefreshing.asStateFlow()

    internal val activeRefreshJob: Job?
        get() = synchronized(refreshLock) { refreshJob }

    init {
        viewModelScope.launch {
            // collectLatest cancels an in-flight load when the profile changes or a retry starts.
            combine(repository.activeProfile.map { it?.id }.distinctUntilChanged(), refreshRequests) { id, _ -> id }
                .collectLatest { profileId ->
                    val generation = synchronized(refreshLock) {
                        refreshJob?.cancel()
                        refreshJob = null
                        _isRefreshing.value = false
                        activeProfileId = profileId
                        lastLoadCompletedAtMillis = null
                        clearMonthLoads()
                        _monthError.value = null
                        months.value = Months.Loading
                        ++loadGeneration
                    }
                    // Without a profile we're mid-logout and about to leave.
                    if (profileId != null) loadBuckets(generation)
                }
        }
    }

    private suspend fun loadBuckets(generation: Int) {
        try {
            val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
            val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
            val parsed = apiService.getTimeBuckets(query).mapNotNull { it.toTimelineMonth() }
            synchronized(refreshLock) {
                if (loadGeneration != generation) return
                lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                months.value = Months.Loaded(++nextLoadId, apiBaseUrl, parsed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load the timeline", e)
            val sessionExpired = e.isSessionExpired()
            val error = Months.Error(UiText(R.string.error_load_photos, e.toUserMessage()), sessionExpired)
            synchronized(refreshLock) {
                if (loadGeneration != generation) return
                lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                months.value = error
            }
        }
    }

    private fun TimeBucketDto.toTimelineMonth(): TimelineMonth? = try {
        // Buckets look like "2024-05-01" (or a full timestamp on older servers).
        TimelineMonth(timeBucket, YearMonth.parse(timeBucket.take(7)), count)
    } catch (e: DateTimeParseException) {
        Log.w(TAG, "Skipping unreadable time bucket $timeBucket", e)
        null
    }

    fun retry() {
        refreshRequests.value++
    }

    /** Manually refreshes the timeline while keeping existing photos visible until new buckets arrive. */
    fun refresh() {
        val hasProfile = synchronized(refreshLock) { activeProfileId != null }
        if (!hasProfile) return
        when (months.value) {
            Months.Loading -> return
            is Months.Error -> retry()
            is Months.Loaded -> startBackgroundRefresh(forceReload = true, showIndicator = true)
        }
    }

    /**
     * Silently refreshes when returning to the screen after [MonotonicClock.STALE_REFRESH_MILLIS].
     * Unchanged timelines stay untouched (preserving scroll and loaded months), and transient
     * failures keep existing content on screen.
     */
    fun refreshIfStale() {
        val shouldCheck = synchronized(refreshLock) {
            if (activeProfileId == null || refreshJob?.isActive == true) return@synchronized false
            val completedAt = lastLoadCompletedAtMillis ?: return@synchronized false
            clock.elapsedRealtimeMillis() - completedAt >= MonotonicClock.STALE_REFRESH_MILLIS
        }
        if (!shouldCheck) return
        when (val current = months.value) {
            Months.Loading -> return
            is Months.Error -> if (!current.isSessionExpired) retry()
            is Months.Loaded -> startBackgroundRefresh(forceReload = false, showIndicator = false)
        }
    }

    private fun startBackgroundRefresh(forceReload: Boolean, showIndicator: Boolean) {
        val job = synchronized(refreshLock) {
            if (showIndicator) {
                if (_isRefreshing.value) return
                // Supersede any silent background refresh with the user's explicit request.
                refreshJob?.cancel()
                _isRefreshing.value = true
            } else if (refreshJob?.isActive == true) {
                return
            }
            val expectedGeneration = loadGeneration
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
                    val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
                    val newMonths = apiService.getTimeBuckets(query).mapNotNull { it.toTimelineMonth() }
                    val shouldRetryFailedMonths = synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || refreshJob !== self) return@launch
                        lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                        if (showIndicator) _isRefreshing.value = false
                        val current = months.value as? Months.Loaded
                        val unchanged = !forceReload &&
                            current != null &&
                            current.apiBaseUrl == apiBaseUrl &&
                            current.months.hasSameBucketsAs(newMonths)
                        val retryFailed = if (!unchanged) {
                            clearMonthLoads()
                            _monthError.value = null
                            months.value = Months.Loaded(++nextLoadId, apiBaseUrl, newMonths)
                            false
                        } else {
                            synchronized(monthLoadsLock) { failedMonths.isNotEmpty() }
                        }
                        refreshJob = null
                        retryFailed
                    }
                    if (shouldRetryFailedMonths) retryFailedMonths()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val sessionExpired = e.isSessionExpired()
                    val shouldPublishError = forceReload || sessionExpired
                    val error = if (shouldPublishError) {
                        Months.Error(UiText(R.string.error_load_photos, e.toUserMessage()), sessionExpired)
                    } else {
                        null
                    }
                    val reported = synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || refreshJob !== self) return@launch
                        if (showIndicator) _isRefreshing.value = false
                        if (error != null) {
                            lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                            clearMonthLoads()
                            _monthError.value = null
                            months.value = error
                        }
                        refreshJob = null
                        true
                    }
                    if (reported) Log.w(TAG, "Failed to refresh the timeline", e)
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

    private fun List<TimelineMonth>.hasSameBucketsAs(other: List<TimelineMonth>): Boolean {
        if (size != other.size) return false
        for (i in indices) {
            if (this[i].bucket != other[i].bucket || this[i].count != other[i].count) return false
        }
        return true
    }

    private fun clearMonthLoads() {
        synchronized(monthLoadsLock) {
            monthLoads.values.forEach { it.cancel() }
            monthLoads.clear()
            failedMonths.clear()
        }
    }

    /** Starts loading the assets of any months in [range] that haven't been loaded yet. */
    fun loadMonths(range: IntRange) {
        val loaded = months.value as? Months.Loaded ?: return
        val toStart = mutableListOf<Job>()
        synchronized(monthLoadsLock) {
            for (index in range) {
                val month = loaded.months.getOrNull(index) ?: continue
                if (month.assets != null || monthLoads[index]?.isActive == true) continue
                // Register the job before starting so a fast completion can't race with insertion.
                val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                    loadMonth(loaded.loadId, index, month.bucket)
                }
                monthLoads[index] = job
                toStart += job
            }
        }
        toStart.forEach { it.start() }
    }

    /** Retries any months whose last load failed. */
    fun retryFailedMonths() {
        val toRetry = synchronized(monthLoadsLock) {
            if (failedMonths.isEmpty()) return
            failedMonths.toList().also { failedMonths.clear() }
        }
        _monthError.value = null
        for (index in toRetry) loadMonths(index..index)
    }

    private suspend fun loadMonth(loadId: Int, index: Int, bucket: String) {
        val job = currentCoroutineContext()[Job]
        try {
            val dto = apiService.getTimeBucket(bucket, query)
            val assets = withContext(Dispatchers.Default) { dto.toTimelineAssets() }
            var applied = false
            months.update { current ->
                // Ignore the result if the timeline was reloaded meanwhile.
                if (current !is Months.Loaded || current.loadId != loadId || current.months.getOrNull(index)?.bucket != bucket) {
                    return@update current
                }
                applied = true
                current.copy(months = current.months.toMutableList().also { it[index] = it[index].copy(assets = assets) })
            }
            if (applied) {
                val allCleared = synchronized(monthLoadsLock) {
                    failedMonths.remove(index)
                    failedMonths.isEmpty()
                }
                if (allCleared) _monthError.value = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Clear the in-flight entry before publishing monthError so an immediate retry
            // triggered by monthError isn't skipped as still active, and ignore failures whose
            // tracking entry was already cleared by a reload.
            val shouldReport = synchronized(monthLoadsLock) {
                val wasTracked = job != null && monthLoads[index] === job
                if (wasTracked) monthLoads.remove(index)
                val current = wasTracked && (months.value as? Months.Loaded)?.loadId == loadId
                if (current) failedMonths.add(index)
                current
            }
            // The month stays unloaded so it can be retried via retryFailedMonths() or when scrolled back into view.
            Log.w(TAG, "Failed to load time bucket $bucket", e)
            if (shouldReport && (months.value as? Months.Loaded)?.loadId == loadId) {
                _monthError.value = MonthError(
                    UiText(R.string.error_load_some_photos, e.toUserMessage()),
                    e.isSessionExpired()
                )
            }
        } finally {
            if (job != null) {
                synchronized(monthLoadsLock) {
                    if (monthLoads[index] === job) {
                        monthLoads.remove(index)
                    }
                }
            }
        }
    }

    val viewerPreferences: StateFlow<ViewerPreferences> = repository.viewerPreferences
    val slideshowPreferences: StateFlow<SlideshowPreferences> = repository.slideshowPreferences

    fun updateSlideshowPreferences(transform: (SlideshowPreferences) -> SlideshowPreferences) {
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

    suspend fun loadAssetInfo(assetId: String): ImmichAssetDetailDto = apiService.getAssetInfo(assetId)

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

    /** A player for [videoUrl]s. The caller releases it when done. */
    fun createVideoPlayer(): Player = videoPlayerFactory.create()

    // URLs use the normalized API base the timeline was loaded from, so a logout can't break them
    // mid-frame and every tile avoids re-trimming and normalizing the server URL.
    private fun loadedApiBaseUrl(): String? = (months.value as? Months.Loaded)?.apiBaseUrl

    private companion object {
        const val TAG = "TimelineViewModel"
    }
}
