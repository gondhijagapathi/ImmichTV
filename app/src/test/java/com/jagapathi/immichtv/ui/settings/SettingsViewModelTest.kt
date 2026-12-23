package com.jagapathi.immichtv.ui.settings

import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.screensaver.ScreensaverFeedLoader
import com.jagapathi.immichtv.screensaver.ScreensaverUiState
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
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

    @Test
    fun `viewer and slideshow toggles persist expected transitions`() = runBlocking {
        val immich = FakeImmich(handler = { respondJson("[]") })
        val session = immich.sessionManager(tempFolder.newFolder("avatars1"))
        val vm = SettingsViewModel(immich.repository, session, ScreensaverFeedLoader(immich.apiService))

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
        val session = immich.sessionManager(tempFolder.newFolder("avatars2"))
        val vm = SettingsViewModel(immich.repository, session, ScreensaverFeedLoader(immich.apiService))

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
        val session = immich.sessionManager(tempFolder.newFolder("avatars3"))
        val vm = SettingsViewModel(immich.repository, session, ScreensaverFeedLoader(immich.apiService))

        vm.startScreensaverPreview()
        val playing = vm.screensaverPreview.await { it is ScreensaverUiState.Playing } as ScreensaverUiState.Playing
        assertEquals(listOf("img-1"), playing.slides.map { it.asset.id })

        vm.stopScreensaverPreview()
        assertNull(vm.screensaverPreview.value)
    }

    @Test
    fun `startScreensaverPreview reports empty message when source has no photos`() = runBlocking {
        val immich = FakeImmich(handler = { respondJson("[]") })
        val session = immich.sessionManager(tempFolder.newFolder("avatars4"))
        val vm = SettingsViewModel(immich.repository, session, ScreensaverFeedLoader(immich.apiService))

        vm.startScreensaverPreview()
        val empty = vm.screensaverPreview.await { it is ScreensaverUiState.Message }
        assertEquals(ScreensaverUiState.Message(R.string.screensaver_empty_hint), empty)
    }
}
