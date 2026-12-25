package com.jagapathi.immichtv.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.FileStorage
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.ProfilePin
import com.jagapathi.immichtv.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class PreferenceRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val key = newKey()
    private lateinit var scope: CoroutineScope
    private lateinit var repository: PreferenceRepository

    private val settingsFile get() = File(tempFolder.root, "app_settings")

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** Opens the settings file the same way the app does, but with a software key. */
    private fun open(key: SecretKey = this.key): PreferenceRepository {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = DataStore.Builder(
            storage = FileStorage(
                serializer = AppSettingsSerializer(AesGcmCipher(keyProvider = { key })),
                produceFile = { settingsFile }
            ),
            context = scope.coroutineContext
        )
            .setCorruptionHandler(ReplaceFileCorruptionHandler { AppSettings() })
            .build()
        return PreferenceRepository(dataStore, scope)
    }

    /** Simulates an app restart: closes the DataStore and reads the file again. */
    private suspend fun restart(key: SecretKey = this.key): PreferenceRepository {
        scope.coroutineContext.job.cancelAndJoin()
        return open(key)
    }

    /** Stops the active DataStore before overwriting [settingsFile] so background reads can't race with writes. */
    private suspend fun replaceSettingsFileAndRestart(
        bytes: ByteArray,
        key: SecretKey = this.key
    ): PreferenceRepository {
        scope.coroutineContext.job.cancelAndJoin()
        settingsFile.writeBytes(bytes)
        return open(key)
    }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withTimeout(5_000) { first(predicate) }

    @Before
    fun setUp() {
        repository = open()
    }

    @After
    fun tearDown() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `saveProfile persists encrypted and survives a restart`() = runBlocking {
        val profile = UserProfile(
            id = "test_user",
            name = "Test User",
            profilePictureUrl = "http://example.com/pic.jpg",
            credentials = ImmichCredentials("http://immich.local", "session_token_123")
        )

        repository.saveProfile(profile)
        assertEquals(profile, repository.activeProfile.await { it != null })

        val restarted = restart()
        assertEquals(profile, restarted.activeProfile.await { it != null })
        assertEquals("http://immich.local", restarted.baseUrl)
        assertEquals("session_token_123", restarted.accessToken)

        val onDisk = settingsFile.readBytes().decodeToString()
        assertFalse("Session token must not be stored in plain text", onDisk.contains("session_token_123"))
        assertFalse(onDisk.contains("Test User"))
    }

    @Test
    fun `saveMultipleProfiles and switch should work`() = runBlocking {
        val p1 = UserProfile("u1", "User 1", null, ImmichCredentials("url1", "key1"))
        val p2 = UserProfile("u2", "User 2", null, ImmichCredentials("url2", "key2"))

        repository.saveProfile(p1)
        repository.saveProfile(p2)

        assertEquals(2, repository.getAllProfiles().size)
        assertEquals("u1", repository.activeProfile.await { it != null }?.id)

        repository.setActiveProfile("u2")
        assertEquals("u2", repository.activeProfile.await { it?.id == "u2" }?.id)
        assertEquals("key2", repository.accessToken)
    }

    @Test
    fun `deleteProfile should remove profile and update active if needed`() = runBlocking {
        val p1 = UserProfile("u1", "User 1", null, ImmichCredentials("url1", "key1"))
        repository.saveProfile(p1)
        repository.activeProfile.await { it != null }

        repository.deleteProfile("u1")

        assertEquals(0, repository.getAllProfiles().size)
        assertNull(repository.activeProfile.await { it == null })
        assertNull(repository.accessToken)
    }

    @Test
    fun `theme defaults to System and persists`() = runBlocking {
        repository.settings.await { it != null }
        assertEquals(AppTheme.System, repository.theme.value)

        repository.setTheme(AppTheme.Dark)

        assertEquals(AppTheme.Dark, restart().theme.await { it == AppTheme.Dark })
    }

    @Test
    fun `settings that can't be decrypted are reset instead of crashing`() = runBlocking {
        repository.saveProfile(UserProfile("u1", "User 1", null, ImmichCredentials("url1", "key1")))
        repository.setTheme(AppTheme.Light)

        // Same file, different key: what happens if the Keystore key is lost.
        val restarted = restart(newKey())
        val settings = restarted.settings.await { it != null }

        assertEquals(AppSettings(), settings)
        assertNull(restarted.activeProfile.value)
    }

    @Test
    fun `saveProfile with setActive activates immediately and clearCredentials resets active`() = runBlocking {
        val p1 = UserProfile("u1", "User 1", null, ImmichCredentials("url1", "key1"))
        val p2 = UserProfile("u2", "User 2", null, ImmichCredentials("url2", "key2"))

        repository.saveProfile(p1)
        repository.saveProfile(p2, setActive = true)
        assertEquals("u2", repository.activeProfile.await { it?.id == "u2" }?.id)

        repository.clearCredentials()
        assertNull(repository.activeProfile.await { it == null })
        assertEquals(listOf("u1"), repository.getAllProfiles().map { it.id })
    }

    @Test
    fun `cipher resets an invalidated key on encrypt and rejects short messages`() {
        var resets = 0
        var activeKey: SecretKey = object : SecretKey {
            override fun getAlgorithm() = "AES"
            override fun getFormat() = "RAW"
            // Invalid AES key length (1 byte) forces Cipher.init to throw InvalidKeyException.
            override fun getEncoded() = byteArrayOf(0)
        }
        val cipher = AesGcmCipher(
            keyProvider = { activeKey },
            resetKey = {
                resets++
                activeKey = newKey()
            }
        )

        val encrypted = cipher.encrypt("hello".encodeToByteArray())
        assertEquals(1, resets)
        assertEquals("hello", cipher.decrypt(encrypted).decodeToString())
        assertTrue(runCatching { cipher.decrypt(byteArrayOf(1, 2, 3)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `legacy api-key settings reset cleanly on upgrade`() = runBlocking {
        val legacyJson = """{"profiles":[{"id":"u1","name":"User","profilePictureUrl":null,""" +
            """"credentials":{"serverUrl":"http://immich.local","apiKey":"old-key"}}],""" +
            """"activeProfileId":"u1","theme":"Dark"}"""
        val cipher = AesGcmCipher(keyProvider = { key })
        val restarted = replaceSettingsFileAndRestart(cipher.encrypt(legacyJson.encodeToByteArray()))
        assertEquals(AppSettings(), restarted.settings.await { it != null })
        assertNull(restarted.activeProfile.value)
    }

    @Test
    fun `writes publish profiles and activeProfile synchronously and separate servers with same userId`() = runBlocking {
        val s1 = UserProfile(UserProfile.idFor("https://a.example.com", "same"), "Alice", null, ImmichCredentials("https://a.example.com", "t1"), userId = "same")
        val s2 = UserProfile(UserProfile.idFor("https://b.example.com", "same"), "Alice Backup", null, ImmichCredentials("https://b.example.com", "t2"), userId = "same")

        repository.saveProfile(s1, setActive = true)
        assertEquals(listOf(s1), repository.profiles.value)
        assertEquals(s1, repository.activeProfile.value)
        assertEquals(ImmichCredentials("https://a.example.com", "t1"), repository.credentials)

        repository.saveProfile(s2, setActive = true)
        assertEquals(2, repository.profiles.value.size)
        assertEquals(s2.id, repository.activeProfile.value?.id)
        assertEquals("t2", repository.accessToken)
    }

    @Test
    fun `re-saving upgrades legacy profile ID and preserves or clears PIN`() = runBlocking {
        val pin = ProfilePin.create("4321", iterations = 100)
        val legacy = UserProfile(
            id = "u1",
            name = "Asha",
            profilePictureUrl = null,
            credentials = ImmichCredentials("https://photos.example.com/", "old-token"),
            pinHash = pin
        )
        repository.saveProfile(legacy, setActive = true)

        val scoped = UserProfile(
            id = UserProfile.idFor("https://photos.example.com", "u1"),
            name = "Asha Updated",
            profilePictureUrl = null,
            credentials = ImmichCredentials("https://photos.example.com", "new-token"),
            email = "asha@example.com",
            userId = "u1"
        )
        val replaced = repository.saveProfile(scoped, setActive = true, preserveExistingPin = true)
        assertEquals(legacy, replaced)
        assertEquals(1, repository.profiles.value.size)
        assertEquals(scoped.id, repository.activeProfile.value?.id)
        assertTrue(repository.activeProfile.value!!.pinHash!!.verify("4321"))

        repository.saveProfile(scoped.copy(credentials = ImmichCredentials("https://photos.example.com", "tok-3")), setActive = true, preserveExistingPin = false)
        assertNull(repository.activeProfile.value?.pinHash)
    }

    @Test
    fun `updateProfileIfSameToken never resurrects removed profiles or overwrites newer tokens`() = runBlocking {
        val p1 = UserProfile("id1", "Old", null, ImmichCredentials("https://a.example.com", "tok1"))
        repository.saveProfile(p1, setActive = true)

        assertNull(repository.updateProfileIfSameToken("id1", "wrong-tok") { it.copy(name = "Bad") })
        assertEquals("Old", repository.activeProfile.value?.name)

        repository.updateProfileIfSameToken("id1", "tok1") { it.copy(name = "New") }
        assertEquals("New", repository.activeProfile.value?.name)

        repository.deleteProfile("id1")
        assertNull(repository.updateProfileIfSameToken("id1", "tok1") { it.copy(name = "Zombie") })
        assertTrue(repository.profiles.value.isEmpty())
    }

    @Test
    fun `settings written before multi-profile fields deserialize cleanly`() = runBlocking {
        val priorJson = """{"profiles":[{"id":"u1","name":"User","profilePictureUrl":null,""" +
            """"credentials":{"serverUrl":"http://immich.local","accessToken":"tok-1"}}],""" +
            """"activeProfileId":"u1","theme":"Dark"}"""
        val restarted = replaceSettingsFileAndRestart(
            AesGcmCipher(keyProvider = { key }).encrypt(priorJson.encodeToByteArray())
        )
        val profile = restarted.activeProfile.await { it != null }!!
        assertEquals("u1", profile.id)
        assertEquals("u1", profile.immichUserId)
        assertNull(profile.email)
        assertFalse(profile.hasPin)
    }

    @Test
    fun `cipher resets an unrecoverable key on encrypt`() {
        var resets = 0
        var broken = true
        val cipher = AesGcmCipher(
            keyProvider = { if (broken) throw UnrecoverableKeyException("corrupt") else newKey() },
            resetKey = {
                resets++
                broken = false
            }
        )

        val encrypted = cipher.encrypt("ok".encodeToByteArray())
        assertEquals(1, resets)
        assertEquals("ok", cipher.decrypt(encrypted).decodeToString())
    }

    @Test
    fun `deleteProfile returns whether it removed the active profile`() = runBlocking {
        val p1 = UserProfile("u1", "User 1", null, ImmichCredentials("url1", "key1"))
        val p2 = UserProfile("u2", "User 2", null, ImmichCredentials("url2", "key2"))
        repository.saveProfile(p1, setActive = true)
        repository.saveProfile(p2)

        assertFalse(repository.deleteProfile("u2"))
        assertTrue(repository.deleteProfile("u1"))
        assertFalse(repository.deleteProfile("missing"))
    }

    @Test
    fun `isLoaded and settings become visible only after derived flows are populated`() = runBlocking {
        val profile = UserProfile("u1", "User 1", null, ImmichCredentials("http://immich.local", "tok"))
        repository.saveProfile(profile, setActive = true)
        repository.setTheme(AppTheme.Dark)

        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        scope.coroutineContext.job.cancelAndJoin()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = DataStore.Builder(
            storage = FileStorage(
                serializer = AppSettingsSerializer(AesGcmCipher(keyProvider = { key })),
                produceFile = { settingsFile }
            ),
            context = scope.coroutineContext
        )
            .setCorruptionHandler(ReplaceFileCorruptionHandler { AppSettings() })
            .build()
        val repo = PreferenceRepository(dataStore, scope)
        val ready = launch(Dispatchers.Unconfined) {
            repo.isLoaded.first { it }
            assertEquals(listOf(profile), repo.profiles.value)
            assertEquals(profile, repo.activeProfile.value)
            assertEquals(AppTheme.Dark, repo.theme.value)
            assertNotNull(repo.settings.value)
            order += "loaded"
        }
        withTimeout(5_000) { ready.join() }
        assertEquals(listOf("loaded"), order)
    }

    @Test
    fun `viewer, slideshow, and screensaver preferences persist and enforce PIN and profile deletion safety`() = runBlocking {
        val p1 = UserProfile("u1", "Alice", null, ImmichCredentials("https://a.local", "tok-a"))
        val p2 = UserProfile("u2", "Bob", null, ImmichCredentials("https://b.local", "tok-b"))
        repository.saveProfile(p1, setActive = true)
        repository.saveProfile(p2)

        repository.updateViewerPreferences { it.copy(photoQuality = PhotoQuality.Fullsize, autoPlayLivePhotos = false) }
        repository.updateSlideshowPreferences { it.copy(intervalSeconds = 27, shuffle = true, showClock = true) }
        repository.updateScreensaverPreferences {
            it.copy(
                enabled = true,
                profileId = p1.id,
                source = ScreensaverSource.Recent,
                intervalSeconds = 12
            )
        }
        repository.updateScreensaverPreferences { it.copy(allowWhenPinLocked = true) }

        // Intervals snap to SupportedIntervals (27 -> 30, 12 -> 10).
        assertEquals(PhotoQuality.Fullsize, repository.viewerPreferences.value.photoQuality)
        assertFalse(repository.viewerPreferences.value.autoPlayLivePhotos)
        assertEquals(30, repository.slideshowPreferences.value.intervalSeconds)
        assertTrue(repository.slideshowPreferences.value.shuffle)
        assertTrue(repository.screensaverPreferences.value.enabled)
        assertEquals(p1.id, repository.screensaverPreferences.value.profileId)
        assertEquals(10, repository.screensaverPreferences.value.intervalSeconds)
        assertTrue(repository.screensaverPreferences.value.allowWhenPinLocked)

        // Setting a PIN on the screensaver's bound profile immediately revokes allowWhenPinLocked.
        repository.setProfilePin(p1.id, ProfilePin.create("1234", iterations = 1_000))
        assertFalse(repository.screensaverPreferences.value.allowWhenPinLocked)
        assertTrue(repository.screensaverPreferences.value.enabled)

        // Preferences survive restart.
        val restarted = restart()
        restarted.isLoaded.await { it }
        assertEquals(PhotoQuality.Fullsize, restarted.viewerPreferences.value.photoQuality)
        assertEquals(30, restarted.slideshowPreferences.value.intervalSeconds)
        assertEquals(ScreensaverSource.Recent, restarted.screensaverPreferences.value.source)
        assertFalse(restarted.screensaverPreferences.value.allowWhenPinLocked)

        // Deleting the bound profile disables and clears the screensaver binding.
        restarted.deleteProfile(p1.id)
        assertFalse(restarted.screensaverPreferences.value.enabled)
        assertNull(restarted.screensaverPreferences.value.profileId)
        assertFalse(restarted.screensaverPreferences.value.allowWhenPinLocked)
    }

    @Test
    fun `screensaver rejects missing profile, resets PIN bypass on profile switch, and survives legacy upgrades`() = runBlocking {
        val p1 = UserProfile("u1", "Alice", null, ImmichCredentials("https://a.local", "tok-a"), userId = "immich-1")
        val p2 = UserProfile("u2", "Bob", null, ImmichCredentials("https://b.local", "tok-b"), userId = "immich-2")
        repository.saveProfile(p1, setActive = true)
        repository.saveProfile(p2)

        // Missing or null profileId forces enabled = false and allowWhenPinLocked = false.
        repository.updateScreensaverPreferences { it.copy(enabled = true, profileId = "missing", allowWhenPinLocked = true) }
        assertFalse(repository.screensaverPreferences.value.enabled)
        assertNull(repository.screensaverPreferences.value.profileId)
        assertFalse(repository.screensaverPreferences.value.allowWhenPinLocked)

        // Initial profile binding starts with allowWhenPinLocked = false; explicit opt-in enables it;
        // switching screensaver profileId revokes allowWhenPinLocked immediately.
        repository.updateScreensaverPreferences { it.copy(enabled = true, profileId = p1.id, allowWhenPinLocked = true) }
        assertFalse(repository.screensaverPreferences.value.allowWhenPinLocked)
        repository.updateScreensaverPreferences { it.copy(allowWhenPinLocked = true) }
        assertTrue(repository.screensaverPreferences.value.allowWhenPinLocked)
        repository.updateScreensaverPreferences { it.copy(enabled = true, profileId = p2.id, allowWhenPinLocked = true) }
        assertEquals(p2.id, repository.screensaverPreferences.value.profileId)
        assertFalse(repository.screensaverPreferences.value.allowWhenPinLocked)

        // clearCredentials() removes active p1 without touching p2's screensaver binding.
        repository.clearCredentials()
        assertTrue(repository.screensaverPreferences.value.enabled)
        assertEquals(p2.id, repository.screensaverPreferences.value.profileId)

        // Legacy profile ID upgrade migrates screensaver.profileId to the new canonical ID.
        val upgradedP2 = p2.copy(id = UserProfile.idFor("https://b.local", "immich-2"))
        repository.saveProfile(upgradedP2, setActive = true)
        assertEquals(upgradedP2.id, repository.screensaverPreferences.value.profileId)

        // clearCredentials() on the bound profile clears its screensaver binding.
        repository.clearCredentials()
        assertFalse(repository.screensaverPreferences.value.enabled)
        assertNull(repository.screensaverPreferences.value.profileId)
    }

    @Test
    fun `pre-PR encrypted AppSettings JSON upgrades with safe viewer, slideshow, and screensaver defaults`() = runBlocking {
        val cipher = AesGcmCipher(keyProvider = { key })
        val legacyJson = """{"profiles":[],"activeProfileId":null,"theme":"Dark"}"""
        val upgraded = replaceSettingsFileAndRestart(cipher.encrypt(legacyJson.encodeToByteArray()))
        upgraded.isLoaded.await { it }
        assertEquals(AppTheme.Dark, upgraded.theme.value)
        assertEquals(PhotoQuality.Preview, upgraded.viewerPreferences.value.photoQuality)
        assertTrue(upgraded.viewerPreferences.value.autoPlayLivePhotos)
        assertEquals(SlideshowPreferences.DEFAULT_INTERVAL_SECONDS, upgraded.slideshowPreferences.value.intervalSeconds)
        assertFalse(upgraded.screensaverPreferences.value.enabled)
        assertFalse(upgraded.screensaverPreferences.value.allowWhenPinLocked)
    }
}
