package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.model.KNodeVmScriptOptions

/**
 * Pluggable script compilation and execution engine SPI hooked by NJS or embedders.
 */
interface KNodeVmEngine {
    fun createContext(sandbox: Map<String, Any?> = emptyMap()): KNodeVmContext

    fun compileScript(
        code: String,
        options: KNodeVmScriptOptions = KNodeVmScriptOptions()
    ): KNodeVmScript

    fun runInContext(
        code: String,
        context: KNodeVmContext,
        options: KNodeVmScriptOptions = KNodeVmScriptOptions()
    ): Any?

    fun runInThisContext(
        code: String,
        options: KNodeVmScriptOptions = KNodeVmScriptOptions()
    ): Any?
}
