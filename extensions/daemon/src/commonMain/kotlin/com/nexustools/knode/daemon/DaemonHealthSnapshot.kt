package com.nexustools.knode.daemon

/**
 * Snapshot of a daemon health probe and supervisor state.
 */
data class DaemonHealthSnapshot(
    val state: DaemonLifecycleState = DaemonLifecycleState.UNCONFIGURED,
    val healthy: Boolean = false,
    val latencyMs: Long = 0L,
    val consecutiveFailures: Int = 0,
    val timestampMs: Long = 0L,
    val pid: Long? = null,
    val message: String? = null
)
