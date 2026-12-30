package net.jejer.hipda.feature.search

import android.app.Application
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.*
import net.jejer.hipda.data.favorite.*
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.data.search.*
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.feature.compose.QuickReplyEmojiPanelHost
import net.jejer.hipda.feature.compose.emoji.EmojiPickerPanel
import net.jejer.hipda.feature.mine.*
import net.jejer.hipda.feature.profile.*
import net.jejer.hipda.parser.common.*
import net.jejer.hipda.parser.search.SearchItem
import net.jejer.hipda.parser.search.SearchPage
import net.jejer.hipda.parser.simplelist.FavoriteThreadItem
import net.jejer.hipda.parser.simplelist.FavoritesListPage
import net.jejer.hipda.parser.simplelist.MyRepliesPage
import net.jejer.hipda.parser.simplelist.MyReplyItem
import net.jejer.hipda.parser.simplelist.MyThreadItem
import net.jejer.hipda.parser.simplelist.MyThreadsPage
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.glass.assertGlassSurfaceCountAtMost
import net.jejer.hipda.ui.designsystem.state.HiLoadState
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * U10 验收自动化测试：
 * - 收藏与关注 / 我的帖子 / 用户资料 / 表情面板的 `Role.Tab` 与选中语义、点击切换回调、等分宽与 48dp 触控区；
 * - 表情面板单柔和圆选中底、无主色下划线；
 * - 搜索筛选轻胶囊 `selected` 语义、点击与 48dp 触控区；
 * - 搜索顶栏边界在静止、滚动和回顶时均可见；
 * - 宽屏（≥ 840dp）搜索主体最大宽 680dp 居中、749dp 保持全宽；
 * - `hipda/src/main` 源码扫描清零 `PrimaryTabRow` / `MineSegmentedTabs` 与 U10 范围内 `FilterChip`。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class U10TabsAndFiltersTest {

    private val roleTabMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test
    fun favoritesPane_highlighterTabs_roleTabSemanticsEqualWidthAndClickSwitch() = withAnimatorDurationScale(0f) {
        val authRepo = StaticAuthRepo(signedInAccount)
        val favRepo = StaticFavoriteRepo(
            favorites = listOf(FavoriteThreadItem("101", "收藏测试帖", "2026-11-26 08:30", "Discovery")),
            attentions = listOf(FavoriteThreadItem("201", "关注测试帖", "2026-11-26 09:00", "Geek Talks")),
        )
        val vm = FavoritesViewModel(favRepo, authRepo, idleGateway())

        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                FavoritesPane(vm, showBack = true, onBack = {}, onOpenThread = {}, onOpenLogin = {})
            }
        }
        waitForIdle()

        val tabs = onAllNodes(roleTabMatcher).fetchSemanticsNodes()
        assertEquals("收藏与关注必须渲染 2 个 Role.Tab 标签", 2, tabs.size)
        val min48Px = with(density) { 48.dp.toPx() }
        val expectedWidthPx = with(density) { 411.dp.toPx() }
        tabs.forEach { assertTrue("标签触控高必须 >= 48dp，实测 ${it.size.height}px", it.size.height >= min48Px - 1f) }
        assertEquals("收藏与关注标签必须等分宽度", tabs[0].size.width.toFloat(), tabs[1].size.width.toFloat(), 2f)
        assertEquals("双标签应铺满 411dp", expectedWidthPx, (tabs[0].size.width + tabs[1].size.width).toFloat(), 2f)

        val favTab = onNode(roleTabMatcher and hasText("收藏"))
        val attTab = onNode(roleTabMatcher and hasText("关注"))
        favTab.assertIsSelected()
        attTab.assertIsNotSelected()

        attTab.performClick()
        waitForIdle()
        assertEquals(FavoriteKind.ATTENTION, vm.uiState.value.selectedKind)
        attTab.assertIsSelected()
        favTab.assertIsNotSelected()

        favTab.performClick()
        waitForIdle()
        assertEquals(FavoriteKind.FAVORITE, vm.uiState.value.selectedKind)
        favTab.assertIsSelected()
        attTab.assertIsNotSelected()
        assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun myPostsPane_highlighterTabs_roleTabSemanticsEqualWidthCallbackAndSidebarHide() = withAnimatorDurationScale(0f) {
        val authRepo = StaticAuthRepo(signedInAccount)
        val searchRepo = StaticSearchRepo(
            threads = listOf(MyThreadItem("301", "我的主题帖", "2026-11-26", "Discovery")),
            replies = listOf(MyReplyItem("302", "8801", "我的回复帖", "回复预览", "2026-11-26", "Geek Talks")),
        )
        val vm = MyPostsViewModel(searchRepo, authRepo, idleGateway())
        val switched = mutableListOf<ShellSidebarEntry>()
        var isSidebar by mutableStateOf(false)

        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                MyPostsPane(
                    viewModel = vm,
                    entry = ShellSidebarEntry.MyThreads,
                    isSidebar = isSidebar,
                    showBack = true,
                    onBack = {},
                    onSelectMineEntry = switched::add,
                    onOpenThread = {},
                    onOpenLogin = {},
                )
            }
        }
        waitForIdle()

        val tabs = onAllNodes(roleTabMatcher).fetchSemanticsNodes()
        assertEquals("单栏我的帖子必须渲染 2 个 Role.Tab 标签", 2, tabs.size)
        val min48Px = with(density) { 48.dp.toPx() }
        val expectedWidthPx = with(density) { 411.dp.toPx() }
        tabs.forEach { assertTrue("标签触控高必须 >= 48dp", it.size.height >= min48Px - 1f) }
        assertEquals("主题与回复标签必须等分宽度", tabs[0].size.width.toFloat(), tabs[1].size.width.toFloat(), 2f)
        assertEquals("双标签应铺满 411dp", expectedWidthPx, (tabs[0].size.width + tabs[1].size.width).toFloat(), 2f)

        val threadsTab = onNode(roleTabMatcher and hasText("主题"))
        val repliesTab = onNode(roleTabMatcher and hasText("回复"))
        threadsTab.assertIsSelected()
        repliesTab.assertIsNotSelected()

        repliesTab.performClick()
        waitForIdle()
        assertEquals(listOf<ShellSidebarEntry>(ShellSidebarEntry.MyReplies), switched)
        repliesTab.assertIsSelected()
        threadsTab.assertIsNotSelected()

        threadsTab.performClick()
        waitForIdle()
        assertEquals(listOf<ShellSidebarEntry>(ShellSidebarEntry.MyReplies, ShellSidebarEntry.MyThreads), switched)
        threadsTab.assertIsSelected()
        repliesTab.assertIsNotSelected()

        // 侧栏态隐藏重复标签行
        isSidebar = true
        waitForIdle()
        onAllNodes(roleTabMatcher).assertCountEquals(0)
        assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun userProfile_highlighterTabs_roleTabSemanticsEqualWidthAndClickSwitch() = withAnimatorDurationScale(0f) {
        var selectedTab by mutableStateOf(UserProfileTab.Info)
        val callbacks = mutableListOf<UserProfileTab>()
        val parsed = parseProfileDetails("基本资料\n\n用户组: 初级会员\n")
        val threads = listOf(SearchItem("401", null, "TA 的帖子样本", null, "HiUser", "10000", null, "2026-11-26", "Discovery"))

        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                UserProfileScreenContent(
                    uiState = UserProfileUiState(
                        uid = "10000",
                        displayUsername = "HiUser",
                        selectedTab = selectedTab,
                        profileLoadState = HiLoadState.Content(parsed),
                        threadsLoadState = HiLoadState.Content(threads),
                        hasLoadedThreads = true,
                    ),
                    showBack = true,
                    onBack = {},
                    onSelectTab = {
                        callbacks += it
                        selectedTab = it
                    },
                    onRetryProfile = {},
                    onRetryThreads = {},
                    onLoadMoreThreads = {},
                    onOpenSms = {},
                    onToggleBlacklist = {},
                    onOpenThread = {},
                    onOpenLogin = {},
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
        waitForIdle()

        val tabs = onAllNodes(roleTabMatcher).fetchSemanticsNodes()
        assertEquals("用户资料页必须渲染 2 个 Role.Tab 标签", 2, tabs.size)
        val min48Px = with(density) { 48.dp.toPx() }
        val expectedWidthPx = with(density) { 411.dp.toPx() }
        tabs.forEach { assertTrue("标签触控高必须 >= 48dp", it.size.height >= min48Px - 1f) }
        assertEquals("资料与 TA 的帖子标签必须等分宽度", tabs[0].size.width.toFloat(), tabs[1].size.width.toFloat(), 2f)
        assertEquals("双标签应铺满 411dp", expectedWidthPx, (tabs[0].size.width + tabs[1].size.width).toFloat(), 2f)

        val infoTab = onNode(roleTabMatcher and hasText("资料"))
        val threadsTab = onNode(roleTabMatcher and hasText("TA 的帖子"))
        infoTab.assertIsSelected()
        threadsTab.assertIsNotSelected()

        threadsTab.performClick()
        waitForIdle()
        assertEquals(listOf(UserProfileTab.Threads), callbacks)
        threadsTab.assertIsSelected()
        infoTab.assertIsNotSelected()

        infoTab.performClick()
        waitForIdle()
        assertEquals(listOf(UserProfileTab.Threads, UserProfileTab.Info), callbacks)
        infoTab.assertIsSelected()
        threadsTab.assertIsNotSelected()
        assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun emojiPickerPanel_iconTabs_roleTabSemanticsClickSwitchAndNoPrimaryUnderline() = withAnimatorDurationScale(0f) {
        var primaryArgb = 0
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                primaryArgb = MaterialTheme.colorScheme.primary.toArgb()
                Box(Modifier.fillMaxSize()) {
                    EmojiPickerPanel(
                        host = QuickReplyEmojiPanelHost(280.dp, 891.dp, {}, {}, {}),
                        modifier = Modifier.height(280.dp),
                    )
                }
            }
        }
        waitForIdle()

        val tabs = onAllNodes(roleTabMatcher).fetchSemanticsNodes()
        assertEquals("表情面板必须渲染 3 个 Role.Tab 分类标签", 3, tabs.size)
        val min48Px = with(density) { 48.dp.toPx() }
        tabs.forEach {
            assertTrue("表情分类标签宽必须 >= 48dp", it.size.width >= min48Px - 1f)
            assertTrue("表情分类标签高必须 >= 48dp", it.size.height >= min48Px - 1f)
        }

        val defaultTab = onNode(roleTabMatcher and hasContentDescription("默认表情"))
        val monkeyTab = onNode(roleTabMatcher and hasContentDescription("酷猴表情"))
        val dumbTab = onNode(roleTabMatcher and hasContentDescription("呆呆表情"))

        defaultTab.assertIsSelected()
        monkeyTab.assertIsNotSelected()
        dumbTab.assertIsNotSelected()

        // 验证底部边缘无 Material primary 下划线像素
        fun countBottomEdgePrimaryPixels(tab: SemanticsNodeInteraction): Int {
            val bmp = tab.captureToImage().asAndroidBitmap()
            val pR = AndroidColor.red(primaryArgb)
            val pG = AndroidColor.green(primaryArgb)
            val pB = AndroidColor.blue(primaryArgb)
            val bottomBandStart = (bmp.height - with(density) { 8.dp.roundToPx() }).coerceAtLeast(0)
            var count = 0
            for (y in bottomBandStart until bmp.height) {
                for (x in 0 until bmp.width) {
                    val c = bmp.getPixel(x, y)
                    if (abs(AndroidColor.red(c) - pR) <= 18 &&
                        abs(AndroidColor.green(c) - pG) <= 18 &&
                        abs(AndroidColor.blue(c) - pB) <= 18
                    ) {
                        count++
                    }
                }
            }
            return count
        }

        assertEquals("默认表情标签底部不得绘制 primary 下划线", 0, countBottomEdgePrimaryPixels(defaultTab))

        monkeyTab.performClick()
        waitForIdle()
        monkeyTab.assertIsSelected()
        defaultTab.assertIsNotSelected()
        dumbTab.assertIsNotSelected()
        onNodeWithContentDescription("表情 {:2_41:}").assertIsDisplayed()
        assertEquals("酷猴表情标签底部不得绘制 primary 下划线", 0, countBottomEdgePrimaryPixels(monkeyTab))

        dumbTab.performClick()
        waitForIdle()
        dumbTab.assertIsSelected()
        monkeyTab.assertIsNotSelected()
        onNodeWithContentDescription("表情 {:3_57:}").assertIsDisplayed()
        assertEquals("呆呆表情标签底部不得绘制 primary 下划线", 0, countBottomEdgePrimaryPixels(dumbTab))
        assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun searchFilterCapsules_selectedSemanticsClickAndTouchTarget48dp() = withAnimatorDurationScale(0f) {
        val searchRepo = StaticSearchRepo(emptyList(), emptyList())
        val vm = SearchViewModel(searchRepo, StaticSettingsRepo(), StaticAuthRepo(signedInAccount), idleGateway())

        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                SearchPane(vm, showBack = false, onBack = null, onOpenThread = {}, onOpenForum = {}, onOpenUserProfile = { _, _ -> }, onOpenLogin = {}, searchFocusRequestToken = 0L, onConsumeSearchFocusRequest = { false })
            }
        }
        waitForIdle()

        val forumChip = onNodeWithText("全部版块")
        val titleTab = onNodeWithText("标题")
        val fullTextTab = onNodeWithText("全文")
        val filters = onNodeWithText("筛选")
        val minTouch = with(density) { 48.dp.toPx() } - 1f
        fun SemanticsNodeInteraction.assertTouchTarget() {
            val bounds = assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
            assertTrue("触控区域应至少 48 × 48dp", bounds.width >= minTouch && bounds.height >= minTouch)
        }
        listOf(forumChip, titleTab, fullTextTab, filters).forEach { it.assertTouchTarget() }
        titleTab.assertIsSelected()
        fullTextTab.assertIsNotSelected()
        filters.assertIsNotSelected()
        forumChip.assertIsNotSelected().performClick()
        waitForIdle()

        // 展开时入口与「全部版块」选项同名，按角色区分。
        val allForums = hasText("全部版块")
        onNode(allForums and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsSelected()
        onNode(allForums and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertIsSelected().assertTouchTarget()
        val discovery = onNodeWithText("Discovery")
        discovery.assertIsNotSelected().assertTouchTarget()
        discovery.performClick()
        waitForIdle()
        onNodeWithText("Discovery").assertIsDisplayed().assertIsSelected()

        fullTextTab.performClick()
        waitForIdle()
        titleTab.assertIsNotSelected()
        fullTextTab.assertIsSelected()
        assertGlassSurfaceCountAtMost(0)
    }

    @Test
    fun searchTopBarDivider_visibleBeforeAndAfterScroll() = withAnimatorDurationScale(0f) {
        var surfaceArgb = 0
        var surfaceContainerArgb = 0
        var outlineVariantArgb = 0
        var listState: LazyListState? = null
        val history = (1..25).map { "搜索滚顶底线测试词 $it" }

        setContent {
            val state = rememberLazyListState()
            listState = state
            HiTheme(themeMode = HiThemeMode.LIGHT, lightBackground = HiLightBackground.STANDARD, seed = HiColorPresets.Brand.toSeed()) {
                val cs = MaterialTheme.colorScheme
                surfaceArgb = cs.surface.toArgb()
                surfaceContainerArgb = cs.surfaceContainer.toArgb()
                outlineVariantArgb = cs.outlineVariant.toArgb()
                SearchScreenContent(
                    uiState = SearchUiState(recentHistory = history),
                    listState = state,
                )
            }
        }
        waitForIdle()

        fun blendedDividerArgb(): Int {
            val a = 0.5f
            val r = (AndroidColor.red(outlineVariantArgb) * a + AndroidColor.red(surfaceContainerArgb) * (1f - a)).toInt()
            val g = (AndroidColor.green(outlineVariantArgb) * a + AndroidColor.green(surfaceContainerArgb) * (1f - a)).toInt()
            val b = (AndroidColor.blue(outlineVariantArgb) * a + AndroidColor.blue(surfaceContainerArgb) * (1f - a)).toInt()
            return AndroidColor.rgb(r, g, b)
        }

        fun colorDist(c1: Int, c2: Int): Int =
            abs(AndroidColor.red(c1) - AndroidColor.red(c2)) +
                abs(AndroidColor.green(c1) - AndroidColor.green(c2)) +
                abs(AndroidColor.blue(c1) - AndroidColor.blue(c2))

        fun hasDividerLineBetweenFilterAndContent(): Boolean {
            val filterBottomPx = onNodeWithText("筛选").fetchSemanticsNode().boundsInRoot.bottom.toInt()
            val bmp = onRoot().captureToImage().asAndroidBitmap()
            val startX = (bmp.width * 0.60f).toInt()
            val endX = (bmp.width * 0.90f).toInt()
            val scanStartY = (filterBottomPx - 4).coerceAtLeast(0)
            val scanEndY = (filterBottomPx + with(density) { 12.dp.roundToPx() }).coerceAtMost(bmp.height - 1)
            val expectedDivider = blendedDividerArgb()
            for (y in scanStartY..scanEndY) {
                var matched = 0
                val total = (endX - startX).coerceAtLeast(1)
                for (x in startX until endX) {
                    val px = bmp.getPixel(x, y)
                    if (colorDist(px, expectedDivider) <= 24 &&
                        colorDist(px, surfaceArgb) > 20 &&
                        colorDist(px, surfaceContainerArgb) > 12
                    ) {
                        matched++
                    }
                }
                if (matched >= (total * 0.8f).toInt()) return true
            }
            return false
        }

        assertTrue("搜索页静止态顶部 0.5dp 底线必须可见", hasDividerLineBetweenFilterAndContent())

        val state = requireNotNull(listState)
        runOnIdle { state.requestScrollToItem(8, 24) }
        waitForIdle()
        assertTrue("搜索页滚动后顶部 0.5dp 底线必须可见", hasDividerLineBetweenFilterAndContent())

        runOnIdle { state.requestScrollToItem(0, 0) }
        waitForIdle()
        assertTrue("搜索页滚回顶部后底线应保持可见", hasDividerLineBetweenFilterAndContent())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun searchPane_wideScreen840dpAndAbove_centersBodyAtMax680dp_and749dpStaysFullWidth() = withAnimatorDurationScale(0f) {
        var containerWidth by mutableStateOf(1280.dp)
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = HiColorPresets.Brand.toSeed()) {
                Box(Modifier.requiredSize(containerWidth, 800.dp)) {
                    SearchScreenContent(
                        uiState = SearchUiState(recentHistory = listOf("宽屏限宽居中验证")),
                    )
                }
            }
        }
        waitForIdle()

        // 1280dp (>= 840dp)：搜索输入框与列表主体最大宽 680dp 并水平居中
        val input1280 = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).fetchSemanticsNode()
        val inputWidth1280Dp = with(density) { input1280.size.width.toDp().value }
        val inputLeft1280Dp = with(density) { input1280.boundsInRoot.left.toDp().value }
        val inputRightMargin1280Dp = 1280f - with(density) { input1280.boundsInRoot.right.toDp().value }
        assertTrue("1280dp 下搜索框宽应受 680dp 限制，实测 ${inputWidth1280Dp}dp", inputWidth1280Dp <= 680f - 30f)
        assertTrue("1280dp 下搜索框宽应接近 648dp(680-32)，实测 ${inputWidth1280Dp}dp", inputWidth1280Dp >= 640f)
        assertEquals("1280dp 下搜索主体应水平居中", inputLeft1280Dp, inputRightMargin1280Dp, 2f)

        val historyRow1280 = onNodeWithText("宽屏限宽居中验证").fetchSemanticsNode()
        val historyLeft1280Dp = with(density) { historyRow1280.boundsInRoot.left.toDp().value }
        assertTrue("1280dp 下历史列表也应跟随 680dp 居中，实测 left=${historyLeft1280Dp}dp", historyLeft1280Dp >= 300f)

        // 749dp (< 840dp)：不限宽 680dp，铺满 749dp（仅保留左右 16dp 内边距）
        containerWidth = 749.dp
        waitForIdle()
        val input749 = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).fetchSemanticsNode()
        val inputWidth749Dp = with(density) { input749.size.width.toDp().value }
        assertEquals("749dp (<840dp) 下搜索框应铺满 749-32=717dp", 717f, inputWidth749Dp, 4f)
    }

    @Test
    fun sourceScan_u10ScopeHasZeroPrimaryTabRowMineSegmentedTabsAndFilterChip() {
        val moduleDir = listOf(File("."), File("hipda")).first { File(it, "src/main/java").isDirectory }
        val mainJavaDir = File(moduleDir, "src/main/java")
        val ktFiles = mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }.toList()
        assertTrue("应扫描到 hipda/src/main/java 下的源码文件", ktFiles.isNotEmpty())

        val primaryTabRowHits = mutableListOf<String>()
        val segmentedTabsHits = mutableListOf<String>()
        val filterChipHitsOutsideU14 = mutableListOf<String>()
        val settingChips = listOf(
            "feature/settings/SettingsScreens.kt", "feature/common/OnlineFontLibrarySheet.kt", "feature/common/ReaderButtons.kt",
        )

        for (file in ktFiles) {
            val rel = file.relativeTo(moduleDir).invariantSeparatorsPath
            val text = file.readText()
            if (text.contains("PrimaryTabRow")) primaryTabRowHits += rel
            if (text.contains("MineSegmentedTabs")) segmentedTabsHits += rel
            // 字体分类和阅读按钮配置是设置项，允许多选筛选器；导航页签仍须使用统一分段。
            if (text.contains("FilterChip") && settingChips.none(rel::endsWith)) {
                filterChipHitsOutsideU14 += rel
            }
        }

        assertEquals("hipda/src/main 不得再出现 PrimaryTabRow", emptyList<String>(), primaryTabRowHits)
        assertEquals("hipda/src/main 不得再出现 MineSegmentedTabs", emptyList<String>(), segmentedTabsHits)
        assertEquals("U10 范围内 hipda/src/main 不得再出现 FilterChip", emptyList<String>(), filterChipHitsOutsideU14)
    }

    private val signedInAccount = SavedAccount("10000", "HiUser", "0".repeat(32), lastLoginAt = 1L)

    private fun idleGateway() = SiteAccessGateway(
        OkHttpClient(),
        ChallengeDetector(),
        ChallengeSolver { SolveResult.Cancelled },
    )

    private fun emptyMeta() = DiscuzPageMeta(
        session = DiscuzSessionInfo(true, "10000", "HiUser"),
        formhash = "fh",
        errorMessage = null,
        promptCounts = PromptCounts(0, 0),
    )

    private class StaticAuthRepo(account: SavedAccount?) : AuthRepository {
        override val currentAccount: StateFlow<SavedAccount?> = MutableStateFlow(account).asStateFlow()
        override val savedAccounts: StateFlow<List<SavedAccount>> = MutableStateFlow(listOfNotNull(account)).asStateFlow()
        override val authState: StateFlow<AuthState> = MutableStateFlow(
            if (account != null) AuthState.SignedIn(account) else AuthState.SignedOut,
        ).asStateFlow()
        override val sessionEpoch: Long = 1L
        override suspend fun login(username: String, passwordOrMd5: String, securityQuestionId: Int, securityAnswer: String) = LoginResult.Failure("offline")
        override suspend fun switchAccount(uid: String) = LoginResult.Failure("offline")
        override suspend fun logout() = Unit
        override suspend fun removeAccount(uid: String) = Unit
        override suspend fun trySilentRelogin(failedEpoch: Long, priority: AccessPriority) = SilentReloginResult.NotLoggedIn
    }

    private inner class StaticFavoriteRepo(
        private val favorites: List<FavoriteThreadItem>,
        private val attentions: List<FavoriteThreadItem>,
    ) : FavoriteRepository {
        override val favoriteTids: StateFlow<Set<String>> = MutableStateFlow(favorites.map { it.tid }.toSet()).asStateFlow()
        override val attentionTids: StateFlow<Set<String>> = MutableStateFlow(attentions.map { it.tid }.toSet()).asStateFlow()
        override fun isFavorite(tid: String): Boolean = tid in favoriteTids.value
        override fun isAttention(tid: String): Boolean = tid in attentionTids.value
        override suspend fun getList(kind: FavoriteKind, page: Int, priority: AccessPriority): FavoriteListResult =
            FavoriteListResult.Success(kind, page, FavoritesListPage(1, if (kind == FavoriteKind.FAVORITE) favorites else attentions, emptyMeta()))
        override suspend fun syncCache(kind: FavoriteKind, maxPages: Int, priority: AccessPriority): FavoriteSyncResult =
            FavoriteSyncResult.Success(kind, if (kind == FavoriteKind.FAVORITE) favoriteTids.value else attentionTids.value, 1, 1, 1L)
        override suspend fun add(kind: FavoriteKind, tid: String, priority: AccessPriority) = FavoriteMutationResult.Success(kind, tid, "ok")
        override suspend fun remove(kind: FavoriteKind, tid: String, priority: AccessPriority) = FavoriteMutationResult.Success(kind, tid, "ok")
        override suspend fun removeByForm(kind: FavoriteKind, tid: String, formhash: String, priority: AccessPriority) = FavoriteMutationResult.Success(kind, tid, "ok")
    }

    private inner class StaticSearchRepo(
        private val threads: List<MyThreadItem>,
        private val replies: List<MyReplyItem>,
    ) : SearchRepository {
        private val history = MutableStateFlow<List<String>>(emptyList())
        override val searchHistory: Flow<List<String>> = history
        override suspend fun search(query: String, author: String, forumId: Int?, fullText: Boolean, page: Int, searchId: String?, priority: AccessPriority, recordHistory: Boolean, sortOrder: net.jejer.hipda.data.search.SearchSortOrder, timeRange: net.jejer.hipda.data.search.SearchTimeRange, digestOnly: Boolean) =
            SearchResult.Success(1, fullText, SearchPage("sid", 1, emptyList(), emptyMeta()))
        override suspend fun getNewPosts(page: Int, searchId: String?, priority: AccessPriority, hours: Int) =
            SearchResult.Success(1, false, SearchPage("sid", 1, emptyList(), emptyMeta()))
        override suspend fun getMyThreads(page: Int, priority: AccessPriority) = MyThreadsResult.Success(page, MyThreadsPage(1, threads, emptyMeta(), true))
        override suspend fun getMyReplies(page: Int, priority: AccessPriority) = MyRepliesResult.Success(page, MyRepliesPage(1, replies, emptyMeta(), true))
        override suspend fun recordSearchHistory(query: String): List<String> = history.value
        override suspend fun removeSearchHistory(query: String): RemovedSearchHistoryEntry? = null
        override suspend fun restoreSearchHistory(query: String, index: Int): List<String> = history.value
        override suspend fun clearSearchHistory() { history.update { emptyList() } }
        override suspend fun resolveForumLink(rawInput: String): ResolvedForumLink? = ForumLinkResolver.resolve(rawInput)
    }

    private class StaticSettingsRepo : net.jejer.hipda.data.settings.FakeSettingsRepository()
}
