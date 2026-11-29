package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.model.KNodeVmScriptOptions

/**
 * Pre-compiled `vm.Script` delegating compilation and isolated execution to the registered [KNodeVmEngine].
 */
class Script(
    val code: String,
    val options: KNodeVmScriptOptions = KNodeVmScriptOptions()
) : KNodeVmScript {
    private val compiled: KNodeVmScript = KNodeVm.compileScript(code, options)

    override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
        compiled.runInContext(context, options)

    fun runInNewContext(
        sandbox: Map<String, Any?> = emptyMap(),
        options: KNodeVmScriptOptions = this.options
    ): Any? {
        val ctx = KNodeVm.createContext(sandbox)
        return runInContext(ctx, options)
    }

    override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
        compiled.runInThisContext(options)
}
