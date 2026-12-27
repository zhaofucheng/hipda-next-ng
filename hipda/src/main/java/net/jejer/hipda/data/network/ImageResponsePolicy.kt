package net.jejer.hipda.data.network

/** 错误页既不能作为图片缓存，也不能通过原图保存或分享。 */
internal fun isImageErrorType(contentType: String?): Boolean {
    val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return type.startsWith("text/") || type == "application/json" || type == "application/xhtml+xml"
}

/** 完整缓存和续传前缀遵循相同的响应存储限制。 */
internal fun allowsImageStorage(setCookie: String?, cacheControl: List<String>, vary: List<String>): Boolean {
    if (setCookie != null || vary.any { value -> value.split(',').any { it.trim() == "*" } }) return false
    return cacheControl.none { value ->
        value.split(',').any {
            val directive = it.substringBefore('=').trim()
            directive.equals("no-store", ignoreCase = true) || directive.equals("private", ignoreCase = true)
        }
    }
}
