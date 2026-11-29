package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeDiagnosticsChannelApi] for `node:diagnostics_channel`.
 */
object KNodeDiagnosticsChannelModuleProvider : KNodeBuiltinModuleProvider<KNodeDiagnosticsChannelModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.DIAGNOSTICS_CHANNEL

    override fun create(): KNodeDiagnosticsChannelModule = KNodeDiagnosticsChannelApi
}
