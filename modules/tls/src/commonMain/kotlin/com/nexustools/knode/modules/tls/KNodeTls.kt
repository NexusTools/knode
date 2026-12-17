package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable

/**
 * Built-in `node:tls` module implementation providing TLS sockets, servers, and secure contexts.
 */
expect object KNodeTls : KNodeTlsModule {
    internal fun registerExtraCa(certPem: KNodeBuffer): KNodeDisposable
    internal fun snapshotExtraCas(): List<KNodeBuffer>
}
