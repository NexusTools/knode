package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeTlsSecureContext
import com.nexustools.knode.model.KNodeTlsOptions

internal class TlsSecureContext(
    override val options: KNodeTlsOptions
) : KNodeTlsSecureContext {
    override var isDisposed: Boolean = false
        private set

    override fun dispose() {
        isDisposed = true
    }
}
