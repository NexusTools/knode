package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Windows Named Pipe client connector backed by [JvmWindowsNamedPipeBridge] (`WaitNamedPipeW` + overlapped I/O)
 * and failing fast with [KNodeUnsupportedCapabilityException] when the FFM Win32 bridge is unavailable.
 */
internal object JvmFallbackNamedPipeClientConnection {
    fun connect(
        pipeName: String,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? {
        if (!JvmWindowsNamedPipeBridge.isSupported()) {
            throw KNodeUnsupportedCapabilityException(
                capability = "ipc.windowsNamedPipe",
                message = "Win32 Named Pipe client requires JDK 22+ FFM bridge with WaitNamedPipeW and overlapped timeouts."
            )
        }
        return JvmWindowsNamedPipeBridge.connect(pipeName, timeoutMs, config)
    }
}
