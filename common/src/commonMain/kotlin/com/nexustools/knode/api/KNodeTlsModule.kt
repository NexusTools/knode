package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:tls` module contract for TLS sockets, servers, and secure contexts.
 */
interface KNodeTlsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.TLS

    fun createServer(
        options: KNodeTlsOptions,
        secureConnectionListener: ((KNodeTlsSocket) -> Unit)? = null
    ): KNodeNetServer

    fun connect(
        options: KNodeTlsConnectOptions,
        secureConnectListener: (() -> Unit)? = null
    ): KNodeTlsSocket

    fun createSecureContext(options: KNodeTlsOptions): KNodeTlsSecureContext
    fun getCiphers(): List<String>
}
