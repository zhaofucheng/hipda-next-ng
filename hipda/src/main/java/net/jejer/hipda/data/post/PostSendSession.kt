package net.jejer.hipda.data.post

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthState
import net.jejer.hipda.data.auth.DefaultAuthRepository
import net.jejer.hipda.data.network.AuthCookieWriteGuard
import okhttp3.RequestBody
import okio.BufferedSink

/** Capture the account before queueing, including explicit logout/switch operations still in progress. */
class PostSendSession private constructor(
    val uid: String,
    private val epoch: Long,
    private val guard: AuthCookieWriteGuard?,
) {
    @Volatile
    internal var writeStarted = false
        private set

    internal fun bodyFor(auth: AuthRepository, body: RequestBody) = SingleUsePostBody(body) {
        isCurrent(auth).also { if (it) writeStarted = true }
    }

    fun isCurrent(auth: AuthRepository): Boolean {
        var valid = true
        guard?.saveIfValid { valid = it }
        return valid && auth.sessionEpoch == epoch && auth.currentAccount.value?.uid == uid &&
            (auth.authState.value as? AuthState.SignedIn)?.account?.uid == uid
    }

    companion object {
        internal val TIMEOUT = 18.seconds

        fun capture(auth: AuthRepository): PostSendSession? {
            val uid = auth.currentAccount.value?.uid?.takeIf { it.isNotBlank() } ?: return null
            val guard = (auth as? DefaultAuthRepository)?.captureCookieWriteGuard()
            return PostSendSession(uid, auth.sessionEpoch, guard).takeIf { it.isCurrent(auth) }
        }
    }
}

/** Prevent replay by OkHttp, 307/308 redirects and the challenge gateway. Check again after cookie selection. */
internal class SingleUsePostBody(
    private val delegate: RequestBody,
    private val isCurrent: () -> Boolean,
) : RequestBody() {
    private val started = AtomicBoolean()

    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun isOneShot() = true

    override fun writeTo(sink: BufferedSink) {
        if (!started.compareAndSet(false, true) || !isCurrent()) throw IOException("发送已取消，请检查登录状态")
        delegate.writeTo(sink)
    }
}
