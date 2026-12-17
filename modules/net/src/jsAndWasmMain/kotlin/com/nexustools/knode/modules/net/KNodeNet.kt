package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:net` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeNet : KNodeNetModule {
    private inline fun target(): KNodeNetModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.NET) as KNodeNetModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("net")
        return resolved
    }

    override fun createServer(options: KNodeNetServerOptions, connectionListener: ((KNodeNetSocket) -> Unit)?): KNodeNetServer =
        target().createServer(options, connectionListener)

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket =
        target().connect(options, connectionListener)

    override fun connect(port: Int, host: String, connectionListener: (() -> Unit)?): KNodeNetSocket =
        target().connect(port, host, connectionListener)

    override fun isIP(input: String): Int = target().isIP(input)

    override fun isIPv4(input: String): Boolean = target().isIPv4(input)

    override fun isIPv6(input: String): Boolean = target().isIPv6(input)

    actual fun createConnection(
        options: KNodeNetConnectOptions,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket = connect(options, connectionListener)

    actual fun createConnection(
        port: Int,
        host: String,
        connectionListener: (() -> Unit)?
    ): KNodeNetSocket = connect(port, host, connectionListener)
}
