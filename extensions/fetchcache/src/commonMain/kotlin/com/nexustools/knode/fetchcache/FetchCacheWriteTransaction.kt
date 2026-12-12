package com.nexustools.knode.fetchcache

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Atomic streaming write transaction for storing a response body and metadata into a [FetchCacheStore].
 */
interface FetchCacheWriteTransaction {
    suspend fun writeBody(chunk: KNodeBuffer)
    suspend fun commit(entry: FetchCacheEntry)
    suspend fun abort()
}
