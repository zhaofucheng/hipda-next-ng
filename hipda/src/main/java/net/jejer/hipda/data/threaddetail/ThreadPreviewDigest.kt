package net.jejer.hipda.data.threaddetail

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import net.jejer.hipda.data.threadlist.withAbsoluteDate
import net.jejer.hipda.feature.threaddetail.media.sanitizeImageUrl
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage

/** 摘要与长按速览共用的缩略图模型（保留原图兜底与看大图地址）。 */
@Immutable
data class DigestThumbImage(
    val thumbUrl: String,
    val fallbackUrl: String?,
    val viewerUrl: String,
    val hasThumbnail: Boolean = thumbUrl != viewerUrl,
    val fileSizeBytes: Long = 0L,
)

/** 帖子首页轻量摘要（由预取缓存直接派生，供列表页展开预览与长按速览复用）。 */
@Immutable
data class ThreadPreviewDigest(
    val tid: String,
    val snippet: String,
    val thumbImages: List<DigestThumbImage>,
    val firstPostTime: String? = null,
) {
    val hasPreview: Boolean get() = snippet.isNotEmpty() || thumbImages.isNotEmpty()
}

private const val MAX_DIGEST_SNIPPET_CHARS = 160
const val MAX_DIGEST_THUMBS = 3
private val MULTI_WHITESPACE_REGEX = Regex("\\s+")

/** 共用行内富文本转纯文本提取器（跳过小字附加信息，保留换行）。 */
fun extractPlainTextFromSpans(spans: List<InlineSpan>): String = buildString {
    for (span in spans) {
        when (span) {
            is InlineSpan.Plain -> if (!span.format.smallFont) append(span.text)
            is InlineSpan.Link -> if (!span.isSmallFont) append(span.label)
            is InlineSpan.Email -> append(span.email)
            InlineSpan.LineBreak -> append('\n')
            else -> Unit
        }
    }
}.trim()

/** 从楼层内容块中提取前 [maxCount] 张合法缩略图（优先轻量 `thumbUrl`，保留 `fullUrl` 兜底与看大图地址，按 `thumbUrl` 去重）。 */
fun extractDigestThumbImages(
    blocks: List<ContentBlock>,
    maxCount: Int = MAX_DIGEST_THUMBS,
): List<DigestThumbImage> {
    if (maxCount <= 0 || blocks.isEmpty()) return emptyList()
    val initialCap = minOf(maxCount, blocks.size).coerceAtMost(16)
    val result = ArrayList<DigestThumbImage>(initialCap)
    val seenThumbs = HashSet<String>(initialCap)
    for (block in blocks) {
        if (block !is ContentBlock.Image) continue
        val safeThumb = sanitizeImageUrl(block.thumbUrl)
        val safeFull = sanitizeImageUrl(block.fullUrl)
        val primary = safeThumb ?: safeFull ?: continue
        if (!seenThumbs.add(primary)) continue
        val viewer = safeFull ?: safeThumb ?: primary
        val fallback = safeFull?.takeIf { it != primary }
        result.add(
            DigestThumbImage(
                thumbUrl = primary,
                fallbackUrl = fallback,
                viewerUrl = viewer,
                hasThumbnail = safeThumb != null,
                fileSizeBytes = block.fileSizeBytes.coerceAtLeast(0L),
            ),
        )
        if (result.size >= maxCount) break
    }
    return result
}

/** 纯函数提取帖子第 1 楼文本摘要（≤160 字）与前 3 张合法缩略图。 */
fun extractThreadPreviewDigest(page: ThreadDetailPage): ThreadPreviewDigest? {
    val tid = page.tid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val firstFloor = page.floors.firstOrNull { it.floor == 1 } ?: return null
    val snippetBuilder = StringBuilder()

    for (block in firstFloor.blocks) {
        if (block is ContentBlock.Text && snippetBuilder.length < MAX_DIGEST_SNIPPET_CHARS) {
            val plain = extractPlainTextFromSpans(block.spans)
                .replace(MULTI_WHITESPACE_REGEX, " ")
                .trim()
            if (plain.isNotEmpty()) {
                if (snippetBuilder.isNotEmpty()) snippetBuilder.append(' ')
                snippetBuilder.append(plain)
            }
        }
    }

    val thumbImages = extractDigestThumbImages(firstFloor.blocks, MAX_DIGEST_THUMBS)
    val rawSnippet = snippetBuilder.toString().trim()
    val finalSnippet = if (rawSnippet.length > MAX_DIGEST_SNIPPET_CHARS) {
        rawSnippet.take(MAX_DIGEST_SNIPPET_CHARS).trimEnd() + "…"
    } else {
        rawSnippet
    }
    return ThreadPreviewDigest(
        tid = tid,
        snippet = finalSnippet,
        thumbImages = thumbImages,
        firstPostTime = firstFloor.timePost.takeIf(String::isNotBlank)?.withAbsoluteDate(LocalDate.now()),
    ).takeIf { it.hasPreview || it.firstPostTime != null }
}
