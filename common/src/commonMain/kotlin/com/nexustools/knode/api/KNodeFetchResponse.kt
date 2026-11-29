package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.promise.KNodePromise

/**
 * WHATWG `Response` returned by `fetch`.
 */
interface KNodeFetchResponse {
    val status: Int
    val statusText: String
    val ok: Boolean
    val url: String
    val redirected: Boolean
    val headers: KNodeFetchHeaders
    val body: KNodeReadable?
    val bodyUsed: Boolean

    fun arrayBuffer(): KNodePromise<KNodeBuffer>
    fun bytes(): KNodePromise<KNodeBuffer>
    fun text(): KNodePromise<String>
    fun clone(): KNodeFetchResponse
}
