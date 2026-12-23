package com.jagapathi.immichtv.di

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.datastore.core.DataStore
import androidx.datastore.core.FileStorage
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.bitmapFactoryMaxParallelism
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.memoryCacheMaxSizePercentWhileInBackground
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.serviceLoaderEnabled
import com.jagapathi.immichtv.data.AesGcmCipher
import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.AppSettingsSerializer
import com.jagapathi.immichtv.data.CoilMediaCacheManager
import com.jagapathi.immichtv.data.MediaCacheManager
import com.jagapathi.immichtv.data.PreferenceRepository
import com.jagapathi.immichtv.data.ProfileAvatarStore
import com.jagapathi.immichtv.data.ProfileSessionManager
import com.jagapathi.immichtv.network.AuthInterceptor
import com.jagapathi.immichtv.network.GitHubUpdateChecker
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.LocalPairingServerFactory
import com.jagapathi.immichtv.network.NsdServerDiscovery
import com.jagapathi.immichtv.network.PairingServerFactory
import com.jagapathi.immichtv.network.ServerDiscovery
import com.jagapathi.immichtv.network.UpdateChecker
import com.jagapathi.immichtv.ui.video.VideoPlayerFactory
import com.jagapathi.immichtv.util.MonotonicClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideMonotonicClock(): MonotonicClock = MonotonicClock(SystemClock::elapsedRealtime)

    @Provides
    @Singleton
    fun provideSettingsDataStore(
        @ApplicationContext context: Context
    ): DataStore<AppSettings> {
        return DataStore.Builder(
            storage = FileStorage(
                serializer = AppSettingsSerializer(
                    AesGcmCipher(
                        keyProvider = { AesGcmCipher.androidKeystoreKey(SETTINGS_KEY_ALIAS) },
                        resetKey = { AesGcmCipher.deleteAndroidKeystoreKey(SETTINGS_KEY_ALIAS) }
                    )
                ),
                produceFile = { context.dataStoreFile(SETTINGS_FILE_NAME) }
            ),
            context = SupervisorJob() + Dispatchers.IO
        )
            // Settings encrypted with a key this device no longer has can't be recovered; start over.
            .setCorruptionHandler(ReplaceFileCorruptionHandler { AppSettings() })
            .build()
    }

    @Provides
    @Singleton
    fun providePreferenceRepository(
        dataStore: DataStore<AppSettings>
    ): PreferenceRepository {
        return PreferenceRepository(dataStore, CoroutineScope(SupervisorJob() + Dispatchers.IO))
    }

    @Provides
    @Singleton
    fun provideProfileAvatarStore(
        @ApplicationContext context: Context
    ): ProfileAvatarStore = ProfileAvatarStore(File(context.filesDir, AVATARS_DIR_NAME))

    @Provides
    @Singleton
    fun provideMediaCacheManager(
        @ApplicationContext context: Context,
        imageLoader: Provider<ImageLoader>,
        @MediaHttpClient mediaHttpClient: Provider<OkHttpClient>
    ): MediaCacheManager = CoilMediaCacheManager(
        imageCacheDir = File(context.cacheDir, IMAGE_CACHE_DIR_NAME),
        imageLoader = imageLoader,
        mediaHttpClient = mediaHttpClient
    )

    @Provides
    @Singleton
    fun provideProfileSessionManager(
        repository: PreferenceRepository,
        apiService: ImmichApiService,
        avatarStore: ProfileAvatarStore,
        mediaCacheManager: MediaCacheManager
    ): ProfileSessionManager = ProfileSessionManager(
        repository = repository,
        apiService = apiService,
        avatarStore = avatarStore,
        clearMediaCaches = mediaCacheManager::clearCaches,
        clockMillis = SystemClock::elapsedRealtime
    )

    /** Shared connection pool for API, image, and video clients, with separate dispatchers so thumbnails can't stall API calls or video. */
    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
        .dispatcher(newDispatcher(MAX_API_REQUESTS_PER_HOST))
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(API_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideImmichApiService(
        okHttpClient: OkHttpClient,
        preferenceRepository: PreferenceRepository
    ): ImmichApiService {
        return ImmichApiService(
            client = ImmichApiService.createDefaultClient(okHttpClient),
            config = preferenceRepository,
            deviceModel = Build.MODEL.orEmpty()
        )
    }

    @Provides
    @Singleton
    fun provideServerDiscovery(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ): ServerDiscovery = NsdServerDiscovery(context, okHttpClient)

    @Provides
    @Singleton
    fun providePairingServerFactory(clock: MonotonicClock): PairingServerFactory =
        LocalPairingServerFactory(clock = clock)

    @Provides
    @Singleton
    fun provideUpdateChecker(okHttpClient: OkHttpClient): UpdateChecker =
        GitHubUpdateChecker(okHttpClient)

    @Provides
    @Singleton
    @MediaHttpClient
    fun provideMediaHttpClient(
        okHttpClient: OkHttpClient,
        preferenceRepository: PreferenceRepository
    ): OkHttpClient = okHttpClient.newBuilder()
        .dispatcher(newDispatcher(MAX_MEDIA_REQUESTS_PER_HOST))
        .readTimeout(MEDIA_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .addNetworkInterceptor(AuthInterceptor(preferenceRepository))
        .build()

    @kotlin.OptIn(ExperimentalCoilApi::class)
    @Provides
    @Singleton
    fun provideImageLoader(
        @ApplicationContext context: Context,
        @MediaHttpClient mediaHttpClient: OkHttpClient
    ): ImageLoader {
        // Leave a core free for the UI and render threads when decoding batches of thumbnails.
        val decodeParallelism = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
        return ImageLoader.Builder(context)
            // Every fetcher/decoder we use is registered explicitly, so skip ServiceLoader scanning.
            .serviceLoaderEnabled(false)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { mediaHttpClient },
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }
                    )
                )
            }
            .bitmapFactoryMaxParallelism(decodeParallelism)
            .allowRgb565(true)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, MEMORY_CACHE_PERCENT)
                    .build()
            }
            .memoryCacheMaxSizePercentWhileInBackground(BACKGROUND_MEMORY_CACHE_PERCENT)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(context.cacheDir, IMAGE_CACHE_DIR_NAME))
                    .maxSizePercent(DISK_CACHE_PERCENT)
                    .minimumMaxSizeBytes(MIN_DISK_CACHE_BYTES)
                    .maximumMaxSizeBytes(MAX_DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(DEFAULT_CROSSFADE_MILLIS)
            .build()
    }

    @OptIn(UnstableApi::class)
    @Provides
    @Singleton
    fun provideVideoPlayerFactory(
        @ApplicationContext context: Context,
        @MediaHttpClient mediaHttpClient: OkHttpClient
    ): VideoPlayerFactory {
        val videoHttpClient = mediaHttpClient.newBuilder()
            .dispatcher(Dispatcher())
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(videoHttpClient)
        return VideoPlayerFactory {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    VIDEO_MIN_BUFFER_MS,
                    VIDEO_MAX_BUFFER_MS,
                    VIDEO_BUFFER_FOR_PLAYBACK_MS,
                    VIDEO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                )
                .build()
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .setLoadControl(loadControl)
                // Pauses when another app starts playing sound.
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus = */ true
                )
                .setSeekBackIncrementMs(VIDEO_SEEK_INCREMENT_MS)
                .setSeekForwardIncrementMs(VIDEO_SEEK_INCREMENT_MS)
                .build()
        }
    }

    private fun newDispatcher(maxRequestsPerHost: Int): Dispatcher = Dispatcher().apply {
        this.maxRequests = MAX_HTTP_REQUESTS
        this.maxRequestsPerHost = maxRequestsPerHost
    }

    private const val SETTINGS_FILE_NAME = "app_settings"
    private const val AVATARS_DIR_NAME = "avatars"
    private const val IMAGE_CACHE_DIR_NAME = "image_cache"
    private const val SETTINGS_KEY_ALIAS = "app_settings_key"
    private const val MAX_IDLE_CONNECTIONS = 16
    private const val KEEP_ALIVE_MINUTES = 5L
    private const val MAX_HTTP_REQUESTS = 64
    private const val MAX_API_REQUESTS_PER_HOST = 16
    private const val MAX_MEDIA_REQUESTS_PER_HOST = 16
    private const val CONNECT_TIMEOUT_SECONDS = 15L
    private const val API_READ_TIMEOUT_SECONDS = 30L
    private const val API_WRITE_TIMEOUT_SECONDS = 30L
    private const val MEDIA_READ_TIMEOUT_SECONDS = 60L
    private const val MEMORY_CACHE_PERCENT = 0.30
    private const val BACKGROUND_MEMORY_CACHE_PERCENT = 0.25
    private const val DISK_CACHE_PERCENT = 0.03
    private const val MIN_DISK_CACHE_BYTES = 32L * 1024 * 1024
    private const val MAX_DISK_CACHE_BYTES = 256L * 1024 * 1024
    private const val DEFAULT_CROSSFADE_MILLIS = 120
    private const val VIDEO_MIN_BUFFER_MS = 15_000
    private const val VIDEO_MAX_BUFFER_MS = 30_000
    private const val VIDEO_BUFFER_FOR_PLAYBACK_MS = 1_000
    private const val VIDEO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000
    private const val VIDEO_SEEK_INCREMENT_MS = 10_000L
}
