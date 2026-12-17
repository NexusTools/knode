package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise

/**
 * Browser implementation of `node:diagnostics_channel` and `tracingChannel`.
 */
object WebDiagnosticsChannelModule : KNodeDiagnosticsChannelModule {
    private val channels = linkedMapOf<String, WebChannel>()

    private class ListenerSubscription(
        private val removeAction: () -> Unit
    ) : KNodeDisposable {
        override var isDisposed: Boolean = false

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                removeAction()
            }
        }
    }

    private class WebChannel(override val name: String) : KNodeDiagnosticsChannel {
        private val subscribers = mutableListOf<(Any?, String) -> Unit>()

        override val hasSubscribers: Boolean
            get() = subscribers.isNotEmpty()

        override fun publish(message: Any?) {
            if (subscribers.isEmpty()) return
            for (listener in subscribers.toList()) {
                listener(message, name)
            }
        }

        override fun subscribe(onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
            subscribers.add(onMessage)
            return ListenerSubscription { subscribers.remove(onMessage) }
        }
    }

    private class WebTracingChannel(private val baseName: String) : KNodeTracingChannel {
        private val start = channel("tracing:$baseName:start")
        private val end = channel("tracing:$baseName:end")
        private val asyncStart = channel("tracing:$baseName:asyncStart")
        private val asyncEnd = channel("tracing:$baseName:asyncEnd")
        private val error = channel("tracing:$baseName:error")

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
                onFulfilled = { result ->
                    context["result"] = result
                    asyncStart.publish(context)
                    asyncEnd.publish(context)
                    KNodePromise.resolve(result)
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
            fun sub(ch: KNodeDiagnosticsChannel, cb: ((Map<String, Any?>) -> Unit)?) {
                if (cb != null) {
                    handles.add(ch.subscribe { msg, _ ->
                        @Suppress("UNCHECKED_CAST")
                        cb((msg as? Map<String, Any?>) ?: emptyMap())
                    })
                }
            }
            sub(start, onStart)
            sub(end, onEnd)
            sub(asyncStart, onAsyncStart)
            sub(asyncEnd, onAsyncEnd)
            sub(error, onError)
            return ListenerSubscription {
                for (handle in handles) handle.dispose()
            }
        }
    }

    override fun channel(name: String): KNodeDiagnosticsChannel =
        channels.getOrPut(name) { WebChannel(name) }

    override fun hasSubscribers(name: String): Boolean =
        channels[name]?.hasSubscribers == true

    override fun subscribe(name: String, onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable =
        channel(name).subscribe(onMessage)

    override fun tracingChannel(name: String): KNodeTracingChannel =
        WebTracingChannel(name)
}
