package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible [KNodeNetServer] TCP and IPC listening server implementation.
 */
open class Server(
    private val options: KNodeNetServerOptions = KNodeNetServerOptions()
) : KNodeEventEmitter(), KNodeNetServer {
    private val serverLock = KNodePlatformLock()
    private val acceptScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private var ownerLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var listenerHandle: NetTransportListener? = null
    private var activeConnections = 0
    private var listeningFlag = false
    private var closedFlag = false
    private var reffedFlag = true
    private var activeRefHeld = false
    private var abortDisposable: KNodeDisposable? = null

    override var maxConnections: Int? = null

    override val listening: Boolean
        get() = serverLock.withLock { listeningFlag }

    override val isDisposed: Boolean
        get() = serverLock.withLock { closedFlag }

    override fun listen(
        options: KNodeNetListenOptions,
        listeningListener: (() -> Unit)?
    ): KNodeNetServer {
        if (listeningListener != null) {
            onListening(listeningListener)
        }
        val loop = KNodeEventLoop.current()
        ownerLoop = loop
        val skipListen = serverLock.withLock {
            listeningFlag || closedFlag
        }
        if (skipListen) return this

        val pathTarget = options.path
        val boundListener = try {
            if (pathTarget != null) {
                PlatformNet.listenIpc(pathTarget, options.backlog)
            } else {
                PlatformNet.listenTcp(options)
            }
        } catch (err: Throwable) {
            loop.enqueuePendingCallback { emit("error", err) }
            return this
        }

        serverLock.withLock {
            listenerHandle = boundListener
            listeningFlag = true
            if (reffedFlag && !activeRefHeld) {
                activeRefHeld = true
                loop.addRef()
            }
        }

        options.signal?.let { sig ->
            if (sig.aborted) {
                close()
                return this
            }
            val disp = sig.addAbortListener { close() }
            val disposeNow = serverLock.withLock {
                if (closedFlag) {
                    true
                } else {
                    abortDisposable = disp
                    false
                }
            }
            if (disposeNow) disp.dispose()
        }

        loop.enqueuePendingCallback {
            emit("listening")
        }

        acceptScope.launch {
            while (serverLock.withLock { listeningFlag && !closedFlag }) {
                val conn = try {
                    boundListener.acceptNext()
                } catch (err: Throwable) {
                    if (serverLock.withLock { listeningFlag && !closedFlag }) {
                        loop.enqueuePendingCallback { emit("error", err) }
                    }
                    break
                } ?: break

                val maxConn = maxConnections
                val currentCount = serverLock.withLock { activeConnections }
                if (maxConn != null && currentCount >= maxConn) {
                    conn.close()
                    continue
                }

                loop.enqueuePendingCallback {
                    serverLock.withLock { activeConnections++ }
                    val socket = Socket(
                        accepted = conn,
                        allowHalfOpen = this@Server.options.allowHalfOpen,
                        noDelay = this@Server.options.noDelay,
                        keepAlive = this@Server.options.keepAlive,
                        keepAliveInitialDelayMs = this@Server.options.keepAliveInitialDelayMs,
                        pauseOnConnect = this@Server.options.pauseOnConnect
                    )
                    socket.onClose {
                        serverLock.withLock { activeConnections = (activeConnections - 1).coerceAtLeast(0) }
                    }
                    emit("connection", socket)
                }
            }
        }
        return this
    }

    override fun listen(
        port: Int,
        host: String,
        listeningListener: (() -> Unit)?
    ): KNodeNetServer = listen(
        KNodeNetListenOptions(port = port, host = host),
        listeningListener
    )

    override fun close(): KNodePromise<Unit> {
        val (alreadyClosed, handleToClose, toDisposeAbort) = serverLock.withLock {
            if (!listeningFlag && closedFlag) {
                Triple(true, null, null)
            } else {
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
        if (alreadyClosed) return KNodePromise.resolve(Unit, loop)
        handleToClose?.close()
        acceptScope.cancel()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        loop.enqueuePendingCallback {
            emit("close")
            resolvers.resolve(Unit)
            releaseLoopRef()
        }
        return resolvers.promise
    }

    override fun address(): KNodeSocketAddress? =
        serverLock.withLock { listenerHandle?.boundAddress }

    override fun getConnections(): KNodePromise<Int> =
        KNodePromise.resolve(serverLock.withLock { activeConnections }, ownerLoop)

    override fun ref(): KNodeNetServer {
        serverLock.withLock {
            reffedFlag = true
            if (listeningFlag && !activeRefHeld) {
                activeRefHeld = true
                ownerLoop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeNetServer {
        serverLock.withLock {
            reffedFlag = false
            if (activeRefHeld) {
                activeRefHeld = false
                ownerLoop.removeRef()
            }
        }
        return this
    }

    override fun dispose() {
        close()
    }

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        subscribe("connection", KNodeEventListener { args ->
            val sock = args.firstOrNull() as? KNodeNetSocket ?: return@KNodeEventListener
            listener(sock)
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

    private fun releaseLoopRef() {
        serverLock.withLock {
            if (activeRefHeld) {
                activeRefHeld = false
                ownerLoop.removeRef()
            }
        }
    }
}
