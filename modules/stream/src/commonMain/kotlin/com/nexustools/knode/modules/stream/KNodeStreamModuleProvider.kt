package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeStream] for `node:stream`.
 */
object KNodeStreamModuleProvider : KNodeBuiltinModuleProvider<KNodeStreamModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.STREAM

    override fun create(): KNodeStreamModule = KNodeStream
}
