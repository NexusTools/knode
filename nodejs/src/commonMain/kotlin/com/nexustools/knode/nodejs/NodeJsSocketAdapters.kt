@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal open class NodeJsNetSocketAdapter(
    override val rawStream: NodeNetSocketExternal
) : NodeJsDuplexAdapter(rawStream), KNodeNetSocket {
    override val localAddress: String?
        get() = rawStream.localAddress

    override val localPort: Int?
        get() = jsAsInt(rawStream.localPort)

    override val remoteAddress: String?
        get() = rawStream.remoteAddress

    override val remotePort: Int?
        get() = jsAsInt(rawStream.remotePort)

    override val remoteFamily: String?
        get() = rawStream.remoteFamily

    override val connecting: Boolean
        get() = rawStream.connecting

    override val destroyed: Boolean
        get() = rawStream.destroyed

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket {
        val opts = buildConnectOptions(options)
        mapNodeError {
            if (connectionListener != null) {
                rawStream.connect(opts, jsFn0(connectionListener))
            } else {
                rawStream.connect(opts)
            }
        }
        return this
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(rawStream.address())

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket {
        if (callback != null) {
            rawStream.setTimeout(timeoutMs.toDouble(), jsFn0(callback))
        } else {
            rawStream.setTimeout(timeoutMs.toDouble())
        }
        return this
    }

    override fun setNoDelay(noDelay: Boolean): KNodeNetSocket {
        rawStream.setNoDelay(noDelay)
        return this
    }

    override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket {
        rawStream.setKeepAlive(enable, initialDelayMs.toDouble())
        return this
    }

    override fun ref(): KNodeNetSocket {
        rawStream.ref()
        return this
    }

    override fun unref(): KNodeNetSocket {
        rawStream.unref()
        return this
    }

    override fun destroy(error: Throwable?): KNodeNetSocket {
        if (error != null) {
            rawStream.destroy(toJsError(error))
        } else {
            rawStream.destroy()
        }
        return this
    }

    override fun onConnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "connect", jsFn0(listener))

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "timeout", jsFn0(listener))

    override fun onLookup(
        listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit
    ): KNodeDisposable = NodeJsHelpers.emitterListenerDisposable(
        rawStream,
        "lookup",
        jsFn4 { err, addr, fam, host ->
            listener(
                if (jsIsNullOrUndefined(err)) null else mapJsFailure(err),
                jsAsString(addr),
                jsAsInt(fam),
                jsAsString(host)
            )
        }
    )

    override fun closeSocket(): KNodePromise<Unit> = close()

    companion object {
        fun buildConnectOptions(options: KNodeNetConnectOptions): NodeNetConnectOptionsExternal {
            val opts = newJsObjectAs<NodeNetConnectOptionsExternal>()
            if (options.path != null) {
                opts.path = options.path!!
            } else {
                opts.port = options.port
                opts.host = options.host
            }
            options.localAddress?.let { opts.localAddress = it }
            options.localPort?.let { opts.localPort = it }
            if (options.family != 0) opts.family = options.family
            opts.noDelay = options.noDelay
            opts.keepAlive = options.keepAlive
            opts.keepAliveInitialDelay = options.keepAliveInitialDelayMs.toDouble()
            if (options.timeoutMs > 0L) opts.timeout = options.timeoutMs.toDouble()
            opts.allowHalfOpen = options.allowHalfOpen
            return opts
        }
    }
}

internal open class NodeJsTlsSocketAdapter(
    override val rawStream: NodeTlsSocketExternal
) : NodeJsNetSocketAdapter(rawStream), KNodeTlsSocket {
    override val encrypted: Boolean
        get() = jsAsBoolean(rawStream.encrypted) ?: true

    override val authorized: Boolean
        get() = rawStream.authorized

    override val authorizationError: String?
        get() = rawStream.authorizationError

    override val alpnProtocol: String?
        get() = rawStream.alpnProtocol

    override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
        val cert = rawStream.getPeerCertificate(detailed) ?: return null
        if (jsObjectKeys(cert).isEmpty()) return null
        val rawBytes = cert.raw
        return KNodeTlsPeerCertificate(
            subject = NodeJsHelpers.toKotlinStringMap(cert.subject),
            issuer = NodeJsHelpers.toKotlinStringMap(cert.issuer),
            validFrom = cert.validFrom ?: "",
            validTo = cert.validTo ?: "",
            fingerprint256 = cert.fingerprint256 ?: "",
            serialNumber = cert.serialNumber ?: "",
            subjectAltName = cert.subjectaltname,
            raw = if (rawBytes != null && !jsIsNullOrUndefined(rawBytes)) {
                NodeJsHelpers.toKNodeBufferAny(rawBytes)
            } else {
                null
            }
        )
    }

    override fun getProtocol(): String? = rawStream.getProtocol()

    override fun getCipher(): String? = rawStream.getCipher()?.name

    override fun onSecureConnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "secureConnect", jsFn0(listener))
}

internal open class NodeJsNetServerAdapter(
    protected val rawServer: NodeNetServerExternal,
    private val socketWrapper: (NodeNetSocketExternal) -> KNodeNetSocket = { NodeJsNetSocketAdapter(it) }
) : KNodeNetServer {
    private var disposedFlag = false

    override val listening: Boolean
        get() = rawServer.listening

    override var maxConnections: Int?
        get() = jsAsInt(rawServer.maxConnections)
        set(value) {
            rawServer.maxConnections = value?.let { jsFromInt(it) }
        }

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer {
        val opts = newJsObjectAs<NodeNetListenOptionsExternal>()
        if (options.path != null) {
            opts.path = options.path!!
        } else {
            opts.port = options.port
            options.host?.let { opts.host = it }
        }
        opts.backlog = options.backlog
        opts.exclusive = options.exclusive
        opts.ipv6Only = options.ipv6Only
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        mapNodeError {
            if (listeningListener != null) {
                rawServer.listen(opts, jsFn0(listeningListener))
            } else {
                rawServer.listen(opts)
            }
        }
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        disposedFlag = true
        if (!rawServer.listening) return KNodePromise.resolve(Unit)
        return jsCallbackPromise(
            invoke = { cb -> rawServer.close(cb) },
            mapper = { Unit }
        )
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(rawServer.address())

    override fun getConnections(): KNodePromise<Int> =
        jsCallbackPromise(
            invoke = { cb -> rawServer.getConnections(cb) },
            mapper = { jsAsInt(it) ?: 0 }
        )

    override fun ref(): KNodeNetServer {
        rawServer.ref()
        return this
    }

    override fun unref(): KNodeNetServer {
        rawServer.unref()
        return this
    }

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "connection",
            jsFn1 { sock -> listener(socketWrapper(castJsAny(sock!!))) }
        )

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "listening", jsFn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "error",
            jsFn1 { err -> listener(mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "close", jsFn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            rawServer.close()
        }
    }
}
