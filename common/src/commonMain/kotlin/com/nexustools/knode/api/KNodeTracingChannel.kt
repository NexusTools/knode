package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise

/**
 * Structured start/end/error tracing channel created by `diagnostics_channel.tracingChannel`.
 */
interface KNodeTracingChannel {
    val hasSubscribers: Boolean

    fun <R> traceSync(fn: () -> R, context: MutableMap<String, Any?> = linkedMapOf()): R
    fun <R> tracePromise(fn: () -> KNodePromise<R>, context: MutableMap<String, Any?> = linkedMapOf()): KNodePromise<R>
    fun subscribe(
        onStart: ((Map<String, Any?>) -> Unit)? = null,
        onEnd: ((Map<String, Any?>) -> Unit)? = null,
        onAsyncStart: ((Map<String, Any?>) -> Unit)? = null,
        onAsyncEnd: ((Map<String, Any?>) -> Unit)? = null,
        onError: ((Map<String, Any?>) -> Unit)? = null
    ): KNodeDisposable
}
