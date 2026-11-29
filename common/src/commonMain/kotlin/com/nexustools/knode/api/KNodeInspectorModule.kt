package com.nexustools.knode.api

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:inspector` module contract for runtime debugging sessions.
 */
interface KNodeInspectorModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.INSPECTOR

    fun open(port: Int = 9229, host: String = "127.0.0.1", wait: Boolean = false)
    fun close()
    fun url(): String?
    fun waitForDebugger()
    fun createSession(): KNodeInspectorSession
}
