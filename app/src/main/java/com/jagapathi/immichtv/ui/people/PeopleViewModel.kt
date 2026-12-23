package com.jagapathi.immichtv.ui.people

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.network.ImmichApiService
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

sealed interface PeopleUiState {
    data object Loading : PeopleUiState
    data class Error(val message: UiText, val isSessionExpired: Boolean = false) : PeopleUiState
    data class Ready(val people: List<PersonUi>) : PeopleUiState
}

/** Loads the people for the People tab. */
@HiltViewModel
class PeopleViewModel @Inject constructor(
    private val apiService: ImmichApiService,
    repository: PreferenceRepository,
    private val clock: MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)
) : ViewModel() {

    private val _state = MutableStateFlow<PeopleUiState>(PeopleUiState.Loading)
    val state = _state.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing = _isRefreshing.asStateFlow()

    internal val activeRefreshJob: Job?
        get() = synchronized(refreshLock) { refreshJob }

    private val refreshRequests = MutableStateFlow(0)
    private val refreshLock = Any()
    private var loadGeneration = 0
    private var activeProfileId: String? = null
    private var lastLoadCompletedAtMillis: Long? = null
    private var refreshJob: Job? = null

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
                        _state.value = PeopleUiState.Loading
                        ++loadGeneration
                    }
                    // Without a profile we're mid-logout and about to leave.
                    if (profileId != null) {
                        val next = loadPeople()
                        synchronized(refreshLock) {
                            if (loadGeneration != generation) return@collectLatest
                            lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                            _state.value = next
                        }
                    }
                }
        }
    }

    private suspend fun fetchPeople(): List<PersonUi> {
        val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
        val raw = apiService.getAllPeople()
        return withContext(Dispatchers.Default) {
            raw.listedPeople().map { person ->
                person.toPersonUi(apiService.getPersonThumbnailUrl(person.id, person.updatedAt, serverUrl))
            }
        }
    }

    private suspend fun loadPeople(): PeopleUiState = try {
        PeopleUiState.Ready(fetchPeople())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load people", e)
        PeopleUiState.Error(UiText(R.string.error_load_people, e.toUserMessage()), e.isSessionExpired())
    }

    fun retry() {
        refreshRequests.value++
    }

    /** Manually refreshes people while keeping the current list on screen until the response arrives. */
    fun refresh() {
        val hasProfile = synchronized(refreshLock) { activeProfileId != null }
        if (!hasProfile) return
        when (_state.value) {
            PeopleUiState.Loading -> return
            is PeopleUiState.Error -> retry()
            is PeopleUiState.Ready -> startBackgroundRefresh(showIndicator = true, surfaceTransientErrors = true)
        }
    }

    /** Silently refreshes people when returning after [MonotonicClock.STALE_REFRESH_MILLIS]. */
    fun refreshIfStale() {
        val shouldCheck = synchronized(refreshLock) {
            if (activeProfileId == null || refreshJob?.isActive == true) return@synchronized false
            val completedAt = lastLoadCompletedAtMillis ?: return@synchronized false
            clock.elapsedRealtimeMillis() - completedAt >= MonotonicClock.STALE_REFRESH_MILLIS
        }
        if (!shouldCheck) return
        when (val current = _state.value) {
            PeopleUiState.Loading -> return
            is PeopleUiState.Error -> if (!current.isSessionExpired) retry()
            is PeopleUiState.Ready -> startBackgroundRefresh(showIndicator = false, surfaceTransientErrors = false)
        }
    }

    private fun startBackgroundRefresh(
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
                    val people = fetchPeople()
                    synchronized(refreshLock) {
                        if (loadGeneration != expectedGeneration || refreshJob !== self) return@launch
                        lastLoadCompletedAtMillis = clock.elapsedRealtimeMillis()
                        if (showIndicator) _isRefreshing.value = false
                        _state.value = PeopleUiState.Ready(people)
                        refreshJob = null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val sessionExpired = e.isSessionExpired()
                    val shouldPublishError = surfaceTransientErrors || sessionExpired
                    val error = if (shouldPublishError) {
                        PeopleUiState.Error(UiText(R.string.error_load_people, e.toUserMessage()), sessionExpired)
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
                    if (reported) Log.w(TAG, "Failed to refresh people", e)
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
        const val TAG = "PeopleViewModel"
    }
}
