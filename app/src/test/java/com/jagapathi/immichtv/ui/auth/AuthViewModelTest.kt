package com.jagapathi.immichtv.ui.auth

import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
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
        assertTrue(vm.errorMessage.value!!.contains("http://"))

        vm.onServerUrlChange("https://photos.example.com")
        vm.onEmailChange("not-an-email")
        vm.login()
        assertEquals("Enter a valid email address.", vm.errorMessage.value)

        vm.onEmailChange("user@example.com")
        vm.onPasswordChange("")
        vm.login()
        assertEquals("Enter your password.", vm.errorMessage.value)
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

        assertEquals("Incorrect email or password.", vm.errorMessage.await { it != null })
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
        assertEquals("Incorrect email or password.", vm.errorMessage.await { it != null })

        body = """{"message": "Password login has been disabled"}"""
        vm.login()
        assertEquals(
            "Password login is disabled on this server.",
            vm.errorMessage.await { it != "Incorrect email or password." && it != null }
        )
    }
}
