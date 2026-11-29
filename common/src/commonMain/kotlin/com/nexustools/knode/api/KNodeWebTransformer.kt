package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * Underlying transformer callbacks for `webstreams.createTransformStream`.
 */
interface KNodeWebTransformer {
    fun start(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? = null
    fun transform(chunk: KNodeBuffer, enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? = null
    fun flush(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? = null
}
