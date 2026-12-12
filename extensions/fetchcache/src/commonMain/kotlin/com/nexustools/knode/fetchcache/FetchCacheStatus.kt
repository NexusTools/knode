package com.nexustools.knode.fetchcache

/**
 * Cache outcome status attached to responses returned by [FetchCache].
 */
enum class FetchCacheStatus {
    HIT,
    MISS,
    REVALIDATED,
    STALE,
    BYPASS
}
