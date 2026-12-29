package net.jejer.hipda.data.user

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.LocalRemarks
import net.jejer.hipda.feature.common.PaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.Remarks
import net.jejer.hipda.feature.settings.RemarksScreen
import net.jejer.hipda.feature.threaddetail.PostFloorCard
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UserRemarkTest {
    @get:Rule val compose = createComposeRule()

    private val noOpSnackbar = object : PaneSnackbarController {
        override suspend fun show(
            message: String,
            target: PaneSnackbarTarget,
            actionLabel: String?,
            onAction: (() -> Unit)?,
        ) = Unit
    }

    @Test
    fun importKeepsOriginalIdentityAndRejectsInvalidFiles() = runTest {
        val row = UserRemark("345", "原名", "摄影爱好者", 19)
        val bytes = RemarkJson.encode(listOf(row))
        assertEquals(listOf(row), RemarkJson.readFrom(bytes.inputStream()).items)
        val invalid = listOf(
            RemarkJson.encode(listOf(row, row)),
            RemarkJson.encode(listOf(row.copy(uid = "0"))),
            RemarkJson.encode(listOf(row.copy(remark = " "))),
            RemarkJson.encode(listOf(row.copy(remark = "😀".repeat(25)))),
            ByteArray(RemarkJson.LIMIT + 1),
            """{"schemaVersion":2,"items":[]}""".encodeToByteArray(),
        )
        for (file in invalid) assertTrue(runCatching { RemarkJson.readFrom(ByteArrayInputStream(file)) }.isFailure)
        assertTrue(RemarkJson.validRemark("😀".repeat(24)))
    }

    @Test
    fun postFloorCard_showsRemarkOnNarrowWidthForOpAndRegularFloor() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = TestScope(StandardTestDispatcher())
        val remarksMap = mutableStateOf(
            mapOf(
                "345" to UserRemark("345", "原名甲", "摄影达人", 10L),
                "678" to UserRemark("678", "原名乙", "音频发烧友", 20L),
            ),
        )
        val controller = Remarks(UserRemarkStore(app), scope, noOpSnackbar, remarksMap, app.resources)
        val opFloor = ThreadDetailFloorItem(
            floor = PostFloor(
                postId = "1",
                floor = 1,
                page = 1,
                uid = " 345 ",
                author = "很长很长的原名甲用户",
                avatarUrl = null,
                timePost = "2026-12-29 09:00",
                isWarned = false,
                postStatus = null,
                signature = null,
                poll = null,
                blocks = emptyList(),
            ),
            isAuthorBlocked = false,
        )
        val replyFloor = opFloor.copy(
            floor = opFloor.floor.copy(
                postId = "2",
                floor = 2,
                uid = "678",
                author = "原名乙",
            ),
        )
        compose.setContent {
            HiTheme {
                CompositionLocalProvider(LocalRemarks provides controller) {
                    val listState = rememberLazyListState()
                    Box(Modifier.width(360.dp)) {
                        Column {
                            PostFloorCard(
                                item = opFloor,
                                isOp = true,
                                listState = listState,
                                onOpenImageViewer = {},
                                onAuthorClick = { _, _ -> },
                            )
                            PostFloorCard(
                                item = replyFloor,
                                isOp = false,
                                listState = listState,
                                onOpenImageViewer = {},
                                onAuthorClick = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("摄影达人").assertIsDisplayed()
        compose.onNodeWithText("音频发烧友").assertIsDisplayed()
        compose.onNodeWithText("原 ID：很长很长的原名甲用户").assertDoesNotExist()
        compose.onNodeWithText("摄影达人").performClick()
        compose.onNodeWithText("原 ID：很长很长的原名甲用户").assertIsDisplayed()
        compose.onNodeWithText("资料").assertIsDisplayed()
        compose.onNodeWithText("编辑").assertIsDisplayed()
    }

    @Test
    fun remarksScreen_insideSaveableStateHolderRestoresKeyword() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = TestScope(StandardTestDispatcher())
        val remarksMap = mutableStateOf(
            mapOf("345" to UserRemark("345", "原名甲", "摄影达人", 10L)),
        )
        val controller = Remarks(UserRemarkStore(app), scope, noOpSnackbar, remarksMap, app.resources)
        var showRemarks by mutableStateOf(true)
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            HiTheme {
                CompositionLocalProvider(LocalRemarks provides controller) {
                    if (showRemarks) {
                        holder.SaveableStateProvider("settings_detail:ForumAndPost") {
                            RemarksScreen(back = {}, padding = PaddingValues(0.dp), modifier = Modifier)
                        }
                    } else {
                        Box(Modifier.width(10.dp))
                    }
                }
            }
        }
        compose.onNodeWithText("搜索备注、原用户名或 UID").performTextInput("摄影")
        compose.waitForIdle()
        showRemarks = false
        compose.waitForIdle()
        showRemarks = true
        compose.waitForIdle()
        compose.onNodeWithText("摄影").assertIsDisplayed()
    }

    @Test
    fun remarksScreen_showsAvatarInitialAndOpensProfileOnClick() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = TestScope(StandardTestDispatcher())
        val remarksMap = mutableStateOf(
            mapOf("345" to UserRemark("345", "原名甲", "摄影达人", 10L)),
        )
        val controller = Remarks(UserRemarkStore(app), scope, noOpSnackbar, remarksMap, app.resources)
        var opened: Pair<String, String>? = null
        compose.setContent {
            HiTheme {
                CompositionLocalProvider(LocalRemarks provides controller) {
                    RemarksScreen(
                        back = {},
                        padding = PaddingValues(0.dp),
                        modifier = Modifier,
                        onOpenUserProfile = { uid, username -> opened = uid to username },
                    )
                }
            }
        }
        compose.onNodeWithTag("remark_avatar_345", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("摄影达人").assertIsDisplayed().performClick()
        assertEquals("345" to "原名甲", opened)
    }
}
