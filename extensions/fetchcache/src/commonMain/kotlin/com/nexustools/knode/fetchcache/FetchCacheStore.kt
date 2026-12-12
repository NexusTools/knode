package com.nexustools.knode.fetchcache

import com.nexustools.knode.io.KNodeReadable

/**
 * Asynchronous persistence backend contract for [FetchCache].
 */
interface FetchCacheStore {
    suspend fun readMeta(primaryKey: String, variantKey: String): FetchCacheEntry?
    suspend fun openBody(primaryKey: String, variantKey: String): KNodeReadable?
    suspend fun beginWrite(primaryKey: String, variantKey: String): FetchCacheWriteTransaction
    suspend fun updateMeta(entry: FetchCacheEntry)
    suspend fun delete(primaryKey: String, variantKey: String)
    suspend fun listMeta(primaryKey: String? = null): List<FetchCacheEntry>
    suspend fun clear()
}
