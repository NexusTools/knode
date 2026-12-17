package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:diagnostics_channel` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultDiagnosticsChannelModule].
 */
actual object KNodeDiagnosticsChannelApi : KNodeDiagnosticsChannelModule {
    private fun target(): KNodeDiagnosticsChannelModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.DIAGNOSTICS_CHANNEL)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.DIAGNOSTICS_CHANNEL)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeDiagnosticsChannelModule
        } else {
            DefaultDiagnosticsChannelModule
        }
    }

    override fun channel(name: String): KNodeDiagnosticsChannel = target().channel(name)

    override fun hasSubscribers(name: String): Boolean = target().hasSubscribers(name)

    override fun subscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): KNodeDisposable = target().subscribe(name, onMessage)

    actual fun unsubscribe(
        name: String,
        onMessage: (message: Any?, name: String) -> Unit
    ): Boolean = DefaultDiagnosticsChannelModule.unsubscribe(name, onMessage)

    override fun tracingChannel(name: String): KNodeTracingChannel = target().tracingChannel(name)
}
