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
    private val success = DohMeasurement(listOf(21L, 27L, 24L), null)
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

    private suspend fun ComposeUiTest.start(button: String = "对比测试", images: Boolean = false) {
        onNodeWithText(button).performScrollTo().performClick()
        if (images) onNodeWithText("另测图片域名", substring = true).performScrollTo().assertIsOff().performClick()
        onNodeWithText("开始测试").performClick()
        waitForIdle()
    }

    @Test
    fun consentOnlySendsChosenHostsAndOnlyMainCandidateGatesEnable() = withAnimatorDurationScale(0f) {
        val calls = mutableListOf<Pair<DohServer, String>>()
        val server = DohServer.presets.last()
        show { candidate, host ->
            calls += candidate to host
            if (host == targets.first()) DohComparison(failure, success) else DohComparison(success, failure)
        }
        onNodeWithText("待测服务").performClick()
        onNodeWithText("Quad9 · dns.quad9.net").performScrollTo().performClick()
        onNodeWithText("过滤已知的恶意域名", substring = true).assertExists()
        onNodeWithText("启用此服务").assertIsNotEnabled()
        onNodeWithText("对比测试").performScrollTo().performClick()
        onNode(hasText("IP 地址和查询的域名", true) and hasText("dns.quad9.net", true) and hasText(targets.first(), true)).assertExists()
        onNodeWithText("另测图片域名", substring = true).assertIsOff()
        onNodeWithText("取消").performClick()
        assertTrue(calls.isEmpty())

        start()
        assertEquals(listOf(server to targets.first()), calls)
        onNodeWithText("默认策略：连接超时").assertExists()
        onNodeWithText("Quad9：21 / 27 / 24 毫秒").assertExists()
        onNodeWithText("不代表读帖速度", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("启用此服务").assertIsEnabled()
        assertNull(settings.doh.selected)

        start("重新测试", images = true)
        assertEquals(listOf(server to targets.first(), server to targets.first(), server to targets.last()), calls)
        onNodeWithText("Quad9：连接超时").assertExists()
        onNodeWithText("图片连接测试有失败", substring = true).assertExists()
        onNodeWithText("启用此服务").performScrollTo().assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(server, settings.doh.selected)
        onNodeWithText("外链图片和字体下载仍使用系统解析", substring = true).assertExists()
    }

    @Test
    fun imageSuccessCannotEnableFailedMainAndOldResultsExpire() = withAnimatorDurationScale(0f) {
        var mainFails = true
        show { _, host -> DohComparison(success, if (mainFails && host == targets.first()) failure else success) }
        start(images = true)
        onNodeWithText("启用此服务").assertIsNotEnabled()
        mainFails = false
        start("重新测试")
        onNodeWithText("启用此服务").assertIsEnabled()
        runOnIdle { network.value = DohStatus(generation = 1) }
        onNodeWithText("启用此服务").assertIsNotEnabled()
        start()
        runOnIdle { settings = settings.copy(directConnectMode = DirectConnectMode.SMART) }
        onNodeWithText("启用此服务").assertIsNotEnabled()
        start()
        onNodeWithText("待测服务").performScrollTo().performClick()
        onNodeWithText(DohServer.presets[1].host, substring = true).performScrollTo().performClick()
        onNodeWithText("启用此服务").assertIsNotEnabled()
        assertNull(settings.doh.selected)
    }

    @Test
    fun selectedSurvivesReentryFallbackPauseAndFailedRetestUntilReset() = withAnimatorDurationScale(0f) {
        val server = DohServer.presets[1]
        settings = settings.copy(doh = settings.doh.select(server))
        val calls = mutableListOf<DohServer>()
        show { candidate, _ -> calls += candidate; DohComparison(success, failure) }
        onNodeWithText("重新测试").assertExists()
        runOnIdle { visible = false }
        waitForIdle()
        runOnIdle {
            visible = true
            network.value = DohStatus(generation = 1, fallbackHosts = setOf(targets.first()))
        }
        onNodeWithText("暂用系统解析：forum.example.org").assertExists()
        assertTrue(calls.isEmpty())
        start("重新测试")
        assertEquals(listOf(server), calls)
        onNodeWithText("默认策略：21 / 27 / 24 毫秒").assertExists()
        runOnIdle { network.value = DohStatus(generation = 2, paused = DohPause.PRIVATE_DNS) }
        onNodeWithText("私人 DNS，已暂停自选 DoH", substring = true).assertExists()
        onNodeWithText("重新测试").assertDoesNotExist()
        onNodeWithText("添加服务").assertIsEnabled()
        assertEquals(server, settings.doh.selected)
        runOnIdle { targets = emptyList() }
        onNodeWithText("论坛地址不支持", substring = true).assertExists()
        onNodeWithText("恢复默认").performScrollTo().performClick()
        waitForIdle()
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
        onNodeWithText("取消测试").performScrollTo().performClick()
        start()
        runOnIdle { late.complete(Unit) }
        waitForIdle()
        onNodeWithText("取消测试").assertExists()
        onNodeWithText("启用此服务").assertDoesNotExist()
        runOnIdle { network.value = DohStatus(generation = 1) }
        onNodeWithText("启用此服务").assertIsNotEnabled()
        assertEquals(1, cancelled)
        start()
        runOnIdle { visible = false }
        waitForIdle()
        assertEquals(2, cancelled)
    }
}
