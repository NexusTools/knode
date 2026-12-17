package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

internal actual object PlatformIpcClientDriver {
    actual fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? {
        return when (address.transportKind) {
            IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE -> {
                if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                    JvmFallbackNamedPipeClientConnection.connect(address.endpointAddress, timeoutMs, config)
                } else {
                    null
                }
            }
            IpcChannelAddress.TRANSPORT_UNIX_SOCKET ->
                JvmUnixDomainSocketBridge.connect(address.endpointAddress, timeoutMs, config)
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
