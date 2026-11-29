package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:net` module contract for TCP and IPC servers and sockets.
 */
interface KNodeNetModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.NET

    fun createServer(
        options: KNodeNetServerOptions = KNodeNetServerOptions(),
        connectionListener: ((KNodeNetSocket) -> Unit)? = null
    ): KNodeNetServer

    fun connect(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket

    fun connect(
        port: Int,
        host: String = "127.0.0.1",
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket

    fun isIP(input: String): Int
    fun isIPv4(input: String): Boolean
    fun isIPv6(input: String): Boolean
}
