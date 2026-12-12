package com.nexustools.knode.daemon

/**
 * Unsupported [DaemonIpcTransport] placeholder for targets without local OS pipes or domain sockets.
 */
class UnsupportedDaemonIpcTransport : DaemonIpcTransport {
    override val isSupported: Boolean = false
    override val isServerRunning: Boolean = false
    override val isClientConnected: Boolean = false
    override val resolvedEndpoint: String? = null

    override fun startServer(
        endpointName: String,
        runtimeDir: String,
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean {
        throw DaemonUnsupportedException("Local daemon IPC is unsupported on this target.")
    }

    override fun stopServer() {}

    override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int): Boolean {
        throw DaemonUnsupportedException("Local daemon IPC is unsupported on this target.")
    }

    override fun disconnectClient() {}

    override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long): DaemonIpcResponse =
        DaemonIpcResponse.error(request.id, "Local daemon IPC is unsupported on this target.")

    override fun publishEvent(event: DaemonIpcEvent): Boolean {
        throw DaemonUnsupportedException("Local daemon IPC is unsupported on this target.")
    }

    override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit {
        throw DaemonUnsupportedException("Local daemon IPC is unsupported on this target.")
    }
}
