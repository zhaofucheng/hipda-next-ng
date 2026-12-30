package net.jejer.hipda.feature.app

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

internal class UnreadVisibility(val visible: Boolean, val hide: () -> Unit, val touch: (Boolean) -> Unit)

@Composable
internal fun rememberUnreadVisibility(uid: String?, batch: String, eligible: Boolean): UnreadVisibility {
    val owner = LocalLifecycleOwner.current
    // Presentation only. Keep the batch available to refresh a cached messages screen.
    var remaining by remember(uid, batch) { mutableLongStateOf(6_000L) }
    var touching by remember(uid, batch) { mutableStateOf(false) }
    val visible = eligible && remaining > 0
    LaunchedEffect(owner, uid, batch, visible, touching) {
        if (visible && !touching) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = SystemClock.elapsedRealtime()
            try {
                delay(remaining)
                if (!touching) remaining = 0
            } finally {
                if (remaining > 0) remaining = (remaining - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(1)
            }
        }
    }
    return UnreadVisibility(visible, { remaining = 0 }, { touching = it })
}
