package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

/**
 * Platform backend driver backing [IpcClient].
 */
internal expect object PlatformIpcClientDriver {
    fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection?

    fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): KNodePromise<IpcConnection?>
}
