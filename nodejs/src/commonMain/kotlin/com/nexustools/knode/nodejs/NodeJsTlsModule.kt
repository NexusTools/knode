@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:tls`.
 */
class NodeJsTlsModule : KNodeTlsModule {
    private var cached: NodeTlsExternal? = null

    private inline fun raw(): NodeTlsExternal =
        cached ?: loadNodeBuiltin<NodeTlsExternal>("node:tls").also { cached = it }

    override fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
    ): KNodeNetServer {
        val opts = buildTlsServerOptions(options)
        val rawServer = mapNodeError {
            if (secureConnectionListener != null) {
                raw().createServer(opts, jsFn1 { sock ->
                    secureConnectionListener(NodeJsTlsSocketAdapter(castJsAny(sock!!)))
                })
            } else {
                raw().createServer(opts)
            }
        }
        return NodeJsNetServerAdapter(rawServer) { sock -> NodeJsTlsSocketAdapter(castJsAny(sock)) }
    }

    override fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)?
    ): KNodeTlsSocket {
        val opts = buildTlsConnectOptions(options)
        val rawSock = mapNodeError {
            if (secureConnectListener != null) {
                raw().connect(opts, jsFn0(secureConnectListener))
            } else {
                raw().connect(opts)
            }
        }
        return NodeJsTlsSocketAdapter(rawSock)
    }

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext {
        val rawCtx = mapNodeError { raw().createSecureContext(buildTlsServerOptions(options)) }
        return NativeSecureContext(options, rawCtx)
    }

    override fun getCiphers(): List<String> =
        NodeJsHelpers.toKotlinStringList(raw().getCiphers())

    private fun buildTlsServerOptions(options: KNodeTlsOptions): NodeTlsOptionsExternal =
        newJsObjectAs<NodeTlsOptionsExternal>().apply {
            options.key?.let { key = kBufferToJsView(it) }
            options.cert?.let { cert = kBufferToJsView(it) }
            if (options.ca.isNotEmpty()) ca = toJsBufferArray(options.ca)
            options.pfx?.let { pfx = kBufferToJsView(it) }
            options.passphrase?.let { passphrase = it }
            options.ciphers?.let { ciphers = it }
            if (options.alpnProtocols.isNotEmpty()) {
                ALPNProtocols = NodeJsHelpers.toJsStringArray(options.alpnProtocols)
            }
            options.minVersion?.let { minVersion = it }
            options.maxVersion?.let { maxVersion = it }
            requestCert = options.requestCert
            rejectUnauthorized = options.rejectUnauthorized
        }

    private fun buildTlsConnectOptions(options: KNodeTlsConnectOptions): NodeTlsOptionsExternal =
        newJsObjectAs<NodeTlsOptionsExternal>().apply {
            port = options.port
            host = options.host
            options.servername?.let { servername = it }
            options.key?.let { key = kBufferToJsView(it) }
            options.cert?.let { cert = kBufferToJsView(it) }
            if (options.ca.isNotEmpty()) ca = toJsBufferArray(options.ca)
            if (options.alpnProtocols.isNotEmpty()) {
                ALPNProtocols = NodeJsHelpers.toJsStringArray(options.alpnProtocols)
            }
            rejectUnauthorized = options.rejectUnauthorized
            options.minVersion?.let { minVersion = it }
            options.maxVersion?.let { maxVersion = it }
            if (options.timeoutMs > 0L) timeout = options.timeoutMs.toDouble()
        }

    private fun toJsBufferArray(list: List<KNodeBuffer>): JsAny {
        val arr = newJsArray()
        for (c in list) jsArrayPush(arr, kBufferToJsView(c))
        return arr
    }

    private class NativeSecureContext(
        override val options: KNodeTlsOptions,
        @Suppress("unused") private val raw: JsAny
    ) : KNodeTlsSecureContext {
        override var isDisposed: Boolean = false
        override fun dispose() {
            isDisposed = true
        }
    }
}
