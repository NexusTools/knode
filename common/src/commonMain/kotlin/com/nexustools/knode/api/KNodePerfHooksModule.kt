package com.nexustools.knode.api

import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:perf_hooks` module contract for high-resolution timing and loop delay metrics.
 */
interface KNodePerfHooksModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.PERF_HOOKS

    val performance: KNodePerformance

    fun createObserver(callback: (List<KNodePerformanceEntry>) -> Unit): KNodePerformanceObserver
    fun monitorEventLoopDelay(resolutionMs: Int = 10): KNodeEventLoopDelayMonitor
}
