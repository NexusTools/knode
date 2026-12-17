package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.model.KNodeVmScriptOptions

/**
 * Native/JVM `node:vm` implementation backed by [DefaultVmModule].
 */
actual object KNodeVm : KNodeVmModule by DefaultVmModule {
    actual fun registerEngine(engine: KNodeVmEngine) = DefaultVmModule.registerEngine(engine)
    actual fun clearEngine() = DefaultVmModule.clearEngine()
    actual fun currentEngine(): KNodeVmEngine? = DefaultVmModule.currentEngine()

    actual fun runInContext(
        code: String,
        context: KNodeVmContext,
        options: KNodeVmScriptOptions
    ): Any? = DefaultVmModule.runInContext(code, context, options)
}
