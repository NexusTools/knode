package com.nexustools.knode.fetchcache.internal

internal expect object FetchCachePlatform {
    val isBrowserHttpCacheManaged: Boolean
}
