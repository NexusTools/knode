package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Observer receiving batched [com.nexustools.knode.model.KNodePerformanceEntry] notifications.
 */
interface KNodePerformanceObserver : KNodeDisposable {
    fun observe(entryTypes: List<String>)
    fun disconnect()
}
