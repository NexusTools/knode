package com.nexustools.knode.modules.tls

import android.os.Build
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket

internal actual object JvmTlsAlpnSupport {
    actual fun applyAlpnProtocols(params: SSLParameters, protocols: List<String>) {
        if (protocols.isNotEmpty() && (Build.VERSION.SDK_INT == 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)) {
            params.applicationProtocols = protocols.toTypedArray()
        }
    }

    actual fun queryAlpnProtocol(socket: SSLSocket): String? =
        if (Build.VERSION.SDK_INT == 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            socket.applicationProtocol?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

    actual fun queryAlpnProtocol(engine: SSLEngine): String? =
        if (Build.VERSION.SDK_INT == 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            engine.applicationProtocol?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
}
