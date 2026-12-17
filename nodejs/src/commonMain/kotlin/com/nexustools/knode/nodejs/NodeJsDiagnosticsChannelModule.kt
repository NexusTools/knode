@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:diagnostics_channel`.
 */
class NodeJsDiagnosticsChannelModule : KNodeDiagnosticsChannelModule {
    private var cached: NodeDiagnosticsChannelExternal? = null

    private inline fun raw(): NodeDiagnosticsChannelExternal =
        cached ?: loadNodeBuiltin<NodeDiagnosticsChannelExternal>("node:diagnostics_channel").also { cached = it }

    override fun channel(name: String): KNodeDiagnosticsChannel =
        NativeChannel(raw().channel(name))

    override fun hasSubscribers(name: String): Boolean =
        raw().hasSubscribers(name)

    override fun subscribe(name: String, onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
        val fn = jsFn2 { msg, chName ->
            onMessage(NodeJsHelpers.fromJsValue(msg), jsAsString(chName) ?: name)
        }
        raw().subscribe(name, fn)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    raw().unsubscribe(name, fn)
                }
            }
        }
    }

    override fun tracingChannel(name: String): KNodeTracingChannel =
        NativeTracingChannel(raw().tracingChannel(name))

    private class NativeChannel(private val raw: NodeDiagnosticsChannelInstanceExternal) : KNodeDiagnosticsChannel {
        override val name: String
            get() = raw.name ?: ""

        override val hasSubscribers: Boolean
            get() = raw.hasSubscribers

        override fun publish(message: Any?) {
            raw.publish(NodeJsHelpers.toJsValue(message))
        }

        override fun subscribe(onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
            val fn = jsFn2 { msg, chName ->
                onMessage(NodeJsHelpers.fromJsValue(msg), jsAsString(chName) ?: name)
            }
            raw.subscribe(fn)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        raw.unsubscribe(fn)
                    }
                }
            }
        }
    }

    private class NativeTracingChannel(private val raw: NodeTracingChannelExternal) : KNodeTracingChannel {
        private var currentSyncError: Throwable? = null

        override val hasSubscribers: Boolean
            get() = raw.hasSubscribers

        override fun <R> traceSync(fn: () -> R, context: MutableMap<String, Any?>): R {
            val jsCtx = wrapContext(context)
            var result: R? = null
            var hasResult = false
            val prevSyncError = currentSyncError
            currentSyncError = null
            val jsFn = jsFn0Ret {
                try {
                    val r = fn()
                    result = r
                    hasResult = true
                    NodeJsHelpers.toJsValue(r)
                } catch (t: Throwable) {
                    currentSyncError = t
                    throw t
                }
            }
            try {
                raw.traceSync(jsFn, jsCtx)
            } finally {
                currentSyncError = prevSyncError
                syncBackContext(jsCtx, context)
            }
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw KNodeException(
                message = "traceSync function did not complete",
                code = "ERR_DIAGNOSTICS_CHANNEL"
            )
        }

        override fun <R> tracePromise(fn: () -> KNodePromise<R>, context: MutableMap<String, Any?>): KNodePromise<R> {
            val startCh = raw.start
            val endCh = raw.end
            val asyncStartCh = raw.asyncStart
            val asyncEndCh = raw.asyncEnd
            val errorCh = raw.error

            val jsCtx = wrapContext(context)
            startCh.publish(jsCtx)
            val promise = try {
                fn()
            } catch (t: Throwable) {
                jsSetProp(jsCtx, "error", toJsError(t))
                errorCh.publish(jsCtx)
                endCh.publish(jsCtx)
                syncBackContext(jsCtx, context)
                throw t
            }
            endCh.publish(jsCtx)
            return promise.then(
                onFulfilled = { value ->
                    jsSetProp(jsCtx, "result", NodeJsHelpers.toJsValue(value))
                    asyncStartCh.publish(jsCtx)
                    asyncEndCh.publish(jsCtx)
                    syncBackContext(jsCtx, context)
                    value
                },
                onRejected = { err ->
                    jsSetProp(jsCtx, "error", toJsError(err))
                    asyncStartCh.publish(jsCtx)
                    errorCh.publish(jsCtx)
                    asyncEndCh.publish(jsCtx)
                    syncBackContext(jsCtx, context)
                    throw err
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
            val handlers = newJsObjectAs<NodeTracingChannelSubscribersExternal>()
            onStart?.let { cb -> handlers.start = jsFn1 { ctx -> cb(unwrapContext(ctx)) } }
            onEnd?.let { cb -> handlers.end = jsFn1 { ctx -> cb(unwrapContext(ctx)) } }
            onAsyncStart?.let { cb -> handlers.asyncStart = jsFn1 { ctx -> cb(unwrapContext(ctx)) } }
            onAsyncEnd?.let { cb -> handlers.asyncEnd = jsFn1 { ctx -> cb(unwrapContext(ctx)) } }
            onError?.let { cb -> handlers.error = jsFn1 { ctx -> cb(unwrapContext(ctx)) } }
            raw.subscribe(handlers)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        raw.unsubscribe(handlers)
                    }
                }
            }
        }

        private fun wrapContext(context: Map<String, Any?>): JsAny {
            val obj = newJsObject()
            for ((k, v) in context) {
                jsSetProp(obj, k, NodeJsHelpers.toJsValue(v))
            }
            return obj
        }

        private fun unwrapContextValue(key: String, prop: JsAny?): Any? {
            if (prop == null || jsIsNullOrUndefined(prop)) return null
            if (key == "error") {
                return currentSyncError ?: rawThrowableOrNull(prop) ?: mapJsFailure(prop)
            }
            if (jsTypeOf(prop) == "number") {
                val d = jsAsDouble(prop) ?: return null
                if (d.isFinite() && d % 1.0 == 0.0) {
                    if (d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) return d.toInt()
                    if (d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) return d.toLong()
                }
                return d
            }
            return NodeJsHelpers.fromJsValue(prop)
        }

        private fun unwrapContext(rawCtx: JsAny?): Map<String, Any?> {
            if (rawCtx == null || jsIsNullOrUndefined(rawCtx)) return emptyMap()
            val out = linkedMapOf<String, Any?>()
            for (k in jsObjectKeys(rawCtx)) {
                out[k] = unwrapContextValue(k, jsGetProp(rawCtx, k))
            }
            return out
        }

        private fun syncBackContext(jsCtx: JsAny, target: MutableMap<String, Any?>) {
            for (k in jsObjectKeys(jsCtx)) {
                target[k] = unwrapContextValue(k, jsGetProp(jsCtx, k))
            }
        }
    }
}
