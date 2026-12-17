package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannelModule

/**
 * Built-in `node:diagnostics_channel` module implementation.
 */
expect object KNodeDiagnosticsChannelApi : KNodeDiagnosticsChannelModule {
    fun unsubscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): Boolean
}
