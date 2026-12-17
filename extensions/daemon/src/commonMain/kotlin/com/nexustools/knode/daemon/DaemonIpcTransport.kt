package com.nexustools.knode.daemon

/**
 * Pluggable transport contract backing [DaemonIpcBridge] for both native `knode:extensions:ipc`
 * channels and deterministic in-memory test channels.
 */
interface DaemonIpcTransport {
    val isSupported: Boolean
    val isServerRunning: Boolean
    val isClientConnected: Boolean
    val resolvedEndpoint: String?

    fun startServer(
        endpointName: String,
        runtimeDir: String = "",
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean

    suspend fun startServerAsync(
        endpointName: String,
        runtimeDir: String = "",
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean = startServer(endpointName, runtimeDir, onRequest)

    fun stopServer()

    fun connectClient(
        endpointName: String,
        runtimeDir: String = "",
        timeoutMs: Int = 5_000
    ): Boolean

    suspend fun connectClientAsync(
        endpointName: String,
        runtimeDir: String = "",
        timeoutMs: Int = 5_000
    ): Boolean = connectClient(endpointName, runtimeDir, timeoutMs)

    fun disconnectClient()

    suspend fun sendRequest(
        request: DaemonIpcRequest,
        timeoutMs: Long = 5_000L
    ): DaemonIpcResponse

    fun publishEvent(event: DaemonIpcEvent): Boolean

    fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit

    fun onResponseFlushed(listener: (DaemonIpcRequest, DaemonIpcResponse) -> Unit): () -> Unit = {}

    fun close() {
        disconnectClient()
        stopServer()
    }
}
