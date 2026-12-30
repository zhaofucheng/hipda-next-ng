package net.jejer.hipda.parser.common

import org.jsoup.nodes.Element

/**
 * Discuz! URL、查询参数、头像路径与数字提取工具。
 * 纯 JVM、无副作用、不硬编码站点域名。
 */
object DiscuzUrlHelper {

    const val AVATAR_SUFFIX_MIDDLE = "_avatar_middle.jpg"
    internal fun isNewPmIcon(source: String): Boolean = source.trim()
        .substringBefore('?').substringBefore('#').substringAfterLast('/').equals("notice_newpm.gif", ignoreCase = true)
    private const val AVATAR_UID_PAD_LENGTH = 9

    /** 服务器配置既可指向站点根目录，也可包含论坛目录。 */
    fun forumBaseUrl(forumServer: String): String? {
        val server = forumServer.trim().trimEnd('/')
        if (server.isEmpty()) return null
        return if (server.endsWith("/forum", ignoreCase = true)) "$server/" else "$server/forum/"
    }

    fun avatarBaseUrl(forumServer: String): String? =
        forumBaseUrl(forumServer)?.let { "${it}uc_server/data/avatar/" }

    fun validateSearchId(raw: String): String? = raw.trim().takeIf { id ->
        id.isNotEmpty() && id.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' || it == '_' || it == '-' }
    }

    /**
     * 截取 `start` 与 `end` 之间的子串，语义对齐旧 `Utils.getMiddleString`：
     * - 未找到 `start` 返回空串；
     * - `end` 为空或未找到 `end` 时截取至末尾；
     * - 截取区间为空时返回空串。
     */
    fun middleString(source: String?, start: String, end: String = ""): String {
        if (source.isNullOrEmpty() || start.isEmpty()) return ""
        val startIndex = source.indexOf(start)
        if (startIndex == -1) return ""
        val contentStart = startIndex + start.length
        val endIndex = if (end.isEmpty()) {
            source.length
        } else {
            val found = source.indexOf(end, contentStart)
            if (found == -1) source.length else found
        }
        return if (endIndex <= contentStart) "" else source.substring(contentStart, endIndex)
    }

    /**
     * 从 URL 或查询串中按完整参数名提取非空值（忽略片段 `#...`，兼容 `&amp;` 与 `;` 分隔）。
     */
    fun extractQueryParam(url: String?, name: String): String? {
        if (url.isNullOrBlank() || name.isEmpty()) return null
        val withoutFragment = url.substringBefore('#')
        val query = if ('?' in withoutFragment) {
            withoutFragment.substringAfter('?')
        } else {
            withoutFragment
        }
        if (query.isEmpty()) return null
        val normalized = query.replace("&amp;", "&", ignoreCase = true)
        for (pair in normalized.split('&', ';')) {
            val eqIndex = pair.indexOf('=')
            if (eqIndex <= 0) continue
            val key = pair.substring(0, eqIndex).trim()
            if (key.equals(name, ignoreCase = true)) {
                val value = pair.substring(eqIndex + 1).trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    /**
     * 按 Discuz! UCenter 9 位补零规则计算中等头像相对路径，如 `"10000"` -> `"000/01/00/00_avatar_middle.jpg"`。
     * 非法或超长 UID 返回 `null`。
     */
    fun avatarRelativePathForUid(uid: String?): String? {
        val trimmed = uid?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > AVATAR_UID_PAD_LENGTH || !trimmed.all { it in '0'..'9' }) {
            return null
        }
        val padded = trimmed.padStart(AVATAR_UID_PAD_LENGTH, '0')
        return "${padded.substring(0, 3)}/${padded.substring(3, 5)}/${padded.substring(5, 7)}/${padded.substring(7, 9)}$AVATAR_SUFFIX_MIDDLE"
    }

    /**
     * 计算 UID 对应的头像地址：
     * - [avatarBaseUrl] 为空或 `null` 时返回相对路径（不硬编码服务器域名）；
     * - 提供 [avatarBaseUrl] 时自动规范化末尾 `/` 后拼接。
     */
    fun avatarUrlForUid(uid: String?, avatarBaseUrl: String? = null): String? {
        val relativePath = avatarRelativePathForUid(uid) ?: return null
        val base = avatarBaseUrl?.trim().orEmpty()
        if (base.isEmpty()) return relativePath
        return if (base.endsWith("/")) "$base$relativePath" else "$base/$relativePath"
    }

    /**
     * 规范化页面中的头像 URL：空串或包含 `noavatar` 时返回 `null`，并将 `small` 替换为 `middle`。
     */
    fun normalizeAvatarUrl(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.contains("noavatar", ignoreCase = true)) {
            return null
        }
        return trimmed.replace("small", "middle")
    }

    /** 正文 aimg_ 与编辑表单 image_ 指向同一个附件，CDN 文件名不含可靠的附件编号。 */
    internal fun imageAttachmentId(elementId: String): String? {
        val id = when {
            elementId.startsWith("aimg_") -> elementId.removePrefix("aimg_")
            elementId.startsWith("image_") -> elementId.removePrefix("image_")
            else -> return null
        }
        return id.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' } }
    }

    fun isValidId(id: String?): Boolean {
        val trimmed = id?.trim() ?: return false
        val value = trimmed.toIntOrNull() ?: return false
        return value > 0
    }

    fun parseIntOrZero(raw: String?): Int = raw?.trim()?.toIntOrNull() ?: 0

    fun extractFirstIntOrZero(raw: String?): Int {
        if (raw.isNullOrEmpty()) return 0
        var start = -1
        var end = raw.length
        for (i in raw.indices) {
            val ch = raw[i]
            if (ch in '0'..'9') {
                if (start == -1) start = i
            } else if (start != -1) {
                end = i
                break
            }
        }
        return if (start == -1) 0 else raw.substring(start, end).toIntOrNull() ?: 0
    }

    /** 校验并原样返回正整数 ID 字符串（拒绝前导/尾随非数字及 0 或负数）。 */
    fun parsePositiveNumericId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
        val numeric = trimmed.toLongOrNull() ?: return null
        return if (numeric > 0L) trimmed else null
    }
}

/** 只遍历到首个匹配节点，避免在每次读取字段时构造整个结果集。 */
fun Element.firstMatch(selector: String): Element? = selectFirst(selector)
