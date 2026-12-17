@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.concurrent.atomics.AtomicBoolean
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal actual class PlatformIpcServerDriver actual constructor() {

    private var server: KNodeNetServer? = null
    private var boundAddress: IpcChannelAddress? = null
    private val runningFlag = AtomicBoolean(false)

    actual val address: IpcChannelAddress?
        get() = boundAddress

    actual val isRunning: Boolean
        get() = runningFlag.load() && server?.listening == true

    private fun requireNodeNet(): KNodeNetModule {
        if (!IpcPlatformExtensionInfo.isSupported) {
            throw KNodeUnsupportedCapabilityException(
                "Local OS IPC servers require a Node.js runtime with node:net enabled; browser environments cannot bind pipes or domain sockets."
            )
        }
        return KNodeModuleRegistry.getOrLoad(KNodeModuleId.NET) as? KNodeNetModule
            ?: throw KNodeUnsupportedCapabilityException("Registered node:net module does not implement KNodeNetModule.")
    }

    private fun isEnoent(error: Throwable): Boolean {
        if (error is KNodeException && error.code == "ENOENT") return true
        return error.message.orEmpty().contains("ENOENT")
    }

    private fun unlinkSocketIfPresent(fs: KNodeFsModule, path: String) {
        try {
            fs.unlinkSync(path)
        } catch (t: Throwable) {
            if (!isEnoent(t)) {
                throw IpcException("Failed to unlink IPC socket '$path'.", code = "EIO", cause = t)
            }
        }
    }

    private fun prepareUnixEndpointDir(endpoint: IpcChannelAddress) {
        if (endpoint.transportKind != IpcChannelAddress.TRANSPORT_UNIX_SOCKET) return
        val fs = KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule
            ?: throw KNodeUnsupportedCapabilityException("Node.js node:fs module is required to prepare UNIX IPC directories.")
        val path = endpoint.endpointAddress
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            try {
                fs.mkdirSync(parent, KNodeFsMkdirOptions(recursive = true, mode = 0x1C0))
                fs.chmodSync(parent, 0x1C0)
            } catch (t: Throwable) {
                throw IpcException("Failed to prepare IPC socket directory '$parent'.", code = "EACCES", cause = t)
            }
        }
        unlinkSocketIfPresent(fs, path)
    }

    private fun applySocketPermissions(endpoint: IpcChannelAddress) {
        if (endpoint.transportKind != IpcChannelAddress.TRANSPORT_UNIX_SOCKET) return
        val fs = KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule
            ?: throw KNodeUnsupportedCapabilityException("Node.js node:fs module is required to secure UNIX IPC sockets.")
        try {
            fs.chmodSync(endpoint.endpointAddress, 0x180)
        } catch (t: Throwable) {
            throw IpcException("Failed to apply permissions on IPC socket '${endpoint.endpointAddress}'.", code = "EACCES", cause = t)
        }
    }

    actual fun start(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): Boolean {
        val netModule = requireNodeNet()
        close()
        val resolved = IpcChannelAddress.resolveDesktopEndpoint(channelName, runtimeDir)
        prepareUnixEndpointDir(resolved)

        val srv = netModule.createServer(KNodeNetServerOptions()) { clientSocket ->
            onClientConnected(NodeJsIpcConnection(clientSocket, config.maxPacketBytes))
        }
        srv.onListening {
            applySocketPermissions(resolved)
        }
        server = srv
        boundAddress = resolved
        runningFlag.store(true)
        srv.listen(KNodeNetListenOptions(path = resolved.endpointAddress))
        return true
    }

    actual fun startPromise(
        channelName: String,
        runtimeDir: String,
        config: IpcConfig,
        onClientConnected: (IpcConnection) -> Unit
    ): KNodePromise<IpcChannelAddress> {
        if (!IpcPlatformExtensionInfo.isSupported) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException(
                    "Local OS IPC servers require a Node.js runtime with node:net enabled; browser environments cannot bind pipes or domain sockets."
                )
            )
        }
        val netModule = requireNodeNet()
        close()

        val resolved = IpcChannelAddress.resolveDesktopEndpoint(channelName, runtimeDir)
        prepareUnixEndpointDir(resolved)

        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        val resolvers = KNodePromise.withResolvers<IpcChannelAddress>(loop)
        var settled = false
        var listenSub: KNodeDisposable? = null
        var errorSub: KNodeDisposable? = null

        val srv = netModule.createServer(KNodeNetServerOptions()) { clientSocket ->
            onClientConnected(NodeJsIpcConnection(clientSocket, config.maxPacketBytes))
        }
        server = srv
        boundAddress = resolved

        listenSub = srv.onListening {
            if (settled) return@onListening
            settled = true
            listenSub?.dispose()
            errorSub?.dispose()
            try {
                applySocketPermissions(resolved)
            } catch (t: Throwable) {
                close()
                resolvers.reject(t)
                return@onListening
            }
            runningFlag.store(true)
            resolvers.resolve(resolved)
        }
        errorSub = srv.onError { err ->
            if (settled) return@onError
            settled = true
            listenSub?.dispose()
            errorSub?.dispose()
            close()
            resolvers.reject(IpcException("Node.js IPC server failed to listen on '${resolved.endpointAddress}'.", cause = err))
        }

        srv.listen(KNodeNetListenOptions(path = resolved.endpointAddress))
        return resolvers.promise
    }

    actual fun close() {
        runningFlag.store(false)
        val prevAddr = boundAddress
        boundAddress = null
        val srv = server
        server = null
        srv?.close()
        if (prevAddr?.transportKind == IpcChannelAddress.TRANSPORT_UNIX_SOCKET) {
            val fs = KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule
            if (fs != null) {
                unlinkSocketIfPresent(fs, prevAddr.endpointAddress)
            }
        }
    }

    actual fun closePromise(): KNodePromise<Unit> {
        runningFlag.store(false)
        val prevAddr = boundAddress
        boundAddress = null
        val srv = server ?: return KNodePromise.resolve(Unit)
        server = null
        return srv.close().then {
            if (prevAddr?.transportKind == IpcChannelAddress.TRANSPORT_UNIX_SOCKET) {
                val fs = KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule
                if (fs != null) {
                    unlinkSocketIfPresent(fs, prevAddr.endpointAddress)
                }
            }
        }
    }
}
