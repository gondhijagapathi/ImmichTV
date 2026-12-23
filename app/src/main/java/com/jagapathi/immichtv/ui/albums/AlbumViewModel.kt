package com.jagapathi.immichtv.ui.albums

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
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

sealed interface AlbumUiState {
    data object Loading : AlbumUiState

    /** [isGone] when the album was deleted or unshared, so retrying won't help. */
    data class Error(
        val message: UiText,
        val isGone: Boolean,
        val isSessionExpired: Boolean = false
    ) : AlbumUiState

    data class Ready(val album: AlbumUi) : AlbumUiState
}

/** Loads the details of the album with [albumId] for its page. */
@HiltViewModel(assistedFactory = AlbumViewModel.Factory::class)
class AlbumViewModel @AssistedInject constructor(
    @Assisted private val albumId: String,
    private val apiService: ImmichApiService,
    repository: PreferenceRepository
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(albumId: String): AlbumViewModel
    }

    private val _state = MutableStateFlow<AlbumUiState>(AlbumUiState.Loading)
    val state = _state.asStateFlow()

    private val refreshRequests = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            // collectLatest cancels an in-flight load when the profile changes or a retry starts.
            combine(
                repository.activeProfile.map { it?.let { p -> p.id to p.immichUserId } }.distinctUntilChanged(),
                refreshRequests
            ) { ids, _ -> ids }
                .collectLatest { ids ->
                    _state.value = AlbumUiState.Loading
                    // Without a profile we're mid-logout and about to leave.
                    if (ids != null) _state.value = loadAlbum(ids.second)
                }
        }
    }

    private suspend fun loadAlbum(userId: String): AlbumUiState = try {
        val serverUrl = apiService.baseUrl ?: throw IllegalStateException("Server URL not configured")
        val album = apiService.getAlbum(albumId)
        AlbumUiState.Ready(album.toAlbumUi(userId) { apiService.getAssetThumbnailUrl(it, ThumbnailSize.Thumbnail, serverUrl) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to load album $albumId", e)
        // Immich answers 400 for albums that don't exist or that the user can no longer see.
        val status = (e as? ClientRequestException)?.response?.status
        if (status == HttpStatusCode.BadRequest || status == HttpStatusCode.NotFound) {
            AlbumUiState.Error(UiText(R.string.error_album_unavailable), isGone = true)
        } else {
            AlbumUiState.Error(
                UiText(R.string.error_load_album, e.toUserMessage()),
                isGone = false,
                isSessionExpired = e.isSessionExpired()
            )
        }
    }

    fun retry() {
        refreshRequests.value++
    }

    private companion object {
        const val TAG = "AlbumViewModel"
    }
}
