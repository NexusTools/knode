package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorModule

/**
 * Native/JVM `node:inspector` implementation backed by [DefaultInspectorModule].
 */
actual object KNodeInspector : KNodeInspectorModule by DefaultInspectorModule {
    actual fun registerBackend(backend: KNodeInspectorBackend) = DefaultInspectorModule.registerBackend(backend)
    actual fun clearBackend() = DefaultInspectorModule.clearBackend()
    actual fun currentBackend(): KNodeInspectorBackend? = DefaultInspectorModule.currentBackend()
}
