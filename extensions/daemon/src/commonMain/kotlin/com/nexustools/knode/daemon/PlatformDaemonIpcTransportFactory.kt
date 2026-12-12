package com.nexustools.knode.daemon

/**
 * Platform factory creating local IPC transports (`knode:extensions:ipc` on system/Node.js targets,
 * [UnsupportedDaemonIpcTransport] on unsupported mobile/browser targets).
 */
expect object PlatformDaemonIpcTransportFactory {
    val isSupported: Boolean

    fun createTransport(): DaemonIpcTransport
}
