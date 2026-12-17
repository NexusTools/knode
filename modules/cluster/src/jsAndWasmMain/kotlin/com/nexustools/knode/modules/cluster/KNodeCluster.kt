package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:cluster` entry point delegating to the registered Node.js implementation.
 */
actual object KNodeCluster : KNodeClusterModule {
    internal actual fun isNativeBackend(): Boolean = false

    private fun target(): KNodeClusterModule {
        val resolved = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.CLUSTER)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.CLUSTER)
        if (resolved == null || resolved === this) {
            throw KNodeUnsupportedCapabilityException("cluster")
        }
        return resolved as KNodeClusterModule
    }

    override val isPrimary: Boolean get() = target().isPrimary
    override val isWorker: Boolean get() = target().isWorker
    override val worker: KNodeClusterWorker? get() = target().worker
    override val workers: Map<Int, KNodeClusterWorker> get() = target().workers
    override val settings: KNodeClusterSettings get() = target().settings

    override fun setupPrimary(settings: KNodeClusterSettings) = target().setupPrimary(settings)
    override fun fork(env: Map<String, String>): KNodeClusterWorker = target().fork(env)
    override fun disconnect(callback: (() -> Unit)?) = target().disconnect(callback)
    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable = target().onFork(listener)
    override fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable =
        target().onExit(listener)
}
