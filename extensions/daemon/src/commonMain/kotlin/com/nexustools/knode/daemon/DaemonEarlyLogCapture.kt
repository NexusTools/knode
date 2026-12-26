package com.nexustools.knode.daemon

import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Handle returned by [DaemonHost.installEarlyLogCapture] holding a pre-startup [DaemonLogBuffer]
 * and relay disposer so boot logs emitted before [DaemonHost.start] are preserved.
 */
class DaemonEarlyLogCapture(
    val logBuffer: DaemonLogBuffer,
    private val disposeRelay: () -> Unit,
    val minLevel: LoggerLevel? = null
) {
    private val lock = KNodePlatformLock()
    private var disposed: Boolean = false

    fun dispose() {
        val shouldDispose = lock.withLock {
            if (disposed) {
                false
            } else {
                disposed = true
                true
            }
        }
        if (shouldDispose) {
            disposeRelay()
        }
    }
}
