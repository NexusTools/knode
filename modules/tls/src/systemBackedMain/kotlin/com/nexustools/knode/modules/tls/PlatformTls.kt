package com.nexustools.knode.modules.tls

import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions

internal expect object PlatformTls {
    fun connectTls(
        options: KNodeTlsConnectOptions,
        onCancelHook: ((() -> Unit) -> Unit)? = null
    ): TlsTransportConnection

    fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener

    fun getCiphers(): List<String>
}
