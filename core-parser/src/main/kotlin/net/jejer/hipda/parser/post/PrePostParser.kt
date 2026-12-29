package net.jejer.hipda.parser.post

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.Locale

/**
 * 发帖/回复/引用/编辑预取表单纯 JVM 解析器（对照旧 `PrePostAsyncTask.java:86-229`）。
 * 纯数值返回 `maxUploadFileSizeBytes`，不读写任何全局设置，也不修改调用方传入的 [Document] DOM。
 */
object PrePostParser {

    private const val DEFAULT_ERROR_MESSAGE = "页面解析错误"
    private const val MIN_UPLOAD_SIZE_BYTES = 1024

    fun parse(html: String, mode: PrePostMode): PrePostParseResult = parse(Jsoup.parse(html), mode)

    fun parse(doc: Document, mode: PrePostMode, meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc)): PrePostParseResult {
        // Search and reply forms may coexist with the editor. Never mix fields between forms.
        val editing = mode == PrePostMode.EDIT_POST
        val textarea = if (editing) {
            val candidates = doc.select("textarea[name=message], textarea#e_textarea")
            val editors = candidates.filter { field ->
                val form = field.closest("form")
                form != null && (form.id() == "postform" || form.attr("action").contains("action=edit", true))
            }
            (editors.ifEmpty { candidates }).singleOrNull()
                ?: return PrePostParseResult.Error(DiscuzCommonParser.parseErrorMessage(doc) ?: DEFAULT_ERROR_MESSAGE)
        } else doc.firstMatch("textarea")
        val target = if (editing) textarea?.closest("form") ?: doc else doc
        if (editing && target === doc && doc.selectFirst("form") != null) return PrePostParseResult.Error(DEFAULT_ERROR_MESSAGE)
        val formhash = if (editing) target.select("input[name=formhash],input#formhash")
            .map { it.attr("value").trim() }.distinct().singleOrNull()?.ifEmpty { null }
        else DiscuzCommonParser.parseFormhash(doc)
        if (formhash == null) {
            val errorMessage = DiscuzCommonParser.parseErrorMessage(doc)?.trim()?.ifEmpty { null }
                ?: DEFAULT_ERROR_MESSAGE
            return PrePostParseResult.Error(errorMessage)
        }

        val isReplyOrQuote = mode == PrePostMode.REPLY_POST || mode == PrePostMode.QUOTE_POST
        val text: String
        val quoteText: String
        if (textarea != null) {
            if (isReplyOrQuote) {
                text = ""
                quoteText = textarea.text()
            } else {
                text = if (editing) textarea.wholeText() else textarea.text()
                quoteText = ""
            }
        } else {
            text = ""
            quoteText = ""
        }

        val uid = parseUid(doc)
        val hash = target.firstMatch("input[name=hash]")?.attr("value")?.trim()?.ifEmpty { null }
        val subject = target.firstMatch("input[name=subject]")?.attr("value")
        val isDeletable = target.firstMatch("input#delete") != null
        val maxUploadFileSizeBytes = parseMaxUploadFileSizeBytes(doc)

        val noticeAuthor = if (isReplyOrQuote) doc.firstMatch("input[name=noticeauthor]")?.attr("value") else null
        val noticeAuthorMsg = if (isReplyOrQuote) doc.firstMatch("input[name=noticeauthormsg]")?.attr("value") else null
        val noticeTrimStr = if (isReplyOrQuote) doc.firstMatch("input[name=noticetrimstr]")?.attr("value") else null

        val (existingImages, existingAttachments) = parseExistingMedia(target)
        val (typeId, typeOptions) = parseTypeOptions(target)

        return PrePostParseResult.Success(
            PrePostInfo(
                formhash = formhash,
                uid = uid,
                hash = hash,
                subject = subject,
                text = text,
                quoteText = quoteText,
                isDeletable = isDeletable,
                maxUploadFileSizeBytes = maxUploadFileSizeBytes,
                noticeAuthor = noticeAuthor,
                noticeAuthorMsg = noticeAuthorMsg,
                noticeTrimStr = noticeTrimStr,
                existingImages = existingImages,
                imageSources = if (!editing) emptyMap() else buildMap {
                    for (img in target.select("img[id]")) {
                        val id = DiscuzUrlHelper.imageAttachmentId(img.id())
                            ?: img.id().substringAfterLast('_').takeIf { it in existingImages } ?: continue
                        // 仅补预览地址，不能把未使用图片或装饰图加入提交的附件列表。
                        val src = sequenceOf("zoomfile", "file", "data-original", "data-src", "src")
                            .map { img.attr(it).trim() }
                            .firstOrNull {
                                val path = it.substringBefore('?').substringBefore('#')
                                path.startsWith("attachments/") || path.contains("/attachments/") ||
                                    path.substringAfterLast('/') == "attachment.php"
                            }
                        if (src != null) put(id, src)
                    }
                },
                existingAttachments = existingAttachments,
                typeId = typeId,
                typeOptions = typeOptions,
                meta = meta,
                postTimeSeconds = target.firstMatch("input[name=posttime]")?.attr("value")?.trim()?.toLongOrNull()
                    ?.takeIf { it in 1..9_999_999_999L },
            ),
        )
    }

    private fun parseUid(doc: Document): String? {
        for (script in doc.select("script")) {
            val uid = DiscuzUrlHelper.middleString(script.data(), "discuz_uid = ", ",").trim()
            if (uid.isNotEmpty()) return uid
        }
        return doc.firstMatch("input[name=uid]")?.attr("value")?.trim()?.ifEmpty { null }
    }

    private fun parseMaxUploadFileSizeBytes(doc: Document): Int? {
        val uploadInfo = doc.firstMatch("div.uploadinfo")?.text() ?: return null
        if (!uploadInfo.contains("文件尺寸")) return null
        val sizeText = DiscuzUrlHelper.middleString(uploadInfo.uppercase(Locale.US), "小于", "B").trim()
        if (sizeText.length < 2) return null

        val numberPart = sizeText.substring(0, sizeText.length - 1).trim()
        val unit = sizeText.substring(sizeText.length - 1)
        val size = numberPart.toFloatOrNull() ?: return null
        if (size <= 0f) return null

        val bytes = when (unit) {
            "K" -> (size * 1024f).toInt()
            "M" -> (size * 1024f * 1024f).toInt()
            else -> return null
        }
        return bytes.takeIf { it > MIN_UPLOAD_SIZE_BYTES }
    }

    private fun parseExistingMedia(doc: org.jsoup.nodes.Element): Pair<List<String>, List<String>> {
        val images = LinkedHashSet<String>()
        val attachments = LinkedHashSet<String>()

        // 1. 未使用图片附件列表
        for (img in doc.select("div#unusedimgattachlist table.imglist img")) {
            val src = img.attr("src")
            val rawId = img.attr("id")
            if (src.contains("attachments/") && rawId.contains('_')) {
                val imgId = rawId.substringAfterLast('_')
                if (isAsciiDigits(imgId)) {
                    images.add(imgId)
                }
            }
        }

        // 2. 已上传图片列表
        for (img in doc.select("div.upfilelist img[id^=image_]")) {
            val imgId = img.attr("id").removePrefix("image_")
            if (isAsciiDigits(imgId)) {
                images.add(imgId)
            }
        }

        // 3. 附件区脚本链接（insertAttachimgTag / insertAttachTag）
        for (anchor in doc.select("div.upfilelist span a")) {
            val href = anchor.attr("href")
            val onclick = anchor.attr("onclick")
            if (!href.startsWith("javascript")) continue
            when {
                onclick.startsWith("insertAttachimgTag") -> {
                    val imgId = DiscuzUrlHelper.middleString(onclick, "insertAttachimgTag('", "'")
                    if (isAsciiDigits(imgId)) {
                        images.add(imgId)
                    }
                }
                onclick.startsWith("insertAttachTag") -> {
                    val attachId = DiscuzUrlHelper.middleString(onclick, "insertAttachTag('", "'")
                    if (isAsciiDigits(attachId)) {
                        attachments.add(attachId)
                    }
                }
            }
        }

        return images.toList() to attachments.toList()
    }

    private fun parseTypeOptions(doc: org.jsoup.nodes.Element): Pair<String?, Map<String, String>> {
        var selectedTypeId: String? = null
        val options = buildMap {
            for ((index, option) in doc.select("#typeid > option").withIndex()) {
                val value = option.`val`()
                put(value, option.text())
                if (index == 0 || isOptionSelected(option)) {
                    selectedTypeId = value
                }
            }
        }
        return selectedTypeId to options
    }

    private fun isOptionSelected(option: org.jsoup.nodes.Element): Boolean {
        if (!option.hasAttr("selected")) return false
        val attrVal = option.attr("selected").trim()
        return attrVal.isEmpty() || attrVal.equals("selected", ignoreCase = true)
    }

    private fun isAsciiDigits(value: String): Boolean =
        value.isNotEmpty() && value.all { it in '0'..'9' }
}
