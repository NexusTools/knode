package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeModuleHooks
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:module` module contract for module resolution, hooks, and builtin introspection.
 */
interface KNodeModuleModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.MODULE

    val builtinModules: List<String>

    fun isBuiltin(moduleName: String): Boolean
    fun createRequire(filename: String): (String) -> Any?
    fun registerHooks(hooks: KNodeModuleHooks): KNodeDisposable
    fun syncBuiltinESMExports()
}
