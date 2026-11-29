package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

/**
 * Platform backend driver backing [IpcServer].
 */
internal expect class PlatformIpcServerDriver() {
    val address: IpcChannelAddress?
    val isRunning: Boolean

    fun start(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): Boolean

    fun startPromise(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): KNodePromise<IpcChannelAddress>

    fun close()

    fun closePromise(): KNodePromise<Unit>
}
