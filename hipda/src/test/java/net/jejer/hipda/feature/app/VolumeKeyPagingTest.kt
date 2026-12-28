package net.jejer.hipda.feature.app

import android.app.Application
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class VolumeKeyPagingTest {
    @Test
    fun volumeKeys_useTopHandlerOnceAndPairKeyUpAcrossPageChanges() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val down = KeyEvent.KEYCODE_VOLUME_DOWN
        val up = KeyEvent.KEYCODE_VOLUME_UP
        fun press(key: Int, repeat: Int = 0) = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, key, repeat).dispatch(activity, null, activity)
        fun release(key: Int) = KeyEvent(KeyEvent.ACTION_UP, key).dispatch(activity, null, activity)

        val pages = mutableListOf<Boolean>()
        val list = activity.registerVolumeKeyPageHandler(1) { pages.add(it) }
        val detail = activity.registerVolumeKeyPageHandler(2) { pages.add(it) }
        assertTrue(press(down))
        assertTrue(press(down, 1))
        activity.unregisterVolumeKeyPageHandler(detail)
        assertTrue(release(down))
        assertTrue(press(up))
        activity.unregisterVolumeKeyPageHandler(list)
        assertTrue(release(up))
        assertEquals(listOf(true, false), pages)
        assertFalse(press(down))
        assertFalse(release(down))
    }

    @Test
    fun focusedContentMayDeclinePagingAndFocusLossClearsConsumedKeys() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val key = KeyEvent.KEYCODE_VOLUME_UP
        val first = KeyEvent(KeyEvent.ACTION_DOWN, key)
        val release = KeyEvent(KeyEvent.ACTION_UP, key)
        activity.registerVolumeKeyPageHandler(1) { true }
        val video = activity.registerVolumeKeyPageHandler(2) { false }
        assertFalse(first.dispatch(activity, null, activity))
        assertFalse(release.dispatch(activity, null, activity))
        activity.unregisterVolumeKeyPageHandler(video)
        assertTrue(first.dispatch(activity, null, activity))
        activity.onWindowFocusChanged(false)
        assertFalse(release.dispatch(activity, null, activity))
    }
}
