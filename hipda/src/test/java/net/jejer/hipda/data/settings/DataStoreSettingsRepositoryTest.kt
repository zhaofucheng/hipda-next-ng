package net.jejer.hipda.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.test
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreSettingsRepositoryTest {

    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    private fun createDataStore(
        file: File,
        scope: CoroutineScope,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler(
            produceNewData = { emptyPreferences() },
        ),
        scope = scope,
        produceFile = { file },
    )

    private fun newSettingsFile(name: String = "settings.preferences_pb"): File =
        File(tempFolder.newFolder(), name)

    private val customDoh = DohServer(
        name = "自定义 DNS",
        url = "https://dns.example.org/personal/dns-query",
        bootstrapIps = listOf("1.1.1.1", "2606:4700:4700::1111"),
        post = true,
    )
    private val selectedDoh = DohSettings(custom = listOf(customDoh)).select(customDoh)

    @Test
    fun linkedSizes_useCommonRangeAndPersistTogether() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        repo.setLinkTitleBodyFontSize(false)
        repo.setBodyFontSizeSp(12)
        repo.setTitleFontSizeSp(23)
        for ((input, expected) in listOf(12 to 13, 19 to 19, 32 to 28)) {
            repo.setLinkedFontSizeSp(input)
            val saved = DataStoreSettingsRepository(store).settings.first()
            assertEquals(true, saved.linkTitleBodyFontSize)
            assertEquals(expected, saved.titleFontSizeSp)
            assertEquals(expected, saved.bodyFontSizeSp)
        }
    }

    @Test
    fun explicitResetPreservesPermissionPromptOnly() = runTest {
        val repository = DataStoreSettingsRepository(createDataStore(newSettingsFile(), backgroundScope))
        repository.setNotificationsEnabled(false)
        repository.setNotificationPermissionPrompted(true)
        repository.setTailText("custom")
        repository.setFollowedForums(emptyList())
        val expected = AppSettings(notificationPermissionPrompted = true)
        assertEquals(expected, repository.restoreDefaults())
        assertEquals(expected, repository.settings.first())
    }

    @Test
    fun temporaryLandscape_survivesRepositoryRecreationAndManualOverride() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val first = DataStoreSettingsRepository(store)
        first.setScreenOrientation(ScreenOrientationMode.PORTRAIT)
        first.setShellLayoutMode(ShellLayoutMode.THREE_PANE, canRotateToThreePane = true)
        val recreated = DataStoreSettingsRepository(store)
        assertEquals(ScreenOrientationMode.PORTRAIT, recreated.settings.first().autoOrientationReturnTarget)
        assertEquals(ScreenOrientationMode.LANDSCAPE, recreated.settings.first().screenOrientation)
        recreated.setShellLayoutMode(ShellLayoutMode.SIDEBAR_SINGLE)
        assertEquals(ScreenOrientationMode.PORTRAIT, recreated.settings.first().screenOrientation)
        recreated.setShellLayoutMode(ShellLayoutMode.THREE_PANE, canRotateToThreePane = true)
        recreated.setScreenOrientation(ScreenOrientationMode.LANDSCAPE)
        recreated.setShellLayoutMode(ShellLayoutMode.AUTO)
        assertEquals(ScreenOrientationMode.LANDSCAPE, recreated.settings.first().screenOrientation)
        assertEquals(null, recreated.settings.first().autoOrientationReturnTarget)
    }

    @Test
    fun freshInstall_emitsAllDefaultSettings() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            val settings = awaitItem()
            assertEquals(AppSettings(), settings)

            // 外观与阅读
            assertEquals(ThemeMode.SYSTEM, settings.themeMode)
            assertTrue(settings.pureBlack)
            assertEquals(LightBackground.NG_CLASSIC, settings.lightBackground)
            assertEquals(AppSettings.THEME_SEED_HIPDA, settings.themeSeed)
            assertFalse(settings.navBarTinted)
            assertEquals(ThreadListLayout.AVATAR, settings.threadListLayout)
            assertEquals(ThreadListOrder.AUTHOR_TOP, settings.threadListOrder)
            assertEquals(ThreadListTime.LAST_REPLY, settings.threadListTime)
            assertFalse(settings.threadListZebra)
            assertEquals(BlacklistDisplayMode.MARK, settings.blacklistDisplayMode)
            assertEquals(2, settings.fontStep)
            assertEquals(LineSpacing.STANDARD, settings.lineSpacing)
            assertTrue(settings.swipeBackEnabled)

            // 论坛与发帖
            assertEquals(listOf(2, 6), settings.followedForums)
            assertEquals(ForumSwitchStyle.SIDEBAR, settings.forumSwitchStyle)
            assertTrue(settings.refreshOnForumSwitch)
            assertTrue(settings.showStickyThreads)
            assertEquals(emptyMap<Int, Boolean>(), settings.sortByPostTime)
            assertFalse(settings.isSortByPostTime(2))
            assertFalse(settings.tailEnabled)
            assertEquals("", settings.tailText)
            assertEquals("", settings.tailUrl)

            // 通知与免打扰
            assertTrue(settings.notificationsEnabled)
            assertFalse(settings.silentModeEnabled)
            assertEquals(22 * 60, settings.silentBeginMinutes)
            assertEquals(8 * 60, settings.silentEndMinutes)

            // 网络与缓存
            assertEquals("https://www.4d4y.com", settings.forumServer)
            assertEquals(DohSettings(), settings.doh)
            assertEquals(500, settings.imageCacheLimitMb)

            // 界面状态
            assertEquals(PaneSplit.DEFAULT, settings.paneSplitPortrait)
            assertEquals(PaneSplit.DEFAULT, settings.paneSplitLandscape)
            assertFalse(settings.sidebarCollapsedPortrait)
            assertFalse(settings.sidebarCollapsedLandscape)
            assertTrue(settings.sidebarQuickTogglesExpanded)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun appearanceSetters_emitUpdatedFlowValues() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            assertEquals(AppSettings(), awaitItem())

            repository.setThemeMode(ThemeMode.DARK)
            assertEquals(ThemeMode.DARK, awaitItem().themeMode)

            repository.setThemeMode(ThemeMode.LIGHT)
            assertEquals(ThemeMode.LIGHT, awaitItem().themeMode)

            repository.setPureBlack(false)
            assertFalse(awaitItem().pureBlack)

            repository.setPureBlack(true)
            assertTrue(awaitItem().pureBlack)

            repository.setLightBackground(LightBackground.PURE_WHITE)
            assertEquals(LightBackground.PURE_WHITE, awaitItem().lightBackground)

            repository.setLightBackground(LightBackground.WARM_PAPER)
            assertEquals(LightBackground.WARM_PAPER, awaitItem().lightBackground)

            repository.setLightBackground(LightBackground.PALE_GREEN)
            assertEquals(LightBackground.PALE_GREEN, awaitItem().lightBackground)

            repository.setLightBackground(LightBackground.STANDARD)
            assertEquals(LightBackground.STANDARD, awaitItem().lightBackground)

            repository.setThemeSeed("ocean_blue")
            assertEquals("ocean_blue", awaitItem().themeSeed)

            repository.setNavBarTinted(true)
            assertTrue(awaitItem().navBarTinted)

            repository.setBlacklistDisplayMode(BlacklistDisplayMode.HIDE)
            assertEquals(BlacklistDisplayMode.HIDE, awaitItem().blacklistDisplayMode)

            repository.setFontStep(4)
            assertEquals(4, awaitItem().fontStep)

            repository.setLineSpacing(LineSpacing.LOOSE)
            assertEquals(LineSpacing.LOOSE, awaitItem().lineSpacing)

            repository.setLineSpacing(LineSpacing.COMPACT)
            assertEquals(LineSpacing.COMPACT, awaitItem().lineSpacing)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun restrictedForumOrder_isScopedToAccountAndRemovedIndependently() = runTest {
        val repository = DataStoreSettingsRepository(createDataStore(newSettingsFile(), backgroundScope))
        val shared = listOf(2, 6)
        repository.setForumOrder(shared, "11", mapOf(5 to 0, 59 to 2))
        repository.setForumOrder(shared, "22", mapOf(65 to 2))
        val both = repository.settings.first()
        assertEquals(shared, both.followedForums)
        assertEquals(mapOf("11" to mapOf(5 to 0, 59 to 2), "22" to mapOf(65 to 2)), both.restrictedForumPositions)
        repository.setForumOrder(shared, "11", emptyMap())
        assertEquals(mapOf("22" to mapOf(65 to 2)), repository.settings.first().restrictedForumPositions)
    }

    @Test
    fun forumAndPostingSetters_emitUpdatedFlowValues() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            assertEquals(AppSettings(), awaitItem())

            repository.setFollowedForums(listOf(59, 7, 2))
            assertEquals(listOf(59, 7, 2), awaitItem().followedForums)

            repository.setShowStickyThreads(false)
            assertFalse(awaitItem().showStickyThreads)

            repository.setSortByPostTime(fid = 2, sortByPostTime = true)
            val afterFirstSort = awaitItem()
            assertEquals(mapOf(2 to true), afterFirstSort.sortByPostTime)
            assertTrue(afterFirstSort.isSortByPostTime(2))

            repository.setSortByPostTime(fid = 6, sortByPostTime = false)
            assertEquals(mapOf(2 to true, 6 to false), awaitItem().sortByPostTime)

            repository.setSortByPostTime(fid = 2, sortByPostTime = false)
            val afterToggleSort = awaitItem()
            assertEquals(mapOf(2 to false, 6 to false), afterToggleSort.sortByPostTime)
            assertFalse(afterToggleSort.isSortByPostTime(2))

            repository.setTailEnabled(true)
            assertTrue(awaitItem().tailEnabled)

            repository.setTailText("来自 hipda-next")
            assertEquals("来自 hipda-next", awaitItem().tailText)

            repository.setTailUrl("https://www.4d4y.com/forum/viewthread.php?tid=1579403")
            assertEquals(
                "https://www.4d4y.com/forum/viewthread.php?tid=1579403",
                awaitItem().tailUrl,
            )

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun notificationNetworkAndUiStateSetters_emitUpdatedFlowValues() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            assertEquals(AppSettings(), awaitItem())

            repository.setNotificationsEnabled(false)
            assertFalse(awaitItem().notificationsEnabled)

            repository.setSilentModeEnabled(true)
            assertTrue(awaitItem().silentModeEnabled)

            repository.setSilentBeginMinutes(23 * 60 + 30)
            assertEquals(23 * 60 + 30, awaitItem().silentBeginMinutes)

            repository.setSilentEndMinutes(7 * 60 + 15)
            assertEquals(7 * 60 + 15, awaitItem().silentEndMinutes)

            repository.setForumServer("https://mirror.4d4y.com/")
            assertEquals("https://mirror.4d4y.com", awaitItem().forumServer)

            repository.setImageCacheLimitMb(1024)
            assertEquals(1024, awaitItem().imageCacheLimitMb)

            repository.setPaneSplitPortrait(PaneSplit.COLLAPSED)
            assertEquals(PaneSplit.COLLAPSED, awaitItem().paneSplitPortrait)

            repository.setPaneSplitLandscape(PaneSplit.BALANCED)
            assertEquals(PaneSplit.BALANCED, awaitItem().paneSplitLandscape)

            repository.setSidebarCollapsedPortrait(true)
            assertTrue(awaitItem().sidebarCollapsedPortrait)

            repository.setSidebarCollapsedLandscape(true)
            assertTrue(awaitItem().sidebarCollapsedLandscape)

            repository.setSidebarCollapsedPortrait(false)
            assertFalse(awaitItem().sidebarCollapsedPortrait)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun legacyDirectConnectSwitchMigratesUntilUserChoosesANewMode() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val previous = net.jejer.hipda.data.network.DirectConnectConfig.mode
        try {
            assertEquals(DirectConnectMode.SYSTEM, repo.settings.first().directConnectMode)
            store.edit { it[SettingsPreferenceKeys.AUTO_DIRECT_CONNECT_ENABLED] = true }
            assertEquals(DirectConnectMode.SMART, repo.settings.first().directConnectMode)
            repo.setDoh(selectedDoh, AppSettings.DEFAULT_FORUM_SERVER)
            assertEquals(DirectConnectMode.SMART, repo.settings.first().directConnectMode)
            assertEquals(DirectConnectMode.SMART, net.jejer.hipda.data.network.DirectConnectConfig.mode)
            store.edit { it[SettingsPreferenceKeys.AUTO_DIRECT_CONNECT_ENABLED] = false }
            assertEquals(DirectConnectMode.SYSTEM, repo.settings.first().directConnectMode)
            for (mode in DirectConnectMode.entries) {
                repo.setDirectConnectMode(mode)
                assertEquals(mode, DataStoreSettingsRepository(store).settings.first().directConnectMode)
            }
        } finally {
            net.jejer.hipda.data.network.DirectConnectConfig.mode = previous
        }
    }

    @Test
    fun recreatingRepository_persistsAllModifiedValues() = runTest {
        val file = newSettingsFile()
        val scope1 = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val expected = try {
            val repo1: SettingsRepository = DataStoreSettingsRepository(createDataStore(file, scope1))

            repo1.setThemeMode(ThemeMode.DARK)
            repo1.setDarkBackground(DarkBackground.GRAY)
            repo1.setLightBackground(LightBackground.WARM_PAPER)
            repo1.setThemeSeed("emerald")
            repo1.setNavBarTinted(false)
            repo1.setThreadListOrder(ThreadListOrder.TITLE_TOP)
            repo1.setFontStep(3)
            repo1.setLineSpacing(LineSpacing.LOOSE)
            repo1.setSwipeBackEnabled(false)
            repo1.setFollowedForums(listOf(60, 7, 59, 2))
            repo1.setShowStickyThreads(false)
            repo1.setSortByPostTime(2, true)
            repo1.setSortByPostTime(7, false)
            repo1.setTailEnabled(true)
            repo1.setTailText("Android")
            repo1.setTailUrl("https://www.4d4y.com")
            repo1.setNotificationsEnabled(false)
            repo1.setSilentModeEnabled(true)
            repo1.setSilentBeginMinutes(21 * 60)
            repo1.setSilentEndMinutes(6 * 60 + 30)
            repo1.setForumServer("https://alt.4d4y.com")
            repo1.setDoh(selectedDoh, "https://alt.4d4y.com")
            repo1.setPostImageQuality(PostImageQuality.WIFI_ONLY_HIGH)
            repo1.setThreadPrefetchEnabled(false)
            repo1.setImageCacheLimitMb(300)
            repo1.setPaneSplitPortrait(PaneSplit.COLLAPSED)
            repo1.setPaneSplitLandscape(PaneSplit.BALANCED)
            repo1.setSidebarCollapsedPortrait(true)
            repo1.setSidebarCollapsedLandscape(true)
            repo1.setSidebarQuickTogglesExpanded(false)

            repo1.settings.first()
        } finally {
            scope1.cancel()
            advanceUntilIdle()
            scope1.coroutineContext[Job]?.join()
        }

        val scope2 = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val repo2: SettingsRepository = DataStoreSettingsRepository(createDataStore(file, scope2))
            val restored = repo2.settings.first()
            assertEquals(expected, restored)
            assertEquals(selectedDoh, restored.doh)
            assertEquals(customDoh, restored.doh.selected)
            assertEquals(DarkBackground.GRAY, restored.darkBackground)
            assertFalse(restored.pureBlack)
            assertFalse(restored.navBarTinted)
            assertEquals(ThreadListOrder.TITLE_TOP, restored.threadListOrder)
            assertFalse(restored.swipeBackEnabled)
            assertEquals(LightBackground.WARM_PAPER, restored.lightBackground)
            assertEquals(listOf(60, 7, 59, 2), restored.followedForums)
            assertEquals(mapOf(2 to true, 7 to false), restored.sortByPostTime)
            assertEquals(PaneSplit.COLLAPSED, restored.paneSplitPortrait)
            assertEquals(PaneSplit.BALANCED, restored.paneSplitLandscape)
            assertEquals(PostImageQuality.WIFI_ONLY_HIGH, restored.postImageQuality)
            assertFalse(restored.threadPrefetchEnabled)
            assertTrue(restored.sidebarCollapsedPortrait)
            assertTrue(restored.sidebarCollapsedLandscape)
            assertFalse(restored.sidebarQuickTogglesExpanded)
        } finally {
            scope2.cancel()
            advanceUntilIdle()
            scope2.coroutineContext[Job]?.join()
        }
    }

    @Test
    fun doh_switchingEditingAndDeletingDoNotRestoreAnOldSelection() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val forum = AppSettings.DEFAULT_FORUM_SERVER
        val preset = DohServer.presets.first()
        repo.setDoh(selectedDoh.select(preset), forum)
        assertEquals(preset, repo.settings.first().doh.selected)
        assertEquals(listOf(customDoh), repo.settings.first().doh.custom)

        repo.setDoh(selectedDoh, forum)
        val renamed = customDoh.copy(name = "新名称")
        repo.setDoh(requireNotNull(repo.settings.first().doh.save(renamed, customDoh)), forum)
        assertEquals(renamed, repo.settings.first().doh.selected)

        val edited = renamed.copy(post = false)
        repo.setDoh(requireNotNull(repo.settings.first().doh.save(edited, renamed)), forum)
        assertEquals(DohSettings(custom = listOf(edited)), repo.settings.first().doh)
        repo.setDoh(repo.settings.first().doh.select(edited), forum)
        repo.setDoh(repo.settings.first().doh.remove(edited), forum)
        assertEquals(DohSettings(), DataStoreSettingsRepository(store).settings.first().doh)
        val prefs = store.data.first()
        assertNull(prefs[SettingsPreferenceKeys.DOH])
        assertNull(prefs[SettingsPreferenceKeys.DOH_FORUM_SERVER])
    }

    @Test
    fun doh_sameUrlPresetAndCustomPostRemainDistinctAfterRestart() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val forum = AppSettings.DEFAULT_FORUM_SERVER
        val preset = DohServer.cloudflare
        val post = preset.copy(name = "My profile", post = true)
        val saved = requireNotNull(DohSettings().save(post))
        for (choice in listOf(post, preset, post, null)) {
            repo.setDoh(saved.select(choice), forum)
            val restored = DataStoreSettingsRepository(store).settings.first().doh
            assertEquals(choice, restored.selected)
            assertEquals(listOf(post), restored.custom)
        }
    }

    @Test
    fun doh_forumChangeClearsSelectionAndRejectsLateWritesFromOldForum() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val original = AppSettings.DEFAULT_FORUM_SERVER
        val mirror = "https://mirror.example.org"
        repo.setDoh(selectedDoh, " $original/ ")
        repo.setForumServer("$original//")
        assertEquals(selectedDoh, repo.settings.first().doh)

        repo.setForumServer("$mirror/")
        repo.setDoh(DohSettings().select(DohServer.presets.first()), original)
        val switched = repo.settings.first()
        assertEquals(mirror, switched.forumServer)
        assertEquals(selectedDoh.select(null), switched.doh)

        repo.setDoh(selectedDoh.select(DohServer.presets.last()), mirror)
        repo.setDoh(DohSettings(), original)
        assertEquals(DohServer.presets.last(), repo.settings.first().doh.selected)
        repo.setForumServer(original)
        assertEquals(selectedDoh.select(null), repo.settings.first().doh)
    }

    @Test
    fun doh_concurrentForumAndPreferenceWritesCannotCarrySelectionToNewForum() = runTest {
        val repo = DataStoreSettingsRepository(createDataStore(newSettingsFile(), backgroundScope))
        val original = AppSettings.DEFAULT_FORUM_SERVER
        val mirror = "https://mirror.example.org"
        repo.setDoh(selectedDoh.select(null), original)
        coroutineScope {
            launch { repo.setForumServer(mirror) }
            launch { repo.setDoh(selectedDoh, original) }
            launch { repo.setThemeMode(ThemeMode.DARK) }
        }
        val current = repo.settings.first()
        assertEquals(mirror, current.forumServer)
        assertEquals(selectedDoh.select(null), current.doh)
        assertEquals(ThemeMode.DARK, current.themeMode)
    }

    @Test
    fun doh_missingOrMismatchedForumBindingKeepsOnlyCustomServers() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        repo.setDoh(selectedDoh, AppSettings.DEFAULT_FORUM_SERVER)
        store.edit { it[SettingsPreferenceKeys.FORUM_SERVER] = "https://other.example.org" }
        assertEquals(selectedDoh.select(null), repo.settings.first().doh)
        store.edit {
            it.remove(SettingsPreferenceKeys.FORUM_SERVER)
            it.remove(SettingsPreferenceKeys.DOH_FORUM_SERVER)
        }
        assertEquals(selectedDoh.select(null), repo.settings.first().doh)
    }

    @Test
    fun doh_corruptJsonAndDanglingSelectionsFailClosedWithoutLosingOtherSettings() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val forum = AppSettings.DEFAULT_FORUM_SERVER
        repo.setThemeMode(ThemeMode.DARK)
        repo.setDoh(selectedDoh, forum)
        for (raw in listOf("{", """{"custom":42}""", """{"selectedUrl":"${customDoh.url}"}""")) {
            store.edit { it[SettingsPreferenceKeys.DOH] = raw }
            assertEquals(AppSettings(themeMode = ThemeMode.DARK), repo.settings.first())
        }
        store.edit {
            it[SettingsPreferenceKeys.DOH] = """
                {"custom":[{"name":"bad","url":"http://bad.example.org"},
                           {"name":"good","url":"${customDoh.url}"}],
                 "selectedUrl":"http://bad.example.org","futureField":true}
            """.trimIndent()
        }
        val valid = DohServer("good", customDoh.url)
        assertEquals(DohSettings(custom = listOf(valid)), repo.settings.first().doh)

        val invalid = DohServer("bad", "http://bad.example.org")
        repo.setDoh(DohSettings(listOf(valid, invalid), invalid.url), forum)
        val persisted = requireNotNull(store.data.first()[SettingsPreferenceKeys.DOH])
        assertEquals(DohSettings(custom = listOf(valid)), settingsJson.decodeFromString<DohSettings>(persisted))
        repo.setDoh(selectedDoh, forum)
        assertEquals(selectedDoh, repo.settings.first().doh)
    }

    @Test
    fun concurrentSetSortByPostTime_preservesAllForumUpdates() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = createDataStore(newSettingsFile(), scope)
            val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)
            val fids = listOf(2, 6, 7, 12, 22, 23, 24, 25, 50, 56, 57, 59, 60, 62, 63)

            coroutineScope {
                fids.forEach { fid ->
                    launch(Dispatchers.Default) {
                        repository.setSortByPostTime(fid, true)
                    }
                }
            }

            assertEquals(fids.associateWith { true }, repository.settings.first().sortByPostTime)
        } finally {
            scope.cancel()
            scope.coroutineContext[Job]?.join()
        }
    }

    @Test
    fun fontStep_clampsOutOfRangeValuesOnWriteAndRead() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            assertEquals(2, awaitItem().fontStep)

            // 覆盖 0..9 全 10 档（14..30sp）无损写入与回读
            for (step in AppSettings.MIN_FONT_STEP..AppSettings.MAX_FONT_STEP) {
                if (step == 2) continue
                repository.setFontStep(step)
                assertEquals(step, awaitItem().fontStep)
            }
            repository.setFontStep(2)
            assertEquals(2, awaitItem().fontStep)

            repository.setFontStep(-5)
            assertEquals(0, awaitItem().fontStep)

            repository.setFontStep(99)
            assertEquals(9, awaitItem().fontStep)

            repository.setFontStep(1)
            assertEquals(1, awaitItem().fontStep)

            // Manually write out-of-range values directly into DataStore.
            dataStore.edit { prefs -> prefs[SettingsPreferenceKeys.FONT_STEP] = -100 }
            assertEquals(0, awaitItem().fontStep)

            dataStore.edit { prefs -> prefs[SettingsPreferenceKeys.FONT_STEP] = 42 }
            assertEquals(9, awaitItem().fontStep)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun invalidEnumStrings_fallbackToDefaultsWithoutThrowing() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.THEME_MODE] = "SEPIA_MODE"
            prefs[SettingsPreferenceKeys.THREAD_LIST_TIME] = "INVALID"
            prefs[SettingsPreferenceKeys.LIGHT_BACKGROUND] = "BEAN_PASTE_GREEN"
            prefs[SettingsPreferenceKeys.LINE_SPACING] = "EXTRA_WIDE"
            prefs[SettingsPreferenceKeys.PANE_SPLIT_PORTRAIT] = "UNKNOWN_SPLIT"
            prefs[SettingsPreferenceKeys.PANE_SPLIT_LANDSCAPE] = "FULLSCREEN"
        }

        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)
        val settings = repository.settings.first()

        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertEquals(ThreadListTime.LAST_REPLY, settings.threadListTime)
        assertEquals(LightBackground.NG_CLASSIC, settings.lightBackground)
        assertEquals(LineSpacing.STANDARD, settings.lineSpacing)
        assertEquals(PaneSplit.DEFAULT, settings.paneSplitPortrait)
        assertEquals(PaneSplit.DEFAULT, settings.paneSplitLandscape)
    }

    @Test
    fun corruptedValuesAndWrongTypes_fallbackToDefaultsWithoutThrowing() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.THEME_SEED] = "   "
            prefs[SettingsPreferenceKeys.FOLLOWED_FORUMS] = "not-a-json-array"
            prefs[SettingsPreferenceKeys.SORT_BY_POST_TIME] = "{\"bad_fid\":true}"
            prefs[SettingsPreferenceKeys.SILENT_BEGIN_MINUTES] = -1
            prefs[SettingsPreferenceKeys.SILENT_END_MINUTES] = 1440
            prefs[SettingsPreferenceKeys.FORUM_SERVER] = "   "
            prefs[SettingsPreferenceKeys.IMAGE_CACHE_LIMIT_MB] = 0
            // Wrong primitive types stored under known preference key names.
            prefs[stringPreferencesKey(SettingsPreferenceKeys.FONT_STEP.name)] = "corrupt_int"
            prefs[intPreferencesKey(SettingsPreferenceKeys.THEME_MODE.name)] = 999
            prefs[intPreferencesKey(SettingsPreferenceKeys.DOH.name)] = 123
            prefs[stringPreferencesKey(SettingsPreferenceKeys.PURE_BLACK.name)] = "true"
            prefs[intPreferencesKey(SettingsPreferenceKeys.LIGHT_BACKGROUND.name)] = 42
            prefs[stringPreferencesKey(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_PORTRAIT.name)] = "yes"
            prefs[intPreferencesKey(SettingsPreferenceKeys.SIDEBAR_COLLAPSED_LANDSCAPE.name)] = 1
            prefs[stringPreferencesKey(SettingsPreferenceKeys.SIDEBAR_QUICK_TOGGLES_EXPANDED.name)] = "no"
        }

        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)
        val settings = repository.settings.first()

        assertEquals(AppSettings(), settings)
    }

    @Test
    fun corruptedFollowedForumsAndSortPayloads_fallbackToDefaults() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        // Negative fid in followedForums JSON array
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FOLLOWED_FORUMS] = "[2, -1, 6]"
            prefs[SettingsPreferenceKeys.SORT_BY_POST_TIME] = "{\"2\":\"true\"}"
        }
        val first = repository.settings.first()
        assertEquals(AppSettings.DEFAULT_FOLLOWED_FORUMS, first.followedForums)
        assertEquals(emptyMap<Int, Boolean>(), first.sortByPostTime)

        // String element in followedForums JSON array
        dataStore.edit { prefs ->
            prefs[SettingsPreferenceKeys.FOLLOWED_FORUMS] = "[\"2\", 6]"
            prefs[SettingsPreferenceKeys.SORT_BY_POST_TIME] = "[1, 2]"
        }
        val second = repository.settings.first()
        assertEquals(AppSettings.DEFAULT_FOLLOWED_FORUMS, second.followedForums)
        assertEquals(emptyMap<Int, Boolean>(), second.sortByPostTime)
    }

    @Test
    fun corruptedProtoFileOnDisk_recoversToDefaultsWithoutThrowing() = runTest {
        val file = newSettingsFile()
        file.writeBytes(byteArrayOf(0x00, 0xFF.toByte(), 0x42, 0x13, 0x7F))

        val dataStore = createDataStore(file, backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        assertEquals(AppSettings(), repository.settings.first())
    }

    @Test
    fun ioExceptionFromDataStore_neverEmitsInventedDefaults() = runTest {
        val failingDataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                throw IOException("Simulated disk read error")
            }

            override suspend fun updateData(
                transform: suspend (t: Preferences) -> Preferences,
            ): Preferences = emptyPreferences()
        }

        val failure = runCatching { DataStoreSettingsRepository(failingDataStore).settings.first() }.exceptionOrNull()
        assertTrue(failure is IOException)
    }

    @Test
    fun followedForums_preservesOrderDeduplicatesAndAllowsEmptyList() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.settings.test {
            assertEquals(listOf(2, 6), awaitItem().followedForums)

            repository.setFollowedForums(listOf(60, 7, 2, 59, 6))
            assertEquals(listOf(60, 7, 2, 59, 6), awaitItem().followedForums)

            repository.setFollowedForums(listOf(6, 59, 2, 7, 60))
            assertEquals(listOf(6, 59, 2, 7, 60), awaitItem().followedForums)

            repository.setFollowedForums(listOf(7, 2, 7, 0, -3, 6))
            assertEquals(listOf(7, 2, 6), awaitItem().followedForums)

            repository.setFollowedForums(emptyList())
            assertEquals(emptyList<Int>(), awaitItem().followedForums)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun setters_normalizeInvalidInputBoundaries() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        repository.setSilentBeginMinutes(-10)
        repository.setSilentEndMinutes(2000)
        repository.setThemeSeed("   ")
        repository.setForumServer("   ")
        repository.setImageCacheLimitMb(-50)

        val settings = repository.settings.first()
        assertEquals(0, settings.silentBeginMinutes)
        assertEquals(AppSettings.MAX_MINUTES_OF_DAY, settings.silentEndMinutes)
        assertEquals(AppSettings.THEME_SEED_HIPDA, settings.themeSeed)
        assertEquals(AppSettings.DEFAULT_FORUM_SERVER, settings.forumServer)
        assertEquals(AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB, settings.imageCacheLimitMb)
    }

    @Test
    fun floatingRefreshDock_persistsFreeXYAndMigratesLegacyOnRight() = runTest {
        val file = newSettingsFile()
        val dataStore = createDataStore(file, backgroundScope)
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("floating_refresh_on_right")] = false
        }
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)

        val migrated = repository.settings.first()
        assertFalse(migrated.floatingRefreshOnRight)
        assertEquals(0f, migrated.floatingRefreshXRatio, 0.001f)

        repository.setFloatingRefreshDock(xRatio = 0.37f, yRatio = 0.42f)
        val midLeft = repository.settings.first()
        assertEquals(0.37f, midLeft.floatingRefreshXRatio, 0.001f)
        assertEquals(0.42f, midLeft.floatingRefreshYRatio, 0.001f)
        assertFalse(midLeft.floatingRefreshOnRight)

        repository.setFloatingRefreshDock(xRatio = 0.72f, yRatio = 0.65f)
        val midRight = repository.settings.first()
        assertEquals(0.72f, midRight.floatingRefreshXRatio, 0.001f)
        assertEquals(0.65f, midRight.floatingRefreshYRatio, 0.001f)
        assertTrue(midRight.floatingRefreshOnRight)
    }

    @Test
    fun inkReadingGuide_defaultsOnWithoutEnablingSwipeAndPreservesExplicitOff() = runTest {
        val store = createDataStore(newSettingsFile(), backgroundScope)
        val repo = DataStoreSettingsRepository(store)
        val initial = repo.settings.first()
        assertTrue(initial.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, initial.swipePagingMode)
        repo.setEInkReadingGuide(false)
        repo.setEInkModeEnabled(true)
        val restored = DataStoreSettingsRepository(store).settings.first()
        assertFalse(restored.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, restored.swipePagingMode)
        val defaults = repo.restoreDefaults()
        assertTrue(defaults.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, defaults.swipePagingMode)
    }

    @Test
    fun swipePagingMode_defaultsToOffAndPersistsAllValues() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)
        assertEquals(SwipePagingMode.OFF, repository.settings.first().swipePagingMode)
        repository.setSwipePagingMode(SwipePagingMode.ALWAYS)
        assertEquals(SwipePagingMode.ALWAYS, repository.settings.first().swipePagingMode)
        repository.setSwipePagingMode(SwipePagingMode.EINK_ONLY)
        assertEquals(SwipePagingMode.EINK_ONLY, repository.settings.first().swipePagingMode)
        repository.setSwipePagingMode(SwipePagingMode.OFF)
        assertEquals(SwipePagingMode.OFF, repository.settings.first().swipePagingMode)
    }

    @Test
    fun threadTopBarPinnedActions_defaultsPersistsCapsAtThreeAndAllowsEmpty() = runTest {
        val dataStore = createDataStore(newSettingsFile(), backgroundScope)
        val repository: SettingsRepository = DataStoreSettingsRepository(dataStore)
        assertEquals(ThreadTopBarAction.DEFAULT_PINNED, repository.settings.first().threadTopBarPinnedActions)

        repository.setThreadTopBarPinnedActions(
            listOf(
                ThreadTopBarAction.REFRESH,
                ThreadTopBarAction.FAVORITE,
                ThreadTopBarAction.AUTHOR_ONLY,
                ThreadTopBarAction.SHARE,
            ),
        )
        assertEquals(
            listOf(ThreadTopBarAction.REFRESH, ThreadTopBarAction.FAVORITE, ThreadTopBarAction.AUTHOR_ONLY),
            repository.settings.first().threadTopBarPinnedActions,
        )

        repository.setThreadTopBarPinnedActions(emptyList())
        assertEquals(emptyList<ThreadTopBarAction>(), repository.settings.first().threadTopBarPinnedActions)
        assertEquals(emptyList<ThreadTopBarAction>(), ThreadTopBarAction.decode(ThreadTopBarAction.encode(emptyList())))
    }
}
