package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions

/**
 * Built-in `node:net` module implementation supporting TCP sockets/servers and IPC Unix/NamedPipe channels.
 */
object KNodeNet : KNodeNetModule {
    private val delegate: KNodeNetModule by lazy { createPlatformNetModule() }

    internal fun resolveBackend(): NetPlatformBackend? = (delegate as? BasePlatformNetModule)?.backend

    override fun createServer(
        options: com.nexustools.knode.model.KNodeNetServerOptions,
        connectionListener: ((com.nexustools.knode.api.KNodeNetSocket) -> Unit)?
    ): com.nexustools.knode.api.KNodeNetServer = delegate.createServer(options, connectionListener)

    override fun connect(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket = delegate.connect(options, connectionListener)

    override fun connect(
        port: Int,
        host: String,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket = delegate.connect(port, host, connectionListener)

    override fun isIP(input: String): Int = delegate.isIP(input)

    override fun isIPv4(input: String): Boolean = delegate.isIPv4(input)

    override fun isIPv6(input: String): Boolean = delegate.isIPv6(input)

    fun createConnection(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket = connect(options, connectionListener)

    fun createConnection(
        port: Int,
        host: String = "127.0.0.1",
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket = connect(port, host, connectionListener)
}
