package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:inspector` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultInspectorModule].
 */
actual object KNodeInspector : KNodeInspectorModule {
    private fun target(): KNodeInspectorModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.INSPECTOR)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.INSPECTOR)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeInspectorModule
        } else {
            DefaultInspectorModule
        }
    }

    actual fun registerBackend(backend: KNodeInspectorBackend) = DefaultInspectorModule.registerBackend(backend)
    actual fun clearBackend() = DefaultInspectorModule.clearBackend()
    actual fun currentBackend(): KNodeInspectorBackend? = DefaultInspectorModule.currentBackend()

    override fun open(port: Int, host: String, wait: Boolean) = target().open(port, host, wait)
    override fun close() = target().close()
    override fun url(): String? = target().url()
    override fun waitForDebugger() = target().waitForDebugger()
    override fun createSession(): KNodeInspectorSession = target().createSession()
}
