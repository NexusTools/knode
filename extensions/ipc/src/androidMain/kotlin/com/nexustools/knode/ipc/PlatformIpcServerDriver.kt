package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.promise.KNodePromise

internal actual class PlatformIpcServerDriver actual constructor() {
    actual val address: IpcChannelAddress? = null
    actual val isRunning: Boolean = false

    actual fun start(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): Boolean {
        throw KNodeUnsupportedCapabilityException(
            "Android exposes Binder services via AndroidServiceIpcBinder rather than desktop IpcServer."
        )
    }

    actual fun startPromise(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): KNodePromise<IpcChannelAddress> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            "Android exposes Binder services via AndroidServiceIpcBinder rather than desktop IpcServer."
        )
    )

    actual fun close() {}

    actual fun closePromise(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
}
