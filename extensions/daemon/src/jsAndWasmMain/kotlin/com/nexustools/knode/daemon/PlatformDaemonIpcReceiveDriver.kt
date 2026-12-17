package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcConnection
import kotlinx.coroutines.CoroutineScope

internal actual object PlatformDaemonIpcReceiveDriver {
    actual fun attach(
        scope: CoroutineScope,
        conn: IpcConnection,
        onReceiveError: (Throwable) -> Unit
    ) {
        // Node.js net.Socket delivers inbound packets asynchronously via onData -> onPacket events.
    }
}
