package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeVmScriptOptions

/**
 * Pre-compiled script object created by `vm.compileScript`.
 */
interface KNodeVmScript {
    fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions = KNodeVmScriptOptions()): Any?
    fun runInThisContext(options: KNodeVmScriptOptions = KNodeVmScriptOptions()): Any?
}
