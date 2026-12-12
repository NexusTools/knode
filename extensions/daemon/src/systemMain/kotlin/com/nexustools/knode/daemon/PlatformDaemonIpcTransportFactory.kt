package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcExtension

/**
 * `systemMain` IPC transport factory backed by `knode:extensions:ipc` ([KNodeDaemonIpcTransport])
 * on desktop/JVM targets and [UnsupportedDaemonIpcTransport] on mobile app sandboxes.
 */
actual object PlatformDaemonIpcTransportFactory {
    actual val isSupported: Boolean
        get() = IpcExtension.isSupported

    actual fun createTransport(): DaemonIpcTransport =
        if (isSupported) KNodeDaemonIpcTransport() else UnsupportedDaemonIpcTransport()
}
