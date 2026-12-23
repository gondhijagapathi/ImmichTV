package com.jagapathi.immichtv.ui.main.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.tv.material3.*
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.ui.components.ProfileAvatar
import com.jagapathi.immichtv.ui.components.tryRequestFocus
import java.io.File

enum class MainNavItem(@StringRes val titleRes: Int, @DrawableRes val iconRes: Int) {
    Home(R.string.nav_home, R.drawable.ic_home),
    Favorites(R.string.nav_favorites, R.drawable.ic_favorite),
    Albums(R.string.nav_albums, R.drawable.ic_photo_album),
    People(R.string.nav_people, R.drawable.ic_group),
    Search(R.string.nav_search, R.drawable.ic_search)
}

/**
 * Default values used by [TopNavigationBar].
 */
object TopBarDefaults {
    val HorizontalPadding = 48.dp
    val VerticalPadding = 24.dp
    val ContainerPaddingHorizontal = 8.dp
    val ContainerPaddingVertical = 4.dp
    val TabItemSpacing = 8.dp
    val TabContentPaddingHorizontal = 16.dp
    val TabContentPaddingVertical = 8.dp
    val IconSize = 20.dp
    val UtilityIconSize = 24.dp
    val ProfileIconSize = 32.dp
    
    const val ContainerAlpha = 0.4f
    const val GradientStartAlpha = 0.9f
    const val GradientMidAlpha = 0.7f
}

/** The tabs and the Refresh, Settings, and profile buttons. Focusing a tab, e.g. with [tabFocusRequesters], selects it. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TopNavigationBar(
    selectedItem: MainNavItem,
    onItemSelected: (MainNavItem) -> Unit,
    onRefreshClick: () -> Unit,
    isRefreshing: Boolean,
    onSettingsClick: () -> Unit,
    onSwitchProfileClick: () -> Unit,
    onAddProfileClick: () -> Unit,
    onSignOutClick: () -> Unit,
    showSwitchProfile: Boolean,
    tabFocusRequesters: Map<MainNavItem, FocusRequester>,
    modifier: Modifier = Modifier,
    profileId: String? = null,
    profileName: String? = null,
    profileEmail: String? = null,
    profileAvatarFile: File? = null,
    profileAvatarVersion: Long = 0L,
    profilePictureUrl: String? = null
) {
    // Tabs switch content on focus, so focusing anything but the selected tab would change it,
    // e.g. when coming back from Settings.
    LaunchedEffect(Unit) {
        tabFocusRequesters.getValue(selectedItem).requestFocus()
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val backgroundBrush = remember(surfaceColor) {
        Brush.verticalGradient(
            colors = listOf(
                surfaceColor.copy(alpha = TopBarDefaults.GradientStartAlpha),
                surfaceColor.copy(alpha = TopBarDefaults.GradientMidAlpha),
                Color.Transparent
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundBrush)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    top = TopBarDefaults.VerticalPadding,
                    bottom = TopBarDefaults.VerticalPadding,
                    start = TopBarDefaults.HorizontalPadding,
                    end = TopBarDefaults.HorizontalPadding
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            NavigationTabs(
                selectedItem = selectedItem,
                onItemSelected = onItemSelected,
                tabFocusRequesters = tabFocusRequesters
            )

            UtilityActions(
                onRefreshClick = onRefreshClick,
                isRefreshing = isRefreshing,
                onSettingsClick = onSettingsClick,
                onSwitchProfileClick = onSwitchProfileClick,
                onAddProfileClick = onAddProfileClick,
                onSignOutClick = onSignOutClick,
                showSwitchProfile = showSwitchProfile,
                profileId = profileId,
                profileName = profileName,
                profileEmail = profileEmail,
                profileAvatarFile = profileAvatarFile,
                profileAvatarVersion = profileAvatarVersion,
                profilePictureUrl = profilePictureUrl
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NavigationTabs(
    selectedItem: MainNavItem,
    onItemSelected: (MainNavItem) -> Unit,
    tabFocusRequesters: Map<MainNavItem, FocusRequester>,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.wrapContentSize(),
        shape = CircleShape,
        colors = SurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = TopBarDefaults.ContainerAlpha)
        )
    ) {
        TabRow(
            selectedTabIndex = selectedItem.ordinal,
            modifier = Modifier.padding(
                horizontal = TopBarDefaults.ContainerPaddingHorizontal,
                vertical = TopBarDefaults.ContainerPaddingVertical
            ),
            indicator = { tabPositions, doesTabRowHaveFocus ->
                TabRowDefaults.PillIndicator(
                    currentTabPosition = tabPositions[selectedItem.ordinal],
                    doesTabRowHaveFocus = doesTabRowHaveFocus
                )
            },
            separator = { Spacer(modifier = Modifier.width(TopBarDefaults.TabItemSpacing)) }
        ) {
            MainNavItem.entries.forEach { item ->
                val isSelected = selectedItem == item
                Tab(
                    selected = isSelected,
                    onFocus = { onItemSelected(item) },
                    onClick = { onItemSelected(item) },
                    colors = TabDefaults.pillIndicatorTabColors(),
                    modifier = Modifier.focusRequester(tabFocusRequesters.getValue(item))
                ) {
                    TabContent(item = item)
                }
            }
        }
    }
}

@Composable
private fun TabContent(item: MainNavItem) {
    Row(
        modifier = Modifier.padding(
            horizontal = TopBarDefaults.TabContentPaddingHorizontal,
            vertical = TopBarDefaults.TabContentPaddingVertical
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(item.iconRes),
            contentDescription = null,
            modifier = Modifier.size(TopBarDefaults.IconSize)
        )
        Spacer(modifier = Modifier.width(TopBarDefaults.TabItemSpacing))
        Text(
            text = stringResource(item.titleRes),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun UtilityActions(
    onRefreshClick: () -> Unit,
    isRefreshing: Boolean,
    onSettingsClick: () -> Unit,
    onSwitchProfileClick: () -> Unit,
    onAddProfileClick: () -> Unit,
    onSignOutClick: () -> Unit,
    showSwitchProfile: Boolean,
    modifier: Modifier = Modifier,
    profileId: String? = null,
    profileName: String? = null,
    profileEmail: String? = null,
    profileAvatarFile: File? = null,
    profileAvatarVersion: Long = 0L,
    profilePictureUrl: String? = null
) {
    var showProfileMenu by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.wrapContentSize(),
        shape = CircleShape,
        colors = SurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = TopBarDefaults.ContainerAlpha)
        )
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = TopBarDefaults.ContainerPaddingHorizontal,
                vertical = TopBarDefaults.ContainerPaddingVertical
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TopBarDefaults.TabItemSpacing)
        ) {
            IconButton(
                // Keep the button enabled while refreshing so TV focus stays stable on it.
                onClick = { if (!isRefreshing) onRefreshClick() },
                modifier = Modifier.clip(CircleShape),
                colors = IconButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                val iconModifier = if (isRefreshing) {
                    val transition = rememberInfiniteTransition(label = "RefreshSpin")
                    val rotation = transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "RefreshRotation"
                    )
                    Modifier
                        .size(TopBarDefaults.UtilityIconSize)
                        .graphicsLayer { rotationZ = rotation.value }
                } else {
                    Modifier.size(TopBarDefaults.UtilityIconSize)
                }
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.refresh),
                    modifier = iconModifier
                )
            }

            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier.clip(CircleShape),
                colors = IconButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                    focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = stringResource(R.string.settings),
                    modifier = Modifier.size(TopBarDefaults.UtilityIconSize)
                )
            }

            Box {
                IconButton(
                    onClick = { showProfileMenu = true },
                    modifier = Modifier.clip(CircleShape),
                    colors = IconButtonDefaults.colors(
                        containerColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                        focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    ProfileAvatar(
                        profileId = profileId,
                        name = profileName,
                        avatarFile = profileAvatarFile,
                        avatarVersion = profileAvatarVersion,
                        fallbackUrl = profilePictureUrl,
                        contentDescription = stringResource(R.string.profile),
                        initialsStyle = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.size(TopBarDefaults.ProfileIconSize)
                    )
                }

                DropdownMenu(
                    expanded = showProfileMenu,
                    onDismissRequest = { showProfileMenu = false },
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(min = 220.dp, max = 300.dp)
                ) {
                    val firstItemFocus = remember { FocusRequester() }
                    LaunchedEffect(showProfileMenu) {
                        if (showProfileMenu) firstItemFocus.tryRequestFocus()
                    }

                    if (!profileName.isNullOrBlank()) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = profileName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val email = profileEmail?.takeIf { it.isNotBlank() && !it.equals(profileName, ignoreCase = true) }
                            if (email != null) {
                                Text(
                                    text = email,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.borderVariant
                        )
                    }

                    if (showSwitchProfile) {
                        ProfileMenuItem(
                            iconRes = R.drawable.ic_swap_horiz,
                            label = stringResource(R.string.switch_profile),
                            onClick = {
                                showProfileMenu = false
                                onSwitchProfileClick()
                            },
                            modifier = Modifier.focusRequester(firstItemFocus)
                        )
                    }

                    ProfileMenuItem(
                        iconRes = R.drawable.ic_person_add,
                        label = stringResource(R.string.add_profile),
                        onClick = {
                            showProfileMenu = false
                            onAddProfileClick()
                        },
                        modifier = if (!showSwitchProfile) Modifier.focusRequester(firstItemFocus) else Modifier
                    )

                    ProfileMenuItem(
                        iconRes = R.drawable.ic_logout,
                        label = stringResource(R.string.sign_out),
                        onClick = {
                            showProfileMenu = false
                            onSignOutClick()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProfileMenuItem(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = modifier
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(TopBarDefaults.IconSize)
            )
            Spacer(modifier = Modifier.width(TopBarDefaults.TabItemSpacing))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
