package net.jejer.hipda.data.readlater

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

class ReadLaterAndNgDefaultsTest {

    @Before
    fun setUp() {
        ReadLaterStore.clearInMemoryForTest()
    }

    @Test
    fun readLaterDeduplicatesRestoresAndNeverEvictsAtCapacity() {
        assertTrue(ReadLaterStore.add(ReadLaterEntry(tid = "1001", title = "测试贴一")))
        assertTrue(ReadLaterStore.contains("1001"))
        assertEquals(1, ReadLaterStore.entries.value.size)

        assertTrue(ReadLaterStore.add(ReadLaterEntry("1001", "新标题")))
        val undo = ReadLaterStore.remove("1001")
        assertFalse(ReadLaterStore.contains("1001"))
        undo()
        assertEquals("新标题", ReadLaterStore.entries.value.single().title)
        ReadLaterStore.remove()
        // Capped at MAX_ITEMS.
        repeat(ReadLaterStore.MAX_ITEMS + 5) { idx ->
            ReadLaterStore.add(ReadLaterEntry(tid = "${2000 + idx}", title = "贴 $idx"))
        }
        assertEquals(ReadLaterStore.MAX_ITEMS, ReadLaterStore.entries.value.size)
        assertEquals("${2000 + ReadLaterStore.MAX_ITEMS - 1}", ReadLaterStore.entries.value.first().tid)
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
