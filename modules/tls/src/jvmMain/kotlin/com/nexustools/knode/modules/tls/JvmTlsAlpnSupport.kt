package com.nexustools.knode.modules.tls

import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket

internal actual object JvmTlsAlpnSupport {
    actual fun applyAlpnProtocols(params: SSLParameters, protocols: List<String>) {
        if (protocols.isNotEmpty()) {
            params.applicationProtocols = protocols.toTypedArray()
        }
    }

    actual fun queryAlpnProtocol(socket: SSLSocket): String? =
        socket.applicationProtocol?.takeIf { it.isNotEmpty() }

    actual fun queryAlpnProtocol(engine: SSLEngine): String? =
        engine.applicationProtocol?.takeIf { it.isNotEmpty() }
}
