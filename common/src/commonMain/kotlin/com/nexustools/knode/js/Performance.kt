package com.nexustools.knode.js

import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.model.KNodePerformanceEntry

/**
 * High-resolution `Performance` built-in class.
 */
expect class Performance : KNodePerformance {
    override val timeOrigin: Double

    override fun now(): Double
    override fun mark(name: String): KNodePerformanceEntry
    override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry
    override fun clearMarks(name: String?)
    override fun clearMeasures(name: String?)
    override fun getEntries(): List<KNodePerformanceEntry>
    override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry>
    override fun getEntriesByType(type: String): List<KNodePerformanceEntry>

    companion object {
        val global: Performance
    }
}
