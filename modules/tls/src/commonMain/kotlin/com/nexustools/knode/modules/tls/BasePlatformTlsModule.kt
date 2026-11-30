package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions

internal class BasePlatformTlsModule(
    internal val backend: TlsPlatformBackend
) : KNodeTlsModule {
    override fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
    ): KNodeNetServer {
        val srv = TlsServer(backend, options)
        if (secureConnectionListener != null) {
            srv.onSecureConnection(secureConnectionListener)
        }
        return srv
    }

    override fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)?
    ): KNodeTlsSocket {
        val extraCas = KNodeTls.snapshotExtraCas()
        val effectiveOptions = if (extraCas.isEmpty()) {
            options
        } else {
            options.copy(ca = options.ca + extraCas)
        }
        val sock = TLSSocket().attachBackend(backend)
        return sock.connectTls(effectiveOptions, secureConnectListener)
    }

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
        TlsSecureContext(options)

    override fun getCiphers(): List<String> = backend.getCiphers()
}
