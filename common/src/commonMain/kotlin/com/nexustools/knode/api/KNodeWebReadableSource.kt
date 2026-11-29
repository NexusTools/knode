package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * Underlying source callbacks for `webstreams.createReadableStream`.
 */
interface KNodeWebReadableSource {
    fun start(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? = null
    fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? = null
    fun cancel(reason: Throwable? = null): KNodePromise<Unit>? = null
}
