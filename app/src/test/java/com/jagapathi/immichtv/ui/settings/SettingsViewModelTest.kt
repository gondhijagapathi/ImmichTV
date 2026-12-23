package com.jagapathi.immichtv.ui.settings

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.MediaCacheManager
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.model.CustomHeader
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.CustomHeaderError
import com.jagapathi.immichtv.network.ServerDiagnosticsRunner
import com.jagapathi.immichtv.network.UpdateCheckResult
import com.jagapathi.immichtv.network.UpdateChecker
import com.jagapathi.immichtv.screensaver.ScreensaverFeedLoader
import com.jagapathi.immichtv.screensaver.ScreensaverUiState
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.util.MonotonicClock
import io.ktor.http.HttpStatusCode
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
class SettingsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeCacheManager(var sizeBytes: Long = 12_345L) : MediaCacheManager {
        var clearCalls = 0
        override suspend fun diskCacheSizeBytes(): Long = sizeBytes
        override suspend fun clearCaches() {
            clearCalls++
            sizeBytes = 0L
        }
    }

    private fun createViewModel(
        immich: FakeImmich,
        avatarDirName: String,
        cacheManager: MediaCacheManager = FakeCacheManager(),
        updateChecker: UpdateChecker = object : UpdateChecker {
            override suspend fun checkForUpdate(currentVersion: String) =
                UpdateCheckResult.UpToDate(currentVersion)
        },
        clock: MonotonicClock = MonotonicClock { 1_000L }
    ): SettingsViewModel = SettingsViewModel(
        repository = immich.repository,
        sessionManager = immich.sessionManager(tempFolder.newFolder(avatarDirName)),
        screensaverFeedLoader = ScreensaverFeedLoader(immich.apiService),
        mediaCacheManager = cacheManager,
        diagnosticsRunner = ServerDiagnosticsRunner(immich.apiService, clock),
        updateChecker = updateChecker
    )

    @Test
    fun `viewer and slideshow toggles persist expected transitions`() = runBlocking {
        val immich = FakeImmich(handler = { respondJson("[]") })
        val vm = createViewModel(immich, "avatars1")

        vm.togglePhotoQuality()
        vm.toggleAutoPlayLivePhotos()
        vm.cycleSlideshowInterval()
        vm.toggleSlideshowShuffle()
        vm.toggleSlideshowKenBurns()
        vm.toggleSlideshowCaption()
        vm.toggleSlideshowClock()

        assertEquals(PhotoQuality.Fullsize, vm.viewerPreferences.await { it.photoQuality == PhotoQuality.Fullsize }.photoQuality)
        assertFalse(vm.viewerPreferences.value.autoPlayLivePhotos)
        assertEquals(15, vm.slideshowPreferences.await { it.intervalSeconds == 15 }.intervalSeconds)
        assertTrue(vm.slideshowPreferences.value.shuffle)
        assertFalse(vm.slideshowPreferences.value.kenBurns)
        assertFalse(vm.slideshowPreferences.value.showCaption)
        assertTrue(vm.slideshowPreferences.value.showClock)
    }

    @Test
    fun `screensaver ownership, PIN opt-in guard, and cross-profile isolation are enforced`() = runBlocking {
        val alice = UserProfile(
            id = "alice",
            name = "Alice",
            profilePictureUrl = null,
            credentials = ImmichCredentials("https://immich.local", "tok-a"),
            pinHash = ProfilePin.create("1234", iterations = 1_000)
        )
        val bob = UserProfile(
            id = "bob",
            name = "Bob",
            profilePictureUrl = null,
            credentials = ImmichCredentials("https://immich.local", "tok-b")
        )
        val immich = FakeImmich(
            handler = { respondJson("[]") },
            initialProfiles = listOf(alice, bob),
            initialActiveProfileId = alice.id
        )
        val vm = createViewModel(immich, "avatars2")

        // Cannot opt into PIN bypass while screensaver is disabled.
        vm.toggleAllowScreensaverWhenPinLocked()
        assertFalse(vm.screensaverPreferences.value.allowWhenPinLocked)

        // Alice enables screensaver -> starts with allowWhenPinLocked = false, Favorites source.
        vm.toggleScreensaverForActiveProfile()
        val enabled = vm.screensaverPreferences.await { it.enabled }
        assertEquals("alice", enabled.profileId)
        assertFalse(enabled.allowWhenPinLocked)
        assertEquals(ScreensaverSource.Favorites, enabled.source)

        // Alice explicitly allows showing Favorites while PIN-locked.
        vm.toggleAllowScreensaverWhenPinLocked()
        assertTrue(vm.screensaverPreferences.await { it.allowWhenPinLocked }.allowWhenPinLocked)

        // Switch to Bob: Bob must NOT be able to widen Alice's screensaver source or alter her settings.
        immich.repository.setActiveProfile("bob")
        vm.cycleScreensaverSource()
        vm.cycleScreensaverInterval()
        vm.toggleScreensaverClock()
        vm.toggleAllowScreensaverWhenPinLocked()
        assertEquals("alice", vm.screensaverPreferences.value.profileId)
        assertEquals(ScreensaverSource.Favorites, vm.screensaverPreferences.value.source)
        assertEquals(10, vm.screensaverPreferences.value.intervalSeconds)
        assertTrue(vm.screensaverPreferences.value.showClock)
        assertTrue(vm.screensaverPreferences.value.allowWhenPinLocked)

        // Bob switches screensaver ownership to himself -> resets allowWhenPinLocked to false.
        vm.toggleScreensaverForActiveProfile()
        val bobOwned = vm.screensaverPreferences.await { it.profileId == "bob" }
        assertTrue(bobOwned.enabled)
        assertFalse(bobOwned.allowWhenPinLocked)

        // Bob can now customize his own screensaver source, and toggling again disables it.
        vm.cycleScreensaverSource()
        assertEquals(ScreensaverSource.Recent, vm.screensaverPreferences.await { it.source == ScreensaverSource.Recent }.source)

        vm.toggleScreensaverForActiveProfile()
        assertFalse(vm.screensaverPreferences.await { !it.enabled }.enabled)
    }

    @Test
    fun `startScreensaverPreview loads slides for active profile and stopScreensaverPreview clears it`() = runBlocking {
        val immich = FakeImmich(
            handler = { request ->
                when (request.url.encodedPath) {
                    "/api/timeline/buckets" -> respondJson("""[{"timeBucket":"2025-05-01","count":1}]""")
                    "/api/timeline/bucket" -> respondJson(
                        """{"id":["img-1"],"fileCreatedAt":["2025-05-10T10:00:00.000"],"localOffsetHours":[0.0],"isImage":[true],"isFavorite":[true]}"""
                    )
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            }
        )
        val vm = createViewModel(immich, "avatars3")

        vm.startScreensaverPreview()
        val playing = vm.screensaverPreview.await { it is ScreensaverUiState.Playing } as ScreensaverUiState.Playing
        assertEquals(listOf("img-1"), playing.slides.map { it.asset.id })

        vm.stopScreensaverPreview()
        assertNull(vm.screensaverPreview.value)
    }

    @Test
    fun `startScreensaverPreview reports empty message when source has no photos`() = runBlocking {
        val immich = FakeImmich(handler = { respondJson("[]") })
        val vm = createViewModel(immich, "avatars4")

        vm.startScreensaverPreview()
        val empty = vm.screensaverPreview.await { it is ScreensaverUiState.Message }
        assertEquals(ScreensaverUiState.Message(R.string.screensaver_empty_hint), empty)
    }

    @Test
    fun `manages active profile custom headers, diagnostics, cache clearing, and manual update check`() = runBlocking {
        var now = 100L
        val immich = FakeImmich(
            handler = { request ->
                when (request.url.encodedPath) {
                    "/api/server/ping" -> {
                        now += 15L
                        respondJson("""{"res":"pong"}""")
                    }
                    "/api/server/version" -> respondJson("""{"major":3,"minor":2,"patch":2}""")
                    "/api/users/me" -> respondJson("""{"id":"user-1","name":"Demo User","email":"user@example.com"}""")
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            }
        )
        val cache = FakeCacheManager(sizeBytes = 5_242_880L)
        val checker = object : UpdateChecker {
            override suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult =
                UpdateCheckResult.UpdateAvailable(
                    latestTag = "v2.5.0",
                    releaseUrl = "https://github.com/gondhijagapathi/ImmichTV/releases/tag/v2.5.0",
                    releaseNotes = "Highlights"
                )
        }
        val vm = createViewModel(
            immich = immich,
            avatarDirName = "avatars5",
            cacheManager = cache,
            updateChecker = checker,
            clock = MonotonicClock { now }
        )

        // Custom headers add/validate/remove on active profile.
        assertEquals(CustomHeaderError.ReservedName, vm.addActiveProfileCustomHeader("Authorization", "bad"))
        assertNull(vm.addActiveProfileCustomHeader("CF-Access-Client-Id", "cid-1"))
        assertEquals(
            listOf(CustomHeader("CF-Access-Client-Id", "cid-1")),
            vm.activeProfile.await { it?.credentials?.customHeaders?.isNotEmpty() == true }!!.credentials.customHeaders
        )
        vm.removeActiveProfileCustomHeader("CF-Access-Client-Id")
        assertTrue(vm.activeProfile.await { it?.credentials?.customHeaders?.isEmpty() == true }!!.credentials.customHeaders.isEmpty())

        // Diagnostics.
        vm.runConnectionDiagnostics()
        val diag = vm.diagnosticsState.await { it is DiagnosticsUiState.Completed } as DiagnosticsUiState.Completed
        assertTrue(diag.result.reachable)
        assertEquals(15L, diag.result.latencyMs)
        assertEquals("v3.2.2", diag.result.serverVersion)
        assertEquals("Demo User", diag.result.authenticatedUser)

        // Cache measurement & clear.
        vm.refreshCacheSize()
        assertEquals(5_242_880L, vm.cacheSizeBytes.await { it == 5_242_880L })
        vm.clearPhotoCache()
        assertEquals(0L, vm.cacheSizeBytes.await { it == 0L })
        assertEquals(1, cache.clearCalls)
        assertEquals(R.string.settings_cache_cleared, vm.cacheStatusRes.value)

        // Manual update check.
        assertEquals(UpdateUiState.Idle, vm.updateState.value)
        vm.checkForUpdates()
        val update = vm.updateState.await { it is UpdateUiState.Completed } as UpdateUiState.Completed
        assertTrue(update.result is UpdateCheckResult.UpdateAvailable)
        assertEquals("v2.5.0", (update.result as UpdateCheckResult.UpdateAvailable).latestTag)

        // Updating custom headers resets stale diagnostics back to Idle.
        assertNull(vm.addActiveProfileCustomHeader("X-Custom", "v1"))
        assertEquals(DiagnosticsUiState.Idle, vm.diagnosticsState.await { it is DiagnosticsUiState.Idle })
    }

    @Test
    fun `ignores duplicate diagnostics and update triggers while already running`() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var pingCalls = 0
        var updateCalls = 0
        val immich = FakeImmich(
            handler = { request ->
                when (request.url.encodedPath) {
                    "/api/server/ping" -> {
                        pingCalls++
                        gate.await()
                        respondJson("""{"res":"pong"}""")
                    }
                    "/api/server/version" -> respondJson("""{"major":3,"minor":2,"patch":2}""")
                    "/api/users/me" -> respondJson("""{"id":"user-1","name":"Demo User","email":"user@example.com"}""")
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            }
        )
        val checker = object : UpdateChecker {
            override suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult {
                updateCalls++
                gate.await()
                return UpdateCheckResult.UpToDate(currentVersion)
            }
        }
        val vm = createViewModel(immich, "avatars6", updateChecker = checker)

        vm.runConnectionDiagnostics()
        vm.runConnectionDiagnostics()
        vm.checkForUpdates()
        vm.checkForUpdates()
        assertEquals(DiagnosticsUiState.Testing, vm.diagnosticsState.value)
        assertEquals(UpdateUiState.Checking, vm.updateState.value)

        gate.complete(Unit)
        vm.diagnosticsState.await { it is DiagnosticsUiState.Completed }
        vm.updateState.await { it is UpdateUiState.Completed }
        assertEquals(1, pingCalls)
        assertEquals(1, updateCalls)
    }
}
