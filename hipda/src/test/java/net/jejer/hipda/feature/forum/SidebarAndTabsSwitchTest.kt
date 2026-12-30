package net.jejer.hipda.feature.forum

import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class SidebarAndTabsSwitchTest {

    @Test
    fun settingsGroup_separatesNetworkFromImageStorage() {
        assertEquals(
            listOf(
                SettingsGroup.Appearance,
                SettingsGroup.PageLayout,
                SettingsGroup.Typography,
                SettingsGroup.EInk,
                SettingsGroup.ReadingAndInteraction,
                SettingsGroup.ForumAndPost,
                SettingsGroup.UsersAndFilter,
                SettingsGroup.Notification,
                SettingsGroup.NetworkAndDns,
                SettingsGroup.NetworkAndCache,
                SettingsGroup.About,
            ),
            SettingsGroup.entries,
        )
    }

    @Test
    fun forumMetadata_usesShortTopBarTitlesOnlyForDAndBS() {
        val discovery = ForumMetadataRegistry.resolve(2)
        assertEquals("Discovery", discovery.fullName)
        assertEquals("D版", discovery.topBarTitle)

        val buySell = ForumMetadataRegistry.resolve(6)
        assertEquals("Buy & Sell", buySell.fullName)
        assertEquals("BS", buySell.topBarTitle)

        val geek = ForumMetadataRegistry.resolve(7)
        assertEquals("Geek Talks", geek.fullName)
        assertEquals("Geek Talks", geek.topBarTitle)
    }
}
