package com.nexustools.knode.fetchcache

/**
 * Diagnostic lifecycle event emitted by [FetchCache] when [FetchCacheOptions.onEvent] is configured.
 */
sealed class FetchCacheEvent {
    abstract val url: String
    abstract val timestampMs: Long

    data class Hit(
        override val url: String,
        override val timestampMs: Long,
        val ageSeconds: Long
    ) : FetchCacheEvent()

    data class Miss(
        override val url: String,
        override val timestampMs: Long
    ) : FetchCacheEvent()

    data class Revalidated(
        override val url: String,
        override val timestampMs: Long,
        val status: Int
    ) : FetchCacheEvent()

    data class StaleServed(
        override val url: String,
        override val timestampMs: Long,
        val reason: String
    ) : FetchCacheEvent()

    data class Stored(
        override val url: String,
        override val timestampMs: Long,
        val bodyBytes: Long
    ) : FetchCacheEvent()

    data class Evicted(
        override val url: String,
        override val timestampMs: Long,
        val bodyBytes: Long,
        val reason: String
    ) : FetchCacheEvent()

    data class Invalidated(
        override val url: String,
        override val timestampMs: Long
    ) : FetchCacheEvent()
}
