package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal object JsDelegatingTlsModule : KNodeTlsModule {
    private fun requireRegistered(): KNodeTlsModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.TLS)
        if (loaded === this || loaded === KNodeTls) {
            throw KNodeUnsupportedCapabilityException(
                capability = "tls",
                message = "node:tls raw sockets require a registered Node.js runtime backend"
            )
        }
        return loaded as KNodeTlsModule
    }

    override fun createServer(options: KNodeTlsOptions, secureConnectionListener: ((KNodeTlsSocket) -> Unit)?): KNodeNetServer =
        requireRegistered().createServer(options, secureConnectionListener)

    override fun connect(options: KNodeTlsConnectOptions, secureConnectListener: (() -> Unit)?): KNodeTlsSocket =
        requireRegistered().connect(options, secureConnectListener)

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
        requireRegistered().createSecureContext(options)

    override fun getCiphers(): List<String> = requireRegistered().getCiphers()
}
