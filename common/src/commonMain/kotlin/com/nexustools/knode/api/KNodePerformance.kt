package com.nexustools.knode.api

import com.nexustools.knode.model.KNodePerformanceEntry

/**
 * High-resolution `performance` timing and marks contract exposed by `perf_hooks`.
 */
interface KNodePerformance {
    val timeOrigin: Double

    fun now(): Double
    fun mark(name: String): KNodePerformanceEntry
    fun measure(name: String, startMark: String? = null, endMark: String? = null): KNodePerformanceEntry
    fun clearMarks(name: String? = null)
    fun clearMeasures(name: String? = null)
    fun getEntries(): List<KNodePerformanceEntry>
    fun getEntriesByName(name: String, type: String? = null): List<KNodePerformanceEntry>
    fun getEntriesByType(type: String): List<KNodePerformanceEntry>
}
