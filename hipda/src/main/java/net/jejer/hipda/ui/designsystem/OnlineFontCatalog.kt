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
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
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
import net.jejer.hipda.di.ApplicationScope
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** 在线字体分类筛选枚举。 */
enum class FontCategory(val label: String) {
    ALL("全部"),
    KAI("楷体"),
    SONG("宋体"),
    SANS("黑体圆体"),
    CREATIVE("创意"),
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

/** 上游目录接口不可用时，补全内置常用字体之外的文件路径与大小。 */
@Serializable
private data class BundledFont(val name: String, val path: String, val size: Long)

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
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(
        @OnlineFontHttpClient httpClient: OkHttpClient,
        @ApplicationScope scope: CoroutineScope,
    ) : this(httpClient = httpClient, clock = System::currentTimeMillis, scope = scope)

    // 停止后可以立即重启。任务身份检查和状态发布须在同一临界区内完成。
    private val activeJobs = mutableMapOf<String, Job>()
    private var pendingSelection: Job? = null
    private val _downloadStates = MutableStateFlow<Map<String, FontDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, FontDownloadState>> = _downloadStates.asStateFlow()

    private val _catalogItems = MutableStateFlow<List<OnlineFontItem>>(BuiltInSeedCatalog)
    val catalogItems: StateFlow<List<OnlineFontItem>> = _catalogItems.asStateFlow()

    private val _isLoadingCatalog = MutableStateFlow(false)
    val isLoadingCatalog: StateFlow<Boolean> = _isLoadingCatalog.asStateFlow()

    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError.asStateFlow()

    @Synchronized
    fun startDownload(
        context: Context,
        item: OnlineFontItem,
        onInstalled: (String) -> Unit,
    ) {
        val id = item.fontId
        if (id in activeJobs) return
        val appContext = context.applicationContext
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val owner = coroutineContext.job
            val result = try {
                downloadFromMirrors(appContext, item, owner)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                CustomFontImportResult.Failed
            }
            when (result) {
                is CustomFontImportResult.Success -> withContext(Dispatchers.Main) {
                    if (finishDownload(id, owner)) onInstalled(result.entry.id)
                }
                CustomFontImportResult.InvalidFormat -> finishDownload(id, owner, "字体文件校验失败")
                CustomFontImportResult.Failed -> finishDownload(id, owner, "下载失败，请重试")
            }
        }
        activeJobs[id] = job
        pendingSelection = job
        reportProgress(id, job, 0f)
        job.invokeOnCompletion { finishDownload(id, job) }
        job.start()
    }

    @Synchronized
    private fun reportProgress(id: String, owner: Job, progress: Float) {
        if (activeJobs[id] === owner) {
            _downloadStates.value += id to FontDownloadState.Downloading(progress)
        }
    }

    /** 仅最后一次请求的字体可以在安装后自动选用。 */
    @Synchronized
    private fun finishDownload(id: String, owner: Job, error: String? = null): Boolean {
        if (activeJobs[id] !== owner) return false
        activeJobs.remove(id)
        val select = pendingSelection === owner
        if (select) pendingSelection = null
        val states = _downloadStates.value
        _downloadStates.value = if (error == null) states - id else states + (id to FontDownloadState.Failed(error))
        return select && error == null
    }

    @Synchronized
    internal fun clearPendingSelection() {
        pendingSelection = null
    }

    @Synchronized
    fun cancelDownload(fontId: String) {
        val job = activeJobs[fontId] ?: return
        job.cancel()
        finishDownload(fontId, job)
    }

    suspend fun loadFullCatalog(
        context: Context,
        forceRefresh: Boolean = false,
    ): List<OnlineFontItem> = withContext(Dispatchers.IO) {
        val cacheFile = File(context.applicationContext.cacheDir, CATALOG_CACHE_FILE_NAME)
        val now = clock()
        val cached = if (cacheFile.isFile) runCatching {
            catalogJson.decodeFromString<CachedCatalogPayload>(cacheFile.readText())
        }.getOrNull()?.takeIf { it.items.isNotEmpty() } else null
        if (cached != null) {
            _catalogItems.value = mergeWithCurated(cached.items)
            if (!forceRefresh && now - cached.cachedAtMs in 0..CATALOG_CACHE_TTL_MS) {
                _catalogError.value = null
                return@withContext _catalogItems.value
            }
        } else if (_catalogItems.value === BuiltInSeedCatalog) {
            // 先展示随包目录，慢网或限流时不阻塞搜索、分类和下载。
            val bundled = try {
                context.assets.open("font_catalog.json").bufferedReader().use {
                    catalogJson.decodeFromString<List<BundledFont>>(it.readText())
                }
            } catch (_: IOException) {
                null
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
            if (!bundled.isNullOrEmpty()) {
                _catalogItems.value = BuiltInSeedCatalog + bundled.map { remoteEntry(it.name, it.path, it.size) }
            }
        }

        _isLoadingCatalog.value = true
        _catalogError.value = null
        try {
            val index = async { fetchFirstSuccess(INDEX_JSON_URLS) }
            val treeBody = fetchFirstSuccess(listOf(GITHUB_TREE_URL))
            val indexBody = index.await()
            val parsed = if (indexBody != null && treeBody != null) {
                runCatching { parseRemoteCatalog(indexBody, treeBody) }.getOrNull()
            } else null
            if (!parsed.isNullOrEmpty()) {
                val merged = mergeWithCurated(parsed)
                _catalogItems.value = merged
                runCatching { cacheFile.writeText(catalogJson.encodeToString(CachedCatalogPayload(now, merged))) }
            } else {
                _catalogError.value = if (cached == null) "未能更新，显示本地字体目录" else "未能更新，显示上次保存的目录"
            }
            _catalogItems.value
        } finally {
            _isLoadingCatalog.value = false
        }
    }

    private suspend fun downloadFromMirrors(
        context: Context,
        item: OnlineFontItem,
        owner: Job,
    ): CustomFontImportResult {
        var lastResult: CustomFontImportResult = CustomFontImportResult.Failed
        val ext = item.fontId.substringAfterLast('.', "ttf").lowercase(Locale.ROOT)
        val baseName = item.fontId.substringBeforeLast('.')
        for (url in item.downloadUrls) {
            owner.ensureActive()
            val request = Request.Builder().url(url).get().build()
            lastResult = try {
                useResponse(request) { response ->
                    if (!response.isSuccessful) return@useResponse CustomFontImportResult.Failed
                    val body = response.body
                    val expectedSize = body.contentLength().takeIf { it > 0L } ?: item.sizeBytes.coerceAtLeast(1L)
                    var lastReportMs = 0L
                    var lastReportBytes = 0L
                    HiLocalFontStore.installValidatedFontStream(
                        context = context,
                        input = body.byteStream(),
                        baseName = baseName,
                        ext = ext,
                        fixedFileName = item.fontId,
                        shouldCancel = { !owner.isActive },
                        onBytesRead = { bytes ->
                            val now = clock()
                            if (now - lastReportMs >= PROGRESS_THROTTLE_MS || bytes - lastReportBytes >= PROGRESS_THROTTLE_BYTES) {
                                lastReportMs = now
                                lastReportBytes = bytes
                                val ratio = (bytes.toFloat() / expectedSize.toFloat()).coerceIn(0.01f, 0.99f)
                                reportProgress(item.fontId, owner, ratio)
                            }
                        },
                    )
                }
            } catch (_: IOException) {
                CustomFontImportResult.Failed
            }
            if (lastResult is CustomFontImportResult.Success) break
        }
        return lastResult
    }

    // 读完响应体才恢复协程，取消既能中断连接也能中断阻塞中的读取。
    private suspend fun <T> useResponse(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(read) })
                }
            })
        }

    private suspend fun fetchFirstSuccess(urls: List<String>): String? {
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            val body = try {
                useResponse(req) { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            } catch (_: IOException) {
                null
            }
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
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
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
                sizeBytes = 13_957_892L,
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
                sizeBytes = 2_082_964L,
                sampleText = "美好黑体",
                downloadUrls = buildStorageMirrors("packages/dymh/fonts/DouyinSansBold.otf", 2_082_964L),
                isCurated = true,
                specimenAssetPath = "font_specimens/specimen_dymh.otf",
            ),
            OnlineFontItem(
                fontId = "online_jxzk.ttf",
                displayName = "江西拙楷",
                familyTag = "毛笔楷",
                category = FontCategory.KAI,
                sizeBytes = 9_917_076L,
                sampleText = "毛笔书法",
                downloadUrls = buildStorageMirrors("packages/jxzk/fonts/江西拙楷.ttf", 9_917_076L),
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

        /** 精选 + 常用扩展字体，打开「更多字体」时立即展示。 */
        val BuiltInSeedCatalog: List<OnlineFontItem> = CuratedFonts + listOf(
            seedEntry("hcqyt", "寒蝉全圆体", "圆体", FontCategory.SANS, "packages/hcqyt/fonts/ChillRoundFRegular.otf", 6_123_836L),
            seedEntry("lxgwmanhei", "霞鹜漫黑", "黑体", FontCategory.SANS, "packages/lxgwmanhei/fonts/LXGWMarkerGothic.ttf", 2_742_208L),
            seedEntry("lxgwwenkaibright", "霞鹜文楷 Bright", "楷体", FontCategory.KAI, "packages/lxgwwenkaibright/fonts/LXGWBright-Regular.ttf", 13_540_848L),
            seedEntry("sypxzs", "思源屏显臻宋", "宋体", FontCategory.SONG, "packages/sypxzs/fonts/思源屏显臻宋.ttf", 14_471_964L),
            seedEntry("yozai", "悠哉字体", "手写", FontCategory.CREATIVE, "packages/yozai/fonts/Yozai-Regular.ttf", 15_592_202L),
            seedEntry("xuandongkaishu", "玄冬楷书", "楷体", FontCategory.KAI, "packages/xuandongkaishu/fonts/XuandongKaishu.otf", 8_149_348L),
            seedEntry("mksjh", "猫啃什锦黑", "黑体", FontCategory.SANS, "packages/mksjh/fonts/MaokenAssortedSans.otf", 10_477_332L),
            seedEntry("mkzyt", "猫啃珠圆体", "圆体", FontCategory.SANS, "packages/mkzyt/fonts/猫啃珠圆体.ttf", 5_708_296L),
            seedEntry("fhst", "飞花宋体", "宋体", FontCategory.SONG, "packages/fhst/fonts/飞花宋体.otf", 11_560_004L),
            seedEntry("stdgt", "上图东观体", "宋体", FontCategory.SONG, "packages/stdgt/fonts/上图东观体-常规.ttf", 11_793_068L),
            seedEntry("bwckkt", "白无常可可体", "圆体", FontCategory.SANS, "packages/bwckkt/fonts/白无常可可体-Regular.ttf", 3_865_528L),
            seedEntry("zjmc", "装甲明朝体", "明朝", FontCategory.SONG, "packages/zjmc/fonts/装甲明朝体.ttf", 9_815_820L),
            seedEntry("cubic", "Cubic 像素体", "像素", FontCategory.CREATIVE, "packages/cubic/fonts/Cubic.ttf", 2_759_792L),
            seedEntry("qxs", "全小素", "像素", FontCategory.CREATIVE, "packages/qxs/fonts/quan.ttf", 3_493_452L),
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
            val id = "online_${safePkg}.$ext"
            return OnlineFontItem(
                fontId = id,
                displayName = name,
                familyTag = tag,
                category = category,
                sizeBytes = sizeBytes,
                sampleText = sampleTextFor(id),
                downloadUrls = buildStorageMirrors(repoPath, sizeBytes),
                isCurated = false,
            )
        }

        // 文字须与随包的字样一致。部分字体只支持繁体，文楷两个版本的差异在西文。
        private fun sampleTextFor(id: String): String = when (id.substringBeforeLast('.')) {
            "online_lxgwwenkai", "online_lxgwwenkaibright" -> "文楷 Aa"
            "online_zjmc", "online_sft", "online_the_write_right_font", "online_yidianyan" -> "山川日月"
            else -> "阅读之美"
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

            // 优先常规字重，同权重优先无附加后缀的文件，避免因文件大小变化切换到等宽或其他变体。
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
                val (path, size) = files.minWith(
                    compareBy<Pair<String, Long>> { weightScore(it.first) }
                        .thenBy { it.first.length }.thenBy { it.first },
                )
                val displayName = indexRoot[pkg]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: pkg
                result.add(remoteEntry(displayName, path, size))
            }
            return result.sortedWith(compareBy<OnlineFontItem> { it.sizeBytes > JSDELIVR_MAX_BYTES }.thenBy { it.displayName })
        }

        private fun remoteEntry(name: String, path: String, size: Long): OnlineFontItem {
            val pkg = path.substringAfter("packages/").substringBefore('/')
            val category = classifyFontCategory(name, pkg)
            val label = when (category) {
                FontCategory.SANS -> if ("圆" in name) "圆体" else "黑体"
                FontCategory.CREATIVE -> "创意"
                else -> category.label
            }
            val displayName = if (pkg == "lxgwwenkai" && name == "霞鹜文楷") "霞鹜文楷（完整版）" else name
            return seedEntry(pkg, displayName, label, category, path, size)
        }

        private fun mergeWithCurated(remote: List<OnlineFontItem>): List<OnlineFontItem> {
            // 缓存中也包含旧版精选条目，样张文字与资源路径以当前 APK 为准。
            val urls = HashSet<String>()
            return (CuratedFonts + remote).distinctBy { it.fontId }.filter { item ->
                // 同一文件可能既有旧版精选 ID 又有仓库包名生成的 ID。
                val url = item.downloadUrls.firstOrNull { it.startsWith("https://raw.githubusercontent.com/") }
                url == null || urls.add(url)
            }.map { item ->
                val text = if (item.isCurated) item.sampleText else sampleTextFor(item.fontId)
                if (text == item.sampleText) item else item.copy(sampleText = text)
            }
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
