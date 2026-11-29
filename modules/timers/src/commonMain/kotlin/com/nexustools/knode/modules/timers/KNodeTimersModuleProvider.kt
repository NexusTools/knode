package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeTimers] for `node:timers`.
 */
object KNodeTimersModuleProvider : KNodeBuiltinModuleProvider<KNodeTimersModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.TIMERS

    override fun create(): KNodeTimersModule = KNodeTimers
}
