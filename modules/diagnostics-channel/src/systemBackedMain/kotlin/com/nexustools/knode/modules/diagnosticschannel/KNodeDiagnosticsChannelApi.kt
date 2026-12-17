package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannelModule

/**
 * Native/JVM `node:diagnostics_channel` implementation backed by [DefaultDiagnosticsChannelModule].
 */
actual object KNodeDiagnosticsChannelApi : KNodeDiagnosticsChannelModule by DefaultDiagnosticsChannelModule {
    actual fun unsubscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): Boolean = DefaultDiagnosticsChannelModule.unsubscribe(name, onMessage)
}
