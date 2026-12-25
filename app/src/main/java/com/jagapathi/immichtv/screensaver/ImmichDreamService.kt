package com.jagapathi.immichtv.screensaver

import android.service.dreams.DreamService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.serviceLoaderEnabled
import com.jagapathi.immichtv.R
import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.network.AuthInterceptor
import com.jagapathi.immichtv.network.ImmichApiConfig
import com.jagapathi.immichtv.ui.theme.ImmichTVTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import javax.inject.Inject

/**
 * Android TV Ambient / Daydream screensaver showing photos from the profile explicitly opted in
 * via Settings. Never displays photos when disabled or when the bound profile is PIN-locked
 * (unless explicitly opted in), and uses an isolated memory-only Coil [ImageLoader] and OkHttp
 * [Dispatcher] pinned to that profile's credentials so it never interferes with foreground API
 * requests or reads/writes another profile's cache.
 */
@AndroidEntryPoint
class ImmichDreamService : DreamService() {

    private data class RefreshTarget(
        val credentials: ImmichCredentials,
        val preferences: ScreensaverPreferences,
        val photoQuality: PhotoQuality
    )

    @Inject
    lateinit var preferenceRepository: PreferenceRepository

    @Inject
    lateinit var feedLoader: ScreensaverFeedLoader

    @Inject
    lateinit var baseOkHttpClient: OkHttpClient

    private var lifecycleOwner: DreamLifecycleOwner? = null
    private var dreamScope: CoroutineScope? = null
    private var refreshJob: Job? = null
    private var isolatedLoader: ImageLoader? = null
    private var isolatedClient: OkHttpClient? = null
    private var boundTarget: RefreshTarget? = null
    private var inFlightTarget: RefreshTarget? = null

    private var uiState by mutableStateOf<ScreensaverUiState>(ScreensaverUiState.Loading)
    private var activeLoader by mutableStateOf<ImageLoader?>(null)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true

        val owner = DreamLifecycleOwner().also {
            it.onCreate()
            lifecycleOwner = it
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            dreamScope = it
        }

        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(owner)
            decor.setViewTreeSavedStateRegistryOwner(owner)
            decor.setViewTreeViewModelStoreOwner(owner)
        }

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ImmichTVTheme {
                    ScreensaverScreen(
                        feedState = uiState,
                        imageLoader = activeLoader,
                        onRequestRefresh = { launchRefresh(scope) }
                    )
                }
            }
        }
        setContentView(composeView)
        launchRefresh(scope)

        // Immediately drop displayed photos if access is revoked or credentials change mid-dream,
        // and refresh if preferences or quality change without duplicating the initial cold-start load.
        scope.launch {
            preferenceRepository.settings.filterNotNull().collect { settings ->
                when (val access = feedLoader.evaluateAccess(settings)) {
                    ScreensaverAccess.Disabled -> {
                        refreshJob?.cancel()
                        inFlightTarget = null
                        uiState = ScreensaverUiState.Message(R.string.screensaver_disabled_hint)
                        releaseIsolatedLoader()
                    }
                    ScreensaverAccess.PinLocked -> {
                        refreshJob?.cancel()
                        inFlightTarget = null
                        uiState = ScreensaverUiState.Message(R.string.screensaver_pin_locked_hint)
                        releaseIsolatedLoader()
                    }
                    is ScreensaverAccess.Allowed -> {
                        val target = RefreshTarget(
                            credentials = access.profile.credentials,
                            preferences = access.preferences,
                            photoQuality = access.photoQuality
                        )
                        if (target == boundTarget || target == inFlightTarget) return@collect
                        // If the bound profile or credentials changed, drop the previous profile's
                        // photos immediately so a transient error never leaves them visible.
                        if (boundTarget != null && boundTarget?.credentials != target.credentials) {
                            uiState = ScreensaverUiState.Loading
                            releaseIsolatedLoader()
                        }
                        launchRefresh(scope, targetOverride = target)
                    }
                }
            }
        }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleOwner?.onStart()
    }

    override fun onDreamingStopped() {
        lifecycleOwner?.onStop()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        refreshJob?.cancel()
        refreshJob = null
        inFlightTarget = null
        dreamScope?.cancel()
        dreamScope = null
        // Destroy the Compose tree first so no AsyncImage can touch the loader while it shuts down.
        lifecycleOwner?.onDestroy()
        lifecycleOwner = null
        releaseIsolatedLoader()
        super.onDetachedFromWindow()
    }

    private fun launchRefresh(scope: CoroutineScope, targetOverride: RefreshTarget? = null) {
        refreshJob?.cancel()
        inFlightTarget = targetOverride
        var launchedJob: Job? = null
        launchedJob = scope.launch {
            try {
                // Wait briefly for encrypted DataStore startup if the DreamService started in a fresh process.
                withTimeoutOrNull(SETTINGS_WAIT_MILLIS) {
                    preferenceRepository.isLoaded.first { it }
                }
                val settings = preferenceRepository.settings.value ?: AppSettings()
                val access = feedLoader.evaluateAccess(settings)
                val expectedTarget = (access as? ScreensaverAccess.Allowed)?.let {
                    RefreshTarget(it.profile.credentials, it.preferences, it.photoQuality)
                }
                inFlightTarget = expectedTarget
                when (val result = feedLoader.loadFeed(settings)) {
                    ScreensaverFeedResult.Disabled -> {
                        uiState = ScreensaverUiState.Message(R.string.screensaver_disabled_hint)
                        releaseIsolatedLoader()
                    }
                    ScreensaverFeedResult.PinLocked -> {
                        uiState = ScreensaverUiState.Message(R.string.screensaver_pin_locked_hint)
                        releaseIsolatedLoader()
                    }
                    ScreensaverFeedResult.Empty -> {
                        uiState = ScreensaverUiState.Message(R.string.screensaver_empty_hint)
                        releaseIsolatedLoader()
                    }
                    ScreensaverFeedResult.Error -> {
                        // Keep currently playing photos only if the same credentials are still active.
                        if (uiState !is ScreensaverUiState.Playing) {
                            uiState = ScreensaverUiState.Message(R.string.screensaver_error_hint)
                        }
                    }
                    is ScreensaverFeedResult.Ready -> {
                        val nextTarget = RefreshTarget(
                            credentials = result.credentials,
                            preferences = result.preferences,
                            photoQuality = settings.viewer.photoQuality
                        )
                        if (boundTarget?.credentials != result.credentials || isolatedLoader == null) {
                            val previousClient = isolatedClient
                            val previousLoader = isolatedLoader
                            val (nextClient, nextLoader) = buildIsolatedLoader(result.credentials)
                            boundTarget = nextTarget
                            isolatedClient = nextClient
                            isolatedLoader = nextLoader
                            activeLoader = nextLoader
                            // Update UI state to the new loader before shutting down the previous one.
                            uiState = ScreensaverUiState.Playing(result.slides, result.preferences)
                            shutdownLoader(previousClient, previousLoader)
                        } else {
                            boundTarget = nextTarget
                            uiState = ScreensaverUiState.Playing(result.slides, result.preferences)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (uiState !is ScreensaverUiState.Playing) {
                    uiState = ScreensaverUiState.Message(R.string.screensaver_error_hint)
                }
            } finally {
                if (refreshJob === launchedJob) {
                    inFlightTarget = null
                }
            }
        }
        refreshJob = launchedJob
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun buildIsolatedLoader(credentials: ImmichCredentials): Pair<OkHttpClient, ImageLoader> {
        val pinnedConfig = object : ImmichApiConfig {
            override val credentials: ImmichCredentials = credentials
            override val baseUrl: String = credentials.serverUrl
            override val accessToken: String = credentials.accessToken
        }
        // Dedicated Dispatcher so cancelling or shutting down screensaver requests never cancels
        // in-flight foreground API requests sharing baseOkHttpClient's connection pool.
        val httpClient = baseOkHttpClient.newBuilder()
            .dispatcher(Dispatcher())
            .addNetworkInterceptor(AuthInterceptor(pinnedConfig))
            .build()
        val loader = ImageLoader.Builder(applicationContext)
            .serviceLoaderEnabled(false)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { httpClient },
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }
                    )
                )
            }
            .allowRgb565(false)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(applicationContext, DREAM_MEMORY_CACHE_PERCENT)
                    .build()
            }
            // Memory-only so screensaver photos never touch the shared disk cache.
            .diskCache(null)
            .build()
        return httpClient to loader
    }

    private fun releaseIsolatedLoader() {
        val client = isolatedClient
        val loader = isolatedLoader
        isolatedClient = null
        isolatedLoader = null
        activeLoader = null
        boundTarget = null
        shutdownLoader(client, loader)
    }

    private fun shutdownLoader(client: OkHttpClient?, loader: ImageLoader?) {
        client?.dispatcher?.cancelAll()
        client?.dispatcher?.executorService?.shutdown()
        loader?.shutdown()
    }

    /** Supplies Compose's required Lifecycle, SavedState, and ViewModelStore trees inside a DreamService. */
    private class DreamLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun onCreate() {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun onStart() {
            if (registry.currentState == Lifecycle.State.CREATED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            }
            if (registry.currentState == Lifecycle.State.STARTED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
        }

        fun onStop() {
            if (registry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            }
            if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }

        fun onDestroy() {
            onStop()
            store.clear()
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
    }

    private companion object {
        const val SETTINGS_WAIT_MILLIS = 5_000L
        const val DREAM_MEMORY_CACHE_PERCENT = 0.15
    }
}
