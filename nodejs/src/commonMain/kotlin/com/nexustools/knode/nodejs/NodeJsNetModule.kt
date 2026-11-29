@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:net`.
 */
class NodeJsNetModule : KNodeNetModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:net")
    }

    override fun createServer(
        options: KNodeNetServerOptions,
        connectionListener: ((KNodeNetSocket) -> Unit)?
    ): KNodeNetServer {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "allowHalfOpen", NodeJsModuleBridge.fromBoolean(options.allowHalfOpen))
        NodeJsModuleBridge.setProp(opts, "pauseOnConnect", NodeJsModuleBridge.fromBoolean(options.pauseOnConnect))
        NodeJsModuleBridge.setProp(opts, "noDelay", NodeJsModuleBridge.fromBoolean(options.noDelay))
        NodeJsModuleBridge.setProp(opts, "keepAlive", NodeJsModuleBridge.fromBoolean(options.keepAlive))
        NodeJsModuleBridge.setProp(opts, "keepAliveInitialDelay", NodeJsModuleBridge.fromDouble(options.keepAliveInitialDelayMs.toDouble()))
        val rawServer = if (connectionListener != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "createServer",
                opts,
                NodeJsModuleBridge.fn1 { sock -> connectionListener(NodeJsNetSocketAdapter(sock!!)) }
            )!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "createServer", opts)!!
        }
        return NodeJsNetServerAdapter(rawServer)
    }

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket {
        val opts = NodeJsNetSocketAdapter.buildConnectOptions(options)
        val rawSock = if (connectionListener != null) {
            NodeJsModuleBridge.call2(rawModule, "connect", opts, NodeJsModuleBridge.fn0(connectionListener))!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "connect", opts)!!
        }
        return NodeJsNetSocketAdapter(rawSock)
    }

    override fun connect(port: Int, host: String, connectionListener: (() -> Unit)?): KNodeNetSocket =
        connect(KNodeNetConnectOptions(port = port, host = host), connectionListener)

    override fun isIP(input: String): Int =
        NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call1(rawModule, "isIP", NodeJsModuleBridge.fromString(input))
        ) ?: 0

    override fun isIPv4(input: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isIPv4", NodeJsModuleBridge.fromString(input))
        ) ?: false

    override fun isIPv6(input: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isIPv6", NodeJsModuleBridge.fromString(input))
        ) ?: false
}
