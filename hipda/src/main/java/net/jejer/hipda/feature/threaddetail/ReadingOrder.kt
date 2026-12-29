package net.jejer.hipda.feature.threaddetail

import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.parser.threaddetail.PostFloor

enum class ReadingOrder { Default, Latest, Author }

internal fun ThreadNavArgs.replyDelta(): Int {
    val previous = previousReplies?.takeIf { it >= 0 } ?: return 0
    return ((replyCountAtOpen ?: return 0) - previous).coerceAtLeast(0)
}

/** 原始页始终正序。仅在原始数据或模式改变时生成 UI 投影，独立首楼不属于连续页窗口。 */
internal fun displayLatest(floors: List<PostFloor>, first: PostFloor?): List<PostFloor> {
    val op = floors.firstOrNull { it.floor == 1 } ?: first
    return buildList(floors.size + 1) {
        if (op != null) add(op)
        for (index in floors.indices.reversed()) {
            val floor = floors[index]
            if (floor.floor != 1 && floor.postId != op?.postId) add(floor)
        }
    }
}

internal data class ReplyLanding(
    val page: ThreadDetailLoadResult.Success,
    val target: PostFloor,
    val approximate: Boolean,
)

/** 总量变化不能证明历史顺序。只验证候选和最多一个相邻页，无法核实则显示最近回复。 */
internal suspend fun ThreadDetailRepository.findNewReplies(
    tid: String,
    forumName: String?,
    total: Int,
    delta: Int,
    estimated: Boolean,
    current: ThreadDetailLoadResult.Success?,
    prefetch: ReadingPagePrefetch?,
): ReplyLanding? {
    if (delta !in 1..total || total >= Int.MAX_VALUE - 1) return null
    val candidate = total - delta + 2
    fun valid(page: ThreadDetailLoadResult.Success?) =
        page?.takeIf { it.tid == tid && it.pageNumber in 1..it.lastPage && it.page.floors.isNotEmpty() }
    suspend fun getPage(number: Int): ThreadDetailLoadResult.Success? {
        val cached = current?.takeIf { it.pageNumber == number } ?: prefetch?.peek(number)
        return valid(cached ?: loadPageFresh(
            tid, number, recordHistory = false, forumName = forumName, bypassCache = true,
        ) as? ThreadDetailLoadResult.Success)?.takeIf { it.pageNumber == number }
    }
    var tail = valid(current)?.takeIf { !it.hasNextPage && it.page.floors.last().floor >= total + 1 && !estimated }
    suspend fun last(): ThreadDetailLoadResult.Success? {
        tail?.let { return it }
        val cached = current?.lastPage?.let { prefetch?.peek(it) }
            ?.takeIf { !estimated && !it.hasNextPage && (it.page.floors.lastOrNull()?.floor ?: 0) >= total + 1 }
        tail = valid(cached ?: loadLastPage(tid, recordHistory = false, forumName = forumName)
            as? ThreadDetailLoadResult.Success)?.takeIf { !it.hasNextPage }
        return tail
    }
    val reference = if (estimated || current?.page?.postsPerPageEstimate == null) last() ?: return null else current
    val perPage = reference.page.postsPerPageEstimate?.takeIf { it > 0 }
    val pageNumber = perPage?.let { (candidate - 1) / it + 1 }
    val consistent = tail?.let { it.page.floors.last().floor == total + 1 } ?: true
    if (consistent) {
        var page = when {
            reference.page.floors.any { it.floor == candidate } -> reference
            pageNumber != null && pageNumber in 1..reference.lastPage -> getPage(pageNumber) ?: return null
            else -> last() ?: return null
        }
        val range = page.page.floors
        val neighbor = when {
            candidate < range.first().floor -> page.pageNumber - 1
            candidate > range.last().floor -> page.pageNumber + 1
            else -> null
        }
        if (neighbor != null && neighbor in 1..page.lastPage) page = getPage(neighbor) ?: return null
        val target = filterBlockedFloors(page.page.floors).firstOrNull { it.floor == candidate }
        if (target != null && (page.hasNextPage || page.page.floors.last().floor == total + 1)) {
            return ReplyLanding(page, target, false)
        }
    }
    val recent = last() ?: return null
    val target = filterBlockedFloors(recent.page.floors).firstOrNull { it.floor > 1 } ?: return null
    return ReplyLanding(recent, target, true)
}
