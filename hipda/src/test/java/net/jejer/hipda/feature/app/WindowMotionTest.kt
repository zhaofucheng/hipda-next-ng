package net.jejer.hipda.feature.app

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import java.time.Duration
import java.util.concurrent.TimeUnit
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.motion.HiWindowMotionScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class WindowMotionTest {
    @Test
    fun appMotionSwitch_updatesWindowAndHonorsEInkWithoutRestart() {
        // The activity uses Android's frame clock. Give it advancing vsyncs independent of ComposeTestRule.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val harness = MultiPaneTestHarness(initialSettings = AppSettings(animationsEnabled = false))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val motion = HiWindowMotionScale()
        val parent = activity.window.decorView.createLifecycleAwareWindowRecomposer(motion, activity.lifecycle)
        try {
            activity.setContent(parent = parent) {
                NextAppRoot(
                    settingsFlow = harness.settingsRepo.settings,
                    currentAccountFlow = harness.authRepo.currentAccount,
                    smsUnreadCountFlow = harness.smsUnread,
                    notifyUnreadCountFlow = harness.notifyUnread,
                    hostViewModel = harness.hostViewModel,
                    forumViewModel = harness.forumViewModel,
                )
            }
            fun settle() = ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
            settle()
            assertEquals(0f, motion.scaleFactor, 0f)
            harness.settingsRepo.updateSettings { it.copy(animationsEnabled = true) }
            settle()
            assertTrue(motion.scaleFactor > 0f)
            harness.settingsRepo.updateSettings { it.copy(eInkModeEnabled = true) }
            settle()
            assertEquals(0f, motion.scaleFactor, 0f)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
