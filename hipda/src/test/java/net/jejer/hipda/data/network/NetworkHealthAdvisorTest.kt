package net.jejer.hipda.data.network

import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.DohSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkHealthAdvisorTest {

    @Test
    fun slowConnection_respectsThresholdsCooldownMuteOfflineAndAutoRecovery() {
        var now = 1_000L
        val advisor = NetworkHealthAdvisor(nowMs = { now })

        // Single sample or <= 1200ms should not trigger
        advisor.observeResponseState(ForumResponseState.Measured(medianMs = 1_500L, count = 1), null)
        assertNull(advisor.advisory.value)
        advisor.observeResponseState(ForumResponseState.Measured(medianMs = 1_100L, count = 3), null)
        assertNull(advisor.advisory.value)

        // Ignored when OFFLINE or PROXY
        advisor.observeResponseState(ForumResponseState.Measured(medianMs = 1_800L, count = 2), DohPause.OFFLINE)
        advisor.observeResponseState(ForumResponseState.Failed, DohPause.PROXY)
        assertNull(advisor.advisory.value)

        // Emits when >= 2 samples and > 1200ms
        advisor.observeResponseState(ForumResponseState.Measured(medianMs = 1_800L, count = 2), null)
        val first = advisor.advisory.value as NetworkAdvisory.SlowConnection
        assertEquals(1_800L, first.medianMs)

        // Auto-clears on recovery <= 500ms
        advisor.observeResponseState(ForumResponseState.Measured(medianMs = 400L, count = 2), null)
        assertNull(advisor.advisory.value)

        // Cooldown of 30 minutes suppresses repeat
        now += 10 * 60_000L
        advisor.observeResponseState(ForumResponseState.Failed, null)
        assertNull(advisor.advisory.value)

        // After cooldown, Failed emits again
        now += 25 * 60_000L
        advisor.observeResponseState(ForumResponseState.Failed, null)
        val failed = advisor.advisory.value as NetworkAdvisory.SlowConnection
        assertTrue(failed.isFailed)

        // Dismiss with mute suppresses for 24 hours
        advisor.dismissCurrent(muteSlowForDay = true)
        assertNull(advisor.advisory.value)
        now += 2 * 60 * 60_000L
        advisor.observeResponseState(ForumResponseState.Failed, null)
        assertNull(advisor.advisory.value)
        now += 23 * 60 * 60_000L
        advisor.observeResponseState(ForumResponseState.Failed, null)
        assertTrue(advisor.advisory.value is NetworkAdvisory.SlowConnection)
    }

    @Test
    fun excessiveNetworkErrors_emitsAfterThreeInWindowRespectsCooldownAndClearsOnSuccess() {
        var now = 10_000L
        val advisor = NetworkHealthAdvisor(nowMs = { now })

        // Offline errors are ignored
        repeat(4) { advisor.recordForegroundNetworkError(DohPause.OFFLINE) }
        assertNull(advisor.advisory.value)

        // 2 errors then gap > 90s resets streak
        advisor.recordForegroundNetworkError(null)
        advisor.recordForegroundNetworkError(null)
        now += 95_000L
        advisor.recordForegroundNetworkError(null)
        assertNull(advisor.advisory.value)

        // 3 consecutive within window triggers ExcessiveNetworkErrors
        advisor.recordForegroundNetworkError(null)
        assertNull(advisor.advisory.value)
        advisor.recordForegroundNetworkError(null)
        val advice = advisor.advisory.value as NetworkAdvisory.ExcessiveNetworkErrors
        assertEquals(3, advice.consecutiveCount)

        // Foreground success resets streak and clears advisory
        advisor.recordForegroundSuccess()
        assertNull(advisor.advisory.value)

        // 15-minute cooldown prevents immediate re-trigger
        now += 5 * 60_000L
        repeat(3) { advisor.recordForegroundNetworkError(null) }
        assertNull(advisor.advisory.value)
        now += 11 * 60_000L
        repeat(3) { advisor.recordForegroundNetworkError(null) }
        assertTrue(advisor.advisory.value is NetworkAdvisory.ExcessiveNetworkErrors)
    }

    @Test
    fun authStormFailure_emitsWithCooldownAndClearsOnRecovery() {
        var now = 5_000L
        val advisor = NetworkHealthAdvisor(nowMs = { now })

        advisor.recordAuthStormFailure(3)
        val first = advisor.advisory.value as NetworkAdvisory.RepeatedAuthFailure
        assertEquals(3, first.consecutiveCount)

        advisor.recordAuthRecovered()
        assertNull(advisor.advisory.value)

        now += 5 * 60_000L
        advisor.recordAuthStormFailure(4)
        assertNull(advisor.advisory.value)

        now += 11 * 60_000L
        advisor.recordAuthStormFailure(5)
        assertEquals(5, (advisor.advisory.value as NetworkAdvisory.RepeatedAuthFailure).consecutiveCount)
    }

    @Test
    fun resolveNetworkSuggestion_choosesExpectedActionForEachState() {
        val selected = DohSettings().select(DohServer.ali)
        val failedDoh = DohStatus(failedHosts = setOf("www.4d4y.com"))
        assertEquals(
            NetworkQuickAction.RESET_DOH,
            resolveNetworkSuggestion(AppSettings(directConnectMode = DirectConnectMode.IPV4_ONLY, doh = selected), failedDoh).action,
        )
        assertEquals(
            NetworkQuickAction.SWITCH_TO_IPV4,
            resolveNetworkSuggestion(AppSettings(directConnectMode = DirectConnectMode.SYSTEM), DohStatus()).action,
        )
        assertEquals(
            NetworkQuickAction.SWITCH_TO_SYSTEM,
            resolveNetworkSuggestion(AppSettings(directConnectMode = DirectConnectMode.IPV4_ONLY), DohStatus()).action,
        )
        assertEquals(
            NetworkQuickAction.SWITCH_TO_SYSTEM,
            resolveNetworkSuggestion(AppSettings(directConnectMode = DirectConnectMode.SMART), DohStatus()).action,
        )
        assertEquals(
            NetworkQuickAction.OPEN_SETTINGS,
            resolveNetworkSuggestion(AppSettings(directConnectMode = DirectConnectMode.SYSTEM), DohStatus(paused = DohPause.PROXY)).action,
        )
    }
}
