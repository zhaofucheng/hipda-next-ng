package net.jejer.hipda.feature.settings

import android.app.Application
import android.content.res.Resources
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import net.jejer.hipda.R
import net.jejer.hipda.data.network.DirectConnectConfig
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.PostImageQuality
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.update.createTestSignature
import net.jejer.hipda.data.update.createTestSigningInfo
import net.jejer.hipda.data.update.sha256Hex
import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w340dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsGuidanceTest {
    @Test
    fun supportCodeRequiresOriginalBytesAndReleaseSigner() = runBlocking {
        useReleaseSigner()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val resources = app.resources
        val encoded = resources.openRawResource(R.raw.support_code).use { it.readBytes() }
        val caller = Thread.currentThread()
        val verified = readVerifiedSupportCode(app) {
            assertTrue(Thread.currentThread() !== caller)
            resources.openRawResource(R.raw.support_code)
        }
        assertEquals(ORIGINAL_SUPPORT_SHA256, sha256Hex(requireNotNull(verified)))
        assertFalse(encoded.contentEquals(verified))
        assertFalse(encoded[0] == 0xff.toByte() && encoded[1] == 0xd8.toByte())

        val replaced = encoded.copyOf()
        val index = replaced.size / 2
        replaced[index] = (replaced[index].toInt() xor 1).toByte()
        assertNull(readVerifiedSupportCode(app) { replaced.inputStream() })
        assertNull(readVerifiedSupportCode(app) { encoded.inputStream(0, encoded.size - 1) })
        assertNull(readVerifiedSupportCode(app) { (encoded + 0.toByte()).inputStream() })
        assertNull(readVerifiedSupportCode(app) { byteArrayOf().inputStream() })
        assertNull(readVerifiedSupportCode(app) { throw Resources.NotFoundException() })
        assertNull(readVerifiedSupportCode(app) { throw IOException() })
        assertNull(readVerifiedSupportCode(app) { verified.inputStream() })

        val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        val release = requireNotNull(info.signingInfo?.apkContentsSigners).single()
        info.signingInfo = createTestSigningInfo(release, createTestSignature(primary = true))
        assertNull(readVerifiedSupportCode(app) { encoded.inputStream() })
        info.signingInfo = null
        assertNull(readVerifiedSupportCode(app) { encoded.inputStream() })
    }

    @Test
    fun wrongSignerHidesSupportCodeAndDisablesSave() = withAnimatorDurationScale(0f) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).signingInfo =
            createTestSigningInfo(createTestSignature(primary = false))
        setContent { HiTheme { SupportDialog {} } }
        assertSupportUnavailable()
    }

    @Test
    fun replacedSupportCodeHidesImageAndDisablesSave() = withAnimatorDurationScale(0f) {
        useReleaseSigner()
        val base = ApplicationProvider.getApplicationContext<Application>().resources
        @Suppress("DEPRECATION")
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun openRawResource(id: Int): InputStream =
                if (id == R.raw.support_code) byteArrayOf(1, 2, 3).inputStream() else super.openRawResource(id)
        }
        setContent {
            CompositionLocalProvider(LocalResources provides resources) { HiTheme { SupportDialog {} } }
        }
        assertSupportUnavailable()
    }

    private suspend fun ComposeUiTest.assertSupportUnavailable() {
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasText("赞赏码暂时无法显示")).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithContentDescription("微信赞赏码").assertDoesNotExist()
        onNodeWithText("保存赞赏码").assertIsNotEnabled()
        onNodeWithText("关闭").assertIsEnabled()
    }

    private suspend fun ComposeUiTest.waitForSupportCode() {
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithContentDescription("微信赞赏码").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("保存赞赏码").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun supportAppearsOnlyOnDemandAndClosesBackToAbout() = withAnimatorDurationScale(0f) {
        useReleaseSigner()
        showGroup(SettingsGroup.About, AppSettings())
        onNodeWithContentDescription("微信赞赏码").assertDoesNotExist()
        onNodeWithText("支持开发").performScrollTo().performClick()
        onNodeWithText("Token", substring = true).assertIsDisplayed()
        waitForSupportCode()
        onNodeWithContentDescription("微信赞赏码").assertIsDisplayed()
        waitUntil(timeoutMillis = 5000) {
            val code = onNodeWithContentDescription("微信赞赏码").captureToImage().asAndroidBitmap()
            val sample = code.getPixel(code.width / 2, code.height / 2)
            android.graphics.Color.red(sample) < 225 && android.graphics.Color.alpha(sample) > 0
        }
        onNodeWithText("关闭").performClick()
        onNodeWithContentDescription("微信赞赏码").assertDoesNotExist()
        onNodeWithText("支持开发").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w760dp-h340dp-xhdpi")
    fun landscapeDarkSupportScrollsWithoutHidingSaveOrClose() = withAnimatorDurationScale(0f) {
        useReleaseSigner()
        setContent { HiTheme(themeMode = HiThemeMode.DARK) { SupportDialog {} } }
        waitForSupportCode()
        onNodeWithText("关闭").assertIsDisplayed()
        onNodeWithContentDescription("微信赞赏码").performScrollTo().assertIsDisplayed()
        onNodeWithText("微信扫一扫", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun coldLaunchUsesSystemBeforeDataStoreAndKeepsUserSelection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val previous = DirectConnectConfig.mode
        try {
            assertEquals(DirectConnectMode.SYSTEM, StartupSettingsSnapshotStore(app).read().directConnectMode)
            assertEquals(DirectConnectMode.SYSTEM, DirectConnectConfig.mode)
            for (choice in DirectConnectMode.entries) {
                StartupSettingsSnapshotStore(app).write(AppSettings(directConnectMode = choice))
                assertEquals(choice, StartupSettingsSnapshotStore(app).read().directConnectMode)
                assertEquals(choice, DirectConnectConfig.mode)
            }
        } finally {
            DirectConnectConfig.mode = previous
        }
    }

    @Test
    fun feedbackOptions_preserveCustomSelectionsWhileOffAndAllowIndependentAnimations() = withAnimatorDurationScale(0f) {
        val repo = showGroup(SettingsGroup.ReadingAndInteraction, AppSettings())
        onNodeWithText("触感场景").performScrollTo().performClick()
        onNodeWithText("点按打开帖子").performScrollTo().assertIsOn().performClick()
        onAllNodes(hasText("关闭"))[1].performScrollTo().performClick()
        onNodeWithText("触感已关闭", substring = true).assertExists()
        onNodeWithText("切换版块").performScrollTo().performClick()
        onNodeWithText("轻柔").performScrollTo().performClick()
        onNodeWithText("已开启 4 项，共 6 项").assertExists()
        onNodeWithText("界面动画").performScrollTo().assertIsOn().performClick()
        waitForIdle()
        assertFalse(repo.state.value.animationsEnabled)
        assertEquals(HapticFeedbackLevel.LIGHT, repo.state.value.hapticFeedbackLevel)
        assertEquals(setOf(HapticAction.SWITCH_FORUM, HapticAction.OPEN_THREAD), repo.state.value.disabledHaptics)
    }

    @Test
    fun defaultConnectionRowShowsSystemAndRetainsManualSmart() = withAnimatorDurationScale(0f) {
        val repo = showGroup(SettingsGroup.NetworkAndDns, AppSettings())
        onNodeWithText("加密 DNS（DoH）").assertExists()
        onNodeWithText("帖子预加载").assertDoesNotExist()
        onNodeWithText("跟随系统").performScrollTo().assertIsSelected()
        onNodeWithText("智能").performClick()
        onNodeWithText("智能").assertIsSelected()
        assertEquals(DirectConnectMode.SMART, repo.state.value.directConnectMode)
    }

    @Test
    fun systemConnectionStillAllowsCustomDohManagementWithoutEnablingIt() = withAnimatorDurationScale(0f) {
        val repo = showGroup(SettingsGroup.NetworkAndDns, AppSettings(directConnectMode = DirectConnectMode.SYSTEM))
        onNodeWithText("暂不能测试或启用", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("全部测速").assertIsNotEnabled()
        onNodeWithContentDescription("测速 Alibaba").assertIsNotEnabled()
        onNode(isSelectable() and hasText("Alibaba")).assertIsNotEnabled()
        onNodeWithContentDescription("添加节点").performScrollTo().performClick()
        // SetText exercises the editor without Robolectric polling the focused IME cursor.
        fun SemanticsNodeInteraction.replaceText(text: String) =
            performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }
        val url = onNode(hasSetTextAction() and hasText("DoH 地址（HTTPS）"))
        url.replaceText("http://dns.example.org/query")
        onNodeWithText("保存").performClick()
        onNodeWithText("请检查名称", substring = true).assertExists()
        url.replaceText(DohServer.presets.first().url)
        onNodeWithText("保存").performClick()
        onNodeWithText("地址已存在", substring = true).assertExists()
        assertTrue(repo.state.value.doh.custom.isEmpty())

        val endpoint = "https://dns.example.org/private-path"
        url.replaceText(endpoint)
        onNodeWithText("高级选项").performScrollTo().performClick()
        onNode(hasSetTextAction() and hasText("引导 IP", substring = true)).replaceText("1.1.1.1")
        onNodeWithText("使用 POST 请求").performScrollTo().performClick()
        onNodeWithText("保存").performClick()
        runOnIdle {
            val saved = repo.state.value
            assertNull(saved.doh.selected)
            repo.state.value = saved.copy(doh = saved.doh.select(saved.doh.custom.single()))
        }
        onNodeWithContentDescription("管理 dns.example.org").performScrollTo().performClick()
        onNodeWithText("编辑节点").performClick()
        onNode(hasSetTextAction() and hasText("名称（可选）")).replaceText("自定义")
        onNodeWithText("保存").performClick()
        onNode(isSelectable() and hasText("自定义") and hasText("dns.example.org") and hasText("已暂停"))
            .performScrollTo().assertIsSelected().assertIsNotEnabled()
        onNodeWithText("private-path", substring = true).assertDoesNotExist()
        assertEquals(DohServer("自定义", endpoint, listOf("1.1.1.1"), true), repo.state.value.doh.selected)
        onNodeWithContentDescription("管理 自定义").performScrollTo().performClick()
        onNodeWithText("编辑节点").performClick()
        onNodeWithText("使用 POST 请求").performScrollTo().assertIsOn().performClick()
        onNodeWithText("保存").performClick()
        waitForIdle()
        assertNull(repo.state.value.doh.selected)
        onNodeWithContentDescription("管理 自定义").performScrollTo().performClick()
        onNodeWithText("删除节点").performClick()
        onNodeWithText("确认删除").performClick()
        waitForIdle()
        assertTrue(repo.state.value.doh.custom.isEmpty())
    }

    @Test
    fun helpOpensScrollableLocalDocumentWithoutChangingGroup() = withAnimatorDurationScale(0f) {
        var selection: SettingsGroup? = null
        setContent {
            HiTheme {
                SettingsGroupsPane(
                    selectedGroup = SettingsGroup.Notification,
                    isSidebar = true,
                    showBack = false,
                    onBack = null,
                    onSelectGroup = { selection = it },
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        onNodeWithText("帮助").assertIsDisplayed().performClick()
        onNodeWithText("使用帮助").assertIsDisplayed()
        val body = hasText("速览首楼", substring = true) and hasText("发送超时", substring = true) and
            hasText("我的 › 设置 › 页面布局 › 版块切换", substring = true) and
            hasText("悬浮单箭头", substring = true) and hasText("页码两侧的双箭头", substring = true) and
            hasText("箭头带横线", substring = true) and hasScrollAction()
        waitUntil(timeoutMillis = 3_000L) { onAllNodes(body).fetchSemanticsNodes().isNotEmpty() }
        onNode(body).assertIsDisplayed()
        onNodeWithText("关闭").performClick()
        onNodeWithText("使用帮助").assertDoesNotExist()
        onNodeWithText("通知与免打扰").assertIsSelected()
        assertNull(selection)
    }

    @Test
    fun legacyQualityStaysSelectedUntilUserChoosesAnotherMode() = withAnimatorDurationScale(0f) {
        val repo = showGroup(
            SettingsGroup.NetworkAndCache,
            AppSettings(postImageQuality = PostImageQuality.WIFI_ONLY_HIGH, threadPrefetchEnabled = true),
        )
        onNodeWithText("按网络").assertIsSelected()
        onNodeWithText("连接方式").assertDoesNotExist()
        onNodeWithText("论坛服务器").assertDoesNotExist()
        onNodeWithText("自动高清").assertIsNotSelected()
        onNodeWithText("仅在非计费网络", substring = true).assertIsDisplayed()
        assertEquals(PostImageQuality.WIFI_ONLY_HIGH, repo.state.value.postImageQuality)

        onNodeWithText("点击加载").performClick()
        onNodeWithText("按网络").assertDoesNotExist()
        onNodeWithText("点击加载").assertIsSelected()
        onNodeWithText("帖子预加载").assertIsOn()
        val description = onNodeWithText("论坛列表暂停预加载", substring = true, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        description.performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertTrue(layout.lineCount > 2)
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
        assertEquals(PostImageQuality.CLICK_TO_LOAD, repo.state.value.postImageQuality)
        assertTrue(repo.state.value.threadPrefetchEnabled)

        onNodeWithText("仅缩略图").performScrollTo().performClick()
        onNodeWithText("没有缩略图时", substring = true).assertIsDisplayed()
        onNodeWithText("最多 8 个帖子", substring = true).assertIsDisplayed()
    }

    @Test
    fun equalQuietHoursExplainInactivityOnlyWhenEnabled() = withAnimatorDurationScale(0f) {
        val repo = showGroup(
            SettingsGroup.Notification,
            AppSettings(silentModeEnabled = false, silentBeginMinutes = 60, silentEndMinutes = 60),
        )
        val warning = hasText("开始和结束时间相同", substring = true)
        onNode(warning).assertDoesNotExist()
        onNodeWithText("免打扰时段").performClick()
        onNode(warning).assertIsDisplayed()
        runOnIdle { repo.state.value = repo.state.value.copy(silentBeginMinutes = 23 * 60) }
        onNode(warning).assertDoesNotExist()
        onNodeWithText("可跨午夜", substring = true).assertIsDisplayed()
    }

    @Test
    fun linkAloneDoesNotSatisfyTailTextRequirement() = withAnimatorDurationScale(0f) {
        val repo = showGroup(
            SettingsGroup.ForumAndPost,
            AppSettings(tailEnabled = true, tailText = "", tailUrl = "https://example.invalid/"),
        )
        val warning = hasText("只填链接", substring = true)
        onNode(warning).assertIsDisplayed()
        runOnIdle { repo.state.value = repo.state.value.copy(tailText = "我的签名") }
        onNode(warning).assertDoesNotExist()
        onNodeWithText("我的签名").assertIsDisplayed()
    }

    private suspend fun ComposeUiTest.showGroup(group: SettingsGroup, settings: AppSettings): FakeSettingsRepository {
        val repo = FakeSettingsRepository(settings)
        val vm = SettingsViewModel(
            settingsRepository = repo,
            notificationScheduler = object : NotificationScheduler {
                override fun syncSchedule(notificationsEnabled: Boolean) = Unit
                override suspend fun syncFromSettings() = Unit
                override fun schedule() = Unit
                override fun cancel() = Unit
            },
            cacheManager = object : SettingsCacheManager {
                override suspend fun getImageCacheSizeBytes() = 0L
                override suspend fun clearImageCache() = 0L
                override suspend fun clearWebCache() = 0L
            },
            errorLogStore = SettingsErrorLogStore { "" },
        )
        setContent {
            HiTheme {
                SettingsDetailPane(
                    group = group,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { false },
                    showBack = true,
                    onBack = {},
                    externalLinkOpener = { false },
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.width(240.dp),
                )
            }
        }
        waitForIdle()
        return repo
    }
}
