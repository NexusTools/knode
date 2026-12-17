package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Built-in `node:tls` module implementation providing TLS sockets, servers, and secure contexts.
 */
actual object KNodeTls : KNodeTlsModule {
    internal actual fun registerExtraCa(certPem: KNodeBuffer): KNodeDisposable =
        TlsExtraCaStore.registerExtraCa(certPem)

    internal actual fun snapshotExtraCas(): List<KNodeBuffer> =
        TlsExtraCaStore.snapshotExtraCas()

    override fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)?
    ): KNodeNetServer {
        val srv = TlsServer(options)
        if (secureConnectionListener != null) {
            srv.onSecureConnection(secureConnectionListener)
        }
        return srv
    }

    override fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)?
    ): KNodeTlsSocket {
        val extraCas = TlsExtraCaStore.snapshotExtraCas()
        val effectiveOptions = if (extraCas.isEmpty()) {
            options
        } else {
            options.copy(ca = options.ca + extraCas)
        }
        return TLSSocket().connectTls(effectiveOptions, secureConnectListener)
    }

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
        TlsSecureContext(options)

    override fun getCiphers(): List<String> = PlatformTls.getCiphers()
}
