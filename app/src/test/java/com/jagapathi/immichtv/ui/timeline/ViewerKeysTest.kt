package com.jagapathi.immichtv.ui.timeline

import androidx.compose.ui.input.key.Key
import com.jagapathi.immichtv.ui.timeline.ViewerAction.FocusControls
import com.jagapathi.immichtv.ui.timeline.ViewerAction.LeaveControls
import com.jagapathi.immichtv.ui.timeline.ViewerAction.Next
import com.jagapathi.immichtv.ui.timeline.ViewerAction.Pause
import com.jagapathi.immichtv.ui.timeline.ViewerAction.Play
import com.jagapathi.immichtv.ui.timeline.ViewerAction.PlayPause
import com.jagapathi.immichtv.ui.timeline.ViewerAction.Previous
import com.jagapathi.immichtv.ui.timeline.ViewerAction.SeekBack
import com.jagapathi.immichtv.ui.timeline.ViewerAction.SeekForward
import com.jagapathi.immichtv.ui.timeline.ViewerAction.ToggleDetails
import com.jagapathi.immichtv.ui.timeline.ViewerAction.ToggleInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerKeysTest {

    private fun photo(key: Key) = viewerActionFor(key, isVideo = false, controlsFocused = false)
    private fun photoControls(key: Key) = viewerActionFor(key, isVideo = false, controlsFocused = true)
    private fun video(key: Key) = viewerActionFor(key, isVideo = true, controlsFocused = false)
    private fun videoControls(key: Key) = viewerActionFor(key, isVideo = true, controlsFocused = true)
    private fun slideshow(key: Key, focused: Boolean = false) =
        viewerActionFor(key, isVideo = false, controlsFocused = focused, isSlideshowActive = true)

    @Test
    fun `on a photo arrows browse, down focuses action bar, OK and up toggle details, Info opens drawer`() {
        assertEquals(Previous, photo(Key.DirectionLeft))
        assertEquals(Next, photo(Key.DirectionRight))
        assertEquals(FocusControls, photo(Key.DirectionDown))
        for (key in listOf(Key.DirectionUp, Key.DirectionCenter, Key.Enter, Key.NumPadEnter)) {
            assertEquals(ToggleDetails, photo(key))
        }
        assertEquals(ToggleInfo, photo(Key.Info))
        assertEquals(ToggleInfo, photo(Key.Menu))
        assertEquals(Previous, photo(Key.MediaPrevious))
        assertEquals(Next, photo(Key.MediaNext))
        assertEquals(null, photo(Key.MediaPlayPause))
        assertEquals(null, photo(Key.MediaFastForward))
    }

    @Test
    fun `while photo action bar has focus left, right and OK belong to it and up returns to photo`() {
        for (key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter, Key.Enter)) {
            assertEquals(null, photoControls(key))
        }
        assertEquals(LeaveControls, photoControls(Key.DirectionUp))
        assertEquals(ToggleInfo, photoControls(Key.Info))
    }

    @Test
    fun `on a video left and right seek, OK plays or pauses, down reaches controls, and Info opens drawer`() {
        assertEquals(SeekBack, video(Key.DirectionLeft))
        assertEquals(SeekForward, video(Key.DirectionRight))
        assertEquals(PlayPause, video(Key.DirectionCenter))
        assertEquals(PlayPause, video(Key.Enter))
        assertEquals(ToggleDetails, video(Key.DirectionUp))
        assertEquals(FocusControls, video(Key.DirectionDown))
        assertEquals(ToggleInfo, video(Key.Info))
        assertEquals(null, video(Key.Back))
    }

    @Test
    fun `while the video controls have focus the arrows and OK are left to them`() {
        for (key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter, Key.Enter)) {
            assertEquals(null, videoControls(key))
        }
        assertEquals(LeaveControls, videoControls(Key.DirectionUp))
    }

    @Test
    fun `media keys work on a video wherever the focus is`() {
        for (action in listOf(::video, ::videoControls)) {
            assertEquals(PlayPause, action(Key.MediaPlayPause))
            assertEquals(Play, action(Key.MediaPlay))
            assertEquals(Pause, action(Key.MediaPause))
            assertEquals(SeekForward, action(Key.MediaFastForward))
            assertEquals(SeekBack, action(Key.MediaRewind))
            assertEquals(Next, action(Key.MediaNext))
            assertEquals(Previous, action(Key.MediaPrevious))
        }
    }

    @Test
    fun `slideshow routes arrows, pause-resume, HUD focus, and media keys`() {
        assertEquals(Previous, slideshow(Key.DirectionLeft))
        assertEquals(Next, slideshow(Key.DirectionRight))
        assertEquals(PlayPause, slideshow(Key.DirectionCenter))
        assertEquals(PlayPause, slideshow(Key.MediaPlayPause))
        assertEquals(Play, slideshow(Key.MediaPlay))
        assertEquals(Pause, slideshow(Key.MediaPause))
        assertEquals(FocusControls, slideshow(Key.DirectionDown))
        assertEquals(ToggleDetails, slideshow(Key.DirectionUp))

        assertEquals(null, slideshow(Key.DirectionLeft, focused = true))
        assertEquals(null, slideshow(Key.DirectionCenter, focused = true))
        assertEquals(LeaveControls, slideshow(Key.DirectionUp, focused = true))
        assertEquals(PlayPause, slideshow(Key.MediaPlayPause, focused = true))
        assertEquals(Next, slideshow(Key.MediaNext, focused = true))

        // On a video inside slideshow mode, Left/Right jump slides instead of seeking and Info/Menu are ignored.
        assertEquals(Previous, viewerActionFor(Key.DirectionLeft, isVideo = true, controlsFocused = false, isSlideshowActive = true))
        assertEquals(Next, viewerActionFor(Key.DirectionRight, isVideo = true, controlsFocused = false, isSlideshowActive = true))
        assertEquals(null, viewerActionFor(Key.Info, isVideo = true, controlsFocused = false, isSlideshowActive = true))
        assertEquals(null, viewerActionFor(Key.Menu, isVideo = false, controlsFocused = false, isSlideshowActive = true))
    }
}
