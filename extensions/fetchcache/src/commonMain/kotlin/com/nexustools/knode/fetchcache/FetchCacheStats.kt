package com.nexustools.knode.fetchcache

/**
 * Cumulative cache statistics snapshot reported by [FetchCache.stats].
 */
data class FetchCacheStats(
    val hits: Long = 0L,
    val misses: Long = 0L,
    val revalidations: Long = 0L,
    val staleWhileRevalidateHits: Long = 0L,
    val staleIfErrorHits: Long = 0L,
    val stores: Long = 0L,
    val evictions: Long = 0L,
    val evictedBytes: Long = 0L,
    val bytesStored: Long = 0L
) {
    val revalidated: Long
        get() = revalidations

    val staleServed: Long
        get() = staleWhileRevalidateHits + staleIfErrorHits
}
