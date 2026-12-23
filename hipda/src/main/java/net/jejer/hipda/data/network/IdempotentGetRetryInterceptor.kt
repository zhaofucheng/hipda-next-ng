package net.jejer.hipda.data.network

import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 幂等 GET 读请求安全重试拦截器：
 * - 仅在「自动直连」开启且请求方法为 `GET` 时生效；
 * - 遇瞬时连接超时 / 重置 / EOF 最多重试 2 次（短暂退避 250ms / 500ms）；
 * - 绝不对 `POST`（发帖、回复、登录、投票）或证书校验异常执行自动重试。
 */
class IdempotentGetRetryInterceptor(
    private val isEnabled: () -> Boolean = { DirectConnectConfig.enabled },
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val backoffMs: (attempt: Int) -> Long = { attempt -> 250L * attempt },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isEnabled() || !request.method.equals("GET", ignoreCase = true) || maxRetries <= 0) {
            return chain.proceed(request)
        }

        var attempt = 0
        while (true) {
            try {
                return chain.proceed(request)
            } catch (e: IOException) {
                if (chain.call().isCanceled() || !isRetryable(e) || attempt >= maxRetries) {
                    throw e
                }
                attempt++
                val delay = backoffMs(attempt)
                if (delay > 0L) {
                    try {
                        Thread.sleep(delay)
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw e
                    }
                }
            }
        }
    }

    private fun isRetryable(e: IOException): Boolean =
        e !is SSLHandshakeException && e !is SSLPeerUnverifiedException

    companion object {
        const val DEFAULT_MAX_RETRIES: Int = 2
    }
}
