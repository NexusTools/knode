package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcExtension

/**
 * Factory selecting [KNodeDaemonIpcTransport] when local OS IPC (`knode:extensions:ipc`) is
 * supported on the active target and [UnsupportedDaemonIpcTransport] otherwise.
 */
object PlatformDaemonIpcTransportFactory {
    val isSupported: Boolean
        get() = IpcExtension.isSupported

    fun createTransport(): DaemonIpcTransport =
        if (isSupported) KNodeDaemonIpcTransport() else UnsupportedDaemonIpcTransport()
}
