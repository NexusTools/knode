package com.nexustools.knode.modules.util

import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeUtil] for `node:util`.
 */
object KNodeUtilModuleProvider : KNodeBuiltinModuleProvider<KNodeUtilModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.UTIL

    override fun create(): KNodeUtilModule = KNodeUtil
}
