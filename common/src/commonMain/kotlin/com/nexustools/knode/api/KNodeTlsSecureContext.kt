package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Reusable TLS certificate/key security context created by `tls.createSecureContext`.
 */
interface KNodeTlsSecureContext : KNodeDisposable {
    val options: KNodeTlsOptions
}
