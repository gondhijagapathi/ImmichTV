package com.jagapathi.immichtv.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.datastore.core.DataStore
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.AppTheme
import com.jagapathi.immichtv.data.MediaCacheManager
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileAvatarStore
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.data.ViewerPreferences
import com.jagapathi.immichtv.model.AuthMethod
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.AuthInterceptor
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.PairingServerFactory
import com.jagapathi.immichtv.network.PairingSession
import com.jagapathi.immichtv.network.PairingSessionInfo
import com.jagapathi.immichtv.network.PairingSubmission
import com.jagapathi.immichtv.network.ServerDiagnosticsRunner
import com.jagapathi.immichtv.network.UpdateCheckResult
import com.jagapathi.immichtv.network.UpdateChecker
import com.jagapathi.immichtv.screensaver.ScreensaverFeedLoader
import com.jagapathi.immichtv.ui.albums.AlbumsScreen
import com.jagapathi.immichtv.ui.albums.AlbumsUiState
import com.jagapathi.immichtv.ui.albums.AlbumsViewModel
import com.jagapathi.immichtv.ui.auth.AuthScreen
import com.jagapathi.immichtv.ui.auth.AuthViewModel
import com.jagapathi.immichtv.ui.main.components.MainNavItem
import com.jagapathi.immichtv.ui.main.components.TopNavigationBar
import com.jagapathi.immichtv.ui.navigation.Auth
import com.jagapathi.immichtv.ui.people.PeopleScreen
import com.jagapathi.immichtv.ui.people.PeopleUiState
import com.jagapathi.immichtv.ui.people.PeopleViewModel
import com.jagapathi.immichtv.ui.search.PlacesUiState
import com.jagapathi.immichtv.ui.search.SearchScreen
import com.jagapathi.immichtv.ui.search.SearchViewModel
import com.jagapathi.immichtv.ui.settings.SettingsScreen
import com.jagapathi.immichtv.ui.settings.SettingsViewModel
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import com.jagapathi.immichtv.ui.timeline.AssetPosition
import com.jagapathi.immichtv.ui.timeline.AssetViewer
import com.jagapathi.immichtv.ui.timeline.HomeTimelineScreen
import com.jagapathi.immichtv.ui.timeline.MemoriesViewModel
import com.jagapathi.immichtv.ui.timeline.TimelineAsset
import com.jagapathi.immichtv.ui.timeline.TimelineLayout
import com.jagapathi.immichtv.ui.timeline.TimelineUiState
import com.jagapathi.immichtv.ui.timeline.TimelineViewModel
import com.jagapathi.immichtv.ui.timeline.rememberTimelineDateFormats
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
import com.jagapathi.immichtv.util.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Opt-in Robolectric Native Graphics generator for the README screenshots in `docs/screenshots/`.
 *
 * Skipped during normal `./gradlew testDebugUnitTest` runs. Run via `./tools/update-screenshots.sh`
 * (or pass `-Dimmichtv.generateScreenshots=true` while `tools/mock-immich-server/mock_immich_server.py`
 * is running with the demo photos and `--seed 16`).
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class, ExperimentalTvMaterial3Api::class, DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class ReadmeScreenshotGenerator {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var outputDir: File
    private lateinit var serverUrl: String
    private lateinit var repository: PreferenceRepository
    private lateinit var apiService: ImmichApiService
    private lateinit var mediaHttpClient: OkHttpClient
    private lateinit var profile: UserProfile
    private val imageTracker = ImageLoadTracker()

    @Before
    fun setUp() {
        Assume.assumeTrue(
            "Set -Dimmichtv.generateScreenshots=true (or run tools/update-screenshots.sh) to regenerate screenshots",
            java.lang.Boolean.getBoolean("immichtv.generateScreenshots")
        )

        serverUrl = (System.getProperty("immichtv.screenshots.serverUrl") ?: "http://127.0.0.1:2283").trimEnd('/')
        outputDir = resolveOutputDir()
        outputDir.mkdirs()

        val baseClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        val tempRepo = PreferenceRepository(
            InMemoryDataStore(AppSettings(theme = AppTheme.Dark)),
            CoroutineScope(Dispatchers.Unconfined)
        )
        val bootstrapApi = ImmichApiService(
            client = ImmichApiService.createDefaultClient(baseClient),
            config = tempRepo
        )
        val login = runBlocking {
            bootstrapApi.login(serverUrl, "demo@example.com", "password")
        }
        profile = UserProfile(
            id = UserProfile.idFor(serverUrl, login.userId),
            name = login.name?.takeIf { it.isNotBlank() } ?: "Demo User",
            profilePictureUrl = null,
            credentials = ImmichCredentials(
                serverUrl = serverUrl,
                accessToken = login.accessToken,
                authMethod = AuthMethod.SessionToken
            ),
            email = login.userEmail?.takeIf { it.isNotBlank() } ?: "demo@example.com",
            userId = login.userId
        )

        repository = PreferenceRepository(
            InMemoryDataStore(
                AppSettings(
                    theme = AppTheme.Dark,
                    profiles = listOf(profile),
                    activeProfileId = profile.id,
                    viewer = ViewerPreferences(photoQuality = PhotoQuality.Fullsize)
                )
            ),
            CoroutineScope(Dispatchers.Unconfined)
        )
        apiService = ImmichApiService(
            client = ImmichApiService.createDefaultClient(baseClient),
            config = repository
        )
        mediaHttpClient = baseClient.newBuilder()
            .addNetworkInterceptor(AuthInterceptor(repository))
            .build()

        val appContext = ApplicationProvider.getApplicationContext<Application>()
        imageTracker.reset()
        val imageLoader = ImageLoader.Builder(appContext)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { mediaHttpClient }))
            }
            .eventListenerFactory { imageTracker }
            .crossfade(0)
            .build()
        SingletonImageLoader.setUnsafe(imageLoader)
    }

    @Test
    fun captureTimeline() {
        val timelineVm = TimelineViewModel(
            query = TimelineQuery.Library,
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory()
        )
        val memoriesVm = MemoriesViewModel(
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory(),
            clock = MonotonicClock { 1_000L }
        )

        composeRule.setContent {
            ScreenshotFrame {
                MainTabShell(selectedTab = MainNavItem.Home, profile = profile) {
                    HomeTimelineScreen(
                        refreshTick = 0,
                        onRefreshingChange = {},
                        onSignInAgain = {},
                        memoriesViewModel = memoriesVm,
                        timelineViewModel = timelineVm
                    )
                }
            }
        }

        waitUntilReady {
            val state = timelineVm.state.value as? TimelineUiState.Ready ?: return@waitUntilReady false
            state.layout.months.firstOrNull()?.assets?.isNotEmpty() == true &&
                memoriesVm.state.value.memories.isNotEmpty()
        }
        waitForImages(minCompleted = 10)

        // Move focus from the Home tab down to the Memories row and highlight the second card.
        composeRule.onNodeWithText("Home").performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionRight)
        }
        // Let the scrubber's post-scroll month pill fade out so it only appears on scrubber.jpg.
        composeRule.mainClock.advanceTimeBy(3_000L)
        waitForImages(minCompleted = 14)

        saveRootScreenshot("timeline.jpg")
    }

    @Test
    fun captureScrubber() {
        val timelineVm = TimelineViewModel(
            query = TimelineQuery.Library,
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory()
        )
        val memoriesVm = MemoriesViewModel(
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory(),
            clock = MonotonicClock { 1_000L }
        )

        composeRule.setContent {
            ScreenshotFrame {
                MainTabShell(selectedTab = MainNavItem.Home, profile = profile) {
                    HomeTimelineScreen(
                        refreshTick = 0,
                        onRefreshingChange = {},
                        onSignInAgain = {},
                        memoriesViewModel = memoriesVm,
                        timelineViewModel = timelineVm
                    )
                }
            }
        }

        waitUntilReady {
            val state = timelineVm.state.value as? TimelineUiState.Ready ?: return@waitUntilReady false
            state.layout.months.size >= 15 && state.layout.months.first().assets?.isNotEmpty() == true
        }
        waitForImages(minCompleted = 10)

        // Focus the right-hand TimelineScrubber rail directly and step 14 months back into the library.
        val scrubberMatcher = isFocusable() and SemanticsMatcher("TimelineScrubberRail") { node ->
            val bounds = node.boundsInRoot
            bounds.right >= 1800f && bounds.height >= 400f
        }
        val targetMonth = 14
        timelineVm.loadMonths((targetMonth - 1)..(targetMonth + 1))
        waitUntilReady {
            val state = timelineVm.state.value as? TimelineUiState.Ready ?: return@waitUntilReady false
            ((targetMonth - 1)..(targetMonth + 1)).all { idx ->
                state.layout.months.getOrNull(idx)?.assets?.isNotEmpty() == true
            }
        }

        val scrubber = composeRule.onNode(scrubberMatcher)
        scrubber.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        scrubber.performKeyInput {
            repeat(targetMonth) { pressKey(Key.DirectionDown) }
        }
        // Let the scrubber focus animation and scrolled grid settle while keeping focus on the rail.
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        waitForImages(minCompleted = 18)

        saveRootScreenshot("scrubber.jpg")
    }

    @Test
    fun capturePhotoViewer() {
        val timelineVm = createLoadedTimelineViewModel()
        val layout = (timelineVm.state.value as TimelineUiState.Ready).layout
        val position = findPreferredPhotoPosition(layout)

        composeRule.setContent {
            ScreenshotFrame {
                val formats = rememberTimelineDateFormats()
                AssetViewer(
                    layout = layout,
                    startPosition = position,
                    formats = formats,
                    thumbnailUrl = timelineVm::thumbnailUrl,
                    previewUrl = timelineVm::previewUrl,
                    videoUrl = timelineVm::videoUrl,
                    createPlayer = noopPlayerFactory()::create,
                    onLoadMonth = { timelineVm.loadMonths(it..it) },
                    onDismiss = {},
                    fullsizeUrl = timelineVm::fullsizeUrl,
                    viewerPreferences = ViewerPreferences(photoQuality = PhotoQuality.Preview),
                    loadAssetInfo = timelineVm::loadAssetInfo,
                    loadStack = timelineVm::loadStack
                )
            }
        }

        waitForImages(minCompleted = 1)
        // Press Down on the viewer so the details scrim & v3.0 PhotoActionBar stay visible and focused.
        composeRule.onNode(isDialog()).performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        waitForImages(minCompleted = 1)

        saveDialogScreenshot("photo.jpg")
    }

    @Test
    fun captureDetailsDrawer() {
        val timelineVm = createLoadedTimelineViewModel()
        val layout = (timelineVm.state.value as TimelineUiState.Ready).layout
        val position = findPreferredPhotoPosition(layout)

        composeRule.setContent {
            ScreenshotFrame {
                val formats = rememberTimelineDateFormats()
                AssetViewer(
                    layout = layout,
                    startPosition = position,
                    formats = formats,
                    thumbnailUrl = timelineVm::thumbnailUrl,
                    previewUrl = timelineVm::previewUrl,
                    videoUrl = timelineVm::videoUrl,
                    createPlayer = noopPlayerFactory()::create,
                    onLoadMonth = { timelineVm.loadMonths(it..it) },
                    onDismiss = {},
                    fullsizeUrl = timelineVm::fullsizeUrl,
                    viewerPreferences = ViewerPreferences(photoQuality = PhotoQuality.Fullsize),
                    loadAssetInfo = timelineVm::loadAssetInfo,
                    loadStack = timelineVm::loadStack
                )
            }
        }

        waitForImages(minCompleted = 1)
        // Open the right-side EXIF & metadata drawer via the Info key.
        composeRule.onNode(isDialog()).performKeyInput {
            pressKey(Key.Info)
        }
        waitUntilReady {
            composeRule.onAllNodes(hasText("Camera", substring = true))
                .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasText("Details", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        // Let the EXIF detail request finish loading and render camera/location/people rows.
        waitUntilReady {
            composeRule.onAllNodes(hasText("MP", substring = true))
                .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasText("ISO", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        waitForImages(minCompleted = 1)

        saveDialogScreenshot("details.jpg")
    }

    @Test
    fun captureVideoPlayback() {
        val timelineVm = createLoadedTimelineViewModel()
        val layout = (timelineVm.state.value as TimelineUiState.Ready).layout
        val (position, videoAsset) = findPreferredVideoPosition(layout)
        val durationMs = videoAsset.duration?.inWholeMilliseconds?.coerceAtLeast(20_000L) ?: 26_000L
        val currentPosMs = (durationMs * 58L) / 100L
        val fakePlayer = StillFrameVideoPlayer(durationMs = durationMs, positionMs = currentPosMs)

        composeRule.setContent {
            ScreenshotFrame {
                val formats = rememberTimelineDateFormats()
                AssetViewer(
                    layout = layout,
                    startPosition = position,
                    formats = formats,
                    thumbnailUrl = timelineVm::thumbnailUrl,
                    previewUrl = timelineVm::previewUrl,
                    videoUrl = timelineVm::videoUrl,
                    createPlayer = { fakePlayer },
                    onLoadMonth = { timelineVm.loadMonths(it..it) },
                    onDismiss = {},
                    fullsizeUrl = timelineVm::fullsizeUrl,
                    viewerPreferences = ViewerPreferences(photoQuality = PhotoQuality.Preview),
                    loadAssetInfo = timelineVm::loadAssetInfo,
                    loadStack = timelineVm::loadStack
                )
            }
        }

        waitForImages(minCompleted = 1)
        // Press Down so the seek bar and v3.0 video controls (Previous, Pause, Next, Slideshow, Details) are visible & focused.
        composeRule.onNode(isDialog()).performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        waitForImages(minCompleted = 1)

        saveDialogScreenshot("video.jpg")
    }

    @Test
    fun captureAlbums() {
        val albumsVm = AlbumsViewModel(
            apiService = apiService,
            repository = repository,
            clock = MonotonicClock { 1_000L }
        )

        composeRule.setContent {
            ScreenshotFrame {
                MainTabShell(selectedTab = MainNavItem.Albums, profile = profile) {
                    AlbumsScreen(
                        onAlbumClick = {},
                        focusAlbumId = null,
                        onAlbumFocused = {},
                        viewModel = albumsVm
                    )
                }
            }
        }

        waitUntilReady { albumsVm.state.value is AlbumsUiState.Ready }
        waitForImages(minCompleted = 6)

        // Move focus from the Albums tab down to the second album card in the top row.
        composeRule.onNodeWithText("Albums").performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput {
            pressKey(Key.DirectionRight)
        }
        waitForImages(minCompleted = 6)

        saveRootScreenshot("albums.jpg")
    }

    @Test
    fun capturePeople() {
        val peopleVm = PeopleViewModel(
            apiService = apiService,
            repository = repository,
            clock = MonotonicClock { 1_000L }
        )

        composeRule.setContent {
            ScreenshotFrame {
                MainTabShell(selectedTab = MainNavItem.People, profile = profile) {
                    PeopleScreen(
                        onPersonClick = {},
                        focusPersonId = null,
                        onPersonFocused = {},
                        viewModel = peopleVm
                    )
                }
            }
        }

        waitUntilReady { peopleVm.state.value is PeopleUiState.Ready }
        waitForImages(minCompleted = 12)

        // Focus the 3rd person avatar for a balanced highlight.
        composeRule.onNodeWithText("People").performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionRight)
        }
        waitForImages(minCompleted = 12)

        saveRootScreenshot("people.jpg")
    }

    @Test
    fun captureSearchAndPlaces() {
        val searchVm = SearchViewModel(
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory(),
            clock = MonotonicClock { 1_000L }
        )

        composeRule.setContent {
            ScreenshotFrame {
                MainTabShell(selectedTab = MainNavItem.Search, profile = profile) {
                    SearchScreen(
                        onPlaceClick = {},
                        focusPlaceId = null,
                        onPlaceFocused = {},
                        viewModel = searchVm
                    )
                }
            }
        }

        waitUntilReady { searchVm.placesState.value is PlacesUiState.Ready }
        waitForImages(minCompleted = 6)

        // Focus down from the Search tab -> Search input -> first row of Places, then 2nd city card.
        val searchTab = composeRule.onNode(
            hasText("Search") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        )
        searchTab.performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionRight)
        }
        waitForImages(minCompleted = 6)

        saveRootScreenshot("search.jpg")
    }

    @Test
    fun captureSettings() {
        val sessionManager = ProfileSessionManager(
            repository = repository,
            apiService = apiService,
            avatarStore = ProfileAvatarStore(tempFolder.newFolder("avatars-settings")),
            clearMediaCaches = {},
            clockMillis = { 1_000L }
        )
        val cacheManager = object : MediaCacheManager {
            override suspend fun diskCacheSizeBytes(): Long = 48L * 1024L * 1024L
            override suspend fun clearCaches() = Unit
        }
        val updateChecker = object : UpdateChecker {
            override suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult =
                UpdateCheckResult.UpToDate(currentVersion = currentVersion)
        }
        val settingsVm = SettingsViewModel(
            repository = repository,
            sessionManager = sessionManager,
            screensaverFeedLoader = ScreensaverFeedLoader(apiService),
            mediaCacheManager = cacheManager,
            diagnosticsRunner = ServerDiagnosticsRunner(apiService, MonotonicClock { 1_000L }),
            updateChecker = updateChecker
        )

        composeRule.setContent {
            ScreenshotFrame {
                SettingsScreen(
                    viewModel = settingsVm,
                    onForgotPin = {},
                    onBackClick = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Highlight "Viewer & Slideshow" category so the right pane showcases 4K, Live Photos, and Slideshow controls.
        val viewerCategory = composeRule.onNode(hasText("Viewer & Slideshow") and hasClickAction())
        viewerCategory.performSemanticsAction(SemanticsActions.RequestFocus)
        viewerCategory.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        saveRootScreenshot("settings.jpg")
    }

    @Test
    fun captureLogin() {
        val emptyRepo = PreferenceRepository(
            InMemoryDataStore(AppSettings(theme = AppTheme.Dark)),
            CoroutineScope(Dispatchers.Unconfined)
        )
        val sessionManager = ProfileSessionManager(
            repository = emptyRepo,
            apiService = apiService,
            avatarStore = ProfileAvatarStore(tempFolder.newFolder("avatars-login")),
            clearMediaCaches = {},
            clockMillis = { 1_000L }
        )
        val authVm = AuthViewModel(
            route = Auth(),
            sessionManager = sessionManager
        )

        composeRule.setContent {
            ScreenshotFrame {
                AuthScreen(
                    viewModel = authVm,
                    onLoginSuccess = {}
                )
            }
        }

        composeRule.waitForIdle()
        saveRootScreenshot("login.jpg")
    }

    @Test
    fun capturePhonePairing() {
        val emptyRepo = PreferenceRepository(
            InMemoryDataStore(AppSettings(theme = AppTheme.Dark)),
            CoroutineScope(Dispatchers.Unconfined)
        )
        val sessionManager = ProfileSessionManager(
            repository = emptyRepo,
            apiService = apiService,
            avatarStore = ProfileAvatarStore(tempFolder.newFolder("avatars-pairing")),
            clearMediaCaches = {},
            clockMillis = { 1_000L }
        )
        val authVm = AuthViewModel(
            route = Auth(),
            sessionManager = sessionManager,
            pairingServerFactory = object : PairingServerFactory {
                override fun start(
                    prefillServerUrl: String,
                    defaultAuthMethod: AuthMethod,
                    onSubmitted: (PairingSubmission) -> Unit,
                    onLockedOut: () -> Unit
                ): PairingSession = object : PairingSession {
                    override val info = PairingSessionInfo(
                        qrUrl = "http://192.168.1.42:45123/pair/demo-pairing-token",
                        manualUrl = "http://192.168.1.42:45123",
                        shortCode = "246810",
                        expiresAtElapsedMillis = (System.nanoTime() / 1_000_000L) + 285_000L
                    )
                    override fun close() = Unit
                }
            }
        )

        composeRule.setContent {
            ScreenshotFrame {
                AuthScreen(
                    viewModel = authVm,
                    onLoginSuccess = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Capture the underlying AuthScreen before opening the modal Dialog window.
        val background = composeRule.onRoot().captureToImage().asAndroidBitmap()

        composeRule.onNodeWithText("Sign in from phone")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitUntilReady {
            composeRule.onAllNodes(hasText("246810", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("QR code to open the local TV sign-in page on your phone")
        composeRule.waitForIdle()

        // Composite the centered Dialog window over a dimmed AuthScreen backdrop, matching Android TV's window compositor.
        val dialog = composeRule.onNode(isDialog()).captureToImage().asAndroidBitmap()
        val composited = Bitmap.createBitmap(background.width, background.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composited)
        canvas.drawBitmap(background, 0f, 0f, null)
        canvas.drawColor(0x99000000.toInt())
        val left = (background.width - dialog.width) / 2f
        val top = (background.height - dialog.height) / 2f
        canvas.drawBitmap(dialog, left, top, null)

        writeScaledJpeg(composited, "pairing.jpg")
    }

    private fun createLoadedTimelineViewModel(): TimelineViewModel {
        val vm = TimelineViewModel(
            query = TimelineQuery.Library,
            apiService = apiService,
            repository = repository,
            videoPlayerFactory = noopPlayerFactory()
        )
        waitUntilReady {
            val state = vm.state.value as? TimelineUiState.Ready ?: return@waitUntilReady false
            state.layout.months.isNotEmpty()
        }
        val monthsCount = (vm.state.value as TimelineUiState.Ready).layout.months.size
        val toLoad = minOf(monthsCount - 1, 14)
        vm.loadMonths(0..toLoad)
        waitUntilReady {
            val state = vm.state.value as? TimelineUiState.Ready ?: return@waitUntilReady false
            (0..toLoad).all { idx -> state.layout.months[idx].assets?.isNotEmpty() == true }
        }
        return vm
    }

    /** Picks a photo with rich metadata (city + Live Photo or Stack if available) for the viewer shots. */
    private fun findPreferredPhotoPosition(layout: TimelineLayout): AssetPosition {
        var bestWithCityAndFeature: AssetPosition? = null
        var bestWithCity: AssetPosition? = null
        var firstPhoto: AssetPosition? = null

        for (monthIdx in layout.months.indices) {
            val assets = layout.months[monthIdx].assets.orEmpty()
            for (assetIdx in assets.indices) {
                val asset = assets[assetIdx]
                if (!asset.isImage) continue
                val pos = AssetPosition(monthIdx, assetIdx)
                if (firstPhoto == null) firstPhoto = pos
                val hasCity = !asset.city.isNullOrBlank()
                val hasFeature = asset.livePhotoVideoId != null || (asset.stackCount > 1)
                if (hasCity && hasFeature && bestWithCityAndFeature == null) {
                    bestWithCityAndFeature = pos
                }
                if (hasCity && bestWithCity == null) {
                    bestWithCity = pos
                }
            }
        }
        return bestWithCityAndFeature ?: bestWithCity ?: firstPhoto ?: AssetPosition(0, 0)
    }

    /** Picks a video with a city label for the video playback shot. */
    private fun findPreferredVideoPosition(layout: TimelineLayout): Pair<AssetPosition, TimelineAsset> {
        var fallback: Pair<AssetPosition, TimelineAsset>? = null
        for (monthIdx in layout.months.indices) {
            val assets = layout.months[monthIdx].assets.orEmpty()
            for (assetIdx in assets.indices) {
                val asset = assets[assetIdx]
                if (asset.isImage) continue
                val pos = AssetPosition(monthIdx, assetIdx)
                if (fallback == null) fallback = pos to asset
                if (!asset.city.isNullOrBlank()) {
                    return pos to asset
                }
            }
        }
        return fallback ?: error("No video asset found in mock Immich library")
    }

    private fun waitUntilReady(timeoutMs: Long = 20_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            if (condition()) return
            Thread.sleep(50)
        }
        composeRule.waitForIdle()
        check(condition()) { "Timed out waiting for UI state after ${timeoutMs}ms" }
    }

    private fun waitForImages(minCompleted: Int, timeoutMs: Long = 25_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var settledAt = 0L
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            val completed = imageTracker.completedCount.get()
            val inFlight = imageTracker.inFlightCount.get()
            if (completed >= minCompleted && inFlight == 0) {
                if (settledAt == 0L) {
                    settledAt = System.currentTimeMillis()
                } else if (System.currentTimeMillis() - settledAt >= 300L) {
                    composeRule.waitForIdle()
                    return
                }
            } else {
                settledAt = 0L
            }
            Thread.sleep(50)
        }
        composeRule.waitForIdle()
    }

    private fun saveRootScreenshot(filename: String) {
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        writeScaledJpeg(bitmap, filename)
    }

    private fun saveDialogScreenshot(filename: String) {
        composeRule.waitForIdle()
        val bitmap = composeRule.onNode(isDialog()).captureToImage().asAndroidBitmap()
        writeScaledJpeg(bitmap, filename)
    }

    private fun writeScaledJpeg(source: Bitmap, filename: String) {
        val scaled = if (source.width == TARGET_WIDTH && source.height == TARGET_HEIGHT) {
            source
        } else {
            val out = Bitmap.createBitmap(TARGET_WIDTH, TARGET_HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(
                source,
                null,
                android.graphics.Rect(0, 0, TARGET_WIDTH, TARGET_HEIGHT),
                paint
            )
            out
        }
        val target = File(outputDir, filename)
        FileOutputStream(target).use { stream ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)
        }
    }

    private fun resolveOutputDir(): File {
        System.getProperty("immichtv.screenshots.outputDir")?.takeIf { it.isNotBlank() }?.let {
            return File(it)
        }
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, "docs/screenshots"),
            File(cwd.parentFile ?: cwd, "docs/screenshots")
        )
        return candidates.firstOrNull { it.parentFile?.exists() == true } ?: File(cwd, "docs/screenshots")
    }

    private fun noopPlayerFactory() = VideoPlayerFactory {
        StillFrameVideoPlayer(durationMs = 26_000L, positionMs = 0L)
    }

    @Composable
    private fun ScreenshotFrame(content: @Composable () -> Unit) {
        ImmichTVTheme(appTheme = AppTheme.Dark) {
            Surface(modifier = Modifier.fillMaxSize()) {
                content()
            }
        }
    }

    @Composable
    private fun MainTabShell(
        selectedTab: MainNavItem,
        profile: UserProfile,
        content: @Composable () -> Unit
    ) {
        val tabRequesters = remember { MainNavItem.entries.associateWith { FocusRequester() } }
        Column(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.focusGroup().focusRestorer()) {
                TopNavigationBar(
                    selectedItem = selectedTab,
                    onItemSelected = {},
                    onRefreshClick = {},
                    isRefreshing = false,
                    onSettingsClick = {},
                    onSwitchProfileClick = {},
                    onAddProfileClick = {},
                    onSignOutClick = {},
                    showSwitchProfile = false,
                    tabFocusRequesters = tabRequesters,
                    profileId = profile.id,
                    profileName = profile.name,
                    profileEmail = profile.email
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .focusGroup()
            ) {
                content()
            }
        }
    }

    private class ImageLoadTracker : EventListener() {
        val inFlightCount = AtomicInteger(0)
        val completedCount = AtomicInteger(0)

        fun reset() {
            inFlightCount.set(0)
            completedCount.set(0)
        }

        override fun onStart(request: ImageRequest) {
            inFlightCount.incrementAndGet()
        }

        override fun onSuccess(request: ImageRequest, result: SuccessResult) {
            inFlightCount.decrementAndGet()
            completedCount.incrementAndGet()
        }

        override fun onError(request: ImageRequest, result: ErrorResult) {
            inFlightCount.decrementAndGet()
        }

        override fun onCancel(request: ImageRequest) {
            inFlightCount.decrementAndGet()
        }
    }

    private class InMemoryDataStore(initial: AppSettings) : DataStore<AppSettings> {
        private val state = MutableStateFlow(initial)
        override val data: Flow<AppSettings> = state
        override suspend fun updateData(transform: suspend (t: AppSettings) -> AppSettings): AppSettings =
            transform(state.value).also { state.value = it }
    }

    private class StillFrameVideoPlayer(
        private val durationMs: Long,
        private val positionMs: Long
    ) : SimpleBasePlayer(Looper.getMainLooper()) {

        override fun getState(): State {
            val commands = Player.Commands.Builder()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_PREPARE)
                .add(Player.COMMAND_STOP)
                .add(Player.COMMAND_SET_MEDIA_ITEM)
                .add(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                .add(Player.COMMAND_GET_TIMELINE)
                .add(Player.COMMAND_SET_VIDEO_SURFACE)
                .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                .add(Player.COMMAND_RELEASE)
                .build()
            val item = MediaItemData.Builder("demo-video")
                .setDurationUs(durationMs * 1000L)
                .build()
            return State.Builder()
                .setAvailableCommands(commands)
                .setPlaybackState(Player.STATE_READY)
                .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaylist(listOf(item))
                .setContentPositionMs(PositionSupplier.getConstant(positionMs))
                .setContentBufferedPositionMs(PositionSupplier.getConstant(durationMs))
                .build()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handlePrepare(): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handleStop(): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handleRelease(): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handleSetMediaItems(
            mediaItems: List<androidx.media3.common.MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<*> = Futures.immediateVoidFuture()

        override fun handleSeek(
            mediaItemIndex: Int,
            positionMs: Long,
            seekCommand: Int
        ): ListenableFuture<*> = Futures.immediateVoidFuture()

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> =
            Futures.immediateVoidFuture()
    }

    companion object {
        private const val TARGET_WIDTH = 1280
        private const val TARGET_HEIGHT = 720
        private const val JPEG_QUALITY = 90
    }
}
