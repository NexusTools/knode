package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * WHATWG `WritableStreamDefaultWriter` contract.
 */
interface KNodeWebWritableStreamWriter {
    val closed: KNodePromise<Unit>
    val ready: KNodePromise<Unit>
    val desiredSize: Int?

    fun write(chunk: KNodeBuffer): KNodePromise<Unit>
    fun close(): KNodePromise<Unit>
    fun abort(reason: Throwable? = null): KNodePromise<Unit>
    fun releaseLock()
}
