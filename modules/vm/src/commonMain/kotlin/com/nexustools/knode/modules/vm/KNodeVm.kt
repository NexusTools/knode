package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.model.KNodeVmScriptOptions

/**
 * Built-in `node:vm` module implementation backed by a pluggable [KNodeVmEngine] SPI
 * or a registered JS/Node runtime.
 */
expect object KNodeVm : KNodeVmModule {
    fun registerEngine(engine: KNodeVmEngine)
    fun clearEngine()
    fun currentEngine(): KNodeVmEngine?

    fun runInContext(
        code: String,
        context: KNodeVmContext,
        options: KNodeVmScriptOptions = KNodeVmScriptOptions()
    ): Any?
}
