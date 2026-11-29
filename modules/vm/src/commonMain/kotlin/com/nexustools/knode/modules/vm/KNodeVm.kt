package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:vm` module implementation backed by a pluggable [KNodeVmEngine] SPI.
 */
object KNodeVm : KNodeVmModule {
    private val lock = KNodePlatformLock()
    private var activeEngine: KNodeVmEngine? = null

    fun registerEngine(engine: KNodeVmEngine) {
        lock.withLock {
            activeEngine = engine
        }
    }

    fun clearEngine() {
        lock.withLock {
            activeEngine = null
        }
    }

    fun currentEngine(): KNodeVmEngine? = lock.withLock { activeEngine }

    override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext =
        currentEngine()?.createContext(sandbox) ?: Context(sandbox)

    override fun isContext(value: Any?): Boolean = value is KNodeVmContext

    fun runInContext(
        code: String,
        context: KNodeVmContext,
        options: KNodeVmScriptOptions = KNodeVmScriptOptions()
    ): Any? = requireEngine("vm.runInContext").runInContext(code, context, options)

    override fun runInNewContext(
        code: String,
        sandbox: Map<String, Any?>,
        options: KNodeVmScriptOptions
    ): Any? {
        val engine = requireEngine("vm.runInNewContext")
        val ctx = engine.createContext(sandbox)
        return engine.runInContext(code, ctx, options)
    }

    override fun runInThisContext(
        code: String,
        options: KNodeVmScriptOptions
    ): Any? = requireEngine("vm.runInThisContext").runInThisContext(code, options)

    override fun compileScript(
        code: String,
        options: KNodeVmScriptOptions
    ): KNodeVmScript = requireEngine("vm.compileScript").compileScript(code, options)

    private fun requireEngine(operation: String): KNodeVmEngine =
        currentEngine() ?: throw KNodeUnsupportedCapabilityException(
            capability = operation,
            message = "$operation requires an installed KNodeVmEngine SPI (such as NJS)"
        )
}
