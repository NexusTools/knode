package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule

/**
 * Built-in `node:inspector` module implementation backed by a pluggable [KNodeInspectorBackend] SPI
 * or a registered JS/Node runtime.
 */
expect object KNodeInspector : KNodeInspectorModule {
    fun registerBackend(backend: KNodeInspectorBackend)
    fun clearBackend()
    fun currentBackend(): KNodeInspectorBackend?
}
