package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchModule

internal expect object FetchCacheTestBootstrap {
    fun ensureRuntimeInstalled()
    fun hasWorkingFileSystem(): Boolean
    fun upstreamFetch(): KNodeFetchModule
}
