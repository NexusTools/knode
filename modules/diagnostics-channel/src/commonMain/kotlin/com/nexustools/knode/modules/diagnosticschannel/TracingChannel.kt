package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise

/**
 * Structured tracing channel dispatching `start`, `end`, `asyncStart`, `asyncEnd`, and `error`
 * lifecycle events for synchronous and [KNodePromise]-returning operations.
 */
class TracingChannel internal constructor(
    val name: String
) : KNodeTracingChannel {
    val start: KNodeDiagnosticsChannel = KNodeDiagnosticsChannelApi.channel("tracing:$name:start")
    val end: KNodeDiagnosticsChannel = KNodeDiagnosticsChannelApi.channel("tracing:$name:end")
    val asyncStart: KNodeDiagnosticsChannel = KNodeDiagnosticsChannelApi.channel("tracing:$name:asyncStart")
    val asyncEnd: KNodeDiagnosticsChannel = KNodeDiagnosticsChannelApi.channel("tracing:$name:asyncEnd")
    val error: KNodeDiagnosticsChannel = KNodeDiagnosticsChannelApi.channel("tracing:$name:error")

    override val hasSubscribers: Boolean
        get() = start.hasSubscribers ||
            end.hasSubscribers ||
            asyncStart.hasSubscribers ||
            asyncEnd.hasSubscribers ||
            error.hasSubscribers

    override fun <R> traceSync(fn: () -> R, context: MutableMap<String, Any?>): R {
        if (!hasSubscribers) return fn()
        start.publish(context)
        return try {
            val result = fn()
            context["result"] = result
            result
        } catch (t: Throwable) {
            context["error"] = t
            error.publish(context)
            throw t
        } finally {
            end.publish(context)
        }
    }

    override fun <R> tracePromise(
        fn: () -> KNodePromise<R>,
        context: MutableMap<String, Any?>
    ): KNodePromise<R> {
        if (!hasSubscribers) return fn()
        start.publish(context)
        val promise = try {
            fn()
        } catch (t: Throwable) {
            context["error"] = t
            error.publish(context)
            end.publish(context)
            throw t
        }
        end.publish(context)
        return promise.thenCompose(
            onFulfilled = { value ->
                context["result"] = value
                asyncStart.publish(context)
                asyncEnd.publish(context)
                KNodePromise.resolve(value)
            },
            onRejected = { err ->
                context["error"] = err
                asyncStart.publish(context)
                error.publish(context)
                asyncEnd.publish(context)
                KNodePromise.reject(err)
            }
        )
    }

    override fun subscribe(
        onStart: ((Map<String, Any?>) -> Unit)?,
        onEnd: ((Map<String, Any?>) -> Unit)?,
        onAsyncStart: ((Map<String, Any?>) -> Unit)?,
        onAsyncEnd: ((Map<String, Any?>) -> Unit)?,
        onError: ((Map<String, Any?>) -> Unit)?
    ): KNodeDisposable {
        val handles = mutableListOf<KNodeDisposable>()
        @Suppress("UNCHECKED_CAST")
        fun wrap(cb: (Map<String, Any?>) -> Unit): (Any?, String) -> Unit = { msg, _ ->
            if (msg is Map<*, *>) {
                cb(msg as Map<String, Any?>)
            }
        }
        onStart?.let { handles.add(start.subscribe(wrap(it))) }
        onEnd?.let { handles.add(end.subscribe(wrap(it))) }
        onAsyncStart?.let { handles.add(asyncStart.subscribe(wrap(it))) }
        onAsyncEnd?.let { handles.add(asyncEnd.subscribe(wrap(it))) }
        onError?.let { handles.add(error.subscribe(wrap(it))) }

        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    for (h in handles) h.dispose()
                }
            }
        }
    }
}
