package com.nexustools.knode.ipc

internal actual object IpcPlatformExtensionInfo {
    actual val isSupported: Boolean = true
    actual val backendName: String = "Linux AF_UNIX SOCK_STREAM"
}
