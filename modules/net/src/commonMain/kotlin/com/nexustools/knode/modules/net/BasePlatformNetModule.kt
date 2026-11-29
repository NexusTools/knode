package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions

internal class BasePlatformNetModule(
    internal val backend: NetPlatformBackend
) : KNodeNetModule {
    override fun createServer(
        options: KNodeNetServerOptions,
        connectionListener: ((KNodeNetSocket) -> Unit)?
    ): KNodeNetServer {
        val server = Server(options).attachBackend(backend)
        if (connectionListener != null) {
            server.onConnection(connectionListener)
        }
        return server
    }

    override fun connect(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket {
        val socket = Socket(allowHalfOpen = options.allowHalfOpen).attachBackend(backend)
        return socket.connect(options, connectionListener)
    }

    override fun connect(
        port: Int,
        host: String,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket = connect(
        KNodeNetConnectOptions(port = port, host = host),
        connectionListener
    )

    override fun isIP(input: String): Int = IpAddressValidator.isIP(input)

    override fun isIPv4(input: String): Boolean = IpAddressValidator.isIPv4(input)

    override fun isIPv6(input: String): Boolean = IpAddressValidator.isIPv6(input)
}
