package net.jejer.hipda.feature.threaddetail.export

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.lang.ref.WeakReference
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor

/** 多页导出拉取结果：保留成功抓取楼层并显式记录失败页码，防止静默缺页。 */
data class ThreadExportFetchResult(
    val floors: List<PostFloor>,
    val failedPages: List<Int> = emptyList(),
)

/**
 * 帖子结构化导出器（Markdown `.md` 与 Android 原生矢量 `PrintManager` PDF）：
 * - 零第三方重型 PDF 依赖（0 KB 额外 APK 体积）；
 * - HTML 打印输出全程严格转义并禁用脚本与外部危险协议。
 */
object ThreadExporter {

    const val MAX_FULL_EXPORT_PAGES: Int = 30
    const val SHARE_EXPORT_DIR_NAME: String = "exports"
    private const val MAX_RETAINED_SHARE_FILES: Int = 5
    private const val SHARE_FILE_MAX_AGE_MS: Long = 24L * 60L * 60L * 1000L
    private val UNSAFE_FILENAME_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val BACKTICK_RUN_REGEX = Regex("`+")

    /** 将待分享的 Markdown 写入 `cacheDir/exports/` 并清理过期历史文件（供 FileProvider 安全分享）。 */
    fun writeShareMarkdownFile(
        context: Context,
        fileName: String,
        markdown: String,
        nowMs: Long = System.currentTimeMillis(),
    ): File = writeShareMarkdownFile(
        cacheDir = context.cacheDir,
        fileName = fileName,
        markdown = markdown,
        nowMs = nowMs,
    )

    internal fun writeShareMarkdownFile(
        cacheDir: File,
        fileName: String,
        markdown: String,
        nowMs: Long = System.currentTimeMillis(),
    ): File {
        val dir = File(cacheDir, SHARE_EXPORT_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val safeName = fileName.replace(UNSAFE_FILENAME_CHARS, "_").ifBlank { "thread.md" }
        val target = File(dir, safeName)
        target.writeText(markdown, Charsets.UTF_8)
        val existing = dir.listFiles()?.filter { it.isFile && it != target }.orEmpty()
        val sortedNewestFirst = existing.sortedByDescending { it.lastModified() }
        sortedNewestFirst.forEachIndexed { index, file ->
            if (index >= MAX_RETAINED_SHARE_FILES - 1 || nowMs - file.lastModified() > SHARE_FILE_MAX_AGE_MS) {
                runCatching { file.delete() }
            }
        }
        return target
    }

    fun buildSafeExportFileName(tid: String, title: String, extension: String): String {
        val cleanTitle = title.trim()
            .replace(UNSAFE_FILENAME_CHARS, "_")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim('_', ' ', '.')
            .take(28)
            .ifEmpty { "thread" }
        val cleanTid = tid.trim().filter { it.isDigit() }.ifEmpty { "0" }
        return "HiPDA-$cleanTid-$cleanTitle.${extension.trimStart('.')}"
    }

    fun buildThreadCanonicalUrl(forumServer: String, tid: String): String {
        val cleanServer = forumServer.trim().ifEmpty { "https://www.4d4y.com" }
        return net.jejer.hipda.feature.threaddetail.interact.buildSafeForumEndpointUrl(
            cleanServer,
            "viewthread.php?tid=${tid.trim()}",
            preferHttps = false,
        ) ?: run {
            val base = cleanServer.trimEnd('/')
            val forumRoot = if (base.endsWith("/forum", ignoreCase = true)) base else "$base/forum"
            "$forumRoot/viewthread.php?tid=${tid.trim()}"
        }
    }

    fun formatMarkdown(
        title: String,
        tid: String,
        forumServer: String,
        floors: List<PostFloor>,
    ): String {
        val canonicalUrl = buildThreadCanonicalUrl(forumServer, tid)
        val sb = StringBuilder(floors.size * 256)
        sb.append("# ").append(title.ifBlank { "HiPDA #$tid" }).append("\n\n")
        sb.append("> 原帖链接：").append(canonicalUrl)
            .append("  \n> 导出楼层：共 ").append(floors.size).append(" 层\n\n")

        for (floor in floors) {
            val blocks = floor.blocks
            sb.append("---\n\n")
            sb.append("### ").append(floor.floor).append("楼 · ").append(floor.author)
            if (floor.timePost.isNotBlank()) {
                sb.append("  `").append(floor.timePost).append("`")
            }
            sb.append("\n\n")

            for (block in blocks) {
                when (block) {
                    is ContentBlock.Code -> {
                        val longestRun = BACKTICK_RUN_REGEX.findAll(block.text).maxOfOrNull { it.value.length } ?: 0
                        val fence = "`".repeat(maxOf(3, longestRun + 1))
                        sb.append(fence).append('\n').append(block.text).append('\n').append(fence).append("\n\n")
                    }
                    is ContentBlock.Quote -> {
                        if (block.authorAndTime.isNotBlank()) {
                            sb.append("> **").append(block.authorAndTime.trim()).append("**\n>\n")
                        }
                        block.contentText.trim().lines().forEach { line ->
                            sb.append("> ").append(line).append('\n')
                        }
                        sb.append('\n')
                    }
                    is ContentBlock.GoToFloor -> {
                        sb.append("*↩ ").append(block.label.trim()).append("*\n\n")
                    }
                    is ContentBlock.Text -> {
                        val md = formatSpansToMarkdown(block.spans).trim()
                        if (md.isNotEmpty()) {
                            sb.append(md).append("\n\n")
                        }
                    }
                    is ContentBlock.Image -> {
                        val url = SafeLinkPolicy.sanitizeHttpUrl(block.fullUrl)
                            ?: SafeLinkPolicy.sanitizeHttpUrl(block.thumbUrl)
                        if (url != null) {
                            sb.append("![图片](").append(url).append(")\n\n")
                        }
                    }
                    is ContentBlock.Attachment -> {
                        val url = SafeLinkPolicy.sanitizeHttpUrl(block.url)
                        if (url != null) {
                            sb.append("- [附件：").append(block.title).append("](").append(url).append(")\n\n")
                        } else {
                            sb.append("- 附件：").append(block.title).append("\n\n")
                        }
                    }
                    is ContentBlock.Notice -> {
                        sb.append("*").append(block.message.trim()).append("*\n\n")
                    }
                }
            }
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun formatPrintHtml(
        title: String,
        tid: String,
        forumServer: String,
        floors: List<PostFloor>,
    ): String {
        val canonicalUrl = buildThreadCanonicalUrl(forumServer, tid)
        val sb = StringBuilder(floors.size * 360)
        sb.append(
            """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="UTF-8">
            <title>${escapeHtml(title.ifBlank { "HiPDA #$tid" })}</title>
            <style>
              body { font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Noto Sans CJK SC", sans-serif; color: #111; line-height: 1.65; margin: 0; padding: 20px 26px; font-size: 14px; }
              h1 { font-size: 20px; line-height: 1.4; margin: 0 0 8px 0; color: #000; }
              .thread-meta { font-size: 12px; color: #666; margin-bottom: 18px; padding-bottom: 12px; border-bottom: 1.5px solid #222; word-break: break-all; }
              .floor { padding: 14px 0; border-bottom: 1px solid #e0e0e0; }
              .floor-hdr { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 8px; page-break-after: avoid; }
              .author { font-weight: 600; color: #111; font-size: 14px; }
              .meta { color: #666; font-size: 12px; margin-left: 8px; }
              .badge { font-size: 12px; color: #555; background: #f2f2f2; padding: 1px 7px; border-radius: 4px; }
              blockquote { margin: 8px 0 10px 0; padding: 8px 12px; background: #f7f8fa; border-left: 3px solid #33b6ea; color: #333; border-radius: 4px; page-break-inside: avoid; }
              .q-meta { font-size: 12px; color: #666; margin-bottom: 4px; }
              .reply-pill { display: inline-block; font-size: 12px; color: #0277bd; background: #e8f4fd; padding: 2px 8px; border-radius: 4px; margin-bottom: 6px; }
              p { margin: 6px 0; white-space: pre-wrap; word-wrap: break-word; }
              img { max-width: 100%; max-height: 520px; height: auto; border-radius: 6px; margin: 6px 0; page-break-inside: avoid; }
              a { color: #0277bd; text-decoration: underline; word-break: break-all; }
            </style>
            </head>
            <body>
            <h1>${escapeHtml(title.ifBlank { "HiPDA #$tid" })}</h1>
            <div class="thread-meta">原帖链接：${escapeHtml(canonicalUrl)} &nbsp;|&nbsp; 共导出 ${floors.size} 层</div>
            """.trimIndent(),
        )

        for (floor in floors) {
            val blocks = floor.blocks
            sb.append("<div class=\"floor\">")
            sb.append("<div class=\"floor-hdr\"><div><span class=\"author\">")
                .append(escapeHtml(floor.author))
                .append("</span>")
            if (floor.timePost.isNotBlank()) {
                sb.append("<span class=\"meta\">· ").append(escapeHtml(floor.timePost)).append("</span>")
            }
            sb.append("</div><span class=\"badge\">").append(floor.floor).append("楼</span></div>")

            for (block in blocks) {
                when (block) {
                    is ContentBlock.Code -> {
                        sb.append("<pre style='white-space:pre-wrap;overflow-wrap:anywhere'><code>")
                            .append(escapeHtml(block.text)).append("</code></pre>")
                    }
                    is ContentBlock.Quote -> {
                        sb.append("<blockquote>")
                        if (block.authorAndTime.isNotBlank()) {
                            sb.append("<div class=\"q-meta\">").append(escapeHtml(block.authorAndTime.trim())).append("</div>")
                        }
                        sb.append("<div>").append(escapeHtml(block.contentText.trim()).replace("\n", "<br>")).append("</div>")
                        sb.append("</blockquote>")
                    }
                    is ContentBlock.GoToFloor -> {
                        sb.append("<div><span class=\"reply-pill\">↩ ").append(escapeHtml(block.label.trim())).append("</span></div>")
                    }
                    is ContentBlock.Text -> {
                        val htmlText = formatSpansToHtml(block.spans).trim()
                        if (htmlText.isNotEmpty()) {
                            sb.append("<p>").append(htmlText).append("</p>")
                        }
                    }
                    is ContentBlock.Image -> {
                        val url = SafeLinkPolicy.sanitizeHttpUrl(block.thumbUrl)
                            ?: SafeLinkPolicy.sanitizeHttpUrl(block.fullUrl)
                        if (url != null) {
                            sb.append("<div><img src=\"").append(escapeHtml(url)).append("\" alt=\"图片\" /></div>")
                        }
                    }
                    is ContentBlock.Attachment -> {
                        val url = SafeLinkPolicy.sanitizeHttpUrl(block.url)
                        if (url != null) {
                            sb.append("<p>附件：<a href=\"").append(escapeHtml(url)).append("\">")
                                .append(escapeHtml(block.title)).append("</a></p>")
                        } else {
                            sb.append("<p>附件：").append(escapeHtml(block.title)).append("</p>")
                        }
                    }
                    is ContentBlock.Notice -> {
                        sb.append("<p><em>").append(escapeHtml(block.message.trim())).append("</em></p>")
                    }
                }
            }
            sb.append("</div>\n")
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private var activePrintWebViewRef: WeakReference<WebView>? = null
    private var activeLifecycleOwnerRef: WeakReference<LifecycleOwner>? = null
    private var activeLifecycleObserver: DefaultLifecycleObserver? = null

    private fun releaseActivePrintWebView() {
        val oldObserver = activeLifecycleObserver
        val oldOwner = activeLifecycleOwnerRef?.get()
        if (oldObserver != null && oldOwner != null) {
            runCatching { oldOwner.lifecycle.removeObserver(oldObserver) }
        }
        activeLifecycleObserver = null
        activeLifecycleOwnerRef = null
        activePrintWebViewRef?.get()?.let { oldWebView ->
            runCatching {
                oldWebView.stopLoading()
                oldWebView.destroy()
            }
        }
        activePrintWebViewRef = null
    }

    /**
     * 调用 Android 系统原生 `PrintManager` + `WebView.createPrintDocumentAdapter` 打印 / 另存为高清矢量 PDF。
     */
    fun printToSystemPdf(
        activity: Activity,
        jobName: String,
        html: String,
        forumServer: String = "https://www.4d4y.com",
    ): Boolean = runCatching {
        val printManager = activity.getSystemService(PrintManager::class.java) ?: return false
        releaseActivePrintWebView()
        val safeBaseUrl = forumServer.trim().trimEnd('/').ifEmpty { "https://www.4d4y.com" } + "/"
        val webView = WebView(activity).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadsImagesAutomatically = true
        }
        activePrintWebViewRef = WeakReference(webView)
        if (activity is ComponentActivity) {
            val observer = object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    if (activePrintWebViewRef?.get() === webView) {
                        releaseActivePrintWebView()
                    }
                }
            }
            activeLifecycleOwnerRef = WeakReference(activity)
            activeLifecycleObserver = observer
            activity.lifecycle.addObserver(observer)
        }
        webView.webViewClient = object : WebViewClient() {
            private var printed = false

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (activePrintWebViewRef?.get() === view) {
                    releaseActivePrintWebView()
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (printed || activity.isFinishing || activity.isDestroyed) return
                printed = true
                val delegate = view.createPrintDocumentAdapter(jobName)
                val adapter = object : PrintDocumentAdapter() {
                    override fun onStart() {
                        delegate.onStart()
                    }

                    override fun onLayout(
                        oldAttributes: PrintAttributes?,
                        newAttributes: PrintAttributes?,
                        cancellationSignal: CancellationSignal?,
                        callback: LayoutResultCallback?,
                        extras: Bundle?,
                    ) {
                        delegate.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras)
                    }

                    override fun onWrite(
                        pages: Array<out PageRange>?,
                        destination: ParcelFileDescriptor?,
                        cancellationSignal: CancellationSignal?,
                        callback: WriteResultCallback?,
                    ) {
                        delegate.onWrite(pages, destination, cancellationSignal, callback)
                    }

                    override fun onFinish() {
                        try {
                            delegate.onFinish()
                        } finally {
                            if (activePrintWebViewRef?.get() === view) {
                                releaseActivePrintWebView()
                            }
                        }
                    }
                }
                val attrs = PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()
                printManager.print(jobName, adapter, attrs)
            }
        }
        webView.loadDataWithBaseURL(safeBaseUrl, html, "text/html", "UTF-8", null)
        true
    }.getOrDefault(false)

    private fun formatSpansToMarkdown(spans: List<InlineSpan>): String = buildString {
        for (span in spans) {
            when (span) {
                is InlineSpan.Plain -> {
                    val t = span.text
                    when {
                        span.format.bold -> append("**").append(t).append("**")
                        span.format.italic -> append("*").append(t).append("*")
                        span.format.strikethrough -> append("~~").append(t).append("~~")
                        else -> append(t)
                    }
                }
                is InlineSpan.Link -> {
                    val safe = SafeLinkPolicy.sanitizeHttpUrl(span.url)
                    if (safe != null) {
                        append("[").append(span.label.ifBlank { safe }).append("](").append(safe).append(")")
                    } else {
                        append(span.label)
                    }
                }
                is InlineSpan.Email -> append(span.email)
                is InlineSpan.Emoji -> append("[").append(span.normalizedKey).append("]")
                is InlineSpan.SmallImage -> Unit
                InlineSpan.LineBreak -> append('\n')
            }
        }
    }

    private fun formatSpansToHtml(spans: List<InlineSpan>): String = buildString {
        for (span in spans) {
            when (span) {
                is InlineSpan.Plain -> {
                    var t = escapeHtml(span.text)
                    if (span.format.bold) t = "<strong>$t</strong>"
                    if (span.format.italic) t = "<em>$t</em>"
                    if (span.format.underline) t = "<u>$t</u>"
                    if (span.format.strikethrough) t = "<del>$t</del>"
                    append(t)
                }
                is InlineSpan.Link -> {
                    val safe = SafeLinkPolicy.sanitizeHttpUrl(span.url)
                    if (safe != null) {
                        append("<a href=\"").append(escapeHtml(safe)).append("\">")
                            .append(escapeHtml(span.label.ifBlank { safe })).append("</a>")
                    } else {
                        append(escapeHtml(span.label))
                    }
                }
                is InlineSpan.Email -> append(escapeHtml(span.email))
                is InlineSpan.Emoji -> append("[").append(escapeHtml(span.normalizedKey)).append("]")
                is InlineSpan.SmallImage -> Unit
                InlineSpan.LineBreak -> append("<br>")
            }
        }
    }

    internal fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
