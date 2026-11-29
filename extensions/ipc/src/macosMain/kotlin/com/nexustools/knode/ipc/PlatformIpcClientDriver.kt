package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

internal actual object PlatformIpcClientDriver {
    actual fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? {
        if (address.endpointAddress.isBlank()) return null
        return when (address.transportKind) {
            IpcChannelAddress.TRANSPORT_MACOS_XPC_MACH ->
                MacosXpcListenerSupport.connectMachService(address.endpointAddress, config)

            IpcChannelAddress.TRANSPORT_UNIX_SOCKET ->
                MacosUnixSocketSupport.connect(address.endpointAddress, timeoutMs, config)

            else -> null
        }
    }

    actual fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): KNodePromise<IpcConnection?> = IpcAsyncExecutor.submitPromise {
        connect(address, timeoutMs, config)
    }
}
