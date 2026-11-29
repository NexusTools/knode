package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Built-in `node:tls` module implementation providing TLS sockets, servers, and secure contexts.
 */
object KNodeTls : KNodeTlsModule {
    private val delegate: KNodeTlsModule by lazy { createPlatformTlsModule() }

    internal fun resolveBackend(): TlsPlatformBackend? =
        (delegate as? BasePlatformTlsModule)?.backend

    override fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
    ): KNodeNetServer = delegate.createServer(options, secureConnectionListener)

    override fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)?
    ): KNodeTlsSocket = delegate.connect(options, secureConnectListener)

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
        delegate.createSecureContext(options)

    override fun getCiphers(): List<String> = delegate.getCiphers()
}
