package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcExtension

/**
 * `jsAndWasmMain` IPC transport factory returning [NodeDaemonIpcTransport] when running on
 * Node.js with `node:net` registered and [UnsupportedDaemonIpcTransport] in browser environments.
 */
actual object PlatformDaemonIpcTransportFactory {
    actual val isSupported: Boolean
        get() = IpcExtension.isSupported

    actual fun createTransport(): DaemonIpcTransport =
        if (isSupported) NodeDaemonIpcTransport() else UnsupportedDaemonIpcTransport()
}
