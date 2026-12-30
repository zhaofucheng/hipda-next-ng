package net.jejer.hipda.data.search

import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.auth.isGuestAuthRequiredMessage
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.toGbkSafe
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.search.SearchParser
import net.jejer.hipda.parser.simplelist.SimpleListParser

@Singleton
class DefaultSearchRepository @Inject constructor(
    private val forumHttpClient: ForumHttpClient,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val searchHistoryStore: SearchHistoryStore,
) : SearchRepository {

    override val searchHistory: Flow<List<String>>
        get() = searchHistoryStore.history

    override suspend fun search(
        query: String,
        author: String,
        forumId: Int?,
        fullText: Boolean,
        page: Int,
        searchId: String?,
        priority: AccessPriority,
        recordHistory: Boolean,
        sortOrder: SearchSortOrder,
        timeRange: SearchTimeRange,
        digestOnly: Boolean,
    ): SearchResult {
        if (page < 1) {
            return SearchError.InvalidInput("页码必须大于等于 1")
        }
        if (forumId != null && forumId <= 0) {
            return SearchError.InvalidInput("版块 ID 无效")
        }
        val normalizedSearchId = if (searchId.isNullOrBlank()) {
            null
        } else {
            DiscuzUrlHelper.validateSearchId(searchId)
                ?: return SearchError.InvalidInput("搜索标识无效")
        }

        val trimmedQuery = query.trim()
        val trimmedAuthor = author.trim()
        if (normalizedSearchId == null && trimmedQuery.isEmpty() && trimmedAuthor.isEmpty()) {
            return SearchError.InvalidInput("请输入搜索关键词或作者")
        }

        val relativePath = buildSearchPath(
            query = trimmedQuery,
            author = trimmedAuthor,
            forumId = forumId,
            fullText = fullText,
            page = page,
            searchId = normalizedSearchId,
            sortOrder = sortOrder,
            timeRange = timeRange,
            digestOnly = digestOnly,
        )

        val result = executeSearchRequest(
            relativePath = relativePath,
            page = page,
            fullText = fullText,
            priority = priority,
            defaultErrorMessage = "搜索失败",
        )

        if (result is SearchResult.Success &&
            recordHistory &&
            page == 1 &&
            normalizedSearchId == null &&
            trimmedQuery.isNotEmpty()
        ) {
            try {
                searchHistoryStore.record(trimmedQuery)
            } catch (_: IOException) {
                // Best-effort local history persistence: never fail a completed search on disk I/O error.
            }
        }
        return result
    }

    override suspend fun getNewPosts(
        page: Int,
        searchId: String?,
        priority: AccessPriority,
        hours: Int,
    ): SearchResult {
        if (hours !in NewPostHours) return SearchError.InvalidInput("新帖时间范围无效")
        if (page < 1) {
            return SearchError.InvalidInput("页码必须大于等于 1")
        }
        val normalizedSearchId = if (searchId.isNullOrBlank()) {
            null
        } else {
            DiscuzUrlHelper.validateSearchId(searchId)
                ?: return SearchError.InvalidInput("搜索标识无效")
        }

        val relativePath = buildNewPostsPath(
            hours = hours,
            page = page,
            searchId = normalizedSearchId,
        )

        return executeSearchRequest(
            relativePath = relativePath,
            page = page,
            fullText = false,
            priority = priority,
            defaultErrorMessage = "加载新帖失败",
        )
    }

    override suspend fun getMyThreads(
        page: Int,
        priority: AccessPriority,
    ): MyThreadsResult {
        if (page < 1) {
            return SearchError.InvalidInput("页码必须大于等于 1")
        }
        val response = try {
            forumHttpClient.getHtml(
                relativePath = "$MY_THREADS_PATH_PREFIX$page",
                priority = priority,
                requireAuth = true,
            )
        } catch (e: IOException) {
            return mapSearchIoException(e)
        }

        val parsed = response.parseDocument(SimpleListParser::parseMyThreads)
        val siteError = parsed.meta.errorMessage
        if (siteError != null) {
            val trimmedError = siteError.trim()
            if (!isEmptySearchMessage(trimmedError)) {
                return SearchError.SiteError(trimmedError.ifEmpty { "加载我的帖子失败" })
            }
            return MyThreadsResult.Success(
                page = page,
                threadsPage = parsed.copy(items = emptyList()),
            )
        }

        if (!parsed.hasTable && !hasEmptyListMarker(response.html)) {
            return SearchError.InvalidPage("我的帖子页面解析失败")
        }

        return MyThreadsResult.Success(
            page = page,
            threadsPage = parsed,
        )
    }

    override suspend fun getMyReplies(
        page: Int,
        priority: AccessPriority,
    ): MyRepliesResult {
        if (page < 1) {
            return SearchError.InvalidInput("页码必须大于等于 1")
        }
        val response = try {
            forumHttpClient.getHtml(
                relativePath = "$MY_REPLIES_PATH_PREFIX$page",
                priority = priority,
                requireAuth = true,
            )
        } catch (e: IOException) {
            return mapSearchIoException(e)
        }

        val parsed = response.parseDocument(SimpleListParser::parseMyReplies)
        val siteError = parsed.meta.errorMessage
        if (siteError != null) {
            val trimmedError = siteError.trim()
            if (!isEmptySearchMessage(trimmedError)) {
                return SearchError.SiteError(trimmedError.ifEmpty { "加载我的回复失败" })
            }
            return MyRepliesResult.Success(
                page = page,
                repliesPage = parsed.copy(items = emptyList()),
            )
        }

        if (!parsed.hasTable && !hasEmptyListMarker(response.html)) {
            return SearchError.InvalidPage("我的回复页面解析失败")
        }

        return MyRepliesResult.Success(
            page = page,
            repliesPage = parsed,
        )
    }

    override suspend fun recordSearchHistory(query: String): List<String> =
        searchHistoryStore.record(query)

    override suspend fun removeSearchHistory(query: String): RemovedSearchHistoryEntry? =
        searchHistoryStore.remove(query)

    override suspend fun restoreSearchHistory(query: String, index: Int): List<String> =
        searchHistoryStore.restore(query, index)

    override suspend fun clearSearchHistory() {
        searchHistoryStore.clearAll()
    }

    override suspend fun resolveForumLink(rawInput: String): ResolvedForumLink? {
        val forumServer = settingsRepository.settings.first().forumServer
        return ForumLinkResolver.resolve(rawInput = rawInput, forumServer = forumServer)
    }

    private suspend fun executeSearchRequest(
        relativePath: String,
        page: Int,
        fullText: Boolean,
        priority: AccessPriority,
        defaultErrorMessage: String,
    ): SearchResult {
        val forumServer = settingsRepository.settings.first().forumServer
        val requireAuth = authRepository.currentAccount.value != null
        val response = try {
            forumHttpClient.getHtml(
                relativePath = relativePath,
                priority = priority,
                requireAuth = requireAuth,
            )
        } catch (e: IOException) {
            return mapSearchIoException(e)
        }

        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(forumServer)
        val (parsedPage, siteError) = response.parseDocument { doc, meta ->
            val result = SearchParser.parse(doc, fullText, avatarBaseUrl, meta)
            val message = meta.errorMessage ?: if (result.items.isEmpty()) {
                doc.selectFirst("div.alert_info")?.clone()?.apply { select("script, style, a").remove() }
                    ?.text()?.trim()?.takeIf { it.isNotEmpty() }
            } else null
            result to message
        }

        if (parsedPage.items.isNotEmpty()) {
            return SearchResult.Success(
                page = page,
                fullText = fullText,
                searchPage = parsedPage,
            )
        }

        if (siteError != null) {
            val trimmedError = siteError.trim()
            if (isEmptySearchMessage(trimmedError)) {
                return SearchResult.Success(
                    page = page,
                    fullText = fullText,
                    searchPage = parsedPage.copy(items = emptyList()),
                )
            }
            if (!parsedPage.meta.session.isLoggedIn && isGuestAuthRequiredMessage(trimmedError)) {
                return SearchError.AuthRequired(
                    reason = AuthRequiredReason.NOT_LOGGED_IN,
                    message = trimmedError.ifEmpty { "需要登录后查看" },
                )
            }
            return SearchError.SiteError(trimmedError.ifEmpty { defaultErrorMessage })
        }

        if (!parsedPage.meta.session.isLoggedIn && response.isLoginRedirectOrFormPage()) {
            return SearchError.AuthRequired(
                reason = AuthRequiredReason.NOT_LOGGED_IN,
                message = "需要登录后查看",
            )
        }

        if (!hasSearchPageStructure(response.html)) {
            return SearchError.InvalidPage("搜索结果页面解析失败")
        }

        return SearchResult.Success(
            page = page,
            fullText = fullText,
            searchPage = parsedPage,
        )
    }

    internal companion object {
        private const val MY_THREADS_PATH_PREFIX = "my.php?item=threads&page="
        private const val MY_REPLIES_PATH_PREFIX = "my.php?item=posts&page="
        private const val FORUM_ALL = "all"

        private val EMPTY_SEARCH_MARKERS = listOf(
            "没有找到匹配结果",
            "没有找到相关",
            "没有找到任何",
            "对不起，没有找到",
            "未找到匹配",
            "未找到相关",
            "暂无数据",
            "没有任何记录",
            "没有相关帖子",
            "没有发过帖",
        )

        internal fun encodeGbkQueryParam(raw: String): String {
            if (raw.isEmpty()) return ""
            return URLEncoder.encode(toGbkSafe(raw), "GBK")
        }

        private fun searchByIdPath(searchId: String, sortOrder: SearchSortOrder): String =
            "search.php?searchid=$searchId&orderby=${sortOrder.paramValue}&ascdesc=desc&searchsubmit=yes"

        internal fun buildSearchPath(
            query: String,
            author: String,
            forumId: Int?,
            fullText: Boolean,
            page: Int,
            searchId: String?,
            sortOrder: SearchSortOrder = SearchSortOrder.LAST_POST,
            timeRange: SearchTimeRange = SearchTimeRange.ALL,
            digestOnly: Boolean = false,
        ): String {
            // Fulltext search on 4D4Y ignores orderby and srchfilter=digest; send safe defaults.
            val effectiveOrder = if (fullText) SearchSortOrder.LAST_POST else sortOrder
            val base = if (searchId != null) {
                searchByIdPath(searchId, effectiveOrder)
            } else {
                val srchType = if (fullText) "fulltext" else "title"
                val encodedQuery = encodeGbkQueryParam(query)
                val encodedAuthor = encodeGbkQueryParam(author)
                val fidParam = forumId?.toString() ?: FORUM_ALL
                val effectiveFilter = if (!fullText && digestOnly) "digest" else "all"
                "search.php?srchtype=$srchType&srchtxt=$encodedQuery&searchsubmit=true&st=on" +
                    "&srchuname=$encodedAuthor&srchfilter=$effectiveFilter&srchfrom=${timeRange.seconds}&before=" +
                    "&orderby=${effectiveOrder.paramValue}&ascdesc=desc&srchfid%5B0%5D=$fidParam"
            }
            return if (page > 1) "$base&page=$page" else base
        }

        private fun buildNewPostsPath(page: Int, searchId: String?, hours: Int): String {
            val base = if (searchId != null) {
                searchByIdPath(searchId, SearchSortOrder.LAST_POST)
            } else {
                "search.php?srchfrom=${hours * 3600}&searchsubmit=yes"
            }
            return if (page > 1) "$base&page=$page" else base
        }

        internal fun isEmptySearchMessage(message: String): Boolean =
            message.isNotEmpty() && EMPTY_SEARCH_MARKERS.any { marker -> message.contains(marker) }

        private fun hasEmptyListMarker(html: String): Boolean =
            html.contains("nodata", ignoreCase = true) || html.contains("暂无数据")

        private fun hasSearchPageStructure(html: String): Boolean =
            html.contains("datatable", ignoreCase = true) ||
                html.contains("searchlist", ignoreCase = true) ||
                html.contains("searchform", ignoreCase = true) ||
                html.contains("alert_info", ignoreCase = true) ||
                html.contains("nodata", ignoreCase = true) ||
                html.contains("暂无数据") ||
                html.contains("找到相关主题") ||
                html.contains("没有找到")
    }
}
