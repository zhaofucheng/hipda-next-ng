package net.jejer.hipda.data.network

import okhttp3.Response

private val strongTagPattern = Regex("\"[!#-~]*\"")

internal fun String.isStrongETag(): Boolean = strongTagPattern.matches(this)

internal fun Response.strongETag(): String? = headers.values("ETag").singleOrNull()?.takeIf { it.isStrongETag() }

internal fun Response.hasIdentityEncoding(): Boolean =
    headers.values("Content-Encoding").all { it.equals("identity", ignoreCase = true) }

/** 仅接受对单个 bytes=offset- 请求的完整、未编码尾段。资源身份和缓存策略由调用方判断。 */
internal fun Response.matchesHttpRange(offset: Long, total: Long, tag: String): Boolean =
    code == 206 && offset in 1L until total && strongETag() == tag && hasIdentityEncoding() &&
        headers.values("Content-Range").singleOrNull().equals("bytes $offset-${total - 1}/$total", ignoreCase = true) &&
        headers.values("Content-Length").size <= 1 && body.contentLength() == total - offset
