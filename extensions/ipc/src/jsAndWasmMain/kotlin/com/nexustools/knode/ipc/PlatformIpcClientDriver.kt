package com.nexustools.knode.ipc

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal actual object PlatformIpcClientDriver {
    private fun requireNodeNet(): KNodeNetModule {
        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.NET)) {
            throw KNodeUnsupportedCapabilityException(
                "Local OS IPC requires a Node.js runtime with node:net enabled; browser environments cannot open pipes or domain sockets."
            )
        }
        return KNodeModuleRegistry.getOrLoad(KNodeModuleId.NET) as? KNodeNetModule
            ?: throw KNodeUnsupportedCapabilityException("Registered node:net module does not implement KNodeNetModule.")
    }

    actual fun connect(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): IpcConnection? {
        val netModule = requireNodeNet()
        if (address.endpointAddress.isBlank()) return null
        val socket = netModule.connect(
            KNodeNetConnectOptions(
                path = address.endpointAddress,
                timeoutMs = timeoutMs.coerceAtLeast(0).toLong()
            )
        )
        return NodeJsIpcConnection(socket, config.maxPacketBytes)
    }

    actual fun connectPromise(
        address: IpcChannelAddress,
        timeoutMs: Int,
        config: IpcConfig
    ): KNodePromise<IpcConnection?> {
        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.NET)) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException(
                    "Local OS IPC requires a Node.js runtime with node:net enabled; browser environments cannot open pipes or domain sockets."
                )
            )
        }
        if (address.endpointAddress.isBlank()) {
            return KNodePromise.resolve(null)
        }
        val netModule = requireNodeNet()
        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        val resolvers = KNodePromise.withResolvers<IpcConnection?>(loop)
        var settled = false
        var timer: KNodeTimerHandle? = null
        var connectSub: KNodeDisposable? = null
        var errorSub: KNodeDisposable? = null

        val socket = netModule.connect(
            KNodeNetConnectOptions(
                path = address.endpointAddress,
                timeoutMs = timeoutMs.coerceAtLeast(0).toLong()
            )
        )
        val conn = NodeJsIpcConnection(socket, config.maxPacketBytes)

        fun finish(result: IpcConnection?) {
            if (settled) return
            settled = true
            timer?.cancel()
            connectSub?.dispose()
            errorSub?.dispose()
            if (result == null) {
                conn.close()
            }
            resolvers.resolve(result)
        }

        connectSub = socket.onConnect { finish(conn) }
        errorSub = socket.onError { finish(null) }
        if (timeoutMs > 0) {
            timer = loop.setTimeout(timeoutMs.toLong()) { finish(null) }
        }
        if (!socket.connecting && !socket.destroyed) {
            finish(conn)
        }
        return resolvers.promise
    }
}
