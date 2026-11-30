package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:tls` module implementation providing TLS sockets, servers, and secure contexts.
 */
object KNodeTls : KNodeTlsModule {
    private val delegate: KNodeTlsModule by lazy { createPlatformTlsModule() }
    private val extraCaLock = KNodePlatformLock()
    private val extraCas = mutableListOf<KNodeBuffer>()

    internal fun resolveBackend(): TlsPlatformBackend? =
        (delegate as? BasePlatformTlsModule)?.backend

    internal fun registerExtraCa(certPem: KNodeBuffer): KNodeDisposable {
        extraCaLock.withLock { extraCas.add(certPem) }
        var disposed = false
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = extraCaLock.withLock { disposed }

            override fun dispose() {
                extraCaLock.withLock {
                    if (!disposed) {
                        disposed = true
                        extraCas.remove(certPem)
                    }
                }
            }
        }
    }

    internal fun snapshotExtraCas(): List<KNodeBuffer> =
        extraCaLock.withLock { extraCas.toList() }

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
