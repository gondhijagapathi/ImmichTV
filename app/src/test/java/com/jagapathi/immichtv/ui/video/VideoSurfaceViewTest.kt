package com.jagapathi.immichtv.ui.video

import android.app.Application
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.jagapathi.immichtv.ui.timeline.VideoSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.os.Looper
import kotlin.math.abs

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class VideoSurfaceViewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectVideoSurfaceModeHandlesRotationAndTrackStates() {
        assertEquals(VideoSurfaceMode.None, selectVideoSurfaceMode(Tracks.EMPTY))
        assertEquals(VideoSurfaceMode.None, selectVideoSurfaceMode(audioOnlyTracks()))
        assertEquals(VideoSurfaceMode.SurfaceView, selectVideoSurfaceMode(videoTracks(rotationDegrees = 0)))
        assertEquals(VideoSurfaceMode.SurfaceView, selectVideoSurfaceMode(videoTracks(rotationDegrees = 360)))
        assertEquals(VideoSurfaceMode.TextureView, selectVideoSurfaceMode(videoTracks(rotationDegrees = 90)))
        assertEquals(VideoSurfaceMode.TextureView, selectVideoSurfaceMode(videoTracks(rotationDegrees = 180)))
        assertEquals(VideoSurfaceMode.TextureView, selectVideoSurfaceMode(videoTracks(rotationDegrees = 270)))
        assertEquals(VideoSurfaceMode.TextureView, selectVideoSurfaceMode(videoTracks(rotationDegrees = -90)))
    }

    @Test
    fun selectVideoSurfaceModePrefersSelectedTrackOverUnselectedTracks() {
        val group = TrackGroup(
            Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_H264)
                .setRotationDegrees(90)
                .build(),
            Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_H264)
                .setRotationDegrees(0)
                .build()
        )
        val tracks = Tracks(
            listOf(
                Tracks.Group(
                    group,
                    /* adaptiveSupported = */ false,
                    intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED),
                    booleanArrayOf(false, true)
                )
            )
        )
        assertEquals(VideoSurfaceMode.SurfaceView, selectVideoSurfaceMode(tracks))
    }

    @Test
    fun videoSurfaceFrameSwitchesBetweenSurfaceViewAndTextureViewByRotation() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val player = RecordingVideoPlayer()
        val frame = VideoSurfaceFrame(context)

        frame.player = player
        assertEquals(VideoSurfaceMode.None, frame.surfaceMode)
        assertEquals(0, frame.childCount)
        assertNull(player.attachedSurfaceView)
        assertNull(player.attachedTextureView)

        // Rotated vertical video uses TextureView so GPU applies KEY_ROTATION instead of TV HWC.
        player.updateTracks(videoTracks(rotationDegrees = 90))
        assertEquals(VideoSurfaceMode.TextureView, frame.surfaceMode)
        assertEquals(1, frame.childCount)
        assertNull(frame.activeSurfaceView)
        assertNotNull(frame.activeTextureView)
        assertSame(frame.activeTextureView, player.attachedTextureView)
        assertNull(player.attachedSurfaceView)

        // Stepping to the next item clears tracks and detaches TextureView before the new codec configures.
        player.updateTracks(Tracks.EMPTY)
        assertEquals(VideoSurfaceMode.None, frame.surfaceMode)
        assertEquals(0, frame.childCount)
        assertNull(player.attachedTextureView)
        assertEquals(1, player.clearTextureViewCalls)

        // Unrotated landscape video uses zero-copy SurfaceView.
        player.updateTracks(videoTracks(rotationDegrees = 0))
        assertEquals(VideoSurfaceMode.SurfaceView, frame.surfaceMode)
        assertEquals(1, frame.childCount)
        assertNotNull(frame.activeSurfaceView)
        assertNull(frame.activeTextureView)
        assertSame(frame.activeSurfaceView, player.attachedSurfaceView)
        assertNull(player.attachedTextureView)

        // Releasing detaches SurfaceView and removes the listener.
        frame.player = null
        assertEquals(VideoSurfaceMode.None, frame.surfaceMode)
        assertEquals(0, frame.childCount)
        assertNull(player.attachedSurfaceView)
        assertEquals(1, player.clearSurfaceViewCalls)
    }

    @Test
    fun videoSurfaceFrameFallsBackToSurfaceViewWhenTracksCommandUnavailable() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val player = RecordingVideoPlayer(supportsGetTracks = false)
        val frame = VideoSurfaceFrame(context)

        frame.player = player
        assertEquals(VideoSurfaceMode.SurfaceView, frame.surfaceMode)
        assertSame(frame.activeSurfaceView, player.attachedSurfaceView)

        // Tracks callback is ignored when COMMAND_GET_TRACKS is unavailable.
        player.updateTracks(Tracks.EMPTY)
        assertEquals(VideoSurfaceMode.SurfaceView, frame.surfaceMode)
        assertNotNull(player.attachedSurfaceView)
    }

    @Test
    fun videoSurfaceFrameNotifiesOnSurfaceReadyForAudioOnlyAndSurfaceSizeChanges() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val player = RecordingVideoPlayer()
        val frame = VideoSurfaceFrame(context)
        var readyCalls = 0
        frame.onSurfaceReady = { readyCalls++ }

        frame.player = player
        assertEquals(0, readyCalls)

        // Audio-only tracks need no video surface, so playback can start immediately.
        player.updateTracks(audioOnlyTracks())
        assertEquals(VideoSurfaceMode.None, frame.surfaceMode)
        assertEquals(1, readyCalls)

        // Video tracks attach SurfaceView and wait for non-zero surface size before signaling ready.
        player.updateTracks(videoTracks(rotationDegrees = 0))
        assertEquals(VideoSurfaceMode.SurfaceView, frame.surfaceMode)
        assertEquals(1, readyCalls)
        player.updateSurfaceSize(1920, 1080)
        assertEquals(2, readyCalls)
    }

    @Test
    fun composeVideoSurfaceSizesRotatedPortraitTextureViewToPortraitBounds() {
        val player = RecordingVideoPlayer()
        var showPlayer by mutableStateOf(true)

        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                if (showPlayer) {
                    VideoSurface(player = player) {}
                }
            }
        }
        composeRule.waitForIdle()
        assertNull(player.attachedSurfaceView)
        assertNull(player.attachedTextureView)

        composeRule.runOnUiThread {
            player.updateTracks(videoTracks(rotationDegrees = 90))
            // MediaCodecVideoRenderer swaps 1920x1080 -> 1080x1920 for 90° rotation.
            player.updateVideoSize(VideoSize(1080, 1920))
        }
        composeRule.waitForIdle()

        val textureView = player.attachedTextureView
        assertNotNull("Expected TextureView for 90° rotated video", textureView)
        assertNull(player.attachedSurfaceView)
        // Viewport is w960dp-h540dp-xhdpi (1920x1080 px). Fitting 1080x1920 yields 608x1080 px.
        assertTrue("Expected non-zero TextureView height", textureView!!.height > 0)
        assertTrue(
            "Expected portrait TextureView (${textureView.width}x${textureView.height})",
            textureView.width < textureView.height
        )
        val expectedWidth = (textureView.height * 1080f / 1920f)
        assertTrue(
            "Expected ~9:16 aspect ratio, got ${textureView.width}x${textureView.height}",
            abs(textureView.width - expectedWidth) <= 2f
        )

        // Removing VideoSurface from composition releases the player cleanly.
        showPlayer = false
        composeRule.waitForIdle()
        assertNull(player.attachedTextureView)
        assertEquals(1, player.clearTextureViewCalls)
    }

    private fun videoTracks(rotationDegrees: Int): Tracks {
        val group = TrackGroup(
            Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(1920)
                .setHeight(1080)
                .setRotationDegrees(rotationDegrees)
                .build()
        )
        return Tracks(
            listOf(
                Tracks.Group(
                    group,
                    /* adaptiveSupported = */ false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(true)
                )
            )
        )
    }

    private fun audioOnlyTracks(): Tracks {
        val group = TrackGroup(
            Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .build()
        )
        return Tracks(
            listOf(
                Tracks.Group(
                    group,
                    /* adaptiveSupported = */ false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(true)
                )
            )
        )
    }

    private class RecordingVideoPlayer(
        private val supportsGetTracks: Boolean = true
    ) : SimpleBasePlayer(Looper.getMainLooper()) {
        private var tracks: Tracks = Tracks.EMPTY
        private var size: VideoSize = VideoSize.UNKNOWN
        private var surfaceSize: androidx.media3.common.util.Size = androidx.media3.common.util.Size.ZERO

        var attachedSurfaceView: SurfaceView? = null
            private set
        var attachedTextureView: TextureView? = null
            private set
        var clearSurfaceViewCalls: Int = 0
            private set
        var clearTextureViewCalls: Int = 0
            private set

        fun updateTracks(newTracks: Tracks) {
            tracks = newTracks
            invalidateState()
        }

        fun updateVideoSize(newSize: VideoSize) {
            size = newSize
            invalidateState()
        }

        fun updateSurfaceSize(width: Int, height: Int) {
            surfaceSize = androidx.media3.common.util.Size(width, height)
            invalidateState()
        }

        override fun getState(): State {
            val commands = Player.Commands.Builder()
                .add(Player.COMMAND_SET_VIDEO_SURFACE)
                .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                .add(Player.COMMAND_GET_TIMELINE)
                .apply {
                    if (supportsGetTracks) add(Player.COMMAND_GET_TRACKS)
                }
                .build()
            val item = MediaItemData.Builder("video")
                .setTracks(tracks)
                .build()
            return State.Builder()
                .setAvailableCommands(commands)
                .setPlaybackState(Player.STATE_READY)
                .setPlaylist(listOf(item))
                .setVideoSize(size)
                .setSurfaceSize(surfaceSize)
                .build()
        }

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
            when (videoOutput) {
                is SurfaceView -> {
                    attachedSurfaceView = videoOutput
                    attachedTextureView = null
                }
                is TextureView -> {
                    attachedTextureView = videoOutput
                    attachedSurfaceView = null
                }
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
            when (videoOutput) {
                is SurfaceView -> {
                    if (attachedSurfaceView === videoOutput) attachedSurfaceView = null
                    clearSurfaceViewCalls++
                }
                is TextureView -> {
                    if (attachedTextureView === videoOutput) attachedTextureView = null
                    clearTextureViewCalls++
                }
                null -> {
                    attachedSurfaceView = null
                    attachedTextureView = null
                }
            }
            return Futures.immediateVoidFuture()
        }
    }
}
