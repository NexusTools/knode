package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Event loop latency histogram monitor created by `perf_hooks.monitorEventLoopDelay`.
 */
interface KNodeEventLoopDelayMonitor : KNodeDisposable {
    val min: Long
    val max: Long
    val mean: Double
    val stddev: Double

    fun enable(): Boolean
    fun disable(): Boolean
    fun reset()
    fun percentile(percentile: Double): Long
}
