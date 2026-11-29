package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:diagnostics_channel` module contract.
 */
interface KNodeDiagnosticsChannelModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.DIAGNOSTICS_CHANNEL

    fun channel(name: String): KNodeDiagnosticsChannel
    fun hasSubscribers(name: String): Boolean
    fun subscribe(name: String, onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable
    fun tracingChannel(name: String): KNodeTracingChannel
}
