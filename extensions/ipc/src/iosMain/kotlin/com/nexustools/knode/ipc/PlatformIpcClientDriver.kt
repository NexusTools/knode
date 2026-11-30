package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.promise.KNodePromise

internal actual object PlatformIpcClientDriver {
    actual fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? {
        throw KNodeUnsupportedCapabilityException("Desktop OS IPC endpoints are not supported on iOS.")
    }

    actual fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): KNodePromise<IpcConnection?> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException("Desktop OS IPC endpoints are not supported on iOS.")
    )
}
