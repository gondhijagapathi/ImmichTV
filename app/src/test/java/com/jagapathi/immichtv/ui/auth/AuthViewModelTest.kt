package com.jagapathi.immichtv.ui.auth

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.ui.components.UiText
import com.jagapathi.immichtv.ui.navigation.Auth
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var immich: FakeImmich

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        route: Auth = Auth(),
        withExistingProfile: Boolean = false,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { error("Unexpected request") }
    ): AuthViewModel = runBlocking {
        immich = FakeImmich(handler)
        if (!withExistingProfile) immich.repository.clearCredentials()
        AuthViewModel(route, immich.sessionManager(tempFolder.newFolder()))
    }

    @Test
    fun `validates inputs before contacting the server`() = runBlocking {
        val vm = viewModel()

        vm.onServerUrlChange("photos.example.com")
        vm.onEmailChange("user@example.com")
        vm.onPasswordChange("secret")
        vm.login()
        assertEquals(UiText(R.string.auth_error_invalid_server_url), vm.errorMessage.value)

        vm.onServerUrlChange("https://photos.example.com")
        vm.onEmailChange("not-an-email")
        vm.login()
        assertEquals(UiText(R.string.auth_error_invalid_email), vm.errorMessage.value)

        vm.onEmailChange("user@example.com")
        vm.onPasswordChange("")
        vm.login()
        assertEquals(UiText(R.string.auth_error_empty_password), vm.errorMessage.value)
        assertTrue(immich.requests.isEmpty())
    }

    @Test
    fun `signs in, saves active profile with session token, and clears password`() = runBlocking {
        val vm = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/auth/login" -> respondJson(
                    """{"accessToken": "tok-123", "userId": "u42", "userEmail": "a@b.c", "name": "Asha"}""",
                    HttpStatusCode.Created
                )
                "/api/users/me" -> {
                    assertEquals("Bearer tok-123", request.headers[HttpHeaders.Authorization])
                    respondJson(
                        """{"id": "u42", "email": "a@b.c", "name": "Asha",
                            "profileImagePath": "profile.jpg", "profileChangedAt": "2026-01-02T03:04:05Z"}"""
                    )
                }
                "/api/users/u42/profile-image" -> respond(
                    byteArrayOf(1, 2, 3),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "image/jpeg")
                )
                else -> error("Unexpected ${request.url}")
            }
        }

        vm.onServerUrlChange("https://photos.example.com/")
        vm.onEmailChange("  a@b.c ")
        vm.onPasswordChange("s3cr3t")
        vm.login()

        val expectedId = UserProfile.idFor("https://photos.example.com", "u42")
        assertEquals(expectedId, vm.loginSuccessProfileId.await { it != null })
        assertEquals("", vm.password.value)
        assertFalse(vm.isLoading.value)
        val saved = immich.repository.activeProfile.await { it?.id == expectedId }!!
        assertEquals("u42", saved.immichUserId)
        assertEquals("Asha", saved.name)
        assertEquals("a@b.c", saved.email)
        assertEquals("https://photos.example.com", saved.credentials.serverUrl)
        assertEquals("tok-123", saved.credentials.accessToken)
        assertEquals(
            "https://photos.example.com/api/users/u42/profile-image?updatedAt=2026-01-02T03:04:05Z",
            saved.profilePictureUrl
        )
    }

    @Test
    fun `omits profilePictureUrl when user has no profile image`() = runBlocking {
        val vm = viewModel { request ->
            when (request.url.encodedPath) {
                "/api/auth/login" -> respondJson("""{"accessToken": "tok", "userId": "u1"}""", HttpStatusCode.Created)
                "/api/users/me" -> respondJson("""{"id": "u1", "email": "a@b.c", "profileImagePath": ""}""")
                else -> error("Unexpected ${request.url}")
            }
        }

        vm.onServerUrlChange("https://photos.example.com")
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("pw")
        vm.login()

        vm.loginSuccessProfileId.await { it != null }
        assertNull(immich.repository.activeProfile.value?.profilePictureUrl)
    }

    @Test
    fun `prefills route args and leaves active profile untouched when add-profile login fails`() = runBlocking {
        val vm = viewModel(
            route = Auth(
                prefillServerUrl = "http://immich.local",
                prefillEmail = "second@example.com"
            ),
            withExistingProfile = true
        ) {
            respondJson("""{"message": "Incorrect email or password"}""", HttpStatusCode.Unauthorized)
        }

        assertTrue(vm.isAddingProfile)
        assertEquals("http://immich.local", vm.serverUrl.value)
        assertEquals("second@example.com", vm.email.value)

        vm.onPasswordChange("wrong")
        vm.login()

        assertEquals(UiText(R.string.auth_error_invalid_credentials), vm.errorMessage.await { it != null })
        assertNull(vm.loginSuccessProfileId.value)
        assertEquals(immich.profile.id, immich.repository.activeProfile.value?.id)
    }

    @Test
    fun `maps 401 login errors to clear messages`() = runBlocking {
        var body = """{"message": "Incorrect email or password"}"""
        val vm = viewModel { respondJson(body, HttpStatusCode.Unauthorized) }

        vm.onServerUrlChange("https://photos.example.com")
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("wrong")
        vm.login()
        assertEquals(UiText(R.string.auth_error_invalid_credentials), vm.errorMessage.await { it != null })
        assertFalse(vm.isLoading.value)

        body = """{"message": "Password login has been disabled"}"""
        vm.login()
        assertEquals(
            UiText(R.string.auth_error_password_login_disabled),
            vm.errorMessage.await { it != UiText(R.string.auth_error_invalid_credentials) && it != null }
        )
        assertFalse(vm.isLoading.value)
    }

    @Test
    fun `reports wrong account when resetting a PIN`() = runBlocking {
        immich = FakeImmich(handler = { request ->
            when (request.url.encodedPath) {
                "/api/auth/login" -> respondJson("""{"accessToken": "tok", "userId": "other-user"}""", HttpStatusCode.Created)
                "/api/users/me" -> respondJson("""{"id": "other-user", "email": "other@example.com", "name": "Other"}""")
                "/api/auth/logout" -> respondJson("""{"successful": true}""")
                else -> error("Unexpected ${request.url}")
            }
        })
        val vm = AuthViewModel(
            route = Auth(
                prefillServerUrl = immich.profile.credentials.serverUrl,
                prefillEmail = immich.profile.email,
                resetPinProfileId = immich.profile.id,
                resetPinForName = immich.profile.name
            ),
            sessionManager = immich.sessionManager(tempFolder.newFolder())
        )

        vm.onEmailChange("other@example.com")
        vm.onPasswordChange("pw")
        vm.login()

        assertEquals(
            UiText(R.string.auth_error_wrong_reset_account, immich.profile.name),
            vm.errorMessage.await { it != null }
        )
        assertNull(vm.loginSuccessProfileId.value)
    }

    @Test
    fun `re-authentication route prefills credentials, exposes flags, and preserves existing PIN`() = runBlocking {
        immich = FakeImmich(handler = { request ->
            when (request.url.encodedPath) {
                "/api/auth/login" -> respondJson("""{"accessToken": "fresh-tok", "userId": "user-1"}""", HttpStatusCode.Created)
                "/api/users/me" -> respondJson("""{"id": "user-1", "email": "user@example.com", "name": "User"}""")
                "/api/auth/logout" -> respondJson("""{"successful": true}""")
                else -> error("Unexpected ${request.url}")
            }
        })
        val sessionManager = immich.sessionManager(tempFolder.newFolder())
        sessionManager.setPin(immich.profile.id, "1234")

        val vm = AuthViewModel(
            route = Auth(
                prefillServerUrl = immich.profile.credentials.serverUrl,
                prefillEmail = immich.profile.email,
                reauthForName = immich.profile.name,
                isReauthenticating = true
            ),
            sessionManager = sessionManager
        )

        assertTrue(vm.isReauthenticating)
        assertEquals("User", vm.reauthForName)
        assertEquals("http://immich.local", vm.serverUrl.value)
        assertEquals("user@example.com", vm.email.value)

        vm.onPasswordChange("pw")
        vm.login()

        assertEquals(immich.profile.id, vm.loginSuccessProfileId.await { it != null })
        val updated = immich.repository.activeProfile.value!!
        assertEquals("fresh-tok", updated.credentials.accessToken)
        assertTrue(updated.hasPin)
    }

    @Test
    fun `signs in with API key and custom headers and maps 401 to invalid API key`() = runBlocking {
        var unauthorized = true
        val vm = viewModel { request ->
            assertEquals("cid-42", request.headers["CF-Access-Client-Id"])
            assertEquals("api-key-99", request.headers[com.jagapathi.immichtv.network.AuthInterceptor.API_KEY_HEADER])
            if (unauthorized) {
                respondJson("""{"message":"Invalid API key"}""", HttpStatusCode.Unauthorized)
            } else {
                respondJson("""{"id":"u7","email":"sso@example.com","name":"SSO User"}""")
            }
        }

        vm.onAuthMethodChange(com.jagapathi.immichtv.model.AuthMethod.ApiKey)
        vm.onServerUrlChange("https://photos.example.com")
        assertNull(vm.addCustomHeader("CF-Access-Client-Id", "cid-42"))
        vm.login()
        assertEquals(UiText(R.string.auth_error_empty_api_key), vm.errorMessage.value)

        vm.onApiKeyChange("api-key-99")
        vm.login()
        assertEquals(UiText(R.string.auth_error_invalid_api_key), vm.errorMessage.await { it != null })

        unauthorized = false
        vm.login()
        val expectedId = UserProfile.idFor("https://photos.example.com", "u7")
        assertEquals(expectedId, vm.loginSuccessProfileId.await { it != null })
        assertEquals("", vm.apiKey.value)
        val saved = immich.repository.activeProfile.value!!
        assertEquals(com.jagapathi.immichtv.model.AuthMethod.ApiKey, saved.credentials.authMethod)
        assertEquals(
            listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid-42")),
            saved.credentials.customHeaders
        )
    }

    @Test
    fun `discovers LAN servers and fills serverUrl on selection`() = runBlocking {
        immich = FakeImmich(handler = { error("Unexpected") })
        immich.repository.clearCredentials()
        val fakeDiscovery = object : com.jagapathi.immichtv.network.ServerDiscovery {
            override fun discover() = kotlinx.coroutines.flow.flowOf(
                com.jagapathi.immichtv.network.DiscoveredServer("Home NAS", "http://192.168.1.50:2283", "v2.3.0")
            )
        }
        val vm = AuthViewModel(
            route = Auth(),
            sessionManager = immich.sessionManager(tempFolder.newFolder()),
            serverDiscovery = fakeDiscovery,
            pairingServerFactory = object : com.jagapathi.immichtv.network.PairingServerFactory {
                override fun start(
                    prefillServerUrl: String,
                    defaultAuthMethod: com.jagapathi.immichtv.model.AuthMethod,
                    onSubmitted: (com.jagapathi.immichtv.network.PairingSubmission) -> Unit,
                    onLockedOut: () -> Unit
                ) = throw com.jagapathi.immichtv.network.NoLocalNetworkException()
            }
        )

        vm.startDiscovery()
        val found = vm.discoveredServers.await { it.isNotEmpty() }
        assertEquals("http://192.168.1.50:2283", found.single().url)

        vm.selectDiscoveredServer(found.single())
        assertEquals("http://192.168.1.50:2283", vm.serverUrl.value)
        assertFalse(vm.isDiscovering.value)
    }

    @Test
    fun `phone pairing submission populates credentials, closes pairing session, and signs in`() = runBlocking {
        immich = FakeImmich(handler = { request ->
            assertEquals("cf-id", request.headers["CF-Access-Client-Id"])
            when (request.url.encodedPath) {
                "/api/users/me" -> respondJson("""{"id":"u8","email":"phone@example.com","name":"Phone User"}""")
                else -> error("Unexpected ${request.url}")
            }
        })
        immich.repository.clearCredentials()
        var closed = false
        var submitCallback: ((com.jagapathi.immichtv.network.PairingSubmission) -> Unit)? = null
        val fakePairingFactory = object : com.jagapathi.immichtv.network.PairingServerFactory {
            override fun start(
                prefillServerUrl: String,
                defaultAuthMethod: com.jagapathi.immichtv.model.AuthMethod,
                onSubmitted: (com.jagapathi.immichtv.network.PairingSubmission) -> Unit,
                onLockedOut: () -> Unit
            ): com.jagapathi.immichtv.network.PairingSession {
                submitCallback = onSubmitted
                return object : com.jagapathi.immichtv.network.PairingSession {
                    override val info = com.jagapathi.immichtv.network.PairingSessionInfo(
                        qrUrl = "http://192.168.1.15:9999/pair/tok",
                        manualUrl = "http://192.168.1.15:9999",
                        shortCode = "654321",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 60_000L
                    )
                    override fun close() { closed = true }
                }
            }
        }
        val vm = AuthViewModel(
            route = Auth(),
            sessionManager = immich.sessionManager(tempFolder.newFolder()),
            serverDiscovery = object : com.jagapathi.immichtv.network.ServerDiscovery {
                override fun discover() = kotlinx.coroutines.flow.emptyFlow<com.jagapathi.immichtv.network.DiscoveredServer>()
            },
            pairingServerFactory = fakePairingFactory
        )

        vm.startPhonePairing()
        assertTrue(vm.pairingState.await { it is PairingUiState.Active } is PairingUiState.Active)

        submitCallback!!.invoke(
            com.jagapathi.immichtv.network.PairingSubmission(
                serverUrl = "https://immich.example.com",
                authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                apiKey = "key-from-phone",
                customHeaders = listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cf-id"))
            )
        )

        val expectedId = UserProfile.idFor("https://immich.example.com", "u8")
        assertEquals(expectedId, vm.loginSuccessProfileId.await { it != null })
        assertTrue(closed)
        assertEquals(PairingUiState.Idle, vm.pairingState.value)
    }

    @Test
    fun `rejects API key with control characters before contacting the server`() = runBlocking {
        val vm = viewModel()
        vm.onAuthMethodChange(com.jagapathi.immichtv.model.AuthMethod.ApiKey)
        vm.onServerUrlChange("https://photos.example.com")
        vm.onApiKeyChange("secret\nkey")
        vm.login()

        assertEquals(UiText(R.string.auth_error_invalid_api_key_format), vm.errorMessage.value)
        assertTrue(immich.requests.isEmpty())
    }

    @Test
    fun `supports Forgot PIN reset with API key and rejects mismatched account without logout call`() = runBlocking {
        var matchedUser = false
        var logoutCalled = false
        immich = FakeImmich(handler = { request ->
            when (request.url.encodedPath) {
                "/api/users/me" -> if (matchedUser) {
                    respondJson("""{"id": "user-1", "email": "user@example.com", "name": "User"}""")
                } else {
                    respondJson("""{"id": "other-user", "email": "other@example.com", "name": "Other"}""")
                }
                "/api/auth/logout" -> {
                    logoutCalled = true
                    respondJson("""{"successful": true}""")
                }
                else -> error("Unexpected ${request.url}")
            }
        })
        val sessionManager = immich.sessionManager(tempFolder.newFolder())
        sessionManager.setPin(immich.profile.id, "1234")
        assertTrue(immich.repository.activeProfile.value!!.hasPin)

        val vm = AuthViewModel(
            route = Auth(
                prefillServerUrl = immich.profile.credentials.serverUrl,
                prefillAuthMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                resetPinProfileId = immich.profile.id,
                resetPinForName = immich.profile.name
            ),
            sessionManager = sessionManager
        )

        vm.onApiKeyChange("other-key")
        vm.login()
        assertEquals(
            UiText(R.string.auth_error_wrong_reset_account, immich.profile.name),
            vm.errorMessage.await { it != null }
        )
        assertFalse(logoutCalled)
        assertTrue(immich.repository.activeProfile.value!!.hasPin)

        matchedUser = true
        vm.onApiKeyChange("owner-key")
        vm.login()
        assertEquals(immich.profile.id, vm.loginSuccessProfileId.await { it != null })
        assertFalse(immich.repository.activeProfile.value!!.hasPin)
    }

    @Test
    fun `ignores stale pairing callback after cancel and transitions to error on lockout`() = runBlocking {
        immich = FakeImmich(handler = { error("Stale pairing callback must not trigger network login") })
        immich.repository.clearCredentials()
        var lastSubmit: ((com.jagapathi.immichtv.network.PairingSubmission) -> Unit)? = null
        var lastLockedOut: (() -> Unit)? = null
        val fakeFactory = object : com.jagapathi.immichtv.network.PairingServerFactory {
            override fun start(
                prefillServerUrl: String,
                defaultAuthMethod: com.jagapathi.immichtv.model.AuthMethod,
                onSubmitted: (com.jagapathi.immichtv.network.PairingSubmission) -> Unit,
                onLockedOut: () -> Unit
            ): com.jagapathi.immichtv.network.PairingSession {
                lastSubmit = onSubmitted
                lastLockedOut = onLockedOut
                return object : com.jagapathi.immichtv.network.PairingSession {
                    override val info = com.jagapathi.immichtv.network.PairingSessionInfo(
                        qrUrl = "http://192.168.1.15:9999/pair/tok",
                        manualUrl = "http://192.168.1.15:9999",
                        shortCode = "123456",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 60_000L
                    )
                    override fun close() = Unit
                }
            }
        }
        val vm = AuthViewModel(
            route = Auth(),
            sessionManager = immich.sessionManager(tempFolder.newFolder()),
            pairingServerFactory = fakeFactory
        )

        // Start, cancel, then deliver a late callback -> must be ignored.
        vm.startPhonePairing()
        vm.pairingState.await { it is PairingUiState.Active }
        val staleSubmit = lastSubmit!!
        vm.stopPhonePairing()
        staleSubmit.invoke(
            com.jagapathi.immichtv.network.PairingSubmission(
                serverUrl = "https://immich.example.com",
                authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                apiKey = "stale-key"
            )
        )
        assertEquals("", vm.serverUrl.value)
        assertTrue(immich.requests.isEmpty())

        // Restart pairing and trigger lockout -> pairingState becomes Error(pairing_locked_out).
        vm.startPhonePairing()
        vm.pairingState.await { it is PairingUiState.Active }
        lastLockedOut!!.invoke()
        assertEquals(
            PairingUiState.Error(UiText(R.string.pairing_locked_out)),
            vm.pairingState.await { it is PairingUiState.Error }
        )
    }

    @Test
    fun `preloads saved custom headers only during unlocked reauth and never during locked PIN reset`() = runBlocking {
        val headerProfile = UserProfile(
            id = UserProfile.idFor("https://immich.local", "user-1"),
            name = "User",
            profilePictureUrl = null,
            credentials = com.jagapathi.immichtv.model.ImmichCredentials(
                serverUrl = "https://immich.local",
                accessToken = "tok",
                customHeaders = listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Secret", "top-secret"))
            ),
            email = "user@example.com",
            userId = "user-1"
        )
        immich = FakeImmich(
            handler = { error("Unexpected") },
            initialProfiles = listOf(headerProfile),
            initialActiveProfileId = headerProfile.id
        )
        val sessionManager = immich.sessionManager(tempFolder.newFolder())

        val reauthVm = AuthViewModel(
            route = Auth(
                prefillServerUrl = headerProfile.credentials.serverUrl,
                prefillEmail = headerProfile.email,
                reauthProfileId = headerProfile.id,
                isReauthenticating = true
            ),
            sessionManager = sessionManager
        )
        assertEquals(1, reauthVm.customHeaders.value.size)

        val resetPinVm = AuthViewModel(
            route = Auth(
                prefillServerUrl = headerProfile.credentials.serverUrl,
                prefillEmail = headerProfile.email,
                resetPinProfileId = headerProfile.id,
                resetPinForName = headerProfile.name
            ),
            sessionManager = sessionManager
        )
        assertTrue(resetPinVm.customHeaders.value.isEmpty())
    }

    @Test
    fun `drops preloaded reauth custom headers when switching to a different server origin`() = runBlocking {
        val headerProfile = UserProfile(
            id = UserProfile.idFor("https://photos.example.com", "user-1"),
            name = "User",
            profilePictureUrl = null,
            credentials = com.jagapathi.immichtv.model.ImmichCredentials(
                serverUrl = "https://photos.example.com",
                accessToken = "tok",
                customHeaders = listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Secret", "top-secret"))
            ),
            email = "user@example.com",
            userId = "user-1"
        )
        var capturedSecretHeader: String? = null
        immich = FakeImmich(
            handler = { request ->
                capturedSecretHeader = request.headers["CF-Access-Client-Secret"]
                when (request.url.encodedPath) {
                    "/api/users/me" -> respondJson("""{"id":"user-2","email":"u2@example.com","name":"User 2"}""")
                    else -> error("Unexpected ${request.url}")
                }
            },
            initialProfiles = listOf(headerProfile),
            initialActiveProfileId = headerProfile.id
        )
        var submitCallback: ((com.jagapathi.immichtv.network.PairingSubmission) -> Unit)? = null
        val pairingFactory = object : com.jagapathi.immichtv.network.PairingServerFactory {
            override fun start(
                prefillServerUrl: String,
                defaultAuthMethod: com.jagapathi.immichtv.model.AuthMethod,
                onSubmitted: (com.jagapathi.immichtv.network.PairingSubmission) -> Unit,
                onLockedOut: () -> Unit
            ): com.jagapathi.immichtv.network.PairingSession {
                submitCallback = onSubmitted
                return object : com.jagapathi.immichtv.network.PairingSession {
                    override val info = com.jagapathi.immichtv.network.PairingSessionInfo(
                        qrUrl = "http://192.168.1.15:9999/pair/tok",
                        manualUrl = "http://192.168.1.15:9999",
                        shortCode = "123456",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 60_000L
                    )
                    override fun close() = Unit
                }
            }
        }
        val vm = AuthViewModel(
            route = Auth(
                prefillServerUrl = headerProfile.credentials.serverUrl,
                prefillEmail = headerProfile.email,
                reauthProfileId = headerProfile.id,
                isReauthenticating = true
            ),
            sessionManager = immich.sessionManager(tempFolder.newFolder()),
            pairingServerFactory = pairingFactory
        )
        assertEquals(1, vm.customHeaders.value.size)

        // Switching URL to a different origin hides preloaded headers; returning to the original origin restores them.
        vm.onServerUrlChange("http://192.168.1.50:2283")
        assertTrue(vm.customHeaders.value.isEmpty())
        vm.onServerUrlChange("https://photos.example.com")
        assertEquals(1, vm.customHeaders.value.size)

        // Selecting a discovered LAN server on another origin clears preloaded headers.
        vm.selectDiscoveredServer(com.jagapathi.immichtv.network.DiscoveredServer("NAS", "http://192.168.1.50:2283"))
        assertTrue(vm.customHeaders.value.isEmpty())

        // Reset URL back to original origin, then pair to a DIFFERENT origin with empty customHeaders -> must NOT leak.
        vm.onServerUrlChange("https://photos.example.com")
        assertEquals(1, vm.customHeaders.value.size)
        vm.startPhonePairing()
        vm.pairingState.await { it is PairingUiState.Active }
        submitCallback!!.invoke(
            com.jagapathi.immichtv.network.PairingSubmission(
                serverUrl = "http://192.168.1.50:2283",
                authMethod = com.jagapathi.immichtv.model.AuthMethod.ApiKey,
                apiKey = "lan-key",
                customHeaders = emptyList()
            )
        )
        vm.loginSuccessProfileId.await { it != null }
        assertEquals(null, capturedSecretHeader)
        assertTrue(vm.customHeaders.value.isEmpty())
    }

    @Test
    fun `restarting discovery does not let cancelled scan clobber active state and retry pairing uses Starting state`() = runBlocking {
        val firstScanGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val secondScanGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var scanCalls = 0
        val discovery = object : com.jagapathi.immichtv.network.ServerDiscovery {
            override fun discover() = kotlinx.coroutines.flow.flow {
                val id = ++scanCalls
                if (id == 1) {
                    firstScanGate.await()
                } else {
                    secondScanGate.await()
                    emit(com.jagapathi.immichtv.network.DiscoveredServer("LAN", "http://192.168.1.20:2283"))
                }
            }
        }
        val pairingGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var pairingStarts = 0
        val pairingFactory = object : com.jagapathi.immichtv.network.PairingServerFactory {
            override fun start(
                prefillServerUrl: String,
                defaultAuthMethod: com.jagapathi.immichtv.model.AuthMethod,
                onSubmitted: (com.jagapathi.immichtv.network.PairingSubmission) -> Unit,
                onLockedOut: () -> Unit
            ): com.jagapathi.immichtv.network.PairingSession {
                pairingStarts++
                if (pairingStarts == 1) throw com.jagapathi.immichtv.network.NoLocalNetworkException()
                runBlocking { pairingGate.await() }
                return object : com.jagapathi.immichtv.network.PairingSession {
                    override val info = com.jagapathi.immichtv.network.PairingSessionInfo(
                        qrUrl = "http://192.168.1.15:9999/pair/tok",
                        manualUrl = "http://192.168.1.15:9999",
                        shortCode = "123456",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 60_000L
                    )
                    override fun close() = Unit
                }
            }
        }
        immich = FakeImmich(handler = { error("Unexpected") })
        val vm = AuthViewModel(
            route = Auth(),
            sessionManager = immich.sessionManager(tempFolder.newFolder()),
            serverDiscovery = discovery,
            pairingServerFactory = pairingFactory
        )

        vm.startDiscovery()
        assertTrue(vm.isDiscovering.value)
        // Restart immediately: cancelled run 1 must not set isDiscovering=false or discoveryCompleted=true.
        vm.startDiscovery()
        assertTrue(vm.isDiscovering.value)
        assertFalse(vm.discoveryCompleted.value)
        secondScanGate.complete(Unit)
        assertEquals(1, vm.discoveredServers.await { it.isNotEmpty() }.size)
        assertTrue(vm.discoveryCompleted.await { it })
        assertFalse(vm.isDiscovering.value)

        // Pairing error followed by retry transitions directly to Starting (never Idle), keeping dialog open.
        vm.startPhonePairing()
        assertTrue(vm.pairingState.await { it is PairingUiState.Error } is PairingUiState.Error)
        vm.startPhonePairing()
        assertEquals(PairingUiState.Starting, vm.pairingState.value)
        pairingGate.complete(Unit)
        assertTrue(vm.pairingState.await { it is PairingUiState.Active } is PairingUiState.Active)
        vm.stopPhonePairing()
    }
}
