package com.jagapathi.immichtv.ui.timeline

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.model.ImmichMemoryDto
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.network.isSessionExpired
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/** One memory card shown in the Home timeline header, holding its already-fetched assets. */
@Immutable
data class MemoryUi(
    val id: String,
    val type: String,
    val year: Int?,
    val personName: String?,
    val coverAssetId: String,
    val coverThumbhash: String?,
    val assets: List<TimelineAsset>
) {
    /** Builds a single-bucket [TimelineLayout] so [AssetViewer] can play through this memory. */
    fun toViewerLayout(): TimelineLayout {
        val yearMonth = assets.firstOrNull()?.takenAt?.let(YearMonth::from) ?: YearMonth.now()
        val month = TimelineMonth(
            bucket = "memory:$id",
            yearMonth = yearMonth,
            count = assets.size,
            assets = assets
        )
        return TimelineLayout(listOf(month), TimelineDefaults.Columns)
    }
}

@Immutable
data class MemoriesUiState(
    val memories: List<MemoryUi> = emptyList(),
    val apiBaseUrl: String = ""
)

/**
 * Loads today's memories (`GET /api/memories`) for the Home timeline header. Fails silently on
 * older servers or transient errors so the main photo grid stays unaffected.
 */
@HiltViewModel
class MemoriesViewModel internal constructor(
    private val apiService: ImmichApiService,
    private val repository: PreferenceRepository,
    private val videoPlayerFactory: VideoPlayerFactory,
    private val clock: MonotonicClock,
    private val nowProvider: () -> Instant,
    private val zoneProvider: () -> ZoneId
) : ViewModel() {

    @Inject
    constructor(
        apiService: ImmichApiService,
        repository: PreferenceRepository,
        videoPlayerFactory: VideoPlayerFactory,
        clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
    ) : this(apiService, repository, videoPlayerFactory, clock, Instant::now, ZoneId::systemDefault)

    val viewerPreferences = repository.viewerPreferences
    val slideshowPreferences = repository.slideshowPreferences

    private val _state = MutableStateFlow(MemoriesUiState())
    val state = _state.asStateFlow()

    private val refreshLock = Any()
    private var loadGeneration = 0
    private var activeProfileId: String? = null
    private var lastLoadCompletedAtMillis: Long? = null
    private var lastFetchedDate: LocalDate? = null
    private var sessionExpired = false
    private var activeJob: Job? = null

    internal val activeRefreshJob: Job?
        get() = synchronized(refreshLock) { activeJob }

    init {
        viewModelScope.launch {
            repository.activeProfile.map { it?.id }.distinctUntilChanged()
                .collectLatest { profileId ->
                    synchronized(refreshLock) {
                        activeJob?.cancel()
                        activeJob = null
                        activeProfileId = profileId
                        lastLoadCompletedAtMillis = null
                        lastFetchedDate = null
                        sessionExpired = false
                        _state.value = MemoriesUiState()
                        ++loadGeneration
                    }
                    if (profileId != null) {
                        startFetch(supersedeExisting = true, isInitial = true)
                    }
                }
        }
    }

    /** Manually refreshes today's memories (e.g. when the user presses Refresh on Home). */
    fun refresh() {
        val shouldStart = synchronized(refreshLock) { activeProfileId != null }
        if (!shouldStart) return
        startFetch(supersedeExisting = true, isInitial = false)
    }

    /** Silently refreshes memories when stale (>5 min) or when the calendar date has rolled over. */
    fun refreshIfStale() {
        val shouldCheck = synchronized(refreshLock) {
            if (activeProfileId == null || sessionExpired || activeJob?.isActive == true) return@synchronized false
            val completedAt = lastLoadCompletedAtMillis ?: return@synchronized false
            val today = nowProvider().atZone(zoneProvider()).toLocalDate()
            val dateChanged = lastFetchedDate != today
            dateChanged || clock.elapsedRealtimeMillis() - completedAt >= MonotonicClock.STALE_REFRESH_MILLIS
        }
        if (shouldCheck) startFetch(supersedeExisting = false, isInitial = false)
    }

    private fun startFetch(supersedeExisting: Boolean, isInitial: Boolean) {
        val job = synchronized(refreshLock) {
            if (supersedeExisting) {
                activeJob?.cancel()
            } else if (activeJob?.isActive == true) {
                return
            }
            val expectedGeneration = loadGeneration
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    val now = nowProvider()
                    val today = now.atZone(zoneProvider()).toLocalDate()
                    val result = fetchMemoriesResult(today)
                    synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || activeJob !== self) return@launch
                        when (result) {
                            is FetchResult.Loaded -> {
                                sessionExpired = false
                                lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                                lastFetchedDate = today
                                _state.value = result.state
                            }
                            FetchResult.SessionExpired -> {
                                sessionExpired = true
                                lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                                lastFetchedDate = today
                                _state.value = MemoriesUiState()
                            }
                            FetchResult.IgnoredError -> {
                                if (isInitial || lastLoadCompletedAtMillis == null) {
                                    lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                                    lastFetchedDate = today
                                }
                            }
                        }
                        activeJob = null
                    }
                } finally {
                    synchronized(refreshLock) {
                        if (activeJob === self) activeJob = null
                    }
                }
            }.also { activeJob = it }
        }
        job.start()
    }

    private sealed interface FetchResult {
        data class Loaded(val state: MemoriesUiState) : FetchResult
        data object SessionExpired : FetchResult
        data object IgnoredError : FetchResult
    }

    private suspend fun fetchMemoriesResult(forDate: LocalDate): FetchResult = try {
        val serverUrl = apiService.baseUrl ?: return FetchResult.IgnoredError
        val apiBaseUrl = ImmichApiService.apiBaseUrl(serverUrl)
        val raw = apiService.getMemories(forDate = forDate)
        val memories = withContext(Dispatchers.Default) {
            raw.mapNotNull { it.toMemoryUi() }
        }
        FetchResult.Loaded(MemoriesUiState(memories = memories, apiBaseUrl = apiBaseUrl))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Skipping memories header", e)
        if (e.isSessionExpired()) FetchResult.SessionExpired else FetchResult.IgnoredError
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

    private fun loadedApiBaseUrl(): String? = _state.value.apiBaseUrl.takeIf { it.isNotEmpty() }

    private companion object {
        const val TAG = "MemoriesViewModel"
    }
}

internal fun ImmichMemoryDto.toMemoryUi(): MemoryUi? {
    val converted = assets.mapNotNull { it.toTimelineAsset() }
    val cover = converted.firstOrNull() ?: return null
    val resolvedYear = data?.year
        ?: memoryAt?.let(::parseWallClockDateTime)?.year
        ?: cover.takenAt.year
    return MemoryUi(
        id = id,
        type = type,
        year = resolvedYear,
        personName = data?.personName?.trim()?.takeIf { it.isNotEmpty() },
        coverAssetId = cover.id,
        coverThumbhash = cover.thumbhash,
        assets = converted
    )
}
