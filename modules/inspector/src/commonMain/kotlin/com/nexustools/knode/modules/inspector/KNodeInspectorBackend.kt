package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorSession

/**
 * Pluggable SPI backend for `node:inspector` server lifecycle and CDP session dispatch.
 */
interface KNodeInspectorBackend {
    fun open(port: Int = 9229, host: String = "127.0.0.1", wait: Boolean = false): String
    fun close()
    fun url(): String?
    fun waitForDebugger()
    fun createSession(): KNodeInspectorSession
}
