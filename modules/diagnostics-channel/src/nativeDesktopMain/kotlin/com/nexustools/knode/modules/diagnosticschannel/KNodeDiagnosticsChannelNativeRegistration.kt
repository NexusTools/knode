@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_diagnostics_channel_register")
fun knodeModDiagnosticsChannelRegister() {
    KNodeModuleRegistry.registerProvider(KNodeDiagnosticsChannelModuleProvider)
}
