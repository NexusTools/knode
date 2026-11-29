package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeTty] for `node:tty`.
 */
object KNodeTtyModuleProvider : KNodeBuiltinModuleProvider<KNodeTtyModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.TTY

    override fun create(): KNodeTtyModule = KNodeTty
}
