package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeAsyncHooks] for `node:async_hooks`.
 */
object KNodeAsyncHooksModuleProvider : KNodeBuiltinModuleProvider<KNodeAsyncHooksModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.ASYNC_HOOKS

    override fun create(): KNodeAsyncHooksModule = KNodeAsyncHooks
}
