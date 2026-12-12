package com.nexustools.knode.daemon

/**
 * Runtime metrics snapshot describing the supervised daemon's PID, uptime, restarts, and resource usage.
 */
data class DaemonMetricsSnapshot(
    val daemonId: String = "",
    val state: DaemonLifecycleState = DaemonLifecycleState.UNCONFIGURED,
    val pid: Long? = null,
    val uptimeMs: Long = 0L,
    val restartCount: Int = 0,
    val consecutiveCrashCount: Int = 0,
    val cpuPercent: Double = 0.0,
    val memoryRssBytes: Long = 0L,
    val lastHealthLatencyMs: Long = 0L,
    val ipcConnected: Boolean = false,
    val customMetrics: Map<String, String> = emptyMap()
)
