package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeInspector] for `node:inspector`.
 */
object KNodeInspectorModuleProvider : KNodeBuiltinModuleProvider<KNodeInspectorModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.INSPECTOR

    override fun create(): KNodeInspectorModule = KNodeInspector
}
