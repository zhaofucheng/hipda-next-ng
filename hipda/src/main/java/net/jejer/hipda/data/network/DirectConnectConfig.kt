package net.jejer.hipda.data.network

/**
 * 内部自动直连（IPv4 优先 + DoH 兜底 + 幂等 GET 重试）的进程级实时开关，
 * 由 `DataStoreSettingsRepository` 与 `NextAppRoot` 同步，开启/关闭在设置中即时生效无需重启。
 */
object DirectConnectConfig {
    @Volatile
    var enabled: Boolean = true
}
