package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:vm` module contract for isolated script compilation and evaluation.
 */
interface KNodeVmModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.VM

    fun createContext(sandbox: Map<String, Any?> = emptyMap()): KNodeVmContext
    fun isContext(value: Any?): Boolean
    fun runInNewContext(code: String, sandbox: Map<String, Any?> = emptyMap(), options: KNodeVmScriptOptions = KNodeVmScriptOptions()): Any?
    fun runInThisContext(code: String, options: KNodeVmScriptOptions = KNodeVmScriptOptions()): Any?
    fun compileScript(code: String, options: KNodeVmScriptOptions = KNodeVmScriptOptions()): KNodeVmScript
}
