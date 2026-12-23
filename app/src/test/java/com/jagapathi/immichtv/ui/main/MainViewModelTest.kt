package com.jagapathi.immichtv.ui.main

import com.jagapathi.immichtv.testing.FakeImmich
import com.jagapathi.immichtv.testing.respondJson
import com.jagapathi.immichtv.util.MonotonicClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var nowMillis = 1_000L

    @Before
    fun setUp() {
        nowMillis = 1_000L
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `refreshes active profile on init, skips while fresh, and refreshes again when stale`() = runBlocking {
        var name = "Asha"
        val immich = FakeImmich(handler = { request ->
            when (request.url.encodedPath) {
                "/api/users/me" -> respondJson("""{"id": "user-1", "email": "user@example.com", "name": "$name"}""")
                else -> error("Unexpected ${request.url}")
            }
        })
        val viewModel = MainViewModel(immich.sessionManager(tempFolder.newFolder()), MonotonicClock { nowMillis })
        viewModel.activeProfileRefreshJob?.join()

        assertEquals(1, immich.requests.count { it.url.encodedPath == "/api/users/me" })
        assertEquals("Asha", immich.repository.activeProfile.value?.name)

        // Fresh: skipped.
        nowMillis += MonotonicClock.STALE_REFRESH_MILLIS - 1L
        viewModel.refreshActiveProfileIfStale()
        viewModel.activeProfileRefreshJob?.join()
        assertEquals(1, immich.requests.count { it.url.encodedPath == "/api/users/me" })

        // Stale: refreshes profile metadata.
        name = "Asha Updated"
        nowMillis += 1L
        viewModel.refreshActiveProfileIfStale()
        viewModel.activeProfileRefreshJob?.join()
        assertEquals(2, immich.requests.count { it.url.encodedPath == "/api/users/me" })
        assertEquals("Asha Updated", immich.repository.activeProfile.value?.name)

        // Explicit manual refresh runs immediately even when fresh.
        name = "Asha Manual"
        viewModel.refreshActiveProfile()
        viewModel.activeProfileRefreshJob?.join()
        assertEquals(3, immich.requests.count { it.url.encodedPath == "/api/users/me" })
        assertEquals("Asha Manual", immich.repository.activeProfile.value?.name)
    }

    @Test
    fun `refreshActiveProfileIfStale recovers if activeProfile was absent at init`() = runBlocking {
        val immich = FakeImmich(
            handler = { respondJson("""{"id": "user-1", "email": "user@example.com", "name": "Recovered"}""") },
            initialProfiles = emptyList(),
            initialActiveProfileId = null
        )
        val viewModel = MainViewModel(immich.sessionManager(tempFolder.newFolder()), MonotonicClock { nowMillis })
        assertEquals(0, immich.requests.size)

        immich.repository.saveProfile(immich.profile, setActive = true)
        viewModel.refreshActiveProfileIfStale()
        viewModel.activeProfileRefreshJob?.join()

        assertEquals(1, immich.requests.count { it.url.encodedPath == "/api/users/me" })
        assertEquals("Recovered", immich.repository.activeProfile.value?.name)
    }
}
