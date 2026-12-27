package net.jejer.hipda.feature.threaddetail.media

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient.CustomViewCallback
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.WindowInsetsControllerCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class InlineVideoFullscreenTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    private lateinit var activity: ComponentActivity
    private lateinit var root: ViewGroup
    private lateinit var player: InlineVideoFullscreen

    @Before
    fun setUp() {
        activity = controller.setup().get()
        val inline = FrameLayout(activity)
        activity.setContentView(inline)
        root = activity.findViewById(android.R.id.content)
        player = InlineVideoFullscreen(inline, WebView(activity).also { inline.addView(it) })
    }

    @After
    fun tearDown() {
        player.release()
        controller.pause().stop().destroy()
    }

    @Test
    fun customView_usesActivityWindowAndBackReleasesReentrantCallbackOnce() {
        val original = activity.requestedOrientation
        val custom = View(activity)
        var hidden = 0
        val callback = CustomViewCallback {
            hidden++
            player.onHideCustomView()
        }
        player.onShowCustomView(custom, callback)
        player.onShowCustomView(custom, callback)
        assertEquals(0, hidden)
        assertSame(root, custom.parent.parent)
        assertSame(player.inlineHost, player.webView.parent)
        assertSame(player.webView.rootView, custom.rootView)
        activity.onBackPressedDispatcher.onBackPressed()
        player.onHideCustomView()
        assertEquals(1, hidden)
        assertNull(custom.parent)
        assertEquals(1, root.childCount)
        assertEquals(original, activity.requestedOrientation)
    }

    @Test
    fun toolbarThenCustomView_reusesOverlayAndReleaseDoesNotReattachDeadPlayer() {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        player.enterFullscreen()
        assertEquals(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, bars.systemBarsBehavior)
        val overlay = player.webView.parent
        assertNotSame(player.inlineHost, overlay)
        assertSame(root, overlay.parent)
        val custom = View(activity)
        var hidden = 0
        player.onShowCustomView(custom) { hidden++ }
        assertSame(overlay, custom.parent)
        player.release()
        player.release()
        assertTrue(player.isReleased)
        assertEquals(1, hidden)
        assertNull(custom.parent)
        assertNull(player.webView.parent)
        assertEquals(1, root.childCount)
        assertEquals(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT, bars.systemBarsBehavior)
    }

    @Test
    fun systemBars_rememberStatusAndNavigationVisibilitySeparately() {
        for (visible in listOf(0, Type.statusBars(), Type.navigationBars(), Type.statusBars() or Type.navigationBars())) {
            val insets = WindowInsetsCompat.Builder()
                .setVisible(Type.statusBars(), (visible and Type.statusBars()) != 0)
                .setVisible(Type.navigationBars(), (visible and Type.navigationBars()) != 0)
                .build()
            assertEquals(visible, visibleVideoSystemBars(insets) and (Type.statusBars() or Type.navigationBars()))
        }
        assertEquals(Type.systemBars(), visibleVideoSystemBars(null))
    }

    @Test
    fun failureExitsFullscreenRestoresWindowAndCannotBeOverwrittenByLateReady() {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val original = activity.requestedOrientation
        val behavior = bars.systemBarsBehavior
        var hidden = 0
        player.onShowCustomView(View(activity)) { hidden++ }
        player.markFailed()
        player.markReady()
        player.enterFullscreen()
        assertEquals(VideoLoadState.Failed, player.loadState)
        assertEquals(1, hidden)
        assertEquals(1, root.childCount)
        assertSame(player.inlineHost, player.webView.parent)
        assertEquals(original, activity.requestedOrientation)
        assertEquals(behavior, bars.systemBarsBehavior)
    }

    @Test
    fun rejectedSecondView_isNotifiedAsynchronouslyAndLeavesFirstViewAlone() {
        val first = View(activity)
        var firstHidden = 0
        var secondHidden = 0
        player.onShowCustomView(first) { firstHidden++ }
        player.onShowCustomView(View(activity)) { secondHidden++ }
        assertEquals(0, secondHidden)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, secondHidden)
        assertEquals(0, firstHidden)
        player.onHideCustomView()
        assertEquals(1, firstHidden)
        player.enterFullscreen()
        activity.onBackPressedDispatcher.onBackPressed()
        assertSame(player.inlineHost, player.webView.parent)
    }
}
