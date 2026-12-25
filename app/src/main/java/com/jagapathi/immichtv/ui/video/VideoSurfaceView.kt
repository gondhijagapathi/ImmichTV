package com.jagapathi.immichtv.ui.video

import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.view.SurfaceControl
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.window.SurfaceSyncGroup
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Shows [player]'s video in a [SurfaceView] for unrotated tracks (zero-copy overlay, like media3's
 * `PlayerSurface`, without asking the window to leave out the hole the SurfaceView cuts for the
 * video). Android then splits the window into the parts around the video, and some TVs' display
 * hardware can only show a window that's a single rectangle (a Realtek-based one on Android 9 logs
 * "Visible region with 2 rects, only '1' supported"). With the video letterboxed, the full-screen
 * viewer vanished there: its black background, details and controls were gone and the grid showed
 * on either side of the video.
 *
 * For tracks carrying container rotation metadata (`rotationDegrees != 0`, such as vertical phone
 * videos encoded as landscape frames with a 90°/270° tag), this switches to a [TextureView]. Many
 * Android TV hardware composers ignore `MediaCodec`'s `KEY_ROTATION` buffer transform on
 * `SurfaceView` overlays (androidx/media#1065), causing vertical videos to render sideways and
 * stretched into the portrait-sized view. `TextureView` applies the `SurfaceTexture` transform
 * matrix on the GPU, so rotated videos display upright with the right aspect ratio.
 *
 * Surface attachment waits until the active media item's tracks are parsed so `MediaCodec`
 * configures directly against the matching surface type without switching mid-playback.
 */
@Composable
internal fun VideoSurfaceView(
    player: Player,
    modifier: Modifier = Modifier,
    onSurfaceReady: (() -> Unit)? = null
) {
    AndroidView(
        factory = ::VideoSurfaceFrame,
        modifier = modifier,
        onRelease = {
            it.onSurfaceReady = null
            it.player = null
        },
        update = {
            it.onSurfaceReady = onSurfaceReady
            it.player = player
        }
    )
}

internal enum class VideoSurfaceMode {
    None,
    SurfaceView,
    TextureView
}

internal fun normalizeRotationDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360

@OptIn(UnstableApi::class)
internal fun selectVideoSurfaceMode(tracks: Tracks): VideoSurfaceMode {
    var hasVideoTrack = false
    var unselectedRotation = 0
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO) continue
        for (i in 0 until group.length) {
            hasVideoTrack = true
            val rotation = normalizeRotationDegrees(group.getTrackFormat(i).rotationDegrees)
            if (group.isTrackSelected(i)) {
                return if (rotation == 0) VideoSurfaceMode.SurfaceView else VideoSurfaceMode.TextureView
            }
            if (unselectedRotation == 0 && rotation != 0) {
                unselectedRotation = rotation
            }
        }
    }
    if (!hasVideoTrack) return VideoSurfaceMode.None
    return if (unselectedRotation == 0) VideoSurfaceMode.SurfaceView else VideoSurfaceMode.TextureView
}

@OptIn(UnstableApi::class)
private fun isAudioOnlyTracks(tracks: Tracks): Boolean {
    var hasAudio = false
    for (group in tracks.groups) {
        if (group.type == C.TRACK_TYPE_VIDEO) return false
        if (group.type == C.TRACK_TYPE_AUDIO) hasAudio = true
    }
    return hasAudio
}

internal class VideoSurfaceFrame(context: Context) : FrameLayout(context) {
    private var surfaceSyncGroup: SurfaceSyncGroup? = null
    private val syncResizeRunnable = Runnable {
        if (Build.VERSION.SDK_INT == 34) syncResizeWithNextDraw()
    }

    internal var activeSurfaceView: SurfaceView? = null
        private set
    internal var activeTextureView: TextureView? = null
        private set
    internal var surfaceMode: VideoSurfaceMode = VideoSurfaceMode.None
        private set
    internal var onSurfaceReady: (() -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            val activePlayer = player ?: return
            if (!activePlayer.isCommandAvailable(Player.COMMAND_GET_TRACKS)) return
            val desiredMode = selectVideoSurfaceMode(tracks)
            applySurfaceMode(activePlayer, desiredMode)
            if (desiredMode == VideoSurfaceMode.None) {
                if (isAudioOnlyTracks(tracks)) onSurfaceReady?.invoke()
            } else if (hasReadySurface()) {
                onSurfaceReady?.invoke()
            }
        }

        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            if (width != 0 && height != 0 && surfaceMode != VideoSurfaceMode.None) {
                onSurfaceReady?.invoke()
            }
            if (Build.VERSION.SDK_INT == 34 && activeSurfaceView != null) {
                post(syncResizeRunnable)
            }
        }
    }

    var player: Player? = null
        set(value) {
            if (value === field) return
            removeCallbacks(syncResizeRunnable)
            finishSync()
            field?.let { previous ->
                previous.removeListener(listener)
                clearActiveSurface(previous)
            }
            field = value
            if (value != null) {
                value.addListener(listener)
                val canGetTracks = value.isCommandAvailable(Player.COMMAND_GET_TRACKS)
                val initialMode = if (canGetTracks) {
                    selectVideoSurfaceMode(value.currentTracks)
                } else {
                    VideoSurfaceMode.SurfaceView
                }
                applySurfaceMode(value, initialMode)
                if (!canGetTracks ||
                    hasReadySurface() ||
                    (initialMode == VideoSurfaceMode.None && isAudioOnlyTracks(value.currentTracks))
                ) {
                    onSurfaceReady?.invoke()
                }
            }
        }

    private fun hasReadySurface(): Boolean = when (surfaceMode) {
        VideoSurfaceMode.SurfaceView -> activeSurfaceView?.holder?.surface?.isValid == true
        VideoSurfaceMode.TextureView -> activeTextureView?.isAvailable == true
        VideoSurfaceMode.None -> false
    }

    private fun applySurfaceMode(activePlayer: Player, desiredMode: VideoSurfaceMode) {
        if (desiredMode == surfaceMode) return
        removeCallbacks(syncResizeRunnable)
        finishSync()
        clearActiveSurface(activePlayer)
        val canSetSurface = activePlayer.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)
        when (desiredMode) {
            VideoSurfaceMode.None -> Unit
            VideoSurfaceMode.SurfaceView -> {
                val view = object : SurfaceView(context) {
                    override fun dispatchDraw(canvas: Canvas) {
                        super.dispatchDraw(canvas)
                        finishSync()
                    }
                }
                addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                activeSurfaceView = view
                if (canSetSurface) activePlayer.setVideoSurfaceView(view)
            }
            VideoSurfaceMode.TextureView -> {
                val view = TextureView(context)
                addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                activeTextureView = view
                if (canSetSurface) activePlayer.setVideoTextureView(view)
            }
        }
        surfaceMode = desiredMode
    }

    private fun clearActiveSurface(activePlayer: Player) {
        val canSetSurface = activePlayer.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)
        activeSurfaceView?.let { view ->
            if (canSetSurface) activePlayer.clearVideoSurfaceView(view)
            removeView(view)
            activeSurfaceView = null
        }
        activeTextureView?.let { view ->
            if (canSetSurface) activePlayer.clearVideoTextureView(view)
            removeView(view)
            activeTextureView = null
        }
        surfaceMode = VideoSurfaceMode.None
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(syncResizeRunnable)
        finishSync()
        super.onDetachedFromWindow()
    }

    /** Keeps the hole out of the window's transparent region. See [VideoSurfaceView]. */
    override fun requestTransparentRegion(child: View?) = Unit

    private fun finishSync() {
        if (Build.VERSION.SDK_INT == 34) {
            surfaceSyncGroup?.markSyncReady()
            surfaceSyncGroup = null
        }
    }

    /**
     * On Android 14 a resized SurfaceView can show a frame at the wrong size
     * (https://github.com/androidx/media/issues/1237). Like media3's `PlayerSurface`, hold the
     * window's next frame until the SurfaceView has drawn at its new size.
     */
    @RequiresApi(34)
    private fun syncResizeWithNextDraw() {
        if (!isAttachedToWindow) return
        val surfaceView = activeSurfaceView ?: return
        val rootSurfaceControl = surfaceView.rootSurfaceControl ?: return
        finishSync()
        surfaceSyncGroup = SurfaceSyncGroup("ImmichTV-video-resize").apply { add(rootSurfaceControl) {} }
        surfaceView.invalidate()
        rootSurfaceControl.applyTransactionOnDraw(SurfaceControl.Transaction())
    }
}
