package com.nexustools.knode.ipc

/**
 * Lifecycle state of an [IpcConnection].
 */
enum class IpcConnectionState {
    CONNECTING,
    OPEN,
    CLOSING,
    CLOSED
}
