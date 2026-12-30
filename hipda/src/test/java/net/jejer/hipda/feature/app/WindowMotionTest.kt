package net.jejer.hipda.feature.app

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import java.time.Duration
import java.util.concurrent.TimeUnit
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.motion.HiWindowMotionScale
import net.jejer.hipda.ui.designsystem.motion.readAnimatorDurationScale
import org.junit.Assert.assertEquals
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
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = controller.get()
        val resolver = activity.contentResolver
        val scaleKey = Settings.Global.ANIMATOR_DURATION_SCALE
        val originalScale = Settings.Global.getString(resolver, scaleKey)
        val motion = HiWindowMotionScale()
        try {
            Settings.Global.putFloat(resolver, scaleKey, 0.5f)
            activity.setHiWindowContent(motion) {
                NextAppRoot(
                    settingsFlow = harness.settingsRepo.settings,
                    currentAccountFlow = harness.authRepo.currentAccount,
                    smsUnreadCountFlow = harness.smsUnread,
                    notifyUnreadCountFlow = harness.notifyUnread,
                    hostViewModel = harness.hostViewModel,
                    forumViewModel = harness.forumViewModel,
                )
            }
            controller.start().resume().visible()
            fun assertScale(expected: Float) {
                ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
                val settings = harness.settingsRepo.settingsFlow.value
                assertEquals(
                    "system=${readAnimatorDurationScale(activity)}, app=${settings.animationsEnabled}, eInk=${settings.eInkModeEnabled}",
                    expected, motion.scaleFactor, 0f,
                )
            }
            assertScale(0f)
            assertEquals(1, harness.threadListRepo.refreshCalls.get())
            controller.pause().stop()
            harness.settingsRepo.updateSettings { it.copy(animationsEnabled = true) }
            controller.restart().resume()
            assertScale(0.5f)
            for (systemScale in listOf(0f, 1f)) {
                Settings.Global.putFloat(resolver, scaleKey, systemScale)
                resolver.notifyChange(Settings.Global.getUriFor(scaleKey), null)
                assertScale(systemScale)
            }
            // 同一个 Activity 的窗口重新挂载，再切换墨水屏，确认后续状态仍能提交到界面。
            val decor = activity.window.decorView
            val params = decor.layoutParams
            activity.windowManager.removeViewImmediate(decor)
            ShadowLooper.idleMainLooper(32, TimeUnit.MILLISECONDS)
            activity.windowManager.addView(decor, params)
            assertScale(1f)
            harness.settingsRepo.updateSettings { it.copy(eInkModeEnabled = true) }
            assertScale(0f)
            harness.settingsRepo.updateSettings { it.copy(eInkModeEnabled = false) }
            assertScale(1f)
            assertEquals("恢复窗口不应重新拉取帖子列表", 1, harness.threadListRepo.refreshCalls.get())
        } finally {
            controller.pause().stop().destroy()
            Settings.Global.putString(resolver, scaleKey, originalScale)
        }
    }
}
