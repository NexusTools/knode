package com.nexustools.knode.fetchcache

/**
 * Diagnostic cache metadata exposed on responses returned by [FetchCache].
 */
interface FetchCacheResponseInfo {
    val cacheStatus: FetchCacheStatus
    val storedAtMs: Long?
    val ageSeconds: Long
}
