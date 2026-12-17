package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.model.KNodePerformanceEntry

/**
 * Built-in `node:perf_hooks` module implementation.
 */
expect object KNodePerfHooks : KNodePerfHooksModule {
    fun createObserver(
        performance: Performance,
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): PerformanceObserver
}
