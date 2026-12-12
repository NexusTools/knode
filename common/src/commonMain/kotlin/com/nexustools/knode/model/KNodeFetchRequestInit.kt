package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException

/**
 * Request initialization options for `fetch`.
 *
 * @property cache WHATWG `RequestInit.cache` mode: `"default"`, `"no-store"`, `"reload"`,
 * `"no-cache"`, `"force-cache"`, or `"only-if-cached"`.
 */
data class KNodeFetchRequestInit(
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: KNodeBuffer? = null,
    val redirect: String = "follow",
    val signal: KNodeAbortSignal? = null,
    val cache: String = CACHE_DEFAULT
) {
    companion object {
        const val CACHE_DEFAULT: String = "default"
        const val CACHE_NO_STORE: String = "no-store"
        const val CACHE_RELOAD: String = "reload"
        const val CACHE_NO_CACHE: String = "no-cache"
        const val CACHE_FORCE_CACHE: String = "force-cache"
        const val CACHE_ONLY_IF_CACHED: String = "only-if-cached"

        val VALID_CACHE_MODES: Set<String> = setOf(
            CACHE_DEFAULT,
            CACHE_NO_STORE,
            CACHE_RELOAD,
            CACHE_NO_CACHE,
            CACHE_FORCE_CACHE,
            CACHE_ONLY_IF_CACHED
        )

        fun invalidCacheModeException(cache: String): KNodeException? =
            if (cache in VALID_CACHE_MODES) {
                null
            } else {
                KNodeException(
                    message = "Invalid fetch cache mode '$cache'; expected one of: ${VALID_CACHE_MODES.joinToString(", ")}",
                    code = "ERR_INVALID_ARG_VALUE"
                )
            }
    }
}
