package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:tls` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeTls : KNodeTlsModule {
    private inline fun target(): KNodeTlsModule {
        val resolved = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.TLS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS)
        if (resolved == null || resolved === this) throw KNodeUnsupportedCapabilityException("tls")
        return resolved as KNodeTlsModule
    }

    internal actual fun registerExtraCa(certPem: KNodeBuffer): KNodeDisposable =
        TlsExtraCaStore.registerExtraCa(certPem)

    internal actual fun snapshotExtraCas(): List<KNodeBuffer> =
        TlsExtraCaStore.snapshotExtraCas()

    override fun createServer(options: KNodeTlsOptions, secureConnectionListener: ((KNodeTlsSocket) -> Unit)?): KNodeNetServer =
        target().createServer(options, secureConnectionListener)

    override fun connect(options: KNodeTlsConnectOptions, secureConnectListener: (() -> Unit)?): KNodeTlsSocket =
        target().connect(options, secureConnectListener)

    override fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext =
        target().createSecureContext(options)

    override fun getCiphers(): List<String> = target().getCiphers()
}
