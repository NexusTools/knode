package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingClusterModule : KNodeClusterModule {
    private fun target(): KNodeClusterModule =
        KNodeModuleRegistry.getOrLoad(KNodeModuleId.CLUSTER) as KNodeClusterModule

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
