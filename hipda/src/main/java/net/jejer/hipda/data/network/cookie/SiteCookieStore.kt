package net.jejer.hipda.data.network.cookie

import java.util.Locale
import okhttp3.Cookie
import okhttp3.HttpUrl

/**
 * Encrypted, RFC 6265-compliant cookie store for the application-level network layer.
 *
 * Cookies are kept in memory for fast request reads and persisted asynchronously via encrypted
 * DataStore. Session cookies without an `Expires` or `Max-Age` attribute (`persistent == false`)
 * are also persisted across process restarts because the forum login cookies (`cdb_sid`,
 * `cdb_auth`) rely on them to remain signed in, matching legacy client behavior.
 */
interface SiteCookieStore {

    /** Warm encrypted state before the first synchronous OkHttp callback. */
    suspend fun prewarm() {}

    /** Returns non-expired cookies matching [url] via [Cookie.matches], longer paths first. */
    fun loadForRequest(url: HttpUrl): List<Cookie>

    /** Overwrites matching-host cookies by `(name, domain, path)`; expired cookies delete any matching entry. */
    fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>)

    /** Clears all stored cookies and flushes the empty state to disk. */
    suspend fun clear()

    /** Clears host-only and domain cookies matching [host] and flushes to disk. */
    suspend fun clearForHost(host: String)

    /** Flushes any pending asynchronous persistence writes to disk. */
    suspend fun flush() {}

    /** Returns a point-in-time list of all non-expired cookies for debugging and tests. */
    fun snapshot(): List<Cookie>
}

internal fun Cookie.matchesHost(canonicalHost: String): Boolean {
    val cookieDomain = domain.lowercase(Locale.ROOT)
    if (cookieDomain == canonicalHost) return true
    if (hostOnly) return false
    return canonicalHost.endsWith(".$cookieDomain") && !isIpAddress(canonicalHost)
}

internal fun isIpAddress(host: String): Boolean {
    if (host.contains(':')) return true
    val lastLabel = host.substringAfterLast('.')
    return lastLabel.isNotEmpty() && lastLabel.all(Char::isDigit)
}
