package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeHttp2Server] accepting HTTP/2 sessions over cleartext TCP (`h2c`)
 * or TLS with `h2` ALPN negotiation.
 */
open class Http2Server internal constructor(
    private val transportServer: KNodeNetServer,
    private val wireFactory: Http2WireFactory,
    private val serverOptions: KNodeHttp2ServerOptions
) : KNodeEventEmitter(), KNodeHttp2Server {
    private val lock = KNodePlatformLock()
    private val activeSessions = HashSet<Http2Session>()
    private var closedFlag = false

    override val listening: Boolean
        get() = transportServer.listening

    override val isDisposed: Boolean
        get() = lock.withLock { closedFlag }

    init {
        transportServer.onConnection { socket ->
            if (lock.withLock { closedFlag }) {
                socket.destroy()
                return@onConnection
            }
            val session = Http2Session(
                wireCodec = wireFactory.createCodec(serverOptions.settings),
                isServer = true,
                initialSettings = serverOptions.settings
            ) { stream, hdrs ->
                emit("stream", stream, hdrs)
            }
            lock.withLock { activeSessions.add(session) }
            session.onClose {
                lock.withLock { activeSessions.remove(session) }
            }
            emit("session", session)
            session.attachSocket(socket)
        }
        transportServer.onListening { emit("listening") }
        transportServer.onError { err -> emit("error", err) }
        transportServer.onClose { emit("close") }
    }

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttp2Server {
        if (listeningListener != null) {
            subscribe("listening", KNodeEventListener { listeningListener() })
        }
        transportServer.listen(options, null)
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttp2Server =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        val sessions = lock.withLock {
            closedFlag = true
            activeSessions.toList()
        }
        for (sess in sessions) {
            sess.destroy(null, 0)
        }
        return transportServer.close()
    }

    override fun address(): KNodeSocketAddress? = transportServer.address()

    override fun onStream(listener: (KNodeHttp2ServerStream, Map<String, String>) -> Unit): KNodeDisposable =
        subscribe("stream", KNodeEventListener { args ->
            val st = args.getOrNull(0) as? KNodeHttp2ServerStream ?: return@KNodeEventListener
            @Suppress("UNCHECKED_CAST")
            val hdrs = args.getOrNull(1) as? Map<String, String> ?: emptyMap()
            listener(st, hdrs)
        })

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
}
