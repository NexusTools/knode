package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodePerfHooks] for `node:perf_hooks`.
 */
object KNodePerfHooksModuleProvider : KNodeBuiltinModuleProvider<KNodePerfHooksModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.PERF_HOOKS

    override fun create(): KNodePerfHooksModule = KNodePerfHooks
}
