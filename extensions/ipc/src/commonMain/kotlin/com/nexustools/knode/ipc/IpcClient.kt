package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

/**
 * Local IPC client connecting to an [IpcChannelAddress] exposed by an [IpcServer].
 */
object IpcClient {
    fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int = 5_000,
        config: IpcConfig = IpcConfig()
    ): IpcConnection? {
        if (address.endpointAddress.isBlank() || address.transportKind.isBlank()) {
            return null
        }
        return PlatformIpcClientDriver.connect(address, timeoutMs, config)
    }

    fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int = 5_000,
        config: IpcConfig = IpcConfig()
    ): KNodePromise<IpcConnection?> {
        if (address.endpointAddress.isBlank() || address.transportKind.isBlank()) {
            return KNodePromise.resolve(null)
        }
        return PlatformIpcClientDriver.connectPromise(address, timeoutMs, config)
    }

    suspend fun connectAsync(
        address: IpcChannelAddress,
        timeoutMs: Int = 5_000,
        config: IpcConfig = IpcConfig()
    ): IpcConnection? = connectPromise(address, timeoutMs, config).await()
}
