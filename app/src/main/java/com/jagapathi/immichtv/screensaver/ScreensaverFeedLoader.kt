package com.jagapathi.immichtv.screensaver

import android.util.Log
import com.jagapathi.immichtv.data.AppSettings
import com.jagapathi.immichtv.data.PhotoQuality
import com.jagapathi.immichtv.data.ScreensaverPreferences
import com.jagapathi.immichtv.data.ScreensaverSource
import com.jagapathi.immichtv.model.ImmichCredentials
import com.jagapathi.immichtv.model.TimelineQuery
import com.jagapathi.immichtv.model.UserProfile
import com.jagapathi.immichtv.network.ImmichApiService
import com.jagapathi.immichtv.network.ImmichApiService.ThumbnailSize
import com.jagapathi.immichtv.ui.timeline.TimelineAsset
import com.jagapathi.immichtv.ui.timeline.toTimelineAssets
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/** Result of checking whether the TV screensaver is permitted to load photos for the current settings. */
sealed interface ScreensaverAccess {
    data object Disabled : ScreensaverAccess
    data object PinLocked : ScreensaverAccess
    data class Allowed(
        val profile: UserProfile,
        val preferences: ScreensaverPreferences,
        val photoQuality: PhotoQuality
    ) : ScreensaverAccess
}

/** One photo slide ready to display in the TV screensaver or in-app preview. */
data class ScreensaverSlide(
    val asset: TimelineAsset,
    val imageUrl: String,
    val fallbackUrl: String
)

sealed interface ScreensaverFeedResult {
    data object Disabled : ScreensaverFeedResult
    data object PinLocked : ScreensaverFeedResult
    data object Empty : ScreensaverFeedResult
    data object Error : ScreensaverFeedResult
    data class Ready(
        val credentials: ImmichCredentials,
        val slides: List<ScreensaverSlide>,
        val preferences: ScreensaverPreferences
    ) : ScreensaverFeedResult
}

/**
 * Loads a shuffled, timeline-visible batch of photos for the Android TV [ImmichDreamService]
 * screensaver using explicit profile credentials, enforcing strict PIN-lock privacy checks before
 * touching the network.
 */
@Singleton
class ScreensaverFeedLoader @Inject constructor(
    private val apiService: ImmichApiService
) {

    /**
     * Checks whether the screensaver is explicitly enabled and allowed to display photos without
     * bypassing a profile PIN.
     */
    fun evaluateAccess(settings: AppSettings): ScreensaverAccess {
        val prefs = settings.screensaver
        if (!prefs.enabled) return ScreensaverAccess.Disabled
        val profileId = prefs.profileId ?: return ScreensaverAccess.Disabled
        val profile = settings.profiles.find { it.id == profileId } ?: return ScreensaverAccess.Disabled
        if (profile.hasPin && !prefs.allowWhenPinLocked) return ScreensaverAccess.PinLocked
        return ScreensaverAccess.Allowed(profile, prefs, settings.viewer.photoQuality)
    }

    /** Loads a fresh screensaver feed according to [settings], enforcing PIN-lock checks first. */
    suspend fun loadFeed(
        settings: AppSettings,
        random: Random = Random.Default
    ): ScreensaverFeedResult {
        return when (val access = evaluateAccess(settings)) {
            ScreensaverAccess.Disabled -> ScreensaverFeedResult.Disabled
            ScreensaverAccess.PinLocked -> ScreensaverFeedResult.PinLocked
            is ScreensaverAccess.Allowed -> loadSlidesForProfile(
                profile = access.profile,
                preferences = access.preferences,
                photoQuality = access.photoQuality,
                random = random
            )
        }
    }

    /**
     * Loads slides for an already-unlocked [profile] (used by the in-app "Preview screensaver"
     * action in Settings, even before the user turns on the system screensaver).
     */
    suspend fun loadSlidesForProfile(
        profile: UserProfile,
        preferences: ScreensaverPreferences,
        photoQuality: PhotoQuality,
        random: Random = Random.Default
    ): ScreensaverFeedResult {
        val creds = profile.credentials
        val query = when (preferences.source) {
            ScreensaverSource.Favorites -> TimelineQuery.Favorites
            ScreensaverSource.Recent, ScreensaverSource.All -> TimelineQuery.Library
        }
        val buckets = try {
            apiService.getTimeBuckets(query, serverUrl = creds.serverUrl, accessToken = creds.accessToken)
                .filter { it.count > 0 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load screensaver buckets", e)
            return ScreensaverFeedResult.Error
        }
        if (buckets.isEmpty()) return ScreensaverFeedResult.Empty

        val selectedBuckets = when (preferences.source) {
            ScreensaverSource.Recent -> buckets.take(RECENT_BUCKET_LIMIT)
            ScreensaverSource.Favorites -> buckets.shuffled(random).take(MAX_BUCKETS_TO_FETCH)
            ScreensaverSource.All -> buckets.shuffled(random).take(MAX_BUCKETS_TO_FETCH)
        }

        val apiBaseUrl = ImmichApiService.apiBaseUrl(creds.serverUrl)
        val collected = ArrayList<TimelineAsset>(MAX_SLIDES)
        var successfulBuckets = 0
        for (bucket in selectedBuckets) {
            val assets = try {
                apiService.getTimeBucket(
                    timeBucket = bucket.timeBucket,
                    query = query,
                    serverUrl = creds.serverUrl,
                    accessToken = creds.accessToken
                ).toTimelineAssets()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Skipping screensaver bucket ${bucket.timeBucket}", e)
                continue
            }
            successfulBuckets++
            // Only display still photos in the ambient screensaver.
            for (asset in assets) {
                if (asset.isImage) collected.add(asset)
            }
        }

        if (successfulBuckets == 0) return ScreensaverFeedResult.Error
        if (collected.isEmpty()) return ScreensaverFeedResult.Empty

        val distinct = collected.distinctBy { it.id }.shuffled(random).take(MAX_SLIDES)
        val slides = distinct.map { asset ->
            val preview = "$apiBaseUrl/assets/${asset.id}/thumbnail?size=${ThumbnailSize.Preview.value}"
            val primary = if (photoQuality == PhotoQuality.Fullsize) {
                "$apiBaseUrl/assets/${asset.id}/thumbnail?size=${ThumbnailSize.Fullsize.value}"
            } else {
                preview
            }
            ScreensaverSlide(asset = asset, imageUrl = primary, fallbackUrl = preview)
        }
        return ScreensaverFeedResult.Ready(
            credentials = creds,
            slides = slides,
            preferences = preferences
        )
    }

    companion object {
        internal const val RECENT_BUCKET_LIMIT = 3
        internal const val MAX_BUCKETS_TO_FETCH = 5
        internal const val MAX_SLIDES = 120
        private const val TAG = "ScreensaverFeedLoader"
    }
}
