@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal actual object PlatformTlsUpgrade {
    private fun isNodeTlsUpgradeReady(): Boolean {
        if (!JsTlsUpgradeBridge.isNodeTlsSupported()) return false
        val registered = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.TLS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS)
        return registered != null && registered !== KNodeTls
    }

    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        if (!isNodeTlsUpgradeReady()) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException(
                    capability = "tls.upgrade",
                    message = "Mid-stream TLS upgrade requires Node.js node:tls"
                ),
                eventLoop
            )
        }
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val (nodeDuplex, disposables) = bridgeKotlinSocketToNodeDuplex(socket, initialBufferedBytes)
        val opts = buildClientOptions(nodeDuplex, tlsOptions)
        JsTlsUpgradeBridge.connectNodeTls(
            opts = opts,
            onSecure = { tlsSock ->
                val wrapped = NodeUpgradedTlsDuplex(tlsSock, socket, disposables, eventLoop)
                resolvers.resolve(wrapped)
            },
            onError = { err ->
                for (d in disposables) d.dispose()
                socket.close()
                resolvers.reject(toKNodeError(err))
            }
        )
        return resolvers.promise
    }

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        if (!isNodeTlsUpgradeReady()) {
            return KNodePromise.reject(
                KNodeUnsupportedCapabilityException(
                    capability = "tls.upgrade",
                    message = "Mid-stream TLS upgrade requires Node.js node:tls"
                ),
                eventLoop
            )
        }
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val (nodeDuplex, disposables) = bridgeKotlinSocketToNodeDuplex(socket, initialBufferedBytes)
        val opts = buildServerOptions(tlsOptions)
        JsTlsUpgradeBridge.createServerTlsSocket(
            duplex = nodeDuplex,
            opts = opts,
            onSecure = { tlsSock ->
                val wrapped = NodeUpgradedTlsDuplex(tlsSock, socket, disposables, eventLoop)
                resolvers.resolve(wrapped)
            },
            onError = { err ->
                for (d in disposables) d.dispose()
                socket.close()
                resolvers.reject(toKNodeError(err))
            }
        )
        return resolvers.promise
    }

    private fun bridgeKotlinSocketToNodeDuplex(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray
    ): Pair<JsAny, MutableList<KNodeDisposable>> {
        val disposables = mutableListOf<KNodeDisposable>()
        val nodeDuplex = JsTlsUpgradeBridge.createNodeDuplex(
            onWrite = { chunk, cb ->
                val bytes = JsTlsUpgradeBridge.fromUint8Array(chunk)
                try {
                    if (socket.write(KNodeBuffer.wrap(bytes))) {
                        JsTlsUpgradeBridge.invokeNodeCallback(cb, null)
                    } else {
                        socket.flush().then {
                            JsTlsUpgradeBridge.invokeNodeCallback(cb, null)
                        }.catchError { err ->
                            JsTlsUpgradeBridge.invokeNodeCallback(cb, err.message ?: "Write failed")
                        }
                    }
                } catch (err: Throwable) {
                    JsTlsUpgradeBridge.invokeNodeCallback(cb, err.message ?: "Write failed")
                }
            },
            onFinal = { cb ->
                socket.end().then {
                    JsTlsUpgradeBridge.invokeNodeCallback(cb, null)
                }.catchError { err ->
                    JsTlsUpgradeBridge.invokeNodeCallback(cb, err.message ?: "End failed")
                }
            },
            onDestroy = { _, cb ->
                for (d in disposables) d.dispose()
                disposables.clear()
                socket.close().then {
                    JsTlsUpgradeBridge.invokeNodeCallback(cb, null)
                }.catchError { err ->
                    JsTlsUpgradeBridge.invokeNodeCallback(cb, err.message ?: "Close failed")
                }
            }
        )
        disposables.add(socket.onData { buf ->
            val raw = buf.toByteArray()
            if (raw.isNotEmpty()) {
                JsTlsUpgradeBridge.pushNodeDuplex(nodeDuplex, JsTlsUpgradeBridge.toUint8Array(raw))
            }
        })
        disposables.add(socket.onEnd {
            JsTlsUpgradeBridge.pushNodeDuplex(nodeDuplex, null)
        })
        disposables.add(socket.onError { err ->
            JsTlsUpgradeBridge.destroyNodeDuplex(nodeDuplex, err.message ?: "Transport error")
        })
        if (initialBufferedBytes.isNotEmpty()) {
            JsTlsUpgradeBridge.pushNodeDuplex(nodeDuplex, JsTlsUpgradeBridge.toUint8Array(initialBufferedBytes))
        }
        socket.resume()
        return nodeDuplex to disposables
    }

    private fun buildClientOptions(nodeDuplex: JsAny, options: KNodeTlsConnectOptions): JsAny {
        val opts = JsTlsUpgradeBridge.newObject()
        JsTlsUpgradeBridge.setProp(opts, "socket", nodeDuplex)
        JsTlsUpgradeBridge.setProp(opts, "rejectUnauthorized", JsTlsUpgradeBridge.fromBoolean(options.rejectUnauthorized))
        val sni = options.servername?.takeIf { it.isNotEmpty() && !isNumericIp(it) }
            ?: options.host.takeIf { it.isNotEmpty() && !isNumericIp(it) }
        if (sni != null) {
            JsTlsUpgradeBridge.setProp(opts, "servername", JsTlsUpgradeBridge.fromString(sni))
        }
        applyCommonTlsOptions(
            opts = opts,
            key = options.key,
            cert = options.cert,
            ca = options.ca,
            pfx = null,
            passphrase = null,
            ciphers = null,
            alpnProtocols = options.alpnProtocols,
            minVersion = options.minVersion,
            maxVersion = options.maxVersion
        )
        return opts
    }

    private fun buildServerOptions(options: KNodeTlsOptions): JsAny {
        val opts = JsTlsUpgradeBridge.newObject()
        JsTlsUpgradeBridge.setProp(opts, "isServer", JsTlsUpgradeBridge.fromBoolean(true))
        JsTlsUpgradeBridge.setProp(opts, "requestCert", JsTlsUpgradeBridge.fromBoolean(options.requestCert))
        JsTlsUpgradeBridge.setProp(opts, "rejectUnauthorized", JsTlsUpgradeBridge.fromBoolean(options.rejectUnauthorized))
        applyCommonTlsOptions(
            opts = opts,
            key = options.key,
            cert = options.cert,
            ca = options.ca,
            pfx = options.pfx,
            passphrase = options.passphrase,
            ciphers = options.ciphers,
            alpnProtocols = options.alpnProtocols,
            minVersion = options.minVersion,
            maxVersion = options.maxVersion
        )
        return opts
    }

    private fun applyCommonTlsOptions(
        opts: JsAny,
        key: KNodeBuffer?,
        cert: KNodeBuffer?,
        ca: List<KNodeBuffer>,
        pfx: KNodeBuffer?,
        passphrase: String?,
        ciphers: String?,
        alpnProtocols: List<String>,
        minVersion: String?,
        maxVersion: String?
    ) {
        key?.let { JsTlsUpgradeBridge.setProp(opts, "key", JsTlsUpgradeBridge.toUint8Array(it.toByteArray())) }
        cert?.let { JsTlsUpgradeBridge.setProp(opts, "cert", JsTlsUpgradeBridge.toUint8Array(it.toByteArray())) }
        if (ca.isNotEmpty()) {
            val arr = JsTlsUpgradeBridge.newArray()
            for (c in ca) {
                JsTlsUpgradeBridge.arrayPush(arr, JsTlsUpgradeBridge.toUint8Array(c.toByteArray()))
            }
            JsTlsUpgradeBridge.setProp(opts, "ca", arr)
        }
        pfx?.let { JsTlsUpgradeBridge.setProp(opts, "pfx", JsTlsUpgradeBridge.toUint8Array(it.toByteArray())) }
        passphrase?.let { JsTlsUpgradeBridge.setProp(opts, "passphrase", JsTlsUpgradeBridge.fromString(it)) }
        ciphers?.let { JsTlsUpgradeBridge.setProp(opts, "ciphers", JsTlsUpgradeBridge.fromString(it)) }
        if (alpnProtocols.isNotEmpty()) {
            val arr = JsTlsUpgradeBridge.newArray()
            for (p in alpnProtocols) {
                JsTlsUpgradeBridge.arrayPush(arr, JsTlsUpgradeBridge.fromString(p))
            }
            JsTlsUpgradeBridge.setProp(opts, "ALPNProtocols", arr)
        }
        minVersion?.let { JsTlsUpgradeBridge.setProp(opts, "minVersion", JsTlsUpgradeBridge.fromString(it)) }
        maxVersion?.let { JsTlsUpgradeBridge.setProp(opts, "maxVersion", JsTlsUpgradeBridge.fromString(it)) }
    }

    private fun isNumericIp(host: String): Boolean =
        host.all { it.isDigit() || it == '.' || it == ':' } && ('.' in host || ':' in host)

    private fun toKNodeError(err: JsAny?): KNodeException {
        val msg = JsTlsUpgradeBridge.errorMessage(err)
        val code = JsTlsUpgradeBridge.errorCode(err) ?: "ERR_TLS_HANDSHAKE"
        return KNodeException(msg, code = code)
    }

    private class NodeUpgradedTlsDuplex(
        private val tlsSocket: JsAny,
        private val transport: KNodeDuplex,
        private val disposables: MutableList<KNodeDisposable>,
        private val eventLoop: KNodeEventLoop
    ) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = transport.allowHalfOpen) {
        private var eofPushed = false
        private var closed = false

        init {
            JsTlsUpgradeBridge.attachTlsSocketEvents(
                tlsSocket = tlsSocket,
                onData = { raw ->
                    val bytes = JsTlsUpgradeBridge.fromUint8Array(raw)
                    if (bytes.isNotEmpty() && !closed) {
                        push(KNodeBuffer.from(bytes))
                    }
                },
                onEnd = {
                    if (!eofPushed) {
                        eofPushed = true
                        push(null)
                    }
                },
                onError = { err ->
                    destroyStream(toKNodeError(err))
                },
                onClose = {
                    if (!closed) {
                        dispose()
                    }
                }
            )
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val raw = chunk.toByteArray()
            if (raw.isEmpty()) return KNodePromise.resolve(Unit, eventLoop)
            if (closed) {
                return KNodePromise.reject(KNodeException("TLS stream closed", code = "ERR_STREAM_DESTROYED"), eventLoop)
            }
            val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
            JsTlsUpgradeBridge.writeTlsSocket(tlsSocket, JsTlsUpgradeBridge.toUint8Array(raw)) { err ->
                if (err != null) {
                    resolvers.reject(toKNodeError(err))
                } else {
                    resolvers.resolve(Unit)
                }
            }
            return resolvers.promise
        }

        override fun finalWrite(): KNodePromise<Unit> {
            val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
            JsTlsUpgradeBridge.endTlsSocket(tlsSocket) { err ->
                if (err != null) {
                    resolvers.reject(toKNodeError(err))
                } else {
                    resolvers.resolve(Unit)
                }
            }
            return resolvers.promise
        }

        override fun dispose() {
            if (!closed) {
                closed = true
                for (d in disposables) d.dispose()
                disposables.clear()
                JsTlsUpgradeBridge.destroyTlsSocket(tlsSocket, null)
                transport.close()
            }
            super.dispose()
        }
    }
}
