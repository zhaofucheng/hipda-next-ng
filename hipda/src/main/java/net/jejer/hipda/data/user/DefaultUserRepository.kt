package net.jejer.hipda.data.user

import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.encodeGbkQueryValue
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.search.SearchParser
import net.jejer.hipda.parser.user.BuddyListParseResult
import net.jejer.hipda.parser.user.BuddyListParser
import net.jejer.hipda.parser.user.UserParser

@Singleton
class DefaultUserRepository @Inject constructor(
    private val forumHttpClient: ForumHttpClient,
    private val settingsRepository: SettingsRepository,
) : UserRepository {

    override suspend fun getUserProfile(
        uid: String,
        priority: AccessPriority,
    ): UserProfileResult {
        val normalizedUid = validateUid(uid)
            ?: return UserError.InvalidInput("用户 ID 无效")

        return fetchProfile("$USER_INFO_PATH_PREFIX$normalizedUid", priority, expectedUid = normalizedUid)
    }

    override suspend fun getUserProfileByUsername(
        username: String,
        priority: AccessPriority,
    ): UserProfileResult {
        val trimmed = username.trim()
        if (trimmed.isEmpty()) return UserError.InvalidInput("用户名无效")
        return fetchProfile("$USER_NAME_PATH_PREFIX${encodeGbkQueryValue(trimmed)}", priority)
    }

    private suspend fun fetchProfile(
        path: String,
        priority: AccessPriority,
        expectedUid: String? = null,
    ): UserProfileResult {
        val response = try {
            forumHttpClient.getHtml(relativePath = path, priority = priority, requireAuth = true)
        } catch (e: IOException) {
            return mapUserIoException(e)
        }
        val parsed = response.parseDocument(UserParser::parseUserInfo)
        parsed.meta.errorMessage?.let {
            return UserError.SiteError(it.trim().ifEmpty { "获取用户资料失败" })
        }
        val uid = validateUid(parsed.uid.orEmpty())
        if (uid == null || parsed.username.isNullOrBlank()) return UserError.InvalidPage("用户资料页面解析失败")
        if (expectedUid != null && uid.toLong() != expectedUid.toLong()) return UserError.InvalidPage("返回的用户资料与请求不符")

        return UserProfileResult.Success(
            parsed.copy(
                formhash = parsed.formhash?.takeIf(String::isNotBlank) ?: parsed.meta.formhash,
            ),
        )
    }

    override suspend fun getUserThreads(
        uid: String,
        page: Int,
        searchId: String?,
        priority: AccessPriority,
    ): UserThreadsResult {
        val normalizedUid = validateUid(uid)
            ?: return UserError.InvalidInput("用户 ID 无效")
        if (page < 1) {
            return UserError.InvalidInput("页码必须大于等于 1")
        }
        val normalizedSearchId = if (searchId.isNullOrBlank()) {
            null
        } else {
            DiscuzUrlHelper.validateSearchId(searchId)
                ?: return UserError.InvalidInput("搜索标识无效")
        }

        val relativePath = buildUserThreadsPath(
            uid = normalizedUid,
            page = page,
            searchId = normalizedSearchId,
        )

        val forumServer = settingsRepository.settings.first().forumServer
        val response = try {
            forumHttpClient.getHtml(
                relativePath = relativePath,
                priority = priority,
                requireAuth = true,
            )
        } catch (e: IOException) {
            return mapUserIoException(e)
        }

        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(forumServer)
        val parsedPage = response.parseDocument { doc, meta ->
            SearchParser.parseTitleSearch(doc, avatarBaseUrl, meta)
        }

        if (parsedPage.items.isNotEmpty()) {
            return UserThreadsResult.Success(
                uid = normalizedUid,
                page = page,
                searchPage = parsedPage,
            )
        }

        val siteError = parsedPage.meta.errorMessage
        if (siteError != null) {
            val trimmedError = siteError.trim()
            if (!isEmptySearchMessage(trimmedError)) {
                return UserError.SiteError(trimmedError.ifEmpty { "获取用户帖子失败" })
            }
        }

        return UserThreadsResult.Success(
            uid = normalizedUid,
            page = page,
            searchPage = parsedPage,
        )
    }

    override suspend fun getBuddyList(
        type: BuddyListType,
        priority: AccessPriority,
    ): BuddyListResult {
        val forumServer = settingsRepository.settings.first().forumServer
        val response = try {
            forumHttpClient.getHtml(
                relativePath = type.relativePath,
                priority = priority,
                requireAuth = true,
            )
        } catch (e: IOException) {
            return mapUserIoException(e)
        }
        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(forumServer)
        return when (val parsed = response.parseDocument { doc, meta -> BuddyListParser.parse(doc, avatarBaseUrl, meta) }) {
            is BuddyListParseResult.Success -> BuddyListResult.Success(
                items = parsed.items,
                lastSyncedAtMs = System.currentTimeMillis(),
            )
            BuddyListParseResult.LoginRequired -> UserError.AuthRequired(
                reason = net.jejer.hipda.data.auth.AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED,
                message = "请先登录后查看",
            )
            is BuddyListParseResult.InvalidPage -> UserError.InvalidPage(
                parsed.message ?: "好友列表页面解析失败",
            )
        }
    }

    internal companion object {
        private const val USER_INFO_PATH_PREFIX = "space.php?uid="
        private const val USER_NAME_PATH_PREFIX = "space.php?username="
        private const val SEARCH_USER_THREADS_PREFIX =
            "search.php?srchfid=all&srchfrom=0&searchsubmit=yes&srchuid="
        private const val SEARCH_BY_ID_PREFIX = "search.php?searchid="
        private const val SEARCH_BY_ID_SUFFIX = "&orderby=lastpost&ascdesc=desc&searchsubmit=yes"

        private val EMPTY_SEARCH_MARKERS = listOf(
            "没有找到匹配结果",
            "没有找到相关",
            "未找到匹配",
            "未找到相关",
            "暂无数据",
            "没有任何记录",
            "没有相关帖子",
            "没有发过帖",
        )

        internal fun validateUid(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
            val numeric = trimmed.toLongOrNull() ?: return null
            return if (numeric > 0L) trimmed else null
        }

        internal fun buildUserThreadsPath(uid: String, page: Int, searchId: String?): String {
            val base = if (searchId == null) {
                "$SEARCH_USER_THREADS_PREFIX$uid"
            } else {
                "$SEARCH_BY_ID_PREFIX$searchId$SEARCH_BY_ID_SUFFIX"
            }
            return if (page > 1) "$base&page=$page" else base
        }

        internal fun isEmptySearchMessage(message: String): Boolean =
            message.isNotEmpty() && EMPTY_SEARCH_MARKERS.any { marker -> message.contains(marker) }
    }
}
