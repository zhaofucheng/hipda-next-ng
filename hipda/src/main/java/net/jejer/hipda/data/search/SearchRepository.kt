package net.jejer.hipda.data.search

import kotlinx.coroutines.flow.Flow
import net.jejer.hipda.data.network.access.AccessPriority

internal val NewPostHours = listOf(1, 4, 8, 24)

/** Forum search, time-filtered new posts, personal posts and replies, link resolution and history. */
interface SearchRepository {

    /** Reactive list of recent search queries ordered newest-first. */
    val searchHistory: Flow<List<String>>

    /**
     * Searches forum posts by title or full text (`search.php`) with GBK URL encoding for
     * [query] and [author]. Returns an empty [SearchResult.Success] (rather than an error) when
     * Discuz! reports zero matching results, and [SearchError.SiteError] for real site errors
     * such as search cooldown rate limits.
     */
    suspend fun search(
        query: String = "",
        author: String = "",
        forumId: Int? = null,
        fullText: Boolean = false,
        page: Int = 1,
        searchId: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
        recordHistory: Boolean = true,
        sortOrder: SearchSortOrder = SearchSortOrder.LAST_POST,
        timeRange: SearchTimeRange = SearchTimeRange.ALL,
        digestOnly: Boolean = false,
    ): SearchResult

    /**
     * Loads new posts for [hours]. Subsequent pages reuse the server-issued [searchId].
     */
    suspend fun getNewPosts(
        page: Int = 1,
        searchId: String? = null,
        priority: AccessPriority = AccessPriority.UserBlocking,
        hours: Int = 24,
    ): SearchResult

    /** Loads "我的帖子" (`my.php?item=threads&page={page}`, requires authentication). */
    suspend fun getMyThreads(
        page: Int = 1,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): MyThreadsResult

    /** Loads "我的回复" (`my.php?item=posts&page={page}`, requires authentication). */
    suspend fun getMyReplies(
        page: Int = 1,
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): MyRepliesResult

    /** Explicitly records a query into [searchHistory]. */
    suspend fun recordSearchHistory(query: String): List<String>

    /** Removes [query] from [searchHistory] and returns its original index for Snackbar Undo. */
    suspend fun removeSearchHistory(query: String): RemovedSearchHistoryEntry?

    /** Restores a previously removed [query] at [index]. */
    suspend fun restoreSearchHistory(query: String, index: Int): List<String>

    /** Clears all entries from [searchHistory]. */
    suspend fun clearSearchHistory()

    /** Resolves [rawInput] as an in-site forum link against the currently configured `forumServer`. */
    suspend fun resolveForumLink(rawInput: String): ResolvedForumLink?
}
