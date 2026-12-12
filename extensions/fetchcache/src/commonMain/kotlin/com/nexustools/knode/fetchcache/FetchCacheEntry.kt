package com.nexustools.knode.fetchcache

/**
 * Persisted metadata record for a cached HTTP response variant.
 */
data class FetchCacheEntry(
    val primaryKey: String,
    val variantKey: String,
    val method: String,
    val url: String,
    val finalUrl: String = url,
    val redirected: Boolean = false,
    val status: Int,
    val statusText: String,
    val headers: Map<String, String>,
    val varyHeaders: Map<String, String>,
    val requestSentAtMs: Long,
    val responseReceivedAtMs: Long,
    val storedAtMs: Long,
    val lastAccessedAtMs: Long,
    val bodySizeBytes: Long
)
