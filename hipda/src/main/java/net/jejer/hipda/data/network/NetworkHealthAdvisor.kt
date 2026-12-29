package net.jejer.hipda.data.network

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode

sealed interface NetworkAdvisory {
    val id: Long

    data class SlowConnection(
        override val id: Long,
        val medianMs: Long,
        val isFailed: Boolean,
    ) : NetworkAdvisory

    data class ExcessiveNetworkErrors(
        override val id: Long,
        val consecutiveCount: Int,
    ) : NetworkAdvisory

    data class RepeatedAuthFailure(
        override val id: Long,
        val consecutiveCount: Int,
    ) : NetworkAdvisory
}

enum class NetworkQuickAction {
    SWITCH_TO_IPV4,
    SWITCH_TO_SYSTEM,
    RESET_DOH,
    OPEN_SETTINGS,
}

data class NetworkSuggestion(
    val action: NetworkQuickAction,
    val detail: String,
    val actionLabel: String,
)

internal fun resolveNetworkSuggestion(
    settings: AppSettings,
    dohStatus: DohStatus,
): NetworkSuggestion = when {
    settings.doh.selected != null && (dohStatus.failedHosts.isNotEmpty() || dohStatus.fallbackHosts.isNotEmpty()) ->
        NetworkSuggestion(
            action = NetworkQuickAction.RESET_DOH,
            detail = "当前自选加密 DNS 出现异常，建议恢复默认解析或重新测速。",
            actionLabel = "恢复默认 DNS",
        )
    settings.directConnectMode == DirectConnectMode.SYSTEM && dohStatus.paused == null ->
        NetworkSuggestion(
            action = NetworkQuickAction.SWITCH_TO_IPV4,
            detail = "当前为「跟随系统」。若当前网络访问论坛较慢或频繁超时，可尝试切换为「仅 IPv4」或测速加密 DNS。",
            actionLabel = "切为仅 IPv4",
        )
    settings.directConnectMode == DirectConnectMode.IPV4_ONLY || settings.directConnectMode == DirectConnectMode.SMART ->
        NetworkSuggestion(
            action = NetworkQuickAction.SWITCH_TO_SYSTEM,
            detail = "当前直连/DNS 策略连接异常，建议先切回「跟随系统」或打开网络设置测速对比。",
            actionLabel = "切回跟随系统",
        )
    else ->
        NetworkSuggestion(
            action = NetworkQuickAction.OPEN_SETTINGS,
            detail = "建议打开网络与 DNS 设置，检查连接方式或对可用节点测速对比。",
            actionLabel = "打开网络设置",
        )
}

/**
 * 轻量低频网络健康顾问与连续错误干预状态机：
 * - 慢响应（中位数 > 1200ms 且样本 ≥ 2，或连续失败状态）：同环境下 30 分钟内最多提示 1 次，忽略后静默 24 小时；
 * - 连续前台网络错误（90 秒内连续 ≥ 3 次）：触发可操作干预弹窗，15 分钟节流，任一成功即清零并撤回；
 * - 连续静默重登失败（触发退避保护）：提示重新登录或排查网络，15 分钟节流，显式登录成功即清零并撤回。
 */
internal class NetworkHealthAdvisor(
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = Any()
    private var nextId = 1L
    private var consecutiveNetErrors = 0
    private var lastNetErrorMs = Long.MIN_VALUE
    private var lastSlowAdviceMs = Long.MIN_VALUE
    private var slowMutedUntilMs = Long.MIN_VALUE
    private var lastErrorAdviceMs = Long.MIN_VALUE
    private var lastAuthAdviceMs = Long.MIN_VALUE

    private val _advisory = MutableStateFlow<NetworkAdvisory?>(null)
    val advisory: StateFlow<NetworkAdvisory?> = _advisory.asStateFlow()

    fun observeResponseState(state: ForumResponseState, dohPaused: DohPause?) {
        if (dohPaused == DohPause.OFFLINE || dohPaused == DohPause.PROXY) return
        synchronized(lock) {
            when (state) {
                is ForumResponseState.Measured -> {
                    if (state.medianMs <= GOOD_RESPONSE_THRESHOLD_MS) {
                        if (_advisory.value is NetworkAdvisory.SlowConnection) {
                            _advisory.value = null
                        }
                        return
                    }
                    if (state.count < MIN_SLOW_SAMPLES || state.medianMs <= SLOW_RESPONSE_THRESHOLD_MS) return
                    maybeEmitSlowLocked(state.medianMs, isFailed = false)
                }
                ForumResponseState.Failed -> maybeEmitSlowLocked(0L, isFailed = true)
                ForumResponseState.Idle, ForumResponseState.Proxy -> Unit
            }
        }
    }

    fun recordForegroundSuccess() {
        synchronized(lock) {
            consecutiveNetErrors = 0
            lastNetErrorMs = Long.MIN_VALUE
            if (_advisory.value is NetworkAdvisory.ExcessiveNetworkErrors) {
                _advisory.value = null
            }
        }
    }

    fun recordForegroundNetworkError(dohPaused: DohPause?) {
        if (dohPaused == DohPause.OFFLINE) return
        synchronized(lock) {
            val now = nowMs()
            val withinWindow = lastNetErrorMs != Long.MIN_VALUE && (now - lastNetErrorMs) <= ERROR_WINDOW_MS
            consecutiveNetErrors = if (withinWindow) consecutiveNetErrors + 1 else 1
            lastNetErrorMs = now
            if (consecutiveNetErrors < CONSECUTIVE_ERROR_THRESHOLD) return
            if (lastErrorAdviceMs != Long.MIN_VALUE && (now - lastErrorAdviceMs) < ERROR_ADVICE_COOLDOWN_MS) return
            lastErrorAdviceMs = now
            _advisory.value = NetworkAdvisory.ExcessiveNetworkErrors(nextId++, consecutiveNetErrors)
        }
    }

    fun recordAuthStormFailure(consecutiveCount: Int) {
        synchronized(lock) {
            val now = nowMs()
            if (lastAuthAdviceMs != Long.MIN_VALUE && (now - lastAuthAdviceMs) < AUTH_ADVICE_COOLDOWN_MS) return
            lastAuthAdviceMs = now
            _advisory.value = NetworkAdvisory.RepeatedAuthFailure(nextId++, consecutiveCount)
        }
    }

    fun recordAuthRecovered() {
        synchronized(lock) {
            if (_advisory.value is NetworkAdvisory.RepeatedAuthFailure) {
                _advisory.value = null
            }
        }
    }

    fun dismissCurrent(muteSlowForDay: Boolean = false) {
        synchronized(lock) {
            val current = _advisory.value
            if (current is NetworkAdvisory.SlowConnection && muteSlowForDay) {
                slowMutedUntilMs = nowMs() + SLOW_MUTE_DURATION_MS
            }
            _advisory.value = null
        }
    }

    fun resetOnNetworkOrConfigChange() {
        synchronized(lock) {
            consecutiveNetErrors = 0
            lastNetErrorMs = Long.MIN_VALUE
            lastSlowAdviceMs = Long.MIN_VALUE
            lastErrorAdviceMs = Long.MIN_VALUE
            if (_advisory.value !is NetworkAdvisory.RepeatedAuthFailure) {
                _advisory.value = null
            }
        }
    }

    internal fun resetAllForTest() {
        synchronized(lock) {
            nextId = 1L
            consecutiveNetErrors = 0
            lastNetErrorMs = Long.MIN_VALUE
            lastSlowAdviceMs = Long.MIN_VALUE
            slowMutedUntilMs = Long.MIN_VALUE
            lastErrorAdviceMs = Long.MIN_VALUE
            lastAuthAdviceMs = Long.MIN_VALUE
            _advisory.value = null
        }
    }

    private fun maybeEmitSlowLocked(medianMs: Long, isFailed: Boolean) {
        if (_advisory.value is NetworkAdvisory.ExcessiveNetworkErrors || _advisory.value is NetworkAdvisory.RepeatedAuthFailure) return
        val now = nowMs()
        if (slowMutedUntilMs != Long.MIN_VALUE && now < slowMutedUntilMs) return
        if (lastSlowAdviceMs != Long.MIN_VALUE && (now - lastSlowAdviceMs) < SLOW_ADVICE_COOLDOWN_MS) return
        lastSlowAdviceMs = now
        _advisory.value = NetworkAdvisory.SlowConnection(nextId++, medianMs, isFailed)
    }

    companion object {
        internal const val MIN_SLOW_SAMPLES = 2
        internal const val GOOD_RESPONSE_THRESHOLD_MS = 500L
        internal const val SLOW_RESPONSE_THRESHOLD_MS = 1_200L
        internal const val CONSECUTIVE_ERROR_THRESHOLD = 3
        internal const val ERROR_WINDOW_MS = 90_000L
        internal const val SLOW_ADVICE_COOLDOWN_MS = 30 * 60_000L
        internal const val SLOW_MUTE_DURATION_MS = 24 * 60 * 60_000L
        internal const val ERROR_ADVICE_COOLDOWN_MS = 15 * 60_000L
        internal const val AUTH_ADVICE_COOLDOWN_MS = 15 * 60_000L
    }
}

internal val networkHealthAdvisor = NetworkHealthAdvisor()
