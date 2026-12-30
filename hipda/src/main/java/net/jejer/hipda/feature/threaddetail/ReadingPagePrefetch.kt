package net.jejer.hipda.feature.threaddetail

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult

/** 仅由当前帖的主线程阅读会话持有。连续阅读和跳页共用在途请求，末页更快过期。 */
internal class ReadingPagePrefetch(
    private val scope: CoroutineScope,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private class Entry(val result: Deferred<ThreadDetailLoadResult>, val expires: TimeMark)

    private val pages = mutableMapOf<Int, Entry>()

    fun prepare(next: Int, last: Int?, load: suspend (Int) -> ThreadDetailLoadResult) {
        pages.keys.toList().forEach { page ->
            if (page != next && page != last) pages.remove(page)?.result?.cancel()
        }
        fun start(page: Int) {
            if (pages[page]?.expires?.hasNotPassedNow() == true) return
            pages.remove(page)?.result?.cancel()
            val expires = clock.markNow() + if (page == last) 30.seconds else 5.minutes
            pages[page] = Entry(scope.async { load(page) }, expires)
        }
        start(next)
        if (last != null && last != next) start(last)
    }

    /** 查找和导出可以共享已预读结果，无需消费读者稍后要用的缓存。 */
    suspend fun peek(page: Int): ThreadDetailLoadResult.Success? = read(page, consume = false, requireLast = false)

    suspend fun take(page: Int, requireLast: Boolean = false): ThreadDetailLoadResult.Success? =
        read(page, consume = true, requireLast = requireLast)

    private suspend fun read(page: Int, consume: Boolean, requireLast: Boolean): ThreadDetailLoadResult.Success? {
        val entry = pages[page] ?: return null
        if (entry.expires.hasPassedNow()) {
            pages.remove(page)?.result?.cancel()
            return null
        }
        val result = try {
            entry.result.await() as? ThreadDetailLoadResult.Success
        } catch (e: CancellationException) {
            // 预读被单独关闭时，前台仍可正常加载。前台自身被取消时不能补发请求。
            currentCoroutineContext().ensureActive()
            null
        }
        if (pages[page] !== entry) return null
        if (consume) pages.remove(page)
        return result?.takeIf {
            it.pageNumber == page && it.page.floors.isNotEmpty() && (!requireLast || !it.hasNextPage)
        }
    }

    fun clear() {
        val pending = pages.values.toList()
        pages.clear()
        pending.forEach { it.result.cancel() }
    }
}
