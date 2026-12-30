package net.jejer.hipda.feature.common

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthState

/** 只比较会影响列表归属与登录恢复的字段。 */
internal data class AuthSessionKey(
    val uid: String?,
    private val lastLoginAt: Long?,
    private val epoch: Long,
    private val signedIn: Boolean,
    private val expired: Boolean,
) {
    fun recoveredFrom(previous: AuthSessionKey, hasLoginError: () -> Boolean): Boolean =
        uid != null && uid == previous.uid && (
            lastLoginAt != previous.lastLoginAt || epoch != previous.epoch ||
                (signedIn && (previous.expired || (!previous.signedIn && hasLoginError())))
            )
}

internal fun AuthRepository.sessionKeys() = combine(currentAccount, authState) { account, state ->
    AuthSessionKey(account?.uid, account?.lastLoginAt, sessionEpoch, state is AuthState.SignedIn, state is AuthState.SessionExpired)
}.distinctUntilChanged()
