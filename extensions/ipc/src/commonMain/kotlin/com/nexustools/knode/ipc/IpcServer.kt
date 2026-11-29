package com.nexustools.knode.ipc

import com.nexustools.knode.promise.KNodePromise

/**
 * Local IPC server listening on a platform-native endpoint (Win32 Named Pipe on Windows,
 * owner-private `AF_UNIX` domain socket or XPC Mach service on POSIX/JVM, or Node.js IPC net server)
 * and dispatching accepted [IpcConnection]s.
 */
class IpcServer() {
    private val driver = PlatformIpcServerDriver()

    val address: IpcChannelAddress?
        get() = driver.address

    val isRunning: Boolean
        get() = driver.isRunning

    fun start(
        channelName: String,
        runtimeDir: String = "",
        config: IpcConfig = IpcConfig(),
        onClientConnected: (IpcConnection) -> Unit
    ): Boolean {
        if (channelName.isBlank()) {
            return false
        }
        return driver.start(channelName, runtimeDir, config, onClientConnected)
    }

    fun bindPromise(
        channelName: String,
        runtimeDir: String = "",
        config: IpcConfig = IpcConfig(),
        onClientConnected: (IpcConnection) -> Unit
    ): KNodePromise<IpcChannelAddress> {
        if (channelName.isBlank()) {
            return KNodePromise.reject(IpcException("IPC channelName must not be blank.", code = "EINVAL"))
        }
        return driver.startPromise(channelName, runtimeDir, config, onClientConnected)
    }

    suspend fun bindAsync(
        channelName: String,
        runtimeDir: String = "",
        config: IpcConfig = IpcConfig(),
        onClientConnected: (IpcConnection) -> Unit
    ): IpcChannelAddress = bindPromise(channelName, runtimeDir, config, onClientConnected).await()

    fun close() {
        driver.close()
    }

    fun closePromise(): KNodePromise<Unit> = driver.closePromise()

    suspend fun closeAsync() {
        closePromise().await()
    }
}
