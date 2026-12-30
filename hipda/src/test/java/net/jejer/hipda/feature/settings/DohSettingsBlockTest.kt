package net.jejer.hipda.feature.settings

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import net.jejer.hipda.data.settings.DohProfiles
import org.robolectric.Shadows.shadowOf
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.network.DohError
import net.jejer.hipda.data.network.DohMeasurement
import net.jejer.hipda.data.network.DohPause
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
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
    // Follow-system disables node tests. Start in a mode that allows selection and measurements.
    private var settings by mutableStateOf(AppSettings(directConnectMode = DirectConnectMode.IPV4_ONLY))
    private var visible by mutableStateOf(true)
    private var targets by mutableStateOf(listOf("forum.example.org", "img.example.org"))
    private val success = DohMeasurement(listOf(24L))
    private val failure = DohMeasurement(emptyList(), DohError.TIMEOUT)

    private suspend fun ComposeUiTest.show(sample: suspend (DohServer?, String) -> DohMeasurement) {
        setContent {
            HiTheme(eInkMode = true, bodyFontSizeSp = 26, titleFontSizeSp = 26) {
                if (visible) Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                    DohSettingsBlock(settings, { settings = settings.copy(doh = it) }, network, targets) { _, server, host ->
                        sample(server, host)
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.node(label: String) = onNode(isSelectable() and hasText(label))

    private fun ComposeUiTest.tap(label: String) = node(label).performScrollTo().performClick()

    private fun ComposeUiTest.test(label: String) = onNodeWithContentDescription("测速 $label").performScrollTo().performClick()

    @Test
    fun expandedRowsOnlyTestTheRequestedNodeAndNameReusesItsPartialSuccess() = withAnimatorDurationScale(0f) {
        val calls = mutableListOf<Pair<DohServer?, String>>()
        show { route, host ->
            calls += route to host
            if (calls.size == 1) failure else success
        }
        onAllNodes(isSelectable()).assertCountEquals(DohServer.presets.size + 1)
        node("默认策略").assertIsSelected()
        for (preset in DohServer.presets) node(preset.name).assertIsNotSelected().assert(hasText(preset.host))
        onNodeWithText("IP 地址和查询的域名", substring = true).assertExists()
        onNodeWithText("同时测试站内图片").assertIsOff()
        assertTrue(calls.isEmpty())
        onNodeWithText("测速").assertDoesNotExist()
        onNodeWithText("自定义").assertExists()
        onNodeWithContentDescription("添加节点").performScrollTo().assertHasClickAction()
        onNodeWithContentDescription("测速 Cloudflare").performScrollTo().assertHasClickAction()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        onNodeWithText("复测").assertDoesNotExist()
        onNodeWithContentDescription("复测 Cloudflare").assertHasClickAction().assertIsEnabled()
        node("Cloudflare").assert(hasText("主站 24 毫秒 · 1/2 成功")).assertIsNotSelected()
        onNodeWithText("最快").assertDoesNotExist()
        assertEquals(List(2) { DohServer.cloudflare to targets.first() }, calls)
        assertNull(settings.doh.selected)
        tap("Cloudflare")
        node("Cloudflare").assertIsSelected().assert(hasText("当前"))
        assertEquals(DohServer.cloudflare, settings.doh.selected)
        onNodeWithText("外链图片和字体下载不受影响", substring = true).assertExists()
        tap("Cloudflare")
        tap("默认策略")
        node("默认策略").assertIsSelected()
        assertEquals(2, calls.size)
        assertNull(settings.doh.selected)
        test("默认策略")
        node("默认策略").assert(hasText("主站 24 毫秒 · 2/2 成功"))
        assertEquals(List(2) { null to targets.first() }, calls.takeLast(2))
    }

    @Test
    fun nameValidatesAndSwitchesOnlyOnMainSuccessRegardlessOfImageOutcome() = withAnimatorDurationScale(0f) {
        val calls = mutableListOf<Pair<DohServer?, String>>()
        show { route, host ->
            calls += route to host
            if ((route == DohServer.ali) == (host == targets.first())) success else failure
        }
        onNodeWithText("同时测试站内图片").performScrollTo().assertIsOff().performClick()
        tap("Alibaba")
        node("Alibaba").assertIsSelected().assert(hasText("站内图 连接超时 · 0/2 成功"))
        assertEquals(DohServer.ali, settings.doh.selected)
        assertEquals(targets.flatMap { host -> List(2) { DohServer.ali to host } }, calls)
        tap("Cloudflare")
        node("Cloudflare").assertIsNotSelected().assert(hasText("主站 连接超时 · 0/2 成功"))
            .assert(hasText("站内图 24 毫秒 · 2/2 成功"))
        assertEquals(DohServer.ali, settings.doh.selected)
        tap("Cloudflare")
        waitForIdle()
        assertEquals(12, calls.size)
        assertEquals(DohServer.ali, settings.doh.selected)
    }

    @Test
    fun selectionPreservesOtherResultsButNetworkModeServerAndTargetsEachInvalidateThem() = withAnimatorDurationScale(0f) {
        var calls = 0
        show { _, _ -> calls++; success }
        test("Alibaba")
        test("Google")
        onNodeWithText("最快").assertDoesNotExist()
        tap("Alibaba")
        runOnIdle { network.value = network.value.nextRoute(null, environmentChanged = false) }
        node("Google").assert(hasText("主站 24 毫秒 · 2/2 成功"))
        tap("Google")
        node("Google").assertIsSelected()
        assertEquals(4, calls)
        runOnIdle { network.value = network.value.nextRoute(null, environmentChanged = true) }
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        tap("Alibaba")
        node("Alibaba").assertIsSelected()
        assertEquals(6, calls)
        runOnIdle { settings = settings.copy(directConnectMode = DirectConnectMode.SMART) }
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        test("Alibaba")
        runOnIdle { settings = settings.copy(forumServer = "https://new.example.org/forum/") }
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        test("Alibaba")
        runOnIdle { targets = targets.take(1) }
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        onNodeWithText("同时测试站内图片").assertDoesNotExist()
        assertEquals(10, calls)
    }

    @Test
    fun selectedSurvivesReentryFallbackPauseAndFailedRetestUntilReset() = withAnimatorDurationScale(0f) {
        val server = DohServer.presets.last()
        settings = settings.copy(doh = settings.doh.select(server))
        val calls = mutableListOf<DohServer?>()
        show { candidate, _ -> calls += candidate; failure }
        node(server.name).assertIsSelected()
        runOnIdle { visible = false }
        waitForIdle()
        runOnIdle {
            visible = true
            network.value = DohStatus(generation = 1, fallbackHosts = setOf(targets.first()))
        }
        onNodeWithText("暂用系统解析：forum.example.org").assertExists()
        assertTrue(calls.isEmpty())
        test(server.name)
        node(server.name).assertIsSelected()
        onNodeWithText("仍保留当前配置", substring = true).assertExists()
        assertEquals(listOf(server, server), calls)
        runOnIdle { network.value = DohStatus(generation = 2, paused = DohPause.PRIVATE_DNS) }
        onNodeWithText("私人 DNS，已暂停自选 DoH", substring = true).assertExists()
        node(server.name).assertIsSelected().assertIsNotEnabled().assert(hasText("已暂停"))
        onNodeWithText("连接超时", substring = true).assertDoesNotExist()
        onNodeWithText("全部测速").assertIsNotEnabled()
        assertEquals(server, settings.doh.selected)
        runOnIdle { targets = emptyList() }
        onNodeWithText("论坛地址不支持", substring = true).assertExists()
        tap("默认策略")
        node("默认策略").assertIsSelected()
        assertNull(settings.doh.selected)
        assertEquals(2, calls.size)
    }

    @Test
    fun sameHostProfilesRemainDistinguishableWithoutDisclosingPaths() = withAnimatorDurationScale(0f) {
        val first = DohServer("", "https://dns.example.org/personal-1")
        val second = DohServer("", "https://dns.example.org/personal-2")
        settings = settings.copy(doh = settings.doh.copy(custom = listOf(first, second)).select(second))
        show { server, _ -> assertEquals(first, server); success }
        node("dns.example.org #2").assertIsSelected()
        tap("dns.example.org #1")
        node("dns.example.org #1").assertIsSelected()
        onNodeWithText("personal-", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("personal-", substring = true).assertDoesNotExist()
        assertEquals(first, settings.doh.selected)
    }

    @Test
    fun cancellingImageValidationDiscardsTheIncompleteRoute() = withAnimatorDurationScale(0f) {
        show { _, host -> if (host == targets.first()) success else awaitCancellation() }
        onNodeWithText("同时测试站内图片").performClick()
        tap("Alibaba")
        node("Alibaba").assert(hasText("验证中，通过后切换"))
        onNodeWithContentDescription("取消 Alibaba").performScrollTo().performClick()
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        onNodeWithText("取消测速").assertDoesNotExist()
        assertNull(settings.doh.selected)
    }

    @Test
    fun lateValidationCannotReplaceNewerIntentAndLeavingCancelsWork() = withAnimatorDurationScale(0f) {
        val late = CompletableDeferred<Unit>()
        var cancelled = 0
        show { route, _ ->
            if (route == DohServer.ali) {
                withContext(NonCancellable) { late.await() }
                success
            } else {
                try { awaitCancellation() } finally { cancelled++ }
            }
        }
        tap("Alibaba")
        node("Alibaba").assert(hasText("验证中，通过后切换"))
        test("Google")
        runOnIdle { late.complete(Unit) }
        node("Google").assert(hasText("测速中…"))
        onNodeWithText("24 毫秒", substring = true).assertDoesNotExist()
        assertNull(settings.doh.selected)
        runOnIdle { network.value = DohStatus(generation = 1) }
        onNodeWithText("取消测速").assertDoesNotExist()
        assertEquals(1, cancelled)
        tap("Google")
        runOnIdle { visible = false }
        waitForIdle()
        assertEquals(2, cancelled)
        assertNull(settings.doh.selected)
    }

    @Test
    fun scrollingAwayFromAnActiveNodeDoesNotCancelOrChangeItsAction() = withAnimatorDurationScale(0f) {
        val profiles = List(16) { DohServer("Node $it", "https://dns.example.org/p-$it") }
        settings = settings.copy(doh = settings.doh.copy(custom = profiles))
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        show { route, _ ->
            assertEquals(profiles.last(), route)
            calls++
            finish.await()
            success
        }
        tap("Node 15")
        node("默认策略").performScrollTo().assertIsDisplayed()
        node("Node 15").assertIsNotDisplayed()
        onNodeWithText("取消测速").assertExists()
        runOnIdle { finish.complete(Unit) }
        node("Node 15").performScrollTo().assertIsSelected().assert(hasText("主站 24 毫秒 · 2/2 成功"))
        assertEquals(2, calls)
        assertEquals(profiles.last(), settings.doh.selected)
    }

    @Test
    fun batchIncludesDefaultAndNamedProfilesExactlyOnceAndFastestNeverAutoSwitches() = withAnimatorDurationScale(0f) {
        val mine = DohServer("mochuan", "https://dns.example.org/personal")
        settings = settings.copy(doh = settings.doh.copy(custom = listOf(mine)).select(DohServer.ali))
        val calls = mutableListOf<DohServer?>()
        show { route, host ->
            assertEquals(targets.first(), host)
            calls += route
            when (route) {
                DohServer.ali -> if (calls.count { it == route } == 1) failure else DohMeasurement(listOf(1L))
                mine -> DohMeasurement(listOf(12L))
                DohServer.cloudflare -> failure
                else -> success
            }
        }
        onNodeWithText("全部测速").performScrollTo().performClick()
        onNodeWithText("含自定义", substring = true).assertExists()
        onNodeWithText("取消").performClick()
        assertTrue(calls.isEmpty())
        onNodeWithText("全部测速").performScrollTo().performClick()
        onNodeWithText("开始测速").performClick()
        waitForIdle()
        assertEquals(settings.doh.providers.toSet() + null, calls.toSet())
        assertTrue(calls.groupingBy { it }.eachCount().values.all { it == 2 })
        onNodeWithText("personal", substring = true).assertDoesNotExist()
        node("Cloudflare").assert(hasText("连接超时", true))
        node("Alibaba").assert(hasText("主站 1 毫秒 · 1/2 成功"))
        onAllNodesWithText("最快").assertCountEquals(1)
        node("mochuan").assert(hasText("最快")).assert(hasText(mine.host)).assertIsNotSelected()
        assertEquals(DohServer.ali, settings.doh.selected)
        tap("mochuan")
        node("mochuan").assertIsSelected().assert(hasText("最快"))
        assertEquals(mine, settings.doh.selected)
        assertEquals((DohServer.presets.size + 2) * 2, calls.size)
        // Even a faster 2/2 single test cannot join this batch, and replacing the winner ends its badge.
        onNodeWithContentDescription("复测 Alibaba").performScrollTo().performClick()
        node("Alibaba").assert(hasText("主站 1 毫秒 · 2/2 成功"))
        node("mochuan").assert(hasText("最快"))
        onAllNodesWithText("最快").assertCountEquals(1)
        onNodeWithContentDescription("复测 mochuan").performScrollTo().performClick()
        onNodeWithText("最快").assertDoesNotExist()
    }

    @Test
    fun onlyFullMainSuccessesFromOneCompletedBatchCanCompete() = runTest {
        val tests = DohSpeedTests(DohTestResults { 100L }, network, 0, settings.doh) { fail("Unexpected activation") }
        val routes = listOf(null, DohServer.ali, DohServer.cloudflare)
        tests.start(routes, targets)
        tests.execute(requireNotNull(tests.running)) { route, host ->
            if (host == targets.last()) {
                if (route == null) failure else DohMeasurement(listOf(1L))
            } else if (route == null) DohMeasurement(listOf(8L)) else success
        }
        assertTrue(requireNotNull(tests.result(null)).fastest)
        assertFalse(requireNotNull(tests.result(DohServer.ali)).fastest)
        tests.start(routes, targets.take(1))
        tests.execute(requireNotNull(tests.running)) { route, _ -> if (route == DohServer.ali) success else failure }
        assertTrue(routes.none { tests.result(it)?.fastest == true })
        tests.start(listOf(DohServer.cloudflare), targets.take(1))
        tests.execute(requireNotNull(tests.running)) { _, _ -> DohMeasurement(listOf(2L)) }
        assertTrue(routes.none { tests.result(it)?.fastest == true })
    }

    @Test
    fun largeInkRowsKeepTheirHeightAcrossBatchProgressAndImageResults() = withAnimatorDurationScale(0f) {
        val release = CompletableDeferred<Unit>()
        val mine = DohServer("家用", "https://dns.example.org/private-id")
        settings = settings.copy(doh = settings.doh.copy(custom = listOf(mine)))
        show { route, host ->
            release.await()
            when {
                host == targets.last() -> failure
                route == mine -> DohMeasurement(listOf(10L))
                else -> success
            }
        }
        onNodeWithText("同时测试站内图片").performScrollTo().performClick()
        val labels = listOf("默认策略", "Alibaba", "Canadian Shield", mine.name)
        fun heights() = labels.associateWith { node(it).fetchSemanticsNode().size.height }
        val idle = heights()
        assertEquals(idle.getValue("Alibaba"), idle.getValue("Canadian Shield"))
        onNodeWithText("全部测速").performScrollTo().performClick()
        onNodeWithText("开始测速").performClick()
        node("Alibaba").assert(hasText("测速中…"))
        assertEquals(idle, heights())
        runOnIdle { release.complete(Unit) }
        node(mine.name).assert(hasText("最快")).assert(hasText("站内图 连接超时 · 0/2 成功"))
        node("Canadian Shield").assert(hasText("private.canadianshield.cira.ca"))
        onNodeWithText("private-id", substring = true).assertDoesNotExist()
        for ((name, height) in heights()) assertEquals(name, idle.getValue(name).toDouble(), height.toDouble(), 4.0)
    }

    @Test
    fun darkRowsKeepSeparateSelectionAndTestActionsWithoutChangingHeight() = withAnimatorDurationScale(0f) {
        setContent {
            HiTheme(themeMode = HiThemeMode.DARK) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    DohSettingsBlock(settings, { settings = settings.copy(doh = it) }, network, targets) { _, _, _ -> success }
                }
            }
        }
        val before = node("Alibaba").assert(hasText("dns.alidns.com")).fetchSemanticsNode().size.height
        test("Alibaba")
        node("Alibaba").assertIsNotSelected().assert(hasText("主站 24 毫秒 · 2/2 成功"))
        tap("Alibaba")
        val after = node("Alibaba").assertIsSelected().fetchSemanticsNode().size.height
        assertEquals(before.toDouble(), after.toDouble(), 4.0)
        node("默认策略").assertIsNotSelected()
    }

    @Test
    fun reuseIsPerEndpointAndEndsAtTwoMinutesEvenBeforeTheExpiryTimerRuns() = runTest {
        var now = 500L
        val results = DohTestResults { now }
        val server = DohServer.ali
        val renamed = server.copy(name = "Renamed")
        val post = server.copy(name = "POST", post = true)
        val changes = mutableListOf<DohServer?>()
        val tests = DohSpeedTests(results, network, 0, settings.doh) { changes += it.selected }
        tests.start(listOf(server), targets)
        tests.execute(requireNotNull(tests.running)) { _, host -> if (host == targets.first()) success else failure }
        assertTrue(changes.isEmpty())
        assertNotNull(results[renamed])
        assertNull(results[post])
        assertNull(results[server.copy(bootstrapIps = listOf("1.1.1.1"))])
        assertNull(results[server.copy(url = "https://dns.example.org/query")])
        now += 119_999L
        tests.choose(server, targets)
        assertNull(tests.running)
        assertEquals(listOf(server), changes)
        now++
        assertNull(results[server])
        tests.choose(server, targets)
        assertTrue(requireNotNull(tests.running).activate)
        tests.execute(requireNotNull(tests.running)) { _, _ -> failure }
        assertEquals(listOf(server), changes)
        results.retain(listOf(post))
        assertNull(results[server])
    }

    @Test
    fun networkChangeDuringLastAttemptRejectsBothResultAndSwitchBeforeRecomposition() = runTest {
        val results = DohTestResults { 0L }
        val tests = DohSpeedTests(results, network, 0, settings.doh) { fail("Stale activation") }
        tests.choose(DohServer.ali, targets.take(1))
        var calls = 0
        tests.execute(requireNotNull(tests.running)) { _, _ ->
            if (++calls == 2) network.value = network.value.nextRoute(null, environmentChanged = true)
            success
        }
        assertEquals(2, calls)
        assertNull(results[DohServer.ali])
        assertNull(tests.running)
        results.record(DohServer.ali, success, null)
        tests.choose(DohServer.ali, targets)
        assertNull(tests.running)
    }

    @Test
    fun cancellingABatchRetainsOnlyCompletedNodesAndDoesNotSwitch() = withAnimatorDurationScale(0f) {
        show { route, _ ->
            when (route) {
                DohServer.ali -> success
                null -> DohMeasurement(listOf(12L))
                else -> awaitCancellation()
            }
        }
        onNodeWithText("全部测速").performScrollTo().performClick()
        onNodeWithText("开始测速").performClick()
        node("Alibaba").assert(hasText("主站 24 毫秒 · 2/2 成功"))
        onNodeWithText("已测 2 / ${DohServer.presets.size + 1}").assertExists()
        onNodeWithText("最快").assertDoesNotExist()
        onNodeWithText("取消测速").performScrollTo().performClick()
        node("默认策略").assertIsSelected()
        onNodeWithText("测速中…").assertDoesNotExist()
        onNodeWithText("最快").assertDoesNotExist()
        node("Alibaba").assert(hasText("主站 24 毫秒 · 2/2 成功"))
        assertNull(settings.doh.selected)
    }

    @Test
    fun importAndExport_requireConfirmationAndPreserveSelectedRoute() = withAnimatorDurationScale(0f) {
        val resolver = shadowOf(ApplicationProvider.getApplicationContext<Application>().contentResolver)
        val source = Uri.parse("content://documents/read")
        val destination = Uri.parse("content://documents/write")
        val profile = DohServer("mochuan", "https://example.org/private-path", post = true)
        val output = ByteArrayOutputStream()
        val initial = settings.doh.select(DohServer.ali)
        settings = settings.copy(doh = initial)
        resolver.registerInputStream(source, DohProfiles.encode(initial.copy(custom = listOf(profile))).inputStream())
        resolver.registerOutputStream(destination, output)
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    val uri = if (contract is ActivityResultContracts.OpenDocument) source else destination
                    dispatchResult(requestCode, uri)
                }
            }
        }
        setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                HiTheme { Column { DohProfileActions(settings.doh, { settings = settings.copy(doh = it) }) } }
            }
        }
        onNodeWithText("导出").assertIsNotEnabled()
        onNodeWithText("导入").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("导入自定义 DoH").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("mochuan · example.org").assertExists()
        onNodeWithText("private-path", substring = true).assertDoesNotExist()
        assertEquals(initial, settings.doh)
        onNode(hasText("导入") and hasAnyAncestor(isDialog())).performClick()
        waitForIdle()
        assertEquals(listOf(profile), settings.doh.custom)
        assertEquals(initial.selected, settings.doh.selected)
        onNodeWithText("导出").performClick()
        onNodeWithText("文件含完整地址", substring = true).assertExists()
        assertEquals(0, output.size())
        onNode(hasText("导出") and hasAnyAncestor(isDialog())).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("自定义 DoH 已导出").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(profile), DohProfiles.read(output.toByteArray().inputStream()))
    }
}
