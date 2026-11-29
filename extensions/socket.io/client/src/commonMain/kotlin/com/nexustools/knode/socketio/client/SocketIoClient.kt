package com.nexustools.knode.socketio.client

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.socketio.common.SioParser

/**
 * High-level Socket.IO v4 client entry point unifying shared manager multiplexing,
 * namespace selection, reconnection, acknowledgements, and GenericUI `SocketIoClient` API parity.
 */
open class SocketIoClient(
    val url: String,
    val options: SocketIoClientOptions = SocketIoClientOptions()
) : KNodeDisposable {
    val manager: SocketIoManager = resolveManager(url, options)
    val defaultSocket: SocketIoClientSocket = manager.socket(resolveNamespace(url, options), options.auth)
    val eventLoop: KNodeEventLoop = manager.eventLoop

    private var disposedFlag: Boolean = false

    override val isDisposed: Boolean
        get() = disposedFlag

    val isConnected: Boolean
        get() = defaultSocket.connected

    val socketId: String?
        get() = defaultSocket.id

    val engineSocketId: String?
        get() = manager.engineSocketId

    val activeTransportName: String?
        get() = manager.activeTransportName

    init {
        if (options.autoConnect) {
            // Explicit connect()/connectAsync()/connectAwait() starts I/O cleanly when invoked.
        }
    }

    fun socket(
        namespace: String,
        auth: Map<String, Any?> = options.auth
    ): SocketIoClientSocket = manager.socket(namespace, auth)

    fun connect(): KNodePromise<SocketIoClientSocket> =
        defaultSocket.connectAsync()

    suspend fun connectAwait(): SocketIoClientSocket =
        defaultSocket.connectAwait()

    fun disconnect(): SocketIoClient {
        defaultSocket.disconnect()
        return this
    }

    fun volatile(): SocketIoEmitBuilder = defaultSocket.volatile()

    fun timeout(timeoutMs: Long): SocketIoEmitBuilder = defaultSocket.timeout(timeoutMs)

    fun on(event: String, listener: (List<Any?>) -> Unit): KNodeDisposable =
        defaultSocket.on(event, listener)

    fun once(event: String, listener: (List<Any?>) -> Unit): KNodeDisposable =
        defaultSocket.once(event, listener)

    fun off(event: String): SocketIoClient {
        defaultSocket.off(event)
        return this
    }

    fun onWithAck(
        event: String,
        listener: (args: List<Any?>, reply: (List<Any?>) -> Unit) -> Unit
    ): KNodeDisposable = defaultSocket.onWithAck(event, listener)

    fun onAny(listener: (event: String, args: List<Any?>) -> Unit): KNodeDisposable =
        defaultSocket.onAny(listener)

    fun onConnect(listener: () -> Unit): KNodeDisposable =
        defaultSocket.onConnect(listener)

    fun onDisconnect(listener: (String) -> Unit): KNodeDisposable =
        defaultSocket.onDisconnect(listener)

    fun onConnectError(listener: (Throwable) -> Unit): KNodeDisposable =
        defaultSocket.onConnectError(listener)

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        defaultSocket.onError(listener)

    fun onReconnectAttempt(listener: (Int) -> Unit): KNodeDisposable =
        manager.onReconnectAttempt(listener)

    fun onReconnect(listener: (Int) -> Unit): KNodeDisposable =
        manager.onReconnect(listener)

    fun onReconnectFailed(listener: () -> Unit): KNodeDisposable =
        manager.onReconnectFailed(listener)

    fun onUpgrade(listener: (String) -> Unit): KNodeDisposable =
        manager.onUpgrade(listener)

    fun emit(event: String, vararg args: Any?): SocketIoClient {
        defaultSocket.emit(event, *args)
        return this
    }

    fun emitWithAck(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null,
        callback: (error: Throwable?, responseArgs: List<Any?>) -> Unit
    ) {
        defaultSocket.emitWithAck(event, *args, timeoutMs = timeoutMs, callback = callback)
    }

    fun emitWithAckPromise(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null
    ): KNodePromise<List<Any?>> =
        defaultSocket.emitWithAckPromise(event, *args, timeoutMs = timeoutMs)

    suspend fun emitWithAckAwait(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null
    ): List<Any?> =
        defaultSocket.emitWithAckAwait(event, *args, timeoutMs = timeoutMs)

    override fun dispose() {
        if (disposedFlag) return
        disposedFlag = true
        manager.close()
        evictManager(manager)
    }

    companion object {
        private val cacheLock = KNodePlatformLock()
        private val cachedManagers = LinkedHashMap<String, SocketIoManager>()

        private fun resolveNamespace(url: String, options: SocketIoClientOptions): String {
            if (options.namespace.isNotEmpty() && options.namespace != "/") {
                return SioParser.normalizeNamespace(options.namespace)
            }
            val parsed = URL(url)
            val urlPath = parsed.pathname
            return if (urlPath.isNotEmpty() && urlPath != "/") SioParser.normalizeNamespace(urlPath) else "/"
        }

        private fun resolveManager(url: String, options: SocketIoClientOptions): SocketIoManager {
            val parsed = URL(url)
            if (!options.multiplex || options.forceNew) {
                return SocketIoManager(url, options)
            }
            val key = "${parsed.protocol}//${parsed.host}${SioParser.normalizeNamespace(options.path)}"
            return cacheLock.withLock {
                val existing = cachedManagers[key]
                if (existing != null && !existing.isClosed) {
                    existing
                } else {
                    SocketIoManager(url, options).also { cachedManagers[key] = it }
                }
            }
        }

        private fun evictManager(manager: SocketIoManager) {
            cacheLock.withLock {
                val iter = cachedManagers.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().value === manager) {
                        iter.remove()
                    }
                }
            }
        }

        fun connect(
            url: String,
            options: SocketIoClientOptions = SocketIoClientOptions()
        ): SocketIoClient = SocketIoClient(url, options).also { it.connect() }
    }
}
