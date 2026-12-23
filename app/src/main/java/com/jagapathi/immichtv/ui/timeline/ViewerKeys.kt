package com.jagapathi.immichtv.ui.timeline

import androidx.compose.ui.input.key.Key

/** Something a remote key does in the [AssetViewer]. */
internal enum class ViewerAction {
    Previous,
    Next,
    ToggleDetails,
    ToggleInfo,
    SeekBack,
    SeekForward,
    PlayPause,
    Play,
    Pause,

    /** Shows the bottom controls/actions and moves focus onto them. */
    FocusControls,

    /** Moves focus off the bottom controls/actions, back to the media canvas. */
    LeaveControls
}

/**
 * What [key] does in the viewer.
 *
 * - On a photo: left and right move through the timeline, up and OK toggle the details bar, down
 *   moves focus onto the photo action bar (Slideshow, Live Photo, Stack, Info), and Info/Menu
 *   toggles the EXIF details drawer.
 * - On a video: left and right seek, OK plays or pauses, up toggles details, down focuses the video
 *   controls, and Info/Menu toggles the EXIF details drawer.
 * - In slideshow mode: left/right jump slides, OK / PlayPause pauses or resumes, down focuses the
 *   slideshow HUD, and up toggles the caption overlay (or leaves the HUD when focused).
 *
 * While bottom controls have focus, arrows and OK belong to the controls, and up returns focus to
 * the media canvas. Media keys always work. Returns null for keys the viewer doesn't handle.
 */
internal fun viewerActionFor(
    key: Key,
    isVideo: Boolean,
    controlsFocused: Boolean,
    isSlideshowActive: Boolean = false
): ViewerAction? {
    when (key) {
        Key.MediaNext -> return ViewerAction.Next
        Key.MediaPrevious -> return ViewerAction.Previous
    }
    if (isSlideshowActive) {
        return when (key) {
            Key.MediaPlayPause -> ViewerAction.PlayPause
            Key.MediaPlay -> ViewerAction.Play
            Key.MediaPause -> ViewerAction.Pause
            else -> if (controlsFocused) {
                if (key == Key.DirectionUp) ViewerAction.LeaveControls else null
            } else {
                when (key) {
                    Key.DirectionRight -> ViewerAction.Next
                    Key.DirectionLeft -> ViewerAction.Previous
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> ViewerAction.PlayPause
                    Key.DirectionDown -> ViewerAction.FocusControls
                    Key.DirectionUp -> ViewerAction.ToggleDetails
                    else -> null
                }
            }
        }
    }
    if (key == Key.Info || key == Key.Menu) {
        return ViewerAction.ToggleInfo
    }
    if (!isVideo) {
        if (controlsFocused) {
            return if (key == Key.DirectionUp) ViewerAction.LeaveControls else null
        }
        return when (key) {
            Key.DirectionRight -> ViewerAction.Next
            Key.DirectionLeft -> ViewerAction.Previous
            Key.DirectionDown -> ViewerAction.FocusControls
            Key.DirectionUp, Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                ViewerAction.ToggleDetails
            else -> null
        }
    }
    return when (key) {
        Key.MediaPlayPause -> ViewerAction.PlayPause
        Key.MediaPlay -> ViewerAction.Play
        Key.MediaPause -> ViewerAction.Pause
        Key.MediaFastForward -> ViewerAction.SeekForward
        Key.MediaRewind -> ViewerAction.SeekBack
        else -> if (controlsFocused) {
            if (key == Key.DirectionUp) ViewerAction.LeaveControls else null
        } else {
            when (key) {
                Key.DirectionRight -> ViewerAction.SeekForward
                Key.DirectionLeft -> ViewerAction.SeekBack
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> ViewerAction.PlayPause
                Key.DirectionUp -> ViewerAction.ToggleDetails
                Key.DirectionDown -> ViewerAction.FocusControls
                else -> null
            }
        }
    }
}
