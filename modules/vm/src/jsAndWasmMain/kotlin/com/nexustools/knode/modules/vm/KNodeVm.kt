package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:vm` entry point delegating to the registered Node.js or Web implementation
 * when installed, falling back to [DefaultVmModule].
 */
actual object KNodeVm : KNodeVmModule {
    private fun registeredOrNull(): KNodeVmModule? {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.VM)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.VM)
        return if (loaded != null && loaded !== this) loaded as KNodeVmModule else null
    }

    private fun target(): KNodeVmModule = registeredOrNull() ?: DefaultVmModule

    actual fun registerEngine(engine: KNodeVmEngine) = DefaultVmModule.registerEngine(engine)
    actual fun clearEngine() = DefaultVmModule.clearEngine()
    actual fun currentEngine(): KNodeVmEngine? = DefaultVmModule.currentEngine()

    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext =
        target().createContext(sandbox)

    override fun isContext(value: Any?): Boolean =
        target().isContext(value)

    actual fun runInContext(
        code: String,
        context: KNodeVmContext,
        options: KNodeVmScriptOptions
    ): Any? {
        val reg = registeredOrNull()
        return if (reg != null) {
            reg.compileScript(code, options).runInContext(context, options)
        } else {
            DefaultVmModule.runInContext(code, context, options)
        }
    }

    override fun runInNewContext(
        code: String,
        sandbox: Map<String, Any?>,
        options: KNodeVmScriptOptions
    ): Any? = target().runInNewContext(code, sandbox, options)

    override fun runInThisContext(
        code: String,
        options: KNodeVmScriptOptions
    ): Any? = target().runInThisContext(code, options)

    override fun compileScript(
        code: String,
        options: KNodeVmScriptOptions
    ): KNodeVmScript = target().compileScript(code, options)
}
