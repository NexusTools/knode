package com.nexustools.knode.fetchcache

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.Clock

/**
 * Configuration options for [FetchCache].
 */
data class FetchCacheOptions(
    val store: FetchCacheStore = MemoryFetchCacheStore(),
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val defaultCacheControl: String? = null,
    val heuristicFreshnessPercent: Int = 10,
    val maxHeuristicFreshnessSeconds: Long = DEFAULT_MAX_HEURISTIC_FRESHNESS_SECONDS,
    val staleWhileRevalidate: Boolean = true,
    val staleIfError: Boolean = true,
    val cacheableMethods: Set<String> = DEFAULT_CACHEABLE_METHODS,
    val respectNoStore: Boolean = true,
    val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    val logger: NullLogger = NullLogger("fetchcache"),
    val onEvent: ((FetchCacheEvent) -> Unit)? = null
) {
    init {
        if (maxTotalBytes < 0L) {
            throw KNodeException("maxTotalBytes must be >= 0, got $maxTotalBytes", code = "ERR_INVALID_ARG_VALUE")
        }
        if (maxEntryBytes < 0L) {
            throw KNodeException("maxEntryBytes must be >= 0, got $maxEntryBytes", code = "ERR_INVALID_ARG_VALUE")
        }
        if (maxEntries < 0) {
            throw KNodeException("maxEntries must be >= 0, got $maxEntries", code = "ERR_INVALID_ARG_VALUE")
        }
        if (heuristicFreshnessPercent !in 0..100) {
            throw KNodeException(
                "heuristicFreshnessPercent must be in 0..100, got $heuristicFreshnessPercent",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
        if (maxHeuristicFreshnessSeconds < 0L) {
            throw KNodeException(
                "maxHeuristicFreshnessSeconds must be >= 0, got $maxHeuristicFreshnessSeconds",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 256L * 1024L * 1024L
        const val DEFAULT_MAX_ENTRY_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_MAX_ENTRIES: Int = 10_000
        const val DEFAULT_MAX_HEURISTIC_FRESHNESS_SECONDS: Long = 7L * 24L * 60L * 60L
        val DEFAULT_CACHEABLE_METHODS: Set<String> = setOf("GET", "HEAD")
    }
}
