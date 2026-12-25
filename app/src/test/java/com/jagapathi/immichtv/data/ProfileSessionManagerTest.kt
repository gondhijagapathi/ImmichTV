package com.jagapathi.immichtv.data

import androidx.datastore.core.DataStore
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.respondJson
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileSessionManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `signIn caches avatar, clears cache only when switching profiles, and revokes replaced token`() = runBlocking {
        val avatarBytes = byteArrayOf(9, 8, 7)
        var currentUser = "u1"
        var tokenCounter = 0
        val revokedTokens = mutableListOf<String?>()

        val immich = FakeImmich(initialProfiles = emptyList(), handler = { request ->
            when {
                request.url.encodedPath == "/api/auth/login" && request.method == HttpMethod.Post -> {
                    tokenCounter++
                    respondJson("""{"accessToken":"tok-$tokenCounter","userId":"$currentUser"}""", HttpStatusCode.Created)
                }
                request.url.encodedPath == "/api/auth/logout" && request.method == HttpMethod.Post -> {
                    revokedTokens += request.headers[HttpHeaders.Authorization]
                    respondJson("""{"successful":true}""")
                }
                request.url.encodedPath == "/api/users/me" -> respondJson(
                    """{"id":"$currentUser","email":"$currentUser@example.com","name":"Name $currentUser","profileImagePath":"p.jpg"}"""
                )
                request.url.encodedPath == "/api/users/$currentUser/profile-image" -> respond(
                    avatarBytes,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "image/jpeg")
                )
                else -> error("Unexpected ${request.url}")
            }
        })
        val manager = immich.sessionManager(tempFolder.newFolder())

        val p1 = manager.signIn("https://photos.example.com", "u1@example.com", "pw")
        assertEquals(0, immich.cacheClearCount)
        assertArrayEquals(avatarBytes, manager.avatarFile(p1.id)!!.readBytes())
        assertTrue(revokedTokens.isEmpty())

        // Re-signing into the same account preserves PIN, does not clear media caches, and revokes the old token.
        manager.setPin(p1.id, "2468")
        val p1Again = manager.signIn("https://photos.example.com", "u1@example.com", "pw")
        assertEquals(0, immich.cacheClearCount)
        assertTrue(p1Again.hasPin)
        assertEquals(listOf("Bearer tok-1"), revokedTokens)

        // Signing into a second account clears media caches and keeps both profiles.
        currentUser = "u2"
        val p2 = manager.signIn("https://photos.example.com", "u2@example.com", "pw")
        assertEquals(1, immich.cacheClearCount)
        assertEquals(listOf(p1.id, p2.id), manager.profiles.value.map { it.id })
        assertEquals(p2.id, manager.activeProfile.value?.id)
    }

    @Test
    fun `resetPin rejects a different account and revokes the temporary token`() = runBlocking {
        val revoked = mutableListOf<String?>()
        val alice = UserProfile(
            id = UserProfile.idFor("https://photos.example.com", "alice"),
            name = "Alice",
            profilePictureUrl = null,
            credentials = ImmichCredentials("https://photos.example.com", "alice-tok"),
            email = "alice@example.com",
            userId = "alice"
        )
        var loginAs = "bob"
        val immich = FakeImmich(initialProfiles = listOf(alice), initialActiveProfileId = alice.id, handler = { request ->
            when (request.url.encodedPath) {
                "/api/auth/login" -> respondJson("""{"accessToken":"new-$loginAs","userId":"$loginAs"}""", HttpStatusCode.Created)
                "/api/users/me" -> respondJson("""{"id":"$loginAs","email":"$loginAs@example.com","name":"$loginAs"}""")
                "/api/auth/logout" -> {
                    revoked += request.headers[HttpHeaders.Authorization]
                    respondJson("""{"successful":true}""")
                }
                else -> error("Unexpected ${request.url}")
            }
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        manager.setPin(alice.id, "1111")

        val wrongError = runCatching {
            manager.signIn("https://photos.example.com", "bob@example.com", "pw", resetPinProfileId = alice.id)
        }.exceptionOrNull()
        assertTrue(wrongError is WrongResetAccountException)
        assertEquals(listOf("Bearer new-bob"), revoked)
        assertEquals(1, manager.profiles.value.size)
        assertTrue(manager.profiles.value.single().hasPin)

        // Signing in as Alice clears her PIN.
        loginAs = "alice"
        val reset = manager.signIn("https://photos.example.com", "alice@example.com", "pw", resetPinProfileId = alice.id)
        assertFalse(reset.hasPin)
    }

    @Test
    fun `switchToProfile clears cache only across distinct profiles`() = runBlocking {
        val p1 = UserProfile("a", "A", null, ImmichCredentials("https://s", "t1"))
        val p2 = UserProfile("b", "B", null, ImmichCredentials("https://s", "t2"))
        val immich = FakeImmich(initialProfiles = listOf(p1, p2), initialActiveProfileId = "a", handler = { error("no net") })
        val manager = immich.sessionManager(tempFolder.newFolder())

        assertTrue(manager.switchToProfile("a"))
        assertEquals(0, immich.cacheClearCount)

        var activeDuringCacheClear: String? = null
        val orderedManager = ProfileSessionManager(
            repository = immich.repository,
            apiService = immich.apiService,
            avatarStore = ProfileAvatarStore(tempFolder.newFolder()),
            clearMediaCaches = {
                activeDuringCacheClear = immich.repository.activeProfile.value?.id
                immich.cacheClearCount++
            }
        )
        assertTrue(orderedManager.switchToProfile("b"))
        assertEquals("a", activeDuringCacheClear)
        assertEquals(1, immich.cacheClearCount)
        assertEquals("b", orderedManager.activeProfile.value?.id)

        assertFalse(orderedManager.switchToProfile("missing"))
        assertEquals(1, immich.cacheClearCount)
    }

    @Test
    fun `signOutProfile revokes best-effort, deletes avatar, and clears cache only for active profile`() = runBlocking {
        val p1 = UserProfile("a", "A", null, ImmichCredentials("https://s", "t1"))
        val p2 = UserProfile("b", "B", null, ImmichCredentials("https://s", "t2"))
        val avatarDir = tempFolder.newFolder()
        val immich = FakeImmich(initialProfiles = listOf(p1, p2), initialActiveProfileId = "a", handler = {
            respondJson("{}", HttpStatusCode.InternalServerError)
        })
        val store = ProfileAvatarStore(avatarDir)
        store.save("a", byteArrayOf(1))
        store.save("b", byteArrayOf(2))
        val manager = ProfileSessionManager(immich.repository, immich.apiService, store, { immich.cacheClearCount++ })

        // Removing inactive profile keeps active profile and does not clear media caches.
        assertTrue(manager.signOutProfile("b"))
        assertEquals("a", manager.activeProfile.value?.id)
        assertEquals(0, immich.cacheClearCount)
        assertNull(manager.avatarFile("b"))
        assertNotNull(manager.avatarFile("a"))

        // Removing active last profile clears media caches and returns false.
        assertFalse(manager.signOutProfile("a"))
        assertNull(manager.activeProfile.value)
        assertEquals(1, immich.cacheClearCount)
        assertNull(manager.avatarFile("a"))
    }

    @Test
    fun `verifyPin enforces lockout after five wrong attempts and resets after cooldown or success`() = runBlocking {
        val immich = FakeImmich(handler = { error("no net") })
        val manager = immich.sessionManager(tempFolder.newFolder())
        val id = immich.profile.id
        manager.setPin(id, "5678")

        for (expectedRemaining in listOf(4, 3, 2, 1)) {
            assertEquals(PinVerificationResult.Incorrect(expectedRemaining), manager.verifyPin(id, "0000"))
        }
        assertEquals(PinVerificationResult.LockedOut(30), manager.verifyPin(id, "0000"))

        // Even the right PIN is blocked until lockout expires.
        immich.nowMillis += 10_000L
        assertEquals(PinVerificationResult.LockedOut(20), manager.verifyPin(id, "5678"))
        assertEquals(20, manager.lockoutRemainingSeconds(id))

        immich.nowMillis += 20_000L
        assertEquals(0, manager.lockoutRemainingSeconds(id))
        assertEquals(PinVerificationResult.Verified, manager.verifyPin(id, "5678"))
    }

    @Test
    fun `pruneOrphanedAvatars waits until repository has finished loading`() = runBlocking {
        val avatarDir = tempFolder.newFolder()
        val store = ProfileAvatarStore(avatarDir)
        store.save("keep", byteArrayOf(7, 8, 9))
        val gate = CompletableDeferred<AppSettings>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val unloadedRepo = PreferenceRepository(
                object : DataStore<AppSettings> {
                    override val data: Flow<AppSettings> = flow { emit(gate.await()) }
                    override suspend fun updateData(transform: suspend (AppSettings) -> AppSettings): AppSettings =
                        transform(AppSettings())
                },
                scope
            )
            val immich = FakeImmich(handler = { error("no net") })
            val manager = ProfileSessionManager(unloadedRepo, immich.apiService, store, {})

            assertFalse(unloadedRepo.isLoaded.value)
            manager.pruneOrphanedAvatars()
            assertTrue(store.hasFile("keep"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `refreshProfile does not write avatar back after profile is signed out`() = runBlocking {
        val downloadStarted = CompletableDeferred<Unit>()
        val allowDownloadFinish = CompletableDeferred<Unit>()
        val immich = FakeImmich(handler = { request ->
            when (request.url.encodedPath) {
                "/api/users/me" -> respondJson("""{"id":"user-1","name":"User","profileImagePath":"p.jpg"}""")
                "/api/users/user-1/profile-image" -> {
                    downloadStarted.complete(Unit)
                    allowDownloadFinish.await()
                    respond(byteArrayOf(1, 2, 3), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                }
                "/api/auth/logout" -> respondJson("""{"successful":true}""")
                else -> error("Unexpected ${request.url}")
            }
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        val refreshJob = launch { manager.refreshProfile(immich.profile.id) }
        downloadStarted.await()

        assertFalse(manager.signOutProfile(immich.profile.id))
        allowDownloadFinish.complete(Unit)
        refreshJob.join()

        assertNull(manager.avatarFile(immich.profile.id))
    }

    @Test
    fun `signOutProfile deletes local profile and clears cache even if revocation is cancelled`() = runBlocking {
        val revokeStarted = CompletableDeferred<Unit>()
        val immich = FakeImmich(handler = { request ->
            if (request.url.encodedPath == "/api/auth/logout") {
                revokeStarted.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
            error("Unexpected ${request.url}")
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        val job = launch { manager.signOutProfile(immich.profile.id) }
        revokeStarted.await()
        job.cancel()
        job.join()

        assertTrue(manager.profiles.value.isEmpty())
        assertNull(manager.activeProfile.value)
        assertEquals(1, immich.cacheClearCount)
    }

    @Test
    fun `signInWithApiKey persists API key and custom headers and skips logout endpoint on sign-out`() = runBlocking {
        var logoutCalled = false
        val immich = FakeImmich(initialProfiles = emptyList(), handler = { request ->
            assertEquals("cid-1", request.headers["CF-Access-Client-Id"])
            when (request.url.encodedPath) {
                "/api/users/me" -> {
                    assertEquals("my-api-key", request.headers[com.jagapathi.immichtv.network.AuthInterceptor.API_KEY_HEADER])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    respondJson("""{"id":"u9","email":"oidc@example.com","name":"OIDC User","profileImagePath":"p.jpg"}""")
                }
                "/api/users/u9/profile-image" -> {
                    assertEquals("my-api-key", request.headers[com.jagapathi.immichtv.network.AuthInterceptor.API_KEY_HEADER])
                    respond(byteArrayOf(4, 5, 6), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                }
                "/api/auth/logout" -> {
                    logoutCalled = true
                    respondJson("""{"successful":true}""")
                }
                else -> error("Unexpected ${request.url}")
            }
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        val headers = listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid-1"))

        val saved = manager.signInWithApiKey("https://photos.example.com", "my-api-key", headers)
        assertEquals(com.jagapathi.immichtv.model.AuthMethod.ApiKey, saved.credentials.authMethod)
        assertEquals(headers, saved.credentials.customHeaders)
        assertArrayEquals(byteArrayOf(4, 5, 6), manager.avatarFile(saved.id)!!.readBytes())

        // Update custom headers on active profile.
        val updatedHeaders = listOf(
            com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid-2"),
            com.jagapathi.immichtv.model.CustomHeader("Authorization", "should-be-filtered")
        )
        assertTrue(manager.updateCustomHeaders(saved.id, updatedHeaders))
        assertEquals(
            listOf(com.jagapathi.immichtv.model.CustomHeader("CF-Access-Client-Id", "cid-2")),
            manager.activeProfile.value?.credentials?.customHeaders
        )

        // Signing out an API key profile clears local state without calling /api/auth/logout.
        assertFalse(manager.signOutProfile(saved.id))
        assertFalse(logoutCalled)
        assertTrue(manager.profiles.value.isEmpty())
    }
}
