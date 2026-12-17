package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Deterministic in-memory [DaemonIpcTransport] encoding/decoding frames via `knode:extensions:binarycodecs`
 * [BinaryJson] so tests exercise full serialization fidelity without OS sockets or pipes.
 */
class InMemoryDaemonIpcTransport : DaemonIpcTransport {

    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val eventListeners = mutableListOf<(DaemonIpcEvent) -> Unit>()
    private val responseFlushedListeners = mutableListOf<(DaemonIpcRequest, DaemonIpcResponse) -> Unit>()
    private var serverHandler: (suspend (DaemonIpcRequest) -> DaemonIpcResponse)? = null
    private var serverActive: Boolean = false
    private var clientConnected: Boolean = false
    private var endpoint: String? = null

    override val isSupported: Boolean = true

    override val isServerRunning: Boolean
        get() = lock.withLock { serverActive }

    override val isClientConnected: Boolean
        get() = lock.withLock { clientConnected }

    override val resolvedEndpoint: String?
        get() = lock.withLock { endpoint }

    override fun startServer(
        endpointName: String,
        runtimeDir: String,
        onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ): Boolean {
        if (endpointName.isBlank()) return false
        lock.withLock {
            serverHandler = onRequest
            serverActive = true
            endpoint = "memory://$endpointName"
        }
        return true
    }

    override fun stopServer() {
        lock.withLock {
            serverActive = false
            serverHandler = null
        }
    }

    override fun connectClient(
        endpointName: String,
        runtimeDir: String,
        timeoutMs: Int
    ): Boolean {
        if (endpointName.isBlank()) return false
        return lock.withLock {
            if (!serverActive) {
                false
            } else {
                clientConnected = true
                endpoint = "memory://$endpointName"
                true
            }
        }
    }

    override fun disconnectClient() {
        lock.withLock {
            clientConnected = false
        }
    }

    override suspend fun sendRequest(
        request: DaemonIpcRequest,
        timeoutMs: Long
    ): DaemonIpcResponse {
        val handler = lock.withLock {
            if (!clientConnected || !serverActive) null else serverHandler
        } ?: return DaemonIpcResponse.error(
            replyToId = request.id,
            message = "InMemoryDaemonIpcTransport is not connected."
        )

        val encodedReq = BinaryJson.encodeValue(request.toBinaryValue())
        val decodedReqBv = BinaryJson.decodeValueOrNull(encodedReq)
        val wireRequest = decodedReqBv?.let { DaemonIpcRequest.fromBinaryValue(it) } ?: request

        val deferred = CompletableDeferred<DaemonIpcResponse>()
        scope.launch {
            var resolvedResp: DaemonIpcResponse? = null
            try {
                val resp = handler(wireRequest)
                val encodedResp = BinaryJson.encodeValue(resp.toBinaryValue())
                val decodedRespBv = BinaryJson.decodeValueOrNull(encodedResp)
                val wireResp = decodedRespBv?.let { DaemonIpcResponse.fromBinaryValue(it) } ?: resp
                resolvedResp = wireResp
                deferred.complete(wireResp)
            } catch (t: Throwable) {
                val errResp = DaemonIpcResponse.error(
                    replyToId = request.id,
                    message = t.message ?: t::class.simpleName ?: "IPC request failed"
                )
                resolvedResp = errResp
                deferred.complete(errResp)
            } finally {
                val finalResp = resolvedResp
                if (finalResp != null) {
                    val listeners = lock.withLock { responseFlushedListeners.toList() }
                    for (listener in listeners) {
                        listener(wireRequest, finalResp)
                    }
                }
            }
        }
        return withTimeout(timeoutMs.coerceAtLeast(50L)) {
            deferred.await()
        }
    }

    override fun publishEvent(event: DaemonIpcEvent): Boolean {
        val canDeliver = lock.withLock { serverActive }
        if (!canDeliver) return false
        val encoded = BinaryJson.encodeValue(event.toBinaryValue())
        val decoded = BinaryJson.decodeValueOrNull(encoded)?.let { DaemonIpcEvent.fromBinaryValue(it) } ?: event
        val listeners = lock.withLock { eventListeners.toList() }
        for (listener in listeners) {
            listener(decoded)
        }
        return true
    }

    override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit {
        lock.withLock {
            eventListeners.add(listener)
        }
        return {
            lock.withLock {
                eventListeners.remove(listener)
            }
        }
    }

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
        lock.withLock {
            eventListeners.clear()
            responseFlushedListeners.clear()
        }
        scope.cancel()
    }
}
