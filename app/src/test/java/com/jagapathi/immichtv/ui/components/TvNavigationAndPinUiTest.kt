package com.jagapathi.immichtv.ui.components

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.jagapathi.immichtv.ui.main.components.MainNavItem
import com.jagapathi.immichtv.ui.main.components.TopNavigationBar
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class TvNavigationAndPinUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topNavigationBarSelectsEveryTabOnDpadRightFocus() {
        val selectedHistory = mutableListOf<MainNavItem>()

        composeRule.setContent {
            ImmichTVTheme {
                var selected by remember { mutableStateOf(MainNavItem.Home) }
                val requesters = remember { MainNavItem.entries.associateWith { FocusRequester() } }
                TopNavigationBar(
                    selectedItem = selected,
                    onItemSelected = { next ->
                        selected = next
                        selectedHistory += next
                    },
                    onRefreshClick = {},
                    isRefreshing = false,
                    onSettingsClick = {},
                    onSwitchProfileClick = {},
                    onAddProfileClick = {},
                    onSignOutClick = {},
                    showSwitchProfile = true,
                    tabFocusRequesters = requesters,
                    profileId = "p1",
                    profileName = "Demo"
                )
            }
        }

        val homeTab = composeRule.onNodeWithText("Home")
        homeTab.assertIsFocused()

        homeTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("Favorites").assertIsFocused()

        composeRule.onNodeWithText("Favorites").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("Albums").assertIsFocused()

        composeRule.onNodeWithText("Albums").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("People").assertIsFocused()

        composeRule.onNodeWithText("People").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("Search").assertIsFocused()

        assertEquals(
            listOf(
                MainNavItem.Home,
                MainNavItem.Favorites,
                MainNavItem.Albums,
                MainNavItem.People,
                MainNavItem.Search
            ),
            selectedHistory.distinct()
        )
    }

    @Test
    fun pinEntryDialogAcceptsRemoteNumericKeysAndBackspace() {
        var submittedPin: String? = null

        composeRule.setContent {
            ImmichTVTheme {
                PinEntryDialog(
                    title = "Enter PIN",
                    subtitle = "Alice",
                    onDismiss = {},
                    onPinComplete = { submittedPin = it }
                )
            }
        }

        composeRule.onNodeWithText("1").assertIsFocused()
        composeRule.onNodeWithText("1").performKeyInput {
            pressKey(Key.One)
            pressKey(Key.Two)
            pressKey(Key.Nine)
            pressKey(Key.Backspace)
            pressKey(Key.Three)
            pressKey(Key.Four)
        }
        composeRule.waitForIdle()
        assertEquals("1234", submittedPin)
    }
}
