package com.nexustools.knode.fetchcache

/**
 * Optional synchronous read capability for [FetchCacheStore] implementations,
 * enabling non-suspending fresh cache lookups via [FetchCache.peekFreshSync].
 */
interface SynchronousFetchCacheStore : FetchCacheStore {
    fun listMetaSync(primaryKey: String): List<FetchCacheEntry>
    fun readMetaSync(primaryKey: String, variantKey: String): FetchCacheEntry?
    fun readBodySync(primaryKey: String, variantKey: String): ByteArray?
}
