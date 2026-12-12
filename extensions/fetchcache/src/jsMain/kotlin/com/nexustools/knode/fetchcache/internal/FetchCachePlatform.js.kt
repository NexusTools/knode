package com.nexustools.knode.fetchcache.internal

internal actual object FetchCachePlatform {
    actual val isBrowserHttpCacheManaged: Boolean
        get() = js(
            "typeof globalThis.window !== 'undefined' || typeof globalThis.WorkerGlobalScope !== 'undefined'"
        ) as Boolean
}
