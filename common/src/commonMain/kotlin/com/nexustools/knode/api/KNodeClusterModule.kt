package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:cluster` module contract for multi-process worker scaling.
 */
interface KNodeClusterModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CLUSTER

    val isPrimary: Boolean
    val isWorker: Boolean
    val worker: KNodeClusterWorker?
    val workers: Map<Int, KNodeClusterWorker>
    val settings: KNodeClusterSettings

    fun setupPrimary(settings: KNodeClusterSettings = KNodeClusterSettings())
    fun fork(env: Map<String, String> = emptyMap()): KNodeClusterWorker
    fun disconnect(callback: (() -> Unit)? = null)
    fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable
    fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable
}
