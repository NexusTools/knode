package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible TLS listening server returned by `tls.createServer`.
 */
open class TlsServer internal constructor(
    private val tlsOptions: KNodeTlsOptions
) : KNodeEventEmitter(), KNodeNetServer {
    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private var ownerLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var listenerHandle: TlsTransportListener? = null
    private var listeningFlag = false
    private var closedFlag = false
    private var activeConnections = 0
    private var reffedFlag = true
    private var refHeld = false
    private var abortDisposable: KNodeDisposable? = null

    override var maxConnections: Int? = null

    override val listening: Boolean
        get() = lock.withLock { listeningFlag }

    override val isDisposed: Boolean
        get() = lock.withLock { closedFlag }

    internal fun onSecureConnection(listener: (KNodeTlsSocket) -> Unit): KNodeDisposable =
        subscribe("secureConnection", KNodeEventListener { args ->
            val s = args.firstOrNull() as? KNodeTlsSocket ?: return@KNodeEventListener
            listener(s)
        })

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer {
        if (listeningListener != null) onListening(listeningListener)
        val loop = KNodeEventLoop.current()
        ownerLoop = loop
        if (lock.withLock { listeningFlag || closedFlag }) return this

        val host = options.host ?: "0.0.0.0"
        val bound = try {
            PlatformTls.listenTls(tlsOptions, host, options.port, options.backlog, options.exclusive, options.ipv6Only)
        } catch (err: Throwable) {
            loop.enqueuePendingCallback { emit("error", err) }
            return this
        }
        lock.withLock {
            listenerHandle = bound
            listeningFlag = true
            if (reffedFlag && !refHeld) {
                refHeld = true
                loop.addRef()
            }
        }
        options.signal?.let { sig ->
            if (sig.aborted) {
                close()
                return this
            }
            val disp = sig.addAbortListener { close() }
            val disposeNow = lock.withLock {
                if (closedFlag) true else {
                    abortDisposable = disp
                    false
                }
            }
            if (disposeNow) disp.dispose()
        }
        loop.enqueuePendingCallback { emit("listening") }
        scope.launch {
            while (lock.withLock { listeningFlag && !closedFlag }) {
                val completeHandshake = try {
                    bound.acceptPending()
                } catch (err: TlsClientHandshakeException) {
                    if (lock.withLock { listeningFlag && !closedFlag }) {
                        val cause = err.cause ?: err
                        loop.enqueuePendingCallback {
                            if (listenerCount("tlsClientError") > 0) {
                                emit("tlsClientError", cause)
                            }
                        }
                    }
                    continue
                } catch (err: Throwable) {
                    if (lock.withLock { listeningFlag && !closedFlag }) {
                        loop.enqueuePendingCallback { emit("error", err) }
                    }
                    break
                } ?: break

                scope.launch {
                    val conn = try {
                        completeHandshake()
                    } catch (err: TlsClientHandshakeException) {
                        if (lock.withLock { listeningFlag && !closedFlag }) {
                            val cause = err.cause ?: err
                            loop.enqueuePendingCallback {
                                if (listenerCount("tlsClientError") > 0) {
                                    emit("tlsClientError", cause)
                                }
                            }
                        }
                        return@launch
                    } catch (err: Throwable) {
                        if (lock.withLock { listeningFlag && !closedFlag }) {
                            loop.enqueuePendingCallback { emit("error", err) }
                        }
                        return@launch
                    }

                    val maxConn = maxConnections
                    if (maxConn != null && lock.withLock { activeConnections >= maxConn }) {
                        conn.close()
                        return@launch
                    }
                    loop.enqueuePendingCallback {
                        if (lock.withLock { !listeningFlag || closedFlag }) {
                            conn.close()
                            return@enqueuePendingCallback
                        }
                        lock.withLock { activeConnections++ }
                        val socket = TLSSocket(conn, allowHalfOpen = tlsOptions.allowHalfOpen)
                        socket.onClose {
                            lock.withLock { activeConnections = (activeConnections - 1).coerceAtLeast(0) }
                        }
                        emit("connection", socket)
                        emit("secureConnection", socket)
                    }
                }
            }
        }
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        val (already, handleToClose, toDisposeAbort) = lock.withLock {
            if (!listeningFlag && closedFlag) Triple(true, null, null) else {
                listeningFlag = false
                closedFlag = true
                val h = listenerHandle
                listenerHandle = null
                val abort = abortDisposable
                abortDisposable = null
                Triple(false, h, abort)
            }
        }
        toDisposeAbort?.dispose()
        val loop = ownerLoop
        if (already) return KNodePromise.resolve(Unit, loop)
        handleToClose?.close()
        scope.cancel()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        loop.enqueuePendingCallback {
            emit("close")
            resolvers.resolve(Unit)
            releaseLoopRef()
        }
        return resolvers.promise
    }

    override fun address(): KNodeSocketAddress? = lock.withLock { listenerHandle?.boundAddress }

    override fun getConnections(): KNodePromise<Int> =
        KNodePromise.resolve(lock.withLock { activeConnections }, KNodeEventLoop.current())

    override fun ref(): KNodeNetServer {
        lock.withLock {
            reffedFlag = true
            if (listeningFlag && !refHeld) {
                refHeld = true
                ownerLoop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeNetServer {
        lock.withLock {
            reffedFlag = false
            if (refHeld) {
                refHeld = false
                ownerLoop.removeRef()
            }
        }
        return this
    }

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        subscribe("connection", KNodeEventListener { args ->
            val s = args.firstOrNull() as? KNodeNetSocket ?: return@KNodeEventListener
            listener(s)
        })

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun dispose() {
        close()
    }

    private fun releaseLoopRef() {
        lock.withLock {
            if (refHeld) {
                refHeld = false
                ownerLoop.removeRef()
            }
        }
    }
}
