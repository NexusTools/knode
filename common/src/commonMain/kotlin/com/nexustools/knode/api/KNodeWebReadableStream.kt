package com.nexustools.knode.api

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.promise.KNodePromise

/**
 * WHATWG `ReadableStream` contract exposed by `webstreams` (`node:stream/web`).
 */
interface KNodeWebReadableStream {
    val locked: Boolean

    fun getReader(): KNodeWebReadableStreamReader
    fun cancel(reason: Throwable? = null): KNodePromise<Unit>
    fun pipeTo(destination: KNodeWebWritableStream, signal: KNodeAbortSignal? = null): KNodePromise<Unit>
    fun pipeThrough(transform: KNodeWebTransformStream, signal: KNodeAbortSignal? = null): KNodeWebReadableStream
    fun tee(): Pair<KNodeWebReadableStream, KNodeWebReadableStream>
}
