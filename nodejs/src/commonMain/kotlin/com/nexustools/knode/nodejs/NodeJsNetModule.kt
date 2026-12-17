@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import kotlin.js.ExperimentalWasmJsInterop

internal var cachedNodeNet: NodeNetExternal? = null

internal inline fun nodeNetRaw(): NodeNetExternal =
    cachedNodeNet ?: loadNodeBuiltin<NodeNetExternal>("node:net").also { cachedNodeNet = it }

internal fun nodeNetCreateServer(
    options: KNodeNetServerOptions,
    connectionListener: ((KNodeNetSocket) -> Unit)?
): KNodeNetServer {
    val opts = newJsObjectAs<NodeNetServerOptionsExternal>().apply {
        allowHalfOpen = options.allowHalfOpen
        pauseOnConnect = options.pauseOnConnect
        noDelay = options.noDelay
        keepAlive = options.keepAlive
        keepAliveInitialDelay = options.keepAliveInitialDelayMs.toDouble()
    }
    val rawServer = mapNodeError {
        if (connectionListener != null) {
            nodeNetRaw().createServer(opts, jsFn1 { sock ->
                connectionListener(NodeJsNetSocketAdapter(castJsAny(sock!!)))
            })
        } else {
            nodeNetRaw().createServer(opts)
        }
    }
    return NodeJsNetServerAdapter(rawServer)
}

internal fun nodeNetConnectOptions(
    options: KNodeNetConnectOptions,
    connectionListener: (() -> Unit)?
): KNodeNetSocket = NodeJsNetSocketAdapter(netConnectOptionsFast(nodeNetRaw(), options, connectionListener))

internal fun nodeNetConnectPortHost(
    port: Int,
    host: String,
    connectionListener: (() -> Unit)?
): KNodeNetSocket = NodeJsNetSocketAdapter(netConnectPortHostFast(nodeNetRaw(), port, host, connectionListener))

/**
 * 1:1 lazy wrapper over Node.js `node:net`.
 */
class NodeJsNetModule : KNodeNetModule {
    override fun createServer(
        options: KNodeNetServerOptions,
        connectionListener: ((KNodeNetSocket) -> Unit)?
    ): KNodeNetServer = nodeNetCreateServer(options, connectionListener)

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket =
        nodeNetConnectOptions(options, connectionListener)

    override fun connect(port: Int, host: String, connectionListener: (() -> Unit)?): KNodeNetSocket =
        nodeNetConnectPortHost(port, host, connectionListener)

    override fun isIP(input: String): Int =
        nodeNetRaw().isIP(input)

    override fun isIPv4(input: String): Boolean =
        nodeNetRaw().isIPv4(input)

    override fun isIPv6(input: String): Boolean =
        nodeNetRaw().isIPv6(input)
}
