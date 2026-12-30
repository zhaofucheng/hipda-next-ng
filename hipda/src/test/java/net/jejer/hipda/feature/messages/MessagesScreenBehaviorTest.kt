package net.jejer.hipda.feature.messages

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dagger.Binds
import dagger.Module
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.*
import net.jejer.hipda.data.message.*
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.di.MessagesUiModule
import net.jejer.hipda.feature.app.MultiPaneTestHarness
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.parser.common.*
import net.jejer.hipda.parser.message.*
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HI_CHROME_MAX_FONT_SCALE
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiHighlighterTab
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * E8 消息页与短消息对话核心交互自动化 UI 测试：
 * 直接通过 [MessagesPaneRendererImpl] 驱动，覆盖验收 1–2、B2 冷却重发拦截 UI、S3 150ms 防闪、S4 窄列省略 `⋮` 与 Hilt 绑定校验。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    application = Application::class,
    sdk = [34],
    qualifiers = FeatureScreenshotQualifiers.PHONE_411_891,
)
class MessagesScreenBehaviorTest {

    @Test
    fun smsConversation_optimisticSendConfirmCooldownAndEditableDuringCountdown_zeroGlass() = withAnimatorDurationScale(0f) {
        val clock = AtomicLong(1_700_000_000_000L)
        val sendGate = CompletableDeferred<SmsSendOutcome>()
        val smsRepo = FakeSmsRepository(
            clock = { clock.get() },
            initialMessages = listOf(SmsMessageItem("20000", "Alice", null, "10:00", "早安 :)", isNew = false, isMine = false)),
            onSend = { _, _, _ -> sendGate.await() },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope))
            setContent {
                val snackbarHostState = remember { SnackbarHostState() }
                val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                        Box(Modifier.fillMaxSize()) {
                            renderer.ConversationContent(SmsConversationArgs("20000", "Alice"), true, {}, { _, _, _ -> }, {}, PaddingValues(0.dp))
                            HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Alice").assertIsDisplayed()
            assertGlassSurfaceCountAtMost(0)

            // 1. 输入并点击发送 -> 气泡立即入列且显示“正在发送…”进度圈
            onNode(hasSetTextAction()).performTextInput("乐观发送测试")
            onNodeWithContentDescription("发送").assertIsEnabled().performClick()
            waitForIdle()
            onNodeWithText("乐观发送测试").assertIsDisplayed()
            onNodeWithContentDescription("正在发送…").assertIsDisplayed()

            // 2. 服务器确认成功 -> 假仓库自动启动 15 秒冷却，进度圈消失，发送按钮切换为 15 秒倒计时且禁用
            sendGate.complete(SmsSendOutcome.Sent)
            waitUntil { onAllNodes(hasContentDescription("15 秒后可发送")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithContentDescription("正在发送…").assertDoesNotExist()
            onNodeWithContentDescription("15 秒后可发送").assertIsDisplayed().assertIsNotEnabled()

            // 3. 冷却期间允许继续编辑输入，发送仍禁用
            onNode(hasSetTextAction()).performTextInput("倒计时期间继续编辑")
            waitForIdle()
            onNodeWithText("倒计时期间继续编辑").assertIsDisplayed()
            onNodeWithContentDescription("15 秒后可发送").assertIsNotEnabled()

            // 4. 冷却结束后恢复发送按钮且可用
            clock.addAndGet(15_000L)
            smsRepo.clearCooldown()
            waitUntil { onAllNodes(hasContentDescription("发送")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithContentDescription("发送").assertIsDisplayed().assertIsEnabled()
            assertGlassSurfaceCountAtMost(0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun smsConversation_sendFailureResendSuccessAndDeleteWithUndoSnackbar() = withAnimatorDurationScale(0f) {
        val clock = AtomicLong(1_700_000_000_000L)
        var sendAttempt = 0
        val smsRepo = FakeSmsRepository(
            clock = { clock.get() },
            initialMessages = listOf(SmsMessageItem("20000", "Bob", null, "11:00", "历史消息", isNew = false, isMine = false)),
            onSend = { _, _, _ ->
                sendAttempt++
                when (sendAttempt) {
                    1 -> SmsSendOutcome.Error("network")
                    2 -> SmsSendOutcome.Sent
                    else -> SmsSendOutcome.Rejected("服务器拒绝")
                }
            },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope))
            setContent {
                val snackbarHostState = remember { SnackbarHostState() }
                val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                        Box(Modifier.fillMaxSize()) {
                            renderer.ConversationContent(SmsConversationArgs("20000", "Bob"), true, {}, { _, _, _ -> }, {}, PaddingValues(0.dp))
                            HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            waitForIdle()

            // 1. 首次发送失败 -> 气泡旁常驻红色感叹号“发送失败”
            onNode(hasSetTextAction()).performTextInput("需要重发的消息")
            onNodeWithContentDescription("发送").performClick()
            waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithText("需要重发的消息").assertIsDisplayed()
            onNodeWithContentDescription("发送失败").assertIsDisplayed()

            // 2. 点感叹号 -> 选“重发” -> 发送成功，感叹号消失并启动 15 秒冷却
            onNodeWithContentDescription("发送失败").performClick()
            waitForIdle()
            onNodeWithText("重发").assertIsDisplayed().performClick()
            waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().isEmpty() }
            waitForIdle()
            assertEquals(2, sendAttempt)

            // 等待冷却结束后再发下一条失败消息
            clock.addAndGet(15_000L)
            smsRepo.clearCooldown()
            waitUntil { onAllNodes(hasContentDescription("发送")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()

            // 3. 再发一条失败消息 -> 点感叹号 -> 选“删除” -> 气泡消失且弹“已删除”+“撤销” -> 点“撤销”原位恢复
            onNode(hasSetTextAction()).performTextInput("将要删除再撤销的消息")
            onNodeWithContentDescription("发送").performClick()
            waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()

            onNodeWithContentDescription("发送失败").performClick()
            waitForIdle()
            onNodeWithText("删除").assertIsDisplayed().performClick()
            waitForIdle()

            onNodeWithText("将要删除再撤销的消息").assertDoesNotExist()
            onNodeWithText("已删除").assertIsDisplayed()
            onNodeWithText("撤销").assertIsDisplayed().performClick()
            waitForIdle()

            onNodeWithText("将要删除再撤销的消息").assertIsDisplayed()
            onNodeWithContentDescription("发送失败").assertIsDisplayed()
            assertGlassSurfaceCountAtMost(0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun smsConversation_resendBlockedDuringCooldown_keepsFailedAndShowsCooldownSnackbar() = withAnimatorDurationScale(0f) {
        val clock = AtomicLong(1_700_000_000_000L)
        val smsRepo = FakeSmsRepository(
            clock = { clock.get() },
            initialMessages = listOf(SmsMessageItem("20000", "Bob", null, "11:00", "历史消息", isNew = false, isMine = false)),
            onSend = { _, _, msg -> if (msg == "失败首条") SmsSendOutcome.Error("500") else SmsSendOutcome.Sent },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope))
            setContent {
                val snackbarHostState = remember { SnackbarHostState() }
                val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                        Box(Modifier.fillMaxSize()) {
                            renderer.ConversationContent(SmsConversationArgs("20000", "Bob"), true, {}, { _, _, _ -> }, {}, PaddingValues(0.dp))
                            HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            waitForIdle()

            // M1 失败（不触发冷却），随后 M2 成功（触发 15 秒冷却）
            onNode(hasSetTextAction()).performTextInput("失败首条")
            onNodeWithContentDescription("发送").performClick()
            waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().isNotEmpty() }

            onNode(hasSetTextAction()).performTextInput("成功次条")
            onNodeWithContentDescription("发送").performClick()
            waitUntil { onAllNodes(hasContentDescription("15 秒后可发送")).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            assertEquals(2, smsRepo.sendCallCount.get())

            // 冷却期间点击失败气泡“重发” -> 被 ViewModel 拦截，0 次仓库调用，保持失败态并弹冷却提示 Snackbar
            onNodeWithContentDescription("发送失败").performClick()
            waitForIdle()
            onNodeWithText("重发").performClick()
            waitForIdle()

            assertEquals("冷却期内重发不得调用仓库 sendSms", 2, smsRepo.sendCallCount.get())
            onNodeWithContentDescription("发送失败").assertIsDisplayed()
            onNodeWithText("发送太快，请等 15 秒后再试").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun smsConversation_consecutiveDeleteTwoFailedThenUndo_dismissesFirstSnackbarAndRestoresOnlySecondInPlace() =
        withAnimatorDurationScale(0f) {
            val clock = AtomicLong(1_700_000_000_000L)
            val smsRepo = FakeSmsRepository(
                clock = { clock.get() },
                initialMessages = listOf(SmsMessageItem("20000", "Bob", null, "10:00", "历史首条", false, false)),
                onSend = { _, _, msg -> if (msg == "尾条成功") SmsSendOutcome.Sent else SmsSendOutcome.Error("500") },
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val vm = SmsConversationViewModel(smsRepo, FakeAuthRepository(signedIn = true), idleGateway(scope), parserDispatcher = Dispatchers.Main.immediate) { clock.get() }
            try {
                setContent {
                    val snackbarHostState = remember { SnackbarHostState() }
                    val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                    HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                        CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                            Box(Modifier.fillMaxSize()) {
                                SmsConversationScreen(SmsConversationArgs("20000", "Bob"), true, {}, { _, _, _ -> }, {}, PaddingValues(0.dp), vm)
                                HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                            }
                        }
                    }
                }
                waitForIdle()

                onNodeWithText("历史首条").assertIsDisplayed()
                // 连续构造：[历史首条, 失败第一条, 失败第二条, 尾条成功]
                onNode(hasSetTextAction()).performTextInput("失败第一条")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().size == 1 }

                onNode(hasSetTextAction()).performTextInput("失败第二条")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().size == 2 }

                onNode(hasSetTextAction()).performTextInput("尾条成功")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("15 秒后可发送")).fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()

                // 连续删除第一条、第二条失败消息（第一条 Snackbar 仍在展示时直接删第二条 -> 立即关掉上一条）
                onAllNodes(hasContentDescription("发送失败"))[0].performClick()
                waitForIdle()
                onNodeWithText("删除").performClick()
                waitForIdle()
                onNodeWithText("失败第一条").assertDoesNotExist()
                onNodeWithText("已删除").assertIsDisplayed()

                onAllNodes(hasContentDescription("发送失败"))[0].performClick()
                waitForIdle()
                onNodeWithText("删除").performClick()
                waitForIdle()
                onNodeWithText("失败第二条").assertDoesNotExist()
                onNodeWithText("已删除").assertIsDisplayed()

                // 点击当前 Snackbar 的“撤销” -> 只恢复第二条，且回到原位置（历史首条之后、尾条成功之前）
                onNodeWithText("撤销").assertIsDisplayed().performClick()
                waitForIdle()

                onNodeWithText("失败第一条").assertDoesNotExist()
                onNodeWithText("失败第二条").assertIsDisplayed()
                assertEquals(
                    listOf("历史首条", "失败第二条", "尾条成功"),
                    vm.uiState.value.messages.map { it.rawMessage ?: it.contentHtml },
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun r2s1_smsConversation_cooldownAndErrorEventsImmediatelyReplaceActiveUndoSnackbar() =
        withAnimatorDurationScale(0f) {
            val clock = AtomicLong(1_700_000_000_000L)
            var failRefresh = false
            val initialHistory = listOf(SmsMessageItem("20000", "Bob", null, "10:00", "历史首条", false, false))
            val smsRepo = FakeSmsRepository(
                clock = { clock.get() },
                initialMessages = initialHistory,
                onLoadDetail = {
                    if (failRefresh) MessageResult.Error("refresh_failed")
                    else MessageResult.Success(SmsDetailPage("10000", "HiUser", "fh", initialHistory, fakePageMeta(), hasContainer = true))
                },
                onSend = { _, _, msg -> if (msg == "尾条成功") SmsSendOutcome.Sent else SmsSendOutcome.Error("500") },
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val vm = SmsConversationViewModel(smsRepo, FakeAuthRepository(signedIn = true), idleGateway(scope)) { clock.get() }
            try {
                setContent {
                    val snackbarHostState = remember { SnackbarHostState() }
                    val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                    HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                        CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                            Box(Modifier.fillMaxSize()) {
                                SmsConversationScreen(SmsConversationArgs("20000", "Bob"), true, {}, { _, _, _ -> }, {}, PaddingValues(0.dp), vm)
                                HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                            }
                        }
                    }
                }
                waitForIdle()

                // 构造两条失败气泡 + 一条成功气泡（激活 15 秒冷却）
                onNode(hasSetTextAction()).performTextInput("失败第一条")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().size == 1 }

                onNode(hasSetTextAction()).performTextInput("失败第二条")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("发送失败")).fetchSemanticsNodes().size == 2 }

                onNode(hasSetTextAction()).performTextInput("尾条成功")
                onNodeWithContentDescription("发送").performClick()
                waitUntil { onAllNodes(hasContentDescription("15 秒后可发送")).fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()

                // 1. 删除第一条失败气泡 -> 10s「已删除 | 撤销」Snackbar 在途（不推进超时）
                onAllNodes(hasContentDescription("发送失败"))[0].performClick()
                waitForIdle()
                onNodeWithText("删除").performClick()
                waitForIdle()
                onNodeWithText("失败第一条").assertDoesNotExist()
                onNodeWithText("已删除").assertIsDisplayed()
                onNodeWithText("撤销").assertIsDisplayed()

                // 立即对第二条失败气泡点击重发 -> 触发 CooldownBlocked，必须立即顶替旧撤销条且不误触发撤销回调
                onAllNodes(hasContentDescription("发送失败"))[0].performClick()
                waitForIdle()
                onNodeWithText("重发").performClick()
                waitForIdle()

                onNodeWithText("发送太快，请等 15 秒后再试").assertIsDisplayed()
                onNodeWithText("已删除").assertDoesNotExist()
                onNodeWithText("撤销").assertDoesNotExist()
                onNodeWithText("失败第一条").assertDoesNotExist()

                // 2. 等待冷却提示自然消退后再删第二条失败气泡 -> 立即触发 ShowError（刷新失败）同样即时顶替旧撤销条
                mainClock.advanceTimeBy(5_000L)
                waitForIdle()
                onNodeWithText("发送太快，请等 15 秒后再试").assertDoesNotExist()

                onAllNodes(hasContentDescription("发送失败"))[0].performClick()
                waitForIdle()
                onNodeWithText("删除").performClick()
                waitForIdle()
                onNodeWithText("失败第二条").assertDoesNotExist()
                onNodeWithText("已删除").assertIsDisplayed()

                failRefresh = true
                runOnIdle { vm.refresh() }
                waitForIdle()

                onNodeWithText("已删除").assertDoesNotExist()
                onNodeWithText("撤销").assertDoesNotExist()
                onNodeWithText("重试").assertIsDisplayed()
                onNodeWithText("失败第二条").assertDoesNotExist()
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun smsList_clearConfirmationDialogAndLoggedOutPromptAndSidebarMorphing() = withAnimatorDurationScale(0f) {
        val clearedUids = mutableListOf<String>()
        val smsRepo = FakeSmsRepository(
            initialConversations = listOf(
                SmsConversationItem("20001", "Alice", null, "刚刚", "晚上一起吃饭吗", isNew = true),
                SmsConversationItem("20002", "Bob", null, "昨天", "收到谢谢", isNew = false),
            ),
            onClear = { uid -> clearedUids += uid; SmsClearOutcome.Cleared },
        )
        val authRepo = FakeAuthRepository(signedIn = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var isSidebar by mutableStateOf(false)
        var loginClicks = 0
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(initialSmsUnread = 1), authRepo, idleGateway(scope))
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    renderer.ListContent(
                        ShellSidebarEntry.Sms, isSidebar, false, null, null, {}, {}, {}, { _, _, _ -> }, { loginClicks++ }, PaddingValues(0.dp), listState,
                    )
                }
            }
            waitForIdle()

            onNodeWithText("消息").assertIsDisplayed()
            onNodeWithText("短消息").assertIsDisplayed()
            onNodeWithText("提醒").assertIsDisplayed()
            onNodeWithText("Alice").assertIsDisplayed()
            assertGlassSurfaceCountAtMost(0)

            isSidebar = true
            waitForIdle()
            onNodeWithText("消息").assertIsDisplayed()
            onNodeWithText("短消息").assertIsDisplayed()
            onNodeWithText("提醒").assertIsDisplayed()
            assertGlassSurfaceCountAtMost(0)

            onNodeWithContentDescription("更多").assertDoesNotExist()
            onNodeWithText("Alice").performTouchInput { longClick() }
            waitForIdle()
            onNodeWithText("清空").assertIsDisplayed().performClick()
            waitForIdle()
            onNodeWithText("清空与 Alice 的全部短消息？").assertIsDisplayed()
            onNodeWithText("清空后无法恢复。").assertIsDisplayed()
            onNodeWithText("取消").assertIsDisplayed().performClick()
            waitForIdle()
            assertTrue(clearedUids.isEmpty())
            onNodeWithText("Alice").assertIsDisplayed()

            onNodeWithText("Alice").performTouchInput { longClick() }
            waitForIdle()
            onNodeWithText("清空").performClick()
            waitForIdle()
            onNodeWithText("清空").performClick()
            waitForIdle()
            assertEquals(listOf("20001"), clearedUids)
            onNodeWithText("Alice").assertDoesNotExist()

            authRepo.signOut()
            waitForIdle()
            val promptNodes = onAllNodesWithText("需要登录才能查看")
            val visiblePromptIdx = promptNodes.fetchSemanticsNodes().indices.single { promptNodes[it].isDisplayed() }
            promptNodes[visiblePromptIdx].assertIsDisplayed()
            val loginNodes = onAllNodesWithText("登录")
            val visibleLoginIdx = loginNodes.fetchSemanticsNodes().indices.single { loginNodes[it].isDisplayed() }
            loginNodes[visibleLoginIdx].performClick()
            assertEquals(1, loginClicks)
            assertGlassSurfaceCountAtMost(0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun smsList_compactWidthUnder300dp_hidesTrailingMoreButtonAndAllowsLongPressClear() = withAnimatorDurationScale(0f) {
        val clearedUids = mutableListOf<String>()
        val smsRepo = FakeSmsRepository(
            initialConversations = listOf(SmsConversationItem("20001", "coffee_note", null, "18分钟前", "浅烘豆参数", isNew = true)),
            onClear = { uid -> clearedUids += uid; SmsClearOutcome.Cleared },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope))
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    Box(Modifier.width(274.dp)) {
                        renderer.ListContent(
                            ShellSidebarEntry.Sms, isSidebar = true, showBack = false, onBack = null, selectedConversationUid = null,
                            onSelectMessageEntry = {}, onOpenConversation = {}, onOpenThread = {}, onOpenUserProfile = { _, _, _ -> }, onOpenLogin = {},
                            contentPadding = PaddingValues(0.dp), listState = listState,
                        )
                    }
                }
            }
            waitForIdle()

            onNodeWithText("coffee_note").assertIsDisplayed()
            onNodeWithContentDescription("更多").assertDoesNotExist()

            // 长按行仍可触发清空二次确认
            onNodeWithText("coffee_note").performTouchInput { longClick() }
            waitForIdle()
            onNodeWithText("清空").assertIsDisplayed().performClick()
            waitForIdle()
            onNodeWithText("清空与 coffee_note 的全部短消息？").assertIsDisplayed()
            onNodeWithText("清空").performClick()
            waitForIdle()
            assertEquals(listOf("20001"), clearedUids)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun s3_messagesList_hiContentStateDelaysSkeletonBy150msOnFastPassiveLoad() = withAnimatorDurationScale(0f) {
        val gate = CompletableDeferred<MessageResult<SmsListPage>>()
        val smsRepo = FakeSmsRepository(onLoadConversations = { gate.await() })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(smsRepo, FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope))
            mainClock.autoAdvance = false
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    renderer.ListContent(
                        ShellSidebarEntry.Sms, false, false, null, null, {}, {}, {}, { _, _, _ -> }, {}, PaddingValues(0.dp), listState,
                    )
                }
            }
            mainClock.advanceTimeBy(80L)
            onNodeWithText("暂无短消息").assertDoesNotExist()

            // 150ms 内返回内容 -> 直接切入内容，无骨架闪屏
            gate.complete(MessageResult.Success(SmsListPage(listOf(SmsConversationItem("20001", "Alice", null, "刚刚", "秒开内容", true)), fakePageMeta(), true)))
            mainClock.autoAdvance = true
            waitForIdle()
            onNodeWithText("Alice").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unreadPill_stopsPulsingAndOnlyRestartsForANewBatch() = withAnimatorDurationScale(1f) {
        var visible by mutableStateOf(true)
        var id by mutableLongStateOf(1L)
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                HiUnreadPulsePill(1, 0, visible, {}, {}, batchId = id)
            }
        }
        waitForIdle()
        fun durationUntilIdle(action: () -> Unit): Long {
            val start = mainClock.currentTime
            runOnIdle(action)
            waitForIdle()
            return mainClock.currentTime - start
        }
        durationUntilIdle { visible = false }
        onNodeWithText("1 条新短消息").assertDoesNotExist()
        val resume = durationUntilIdle { visible = true }
        onNodeWithText("1 条新短消息").assertIsDisplayed()
        val newBatch = durationUntilIdle { id++ }
        val period = net.jejer.hipda.ui.designsystem.motion.HiMotion.skeletonPeriodMillis.toLong()
        assertTrue("同批次只需入场，实际耗时 $resume ms", resume < period)
        assertTrue("新批次应呼吸两次后停止，实际耗时 $newBatch ms", newBatch in 2 * period until 3 * period)
    }

    @Test
    fun quickSheet_slowSmsDoesNotBlockNotifyAndOnlyFailedSectionRetries() = withAnimatorDurationScale(0f) {
        val gate = CompletableDeferred<MessageResult<SmsListPage>>()
        val smsLoads = AtomicInteger()
        val sms = FakeSmsRepository(onLoadConversations = {
            if (smsLoads.incrementAndGet() == 1) gate.await()
            else MessageResult.Success(SmsListPage(listOf(SmsConversationItem("23", "Carol", null, "10:00", "重试成功", false)), fakePageMeta(), true))
        })
        val entry = NotifyEntry("k1", NotifyItem(NotifyKind.SYSTEM, "先到的提醒", "详情", null, null, null, null, null, "刚刚", true), false)
        val notifyLoads = AtomicInteger()
        val entries = MutableStateFlow<List<NotifyEntry>>(emptyList())
        val base = FakeNotifyRepository(initialSmsUnread = 1)
        val batch = MutableStateFlow<UnreadPillBatch?>(UnreadPillBatch(7, "10000", 1, 1))
        val notify = object : NotifyRepository by base {
            override val unreadPillBatch = batch
            override val notifyUnreadCount = MutableStateFlow(1)
            override val notifications = entries
            override suspend fun getUnreadNotifications(priority: AccessPriority): MessageResult<NotifyFeed> {
                notifyLoads.incrementAndGet()
                entries.value = listOf(entry)
                return MessageResult.Success(NotifyFeed(entries.value, fakePageMeta(), true))
            }
            override fun onUnreadBatchOpened(batchId: Long, sms: Boolean, notify: Boolean) {
                assertEquals(7L, batchId)
                batch.value = batch.value?.let { current ->
                    current.copy(
                        smsUnreadCount = if (sms) 0 else current.smsUnreadCount,
                        notifyUnreadCount = if (notify) 0 else current.notifyUnreadCount,
                    ).takeIf { it.smsUnreadCount > 0 || it.notifyUnreadCount > 0 }
                }
            }
        }
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, notify, {}, {}, {}, { _, _, _ -> }, {})
            }
        }
        waitForIdle()
        onNodeWithText("先到的提醒").assertIsDisplayed()
        assertEquals(1, batch.value?.smsUnreadCount)
        assertEquals(0, batch.value?.notifyUnreadCount)
        gate.complete(MessageResult.Error("offline"))
        waitForIdle()
        onNodeWithText("短消息加载失败").assertIsDisplayed()
        onNodeWithText("先到的提醒").assertIsDisplayed()
        onNodeWithText("重试").performClick()
        waitForIdle()
        onNodeWithText("重试成功").assertIsDisplayed()
        onNodeWithText("先到的提醒").assertIsDisplayed()
        assertEquals(2, smsLoads.get())
        assertEquals(1, notifyLoads.get())
        assertEquals(null, batch.value)
        assertEquals(1, notify.smsUnreadCount.value)
        assertEquals(1, notify.notifyUnreadCount.value)
        assertTrue(base.markedSingleKeys.isEmpty())
        assertEquals(0, base.markAllCalls)
    }

    @Test
    fun quickSheet_pillClickKeepsSheetOpenWhileHeaderDropsToZero() = withAnimatorDurationScale(0f) {
        val app = MultiPaneTestHarness()
        app.smsUnread.value = 0
        app.notifyUnread.value = 1
        val base = FakeNotifyRepository()
        val response = CompletableDeferred<Unit>()
        val notify = object : NotifyRepository by base {
            override val notifyUnreadCount = app.notifyUnread
            override val notifications = MutableStateFlow<List<NotifyEntry>>(emptyList())
            override val unreadPillBatch = MutableStateFlow<UnreadPillBatch?>(UnreadPillBatch(1, "42", 0, 1))
            override suspend fun getUnreadNotifications(priority: AccessPriority): MessageResult<NotifyFeed> {
                notifyUnreadCount.value = 0
                unreadPillBatch.value = null
                response.await()
                val item = NotifyItem(NotifyKind.SYSTEM, "刚收到的提醒", "", null, null, null, null, null, "刚刚", false)
                notifications.value = listOf(NotifyEntry("n", item, isRead = false))
                notifyUnreadCount.value = 1
                return MessageResult.Success(NotifyFeed(notifications.value, fakePageMeta(), true))
            }
        }
        val renderer = MessagesPaneRendererImpl(FakeSmsRepository(), notify, app.authRepo, app.gateway)
        setContent { app.RenderRoot(messagesPaneRenderer = renderer) }
        onNodeWithText("1 条新提醒").performClick()
        waitForIdle()
        assertEquals(0, app.notifyUnread.value)
        onNodeWithText("未读消息与提醒").assertIsDisplayed()
        response.complete(Unit)
        waitForIdle()
        onNodeWithText("刚收到的提醒").assertIsDisplayed()
        onNodeWithText("未读消息与提醒").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 400f, durationMillis = 160)
        }
        waitForIdle()
        onNodeWithText("未读消息与提醒").assertDoesNotExist()
        onNodeWithText("1 条新提醒").assertDoesNotExist()
        onNodeWithContentDescription("展开侧栏，1 条未读").assertIsDisplayed()
        app.settingsRepo.updateSettings { it.copy(forumSwitchStyle = ForumSwitchStyle.TABS) }
        waitForIdle()
        onNodeWithContentDescription("消息，1 条未读").assertIsDisplayed()
        assertFalse(notify.notifications.value.single().isRead)
        assertTrue(base.markedSingleKeys.isEmpty())
        assertEquals(0, base.markAllCalls)
    }

    @Test
    fun quickSheet_onlyConfirmedLastThreadClosesPreviewBeforeReturn() = withAnimatorDurationScale(0f) {
        val entries = listOf("甲", "乙").mapIndexed { index, name ->
            NotifyEntry(name, NotifyItem(NotifyKind.THREAD, "回复$name", "", null, null, null,
                "1001", (10 + index).toString(), "刚刚", true), false)
        }
        val repo = FakeNotifyRepository(initialEntries = entries)
        val sms = FakeSmsRepository()
        var detail by mutableStateOf<ThreadNavArgs?>(null)
        var opened by mutableStateOf(true)
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                if (opened) UnreadQuickSheetOverlay("10000", sms, repo, { opened = false }, {}, { detail = it },
                    { _, _, _ -> }, {}, visible = detail == null)
            }
        }
        onNodeWithText("回复甲").performClick()
        waitForIdle()
        onNodeWithText("未读消息与提醒").assertDoesNotExist()
        assertEquals(2, repo.notifyUnreadCount.value)
        // 目标未显示就返回，保留原来的两条。
        runOnIdle { detail = null }
        onNodeWithText("回复甲").assertIsDisplayed().performClick()
        waitForIdle()
        checkNotNull(detail?.onNoticeDisplayed).invoke()
        waitForIdle()
        assertTrue(opened)
        runOnIdle { detail = null }
        onNodeWithText("回复甲").assertDoesNotExist()
        onNodeWithText("回复乙").assertIsDisplayed().performClick()
        waitForIdle()
        assertTrue(opened)
        checkNotNull(detail?.onNoticeDisplayed).invoke()
        waitForIdle()
        assertFalse(opened)
        runOnIdle { detail = null }
        onNodeWithText("未读消息与提醒").assertDoesNotExist()
        assertEquals(listOf("甲", "乙"), repo.markedSingleKeys)
    }

    @Test
    fun quickSheet_staleThreadAndBatchCannotReadUpdatedReply() = withAnimatorDurationScale(0f) {
        val first = NotifyEntry("thread", NotifyItem(NotifyKind.THREAD, "关注的帖子", "第一条回复",
            null, null, null, "1001", "11", "刚刚", true), false)
        val next = first.copy(item = first.item.copy(info = "第二条回复"))
        val repo = FakeNotifyRepository(listOf(first))
        val sms = FakeSmsRepository()
        var detail by mutableStateOf<ThreadNavArgs?>(null)
        setContent {
            HiTheme {
                UnreadQuickSheetOverlay("10000", sms, repo, { error("还有新回复") }, {}, { detail = it },
                    { _, _, _ -> }, {}, visible = detail == null)
            }
        }
        onNodeWithText("关注的帖子").performClick()
        runOnIdle { repo.replaceEntries(listOf(next)) }
        checkNotNull(detail?.onNoticeDisplayed).invoke()
        assertTrue(repo.markedSingleKeys.isEmpty())
        assertEquals(null, repo.visibleBatch(listOf(first)))
        assertNotNull(repo.visibleBatch(listOf(next)))
        runOnIdle { detail = null }
        onNodeWithText("第二条回复").assertIsDisplayed()
        assertEquals(1, repo.notifyUnreadCount.value)
    }

    @Test
    fun quickSheet_markAllClosesOnceAfterReadingAnInlineNotice() = withAnimatorDurationScale(0f) {
        val item = NotifyItem(NotifyKind.SYSTEM, "公告甲", "内容", null, null, null, null, null, "刚刚", true)
        val repo = FakeNotifyRepository(listOf(NotifyEntry("a", item, false), NotifyEntry("b", item.copy(title = "公告乙"), false)))
        val sms = FakeSmsRepository()
        var dismissed = 0
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, repo, { dismissed++ }, {}, {}, { _, _, _ -> }, {})
            }
        }
        onNodeWithText("公告甲").performClick()
        waitForIdle()
        assertEquals(listOf("a"), repo.markedSingleKeys)
        assertEquals(0, dismissed)
        onNodeWithText("提醒已读").performClick()
        waitForIdle()
        assertEquals(0, repo.notifyUnreadCount.value)
        assertEquals(1, dismissed)
        onNodeWithText("未读消息与提醒").assertDoesNotExist()
    }

    @Test
    fun quickSheet_markAllPreservesUnreadSmsUntilConversationIsRead() = withAnimatorDurationScale(0f) {
        val repo = FakeNotifyRepository(
            initialEntries = listOf(NotifyEntry("a", NotifyItem(NotifyKind.SYSTEM, "公告", "内容",
                null, null, null, null, null, "刚刚", true), false)),
            initialSmsUnread = 1,
        )
        val sms = FakeSmsRepository(initialConversations = listOf(
            SmsConversationItem("21", "Anna", null, "10:00", "一条私信", true),
        ))
        var conversation by mutableStateOf<SmsConversationArgs?>(null)
        var closed = false
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, repo, { closed = true }, { conversation = it }, {},
                    { _, _, _ -> }, {}, visible = conversation == null)
            }
        }
        waitForIdle()
        onNodeWithText("提醒已读").performClick()
        waitForIdle()
        assertEquals(1, repo.markAllCalls)
        assertEquals(1, repo.smsUnreadCount.value)
        assertFalse(closed)
        onNodeWithText("一条私信").assertIsDisplayed().performClick()
        waitForIdle()
        assertFalse(closed)
        repo.markSmsConversationRead(checkNotNull(conversation).uid)
        waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun quickSheet_notificationRetryKeepsSmsAndDoesNotMarkAnythingRead() = withAnimatorDurationScale(0f) {
        val smsLoads = AtomicInteger()
        val sms = FakeSmsRepository(onLoadConversations = {
            smsLoads.incrementAndGet()
            MessageResult.Success(SmsListPage(listOf(SmsConversationItem("21", "Anna", null, "10:00", "短消息正文", true)), fakePageMeta(), true))
        })
        val base = FakeNotifyRepository(initialSmsUnread = 1)
        val notifyLoads = AtomicInteger()
        val entries = MutableStateFlow<List<NotifyEntry>>(emptyList())
        val notify = object : NotifyRepository by base {
            override val notifyUnreadCount = MutableStateFlow(1)
            override val notifications = entries
            override suspend fun getUnreadNotifications(priority: AccessPriority): MessageResult<NotifyFeed> {
                if (notifyLoads.incrementAndGet() == 1) return MessageResult.ChallengeAbandoned
                assertEquals(AccessPriority.UserExplicit, priority)
                entries.value = listOf(NotifyEntry("n", NotifyItem(NotifyKind.SYSTEM, "重试后的提醒", "", null, null, null, null, null, "刚刚", true), false))
                return MessageResult.Success(NotifyFeed(entries.value, fakePageMeta(), true))
            }
        }
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, notify, {}, {}, {}, { _, _, _ -> }, {})
            }
        }
        waitForIdle()
        onNodeWithText("短消息正文").assertIsDisplayed()
        onNodeWithText("提醒加载失败").assertIsDisplayed()
        onNodeWithText("重试").performClick()
        waitForIdle()
        onNodeWithText("重试后的提醒").assertIsDisplayed()
        assertEquals(1, smsLoads.get())
        assertEquals(2, notifyLoads.get())
        assertTrue(base.markedSingleKeys.isEmpty())
        assertEquals(0, base.markAllCalls)
    }

    @Test
    fun quickSheet_completeCacheRemainsActionableAfterRefreshFailure() = withAnimatorDurationScale(0f) {
        val base = FakeNotifyRepository(listOf(
            NotifyEntry("cached", NotifyItem(NotifyKind.SYSTEM, "离线公告", "", null, null, null, null, null, "刚刚", true), false),
        ))
        val repo = object : NotifyRepository by base {
            override suspend fun getUnreadNotifications(priority: AccessPriority) = MessageResult.Error("离线")
        }
        var closed = false
        val sms = FakeSmsRepository()
        setContent {
            HiTheme {
                UnreadQuickSheetOverlay("10000", sms, repo, { closed = true }, {}, {}, { _, _, _ -> }, {})
            }
        }
        onNodeWithText("离线公告").assertIsDisplayed()
        onNodeWithText("提醒已读").assertIsEnabled().performClick()
        waitForIdle()
        assertTrue(closed)
        assertEquals(1, base.markAllCalls)
        assertEquals(0, repo.notifyUnreadCount.value)
    }

    @Test
    fun quickSheet_failedRefreshStillAllowsReadingCachedRowsOnly() = withAnimatorDurationScale(0f) {
        val entry = NotifyEntry("a", NotifyItem(NotifyKind.SYSTEM, "缓存公告", "", null, null, null, null, null, "刚刚", true), false)
        val base = FakeNotifyRepository(listOf(entry))
        val repo = object : NotifyRepository by base {
            override val notifyUnreadCount = MutableStateFlow(2)
            override suspend fun getUnreadNotifications(priority: AccessPriority) = MessageResult.Error("离线")
            override fun unreadBatchForMarking() = NotificationReadBatch(null, setOf("a", "unloaded"), 2)
            override suspend fun markNotificationsRead(batch: NotificationReadBatch): Boolean {
                assertTrue(batch.partial)
                assertEquals(setOf("a"), batch.keys)
                base.markNotificationRead("a")
                notifyUnreadCount.value = 1
                return true
            }
        }
        val sms = FakeSmsRepository()
        setContent {
            HiTheme {
                UnreadQuickSheetOverlay("10000", sms, repo, { error("仍有一条未读") }, {}, {}, { _, _, _ -> }, {})
            }
        }
        onNodeWithText("缓存公告").assertIsDisplayed()
        assertEquals(null, repo.visibleBatch(repo.notifications.value))
        onNodeWithText("标记 1 条已读").assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(listOf("a"), base.markedSingleKeys)
        assertEquals(0, base.markAllCalls)
        assertEquals(1, repo.notifyUnreadCount.value)
        onNodeWithText("缓存公告").assertDoesNotExist()
        onNodeWithText("提醒已读").assertDoesNotExist()
        onNodeWithText("重试").assertIsEnabled()
    }

    @Test
    fun quickSheet_partialNoticeRequiresRetryAndDoesNotAcknowledgeOrMarkUnseenRows() = withAnimatorDurationScale(0f) {
        val a = NotifyEntry("a", NotifyItem(NotifyKind.SYSTEM, "提醒甲", "内容甲", null, null, null, null, null, "刚刚", true), false)
        val b = a.copy(key = "b", item = a.item.copy(title = "提醒乙"))
        val batch = MutableStateFlow<UnreadPillBatch?>(UnreadPillBatch(9, "10000", 0, 2))
        val response = CompletableDeferred<Unit>()
        val loads = AtomicInteger()
        val base = FakeNotifyRepository()
        val repo = object : NotifyRepository by base {
            override val unreadPillBatch = batch
            override val notifyUnreadCount = MutableStateFlow(2)
            override val notifications = MutableStateFlow<List<NotifyEntry>>(emptyList())
            override suspend fun getUnreadNotifications(priority: AccessPriority): MessageResult<NotifyFeed> {
                notifications.value = if (loads.incrementAndGet() == 1) listOf(a) else {
                    assertEquals(AccessPriority.UserExplicit, priority)
                    response.await()
                    listOf(a, b)
                }
                return MessageResult.Success(NotifyFeed(notifications.value, fakePageMeta(), true))
            }
            override fun onUnreadBatchOpened(batchId: Long, sms: Boolean, notify: Boolean) {
                if (notify) batch.value = null
            }
        }
        val sms = FakeSmsRepository()
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, repo, {}, {}, {}, { _, _, _ -> }, {})
            }
        }
        waitForIdle()
        onNodeWithText("提醒甲").assertIsDisplayed()
        onNodeWithText("已显示 1 条，另 1 条待加载").assertIsDisplayed()
        onNodeWithText("提醒已读").assertDoesNotExist()
        onNodeWithText("标记 1 条已读").assertIsEnabled()
        assertEquals(9L, batch.value?.id)
        assertPendingRetryIsStable("提醒甲")
        assertEquals(9L, batch.value?.id)
        response.complete(Unit)
        waitForIdle()
        onNodeWithText("重试").assertDoesNotExist()
        onNodeWithText("提醒乙").assertIsDisplayed()
        assertEquals(2, loads.get())
        assertEquals(null, batch.value)
        assertEquals(2, repo.notifyUnreadCount.value)
        assertTrue(base.markedSingleKeys.isEmpty())
    }

    private fun ComposeUiTest.assertPendingRetryIsStable(title: String) {
        val row = onNodeWithText(title)
        val gap = onNodeWithText("已显示 1 条，另 1 条待加载")
        val retry = onNodeWithText("重试")
        val before = listOf(row, gap, retry).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        retry.performClick()
        waitForIdle()
        retry.assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertEquals(before, listOf(row, gap, retry).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot })
    }

    @Test
    fun notifyList_partialRetryKeepsRowsStableUntilUnreadDetailsArrive() = withAnimatorDurationScale(0f) {
        val a = NotifyEntry("a", NotifyItem(NotifyKind.THREAD, "已有回复", "", null, null, null, "1001", "11", "刚刚", true), false)
        val b = a.copy(key = "b", item = a.item.copy(title = "补齐的回复", pid = "12"))
        val response = CompletableDeferred<Unit>()
        val requests = AtomicInteger()
        val repo = object : NotifyRepository by FakeNotifyRepository() {
            override val notifyUnreadCount = MutableStateFlow(2)
            override val notifications = MutableStateFlow(listOf(a))
            override suspend fun getNotifications(priority: AccessPriority): MessageResult<NotifyFeed> {
                if (requests.incrementAndGet() > 1) {
                    assertEquals(AccessPriority.UserExplicit, priority)
                    response.await()
                    notifications.value = listOf(a, b)
                }
                return MessageResult.Success(NotifyFeed(notifications.value, fakePageMeta(), true))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer = MessagesPaneRendererImpl(FakeSmsRepository(), repo, FakeAuthRepository(), idleGateway(scope))
            setContent {
                HiTheme {
                    renderer.ListContent(
                        ShellSidebarEntry.Notify, false, false, null, null, {}, {}, { error("重试误打开了提醒") },
                        { _, _, _ -> }, {}, PaddingValues(0.dp), rememberLazyListState(),
                    )
                }
            }
            onNodeWithText("标记 1 条已读").assertIsEnabled()
            assertPendingRetryIsStable("已有回复")
            onNodeWithText("标记 1 条已读").assertIsNotEnabled()
            onNodeWithText("全部已读").assertDoesNotExist()
            response.complete(Unit)
            waitForIdle()
            onNodeWithText("重试").assertDoesNotExist()
            onNodeWithText("补齐的回复").assertIsDisplayed()
            onNodeWithText("全部已读").assertIsEnabled()
            assertEquals(2, requests.get())
            assertEquals(2, repo.notifyUnreadCount.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun quickSheet_plainSystemNoticeExpandsBeforeReadAndStaysVisible() = withAnimatorDurationScale(0f) {
        val body = "第一行\n第二行\n第三行\n第四行\n最后一行"
        val entry = NotifyEntry("s", NotifyItem(NotifyKind.SYSTEM, "公告全文", body, null, null, null, null, null, "刚刚", true), false)
        val repo = FakeNotifyRepository(initialEntries = listOf(entry))
        val sms = FakeSmsRepository()
        var closed = false
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UnreadQuickSheetOverlay("10000", sms, repo, { closed = true }, {}, { error("no target") }, { _, _, _ -> }, {})
            }
        }
        waitForIdle()
        val before = onNodeWithText(body, useUnmergedTree = true).fetchSemanticsNode().size.height
        assertEquals(1, repo.notifyUnreadCount.value)
        onNodeWithText("公告全文").performClick()
        waitForIdle()
        assertTrue(onNodeWithText(body, useUnmergedTree = true).fetchSemanticsNode().size.height > before)
        assertFalse(closed)
        assertEquals(listOf("s"), repo.markedSingleKeys)
        assertEquals(0, repo.notifyUnreadCount.value)
        onNodeWithText("公告全文").performClick()
        waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun notifyList_reopeningGreyRowDoesNotConsumeUnresolvedOrVisibleUnread() = withAnimatorDurationScale(0f) {
        val item = NotifyItem(NotifyKind.THREAD, "已读回复", "", null, null, null, "1001", "11", "刚刚", false)
        val base = FakeNotifyRepository(listOf(
            NotifyEntry("opened", item, isRead = true),
            NotifyEntry("new", item.copy(title = "另一个回复", pid = "12", isNew = true), isRead = false),
        ))
        val repo = object : NotifyRepository by base {
            override val notifyUnreadCount = MutableStateFlow(2)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val opened = mutableListOf<ThreadNavArgs>()
        try {
            val renderer = MessagesPaneRendererImpl(FakeSmsRepository(), repo, FakeAuthRepository(), idleGateway(scope))
            setContent {
                HiTheme {
                    renderer.ListContent(
                        ShellSidebarEntry.Notify, false, false, null, null, {}, {}, { opened += it },
                        { _, _, _ -> }, {}, PaddingValues(0.dp), rememberLazyListState(),
                    )
                }
            }
            onNodeWithText("已显示 1 条，另 1 条待加载").assertIsDisplayed()
            onNodeWithText("已读回复").performClick()
            waitForIdle()
            assertEquals("11", opened.single().targetPid)
            assertTrue(opened.single().onNoticeDisplayed == null)
            onNodeWithText("重试").assertIsDisplayed()
            assertTrue(base.markedSingleKeys.isEmpty())
            assertEquals(2, repo.notifyUnreadCount.value)
            // 独立的完整轮询下调待核对数，不能改写另一条明细的未读状态。
            runOnIdle { repo.notifyUnreadCount.value = 1 }
            onNodeWithText("已显示 1 条，另 1 条待加载").assertDoesNotExist()
            onNodeWithText("另一个回复").assertIsDisplayed().performClick()
            waitForIdle()
            assertEquals("12", opened.last().targetPid)
            assertTrue(opened.last().onNoticeDisplayed != null)
            assertTrue(base.markedSingleKeys.isEmpty())
            assertFalse(base.notifications.value.last().isRead)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun notifyList_doesNotAutoClearOnEntry_marksSingleReadWithTargetPid_andMarkAllReadShowsSnackbar() = withAnimatorDurationScale(0f) {
        val entries = listOf(
            NotifyEntry("k1", NotifyItem(NotifyKind.THREAD, "第一篇提醒帖子", "Alice 回复了您的帖子", "Alice", "20001", null, "1001", "5001", "10 分钟前", true), isRead = false),
            NotifyEntry("k2", NotifyItem(NotifyKind.QUOTE, "第二篇引用帖子", "", "Bob", "20002", null, "2602293", "556677", "5 分钟前", true, "原帖内容", "同意楼上观点"), isRead = false),
            NotifyEntry("k3", NotifyItem(NotifyKind.SYSTEM, "系统信息", "您的帖子已被加精\n第二行\n第三行\n第四行\n第五行", null, null, null, null, null, "刚刚", true), isRead = false),
        )
        val notifyRepo = FakeNotifyRepository(initialEntries = entries)
        val openedThreads = mutableListOf<ThreadNavArgs>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(FakeSmsRepository(), notifyRepo, FakeAuthRepository(signedIn = true), idleGateway(scope))
            setContent {
                var currentEntry by remember { mutableStateOf<ShellSidebarEntry>(ShellSidebarEntry.Sms) }
                val snackbarHostState = remember { SnackbarHostState() }
                val controller = remember(snackbarHostState) { SingleHostPaneSnackbarController(snackbarHostState) }
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    CompositionLocalProvider(LocalPaneSnackbarController provides controller) {
                        Box(Modifier.fillMaxSize()) {
                            renderer.ListContent(
                                currentEntry, false, false, null, null, { currentEntry = it }, {}, { openedThreads += it }, { _, _, _ -> }, {}, PaddingValues(0.dp), listState,
                            )
                            HiSnackbarHost(hostState = snackbarHostState, bottomClearance = 0.dp, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
            waitForIdle()

            onNodeWithText("提醒").performClick()
            waitForIdle()
            onNodeWithText("全部已读").assertIsDisplayed().assertIsEnabled()
            onNodeWithText("第二篇引用帖子").assertIsDisplayed()
            assertEquals("进入提醒页绝不能自动清零未读", 3, notifyRepo.notifyUnreadCount.value)
            assertTrue(notifyRepo.markedSingleKeys.isEmpty())
            assertEquals(0, notifyRepo.markAllCalls)

            onNodeWithText("第二篇引用帖子").performClick()
            waitForIdle()
            assertTrue(notifyRepo.markedSingleKeys.isEmpty())
            assertEquals(3, notifyRepo.notifyUnreadCount.value)
            kotlinx.coroutines.runBlocking { checkNotNull(openedThreads.single().onNoticeDisplayed).invoke() }
            waitForIdle()
            assertEquals(listOf("k2"), notifyRepo.markedSingleKeys)
            assertEquals(2, notifyRepo.notifyUnreadCount.value)
            assertFalse(notifyRepo.notifications.value.first { it.key == "k1" }.isRead)
            assertTrue(notifyRepo.notifications.value.first { it.key == "k2" }.isRead)
            assertFalse(notifyRepo.notifications.value.first { it.key == "k3" }.isRead)
            assertEquals(1, openedThreads.size)
            assertEquals("2602293", openedThreads.single().tid)
            assertEquals("556677", openedThreads.single().targetPid)

            val info = entries.last().item.info
            val before = onNodeWithText(info, useUnmergedTree = true).fetchSemanticsNode().size.height
            onNodeWithText("系统信息").performClick()
            waitForIdle()
            assertTrue(onNodeWithText(info, useUnmergedTree = true).fetchSemanticsNode().size.height > before)
            assertEquals(listOf("k2", "k3"), notifyRepo.markedSingleKeys)
            assertEquals(1, notifyRepo.notifyUnreadCount.value)
            assertEquals(1, openedThreads.size)

            onNodeWithText("全部已读").performClick()
            waitForIdle()
            assertEquals(1, notifyRepo.markAllCalls)
            onNodeWithText("全部已读").assertDoesNotExist()
            assertEquals(0, notifyRepo.notifyUnreadCount.value)
            assertTrue(notifyRepo.notifications.value.all { it.isRead })
            onNodeWithText("提醒已全部标为已读").assertIsDisplayed()
            assertGlassSurfaceCountAtMost(0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun messagesList_highlighterTabs_roleTabSemanticsEqualWidthSelectionAndSidebarHidesRow() = withAnimatorDurationScale(0f) {
        val selectedCallbacks = mutableListOf<ShellSidebarEntry>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var activeEntry by mutableStateOf<ShellSidebarEntry>(ShellSidebarEntry.Sms)
        var isSidebar by mutableStateOf(false)
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(
                FakeSmsRepository(), FakeNotifyRepository(), FakeAuthRepository(signedIn = true), idleGateway(scope),
            )
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    renderer.ListContent(
                        entry = activeEntry,
                        isSidebar = isSidebar,
                        showBack = false,
                        onBack = null,
                        selectedConversationUid = null,
                        onSelectMessageEntry = { next ->
                            selectedCallbacks += next
                            activeEntry = next
                        },
                        onOpenConversation = {},
                        onOpenThread = {},
                        onOpenUserProfile = { _, _, _ -> },
                        onOpenLogin = {},
                        contentPadding = PaddingValues(0.dp),
                        listState = listState,
                    )
                }
            }
            waitForIdle()

            val roleTabMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            val tabNodes = onAllNodes(roleTabMatcher).fetchSemanticsNodes()
            assertEquals("单栏消息页顶部必须渲染 2 个 Role.Tab 标签", 2, tabNodes.size)

            val min48Px = with(density) { 48.dp.toPx() }
            val expectedTotalWidthPx = with(density) { 411.dp.toPx() }
            tabNodes.forEach { node ->
                assertTrue("消息标签触控高必须 >= 48dp，实际 ${node.size.height}px", node.size.height >= min48Px - 1f)
            }
            assertEquals("短消息与提醒标签必须等分宽度", tabNodes[0].size.width.toFloat(), tabNodes[1].size.width.toFloat(), 2f)
            assertEquals("两个等分标签总宽应铺满 411dp", expectedTotalWidthPx, (tabNodes[0].size.width + tabNodes[1].size.width).toFloat(), 2f)

            val smsTab = onNode(roleTabMatcher and hasText("短消息"))
            val notifyTab = onNode(roleTabMatcher and hasText("提醒"))
            smsTab.assertIsDisplayed().assertIsSelected()
            notifyTab.assertIsDisplayed().assertIsNotSelected()

            // 点击「提醒」标签触发 onSelectMessageEntry(Notify) 并更新选中态语义
            notifyTab.performClick()
            waitForIdle()
            assertEquals(listOf<ShellSidebarEntry>(ShellSidebarEntry.Notify), selectedCallbacks)
            notifyTab.assertIsSelected()
            smsTab.assertIsNotSelected()

            // 合并后侧栏态（isSidebar = true）同样保留「提醒 | 短消息」双标签
            isSidebar = true
            waitForIdle()
            onAllNodes(roleTabMatcher).assertCountEquals(2)
            assertGlassSurfaceCountAtMost(0)

            // 回归：Notify 与 Sms 共享同一 SaveableStateProvider key，防止 HorizontalPager 滑动互踢闪动
            assertEquals(
                net.jejer.hipda.feature.app.sidebarSaveableKey(ShellSidebarEntry.Notify),
                net.jejer.hipda.feature.app.sidebarSaveableKey(ShellSidebarEntry.Sms),
            )
            // 往返切换后回调次数稳定，不得出现 ping-pong 重复回调
            smsTab.performClick()
            waitForIdle()
            notifyTab.performClick()
            waitForIdle()
            assertEquals(
                listOf<ShellSidebarEntry>(ShellSidebarEntry.Notify, ShellSidebarEntry.Sms, ShellSidebarEntry.Notify),
                selectedCallbacks,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun messagesList_highlighterTabs_unreadDotsToggleBySmsAndNotifyUnreadCounts() = withAnimatorDurationScale(0f) {
        val initialEntries = listOf(
            NotifyEntry("n1", NotifyItem(NotifyKind.THREAD, "未读提醒 1", "Alice 回复了您的帖子", "Alice", "20001", null, "1001", "5001", "刚刚", true), isRead = false),
            NotifyEntry("n2", NotifyItem(NotifyKind.REPLY, "未读提醒 2", "Bob 回复了您的帖子", "Bob", "20002", null, "1002", "5002", "1分钟前", true), isRead = false),
        )
        val notifyRepo = FakeNotifyRepository(initialEntries = initialEntries, initialSmsUnread = 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var errorColorArgb = 0
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(
                FakeSmsRepository(), notifyRepo, FakeAuthRepository(signedIn = true), idleGateway(scope),
            )
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    errorColorArgb = MaterialTheme.colorScheme.error.toArgb()
                    renderer.ListContent(
                        entry = ShellSidebarEntry.Sms,
                        isSidebar = false,
                        showBack = false,
                        onBack = null,
                        selectedConversationUid = null,
                        onSelectMessageEntry = {},
                        onOpenConversation = {},
                        onOpenThread = {},
                        onOpenUserProfile = { _, _, _ -> },
                        onOpenLogin = {},
                        contentPadding = PaddingValues(0.dp),
                        listState = listState,
                    )
                }
            }
            waitForIdle()

            val roleTabMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            fun countTabErrorPixels(label: String): Int {
                val bmp = onNode(roleTabMatcher and hasText(label)).captureToImage().asAndroidBitmap()
                val errR = android.graphics.Color.red(errorColorArgb)
                val errG = android.graphics.Color.green(errorColorArgb)
                val errB = android.graphics.Color.blue(errorColorArgb)
                var count = 0
                for (y in 0 until bmp.height) {
                    for (x in 0 until bmp.width) {
                        val p = bmp.getPixel(x, y)
                        if (abs(android.graphics.Color.red(p) - errR) <= 12 &&
                            abs(android.graphics.Color.green(p) - errG) <= 12 &&
                            abs(android.graphics.Color.blue(p) - errB) <= 12
                        ) {
                            count++
                        }
                    }
                }
                return count
            }

            // 1. 初始 smsUnreadCount=0、notifyUnreadCount=2：仅「提醒」显示未读红点与未读无障碍描述
            assertEquals("smsUnreadCount=0 时短消息标签不得绘制未读红点", 0, countTabErrorPixels("短消息"))
            assertTrue("notifyUnreadCount=2 时提醒标签必须绘制 7dp error 未读红点", countTabErrorPixels("提醒") >= 50)
            onNode(roleTabMatcher and hasText("提醒")).assertContentDescriptionEquals("提醒，2 条未读")

            // 2. smsUnreadCount 升至 3：两个标签均显示未读红点
            runOnIdle { notifyRepo.updateSmsUnreadState(setOf("20001"), 3) }
            waitForIdle()
            assertTrue("smsUnreadCount=3 时短消息标签必须绘制 7dp error 未读红点", countTabErrorPixels("短消息") >= 50)
            assertTrue("notifyUnreadCount=2 时提醒标签应继续绘制未读红点", countTabErrorPixels("提醒") >= 50)
            onNode(roleTabMatcher and hasText("短消息")).assertContentDescriptionEquals("短消息，3 条未读")

            // 3. 提醒全部已读（notifyUnreadCount -> 0）：仅「提醒」未读红点消失，「短消息」保留
            runOnIdle { kotlinx.coroutines.runBlocking { notifyRepo.markAllNotificationsRead() } }
            waitForIdle()
            assertTrue("短消息未读红点不应受提醒清空影响", countTabErrorPixels("短消息") >= 50)
            assertEquals("notifyUnreadCount=0 时提醒未读红点必须消失", 0, countTabErrorPixels("提醒"))

            // 4. 短消息未读归零（smsUnreadCount -> 0）：两个标签均无未读红点
            runOnIdle { notifyRepo.updateSmsUnreadState(emptySet(), 0) }
            waitForIdle()
            assertEquals("smsUnreadCount=0 时短消息未读红点必须消失", 0, countTabErrorPixels("短消息"))
            assertEquals("notifyUnreadCount=0 时提醒未读红点应保持隐藏", 0, countTabErrorPixels("提醒"))
            assertGlassSurfaceCountAtMost(0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun messagesList_highlighterTabs_textCenterStaysCenteredWithUnreadDotAndAcrossExitFrames() = withAnimatorDurationScale(1f) {
        val initialEntries = listOf(
            NotifyEntry("n1", NotifyItem(NotifyKind.THREAD, "未读提醒 1", "Alice 回复了您的帖子", "Alice", "20001", null, "1001", "5001", "刚刚", true), isRead = false),
            NotifyEntry("n2", NotifyItem(NotifyKind.REPLY, "未读提醒 2", "Bob 回复了您的帖子", "Bob", "20002", null, "1002", "5002", "1分钟前", true), isRead = false),
        )
        val notifyRepo = FakeNotifyRepository(initialEntries = initialEntries, initialSmsUnread = 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var errorColorArgb = 0
        try {
            val renderer: MessagesPaneRenderer = MessagesPaneRendererImpl(
                FakeSmsRepository(), notifyRepo, FakeAuthRepository(signedIn = true), idleGateway(scope),
            )
            setContent {
                val listState = rememberLazyListState()
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                    errorColorArgb = MaterialTheme.colorScheme.error.toArgb()
                    renderer.ListContent(
                        entry = ShellSidebarEntry.Notify,
                        isSidebar = false,
                        showBack = false,
                        onBack = null,
                        selectedConversationUid = null,
                        onSelectMessageEntry = {},
                        onOpenConversation = {},
                        onOpenThread = {},
                        onOpenUserProfile = { _, _, _ -> },
                        onOpenLogin = {},
                        contentPadding = PaddingValues(0.dp),
                        listState = listState,
                    )
                }
            }
            waitForIdle()

            val roleTabMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            val halfDpPx = with(density) { 0.5.dp.toPx() }
            fun tabCenterX(label: String): Float =
                onNode(roleTabMatcher and hasText(label)).fetchSemanticsNode().boundsInRoot.center.x
            fun textCenterX(label: String): Float =
                onNode(hasText(label) and !roleTabMatcher, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
            fun countTabErrorPixels(label: String): Int {
                val bmp = onNode(roleTabMatcher and hasText(label)).captureToImage().asAndroidBitmap()
                val errR = android.graphics.Color.red(errorColorArgb)
                val errG = android.graphics.Color.green(errorColorArgb)
                val errB = android.graphics.Color.blue(errorColorArgb)
                var count = 0
                for (y in 0 until bmp.height) {
                    for (x in 0 until bmp.width) {
                        val p = bmp.getPixel(x, y)
                        if (abs(android.graphics.Color.red(p) - errR) <= 12 &&
                            abs(android.graphics.Color.green(p) - errG) <= 12 &&
                            abs(android.graphics.Color.blue(p) - errB) <= 12
                        ) {
                            count++
                        }
                    }
                }
                return count
            }

            // 1. 单侧有未读（sms=0, notify=2）：两标签文字中心均须与各自半栏中心对齐（<= 0.5dp）
            val smsTabCenter = tabCenterX("短消息")
            val notifyTabCenter = tabCenterX("提醒")
            val smsTextNoDot = textCenterX("短消息")
            val notifyTextWithDot = textCenterX("提醒")
            assertEquals("无未读点时「短消息」文字中心应与标签几何中心重合", smsTabCenter, smsTextNoDot, halfDpPx)
            assertEquals("有未读点时「提醒」文字中心不得左偏（必须 <= 0.5dp）", notifyTabCenter, notifyTextWithDot, halfDpPx)
            assertEquals("初始短消息应无红点", 0, countTabErrorPixels("短消息"))
            assertTrue("初始提醒必须真实绘制红点", countTabErrorPixels("提醒") >= 50)

            // 2. 短消息未读点进场（0 -> 3）：逐帧验证文字中心不动
            mainClock.autoAdvance = false
            notifyRepo.updateSmsUnreadState(setOf("20001"), 3)
            repeat(20) { frame ->
                mainClock.advanceTimeByFrame()
                val x = textCenterX("短消息")
                assertEquals("短消息未读点进场第 $frame 帧文字中心偏移超 0.5dp", smsTextNoDot, x, halfDpPx)
                assertEquals("短消息未读点进场第 $frame 帧未对齐半栏中心", smsTabCenter, x, halfDpPx)
            }
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue("短消息红点进场后必须可见", countTabErrorPixels("短消息") >= 50)
            assertEquals("短消息有红点后文字中心必须与无红点时一致（<= 0.5dp）", smsTextNoDot, textCenterX("短消息"), halfDpPx)

            // 3. 提醒未读点退场（2 -> 0）：模拟「全部已读」逐帧验证退场全程及末帧文字中心 0 跳变（<= 0.5dp）
            mainClock.autoAdvance = false
            kotlinx.coroutines.runBlocking { notifyRepo.markAllNotificationsRead() }
            repeat(30) { frame ->
                mainClock.advanceTimeByFrame()
                val x = textCenterX("提醒")
                assertEquals("提醒未读点退场第 $frame 帧文字中心相对有红点态偏移超 0.5dp", notifyTextWithDot, x, halfDpPx)
                assertEquals("提醒未读点退场第 $frame 帧文字中心偏离半栏几何中心", notifyTabCenter, x, halfDpPx)
            }
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals("提醒红点退场完成后必须完全消失", 0, countTabErrorPixels("提醒"))
            val notifyTextAfterExit = textCenterX("提醒")
            assertEquals("提醒红点退场前后文字中心 x 必须不变（<= 0.5dp）", notifyTextWithDot, notifyTextAfterExit, halfDpPx)
            assertEquals("提醒红点消失后文字中心必须保持在半栏中心（<= 0.5dp）", notifyTabCenter, notifyTextAfterExit, halfDpPx)
        } finally {
            mainClock.autoAdvance = true
            scope.cancel()
        }
    }

    @Test
    fun hiHighlighterTab_capsFontScaleInternallyWithoutOuterWrapper() = withAnimatorDurationScale(0f) {
        var observedFontScale = 0f
        setContent {
            val baseDensity = LocalDensity.current
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f)) {
                    HiHighlighterTab(
                        text = "提醒",
                        selected = true,
                        onClick = {},
                        trailingContent = {
                            observedFontScale = LocalDensity.current.fontScale
                        },
                    )
                }
            }
        }
        waitForIdle()
        assertEquals("HiHighlighterTab 内部必须自动封顶 fontScale 至 1.25f", HI_CHROME_MAX_FONT_SCALE, observedFontScale, 0.001f)
    }

    @Test
    fun messagesUiModule_declaresSingletonBindsForMessagesPaneRenderer() {
        val moduleClass = MessagesUiModule::class.java
        assertNotNull(moduleClass.getAnnotation(Module::class.java))
        val method = moduleClass.getDeclaredMethod("bindMessagesPaneRenderer", MessagesPaneRendererImpl::class.java)
        assertNotNull(method.getAnnotation(Binds::class.java))
        assertNotNull(method.getAnnotation(Singleton::class.java))
        assertEquals(MessagesPaneRenderer::class.java, method.returnType)
    }

    private fun idleGateway(scope: CoroutineScope): SiteAccessGateway =
        SiteAccessGateway(OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled }, clock = System::currentTimeMillis, gatewayScope = scope)
}

internal class FakeSmsRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val initialConversations: List<SmsConversationItem> = emptyList(),
    private val initialMessages: List<SmsMessageItem> = emptyList(),
    private val onLoadConversations: (suspend () -> MessageResult<SmsListPage>)? = null,
    private val onLoadDetail: (suspend (uid: String) -> MessageResult<SmsDetailPage>)? = null,
    private val onSend: suspend (uid: String?, username: String?, message: String) -> SmsSendOutcome = { _, _, _ -> SmsSendOutcome.Sent },
    private val onClear: suspend (uid: String) -> SmsClearOutcome = { SmsClearOutcome.Cleared },
) : SmsRepository {

    private val _cooldownUntilMs = MutableStateFlow(0L)
    override val cooldownUntilMs: StateFlow<Long> = _cooldownUntilMs.asStateFlow()
    val sendCallCount = AtomicInteger(0)

    fun armCooldown(durationMs: Long) {
        _cooldownUntilMs.value = clock() + durationMs
    }

    fun clearCooldown() {
        _cooldownUntilMs.value = 0L
    }

    override fun getRemainingCooldownSeconds(): Int {
        val rem = _cooldownUntilMs.value - clock()
        return if (rem <= 0L) 0 else ((rem + 999L) / 1_000L).toInt()
    }

    override suspend fun getConversations(unreadOnly: Boolean, priority: AccessPriority): MessageResult<SmsListPage> =
        onLoadConversations?.invoke() ?: MessageResult.Success(SmsListPage(initialConversations, fakePageMeta(), hasContainer = true))

    override suspend fun getConversationDetail(uid: String, priority: AccessPriority): MessageResult<SmsDetailPage> =
        onLoadDetail?.invoke(uid) ?: MessageResult.Success(SmsDetailPage("10000", "HiUser", "fh", initialMessages, fakePageMeta(), hasContainer = true))

    override suspend fun sendSms(uid: String?, username: String?, message: String, priority: AccessPriority): SmsSendOutcome {
        sendCallCount.incrementAndGet()
        val remaining = getRemainingCooldownSeconds()
        if (remaining > 0) return SmsSendOutcome.CooldownActive(remaining)
        val outcome = onSend(uid, username, message)
        if (outcome == SmsSendOutcome.Sent) armCooldown(DefaultSmsRepository.SMS_COOLDOWN_MS)
        return outcome
    }

    override suspend fun clearConversation(uid: String, priority: AccessPriority): SmsClearOutcome = onClear(uid)
}

internal class FakeNotifyRepository(
    initialEntries: List<NotifyEntry> = emptyList(),
    initialSmsUnread: Int = 0,
) : NotifyRepository {
    private val _smsUnread = MutableStateFlow(initialSmsUnread)
    private val _entries = MutableStateFlow(initialEntries)
    private val _notifyUnread = MutableStateFlow(initialEntries.count { !it.isRead })

    val markedSingleKeys = mutableListOf<String>()
    var markAllCalls: Int = 0

    override val smsUnreadCount: StateFlow<Int> = _smsUnread.asStateFlow()
    override val notifyUnreadCount: StateFlow<Int> = _notifyUnread.asStateFlow()
    override val notifications: StateFlow<List<NotifyEntry>> = _entries.asStateFlow()

    override suspend fun getNotifications(priority: AccessPriority): MessageResult<NotifyFeed> =
        MessageResult.Success(NotifyFeed(_entries.value, fakePageMeta(), hasFeedContainer = true))

    fun replaceEntries(next: List<NotifyEntry>) {
        _entries.value = next
        _notifyUnread.value = next.count { !it.isRead }
    }

    override suspend fun markNotificationRead(key: String) {
        markedSingleKeys += key
        replaceEntries(_entries.value.map { if (it.key == key) it.copy(isRead = true) else it })
    }

    override suspend fun markAllNotificationsRead() {
        markAllCalls++
        replaceEntries(_entries.value.map { it.copy(isRead = true) })
    }

    override suspend fun pollUnreadCounts(priority: AccessPriority): NotificationPollResult = NotificationPollResult.Failed("unused")
    override fun updateFromPageMeta(promptCounts: PromptCounts) = Unit
    override fun updateSmsUnreadState(unreadConversationUids: Set<String>, unreadCount: Int) { _smsUnread.value = unreadCount }
    override fun markSmsConversationRead(uid: String, hadUnreadMessages: Boolean) { if (_smsUnread.value > 0) _smsUnread.value -= 1 }
}

internal class FakeAuthRepository(signedIn: Boolean = true, initialAccount: SavedAccount = SavedAccount("10000", "HiUser", "0".repeat(32), lastLoginAt = 100L)) : AuthRepository {
    private val _current = MutableStateFlow(if (signedIn) initialAccount else null)
    private val _saved = MutableStateFlow(if (signedIn) listOf(initialAccount) else emptyList())
    private val _authState = MutableStateFlow<AuthState>(if (signedIn) AuthState.SignedIn(initialAccount) else AuthState.SignedOut)

    override val currentAccount: StateFlow<SavedAccount?> = _current.asStateFlow()
    override val savedAccounts: StateFlow<List<SavedAccount>> = _saved.asStateFlow()
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()
    override val sessionEpoch: Long = 1L

    fun signIn(account: SavedAccount) {
        _current.value = account
        _saved.value = (_saved.value.filterNot { it.uid == account.uid } + account)
        _authState.value = AuthState.SignedIn(account)
    }

    fun signOut() {
        _current.value = null
        _authState.value = AuthState.SignedOut
    }

    override suspend fun login(username: String, passwordOrMd5: String, securityQuestionId: Int, securityAnswer: String): LoginResult = LoginResult.Failure("unused")
    override suspend fun switchAccount(uid: String): LoginResult = LoginResult.Failure("unused")
    override suspend fun logout() = signOut()
    override suspend fun removeAccount(uid: String) = Unit
    override suspend fun trySilentRelogin(failedEpoch: Long, priority: AccessPriority): SilentReloginResult = SilentReloginResult.NotLoggedIn
}

internal fun fakePageMeta(): DiscuzPageMeta =
    DiscuzPageMeta(DiscuzSessionInfo(true, "10000", "HiUser"), "fh", null, PromptCounts())
