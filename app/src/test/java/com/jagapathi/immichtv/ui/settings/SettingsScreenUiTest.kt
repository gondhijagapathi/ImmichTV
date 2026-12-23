package com.jagapathi.immichtv.ui.settings

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.jagapathi.immichtv.data.MediaCacheManager
import com.jagapathi.immichtv.network.ServerDiagnosticsRunner
import com.jagapathi.immichtv.network.UpdateCheckResult
import com.jagapathi.immichtv.network.UpdateChecker
import com.jagapathi.immichtv.screensaver.ScreensaverFeedLoader
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import com.jagapathi.immichtv.util.MonotonicClock
import io.ktor.http.HttpStatusCode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class SettingsScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun dpadTraversesAllCategoriesAndOperatesViewerDiagnosticsCacheAndUpdates() {
        var now = 200L
        val immich = FakeImmich(
            handler = { request ->
                when (request.url.encodedPath) {
                    "/api/server/ping" -> {
                        now += 12L
                        respondJson("""{"res":"pong"}""")
                    }
                    "/api/server/version" -> respondJson("""{"major":3,"minor":2,"patch":2}""")
                    "/api/users/me" -> respondJson("""{"id":"user-1","name":"Demo User","email":"user@example.com"}""")
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            }
        )
        var clearedCount = 0
        var fakeBytes = 10_485_760L
        val cacheManager = object : MediaCacheManager {
            override suspend fun diskCacheSizeBytes(): Long = fakeBytes
            override suspend fun clearCaches() {
                clearedCount++
                fakeBytes = 0L
            }
        }
        val updateChecker = object : UpdateChecker {
            override suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult =
                UpdateCheckResult.UpdateAvailable(
                    latestTag = "v2.5.0",
                    releaseUrl = "https://github.com/gondhijagapathi/ImmichTV/releases/tag/v2.5.0",
                    releaseNotes = "Added QR phone pairing"
                )
        }
        val vm = SettingsViewModel(
            repository = immich.repository,
            sessionManager = immich.sessionManager(tempFolder.newFolder("settings-ui")),
            screensaverFeedLoader = ScreensaverFeedLoader(immich.apiService),
            mediaCacheManager = cacheManager,
            diagnosticsRunner = ServerDiagnosticsRunner(immich.apiService, MonotonicClock { now }),
            updateChecker = updateChecker
        )

        composeRule.setContent {
            ImmichTVTheme {
                SettingsScreen(
                    viewModel = vm,
                    onForgotPin = {},
                    onBackClick = {}
                )
            }
        }

        // Initial focus lands on Appearance category; D-pad Down moves through every category.
        val appearanceNode = composeRule.onNode(hasText("Appearance") and hasClickAction())
        appearanceNode.assertIsFocused()

        appearanceNode.performKeyInput { pressKey(Key.DirectionDown) }
        val viewerCategory = composeRule.onNode(hasText("Viewer & Slideshow") and hasClickAction())
        viewerCategory.assertIsFocused()

        // Press remote OK (DirectionCenter) to select Viewer & Slideshow.
        viewerCategory.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.onNodeWithText("Standard (Preview)").assertIsDisplayed()
        composeRule.onNodeWithText("Full-screen photo quality").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("4K / Fullsize").assertIsDisplayed()

        // Navigate down to Server & About via D-pad and press OK.
        viewerCategory.performKeyInput {
            pressKey(Key.DirectionDown) // Screensaver
            pressKey(Key.DirectionDown) // Profile
            pressKey(Key.DirectionDown) // Server & About
        }
        val aboutCategory = composeRule.onNode(hasText("Server & About") and hasClickAction())
        aboutCategory.assertIsFocused()
        aboutCategory.performKeyInput { pressKey(Key.DirectionCenter) }

        composeRule.onNodeWithText("Test server connection").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Connected · 12 ms")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Immich server v3.2.2").assertIsDisplayed()

        val aboutList = composeRule.onNode(hasScrollToNodeAction())
        aboutList.performScrollToNode(hasText("Clear photo cache"))
        composeRule.onNodeWithText("Clear photo cache").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Photo cache cleared.")).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, clearedCount)

        aboutList.performScrollToNode(hasText("Check for updates"))
        composeRule.onNodeWithText("Check for updates").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            vm.updateState.value is UpdateUiState.Completed
        }
        aboutList.performScrollToNode(hasText("Update available: v2.5.0"))
        composeRule.onNodeWithText("Update available: v2.5.0").assertIsDisplayed()
        aboutList.performScrollToNode(hasText("Show release QR code"))
        composeRule.onNodeWithText("Show release QR code").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("QR code for the GitHub release download page")
            .assertIsDisplayed()
    }
}
