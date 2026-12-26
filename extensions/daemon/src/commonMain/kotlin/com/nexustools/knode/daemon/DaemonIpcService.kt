package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue

/**
 * Standard daemon-side RPC operations served over [DaemonIpcBridge.serve].
 */
interface DaemonIpcService {
    suspend fun health(): DaemonHealthSnapshot

    suspend fun metrics(): DaemonMetricsSnapshot

    suspend fun logs(
        minimumLevel: DaemonLogLevel = DaemonLogLevel.TRACE,
        searchQuery: String = "",
        limit: Int = 500
    ): List<DaemonLogEntry> = emptyList()

    suspend fun getConfig(): Map<String, Any?>

    suspend fun updateConfig(values: Map<String, Any?>): Boolean

    suspend fun triggerAction(
        actionId: String,
        payload: BinaryValue = BinaryValue.Null
    ): Boolean

    suspend fun shutdown(gracefulTimeoutMs: Long = 5_000L): Boolean
}
