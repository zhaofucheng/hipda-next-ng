package net.jejer.hipda.data.pin

import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.ThreadListLayout
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.glass.assertWcagContrastAtLeast
import net.jejer.hipda.ui.designsystem.hiColorSchemeFromSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PinnedThreadsAndNgDefaultsTest {

    @Before
    fun setUp() {
        PinnedThreadsStore.clearInMemoryForTest()
    }

    @Test
    fun pinnedThreadsStore_togglesDeduplicatesAndCapsAtMaxItems() {
        assertTrue(PinnedThreadsStore.toggle(PinnedThreadEntry(tid = "1001", title = "测试贴一")))
        assertTrue(PinnedThreadsStore.isPinned("1001"))
        assertEquals(1, PinnedThreadsStore.entries.value.size)

        // Toggle again removes it.
        assertFalse(PinnedThreadsStore.toggle(PinnedThreadEntry(tid = "1001", title = "测试贴一")))
        assertFalse(PinnedThreadsStore.isPinned("1001"))

        // Capped at MAX_ITEMS.
        repeat(PinnedThreadsStore.MAX_ITEMS + 5) { idx ->
            PinnedThreadsStore.toggle(PinnedThreadEntry(tid = "${2000 + idx}", title = "贴 $idx"))
        }
        assertEquals(PinnedThreadsStore.MAX_ITEMS, PinnedThreadsStore.entries.value.size)
        assertEquals("${2000 + PinnedThreadsStore.MAX_ITEMS + 4}", PinnedThreadsStore.entries.value.first().tid)
    }

    @Test
    fun ngDefaults_matchRequestedDefaultsAndClassicPalette() {
        val defaults = AppSettings()
        assertTrue(defaults.pureBlack)
        assertEquals(LightBackground.NG_CLASSIC, defaults.lightBackground)
        assertEquals(AppSettings.THEME_SEED_HIPDA, defaults.themeSeed)
        assertEquals(ThreadListLayout.AVATAR, defaults.threadListLayout)
        assertFalse(defaults.threadListZebra)
        assertEquals(ForumSwitchStyle.SIDEBAR, defaults.forumSwitchStyle)
        assertTrue(defaults.refreshOnForumSwitch)
        assertEquals(net.jejer.hipda.data.settings.DirectConnectMode.IPV4_ONLY, defaults.directConnectMode)
        assertEquals(listOf(2, 6), defaults.followedForums)

        val scheme = hiColorSchemeFromSeed(
            seedColor = HiColorPresets.Brand.color,
            darkTheme = false,
            lightBackground = HiLightBackground.NG_CLASSIC,
        )
        assertEquals(HiNgClassicTokens.BrandBlue, HiColorPresets.Brand.color)
        assertEquals(HiNgClassicTokens.BrandBlue, scheme.primary)
        assertWcagContrastAtLeast(4.5f, scheme.primary, scheme.onPrimary, "NG brand onPrimary")
        assertEquals(HiNgClassicTokens.WindowBackground, scheme.background)
        assertEquals(HiNgClassicTokens.TextPrimary, scheme.onSurface)
        assertEquals(HiNgClassicTokens.TopBarBackground, scheme.surfaceContainer)

        val redScheme = hiColorSchemeFromSeed(
            seedColor = HiColorPresets.Red.color,
            darkTheme = false,
            lightBackground = HiLightBackground.NG_CLASSIC,
        )
        assertEquals(HiColorPresets.Red.color, redScheme.primary)
    }
}
