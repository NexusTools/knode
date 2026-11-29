package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise

/**
 * WHATWG `ReadableStreamDefaultReader` contract.
 */
interface KNodeWebReadableStreamReader {
    val closed: KNodePromise<Unit>

    fun read(): KNodePromise<KNodeWebStreamReadResult>
    fun cancel(reason: Throwable? = null): KNodePromise<Unit>
    fun releaseLock()
}
