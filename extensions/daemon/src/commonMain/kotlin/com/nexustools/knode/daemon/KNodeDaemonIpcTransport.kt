package com.nexustools.knode.daemon

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.ipc.IpcChannelAddress
import com.nexustools.knode.ipc.IpcClient
import com.nexustools.knode.ipc.IpcConfig
import com.nexustools.knode.ipc.IpcConnection
import com.nexustools.knode.ipc.IpcExtension
import com.nexustools.knode.ipc.IpcPacket
import com.nexustools.knode.ipc.IpcServer
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Shared [DaemonIpcTransport] implementation backed by `knode:extensions:ipc` ([IpcServer] / [IpcClient])
 * using event-driven Node.js sockets on JS/Wasm and OS-blocking selector/poll/overlapped waits on system targets.
 */
class KNodeDaemonIpcTransport(
    private val config: IpcConfig = IpcConfig()
) : DaemonIpcTransport {

    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val registry = DaemonIpcPendingRegistry(lock)
    private val server = IpcServer()
    private val serverClients = mutableListOf<IpcConnection>()
    private val clientDisposables = mutableListOf<KNodeDisposable>()
    private val serverDisposables = mutableListOf<KNodeDisposable>()
    private val responseFlushedListeners = mutableListOf<(DaemonIpcRequest, DaemonIpcResponse) -> Unit>()
    private var clientConn: IpcConnection? = null
    private var lastEndpoint: String? = null

    override val isSupported: Boolean
        get() = IpcExtension.isSupported

    override val isServerRunning: Boolean
        get() = server.isRunning

    override val isClientConnected: Boolean
        get() = lock.withLock { clientConn?.let { !it.isClosed } == true }

    override val resolvedEndpoint: String?
        get() = server.address?.endpointAddress ?: lock.withLock { lastEndpoint }

    override fun startServer(
        endpointName: String,
        runtimeDir: String,
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean {
        val dir = runtimeDir.ifBlank { defaultRuntimeDir(endpointName) }
        val started = server.start(
            channelName = endpointName,
            runtimeDir = dir,
            config = config
        ) { conn ->
            handleServerConnection(conn, onRequest)
        }
        if (started) {
            lock.withLock {
                lastEndpoint = server.address?.endpointAddress
            }
        }
        return started
    }

    override suspend fun startServerAsync(
        endpointName: String,
        runtimeDir: String,
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean {
        val dir = runtimeDir.ifBlank { defaultRuntimeDir(endpointName) }
        val addr = server.bindAsync(
            channelName = endpointName,
            runtimeDir = dir,
            config = config
        ) { conn ->
            handleServerConnection(conn, onRequest)
        }
        lock.withLock {
            lastEndpoint = addr.endpointAddress
        }
        return true
    }

    override fun stopServer() {
        val (clients, disposables) = lock.withLock {
            val c = serverClients.toList()
            val d = serverDisposables.toList()
            serverClients.clear()
            serverDisposables.clear()
            c to d
        }
        for (disp in disposables) {
            disp.dispose()
        }
        for (c in clients) {
            c.close()
        }
        server.close()
    }

    override fun connectClient(
        endpointName: String,
        runtimeDir: String,
        timeoutMs: Int
    ): Boolean {
        val dir = runtimeDir.ifBlank { defaultRuntimeDir(endpointName) }
        val address = resolveChannelAddress(endpointName, dir)
        val conn = IpcClient.connect(address, timeoutMs = timeoutMs, config = config) ?: return false
        attachClientConnection(conn, address.endpointAddress)
        return true
    }

    override suspend fun connectClientAsync(
        endpointName: String,
        runtimeDir: String,
        timeoutMs: Int
    ): Boolean {
        val dir = runtimeDir.ifBlank { defaultRuntimeDir(endpointName) }
        val address = resolveChannelAddress(endpointName, dir)
        val conn = IpcClient.connectAsync(address, timeoutMs = timeoutMs, config = config) ?: return false
        attachClientConnection(conn, address.endpointAddress)
        return true
    }

    override fun disconnectClient() {
        val (conn, disposables) = lock.withLock {
            val prev = clientConn
            val d = clientDisposables.toList()
            clientConn = null
            clientDisposables.clear()
            prev to d
        }
        for (disp in disposables) {
            disp.dispose()
        }
        conn?.close()
        registry.failAllPending("IPC client disconnected.")
    }

    override suspend fun sendRequest(
        request: DaemonIpcRequest,
        timeoutMs: Long
    ): DaemonIpcResponse {
        val conn = lock.withLock { clientConn }
            ?: return DaemonIpcResponse.error(request.id, "IPC client is not connected.")
        val deferred = registry.registerPending(request.id)
        val packet = IpcPacket(
            id = request.id,
            type = PACKET_TYPE_REQUEST,
            channel = request.op,
            payload = request.toBinaryValue(),
            headers = request.headers
        )
        if (!conn.sendPacket(packet)) {
            registry.removePending(request.id)
            return DaemonIpcResponse.error(request.id, "Failed to transmit IPC request '${request.op}'.")
        }
        return try {
            withTimeout(timeoutMs.coerceAtLeast(50L)) {
                deferred.await()
            }
        } catch (e: TimeoutCancellationException) {
            registry.removePending(request.id)
            DaemonIpcResponse.error(request.id, e.message ?: "IPC request timed out.")
        } catch (e: CancellationException) {
            registry.removePending(request.id)
            throw e
        } catch (t: Throwable) {
            registry.removePending(request.id)
            DaemonIpcResponse.error(request.id, t.message ?: "IPC request failed.")
        }
    }

    override fun publishEvent(event: DaemonIpcEvent): Boolean {
        val targets = lock.withLock { serverClients.filter { !it.isClosed } }
        if (targets.isEmpty()) return false
        val pkt = IpcPacket(
            id = 0L,
            type = PACKET_TYPE_EVENT,
            channel = event.eventName,
            payload = event.toBinaryValue()
        )
        var sentAny = false
        for (conn in targets) {
            if (conn.sendPacket(pkt)) {
                sentAny = true
            }
        }
        return sentAny
    }

    override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit =
        registry.addEventListener(listener)

    override fun onResponseFlushed(listener: (DaemonIpcRequest, DaemonIpcResponse) -> Unit): () -> Unit {
        lock.withLock {
            responseFlushedListeners.add(listener)
        }
        return {
            lock.withLock {
                responseFlushedListeners.remove(listener)
            }
        }
    }

    override fun close() {
        super.close()
        registry.clearEventListeners()
        lock.withLock {
            responseFlushedListeners.clear()
        }
        scope.cancel()
    }

    private fun attachClientConnection(conn: IpcConnection, endpointAddress: String) {
        val oldClient = lock.withLock {
            val prev = clientConn
            clientConn = conn
            lastEndpoint = endpointAddress
            prev
        }
        oldClient?.close()

        val pktDisp = conn.onPacket { pkt ->
            handleClientPacket(pkt)
        }
        val closeDisp = conn.onClose {
            registry.failAllPending("IPC connection closed.")
        }
        lock.withLock {
            clientDisposables.add(pktDisp)
            clientDisposables.add(closeDisp)
        }
        PlatformDaemonIpcReceiveDriver.attach(scope, conn) { error ->
            registry.failAllPending(error.message ?: "IPC receive error.")
        }
    }

    private fun handleServerConnection(
        conn: IpcConnection,
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ) {
        lock.withLock {
            serverClients.add(conn)
        }
        val pktDisp = conn.onPacket { pkt ->
            if (pkt.type == PACKET_TYPE_REQUEST) {
                val decoded = DaemonIpcRequest.fromBinaryValue(pkt.payload)
                    ?: DaemonIpcRequest(id = pkt.id, op = pkt.channel, payload = pkt.payload, headers = pkt.headers)
                scope.launch {
                    val response = try {
                        onRequest(decoded)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        DaemonIpcResponse.error(decoded.id, t.message ?: "Server request error")
                    }
                    conn.sendPacket(
                        IpcPacket(
                            id = decoded.id,
                            type = PACKET_TYPE_RESPONSE,
                            channel = decoded.op,
                            payload = response.toBinaryValue(),
                            replyToId = decoded.id,
                            error = response.error
                        )
                    )
                    val flushListeners = lock.withLock { responseFlushedListeners.toList() }
                    for (listener in flushListeners) {
                        listener(decoded, response)
                    }
                }
            }
        }
        val closeDisp = conn.onClose {
            lock.withLock {
                serverClients.remove(conn)
            }
        }
        lock.withLock {
            serverDisposables.add(pktDisp)
            serverDisposables.add(closeDisp)
        }
        PlatformDaemonIpcReceiveDriver.attach(scope, conn) { error ->
            registry.failAllPending(error.message ?: "IPC receive error.")
        }
    }

    private fun handleClientPacket(pkt: IpcPacket) {
        when (pkt.type) {
            PACKET_TYPE_RESPONSE -> {
                val replyId = pkt.replyToId ?: pkt.id
                val resp = DaemonIpcResponse.fromBinaryValue(pkt.payload)
                    ?: DaemonIpcResponse(
                        replyToId = replyId,
                        ok = pkt.error == null,
                        payload = pkt.payload,
                        error = pkt.error
                    )
                registry.completePending(replyId, resp)
            }
            PACKET_TYPE_EVENT -> {
                val ev = DaemonIpcEvent.fromBinaryValue(pkt.payload)
                    ?: DaemonIpcEvent(eventName = pkt.channel, payload = pkt.payload)
                registry.dispatchEvent(ev)
            }
        }
    }

    private fun resolveChannelAddress(endpointName: String, runtimeDir: String): IpcChannelAddress {
        val trimmed = endpointName.trim()
        return when {
            trimmed.startsWith("\\\\.\\pipe\\") -> IpcChannelAddress(
                transportKind = IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE,
                endpointAddress = trimmed
            )
            trimmed.startsWith("/") && trimmed.endsWith(".sock") -> IpcChannelAddress(
                transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                endpointAddress = trimmed
            )
            else -> IpcChannelAddress.resolveDesktopEndpoint(
                channelName = trimmed,
                runtimeDir = runtimeDir
            )
        }
    }

    private fun defaultRuntimeDir(endpointName: String): String {
        val clean = endpointName.trim().ifEmpty { "daemon" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return KNodePath.join(KNodeOs.tmpdir(), "knode-daemon-$clean")
    }

    companion object {
        private const val PACKET_TYPE_REQUEST: String = "daemon.req"
        private const val PACKET_TYPE_RESPONSE: String = "daemon.res"
        private const val PACKET_TYPE_EVENT: String = "daemon.event"
    }
}
