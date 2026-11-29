package com.nexustools.knode.model

/**
 * Performance measurement entry produced by `perf_hooks.performance`.
 */
data class KNodePerformanceEntry(
    val name: String,
    val entryType: String,
    val startTime: Double,
    val duration: Double
)
