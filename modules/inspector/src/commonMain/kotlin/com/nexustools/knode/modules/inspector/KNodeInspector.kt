package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:inspector` module implementation backed by a pluggable [KNodeInspectorBackend] SPI.
 */
object KNodeInspector : KNodeInspectorModule {
    private val lock = KNodePlatformLock()
    private var activeBackend: KNodeInspectorBackend? = null

    fun registerBackend(backend: KNodeInspectorBackend) {
        lock.withLock {
            activeBackend = backend
        }
    }

    fun clearBackend() {
        lock.withLock {
            activeBackend = null
        }
    }

    fun currentBackend(): KNodeInspectorBackend? = lock.withLock { activeBackend }

    override fun open(port: Int, host: String, wait: Boolean) {
        val backend = currentBackend() ?: throw KNodeUnsupportedCapabilityException(
            capability = "inspector.open",
            message = "inspector.open($host:$port) requires a registered KNodeInspectorBackend SPI"
        )
        backend.open(port, host, wait)
    }

    override fun close() {
        currentBackend()?.close()
    }

    override fun url(): String? = currentBackend()?.url()

    override fun waitForDebugger() {
        val backend = currentBackend() ?: throw KNodeUnsupportedCapabilityException(
            capability = "inspector.waitForDebugger",
            message = "inspector.waitForDebugger() requires a registered KNodeInspectorBackend SPI"
        )
        backend.waitForDebugger()
    }

    override fun createSession(): KNodeInspectorSession = Session()
}
