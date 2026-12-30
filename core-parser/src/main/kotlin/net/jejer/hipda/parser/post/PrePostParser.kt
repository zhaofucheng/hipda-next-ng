package net.jejer.hipda.parser.post

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * 发帖/回复/引用/编辑预取表单纯 JVM 解析器（对照旧 `PrePostAsyncTask.java:86-229`）。
 * 纯数值返回 `maxUploadFileSizeBytes`，不读写任何全局设置，也不修改调用方传入的 [Document] DOM。
 */
object PrePostParser {

    private const val DEFAULT_ERROR_MESSAGE = "页面解析错误"
    private const val MIN_UPLOAD_SIZE_BYTES = 1024

    fun parse(html: String, mode: PrePostMode): PrePostParseResult = parse(Jsoup.parse(html), mode)

    fun parse(
        doc: Document,
        mode: PrePostMode,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
        expectedTid: String? = null,
        expectedPid: String? = null,
    ): PrePostParseResult {
        fun invalidForm() = PrePostParseResult.Error(DiscuzCommonParser.parseErrorMessage(doc) ?: DEFAULT_ERROR_MESSAGE)
        val editing = mode == PrePostMode.EDIT_POST
        // A page can also contain a search form, a quick reply and several upload forms.
        val forms = doc.select("form#postform")
        val target = when {
            forms.isNotEmpty() -> forms.singleOrNull() ?: return invalidForm()
            else -> {
                val editors = doc.select("textarea[name=message], textarea#e_textarea")
                if (editors.size > 1) return invalidForm()
                editors.firstOrNull()?.closest("form") ?: doc.select("form").singleOrNull()
                    ?: doc.takeIf { it.selectFirst("form") == null } ?: return invalidForm()
            }
        }
        val fields = target.select("textarea[name=message], textarea#e_textarea")
        val textarea = fields.singleOrNull()
        if (fields.size > 1 || editing && textarea == null) return invalidForm()
        if (editing && (!target.matchesPostField("action", "edit") ||
                !target.matchesPostField("tid", expectedTid) || !target.matchesPostField("pid", expectedPid))
        ) {
            return PrePostParseResult.Error("编辑表单与当前帖子不符，请重新打开")
        }
        val formhash = target.uniqueInput("input[name=formhash], input#formhash") ?: return invalidForm()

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

        // Never substitute the ordinary file token for an absent or ambiguous image token.
        val imageForms = doc.select("form#imgattachform")
        val upload = if (imageForms.isEmpty() && doc.selectFirst("form#attachform") == null) target
        else imageForms.singleOrNull()
        val uid = if (upload == target && target.selectFirst("input[name=uid]") == null) parseUid(doc)
        else upload?.uniqueInput("input[name=uid]")
        val hash = if (uid == null) null else upload?.uniqueInput("input[name=hash]")
        val subject = target.firstMatch("input[name=subject]")?.attr("value")
        val isDeletable = target.firstMatch("input#delete") != null
        val maxUploadFileSizeBytes = parseMaxUploadFileSizeBytes(doc)

        val noticeAuthor = if (isReplyOrQuote) target.firstMatch("input[name=noticeauthor]")?.attr("value") else null
        val noticeAuthorMsg = if (isReplyOrQuote) target.firstMatch("input[name=noticeauthormsg]")?.attr("value") else null
        val noticeTrimStr = if (isReplyOrQuote) target.firstMatch("input[name=noticetrimstr]")?.attr("value") else null

        val media = doc.select("#e_imgattachlist, #e_attachlist").toMutableSet()
        media.addAll(target.select(".upfilelist"))
        val (existingImages, existingAttachments, attachmentNames) = parseExistingMedia(media)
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
                    val previews = target.select("img[id]").toMutableSet()
                    for (root in media) previews.addAll(root.select("img[id]"))
                    for (img in previews) {
                        if (img.closest(UNUSED_POOL) != null) continue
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
                attachmentNames = attachmentNames,
                typeId = typeId,
                typeOptions = typeOptions,
                useSignature = target.selectFirst("input[name=usesig]")?.hasAttr("checked"),
                meta = meta,
                postTimeSeconds = target.firstMatch("input[name=posttime]")?.attr("value")?.trim()?.toLongOrNull()
                    ?.takeIf { it in 1..9_999_999_999L },
            ),
        )
    }

    private fun Element.uniqueInput(selector: String): String? =
        select(selector).map { it.attr("value").trim() }.distinct().singleOrNull()?.ifEmpty { null }

    private fun Element.matchesPostField(key: String, expected: String?): Boolean {
        if (expected == null) return true
        val id = DiscuzUrlHelper.extractQueryParam(attr("action"), key)
        return (id == null || id == expected) && select("input[name=$key]").all { it.`val`() == expected }
    }

    private fun parseUid(doc: Document): String? {
        for (script in doc.select("script")) {
            val uid = DiscuzUrlHelper.middleString(script.data(), "discuz_uid = ", ",").trim()
            if (uid.isNotEmpty()) return uid
        }
        return null
    }

    private fun parseMaxUploadFileSizeBytes(doc: Document): Int? {
        val uploadInfo = (doc.firstMatch("#e_cmd_image_menu div.uploadinfo") ?: doc.firstMatch("div.uploadinfo"))?.text() ?: return null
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

    private const val UNUSED_POOL = "#unusedimgattachlist, #unusedattachlist"

    private data class Media(val images: List<String>, val files: List<String>, val names: Map<String, String>)

    private fun parseExistingMedia(roots: Set<Element>): Media {
        val images = LinkedHashSet<String>()
        val attachments = LinkedHashSet<String>()
        val names = mutableMapOf<String, String>()
        for (root in roots) {
            for (img in root.select("img[id^=image_]")) {
                if (img.closest(UNUSED_POOL) != null) continue
                img.id().removePrefix("image_").takeIf(::isAsciiDigits)?.let(images::add)
            }
            for (anchor in root.select("a[onclick]")) {
                if (anchor.closest(UNUSED_POOL) != null) continue
                val onclick = anchor.attr("onclick").trim()
                val ids = when {
                    onclick.startsWith("insertAttachimgTag(") -> images
                    onclick.startsWith("insertAttachTag(") -> attachments
                    else -> continue
                }
                val id = onclick.substringAfter('(').substringBefore(')').trim().trim('\'', '"')
                    .takeIf(::isAsciiDigits) ?: continue
                ids.add(id)
                if (ids === attachments) {
                    val label = anchor.text().trim()
                    if (label.length in 3..128 && label.substringAfterLast('.', "").length in 1..10) {
                        names.putIfAbsent(id, label)
                    }
                }
            }
        }
        attachments.removeAll(images)
        return Media(images.toList(), attachments.toList(), names.filterKeys { it in attachments })
    }

    private fun parseTypeOptions(doc: Element): Pair<String?, Map<String, String>> {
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
