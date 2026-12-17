@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Direct facade over Node.js `node:net`.
 */
object NodeJsDirectNet {
    fun createServer(
        options: KNodeNetServerOptions = KNodeNetServerOptions(),
        connectionListener: ((KNodeNetSocket) -> Unit)? = null
    ): KNodeNetServer = nodeNetCreateServer(options, connectionListener)

    fun connect(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket = nodeNetConnectOptions(options, connectionListener)

    fun connect(
        port: Int,
        host: String = "127.0.0.1",
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket = nodeNetConnectPortHost(port, host, connectionListener)

    fun isIP(input: String): Int = nodeNetRaw().isIP(input)

    fun isIPv4(input: String): Boolean = nodeNetRaw().isIPv4(input)

    fun isIPv6(input: String): Boolean = nodeNetRaw().isIPv6(input)
}
