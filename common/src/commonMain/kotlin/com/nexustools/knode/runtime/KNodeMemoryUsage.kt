package com.nexustools.knode.runtime

/**
 * Process memory snapshot returned by [KNodeProcess.memoryUsage].
 */
data class KNodeMemoryUsage(
    val rss: Long,
    val heapTotal: Long,
    val heapUsed: Long,
    val external: Long = 0L,
    val arrayBuffers: Long = 0L
)
