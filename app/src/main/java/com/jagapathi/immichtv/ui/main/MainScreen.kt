package com.jagapathi.immichtv.ui.main

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.ui.albums.AlbumsScreen
import com.jagapathi.immichtv.ui.components.ConfirmDialog
import com.jagapathi.immichtv.ui.components.rememberAvatarFile
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import com.jagapathi.immichtv.ui.main.components.MainNavItem
import com.jagapathi.immichtv.ui.main.components.TopNavigationBar
import com.jagapathi.immichtv.ui.people.PeopleScreen
import com.jagapathi.immichtv.ui.search.PlaceUi
import com.jagapathi.immichtv.ui.search.SearchScreen
import com.jagapathi.immichtv.ui.timeline.HomeTimelineScreen
import com.jagapathi.immichtv.ui.timeline.PhotoTimeline

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: () -> Unit,
    onSwitchProfile: () -> Unit,
    onAddProfile: (prefillServerUrl: String?) -> Unit,
    onSignInAgain: () -> Unit,
    onOpenAlbum: (albumId: String) -> Unit,
    onOpenPerson: (personId: String) -> Unit,
    onOpenPlace: (city: String, state: String?, country: String?) -> Unit,
    onLogoutSuccess: (hasRemainingProfiles: Boolean) -> Unit
) {
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val avatarVersions by viewModel.avatarVersions.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(MainNavItem.Home) }
    val tabFocusRequesters = remember { MainNavItem.entries.associateWith { FocusRequester() } }
    val refreshTicks = remember { mutableStateMapOf<MainNavItem, Int>() }
    val refreshingTabs = remember { mutableStateMapOf<MainNavItem, Boolean>() }
    var showLogoutDialog by remember { mutableStateOf(false) }

    // The album, person, or place opened from here, kept while their page is open. When this screen
    // comes back, their card takes focus from the tabs, which still take it first so that moving up
    // from the grid lands on the selected tab. remember reads it only then, not as the page opens.
    var openedItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var itemToRefocus by remember { mutableStateOf(openedItemId) }

    val logoutEvent by viewModel.logoutEvent.collectAsStateWithLifecycle()
    val isLoggingOut by viewModel.isLoggingOut.collectAsStateWithLifecycle()
    var logoutProfileName by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.refreshActiveProfileIfStale()
    }
    // Promote openedItemId on ON_RESUME as well as initial composition so fast Back (<120ms route
    // exit fade, before Main leaves composition) still refocuses the opened album, person, or place.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (openedItemId != null) {
            itemToRefocus = openedItemId
        }
    }

    LaunchedEffect(logoutEvent) {
        val current = logoutEvent ?: return@LaunchedEffect
        showLogoutDialog = false
        viewModel.resetLogoutEvent()
        onLogoutSuccess(current.hasRemainingProfiles)
    }

    // Back on another tab goes to Home first, as on other TV apps, so only Back on Home leaves the app.
    BackHandler(enabled = selectedTab != MainNavItem.Home) {
        // Focus entering the bar is sent back to where it last was, so it goes to the current tab
        // first. Focusing Home then selects it.
        tabFocusRequesters.getValue(selectedTab).tryRequestFocus()
        tabFocusRequesters.getValue(MainNavItem.Home).tryRequestFocus()
    }

    val avatarVersion = activeProfile?.id?.let { avatarVersions[it] } ?: 0L
    val avatar = rememberAvatarFile(activeProfile?.id, avatarVersion, viewModel::avatarFile)

    // MainActivity already wraps NavGraph in an opaque full-screen Surface.
    Column(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.focusGroup().focusRestorer()) {
                TopNavigationBar(
                    selectedItem = selectedTab,
                    onItemSelected = { tab ->
                        if (tab != selectedTab) {
                            itemToRefocus = null
                            openedItemId = null
                        }
                        selectedTab = tab
                    },
                    onRefreshClick = {
                        refreshTicks[selectedTab] = (refreshTicks[selectedTab] ?: 0) + 1
                        viewModel.refreshActiveProfile()
                    },
                    isRefreshing = refreshingTabs[selectedTab] == true,
                    onSettingsClick = {
                        openedItemId = null
                        itemToRefocus = null
                        onNavigateToSettings()
                    },
                    onSwitchProfileClick = {
                        openedItemId = null
                        itemToRefocus = null
                        onSwitchProfile()
                    },
                    onAddProfileClick = {
                        openedItemId = null
                        itemToRefocus = null
                        onAddProfile(activeProfile?.credentials?.serverUrl)
                    },
                    onSignOutClick = {
                        openedItemId = null
                        itemToRefocus = null
                        logoutProfileName = activeProfile?.name
                        showLogoutDialog = true
                    },
                    showSwitchProfile = profiles.size > 1,
                    tabFocusRequesters = tabFocusRequesters,
                    profileId = activeProfile?.id,
                    profileName = activeProfile?.name,
                    profileEmail = activeProfile?.email,
                    profileAvatarFile = avatar.file,
                    profileAvatarVersion = avatarVersion,
                    profilePictureUrl = if (avatar.isResolved) activeProfile?.profilePictureUrl else null
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .focusGroup(),
                contentAlignment = Alignment.Center
            ) {
                val tabStateHolder = rememberSaveableStateHolder()
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        (fadeIn(tween(TabFadeInMillis)) togetherWith fadeOut(tween(TabFadeOutMillis)))
                            .using(sizeTransform = null)
                    },
                    label = "SectionTransition"
                ) { targetTab ->
                    // Keeps each tab's scroll position while another tab is showing.
                    tabStateHolder.SaveableStateProvider(targetTab.name) {
                        TabContent(
                            tab = targetTab,
                            refreshTick = refreshTicks[targetTab] ?: 0,
                            onRefreshingChange = { refreshingTabs[targetTab] = it },
                            onSignInAgain = onSignInAgain,
                            onOpenAlbum = { albumId ->
                                openedItemId = albumId
                                onOpenAlbum(albumId)
                            },
                            onOpenPerson = { personId ->
                                openedItemId = personId
                                onOpenPerson(personId)
                            },
                            onOpenPlace = { place ->
                                openedItemId = place.id
                                onOpenPlace(place.city, place.state, place.country)
                            },
                            itemToFocus = itemToRefocus,
                            onItemFocused = {
                                itemToRefocus = null
                                openedItemId = null
                            }
                        )
                    }
                }
            }
    }

    if (showLogoutDialog) {
        val message = logoutProfileName?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.sign_out_confirm, it) }
            ?: stringResource(R.string.sign_out_confirm_generic)
        ConfirmDialog(
            title = stringResource(R.string.sign_out),
            message = message,
            confirmLabel = stringResource(R.string.sign_out),
            isBusy = isLoggingOut,
            onDismiss = { if (!isLoggingOut) showLogoutDialog = false },
            onConfirm = { viewModel.logout() }
        )
    }
}

/** [itemToFocus] is the album, person, or place to focus once its card is on screen. */
@Composable
private fun TabContent(
    tab: MainNavItem,
    refreshTick: Int,
    onRefreshingChange: (Boolean) -> Unit,
    onSignInAgain: () -> Unit,
    onOpenAlbum: (albumId: String) -> Unit,
    onOpenPerson: (personId: String) -> Unit,
    onOpenPlace: (PlaceUi) -> Unit,
    itemToFocus: String?,
    onItemFocused: () -> Unit
) {
    when (tab) {
        MainNavItem.Home -> HomeTimelineScreen(
            refreshTick = refreshTick,
            onRefreshingChange = onRefreshingChange,
            onSignInAgain = onSignInAgain
        )
        MainNavItem.Favorites -> PhotoTimeline(
            query = TimelineQuery.Favorites,
            emptyText = stringResource(R.string.favorites_empty),
            refreshTick = refreshTick,
            onRefreshingChange = onRefreshingChange,
            onSignInAgain = onSignInAgain
        )
        MainNavItem.Albums -> AlbumsScreen(
            onAlbumClick = onOpenAlbum,
            focusAlbumId = itemToFocus,
            onAlbumFocused = onItemFocused,
            refreshTick = refreshTick,
            onRefreshingChange = onRefreshingChange,
            onSignInAgain = onSignInAgain
        )
        MainNavItem.People -> PeopleScreen(
            onPersonClick = onOpenPerson,
            focusPersonId = itemToFocus,
            onPersonFocused = onItemFocused,
            refreshTick = refreshTick,
            onRefreshingChange = onRefreshingChange,
            onSignInAgain = onSignInAgain
        )
        MainNavItem.Search -> SearchScreen(
            onPlaceClick = onOpenPlace,
            focusPlaceId = itemToFocus,
            onPlaceFocused = onItemFocused,
            refreshTick = refreshTick,
            onRefreshingChange = onRefreshingChange,
            onSignInAgain = onSignInAgain
        )
    }
}

private const val TabFadeInMillis = 120
private const val TabFadeOutMillis = 90
