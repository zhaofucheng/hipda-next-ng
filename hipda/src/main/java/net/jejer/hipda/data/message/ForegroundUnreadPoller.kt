package net.jejer.hipda.data.message

import android.os.SystemClock
import javax.inject.Inject
import javax.inject.Singleton
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.network.access.AccessPriority

/** 前台主动未读检查节流器：按单调时钟同账号、服务器和会话内每 60 秒最多 1 次静默轮询，切号重置冷却，遇验证静默放弃。 */
@Singleton
class ForegroundUnreadPoller internal constructor(
    private val notifyRepository: NotifyRepository,
    private val authRepository: AuthRepository,
    private val clockMs: () -> Long,
) {
    @Inject
    constructor(notifyRepository: NotifyRepository, authRepository: AuthRepository) :
        this(notifyRepository, authRepository, SystemClock::elapsedRealtime)

    private val lock = Any()
    private data class Session(val uid: String, val epoch: Long, val generation: Long?)
    private var lastSession: Session? = null
    private var lastPollStartedAtMs = Long.MIN_VALUE
    private var inFlight: Session? = null
    private var inFlightGeneration = 0L

    suspend fun pollIfDue(): Boolean {
        val targetUid = authRepository.currentAccount.value?.uid ?: run {
            synchronized(lock) { lastSession = null; inFlight = null }
            return false
        }
        val session = Session(targetUid, authRepository.sessionEpoch, notifyRepository.unreadGeneration?.value)
        val myGen = synchronized(lock) {
            val now = clockMs()
            if (lastSession != session) {
                lastSession = session
                lastPollStartedAtMs = Long.MIN_VALUE
                inFlight = null
            }
            if (inFlight == session) return false
            if (lastPollStartedAtMs != Long.MIN_VALUE && now - lastPollStartedAtMs < FOREGROUND_POLL_INTERVAL_MS) return false
            lastPollStartedAtMs = now
            inFlight = session
            ++inFlightGeneration
        }
        try {
            notifyRepository.pollUnreadCounts(AccessPriority.BackgroundSilent)
            return true
        } finally {
            synchronized(lock) { if (inFlightGeneration == myGen && inFlight == session) inFlight = null }
        }
    }

    companion object {
        const val FOREGROUND_POLL_INTERVAL_MS: Long = 60_000L
    }
}
