@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:tls`.
 */
class NodeJsTlsModule : KNodeTlsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:tls")
    }

    override fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
    ): KNodeNetServer {
        val opts = buildTlsServerOptions(options)
        val rawServer = if (secureConnectionListener != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "createServer",
                opts,
                NodeJsModuleBridge.fn1 { sock -> secureConnectionListener(NodeJsTlsSocketAdapter(sock!!)) }
            )!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "createServer", opts)!!
        }
        return NodeJsNetServerAdapter(rawServer) { sock -> NodeJsTlsSocketAdapter(sock) }
    }

    override fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)?
    ): KNodeTlsSocket {
        val opts = buildTlsConnectOptions(options)
        val rawSock = if (secureConnectListener != null) {
            NodeJsModuleBridge.call2(rawModule, "connect", opts, NodeJsModuleBridge.fn0(secureConnectListener))!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "connect", opts)!!
        }
        return NodeJsTlsSocketAdapter(rawSock)
    }

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext {
        val opts = buildTlsServerOptions(options)
        val rawCtx = NodeJsModuleBridge.call1(rawModule, "createSecureContext", opts)!!
        return NativeSecureContext(options, rawCtx)
    }

    override fun getCiphers(): List<String> =
        NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.call0(rawModule, "getCiphers"))

    private fun buildTlsServerOptions(options: KNodeTlsOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        options.key?.let { NodeJsModuleBridge.setProp(opts, "key", NodeJsModuleBridge.toUint8Array(it)) }
        options.cert?.let { NodeJsModuleBridge.setProp(opts, "cert", NodeJsModuleBridge.toUint8Array(it)) }
        if (options.ca.isNotEmpty()) {
            val arr = NodeJsModuleBridge.newArray()
            for (c in options.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
            NodeJsModuleBridge.setProp(opts, "ca", arr)
        }
        options.pfx?.let { NodeJsModuleBridge.setProp(opts, "pfx", NodeJsModuleBridge.toUint8Array(it)) }
        options.passphrase?.let { NodeJsModuleBridge.setProp(opts, "passphrase", NodeJsModuleBridge.fromString(it)) }
        options.ciphers?.let { NodeJsModuleBridge.setProp(opts, "ciphers", NodeJsModuleBridge.fromString(it)) }
        if (options.alpnProtocols.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "ALPNProtocols", NodeJsHelpers.toJsStringArray(options.alpnProtocols))
        }
        options.minVersion?.let { NodeJsModuleBridge.setProp(opts, "minVersion", NodeJsModuleBridge.fromString(it)) }
        options.maxVersion?.let { NodeJsModuleBridge.setProp(opts, "maxVersion", NodeJsModuleBridge.fromString(it)) }
        NodeJsModuleBridge.setProp(opts, "requestCert", NodeJsModuleBridge.fromBoolean(options.requestCert))
        NodeJsModuleBridge.setProp(opts, "rejectUnauthorized", NodeJsModuleBridge.fromBoolean(options.rejectUnauthorized))
        return opts
    }

    private fun buildTlsConnectOptions(options: KNodeTlsConnectOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(options.port))
        NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(options.host))
        options.servername?.let { NodeJsModuleBridge.setProp(opts, "servername", NodeJsModuleBridge.fromString(it)) }
        options.key?.let { NodeJsModuleBridge.setProp(opts, "key", NodeJsModuleBridge.toUint8Array(it)) }
        options.cert?.let { NodeJsModuleBridge.setProp(opts, "cert", NodeJsModuleBridge.toUint8Array(it)) }
        if (options.ca.isNotEmpty()) {
            val arr = NodeJsModuleBridge.newArray()
            for (c in options.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
            NodeJsModuleBridge.setProp(opts, "ca", arr)
        }
        if (options.alpnProtocols.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "ALPNProtocols", NodeJsHelpers.toJsStringArray(options.alpnProtocols))
        }
        NodeJsModuleBridge.setProp(opts, "rejectUnauthorized", NodeJsModuleBridge.fromBoolean(options.rejectUnauthorized))
        options.minVersion?.let { NodeJsModuleBridge.setProp(opts, "minVersion", NodeJsModuleBridge.fromString(it)) }
        options.maxVersion?.let { NodeJsModuleBridge.setProp(opts, "maxVersion", NodeJsModuleBridge.fromString(it)) }
        if (options.timeoutMs > 0L) {
            NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(options.timeoutMs.toDouble()))
        }
        return opts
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
