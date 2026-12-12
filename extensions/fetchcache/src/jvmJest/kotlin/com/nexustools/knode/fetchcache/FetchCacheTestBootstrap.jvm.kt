package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.modules.fetch.KNodeFetch

internal actual object FetchCacheTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        // System runtime modules (fs, path, crypto, http, fetch, os) lazily resolve native/JVM backends.
    }

    actual fun hasWorkingFileSystem(): Boolean = true

    actual fun upstreamFetch(): KNodeFetchModule = KNodeFetch
}
