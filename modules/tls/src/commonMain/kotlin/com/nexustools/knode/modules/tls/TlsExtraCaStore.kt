package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock

internal object TlsExtraCaStore {
    private val extraCaLock = KNodePlatformLock()
    private val extraCas = mutableListOf<KNodeBuffer>()

    fun registerExtraCa(certPem: KNodeBuffer): KNodeDisposable {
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

    fun snapshotExtraCas(): List<KNodeBuffer> =
        extraCaLock.withLock { extraCas.toList() }
}
