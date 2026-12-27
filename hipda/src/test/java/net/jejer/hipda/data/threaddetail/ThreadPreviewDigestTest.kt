package net.jejer.hipda.data.threaddetail

import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzSessionInfo
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.TextFormat
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ThreadPreviewDigestTest {

    private fun makePage(tid: String, blocks: List<ContentBlock>): ThreadDetailPage = ThreadDetailPage(
        tid = tid,
        fid = 2,
        title = "测试帖 $tid",
        page = 1,
        lastPage = 1,
        floors = listOf(
            PostFloor(
                postId = "1001",
                floor = 1,
                page = 1,
                uid = "42",
                author = "tester",
                avatarUrl = null,
                timePost = "2026-01-01 12:00",
                isWarned = false,
                postStatus = null,
                signature = null,
                poll = null,
                blocks = blocks,
            ),
        ),
        postsPerPageEstimate = null,
        meta = DiscuzPageMeta(
            session = DiscuzSessionInfo(isLoggedIn = true, uid = "42", username = "tester"),
            formhash = "abc12345",
            errorMessage = null,
            promptCounts = PromptCounts(),
        ),
        hasPostList = true,
    )

    @Test
    fun extractThreadPreviewDigest_skipsSmallFontAndCapsThumbsAt3() {
        val page = makePage(
            tid = "9001",
            blocks = listOf(
                ContentBlock.Text(
                    listOf(
                        InlineSpan.Plain("第一段   正文内容", TextFormat()),
                        InlineSpan.Plain("本帖最后由某人编辑", TextFormat(smallFont = true)),
                        InlineSpan.LineBreak,
                        InlineSpan.Link("查看详情", "https://example.com", isSmallFont = false),
                    ),
                ),
                ContentBlock.Image("https://img.example.com/1.jpg", "https://img.example.com/1_thumb.jpg", 1024L),
                ContentBlock.Image("https://img.example.com/1.jpg", "https://img.example.com/1_thumb.jpg", 1024L), // dup
                ContentBlock.Image("https://img.example.com/2.jpg", null, 2048L),
                ContentBlock.Image("https://img.example.com/3.jpg", "https://img.example.com/3_thumb.jpg", 3072L),
                ContentBlock.Image("https://img.example.com/4.jpg", "https://img.example.com/4_thumb.jpg", 4096L), // capped
            ),
        )
        val digest = extractThreadPreviewDigest(page)
        assertNotNull(digest)
        assertEquals("9001", digest!!.tid)
        assertEquals("2026-01-01 12:00", digest.firstPostTime)
        assertEquals("第一段 正文内容 查看详情", digest.snippet)
        assertEquals(
            listOf(
                DigestThumbImage(
                    thumbUrl = "https://img.example.com/1_thumb.jpg",
                    fallbackUrl = "https://img.example.com/1.jpg",
                    viewerUrl = "https://img.example.com/1.jpg",
                    fileSizeBytes = 1024L,
                ),
                DigestThumbImage(
                    thumbUrl = "https://img.example.com/2.jpg",
                    fallbackUrl = null,
                    viewerUrl = "https://img.example.com/2.jpg",
                    fileSizeBytes = 2048L,
                ),
                DigestThumbImage(
                    thumbUrl = "https://img.example.com/3_thumb.jpg",
                    fallbackUrl = "https://img.example.com/3.jpg",
                    viewerUrl = "https://img.example.com/3.jpg",
                    fileSizeBytes = 3072L,
                ),
            ),
            digest.thumbImages,
        )
        assertEquals(
            listOf(
                "https://img.example.com/1.jpg",
                "https://img.example.com/2.jpg",
                "https://img.example.com/3.jpg",
                "https://img.example.com/4.jpg",
            ),
            extractDigestThumbImages(page.floors.first().blocks, Int.MAX_VALUE).map { it.viewerUrl },
        )
    }

    @Test
    fun extractThreadPreviewDigest_keepsFirstPostTimeWithoutRenderingEmptyPreview() {
        val page = makePage(tid = "9002", blocks = emptyList())
        val first = page.floors.single()
        val digest = requireNotNull(extractThreadPreviewDigest(page))
        assertEquals("2026-01-01 12:00", digest.firstPostTime)
        assertEquals(false, digest.hasPreview)
        assertNull(extractThreadPreviewDigest(page.copy(floors = listOf(first.copy(timePost = "")))))
        assertNull(extractThreadPreviewDigest(page.copy(floors = listOf(first.copy(floor = 2)))))
    }

    @Test
    fun extractThreadPreviewDigest_truncatesLongSnippetAt160Chars() {
        val longText = "中".repeat(220)
        val page = makePage(
            tid = "9003",
            blocks = listOf(ContentBlock.Text(listOf(InlineSpan.Plain(longText, TextFormat())))),
        )
        val digest = extractThreadPreviewDigest(page)
        assertNotNull(digest)
        assertEquals(161, digest!!.snippet.length) // 160 chars + '…'
        assertEquals('…', digest.snippet.last())
    }

    @Test
    fun extractDigestThumbImages_handlesIntMaxValueWithoutOom() {
        val blocks = listOf(
            ContentBlock.Image("https://img.example.com/1.jpg", "https://img.example.com/1_t.jpg", 1024L),
            ContentBlock.Image("https://img.example.com/1.jpg", "https://img.example.com/1_t.jpg", 1024L),
            ContentBlock.Image("https://img.example.com/2.jpg", "https://img.example.com/2_t.jpg", 2048L),
            ContentBlock.Image("https://img.example.com/3.jpg", null, 3072L),
            ContentBlock.Image("https://img.example.com/4.jpg", "https://img.example.com/4_t.jpg", 4096L),
        )
        val images = extractDigestThumbImages(blocks, maxCount = Int.MAX_VALUE)
        assertEquals(4, images.size)
        assertEquals(
            listOf(
                "https://img.example.com/1_t.jpg",
                "https://img.example.com/2_t.jpg",
                "https://img.example.com/3.jpg",
                "https://img.example.com/4_t.jpg",
            ),
            images.map { it.thumbUrl },
        )
    }
}
