package net.jejer.hipda.feature.settings

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.feature.threaddetail.chrome.ReadingTypographySheet
import android.Manifest
import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import dagger.Binds
import dagger.Module
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.di.SettingsProfileUiModule
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.feature.update.GITHUB_RELEASES_LATEST_URL
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.assertColorSchemeEquals
import net.jejer.hipda.ui.designsystem.hiColorSchemeFromSeed
import net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = FeatureScreenshotQualifiers.PHONE_411_891)
class SettingsViewModelAndScreenTest {

    @Before
    fun grantNotificationPermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun appearanceSettings_persistAndThemeSwitchPreservesCompositionScrollAndFocus() = withAnimatorDurationScale(0f) {
        val repo = InMemorySettingsRepository()
        var group by mutableStateOf(SettingsGroup.Appearance)
        val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })
        var disposeCount = 0
        var rememberedToken: Any? = null
        val focusRequester = FocusRequester()

        setContent {
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
            HiTheme(
                cfg.themeMode,
                cfg.pureBlack,
                cfg.seed,
                cfg.fontSizeStep,
                cfg.lineHeightPreset,
                lightBackground = cfg.lightBackground,
                eInkMode = cfg.eInkMode,
                eInkBoldText = cfg.eInkBoldText,
            ) {
                val token = remember { Any() }
                rememberedToken = token
                DisposableEffect(Unit) { onDispose { disposeCount++ } }
                SettingsDetailPane(
                    group = group,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.focusRequester(focusRequester),
                    externalLinkOpener = { false },
                )
            }
        }
        waitForIdle()
        assertGlassSurfaceCountAtMost(0)
        val initialToken = requireNotNull(rememberedToken)

        onNodeWithText("深色").performClick()
        waitForIdle()
        assertEquals(ThemeMode.DARK, repo.state.value.themeMode)
        assertSame("主题切换不得重建设置页组合树", initialToken, rememberedToken)
        assertEquals("主题切换不得触发 onDispose", 0, disposeCount)

        onNodeWithText("纯黑").performClick()
        waitForIdle()
        assertTrue(repo.state.value.pureBlack)

        onNodeWithContentDescription(HiColorPresets.Red.label).performScrollTo().performClick()
        waitForIdle()
        assertEquals(HiColorPresets.Red.id, repo.state.value.themeSeed)

        onNodeWithText("跟随壁纸").performScrollTo().assertIsDisplayed().performClick()
        waitForIdle()
        assertEquals(AppSettings.THEME_SEED_WALLPAPER, repo.state.value.themeSeed)

        onNodeWithText("跟随壁纸").performScrollTo().performClick()
        waitForIdle()
        assertEquals(AppSettings.THEME_SEED_WALLPAPER, repo.state.value.themeSeed)
        onNodeWithContentDescription(HiColorPresets.Brand.label).performScrollTo().performClick()
        waitForIdle()
        assertEquals(HiColorPresets.Brand.id, repo.state.value.themeSeed)

        onNodeWithText("发帖时间").performScrollTo().performClick()
        waitForIdle()
        assertEquals(ThreadListTime.CREATED, repo.state.value.threadListTime)
        onNodeWithText("预加载或打开帖子首页后才能从首楼补全时分", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("最后回复时间").performScrollTo().performClick()
        waitForIdle()
        assertEquals(ThreadListTime.LAST_REPLY, repo.state.value.threadListTime)
        onNodeWithText("当天日期显示为「今天」").performScrollTo().performClick()
        waitForIdle()
        assertFalse(repo.state.value.showTodayInThreadList)
        assertEquals(ThreadListTime.LAST_REPLY, repo.state.value.threadListTime)

        onNodeWithText("显示用户头像").performScrollTo().performClick()
        waitForIdle()
        assertFalse(repo.state.value.showAvatars)

        onNodeWithText("浅色").performScrollTo().performClick()
        waitForIdle()
        assertEquals(ThemeMode.LIGHT, repo.state.value.themeMode)
        onNodeWithText("墨水屏文字加粗").assertDoesNotExist()
        onNodeWithText("墨水屏模式").assertDoesNotExist()
        group = SettingsGroup.EInk
        waitForIdle()
        onNodeWithText("墨水屏文字加粗").assertIsOn()
        onNodeWithText("单指翻屏").performScrollTo().assertIsDisplayed()
        onNodeWithText("双指滑动").performScrollTo().assertIsDisplayed()
        onNodeWithText("先开启上方任一翻屏方式", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("显示接读线").performScrollTo().assertIsOn().performClick()
        waitForIdle()
        assertFalse(repo.state.value.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, repo.state.value.swipePagingMode)
        onNodeWithText("音量键翻页").performScrollTo().assertIsOff().performClick()
        onNodeWithText("反转翻页方向").performScrollTo().assertIsOff().performClick()
        waitForIdle()
        assertTrue(repo.state.value.reverseVolumePaging)
        onNodeWithText("音量键翻页").performScrollTo().performClick()
        onNodeWithText("仅墨水屏").performScrollTo().performClick()
        onNodeWithText("墨水屏模式").performScrollTo().performClick()
        onNodeWithText("帖子列表和正文按屏翻动", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("显示接读线").performScrollTo().assertIsOff().performClick()
        onNodeWithText("箭头上方是刚读过的内容", substring = true).performScrollTo().assertIsDisplayed()
        waitForIdle()
        onNodeWithText("未读帖子标题").performScrollTo().assertIsDisplayed()
        onNodeWithText("墨水屏文字加粗").performScrollTo().assertIsOn().performClick()
        waitForIdle()
        assertFalse(repo.state.value.eInkBoldText)
        onNodeWithText("墨水屏模式").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("未读帖子标题").assertDoesNotExist()
        onNodeWithText("墨水屏文字加粗").assertIsOff()
        assertFalse(repo.state.value.eInkModeEnabled)
        group = SettingsGroup.ReadingAndInteraction
        waitForIdle()
        onNodeWithText("仅墨水屏").performScrollTo().assertIsSelected()
        onNodeWithText("双指滑动").performScrollTo().assertIsDisplayed()
        onNodeWithText("显示接读线").assertDoesNotExist()
        assertEquals(SwipePagingMode.EINK_ONLY, repo.state.value.swipePagingMode)
        assertSame(initialToken, rememberedToken)
        assertEquals(0, disposeCount)
    }

    @Test
    fun pagingGuide_keepsOneInlineHintAcrossModesWithoutPopup() = withAnimatorDurationScale(0f) {
        val repo = InMemorySettingsRepository()
        val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })
        val host = SnackbarHostState()
        val controller = SingleHostPaneSnackbarController(host)
        var group by mutableStateOf(SettingsGroup.ReadingAndInteraction)
        setContent {
            HiTheme {
                CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                    SettingsDetailPane(
                        group, vm, { true }, true, {}, { false }, { _, _ -> }, PaddingValues(0.dp),
                    )
                }
            }
        }
        fun checkHint() {
            waitForIdle()
            onNodeWithText("非墨水屏模式下可能不够流畅", substring = true).performScrollTo().assertIsDisplayed()
            assertNull(host.currentSnackbarData)
        }
        checkHint()
        onNodeWithText("始终开启").performScrollTo().performClick()
        checkHint()
        assertEquals(SwipePagingMode.ALWAYS, repo.state.value.swipePagingMode)
        group = SettingsGroup.EInk
        checkHint()
        onNodeWithText("仅墨水屏").performScrollTo().performClick()
        checkHint()
        assertEquals(SwipePagingMode.EINK_ONLY, repo.state.value.swipePagingMode)
        onNodeWithText("关闭").performScrollTo().performClick()
        checkHint()
        assertEquals(SwipePagingMode.OFF, repo.state.value.swipePagingMode)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun pagingGuide_largeTextKeepsDirectionsAndSwitchesReachable() = withAnimatorDurationScale(0f) {
        val repo = InMemorySettingsRepository(AppSettings(eInkModeEnabled = true))
        val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                HiTheme(eInkMode = true) {
                    SettingsDetailPane(
                        group = SettingsGroup.EInk,
                        viewModel = vm,
                        onOpenSystemNotificationSettings = { true },
                        showBack = true,
                        onBack = {},
                        blacklistContent = { _, _ -> },
                        contentPadding = PaddingValues(0.dp),
                        externalLinkOpener = { false },
                    )
                }
            }
        }
        onNodeWithText("始终开启").performScrollTo().performClick()
        waitForIdle()
        val one = onNodeWithText("上滑看下一屏", substring = true).performScrollTo().assertIsDisplayed()
        val two = onNodeWithText("两指同时按下", substring = true).performScrollTo().assertIsDisplayed()
        assertTrue(one.fetchSemanticsNode().boundsInRoot.bottom <= two.fetchSemanticsNode().boundsInRoot.top)
        onNodeWithText("显示接读线").performScrollTo().assertIsOn().performClick()
        waitForIdle()
        assertEquals(SwipePagingMode.ALWAYS, repo.state.value.swipePagingMode)
        assertFalse(repo.state.value.eInkReadingGuide)
    }

    @Test
    fun lightBackgroundSegmentedControl_persistsUpdatesColorSchemeWithoutRecreatingPreservingScrollAndFocus() =
        withAnimatorDurationScale(0f) {
            val repo = FakeSettingsRepository(
                AppSettings(
                    themeMode = ThemeMode.LIGHT,
                    themeSeed = HiColorPresets.Brand.id,
                ),
            )
            val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })
            var disposeCount = 0
            var rememberedToken: Any? = null
            var observedScheme: ColorScheme? = null
            val focusRequester = FocusRequester()
            var anchorFocused = false

            setContent {
                val uiState by vm.uiState.collectAsStateWithLifecycle()
                val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
                HiTheme(
                    cfg.themeMode,
                    cfg.pureBlack,
                    cfg.seed,
                    cfg.fontSizeStep,
                    cfg.lineHeightPreset,
                    lightBackground = cfg.lightBackground,
                ) {
                    val token = remember { Any() }
                    rememberedToken = token
                    val cs = MaterialTheme.colorScheme
                    SideEffect { observedScheme = cs }
                    DisposableEffect(Unit) { onDispose { disposeCount++ } }
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .size(1.dp)
                                .focusRequester(focusRequester)
                                .onFocusChanged { anchorFocused = it.isFocused }
                                .focusable(),
                        )
                        SettingsDetailPane(
                            group = SettingsGroup.Appearance,
                            viewModel = vm,
                            onOpenSystemNotificationSettings = { true },
                            showBack = true,
                            onBack = {},
                            blacklistContent = { _, _ -> },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.weight(1f),
                            externalLinkOpener = { false },
                        )
                    }
                }
            }
            waitForIdle()
            val initialToken = requireNotNull(rememberedToken)

            // 向下微滚一点并建立焦点，验证四档切换不重置滚动位置与焦点、不重建页面
            onNodeWithText("浅色风格 / 护眼背景").assertIsDisplayed()
            val topBefore = onNodeWithText("浅色风格 / 护眼背景").fetchSemanticsNode().boundsInRoot.top
            runOnIdle { focusRequester.requestFocus() }
            waitForIdle()
            assertTrue("切换前焦点锚点应处于聚焦态", anchorFocused)

            val steps = listOf(
                Triple("纯白", LightBackground.PURE_WHITE, HiLightBackground.PURE_WHITE),
                Triple("暖纸", LightBackground.WARM_PAPER, HiLightBackground.WARM_PAPER),
                Triple("淡绿", LightBackground.PALE_GREEN, HiLightBackground.PALE_GREEN),
                Triple("标准", LightBackground.STANDARD, HiLightBackground.STANDARD),
            )
            steps.forEach { (label, expectedSetting, expectedThemeBg) ->
                if (label == "标准") {
                    // 护眼背景位于行距之前，取首项精准命中护眼背景分段条中的「标准」
                    onAllNodesWithText("标准").onFirst().performClick()
                } else {
                    onNodeWithText(label).performClick()
                }
                waitForIdle()
                assertEquals("点击「$label」必须写入仓库", expectedSetting, repo.state.value.lightBackground)
                val expectedScheme = hiColorSchemeFromSeed(
                    seedColor = HiColorPresets.Brand.color,
                    darkTheme = false,
                    lightBackground = expectedThemeBg,
                )
                assertColorSchemeEquals(
                    "点击「$label」后 MaterialTheme.colorScheme 应实时生效",
                    expectedScheme,
                    requireNotNull(observedScheme),
                )
                assertSame("点击「$label」不得重建组合树", initialToken, rememberedToken)
                assertEquals("点击「$label」不得触发 onDispose", 0, disposeCount)
                assertEquals(
                    "点击「$label」不得改变设置列表滚动位置",
                    topBefore,
                    onNodeWithText("浅色风格 / 护眼背景").fetchSemanticsNode().boundsInRoot.top,
                    1f,
                )
                assertTrue("点击「$label」不得丢失焦点", anchorFocused)
            }
        }

    @Test
    fun forumNotificationNetworkAndAboutGroups_interactValidateAndSanitizeViewCopyShare() = withAnimatorDurationScale(0f) {
        val repo = InMemorySettingsRepository()
        val scheduler = RecordingNotificationScheduler()
        val imageClearGate = CompletableDeferred<Long>()
        val cacheManager = FakeCacheManager(initialImageBytes = 4L * 1024L * 1024L, pendingImageClear = imageClearGate, webClearBytes = 2L * 1024L * 1024L)
        // 传入未经预脱敏的合成假敏感日志，确保查看/复制/分享三条路径均走 SettingsViewModel 统一脱敏入口
        val rawUnsanitizedLogs = """
            CrashTraceLine
            Cookie: cdb_auth=SYNTH_SHARE_CK; __cf_bm=SYNTH_SHARE_CFBM
            password="SYNTH_SHARE_QPW" m_formhash=SYNTH_SHARE_MFH
            url: space.php?uid=765432&srchuid=876543&authorid=654321
            avatar: uc_server/data/avatar/000/76/54/32_avatar_middle.jpg
            json: {"uid":"765432","formhash":"SYNTH_SHARE_JFH","password":"a\"SYNTH_SHARE_JPW"}
            encoded: space.php%3Fuid%3D246813%26cdb_auth%3DSYNTH_SHARE_ECA
            SavedAccount(uid=765432, username=synth_user_share, passwordMd5=***, securityAnswer=***)
            UID: 852963
        """.trimIndent()
        val secrets = listOf(
            "SYNTH_SHARE_CK", "SYNTH_SHARE_CFBM", "SYNTH_SHARE_QPW", "SYNTH_SHARE_MFH",
            "765432", "876543", "654321", "000/76/54/32", "SYNTH_SHARE_JFH", "SYNTH_SHARE_JPW",
            "246813", "SYNTH_SHARE_ECA", "synth_user_share", "852963",
        )
        val vm = SettingsViewModel(repo, scheduler, cacheManager, SettingsErrorLogStore { rawUnsanitizedLogs })

        var currentGroup by mutableStateOf(SettingsGroup.ForumAndPost)
        var openedNotificationSettings = 0
        val openedUrls = mutableListOf<String>()
        var openerResolvesToBrowser = true

        setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
            HiTheme {
                CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                    Box(Modifier.fillMaxSize()) {
                        SettingsDetailPane(
                            group = currentGroup,
                            viewModel = vm,
                            onOpenSystemNotificationSettings = { openedNotificationSettings++; true },
                            showBack = false,
                            onBack = null,
                            blacklistContent = { _, _ -> },
                            contentPadding = PaddingValues(0.dp),
                            externalLinkOpener = { openedUrls += it; openerResolvesToBrowser },
                        )
                        HiSnackbarHost(snackbarHostState, bottomClearance = 16.dp)
                    }
                }
            }
        }
        waitForIdle()
        assertGlassSurfaceCountAtMost(0)

        // 1. 论坛与发帖
        onNodeWithText("显示置顶帖").performClick()
        waitForIdle()
        assertFalse(repo.state.value.showStickyThreads)

        onNodeWithText("小尾巴").performClick()
        waitForIdle()
        assertTrue(repo.state.value.tailEnabled)

        onNodeWithText("尾巴链接").assertIsDisplayed().performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("javascript:alert(1)")
        onNodeWithText("确定").performClick()
        waitForIdle()
        onNodeWithText("请输入以 http:// 或 https:// 开头的有效网址").assertIsDisplayed()
        assertEquals("", repo.state.value.tailUrl)

        onNode(hasSetTextAction()).performTextReplacement("https://example.com/tail")
        onNodeWithText("确定").performClick()
        waitForIdle()
        assertEquals("https://example.com/tail", repo.state.value.tailUrl)

        onNodeWithText("管理版块").performClick()
        waitForIdle()
        assertGlassSurfaceCountAtMost(0)
        onNodeWithContentDescription("上移 Buy & Sell").performClick()
        waitForIdle()
        assertEquals(listOf(6, 2), repo.state.value.followedForums)
        onNodeWithContentDescription("添加 Geek Talks").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf(6, 2, 7), repo.state.value.followedForums)
        onNodeWithContentDescription("移除 Geek Talks").performClick()
        waitForIdle()
        assertEquals(listOf(6, 2), repo.state.value.followedForums)
        onNodeWithContentDescription("添加 PalmOS").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf(6, 2, 12), repo.state.value.followedForums)
        onNodeWithContentDescription("返回").performClick()
        waitForIdle()

        // 2. 通知与免打扰
        currentGroup = SettingsGroup.Notification
        waitForIdle()
        onNodeWithText("接收提醒通知").performClick()
        waitForIdle()
        assertFalse(repo.state.value.notificationsEnabled)
        assertEquals(listOf(false), scheduler.syncedValues)

        onNodeWithText("通知声音与样式").performClick()
        waitForIdle()
        assertEquals(1, openedNotificationSettings)

        onNodeWithText("免打扰时段").performClick()
        waitForIdle()
        assertTrue(repo.state.value.silentModeEnabled)
        onNodeWithText("开始时间").assertIsDisplayed()
        onNodeWithText("结束时间").assertIsDisplayed()

        // 3. 网络与 DNS（含 S1 校验拦截 ?query/#fragment/userinfo）
        currentGroup = SettingsGroup.NetworkAndDns
        waitForIdle()
        onNodeWithText("论坛服务器").performScrollTo().performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("https://user:pass@bbs.example.com?q=1#h")
        onNodeWithText("确定").performClick()
        waitForIdle()
        onNodeWithText("请输入以 http:// 或 https:// 开头的有效网址").assertIsDisplayed()
        assertEquals(AppSettings.DEFAULT_FORUM_SERVER, repo.state.value.forumServer)

        onNode(hasSetTextAction()).performTextReplacement("https://bbs.example.com/")
        onNodeWithText("确定").performClick()
        waitForIdle()
        assertEquals("https://bbs.example.com", repo.state.value.forumServer)

        currentGroup = SettingsGroup.NetworkAndCache
        waitForIdle()
        onNodeWithText("图片缓存上限").performClick()
        waitForIdle()
        onNodeWithText("1 GB").performClick()
        waitForIdle()
        assertEquals(1024, repo.state.value.imageCacheLimitMb)

        onNodeWithText("已占用 4 MB").assertIsDisplayed()
        mainClock.autoAdvance = false
        onNodeWithText("清除图片缓存").performClick()
        mainClock.advanceTimeByFrame()
        waitForIdle()
        onNodeWithText("正在清除…").assertIsDisplayed()
        imageClearGate.complete(4L * 1024L * 1024L)
        mainClock.advanceTimeBy(200L)
        waitForIdle()
        onNodeWithText("已清除 4 MB").assertIsDisplayed()

        mainClock.advanceTimeBy(4_500L)
        waitForIdle()
        onNodeWithText("清除网页缓存").performClick()
        mainClock.advanceTimeBy(200L)
        waitForIdle()
        onNodeWithText("已清除 2 MB").assertIsDisplayed()
        mainClock.advanceTimeBy(4_500L)
        mainClock.autoAdvance = true
        waitForIdle()

        // 4. 关于：版本、操作图解、发布页外链（成功直开 / 无浏览器兜底）、错误日志查看 / 复制 / 分享三条路径全脱敏断言
        currentGroup = SettingsGroup.About
        waitForIdle()
        onNodeWithText("操作图解").performClick()
        waitForIdle()
        assertEquals(listOf(GITHUB_GUIDES_URL), openedUrls)
        openerResolvesToBrowser = false
        onNodeWithText("操作图解").performClick()
        waitForIdle()
        onNodeWithText("未找到可用的浏览器").assertIsDisplayed()
        openerResolvesToBrowser = true
        mainClock.advanceTimeBy(4_500L)
        waitForIdle()

        openedUrls.clear()
        onNodeWithText("发布页").performClick()
        waitForIdle()
        assertEquals(listOf(GITHUB_RELEASES_LATEST_URL), openedUrls)
        openerResolvesToBrowser = false
        onNodeWithText("发布页").performClick()
        waitForIdle()
        onNodeWithText("未找到可用的浏览器").assertIsDisplayed()
        openerResolvesToBrowser = true
        mainClock.advanceTimeBy(4_500L)
        waitForIdle()

        // 4a. 查看
        onNodeWithText("查看").performClick()
        waitForIdle()
        onNodeWithText("CrashTraceLine", substring = true).assertIsDisplayed()
        secrets.forEach { secret -> onNodeWithText(secret, substring = true).assertDoesNotExist() }
        onNodeWithText("关闭").performClick()
        waitForIdle()

        // 4b. 复制
        val app = ApplicationProvider.getApplicationContext<Application>()
        onNodeWithText("复制").performClick()
        waitForIdle()
        val clip = app.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue("复制日志应保留诊断堆栈", clip.contains("CrashTraceLine"))
        secrets.forEach { secret -> assertFalse("复制日志不得包含 [$secret]:\n$clip", clip.contains(secret)) }

        // 4c. 分享（捕获 Intent.ACTION_CHOOSER -> EXTRA_INTENT 的 ACTION_SEND EXTRA_TEXT）
        shadowOf(app).clearNextStartedActivities()
        onNodeWithText("分享").performClick()
        waitForIdle()
        val chooserIntent = shadowOf(app).nextStartedActivity
        assertNotNull("点击分享应发出 Chooser Intent", chooserIntent)
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        @Suppress("DEPRECATION")
        val sendIntent = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("Chooser 内应包裹 ACTION_SEND Intent", sendIntent)
        assertEquals(Intent.ACTION_SEND, sendIntent!!.action)
        val sharedText = sendIntent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue("分享日志应保留诊断堆栈", sharedText.contains("CrashTraceLine"))
        secrets.forEach { secret -> assertFalse("分享日志不得包含 [$secret]:\n$sharedText", sharedText.contains(secret)) }
    }

    @Test
    @Config(qualifiers = FeatureScreenshotQualifiers.FOLD8_LANDSCAPE_749_559)
    fun settingsDetail_rotationPreservesScrollPositionAndUnsavedTextDialogDraft() = withAnimatorDurationScale(0f) {
        val repo = InMemorySettingsRepository()
        val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })
        var group by mutableStateOf(SettingsGroup.Appearance)
        var mounted by mutableStateOf(true)
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })

        setContent {
            HiTheme {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    if (mounted) {
                        SettingsDetailPane(
                            group = group,
                            viewModel = vm,
                            onOpenSystemNotificationSettings = { true },
                            showBack = false,
                            onBack = null,
                            blacklistContent = { _, _ -> },
                            contentPadding = PaddingValues(0.dp),
                            externalLinkOpener = { false },
                        )
                    }
                }
            }
        }
        waitForIdle()

        // 1. 矮宽屏下将外观滚动到底部使“显示用户头像”可见，模拟旋转保存与恢复
        onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("显示用户头像"))
        waitForIdle()
        onNodeWithText("显示用户头像").assertIsDisplayed()
        val topBefore = onNodeWithText("显示用户头像").fetchSemanticsNode().boundsInRoot.top

        val savedScroll = registry.performSave()
        mounted = false
        waitForIdle()
        registry = SaveableStateRegistry(savedScroll) { true }
        mounted = true
        waitForIdle()

        val topAfter = onNodeWithText("显示用户头像").fetchSemanticsNode().boundsInRoot.top
        assertEquals("旋转恢复后设置详情页滚动位置应保持不变", topBefore, topAfter, 4f)

        // 2. 切至网络与 DNS -> 打开“论坛服务器”对话框输入未提交草稿 -> 模拟旋转保存与恢复
        group = SettingsGroup.NetworkAndDns
        waitForIdle()
        onNodeWithText("论坛服务器").performScrollTo().performClick()
        waitForIdle()
        val draftUrl = "https://draft-rotated.example.com"
        onNode(hasSetTextAction()).performTextReplacement(draftUrl)
        waitForIdle()

        val savedDialog = registry.performSave()
        mounted = false
        waitForIdle()
        registry = SaveableStateRegistry(savedDialog) { true }
        mounted = true
        waitForIdle()

        onNodeWithText(draftUrl).assertIsDisplayed()
        assertEquals("未点确定前草稿不应提前写入仓库", AppSettings.DEFAULT_FORUM_SERVER, repo.state.value.forumServer)
    }

    @Test
    fun floatingControlsTab_adjustsOnlyButtonsAndCanReset() = withAnimatorDurationScale(0f) {
        val changes = mutableListOf<Triple<Int, Int, Int>>()
        setContent {
            HiTheme {
                ReadingTypographySheet(
                    ReadingTypographyController(onSetFloatingControls = { size, alpha, gap -> changes += Triple(size, alpha, gap) }),
                    onDismiss = {},
                )
            }
        }
        onNodeWithText("字号排版").assertIsDisplayed()
        onNodeWithText("悬浮按钮").performClick()
        onNodeWithContentDescription("增大翻页与回复的底部间距").performScrollTo().performClick()
        onNodeWithContentDescription("增大按钮大小").performScrollTo().performClick()
        onNodeWithContentDescription("减小背景透明度").performScrollTo().performClick()
        onNodeWithText("恢复样式").performScrollTo().performClick()
        runOnIdle { assertEquals(listOf(Triple(100, 50, 12), Triple(105, 50, 12), Triple(105, 45, 12), Triple(100, 50, 10)), changes) }
    }

    @Test
    fun fontSizeControls_stepButtonsAndSliderHitAllSpValuesAndRespectBounds() =
        withAnimatorDurationScale(0f) {
            val repo = InMemorySettingsRepository(AppSettings(themeMode = ThemeMode.LIGHT))
            val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })

            setContent {
                val uiState by vm.uiState.collectAsStateWithLifecycle()
                val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
                HiTheme(
                    cfg.themeMode,
                    cfg.pureBlack,
                    cfg.seed,
                    cfg.fontSizeStep,
                    cfg.lineHeightPreset,
                    titleFontSizeSp = cfg.titleFontSizeSp,
                    bodyFontSizeSp = cfg.bodyFontSizeSp,
                    lineHeightMultiplier = cfg.lineHeightMultiplier,
                    lightBackground = cfg.lightBackground,
                ) {
                    Box(Modifier.width(411.dp)) {
                        SettingsDetailPane(
                            group = SettingsGroup.Typography,
                            viewModel = vm,
                            onOpenSystemNotificationSettings = { true },
                            showBack = true,
                            onBack = {},
                            blacklistContent = { _, _ -> },
                            contentPadding = PaddingValues(0.dp),
                            externalLinkOpener = { false },
                        )
                    }
                }
            }
            waitForIdle()

            val sliderMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            val decNode = onNodeWithContentDescription("减小字号").performScrollTo()
            val incNode = onNodeWithContentDescription("增大字号").performScrollTo()
            val sliderNode = onAllNodes(sliderMatcher)[0].performScrollTo()
            waitForIdle()

            val decBounds = decNode.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
            val incBounds = incNode.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
            val sliderBounds = sliderNode.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("减小字号触控宽应 >= 48dp", with(density) { decBounds.width.toDp() } >= 48.dp)
            assertTrue("减小字号触控高应 >= 48dp", with(density) { decBounds.height.toDp() } >= 48.dp)
            assertTrue("增大字号触控宽应 >= 48dp", with(density) { incBounds.width.toDp() } >= 48.dp)
            assertTrue("增大字号触控高应 >= 48dp", with(density) { incBounds.height.toDp() } >= 48.dp)
            assertTrue("字号滑块触控高应 >= 48dp", with(density) { sliderBounds.height.toDp() } >= 48.dp)

            // 16 -> 13 禁用减号
            repeat(3) {
                decNode.performScrollTo().performClick()
                waitForIdle()
            }
            assertEquals(13, repo.state.value.titleFontSizeSp)
            assertEquals(13, repo.state.value.bodyFontSizeSp)
            decNode.performScrollTo().assertIsNotEnabled()
            incNode.performScrollTo().assertIsEnabled()

            // SetProgress 到 28sp 禁用加号
            sliderNode.performSemanticsAction(SemanticsActions.SetProgress) { it(28f) }
            waitForIdle()
            assertEquals(28, repo.state.value.titleFontSizeSp)
            assertEquals(28, repo.state.value.bodyFontSizeSp)
            incNode.performScrollTo().assertIsNotEnabled()

            // 切换为独立标题/正文字号后，分别调节互不影响
            onNodeWithText("同步标题").performScrollTo().performClick()
            waitForIdle()
            assertEquals(false, repo.state.value.linkTitleBodyFontSize)
            vm.setTitleFontSizeSp(22)
            vm.setBodyFontSizeSp(15)
            waitForIdle()
            assertEquals(22, repo.state.value.titleFontSizeSp)
            assertEquals(15, repo.state.value.bodyFontSizeSp)

            // 行距滑块与预设（独立模式有两个字号滑块，行距滑块位于索引 2）
            val lineHeightSlider = onAllNodes(sliderMatcher)[2].performScrollTo()
            lineHeightSlider.performSemanticsAction(SemanticsActions.SetProgress) { it(1.10f) }
            waitForIdle()
            assertEquals(1.10f, repo.state.value.lineHeightMultiplier, 0.001f)
            onNodeWithText("1.10×").performScrollTo().assertIsDisplayed()

            onNodeWithText("紧凑").performScrollTo().performClick()
            waitForIdle()
            assertEquals(1.20f, repo.state.value.lineHeightMultiplier, 0.001f)

            // 点击恢复排版
            onNodeWithText("恢复排版").performScrollTo().performClick()
            waitForIdle()
            assertEquals(true, repo.state.value.linkTitleBodyFontSize)
            assertEquals(16, repo.state.value.titleFontSizeSp)
            assertEquals(16, repo.state.value.bodyFontSizeSp)
            assertEquals(1.60f, repo.state.value.lineHeightMultiplier, 0.001f)
        }

    @Test
    @Config(qualifiers = FeatureScreenshotQualifiers.NARROW_340_800, fontScale = 1.3f)
    fun fontSizeControls_w340_step10_scale130_unclippedAndTouchTargetsAtLeast48dp() =
        withAnimatorDurationScale(0f) {
            val repo = InMemorySettingsRepository(
                AppSettings(themeMode = ThemeMode.LIGHT, titleFontSizeSp = 28, bodyFontSizeSp = 28),
            )
            val vm = SettingsViewModel(repo, RecordingNotificationScheduler(), FakeCacheManager(), SettingsErrorLogStore { "" })

            setContent {
                val uiState by vm.uiState.collectAsStateWithLifecycle()
                val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
                HiTheme(
                    cfg.themeMode,
                    cfg.pureBlack,
                    cfg.seed,
                    cfg.fontSizeStep,
                    cfg.lineHeightPreset,
                    titleFontSizeSp = cfg.titleFontSizeSp,
                    bodyFontSizeSp = cfg.bodyFontSizeSp,
                    lineHeightMultiplier = cfg.lineHeightMultiplier,
                    lightBackground = cfg.lightBackground,
                ) {
                    SettingsDetailPane(
                        group = SettingsGroup.Typography,
                        viewModel = vm,
                        onOpenSystemNotificationSettings = { true },
                        showBack = true,
                        onBack = {},
                        blacklistContent = { _, _ -> },
                        contentPadding = PaddingValues(0.dp),
                        externalLinkOpener = { false },
                    )
                }
            }
            waitForIdle()

            val rootBounds = onRoot().fetchSemanticsNode().boundsInRoot
            val sliderMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            val valueBounds = onNodeWithText("28sp").performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("28sp 不得越出 340dp 根边界", valueBounds.right <= rootBounds.right + 0.5f)

            val decBounds = onNodeWithContentDescription("减小字号").performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val sliderBounds = onAllNodes(sliderMatcher)[0].performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val incBounds = onNodeWithContentDescription("增大字号").performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot

            listOf("减小字号" to decBounds, "字号滑块" to sliderBounds, "增大字号" to incBounds).forEach { (name, b) ->
                assertTrue("$name 不得越出 340dp 根边界：$b vs $rootBounds", b.left >= rootBounds.left - 0.5f && b.right <= rootBounds.right + 0.5f)
                assertTrue("$name 高度应 >= 48dp", with(density) { b.height.toDp() } >= 48.dp)
            }
            assertTrue("减小字号宽应 >= 48dp", with(density) { decBounds.width.toDp() } >= 48.dp)
            assertTrue("增大字号宽应 >= 48dp", with(density) { incBounds.width.toDp() } >= 48.dp)
            assertTrue("减小字号与滑块不得重叠：$decBounds vs $sliderBounds", decBounds.right <= sliderBounds.left + 1f)
            assertTrue("滑块与增大字号不得重叠：$sliderBounds vs $incBounds", sliderBounds.right <= incBounds.left + 1f)
        }

    @Test
    fun settingsGroupsPane_displaysAllGroupsAndNotifiesSelection() = withAnimatorDurationScale(0f) {
        val clicked = mutableListOf<SettingsGroup>()
        setContent {
            HiTheme {
                SettingsGroupsPane(
                    selectedGroup = SettingsGroup.Appearance,
                    isSidebar = true,
                    showBack = false,
                    onBack = null,
                    onSelectGroup = { clicked += it },
                    contentPadding = PaddingValues(0.dp),
                    listState = LazyListState(),
                )
            }
        }
        waitForIdle()
        assertGlassSurfaceCountAtMost(0)
        val labels = listOf("外观", "页面布局", "字号与排版", "墨水屏", "阅读与交互", "论坛与发帖", "用户与过滤", "通知与免打扰", "网络与 DNS（DoH）", "图片与存储", "关于")
        labels.forEach { label ->
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
            onNodeWithText(label).assertIsDisplayed().performClick()
        }
        assertEquals(SettingsGroup.entries, clicked)
    }

    @Test
    fun settingsProfileUiModule_bindsSettingsProfilePaneRendererImplAsSingleton() {
        assertNotNull(SettingsProfileUiModule::class.java.getAnnotation(Module::class.java))
        assertTrue(SettingsProfilePaneRendererImpl::class.java.isAnnotationPresent(Singleton::class.java))
        assertTrue(SettingsProfilePaneRendererImpl::class.java.declaredConstructors.any { it.isAnnotationPresent(Inject::class.java) })
        val bindMethod = SettingsProfileUiModule::class.java.getDeclaredMethod("bindSettingsProfilePaneRenderer", SettingsProfilePaneRendererImpl::class.java)
        assertTrue(bindMethod.isAnnotationPresent(Binds::class.java))
        assertTrue(bindMethod.isAnnotationPresent(Singleton::class.java))
        assertEquals(SettingsProfilePaneRenderer::class.java, bindMethod.returnType)
    }

    private class InMemorySettingsRepository(initial: AppSettings = AppSettings()) : FakeSettingsRepository(initial)

    private class RecordingNotificationScheduler : NotificationScheduler {
        val syncedValues = mutableListOf<Boolean>()
        override fun syncSchedule(notificationsEnabled: Boolean) { syncedValues += notificationsEnabled }
        override suspend fun syncFromSettings() = Unit
        override fun schedule() { syncedValues += true }
        override fun cancel() { syncedValues += false }
    }

    private class FakeCacheManager(
        private var initialImageBytes: Long = 0L,
        private val pendingImageClear: CompletableDeferred<Long>? = null,
        private val webClearBytes: Long = 0L,
    ) : SettingsCacheManager {
        override suspend fun getImageCacheSizeBytes(): Long = initialImageBytes
        override suspend fun clearImageCache(): Long {
            val freed = pendingImageClear?.await() ?: initialImageBytes
            initialImageBytes = 0L
            return freed
        }
        override suspend fun clearWebCache(): Long = webClearBytes
    }
}
