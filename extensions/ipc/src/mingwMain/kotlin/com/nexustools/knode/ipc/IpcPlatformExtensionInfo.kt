package com.nexustools.knode.ipc

internal actual object IpcPlatformExtensionInfo {
    actual val isSupported: Boolean = true
    actual val backendName: String = "Win32 Named Pipes"
}
