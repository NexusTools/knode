package com.nexustools.knode.modules.v8

import com.nexustools.knode.api.KNodeV8Module
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeV8] for `node:v8`.
 */
object KNodeV8ModuleProvider : KNodeBuiltinModuleProvider<KNodeV8Module> {
    override val moduleId: KNodeModuleId = KNodeModuleId.V8

    override fun create(): KNodeV8Module = KNodeV8
}
