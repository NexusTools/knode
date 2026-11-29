package com.nexustools.knode.api

import com.nexustools.knode.promise.KNodePromise

/**
 * WHATWG `WritableStream` contract exposed by `webstreams` (`node:stream/web`).
 */
interface KNodeWebWritableStream {
    val locked: Boolean

    fun getWriter(): KNodeWebWritableStreamWriter
    fun close(): KNodePromise<Unit>
    fun abort(reason: Throwable? = null): KNodePromise<Unit>
}
