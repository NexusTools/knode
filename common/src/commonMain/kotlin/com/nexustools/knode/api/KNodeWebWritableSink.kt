package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * Underlying sink callbacks for `webstreams.createWritableStream`.
 */
interface KNodeWebWritableSink {
    fun start(): KNodePromise<Unit>? = null
    fun write(chunk: KNodeBuffer): KNodePromise<Unit>? = null
    fun close(): KNodePromise<Unit>? = null
    fun abort(reason: Throwable? = null): KNodePromise<Unit>? = null
}
