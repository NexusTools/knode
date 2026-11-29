package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodePerformanceEntry

/**
 * Built-in `node:perf_hooks` module implementation.
 */
object KNodePerfHooks : KNodePerfHooksModule {
    private val defaultPerformance = Performance()

    override val performance: KNodePerformance
        get() = defaultPerformance

    override fun createObserver(
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): KNodePerformanceObserver = PerformanceObserver(defaultPerformance, callback)

    fun createObserver(
        performance: Performance,
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): PerformanceObserver = PerformanceObserver(performance, callback)

    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor =
        EventLoopDelayMonitor(resolutionMs, KNodeEventLoop.current())
}
