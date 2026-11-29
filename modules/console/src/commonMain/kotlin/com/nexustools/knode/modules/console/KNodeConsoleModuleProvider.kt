package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeConsole] for `node:console`.
 */
object KNodeConsoleModuleProvider : KNodeBuiltinModuleProvider<KNodeConsoleModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.CONSOLE

    override fun create(): KNodeConsoleModule = KNodeConsole
}
