package com.nexustools.knode.daemon

import com.nexustools.knode.ipc.IpcConnection
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal actual object PlatformDaemonIpcReceiveDriver {
    private val receiveDispatcher by lazy { KNodeIoDispatcher(maxWorkers = 64) }

    actual fun attach(
        scope: CoroutineScope,
        conn: IpcConnection,
        onReceiveError: (Throwable) -> Unit
    ) {
        scope.launch(receiveDispatcher.dispatcher) {
            while (!conn.isClosed) {
                try {
                    val pkt = conn.receivePacket(timeoutMs = -1)
                    if (pkt == null && conn.isClosed) {
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (!conn.isClosed) {
                        onReceiveError(t)
                        conn.close()
                    }
                    break
                }
            }
        }
    }
}
