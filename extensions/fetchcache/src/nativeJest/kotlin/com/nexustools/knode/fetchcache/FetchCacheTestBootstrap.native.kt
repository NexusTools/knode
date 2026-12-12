package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.modules.fetch.KNodeFetch

internal actual object FetchCacheTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        // Native backends resolve lazily via Platform*Factory.
    }

    actual fun hasWorkingFileSystem(): Boolean = true

    actual fun upstreamFetch(): KNodeFetchModule = KNodeFetch
}
