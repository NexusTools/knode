package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeNetConnectOptions

/**
 * Built-in `node:net` module implementation supporting TCP sockets/servers and IPC Unix/NamedPipe channels.
 */
expect object KNodeNet : KNodeNetModule {
    fun createConnection(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket

    fun createConnection(
        port: Int,
        host: String = "127.0.0.1",
        connectionListener: (() -> Unit)? = null
    ): KNodeNetSocket
}
