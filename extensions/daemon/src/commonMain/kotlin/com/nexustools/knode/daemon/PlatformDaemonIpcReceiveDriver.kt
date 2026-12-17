package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcConnection
import kotlinx.coroutines.CoroutineScope

/**
 * Attaches platform-appropriate inbound packet delivery for [conn] when the underlying
 * [IpcConnection] requires an explicit blocking read loop (`systemMain`) rather than being
 * already event-pushed (`jsAndWasmMain`).
 */
internal expect object PlatformDaemonIpcReceiveDriver {
    fun attach(
        scope: CoroutineScope,
        conn: IpcConnection,
        onReceiveError: (Throwable) -> Unit
    )
}
