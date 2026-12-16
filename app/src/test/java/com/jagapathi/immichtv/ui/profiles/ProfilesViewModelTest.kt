package com.jagapathi.immichtv.ui.profiles

import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.PinVerificationResult
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileAvatarStore
import com.jagapathi.immichtv.data.ProfileSessionManager
import androidx.datastore.core.DataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.await
import com.jagapathi.immichtv.testing.respondJson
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
class ProfilesViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun twoProfiles(): Pair<UserProfile, UserProfile> {
        val alice = UserProfile("s#alice", "Alice", null, ImmichCredentials("https://s", "t1"), "alice@example.com", "alice")
        val bob = UserProfile("s#bob", "Bob", null, ImmichCredentials("https://s", "t2"), "bob@example.com", "bob")
        return alice to bob
    }

    @Test
    fun `clicking unlocked profile switches immediately and locked profile prompts PIN`() = runBlocking {
        val (alice, bob) = twoProfiles()
        val immich = FakeImmich(initialProfiles = listOf(alice, bob), initialActiveProfileId = alice.id, handler = {
            respondJson("""{"successful":true}""")
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        manager.setPin(bob.id, "1234")
        val vm = ProfilesViewModel(manager)

        val lockedBob = manager.profiles.value.first { it.id == bob.id }
        vm.onProfileClick(lockedBob)
        assertTrue(vm.dialog.value is ProfilesDialog.VerifyPin)
        assertNull(vm.event.value)

        vm.onPinSubmitted("9999")
        vm.isBusy.await { !it }
        val afterWrong = vm.dialog.value as ProfilesDialog.VerifyPin
        assertEquals(PinVerificationResult.Incorrect(4), afterWrong.error?.result)
        assertEquals(alice.id, manager.activeProfile.value?.id)

        vm.onPinSubmitted("1234")
        vm.isBusy.await { !it }
        assertEquals(ProfilesEvent.OpenProfile(bob.id), vm.event.value)
        assertEquals(bob.id, manager.activeProfile.value?.id)
        vm.consumeEvent()

        vm.onProfileClick(alice)
        vm.isBusy.await { !it }
        assertEquals(ProfilesEvent.OpenProfile(alice.id), vm.event.value)
        assertEquals(alice.id, manager.activeProfile.value?.id)
    }

    @Test
    fun `manage mode sets PIN, requires PIN to remove PIN or profile, and emits removal events`() = runBlocking {
        val (alice, bob) = twoProfiles()
        val immich = FakeImmich(initialProfiles = listOf(alice, bob), initialActiveProfileId = alice.id, handler = {
            respondJson("""{"successful":true}""")
        })
        val manager = immich.sessionManager(tempFolder.newFolder())
        val vm = ProfilesViewModel(manager)

        vm.toggleManageMode(true)
        vm.onProfileClick(alice)
        assertTrue(vm.dialog.value is ProfilesDialog.ManageActions)

        vm.onSetPinClick(alice)
        assertTrue(vm.dialog.value is ProfilesDialog.SetPin)
        vm.onNewPinConfirmed("4321")
        vm.isBusy.await { !it }
        assertNull(vm.dialog.value)
        assertTrue(manager.profiles.value.first { it.id == alice.id }.hasPin)

        // Removing PIN requires current PIN.
        val lockedAlice = manager.profiles.value.first { it.id == alice.id }
        vm.onRemovePinClick(lockedAlice)
        assertEquals(PinPurpose.RemovePin, (vm.dialog.value as ProfilesDialog.VerifyPin).purpose)
        vm.onPinSubmitted("4321")
        vm.isBusy.await { !it }
        assertNull(vm.dialog.value)
        assertFalse(manager.profiles.value.first { it.id == alice.id }.hasPin)

        // Re-lock Bob and verify removing Bob requires PIN then confirmation.
        manager.setPin(bob.id, "0000")
        val lockedBob = manager.profiles.value.first { it.id == bob.id }
        vm.onRemoveProfileClick(lockedBob)
        assertEquals(PinPurpose.RemoveProfile, (vm.dialog.value as ProfilesDialog.VerifyPin).purpose)
        vm.onPinSubmitted("0000")
        vm.isBusy.await { !it }
        assertTrue(vm.dialog.value is ProfilesDialog.ConfirmRemove)
        vm.onConfirmRemoveProfile()
        vm.isBusy.await { !it }
        assertEquals(listOf(alice.id), manager.profiles.value.map { it.id })
        assertNull(vm.event.value)

        // Removing the last (active) profile emits AllProfilesRemoved.
        vm.onRemoveProfileClick(manager.profiles.value.single())
        assertTrue(vm.dialog.value is ProfilesDialog.ConfirmRemove)
        vm.onConfirmRemoveProfile()
        vm.isBusy.await { !it }
        assertEquals(ProfilesEvent.AllProfilesRemoved, vm.event.value)
        assertTrue(manager.profiles.value.isEmpty())
    }

    @Test
    fun `removing active profile while another remains emits ActiveProfileRemoved`() = runBlocking {
        val (alice, bob) = twoProfiles()
        val immich = FakeImmich(initialProfiles = listOf(alice, bob), initialActiveProfileId = alice.id, handler = {
            respondJson("""{"successful":true}""")
        })
        val vm = ProfilesViewModel(immich.sessionManager(tempFolder.newFolder()))

        vm.onRemoveProfileClick(alice)
        vm.onConfirmRemoveProfile()
        vm.isBusy.await { !it }
        assertEquals(ProfilesEvent.ActiveProfileRemoved, vm.event.value)
        assertEquals(listOf(bob.id), vm.profiles.value.map { it.id })
        assertNull(vm.activeProfile.value)
    }

    @Test
    fun `forgot PIN emits ForgotPin event and dismisses dialog`() {
        val (alice, _) = twoProfiles()
        val immich = FakeImmich(initialProfiles = listOf(alice), initialActiveProfileId = alice.id, handler = { error("no net") })
        val vm = ProfilesViewModel(immich.sessionManager(tempFolder.newFolder()))

        vm.onForgotPin(alice)
        assertNull(vm.dialog.value)
        assertEquals(ProfilesEvent.ForgotPin(alice), vm.event.value)
    }

    @Test
    fun `storage failure while setting PIN dismisses dialog and clears busy state instead of crashing`() = runBlocking {
        val (alice, _) = twoProfiles()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val failingRepo = PreferenceRepository(
                object : DataStore<AppSettings> {
                    private val state = MutableStateFlow(AppSettings(listOf(alice), alice.id))
                    override val data: Flow<AppSettings> = state
                    override suspend fun updateData(transform: suspend (AppSettings) -> AppSettings): AppSettings {
                        throw IOException("disk full")
                    }
                },
                scope
            )
            val immich = FakeImmich(handler = { error("no net") })
            val manager = ProfileSessionManager(failingRepo, immich.apiService, ProfileAvatarStore(tempFolder.newFolder()), {}, pinIterations = 100)
            val vm = ProfilesViewModel(manager)

            vm.onSetPinClick(alice)
            vm.onNewPinConfirmed("1234")
            vm.isBusy.await { !it }
            assertNull(vm.dialog.value)
            assertFalse(vm.isBusy.value)
        } finally {
            scope.cancel()
        }
    }
}
