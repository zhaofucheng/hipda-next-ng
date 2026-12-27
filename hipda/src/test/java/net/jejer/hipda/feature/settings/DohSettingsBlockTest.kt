package net.jejer.hipda.feature.settings

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.network.DohComparison
import net.jejer.hipda.data.network.DohError
import net.jejer.hipda.data.network.DohMeasurement
import net.jejer.hipda.data.network.DohPause
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w340dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DohSettingsBlockTest {
    private val network = MutableStateFlow(DohStatus())
    private var settings by mutableStateOf(AppSettings())
    private var visible by mutableStateOf(true)
    private var targets by mutableStateOf(listOf("forum.example.org", "img.example.org"))
    private val success = DohMeasurement(listOf(21L, 27L), null)
    private val failure = DohMeasurement(emptyList(), DohError.TIMEOUT)

    private suspend fun ComposeUiTest.show(compare: suspend (DohServer, String) -> DohComparison) {
        setContent {
            HiTheme(eInkMode = true, bodyFontSizeSp = 26, titleFontSizeSp = 26) {
                if (visible) Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                    DohSettingsBlock(settings, { settings = settings.copy(doh = it) }, network, targets) { _, server, host ->
                        compare(server, host)
                    }
                }
            }
        }
    }

    private suspend fun ComposeUiTest.start(button: String = "论坛连接测速", images: Boolean = false) {
        onNodeWithText(button).performScrollTo().performClick()
        if (images) onNodeWithText("同时测试站内图片", substring = true).performScrollTo().assertIsOff().performClick()
        onNodeWithText("开始测速").performClick()
        waitForIdle()
    }

    @Test
    fun consentOnlySendsChosenHostsAndOnlyMainCandidateGatesEnable() = withAnimatorDurationScale(0f) {
        val calls = mutableListOf<Pair<DohServer, String>>()
        val server = DohServer.cloudflare
        show { candidate, host ->
            calls += candidate to host
            if (host == targets.first()) DohComparison(failure, success) else DohComparison(success, failure)
        }
        onNode(hasText("提供商") and hasText("Alibaba")).performClick()
        onAllNodes(isSelectable()).assertCountEquals(4)
        for (preset in DohServer.presets) {
            onNode(hasText(preset.name) and hasText(preset.url)).assertExists()
        }
        onNodeWithText(server.url).performScrollTo().performClick()
        onNodeWithText("启用 Cloudflare").assertDoesNotExist()
        onNodeWithText("论坛连接测速").performScrollTo().performClick()
        onNode(hasText("IP 地址和查询的域名", true) and hasText("Cloudflare", true) and hasText(targets.first(), true) and hasText("各测 2 次", true)).assertExists()
        onNodeWithText("同时测试站内图片", substring = true).assertIsOff()
        onNodeWithText("取消").performClick()
        assertTrue(calls.isEmpty())

        start()
        assertEquals(listOf(server to targets.first()), calls)
        onNodeWithText("连接超时").assertExists()
        onNodeWithText("0/2 成功").assertExists()
        onNodeWithText("2/2 成功").assertExists()
        onNodeWithText("24 毫秒").assertExists()
        onNodeWithText("不代表读帖速度", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("启用 Cloudflare").assertIsEnabled()
        assertNull(settings.doh.selected)

        start("重新测速", images = true)
        assertEquals(listOf(server to targets.first(), server to targets.first(), server to targets.last()), calls)
        onAllNodesWithText("连接超时").assertCountEquals(2)
        onNodeWithText("图片连接未全部成功", substring = true).assertExists()
        onNodeWithText("启用 Cloudflare").performScrollTo().assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(server, settings.doh.selected)
        onNodeWithText("外链图片和字体下载不受影响", substring = true).assertExists()
    }

    @Test
    fun imageSuccessCannotEnableFailedMainAndOldResultsExpire() = withAnimatorDurationScale(0f) {
        var mainFails = true
        show { _, host -> DohComparison(success, if (mainFails && host == targets.first()) failure else success) }
        start(images = true)
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        mainFails = false
        start("重新测速")
        onNodeWithText("启用 Alibaba").assertIsEnabled()
        runOnIdle { network.value = DohStatus(generation = 1) }
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        start()
        runOnIdle { settings = settings.copy(directConnectMode = DirectConnectMode.SMART) }
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        start()
        onNodeWithText("提供商").performScrollTo().performClick()
        onNodeWithText(DohServer.presets.last().host, substring = true).performScrollTo().performClick()
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        assertNull(settings.doh.selected)
    }

    @Test
    fun selectedSurvivesReentryFallbackPauseAndFailedRetestUntilReset() = withAnimatorDurationScale(0f) {
        val server = DohServer.presets.last()
        settings = settings.copy(doh = settings.doh.select(server))
        val calls = mutableListOf<DohServer>()
        show { candidate, _ -> calls += candidate; DohComparison(success, failure) }
        onNodeWithText("重新测速").assertExists()
        runOnIdle { visible = false }
        waitForIdle()
        runOnIdle {
            visible = true
            network.value = DohStatus(generation = 1, fallbackHosts = setOf(targets.first()))
        }
        onNodeWithText("暂用系统解析：forum.example.org").assertExists()
        assertTrue(calls.isEmpty())
        start("重新测速")
        assertEquals(listOf(server), calls)
        onNodeWithText("24 毫秒").assertExists()
        runOnIdle { network.value = DohStatus(generation = 2, paused = DohPause.PRIVATE_DNS) }
        onNodeWithText("私人 DNS，已暂停自选 DoH", substring = true).assertExists()
        onNodeWithText("已暂停 Google").assertExists()
        onNodeWithText("已启用 Google").assertDoesNotExist()
        onNodeWithText("重新测速").assertDoesNotExist()
        onNodeWithText("提供商").assertIsEnabled()
        assertEquals(server, settings.doh.selected)
        runOnIdle { targets = emptyList() }
        onNodeWithText("论坛地址不支持", substring = true).assertExists()
        onNodeWithText("恢复默认").performScrollTo().performClick()
        waitForIdle()
        assertNull(settings.doh.selected)
    }

    @Test
    fun customChoiceShowsOnlySavedHostsAndRemainsInactiveUntilTested() = withAnimatorDurationScale(0f) {
        val servers = listOf(
            DohServer("A", "https://one.example.com/private-a"),
            DohServer("B", "https://two.example.com/private-b"),
        )
        settings = settings.copy(doh = settings.doh.copy(custom = servers))
        val calls = mutableListOf<DohServer>()
        show { candidate, _ -> calls += candidate; DohComparison(success, success) }
        onNodeWithText("自定义 URL").assertDoesNotExist()
        onNodeWithText("提供商").performClick()
        onNodeWithText("自定义").performScrollTo().performClick()
        onNodeWithText("自定义 URL").performScrollTo().performClick()
        onNodeWithText("private-", substring = true).assertDoesNotExist()
        onNodeWithText("B · two.example.com").performScrollTo().performClick()
        assertTrue(calls.isEmpty())
        start()
        assertEquals(listOf(servers.last()), calls)
        onNodeWithText("启用 B").performScrollTo().performClick()
        waitForIdle()
        assertEquals(servers.last(), settings.doh.selected)
        onNodeWithText("提供商").performScrollTo().performClick()
        onNodeWithText(DohServer.presets.first().url).performScrollTo().performClick()
        onNodeWithText("自定义 URL").assertDoesNotExist()
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        assertEquals(servers.last(), settings.doh.selected)
    }

    @Test
    fun sameHostProfilesRemainDistinguishableWithoutDisclosingPaths() = withAnimatorDurationScale(0f) {
        val first = DohServer("", "https://dns.example.org/personal-1")
        val second = DohServer("", "https://dns.example.org/personal-2")
        settings = settings.copy(doh = settings.doh.copy(custom = listOf(first, second)).select(second))
        show { server, _ ->
            assertEquals(first, server)
            DohComparison(success, success)
        }
        onNodeWithText("自定义 URL").performScrollTo().performClick()
        onNode(isSelectable() and hasText("dns.example.org #2")).assertIsSelected()
        onNodeWithText("dns.example.org #1").performScrollTo().performClick()
        start()
        onNodeWithText("personal-", substring = true).assertDoesNotExist()
        onNodeWithText("启用 dns.example.org #1").performScrollTo().performClick()
        waitForIdle()
        assertEquals(first, settings.doh.selected)
    }

    @Test
    fun restoredSelectionIsDistinctFromPendingChoiceAndScopeIsShownOnlyOnce() = withAnimatorDurationScale(0f) {
        val active = DohServer.presets.last()
        val pending = DohServer.presets.first()
        show { _, _ -> DohComparison(success, success) }
        onNodeWithText("当前使用默认策略", substring = true).assertExists()
        runOnIdle { settings = settings.copy(doh = settings.doh.select(active)) }
        onNode(hasText("提供商") and hasText(active.name)).assertExists()
        onNodeWithText("提供商").performScrollTo().performClick()
        onNodeWithText(pending.url).performScrollTo().performClick()
        start()
        onNodeWithText("已启用 Google").assertExists()
        onNodeWithText("启用 Alibaba").assertIsEnabled()
        onAllNodesWithText("外链图片和字体下载不受影响", substring = true).assertCountEquals(1)
        assertEquals(active, settings.doh.selected)
    }

    @Test
    fun cancellingTheImageTestDiscardsPartialResults() = withAnimatorDurationScale(0f) {
        show { _, host ->
            if (host == targets.first()) DohComparison(success, success) else awaitCancellation()
        }
        start(images = true)
        onNodeWithText("正在测试 img.example.org").assertExists()
        onNodeWithText("forum.example.org").assertExists()
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        onNodeWithText("取消测速").performScrollTo().performClick()
        onNodeWithText("forum.example.org").assertDoesNotExist()
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        assertNull(settings.doh.selected)
    }

    @Test
    fun lateCancellationCannotFinishANewTestAndLeavingCancelsWork() = withAnimatorDurationScale(0f) {
        val late = CompletableDeferred<Unit>()
        var calls = 0
        var cancelled = 0
        show { _, _ ->
            if (++calls == 1) {
                withContext(NonCancellable) { late.await() }
                DohComparison(success, success)
            } else {
                try { awaitCancellation() } finally { cancelled++ }
            }
        }
        start()
        onNodeWithText("取消测速").performScrollTo().performClick()
        start()
        runOnIdle { late.complete(Unit) }
        waitForIdle()
        onNodeWithText("取消测速").assertExists()
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        runOnIdle { network.value = DohStatus(generation = 1) }
        onNodeWithText("启用 Alibaba").assertDoesNotExist()
        assertEquals(1, cancelled)
        start()
        runOnIdle { visible = false }
        waitForIdle()
        assertEquals(2, cancelled)
    }
}
