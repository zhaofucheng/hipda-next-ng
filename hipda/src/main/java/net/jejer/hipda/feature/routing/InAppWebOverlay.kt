package net.jejer.hipda.feature.routing

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.key
import net.jejer.hipda.ui.designsystem.hiHorizontalSafeInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 轻量应用内网页阅读浮层：
 * - 严格仅允许加载经 [SafeLinkPolicy.sanitizeHttpUrl] 校验的 `http`/`https` 地址，彻底禁绝 `file://` 与 `javascript:`；
 * - 返回键优先在网页历史内后退，退到底再关闭浮层，看帖阅读全程不中断；
 * - 卸载时立即销毁 `WebView`，零残留内存开销。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppWebOverlay(
    initialUrl: String,
    externalLinkOpener: ExternalLinkOpener,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeInitialUrl = remember(initialUrl) { SafeLinkPolicy.sanitizeHttpUrl(initialUrl) }
    if (safeInitialUrl == null) {
        DisposableEffect(Unit) {
            onDismiss()
            onDispose {}
        }
        return
    }

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalPaneSnackbarController.current
    val copiedMsg = stringResource(R.string.thread_detail_snackbar_link_copied)
    val noBrowserMsg = stringResource(R.string.routing_error_no_browser)

    var currentUrl by remember(safeInitialUrl) { mutableStateOf(safeInitialUrl) }
    var pageTitle by remember(safeInitialUrl) { mutableStateOf("") }
    var progress by remember(safeInitialUrl) { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val hostSubtitle = remember(currentUrl) {
        currentUrl.toHttpUrlOrNull()?.host.orEmpty()
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = webViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wv.onPause()
                Lifecycle.Event.ON_RESUME -> wv.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(safeInitialUrl) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.onPause()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(cs.surface)
            .windowInsetsPadding(WindowInsets.hiHorizontalSafeInsets),
    ) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.hiTopSafeBar))
        HiCappedFontScale {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canGoBack) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_action_back),
                            tint = cs.onSurface,
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.thread_detail_action_close),
                        tint = cs.onSurface,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = pageTitle.ifBlank { hostSubtitle.ifBlank { currentUrl } },
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hostSubtitle.isNotBlank() && pageTitle.isNotBlank()) {
                        Text(
                            text = hostSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = { webViewRef?.reload() },
                    modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.in_app_web_refresh),
                        tint = cs.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.thread_detail_toolbar_more),
                            tint = cs.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(cs.surfaceContainerHigh),
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.in_app_web_copy_link)) },
                            onClick = {
                                menuExpanded = false
                                val copied = copyPlainTextToClipboard(context, "url", currentUrl)
                                val message = if (copied) copiedMsg else resources.getString(R.string.thread_detail_copy_failed)
                                scope.launch { snackbar.show(message, PaneSnackbarTarget.ContentArea) }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.in_app_web_open_external)) },
                            onClick = {
                                menuExpanded = false
                                if (!externalLinkOpener.open(currentUrl)) {
                                    scope.launch { snackbar.show(noBrowserMsg, PaneSnackbarTarget.ContentArea) }
                                }
                            },
                        )
                    }
                }
            }
        }
        if (!themeState.eInkMode && progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = cs.primary,
                trackColor = cs.surfaceContainerHighest,
            )
        } else {
            HorizontalDivider(
                color = hiListDividerColor(cs, themeState),
                thickness = hiListDividerThickness(themeState),
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            key(safeInitialUrl) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
                        setDownloadListener { downloadUrl, _, _, _, _ ->
                            val safe = SafeLinkPolicy.sanitizeHttpUrl(downloadUrl) ?: return@setDownloadListener
                            if (!externalLinkOpener.open(safe)) {
                                scope.launch { snackbar.show(noBrowserMsg, PaneSnackbarTarget.ContentArea) }
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val nextRaw = request.url?.toString().orEmpty()
                                val safeNext = SafeLinkPolicy.sanitizeHttpUrl(nextRaw)
                                if (safeNext != null) {
                                    if (request.isForMainFrame) {
                                        currentUrl = safeNext
                                    }
                                    return false
                                }
                                if (request.hasGesture()) {
                                    handleExternalSchemeInWeb(context, nextRaw, externalLinkOpener)
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                SafeLinkPolicy.sanitizeHttpUrl(url)?.let { currentUrl = it }
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                SafeLinkPolicy.sanitizeHttpUrl(url)?.let { currentUrl = it }
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                val crashed = webViewRef ?: view
                                webViewRef = null
                                crashed?.let { wv ->
                                    runCatching {
                                        wv.stopLoading()
                                        (wv.parent as? ViewGroup)?.removeView(wv)
                                        wv.destroy()
                                    }
                                }
                                onDismiss()
                                return true
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                pageTitle = title?.trim().orEmpty()
                            }
                        }
                        webViewRef = this
                        loadUrl(safeInitialUrl)
                    }
                },
                update = { wv ->
                    canGoBack = wv.canGoBack()
                },
            )
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

private val BLOCKED_EXTERNAL_SCHEMES = setOf("javascript", "data", "file", "content", "blob", "about", "vbscript")

private fun handleExternalSchemeInWeb(
    context: android.content.Context,
    rawUrl: String,
    externalLinkOpener: ExternalLinkOpener,
) {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return
    val uri = runCatching { trimmed.toUri() }.getOrNull() ?: return
    val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT) ?: return
    if (scheme in BLOCKED_EXTERNAL_SCHEMES) return

    if (scheme == "intent") {
        val intent = runCatching { android.content.Intent.parseUri(trimmed, android.content.Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return
        intent.component = null
        intent.selector = null
        intent.addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return
        val fallbackUrl = intent.getStringExtra("browser_fallback_url")
        SafeLinkPolicy.sanitizeHttpUrl(fallbackUrl)?.let { externalLinkOpener.open(it) }
        return
    }

    val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(viewIntent) }
}
