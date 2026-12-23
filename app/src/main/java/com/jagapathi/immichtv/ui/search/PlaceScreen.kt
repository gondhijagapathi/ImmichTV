package com.jagapathi.immichtv.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.ErrorMessage
import com.jagapathi.immichtv.ui.components.asString
import com.jagapathi.immichtv.ui.components.itemCount
import com.jagapathi.immichtv.ui.timeline.AssetResultGrid

/** A place's page: city name and region pinned at the top, and photos taken there below. */
@Composable
fun PlaceScreen(
    city: String,
    state: String?,
    country: String?,
    onSignInAgain: () -> Unit
) {
    val viewModel = hiltViewModel<PlaceViewModel, PlaceViewModel.Factory> { factory -> factory.create(city) }
    val uiState by viewModel.state.collectAsStateWithLifecycle()

    Surface(modifier = Modifier.fillMaxSize()) {
        when (val current = uiState) {
            PlaceUiState.Loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is PlaceUiState.Error -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val reauth = current.isSessionExpired
                ErrorMessage(
                    message = current.message.asString(),
                    actionLabel = stringResource(if (reauth) R.string.auth_sign_in_again else R.string.retry),
                    onAction = if (reauth) onSignInAgain else viewModel::retry,
                    requestFocus = true
                )
            }
            is PlaceUiState.Ready -> Column {
                PlaceHeader(
                    city = city,
                    state = state,
                    country = country,
                    count = if (current.hasMore) current.assets.size else current.totalCount,
                    hasMore = current.hasMore
                )
                if (current.assets.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.place_empty, city),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    val viewerPreferences by viewModel.viewerPreferences.collectAsStateWithLifecycle()
                    val slideshowPreferences by viewModel.slideshowPreferences.collectAsStateWithLifecycle()
                    AssetResultGrid(
                        assets = current.assets,
                        apiBaseUrl = current.apiBaseUrl,
                        thumbnailUrl = viewModel::thumbnailUrl,
                        previewUrl = viewModel::previewUrl,
                        videoUrl = viewModel::videoUrl,
                        createPlayer = viewModel::createVideoPlayer,
                        hasMore = current.hasMore,
                        isLoadingMore = current.isLoadingMore,
                        loadMoreError = current.loadMoreError,
                        loadMoreSessionExpired = current.loadMoreSessionExpired,
                        onLoadMore = viewModel::loadMore,
                        onSignInAgain = onSignInAgain,
                        requestInitialFocus = true,
                        fullsizeUrl = viewModel::fullsizeUrl,
                        viewerPreferences = viewerPreferences,
                        slideshowPreferences = slideshowPreferences,
                        onUpdateSlideshowPreferences = viewModel::updateSlideshowPreferences,
                        loadAssetInfo = viewModel::loadAssetInfo,
                        loadStack = viewModel::loadStack,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceHeader(
    city: String,
    state: String?,
    country: String?,
    count: Int,
    hasMore: Boolean
) {
    val region = listOfNotNull(
        state?.takeIf { it.isNotBlank() && !it.equals(city, ignoreCase = true) },
        country?.takeIf { it.isNotBlank() }
    ).joinToString(", ").takeIf { it.isNotEmpty() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 4.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_location_on),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column {
            Text(
                text = city,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = listOfNotNull(region, itemCount(count, hasMore = hasMore)).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
