package net.jejer.hipda.ui.designsystem.feedback

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.network.ForumResponseState
import net.jejer.hipda.ui.designsystem.HiTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "zh-rCN")
class ForumResponseIndicatorTest {
    @Test
    fun compactAdaptsToWidthWithoutLosingValueOrClickAction() = runComposeUiTest {
        var width by mutableStateOf(160.dp)
        var clicks = 0
        setContent {
            HiTheme(animationsEnabled = false) {
                MaterialTheme(colorScheme = lightColorScheme(primary = Color.Cyan, onSurface = Color.Black)) {
                    ForumResponseContent(ForumResponseState.Measured(186, 3), Modifier.width(width)) { clicks++ }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText("186 ms 良好", useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(Color.Black, layouts.single().layoutInput.style.color)
        runOnIdle { width = 64.dp }
        onNodeWithText("186 ms").assertIsDisplayed()
        runOnIdle { width = 32.dp }
        onNodeWithText("186 ms").assertDoesNotExist()
        onNodeWithContentDescription("论坛响应，186 毫秒 良好").assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun eInkShowsAllGradesAndExactMillisecondsInDetails() = runComposeUiTest {
        var ms by mutableLongStateOf(300)
        setContent {
            HiTheme(eInkMode = true) {
                ForumResponseContent(ForumResponseState.Measured(ms, 5), Modifier.width(200.dp), null)
            }
        }
        onNodeWithText("论坛响应").assertHasNoClickAction()
        onNodeWithText("300 毫秒 良好").assertIsDisplayed()
        runOnIdle { ms = 301 }
        onNodeWithText("301 毫秒 一般").assertIsDisplayed()
        runOnIdle { ms = 800 }
        onNodeWithText("800 毫秒 一般").assertIsDisplayed()
        runOnIdle { ms = 801 }
        onNodeWithText("801 毫秒 较慢").assertIsDisplayed()
        onNodeWithText("最近 5 次访问", substring = true).assertIsDisplayed()
    }

    @Test
    fun idleProxyAndFailedProvideDistinctExplanations() = runComposeUiTest {
        var state by mutableStateOf<ForumResponseState>(ForumResponseState.Idle)
        setContent { HiTheme { ForumResponseContent(state, Modifier, null) } }
        onNodeWithText("暂无数据").assertIsDisplayed()
        runOnIdle { state = ForumResponseState.Proxy }
        onNodeWithText("使用 VPN 或代理时暂停统计。").assertIsDisplayed()
        runOnIdle { state = ForumResponseState.Failed }
        onNodeWithText("连接异常").assertIsDisplayed()
        onNodeWithText("近 2 分钟内连续两次访问论坛失败。").assertIsDisplayed()
    }
}
