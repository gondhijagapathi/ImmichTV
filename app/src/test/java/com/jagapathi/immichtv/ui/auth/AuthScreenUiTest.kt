package com.jagapathi.immichtv.ui.auth

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.network.DiscoveredServer
import com.jagapathi.immichtv.network.PairingServerFactory
import com.jagapathi.immichtv.network.PairingSession
import com.jagapathi.immichtv.network.PairingSessionInfo
import com.jagapathi.immichtv.network.PairingSubmission
import com.jagapathi.immichtv.network.ServerDiscovery
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.navigation.Auth
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class AuthScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun switchesBetweenPasswordAndApiKeyModesAndManagesCustomHeadersWithFocusRestoration() {
        val immich = FakeImmich(handler = { respondJson("{}") })
        runBlocking { immich.repository.clearCredentials() }
        val vm = AuthViewModel(Auth(), immich.sessionManager(tempFolder.newFolder("auth-ui-1")))

        composeRule.setContent {
            ImmichTVTheme {
                AuthScreen(viewModel = vm, onLoginSuccess = {})
            }
        }

        // Default Password mode shows Email and Password fields.
        composeRule.onNodeWithText("Email").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Password").performScrollTo().assertIsDisplayed()

        // Switch to API Key mode via TV OK action -> API Key helper hint appears.
        composeRule.onNode(hasText("API Key") and hasClickAction())
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Account Settings → API Keys", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        assertEquals(AuthMethod.ApiKey, vm.authMethod.value)

        // Open Custom HTTP headers dialog on 960x540dp TV viewport, add a header, and close.
        composeRule.onNodeWithText("Custom HTTP headers")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)

        val nameField = composeRule.onNodeWithText("Header name")
        nameField.performSemanticsAction(SemanticsActions.RequestFocus)
        nameField.performKeyInput { pressKey(Key.DirectionCenter) }
        nameField.performTextInput("CF-Access-Client-Id")

        val valueField = composeRule.onNodeWithText("Header value")
        valueField.performSemanticsAction(SemanticsActions.RequestFocus)
        valueField.performKeyInput { pressKey(Key.DirectionCenter) }
        valueField.performTextInput("service-token")

        // Action row stays pinned & visible on 960x540dp TVs.
        composeRule.onNodeWithText("Add header").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Done").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Custom HTTP headers (1)")
            .assertIsDisplayed()
            .assertIsFocused()
        assertEquals(1, vm.customHeaders.value.size)

        // Re-open dialog, delete the only header, and verify dialog remains focusable & returns focus on Done.
        composeRule.onNodeWithText("Custom HTTP headers (1)").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Remove CF-Access-Client-Id")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("No custom headers configured.").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitForIdle()
        assertEquals(0, vm.customHeaders.value.size)
        composeRule.onNodeWithText("Custom HTTP headers").assertIsFocused()
    }

    @Test
    fun lanDiscoveryDialogPopulatesServerUrlAndPhonePairingDialogRestoresFocusOnCancel() {
        val immich = FakeImmich(handler = { respondJson("{}") })
        runBlocking { immich.repository.clearCredentials() }
        var pairingClosed = false

        val vm = AuthViewModel(
            route = Auth(),
            sessionManager = immich.sessionManager(tempFolder.newFolder("auth-ui-2")),
            serverDiscovery = object : ServerDiscovery {
                override fun discover() = flowOf(
                    DiscoveredServer("Living Room NAS", "http://192.168.1.44:2283", "v3.2.2")
                )
            },
            pairingServerFactory = object : PairingServerFactory {
                override fun start(
                    prefillServerUrl: String,
                    defaultAuthMethod: AuthMethod,
                    onSubmitted: (PairingSubmission) -> Unit,
                    onLockedOut: () -> Unit
                ): PairingSession = object : PairingSession {
                    override val info = PairingSessionInfo(
                        qrUrl = "http://192.168.1.10:45123/pair/test-token",
                        manualUrl = "http://192.168.1.10:45123",
                        shortCode = "246810",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 180_000L
                    )
                    override fun close() { pairingClosed = true }
                }
            }
        )

        composeRule.setContent {
            ImmichTVTheme {
                AuthScreen(viewModel = vm, onLoginSuccess = {})
            }
        }

        // Dismissing LAN discovery dialog restores focus onto Find on LAN button.
        composeRule.onNodeWithText("Find on LAN").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Living Room NAS")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Find on LAN").assertIsFocused()

        // Selecting discovered server populates Server URL.
        composeRule.onNodeWithText("Find on LAN").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("Living Room NAS")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("v3.2.2").assertIsDisplayed()
        composeRule.onNodeWithText("Living Room NAS").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("http://192.168.1.44:2283", vm.serverUrl.value)

        // Phone pairing dialog renders QR code + 6-digit code, stops server on Cancel, and restores focus.
        composeRule.onNodeWithText("Sign in from phone").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasText("246810", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("QR code to open the local TV sign-in page on your phone")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(pairingClosed)
        composeRule.onNodeWithText("Sign in from phone").assertIsFocused()
    }
}
