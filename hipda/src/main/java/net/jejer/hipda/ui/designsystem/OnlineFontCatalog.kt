package net.jejer.hipda.ui.designsystem

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import net.jejer.hipda.data.network.OnlineFontHttpClient
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

/** 在线字体分类筛选枚举。 */
enum class FontCategory(val label: String) {
    ALL("全部"),
    KAI("楷体"),
    SONG("宋体"),
    SANS("黑体圆体"),
    CREATIVE("创意手写"),
}

@Immutable
@Serializable
data class OnlineFontItem(
    val fontId: String,
    val displayName: String,
    val familyTag: String,
    val category: FontCategory,
    val sizeBytes: Long,
    val sampleText: String,
    val downloadUrls: List<String>,
    val isCurated: Boolean = false,
    val specimenAssetPath: String? = null,
)

sealed interface FontDownloadState {
    data class Downloading(val progress: Float) : FontDownloadState
    data class Failed(val message: String) : FontDownloadState
}

@Serializable
private data class CachedCatalogPayload(
    val cachedAtMs: Long,
    val items: List<OnlineFontItem>,
)

@EntryPoint
@InstallIn(SingletonComponent::class)
interface OnlineFontEntryPoint {
    fun onlineFontManager(): OnlineFontManager
}

/** 获取当前宿主注入的无 Cookie [OnlineFontManager]；单测无 Hilt 时安全回退为独立无 Cookie 实例。 */
fun resolveOnlineFontManager(context: Context): OnlineFontManager = runCatching {
    EntryPointAccessors.fromApplication(
        context.applicationContext,
        OnlineFontEntryPoint::class.java,
    ).onlineFontManager()
}.getOrElse {
    OnlineFontManager.fallbackInstance()
}

val LocalOnlineFontManager = staticCompositionLocalOf<OnlineFontManager?> { null }

/**
 * 在线中文字体目录与无 Cookie 下载管理器：
 * - 严格使用 `@OnlineFontHttpClient`（`CookieJar.NO_COOKIES`），绝不向外部 CDN 携带论坛 Cookie；
 * - 内置 6 款经实测 HTTP 200 且 ≤14MB 的开源中文字体作为默认精选；
 * - 「+ 更多字体」按需拉取 `chinese-free-web-font-storage` 完整目录并本地缓存 24 小时。
 */
@Singleton
class OnlineFontManager internal constructor(
    private val httpClient: OkHttpClient,
    private val clock: () -> Long,
) {
    @Inject
    constructor(
        @OnlineFontHttpClient httpClient: OkHttpClient,
    ) : this(httpClient = httpClient, clock = System::currentTimeMillis)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val _downloadStates = MutableStateFlow<Map<String, FontDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, FontDownloadState>> = _downloadStates.asStateFlow()

    private val _catalogItems = MutableStateFlow<List<OnlineFontItem>>(BuiltInSeedCatalog)
    val catalogItems: StateFlow<List<OnlineFontItem>> = _catalogItems.asStateFlow()

    private val _isLoadingCatalog = MutableStateFlow(false)
    val isLoadingCatalog: StateFlow<Boolean> = _isLoadingCatalog.asStateFlow()

    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError.asStateFlow()

    fun startDownload(
        context: Context,
        item: OnlineFontItem,
        onInstalled: (String) -> Unit,
    ) {
        if (activeJobs.containsKey(item.fontId)) return
        val appContext = context.applicationContext
        _downloadStates.update { it + (item.fontId to FontDownloadState.Downloading(0f)) }

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = downloadFromMirrors(appContext, item)
                when (result) {
                    is CustomFontImportResult.Success -> {
                        _downloadStates.update { it - item.fontId }
                        withContext(Dispatchers.Main) { onInstalled(result.entry.id) }
                    }
                    CustomFontImportResult.InvalidFormat -> {
                        _downloadStates.update { it + (item.fontId to FontDownloadState.Failed("字体文件校验失败")) }
                    }
                    CustomFontImportResult.Failed -> {
                        // 如果是用户主动取消，cancelDownload 已清理状态，避免覆盖
                        if (activeJobs.containsKey(item.fontId)) {
                            _downloadStates.update { it + (item.fontId to FontDownloadState.Failed("下载失败，请重试")) }
                        }
                    }
                }
            } catch (_: CancellationException) {
                _downloadStates.update { it - item.fontId }
            } catch (_: Exception) {
                _downloadStates.update { it + (item.fontId to FontDownloadState.Failed("网络异常，请重试")) }
            } finally {
                activeJobs.remove(item.fontId)
            }
        }
        if (activeJobs.putIfAbsent(item.fontId, job) != null) {
            job.cancel()
            return
        }
        job.start()
    }

    fun cancelDownload(fontId: String) {
        val job = activeJobs.remove(fontId)
        _downloadStates.update { it - fontId }
        job?.cancel()
    }

    fun clearFailure(fontId: String) {
        _downloadStates.update { map ->
            if (map[fontId] is FontDownloadState.Failed) map - fontId else map
        }
    }

    suspend fun loadFullCatalog(
        context: Context,
        forceRefresh: Boolean = false,
    ): List<OnlineFontItem> = withContext(Dispatchers.IO) {
        val cacheFile = File(context.applicationContext.cacheDir, CATALOG_CACHE_FILE_NAME)
        val now = clock()
        if (!forceRefresh && cacheFile.isFile) {
            val cached = runCatching {
                catalogJson.decodeFromString<CachedCatalogPayload>(cacheFile.readText())
            }.getOrNull()
            if (cached != null && now - cached.cachedAtMs in 0..CATALOG_CACHE_TTL_MS && cached.items.isNotEmpty()) {
                _catalogItems.value = cached.items
                _catalogError.value = null
                return@withContext cached.items
            }
        }

        _isLoadingCatalog.value = true
        _catalogError.value = null
        try {
            val indexBody = fetchFirstSuccess(INDEX_JSON_URLS)
            val treeBody = fetchFirstSuccess(listOf(GITHUB_TREE_URL))
            val parsed = if (indexBody != null && treeBody != null) {
                parseRemoteCatalog(indexBody, treeBody)
            } else {
                emptyList()
            }
            if (parsed.isNotEmpty()) {
                val merged = mergeWithCurated(parsed)
                _catalogItems.value = merged
                runCatching {
                    cacheFile.writeText(catalogJson.encodeToString(CachedCatalogPayload(now, merged)))
                }
                merged
            } else {
                _catalogError.value = "在线目录暂不可达，已显示内置精选"
                _catalogItems.value
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _catalogError.value = "在线目录加载失败，已显示内置精选"
            _catalogItems.value
        } finally {
            _isLoadingCatalog.value = false
        }
    }

    private fun downloadFromMirrors(
        context: Context,
        item: OnlineFontItem,
    ): CustomFontImportResult {
        var lastResult: CustomFontImportResult = CustomFontImportResult.Failed
        val ext = item.fontId.substringAfterLast('.', "ttf").lowercase(Locale.ROOT)
        val baseName = item.fontId.substringBeforeLast('.')
        for (url in item.downloadUrls) {
            if (!activeJobs.containsKey(item.fontId)) {
                return CustomFontImportResult.Failed
            }
            val request = Request.Builder().url(url).get().build()
            val call = httpClient.newCall(request)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        lastResult = CustomFontImportResult.Failed
                        return@use
                    }
                    val body = response.body ?: return@use
                    val expectedSize = body.contentLength().takeIf { it > 0L } ?: item.sizeBytes.coerceAtLeast(1L)
                    var lastReportMs = 0L
                    var lastReportBytes = 0L
                    val result = HiLocalFontStore.installValidatedFontStream(
                        context = context,
                        input = body.byteStream(),
                        baseName = baseName,
                        ext = ext,
                        fixedFileName = item.fontId,
                        shouldCancel = { !activeJobs.containsKey(item.fontId) },
                        onBytesRead = { bytes ->
                            val now = clock()
                            if (now - lastReportMs >= PROGRESS_THROTTLE_MS || bytes - lastReportBytes >= PROGRESS_THROTTLE_BYTES) {
                                lastReportMs = now
                                lastReportBytes = bytes
                                val ratio = (bytes.toFloat() / expectedSize.toFloat()).coerceIn(0.01f, 0.99f)
                                if (activeJobs.containsKey(item.fontId)) {
                                    _downloadStates.update { it + (item.fontId to FontDownloadState.Downloading(ratio)) }
                                }
                            }
                        },
                    )
                    if (result is CustomFontImportResult.Success) {
                        return result
                    }
                    lastResult = result
                }
            } catch (_: IOException) {
                lastResult = CustomFontImportResult.Failed
            }
        }
        return lastResult
    }

    private fun fetchFirstSuccess(urls: List<String>): String? {
        for (url in urls) {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            val body = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
            if (!body.isNullOrBlank()) return body
        }
        return null
    }

    companion object {
        private const val STORAGE_REPO = "KonghaYao/chinese-free-web-font-storage"
        private const val STORAGE_BRANCH = "branch"
        private const val JSDELIVR_MAX_BYTES = 19_000_000L
        private const val CATALOG_CACHE_FILE_NAME = "online_fonts_catalog_v1.json"
        private const val CATALOG_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        private const val PROGRESS_THROTTLE_MS = 100L
        private const val PROGRESS_THROTTLE_BYTES = 64L * 1024L

        private val GITHUB_TREE_URL =
            "https://api.github.com/repos/$STORAGE_REPO/git/trees/$STORAGE_BRANCH?recursive=1"

        private val INDEX_JSON_URLS = listOf(
            "https://cdn.jsdelivr.net/gh/$STORAGE_REPO@$STORAGE_BRANCH/index.json",
            "https://fastly.jsdelivr.net/gh/$STORAGE_REPO@$STORAGE_BRANCH/index.json",
            "https://raw.githubusercontent.com/$STORAGE_REPO/$STORAGE_BRANCH/index.json",
        )

        private val catalogJson = Json { ignoreUnknownKeys = true }
        private val FONT_PATH_REGEX = Regex("^packages/([^/]+)/fonts/([^/]+\\.(ttf|otf))$", RegexOption.IGNORE_CASE)

        @Volatile
        private var fallback: OnlineFontManager? = null

        internal fun fallbackInstance(): OnlineFontManager = fallback ?: synchronized(this) {
            fallback ?: OnlineFontManager(
                httpClient = OkHttpClient.Builder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .cookieJar(CookieJar.NO_COOKIES)
                    .build(),
                clock = System::currentTimeMillis,
            ).also { fallback = it }
        }

        private fun encodePathSegments(path: String): String =
            path.split('/').joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }

        /** 按文件大小自动挑选镜像链：≤19MB 优先国内友好 jsDelivr CDN，>19MB 规避 jsDelivr 20MB 403 限制直连 GitHub 与代理镜像。 */
        fun buildStorageMirrors(repoRelativePath: String, sizeBytes: Long): List<String> {
            val encoded = encodePathSegments(repoRelativePath)
            val rawGh = "https://raw.githubusercontent.com/$STORAGE_REPO/$STORAGE_BRANCH/$encoded"
            return if (sizeBytes <= JSDELIVR_MAX_BYTES) {
                listOf(
                    "https://cdn.jsdelivr.net/gh/$STORAGE_REPO@$STORAGE_BRANCH/$encoded",
                    "https://fastly.jsdelivr.net/gh/$STORAGE_REPO@$STORAGE_BRANCH/$encoded",
                    rawGh,
                )
            } else {
                listOf(
                    rawGh,
                    "https://gh-proxy.com/$rawGh",
                )
            }
        }

        /** 6 款高区分度精选阅读字体（楷体 / 宋体 / 仿宋 / 粗黑 / 毛笔楷 / 创意斜黑），均附带实字体子集字样资源。 */
        val CuratedFonts: List<OnlineFontItem> = listOf(
            OnlineFontItem(
                fontId = "online_lxgw_wenkai_lite.ttf",
                displayName = "霞鹜文楷",
                familyTag = "楷体",
                category = FontCategory.KAI,
                sizeBytes = 11_900_000L,
                sampleText = "春风拂面",
                downloadUrls = listOf(
                    "https://cdn.jsdelivr.net/gh/lxgw/LxgwWenKai-Lite@main/fonts/TTF/LXGWWenKaiLite-Regular.ttf",
                    "https://fastly.jsdelivr.net/gh/lxgw/LxgwWenKai-Lite@main/fonts/TTF/LXGWWenKaiLite-Regular.ttf",
                    "https://raw.githubusercontent.com/lxgw/LxgwWenKai-Lite/main/fonts/TTF/LXGWWenKaiLite-Regular.ttf",
                ),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_wenkai.ttf",
            ),
            OnlineFontItem(
                fontId = "online_lxgw_neo_zhisong.ttf",
                displayName = "霞鹜新致宋",
                familyTag = "宋体",
                category = FontCategory.SONG,
                sizeBytes = 10_054_486L,
                sampleText = "落霞孤鹜",
                downloadUrls = buildStorageMirrors("packages/LxgwNeoZhiSong/fonts/LXGWNeoZhiSong.ttf", 10_054_486L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_zhisong.ttf",
            ),
            OnlineFontItem(
                fontId = "online_zqfs.ttf",
                displayName = "朱雀仿宋",
                familyTag = "仿宋",
                category = FontCategory.SONG,
                sizeBytes = 4_817_412L,
                sampleText = "纸墨书香",
                downloadUrls = buildStorageMirrors("packages/zqfs/fonts/ZhuqueFangsong-Regular.ttf", 4_817_412L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_zqfs.ttf",
            ),
            OnlineFontItem(
                fontId = "online_dymh.otf",
                displayName = "抖音美好体",
                familyTag = "粗黑",
                category = FontCategory.SANS,
                sizeBytes = 2_086_000L,
                sampleText = "醒目粗黑",
                downloadUrls = buildStorageMirrors("packages/dymh/fonts/DouyinSansBold.otf", 2_086_000L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_dymh.otf",
            ),
            OnlineFontItem(
                fontId = "online_jxzk.ttf",
                displayName = "江西拙楷",
                familyTag = "毛笔楷",
                category = FontCategory.KAI,
                sizeBytes = 9_919_000L,
                sampleText = "毛笔书法",
                downloadUrls = buildStorageMirrors("packages/jxzk/fonts/江西拙楷.ttf", 9_919_000L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_jxzk.ttf",
            ),
            OnlineFontItem(
                fontId = "online_dyh.ttf",
                displayName = "得意黑",
                familyTag = "创意斜",
                category = FontCategory.CREATIVE,
                sizeBytes = 2_629_764L,
                sampleText = "创意斜黑",
                downloadUrls = buildStorageMirrors("packages/dyh/fonts/SmileySans-Oblique.ttf", 2_629_764L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_dyh.ttf",
            ),
        )

        /** 精选 + 已实测扩展热门字体（≤15MB，保证离线打开「更多字体」立即可浏览）。 */
        val BuiltInSeedCatalog: List<OnlineFontItem> = CuratedFonts + listOf(
            seedEntry("hcqyt", "寒蝉全圆体", "圆体", FontCategory.SANS, "packages/hcqyt/fonts/ChillRoundFRegular.otf", 6_123_000L),
            seedEntry("lxgwmanhei", "霞鹜漫黑", "黑体", FontCategory.SANS, "packages/lxgwmanhei/fonts/LXGWMarkerGothic.ttf", 2_747_000L),
            seedEntry("lxgwwenkaibright", "霞鹜文楷 Bright", "楷体", FontCategory.KAI, "packages/lxgwwenkaibright/fonts/LXGWBright-Regular.ttf", 13_537_000L),
            seedEntry("sypxzs", "思源屏显臻宋", "宋体", FontCategory.SONG, "packages/sypxzs/fonts/思源屏显臻宋.ttf", 14_470_000L),
            seedEntry("yozai", "悠哉字体", "手写", FontCategory.CREATIVE, "packages/yozai/fonts/Yozai-Regular.ttf", 15_592_000L),
            seedEntry("xuandongkaishu", "玄冬楷书", "楷体", FontCategory.KAI, "packages/xuandongkaishu/fonts/XuandongKaishu.otf", 8_147_000L),
            seedEntry("mksjh", "猫啃什锦黑", "黑体", FontCategory.SANS, "packages/mksjh/fonts/MaokenAssortedSans.otf", 10_477_332L),
            seedEntry("mkzyt", "猫啃珠圆体", "圆体", FontCategory.SANS, "packages/mkzyt/fonts/猫啃珠圆体.ttf", 5_704_000L),
            seedEntry("fhst", "飞花宋体", "宋体", FontCategory.SONG, "packages/fhst/fonts/飞花宋体.otf", 11_555_000L),
            seedEntry("stdgt", "上图东观体", "宋体", FontCategory.SONG, "packages/stdgt/fonts/上图东观体-常规.ttf", 11_796_000L),
            seedEntry("bwckkt", "白无常可可体", "圆体", FontCategory.SANS, "packages/bwckkt/fonts/白无常可可体-Regular.ttf", 3_869_000L),
            seedEntry("zjmc", "装甲明朝体", "明朝", FontCategory.SONG, "packages/zjmc/fonts/装甲明朝体.ttf", 9_814_000L),
            seedEntry("cubic", "Cubic 像素体", "像素", FontCategory.CREATIVE, "packages/cubic/fonts/Cubic.ttf", 2_757_000L),
            seedEntry("qxs", "全像素", "像素", FontCategory.CREATIVE, "packages/qxs/fonts/quan.ttf", 3_491_000L),
        )

        private fun seedEntry(
            pkg: String,
            name: String,
            tag: String,
            category: FontCategory,
            repoPath: String,
            sizeBytes: Long,
        ): OnlineFontItem {
            val ext = repoPath.substringAfterLast('.', "ttf").lowercase(Locale.ROOT)
            val safePkg = pkg.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]+"), "_")
            return OnlineFontItem(
                fontId = "online_${safePkg}.$ext",
                displayName = name,
                familyTag = tag,
                category = category,
                sizeBytes = sizeBytes,
                sampleText = "阅读之美",
                downloadUrls = buildStorageMirrors(repoPath, sizeBytes),
                isCurated = false,
            )
        }

        internal fun parseRemoteCatalog(
            indexJsonString: String,
            treeJsonString: String,
        ): List<OnlineFontItem> {
            val indexRoot = runCatching { catalogJson.parseToJsonElement(indexJsonString).jsonObject }.getOrNull()
                ?: return emptyList()
            val treeRoot = runCatching { catalogJson.parseToJsonElement(treeJsonString).jsonObject }.getOrNull()
                ?: return emptyList()
            val treeArray = treeRoot["tree"] as? JsonArray ?: return emptyList()

            // 按 package 归并，每个字体包优先选取 Regular / 常规，否则选首个字重文件
            val candidatesByPkg = LinkedHashMap<String, MutableList<Pair<String, Long>>>()
            for (element in treeArray) {
                val obj = element as? JsonObject ?: continue
                val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: continue
                val match = FONT_PATH_REGEX.matchEntire(path) ?: continue
                val pkg = match.groupValues[1]
                val size = obj["size"]?.jsonPrimitive?.longOrNull ?: continue
                if (size <= 0L || size > 64L * 1024L * 1024L) continue
                candidatesByPkg.getOrPut(pkg) { mutableListOf() }.add(path to size)
            }

            val result = ArrayList<OnlineFontItem>(candidatesByPkg.size)
            for ((pkg, files) in candidatesByPkg) {
                val picked = files.minByOrNull { (path, size) -> weightScore(path) * 1_000_000_000L + size }
                    ?: continue
                val (path, size) = picked
                val displayName = indexRoot[pkg]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: pkg
                val category = classifyFontCategory(displayName, pkg)
                val ext = path.substringAfterLast('.', "ttf").lowercase(Locale.ROOT)
                val safePkg = pkg.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]+"), "_")
                result.add(
                    OnlineFontItem(
                        fontId = "online_${safePkg}.$ext",
                        displayName = displayName,
                        familyTag = category.label.take(2),
                        category = category,
                        sizeBytes = size,
                        sampleText = "阅读之美",
                        downloadUrls = buildStorageMirrors(path, size),
                        isCurated = false,
                    ),
                )
            }
            return result.sortedWith(compareBy<OnlineFontItem> { it.sizeBytes > JSDELIVR_MAX_BYTES }.thenBy { it.displayName })
        }

        private fun mergeWithCurated(remote: List<OnlineFontItem>): List<OnlineFontItem> {
            val curatedIds = CuratedFonts.mapTo(HashSet()) { it.fontId }
            val filteredRemote = remote.filterNot { it.fontId in curatedIds }
            return CuratedFonts + filteredRemote
        }

        private fun weightScore(path: String): Int {
            val lower = path.lowercase(Locale.ROOT)
            return when {
                "regular" in lower || "常规" in lower -> 0
                "italic" in lower || "bold" in lower || "heavy" in lower || "black" in lower -> 3
                "light" in lower || "thin" in lower -> 2
                else -> 1
            }
        }

        internal fun classifyFontCategory(displayName: String, pkg: String): FontCategory {
            val text = "$displayName $pkg".lowercase(Locale.ROOT)
            return when {
                "楷" in text || "kai" in text || "wenkai" in text -> FontCategory.KAI
                "宋" in text || "仿宋" in text || "明朝" in text || "song" in text || "serif" in text || "mincho" in text -> FontCategory.SONG
                "黑" in text || "圆" in text || "sans" in text || "gothic" in text || "round" in text -> FontCategory.SANS
                else -> FontCategory.CREATIVE
            }
        }

        fun formatFileSizeMb(sizeBytes: Long, compact: Boolean = false): String {
            if (sizeBytes <= 0L) return ""
            val mb = sizeBytes.toDouble() / (1024.0 * 1024.0)
            return when {
                compact && mb >= 10.0 -> String.format(Locale.US, "%.0fM", mb)
                compact -> String.format(Locale.US, "%.1fM", mb)
                else -> String.format(Locale.US, "%.1f MB", mb)
            }
        }
    }
}
