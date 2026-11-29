package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingNetModule : KNodeNetModule {
    private fun delegate(): KNodeNetModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.NET)
        if (loaded === KNodeNet || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.NET)
        }
        return loaded as KNodeNetModule
    }

    override fun createServer(options: KNodeNetServerOptions, connectionListener: ((KNodeNetSocket) -> Unit)?): KNodeNetServer =
        delegate().createServer(options, connectionListener)

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket =
        delegate().connect(options, connectionListener)

    override fun connect(port: Int, host: String, connectionListener: (() -> Unit)?): KNodeNetSocket =
        delegate().connect(port, host, connectionListener)

    override fun isIP(input: String): Int = IpAddressValidator.isIP(input)
    override fun isIPv4(input: String): Boolean = IpAddressValidator.isIPv4(input)
    override fun isIPv6(input: String): Boolean = IpAddressValidator.isIPv6(input)
}
