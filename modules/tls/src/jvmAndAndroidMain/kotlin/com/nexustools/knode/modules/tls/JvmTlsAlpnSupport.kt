package com.nexustools.knode.modules.tls

import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket

internal expect object JvmTlsAlpnSupport {
    fun applyAlpnProtocols(params: SSLParameters, protocols: List<String>)
    fun queryAlpnProtocol(socket: SSLSocket): String?
    fun queryAlpnProtocol(engine: SSLEngine): String?
}
