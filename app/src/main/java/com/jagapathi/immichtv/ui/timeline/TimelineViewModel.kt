package com.jagapathi.immichtv.ui.timeline

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.model.TimeBucketDto
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.network.toUserMessage
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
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
    data class Error(val message: UiText) : TimelineUiState
    data class Ready(val layout: TimelineLayout, val loadId: Int = 0, val apiBaseUrl: String = "") : TimelineUiState
}

/**
 * Loads a timeline for [query]: first the list of months, then each month's assets as it comes
 * into view (see [loadMonths]), so even a huge library opens quickly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = TimelineViewModel.Factory::class)
class TimelineViewModel @AssistedInject constructor(
    @Assisted private val query: TimelineQuery,
    private val apiService: ImmichApiService,
    repository: PreferenceRepository,
    private val videoPlayerFactory: VideoPlayerFactory
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(query: TimelineQuery): TimelineViewModel
    }

    private sealed interface Months {
        data object Loading : Months
        data class Error(val message: UiText) : Months
        data class Loaded(val loadId: Int, val apiBaseUrl: String, val months: List<TimelineMonth>) : Months
    }

    private val months = MutableStateFlow<Months>(Months.Loading)
    private val refreshRequests = MutableStateFlow(0)
    private val monthLoadsLock = Any()
    private val monthLoads = mutableMapOf<Int, Job>()
    private val failedMonths = mutableSetOf<Int>()
    private var nextLoadId = 0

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
                        TimelineUiState.Error(months.message)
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

    private val _monthError = MutableStateFlow<UiText?>(null)

    /** Why the last month failed to load, until one loads successfully. */
    val monthError = _monthError.asStateFlow()

    init {
        viewModelScope.launch {
            // collectLatest cancels an in-flight load when the profile changes or a retry starts.
            combine(repository.activeProfile.map { it?.id }.distinctUntilChanged(), refreshRequests) { id, _ -> id }
                .collectLatest { profileId ->
                    synchronized(monthLoadsLock) {
                        monthLoads.values.forEach { it.cancel() }
                        monthLoads.clear()
                        failedMonths.clear()
                    }
                    _monthError.value = null
                    months.value = Months.Loading
                    // Without a profile we're mid-logout and about to leave.
                    if (profileId != null) loadBuckets()
                }
        }
    }

    private suspend fun loadBuckets() {
        months.value = try {
            val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
            val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
            val buckets = apiService.getTimeBuckets(query)
            Months.Loaded(++nextLoadId, apiBaseUrl, buckets.mapNotNull { it.toTimelineMonth() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load the timeline", e)
            Months.Error(UiText(R.string.error_load_photos, e.toUserMessage()))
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
            // triggered by monthError isn't skipped as still active.
            val shouldReport = synchronized(monthLoadsLock) {
                if (job != null && monthLoads[index] === job) {
                    monthLoads.remove(index)
                }
                val current = (months.value as? Months.Loaded)?.loadId == loadId
                if (current) failedMonths.add(index)
                current
            }
            // The month stays unloaded so it can be retried via retryFailedMonths() or when scrolled back into view.
            Log.w(TAG, "Failed to load time bucket $bucket", e)
            if (shouldReport && (months.value as? Months.Loaded)?.loadId == loadId) {
                _monthError.value = UiText(R.string.error_load_some_photos, e.toUserMessage())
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

    fun thumbnailUrl(assetId: String): String? =
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Thumbnail.value}" }

    fun previewUrl(assetId: String): String? =
        loadedApiBaseUrl()?.let { "$it/assets/$assetId/thumbnail?size=${ThumbnailSize.Preview.value}" }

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
