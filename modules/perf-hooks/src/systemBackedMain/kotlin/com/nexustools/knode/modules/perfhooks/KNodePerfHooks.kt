package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.model.KNodePerformanceEntry

/**
 * Native/JVM `node:perf_hooks` implementation backed by [DefaultPerfHooksModule].
 */
actual object KNodePerfHooks : KNodePerfHooksModule by DefaultPerfHooksModule {
    actual fun createObserver(
        performance: Performance,
        callback: (List<KNodePerformanceEntry>) -> Unit
    ): PerformanceObserver = DefaultPerfHooksModule.createObserver(performance, callback)
}
