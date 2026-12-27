package net.jejer.hipda.feature.threaddetail.media

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.WindowInsetsControllerCompat
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.findComponentActivity

/** 只在当前 Activity 的内容窗口内切换。网页全屏直接托管 Chromium 给出的 View，原播放器留在楼层内。 */
internal class InlineVideoFullscreen(
    val inlineHost: FrameLayout,
    val webView: WebView,
    private val directVideo: Boolean = false,
) : WebChromeClient() {
    private val activity = inlineHost.context.findComponentActivity()
    private var overlay: FrameLayout? = null
    private var customCallback: CustomViewCallback? = null
    private var backCallback: OnBackPressedCallback? = null
    private var previousOrientation: Int? = null
    private var restoreSystemBars: (() -> Unit)? = null
    var isReleased = false
        private set
    var loadState by mutableStateOf(VideoLoadState.Loading)
        private set

    // 仅本地生成的直链页面通过标题通知媒体事件。第三方嵌入页的标题不参与判断。
    override fun onReceivedTitle(view: WebView?, title: String?) {
        if (!directVideo || view !== webView) return
        when (title) {
            DIRECT_VIDEO_READY -> markReady()
            DIRECT_VIDEO_FAILED -> markFailed()
        }
    }

    fun markReady() {
        if (!isReleased && loadState == VideoLoadState.Loading) loadState = VideoLoadState.Ready
    }

    fun markFailed() {
        if (isReleased || loadState == VideoLoadState.Failed) return
        loadState = VideoLoadState.Failed
        exitFullscreen()
    }

    // 工具栏全屏也兼容不提供 HTML5 全屏按钮的嵌入页。由此处独占两个容器，不让两个 AndroidView 争抢 WebView。
    fun enterFullscreen() {
        if (overlay != null || webView.parent !== inlineHost) return
        val container = showOverlay() ?: return
        inlineHost.removeView(webView)
        container.addView(webView, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (callback == null || callback === customCallback) return
        val container = if (view != null && view.parent == null && customCallback == null) showOverlay() else null
        if (container == null || view == null) {
            // 拒绝重复或已失去窗口的请求也要通知内核，避开 onShowCustomView 调用栈内重入。
            Handler(Looper.getMainLooper()).post { notifyHidden(callback) }
            return
        }
        customCallback = callback
        container.addView(view, container.childCount - 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    override fun onHideCustomView() {
        if (customCallback != null) exitFullscreen()
    }

    private fun showOverlay(): FrameLayout? {
        val host = activity ?: return null
        if (isReleased || loadState == VideoLoadState.Failed || host.isFinishing || host.isDestroyed ||
            !inlineHost.isAttachedToWindow
        ) return null
        overlay?.let { return it }
        val root = host.findViewById<ViewGroup>(android.R.id.content) ?: return null
        if (root.rootView !== inlineHost.rootView) return null
        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        val close = ImageButton(host).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x88000000.toInt())
            }
            contentDescription = context.getString(R.string.thread_detail_action_close)
            setOnClickListener { exitFullscreen() }
        }
        val size = (48 * host.resources.displayMetrics.density).toInt()
        container.addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
        ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
            val safe = insets.getInsets(Type.systemBars() or Type.displayCutout())
            val params = close.layoutParams as FrameLayout.LayoutParams
            params.setMargins(safe.left + size / 4, safe.top + size / 4, safe.right + size / 4, 0)
            close.layoutParams = params
            insets
        }
        root.addView(container, MATCH_PARENT, MATCH_PARENT)
        overlay = container
        backCallback = host.onBackPressedDispatcher.addCallback { exitFullscreen() }
        // 工具栏全屏和 HTML 全屏复用同一个 overlay，只在首次进入时记录窗口状态。
        val controller = WindowCompat.getInsetsController(host.window, host.window.decorView)
        val behavior = controller.systemBarsBehavior
        val visible = visibleVideoSystemBars(ViewCompat.getRootWindowInsets(root))
        restoreSystemBars = {
            controller.systemBarsBehavior = behavior
            val hidden = Type.systemBars() and visible.inv()
            if (visible != 0) controller.show(visible)
            if (hidden != 0) controller.hide(hidden)
        }
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(Type.systemBars())
        if (!host.isInMultiWindowMode) {
            previousOrientation = host.requestedOrientation
            runCatching { host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        }
        return container
    }

    fun exitFullscreen() {
        val container = overlay ?: return
        val callback = customCallback
        val orientation = previousOrientation
        val restoreBars = restoreSystemBars
        // 先清空所有权，回调可能再次触发 onHideCustomView。
        overlay = null
        customCallback = null
        previousOrientation = null
        restoreSystemBars = null
        backCallback?.remove()
        backCallback = null
        container.removeAllViews()
        (container.parent as? ViewGroup)?.removeView(container)
        if (!isReleased && webView.parent == null) inlineHost.addView(webView)
        activity?.let { host ->
            if (!host.isDestroyed) restoreBars?.invoke()
            if (orientation != null && !host.isDestroyed && !host.isChangingConfigurations) {
                runCatching { host.requestedOrientation = orientation }
            }
        }
        if (callback != null) notifyHidden(callback)
    }

    private fun notifyHidden(callback: CustomViewCallback) {
        // 渲染进程已失效时部分系统 WebView 会在回调里抛异常。
        runCatching { callback.onCustomViewHidden() }
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        exitFullscreen()
        inlineHost.removeView(webView)
        webView.destroy()
    }
}

internal fun visibleVideoSystemBars(insets: WindowInsetsCompat?): Int {
    if (insets == null) return Type.systemBars()
    var visible = 0
    for (bar in intArrayOf(Type.statusBars(), Type.navigationBars(), Type.captionBar(), Type.systemOverlays())) {
        if (insets.isVisible(bar)) visible = visible or bar
    }
    return visible
}
