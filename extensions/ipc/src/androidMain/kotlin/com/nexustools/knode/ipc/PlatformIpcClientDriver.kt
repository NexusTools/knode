package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.promise.KNodePromise

internal actual object PlatformIpcClientDriver {
    actual fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? = null

    actual fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): KNodePromise<IpcConnection?> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            "Android uses AndroidServiceIpcClient / AndroidServiceIpcBinder instead of desktop pipe/socket drivers."
        )
    )
}
