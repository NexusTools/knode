package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:perf_hooks` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultPerfHooksModule].
 */
actual object KNodePerfHooks : KNodePerfHooksModule {
    private fun target(): KNodePerfHooksModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.PERF_HOOKS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.PERF_HOOKS)
        return if (loaded != null && loaded !== this) {
            loaded as KNodePerfHooksModule
        } else {
            DefaultPerfHooksModule
        }
    }

    override val performance: KNodePerformance
        get() = target().performance

    override fun createObserver(
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): KNodePerformanceObserver = target().createObserver(callback)

    actual fun createObserver(
        performance: Performance,
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): PerformanceObserver = DefaultPerfHooksModule.createObserver(performance, callback)

    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor =
        target().monitorEventLoopDelay(resolutionMs)
}
