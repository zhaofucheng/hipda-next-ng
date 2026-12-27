package net.jejer.hipda.data.network

import net.jejer.hipda.data.settings.DirectConnectMode

/** Read from synchronous transport callbacks. The settings repository owns updates. */
object DirectConnectConfig {
    @Volatile var mode = DirectConnectMode.Default
    val enabled: Boolean get() = mode != DirectConnectMode.SYSTEM
}
