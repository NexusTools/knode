package com.nexustools.knode.modules.zlib

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeZlib] for `node:zlib`.
 */
object KNodeZlibModuleProvider : KNodeBuiltinModuleProvider<KNodeZlibModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.ZLIB

    override fun create(): KNodeZlibModule = KNodeZlib
}
