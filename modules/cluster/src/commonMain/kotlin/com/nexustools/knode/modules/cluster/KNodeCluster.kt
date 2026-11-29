package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings

/**
 * Built-in `node:cluster` module orchestrating primary/worker processes and IPC lifecycle.
 */
object KNodeCluster : KNodeClusterModule {
    private val delegate: KNodeClusterModule by lazy { createPlatformClusterModule() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformClusterModule

    override val isPrimary: Boolean
        get() = delegate.isPrimary

    override val isWorker: Boolean
        get() = delegate.isWorker

    override val worker: KNodeClusterWorker?
        get() = delegate.worker

    override val workers: Map<Int, KNodeClusterWorker>
        get() = delegate.workers

    override val settings: KNodeClusterSettings
        get() = delegate.settings

    override fun setupPrimary(settings: KNodeClusterSettings) = delegate.setupPrimary(settings)

    override fun fork(env: Map<String, String>): KNodeClusterWorker = delegate.fork(env)

    override fun disconnect(callback: (() -> Unit)?) = delegate.disconnect(callback)

    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable = delegate.onFork(listener)

    override fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable =
        delegate.onExit(listener)
}
