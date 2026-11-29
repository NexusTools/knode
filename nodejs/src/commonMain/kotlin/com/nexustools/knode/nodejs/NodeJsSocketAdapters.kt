@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal open class NodeJsNetSocketAdapter(
    raw: JsAny
) : NodeJsDuplexAdapter(raw), KNodeNetSocket {
    override val localAddress: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "localAddress"))

    override val localPort: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "localPort"))

    override val remoteAddress: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "remoteAddress"))

    override val remotePort: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "remotePort"))

    override val remoteFamily: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "remoteFamily"))

    override val connecting: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "connecting")) ?: false

    override val destroyed: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "destroyed")) ?: false

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket {
        val opts = buildConnectOptions(options)
        if (connectionListener != null) {
            NodeJsModuleBridge.call2(rawStream, "connect", opts, NodeJsModuleBridge.fn0(connectionListener))
        } else {
            NodeJsModuleBridge.call1(rawStream, "connect", opts)
        }
        return this
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.call0(rawStream, "address"))

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket {
        if (callback != null) {
            NodeJsModuleBridge.call2(
                rawStream,
                "setTimeout",
                NodeJsModuleBridge.fromDouble(timeoutMs.toDouble()),
                NodeJsModuleBridge.fn0(callback)
            )
        } else {
            NodeJsModuleBridge.call1(rawStream, "setTimeout", NodeJsModuleBridge.fromDouble(timeoutMs.toDouble()))
        }
        return this
    }

    override fun setNoDelay(noDelay: Boolean): KNodeNetSocket {
        NodeJsModuleBridge.call1(rawStream, "setNoDelay", NodeJsModuleBridge.fromBoolean(noDelay))
        return this
    }

    override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket {
        NodeJsModuleBridge.call2(
            rawStream,
            "setKeepAlive",
            NodeJsModuleBridge.fromBoolean(enable),
            NodeJsModuleBridge.fromDouble(initialDelayMs.toDouble())
        )
        return this
    }

    override fun ref(): KNodeNetSocket {
        NodeJsModuleBridge.call0(rawStream, "ref")
        return this
    }

    override fun unref(): KNodeNetSocket {
        NodeJsModuleBridge.call0(rawStream, "unref")
        return this
    }

    override fun destroy(error: Throwable?): KNodeNetSocket {
        if (error != null) {
            NodeJsModuleBridge.call1(rawStream, "destroy", NodeJsModuleBridge.toJsError(error))
        } else {
            NodeJsModuleBridge.call0(rawStream, "destroy")
        }
        return this
    }

    override fun onConnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "connect", NodeJsModuleBridge.fn0(listener))

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "timeout", NodeJsModuleBridge.fn0(listener))

    override fun onLookup(
        listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit
    ): KNodeDisposable = NodeJsHelpers.emitterListenerDisposable(
        rawStream,
        "lookup",
        NodeJsModuleBridge.fn4 { err, addr, fam, host ->
            listener(
                if (NodeJsModuleBridge.isNullOrUndefined(err)) null else NodeJsModuleBridge.mapJsFailure(err),
                NodeJsModuleBridge.asString(addr),
                NodeJsModuleBridge.asInt(fam),
                NodeJsModuleBridge.asString(host)
            )
        }
    )

    override fun closeSocket(): KNodePromise<Unit> = close()

    companion object {
        fun buildConnectOptions(options: KNodeNetConnectOptions): JsAny {
            val opts = NodeJsModuleBridge.newObject()
            if (options.path != null) {
                NodeJsModuleBridge.setProp(opts, "path", NodeJsModuleBridge.fromString(options.path!!))
            } else {
                NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(options.port))
                NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(options.host))
            }
            options.localAddress?.let { NodeJsModuleBridge.setProp(opts, "localAddress", NodeJsModuleBridge.fromString(it)) }
            options.localPort?.let { NodeJsModuleBridge.setProp(opts, "localPort", NodeJsModuleBridge.fromInt(it)) }
            if (options.family != 0) NodeJsModuleBridge.setProp(opts, "family", NodeJsModuleBridge.fromInt(options.family))
            NodeJsModuleBridge.setProp(opts, "noDelay", NodeJsModuleBridge.fromBoolean(options.noDelay))
            NodeJsModuleBridge.setProp(opts, "keepAlive", NodeJsModuleBridge.fromBoolean(options.keepAlive))
            NodeJsModuleBridge.setProp(opts, "keepAliveInitialDelay", NodeJsModuleBridge.fromDouble(options.keepAliveInitialDelayMs.toDouble()))
            if (options.timeoutMs > 0L) NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(options.timeoutMs.toDouble()))
            NodeJsModuleBridge.setProp(opts, "allowHalfOpen", NodeJsModuleBridge.fromBoolean(options.allowHalfOpen))
            return opts
        }
    }
}

internal open class NodeJsTlsSocketAdapter(
    raw: JsAny
) : NodeJsNetSocketAdapter(raw), KNodeTlsSocket {
    override val encrypted: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "encrypted")) ?: true

    override val authorized: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "authorized")) ?: false

    override val authorizationError: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "authorizationError"))

    override val alpnProtocol: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "alpnProtocol"))

    override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
        val cert = NodeJsModuleBridge.call1(rawStream, "getPeerCertificate", NodeJsModuleBridge.fromBoolean(detailed))
            ?: return null
        val keys = NodeJsModuleBridge.objectKeys(cert)
        if (keys.isEmpty()) return null
        val subjObj = NodeJsModuleBridge.getProp(cert, "subject")
        val issObj = NodeJsModuleBridge.getProp(cert, "issuer")
        val rawBytes = NodeJsModuleBridge.getProp(cert, "raw")
        return KNodeTlsPeerCertificate(
            subject = NodeJsHelpers.toKotlinStringMap(subjObj),
            issuer = NodeJsHelpers.toKotlinStringMap(issObj),
            validFrom = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cert, "valid_from")) ?: "",
            validTo = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cert, "valid_to")) ?: "",
            fingerprint256 = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cert, "fingerprint256")) ?: "",
            serialNumber = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cert, "serialNumber")) ?: "",
            subjectAltName = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cert, "subjectaltname")),
            raw = if (rawBytes != null && !NodeJsModuleBridge.isNullOrUndefined(rawBytes)) {
                NodeJsHelpers.toKNodeBufferAny(rawBytes)
            } else {
                null
            }
        )
    }

    override fun getProtocol(): String? =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawStream, "getProtocol"))

    override fun getCipher(): String? {
        val cipher = NodeJsModuleBridge.call0(rawStream, "getCipher") ?: return null
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(cipher, "name"))
    }

    override fun onSecureConnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "secureConnect", NodeJsModuleBridge.fn0(listener))
}

internal open class NodeJsNetServerAdapter(
    protected val rawServer: JsAny,
    private val socketWrapper: (JsAny) -> KNodeNetSocket = { NodeJsNetSocketAdapter(it) }
) : KNodeNetServer {
    private var disposedFlag = false

    override val listening: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawServer, "listening")) ?: false

    override var maxConnections: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawServer, "maxConnections"))
        set(value) {
            NodeJsModuleBridge.setProp(
                rawServer,
                "maxConnections",
                value?.let { NodeJsModuleBridge.fromInt(it) }
            )
        }

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer {
        val opts = NodeJsModuleBridge.newObject()
        if (options.path != null) {
            NodeJsModuleBridge.setProp(opts, "path", NodeJsModuleBridge.fromString(options.path!!))
        } else {
            NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(options.port))
            options.host?.let { NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(it)) }
        }
        NodeJsModuleBridge.setProp(opts, "backlog", NodeJsModuleBridge.fromInt(options.backlog))
        NodeJsModuleBridge.setProp(opts, "exclusive", NodeJsModuleBridge.fromBoolean(options.exclusive))
        NodeJsModuleBridge.setProp(opts, "ipv6Only", NodeJsModuleBridge.fromBoolean(options.ipv6Only))
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        if (listeningListener != null) {
            NodeJsModuleBridge.call2(rawServer, "listen", opts, NodeJsModuleBridge.fn0(listeningListener))
        } else {
            NodeJsModuleBridge.call1(rawServer, "listen", opts)
        }
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        disposedFlag = true
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb -> NodeJsModuleBridge.call1(rawServer, "close", cb) },
            mapper = { Unit }
        )
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.call0(rawServer, "address"))

    override fun getConnections(): KNodePromise<Int> =
        NodeJsModuleBridge.callbackPromise(
            invoke = { cb -> NodeJsModuleBridge.call1(rawServer, "getConnections", cb) },
            mapper = { NodeJsModuleBridge.asInt(it) ?: 0 }
        )

    override fun ref(): KNodeNetServer {
        NodeJsModuleBridge.call0(rawServer, "ref")
        return this
    }

    override fun unref(): KNodeNetServer {
        NodeJsModuleBridge.call0(rawServer, "unref")
        return this
    }

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "connection",
            NodeJsModuleBridge.fn1 { sock -> listener(socketWrapper(sock!!)) }
        )

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "listening", NodeJsModuleBridge.fn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "error",
            NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "close", NodeJsModuleBridge.fn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            NodeJsModuleBridge.call0(rawServer, "close")
        }
    }
}
