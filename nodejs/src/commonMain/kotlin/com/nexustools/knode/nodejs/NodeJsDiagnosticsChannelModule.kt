@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.api.KNodeDiagnosticsChannelModule
import com.nexustools.knode.api.KNodeTracingChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:diagnostics_channel`.
 */
class NodeJsDiagnosticsChannelModule : KNodeDiagnosticsChannelModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:diagnostics_channel")
    }

    override fun channel(name: String): KNodeDiagnosticsChannel =
        NativeChannel(NodeJsModuleBridge.call1(rawModule, "channel", NodeJsModuleBridge.fromString(name))!!)

    override fun hasSubscribers(name: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "hasSubscribers", NodeJsModuleBridge.fromString(name))
        ) ?: false

    override fun subscribe(name: String, onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
        val fn = NodeJsModuleBridge.fn2 { msg, chName ->
            onMessage(unwrapMessage(msg), NodeJsModuleBridge.asString(chName) ?: name)
        }
        NodeJsModuleBridge.call2(rawModule, "subscribe", NodeJsModuleBridge.fromString(name), fn)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    NodeJsModuleBridge.call2(rawModule, "unsubscribe", NodeJsModuleBridge.fromString(name), fn)
                }
            }
        }
    }

    override fun tracingChannel(name: String): KNodeTracingChannel =
        NativeTracingChannel(NodeJsModuleBridge.call1(rawModule, "tracingChannel", NodeJsModuleBridge.fromString(name))!!)

    private fun unwrapMessage(raw: JsAny?): Any? = NodeJsHelpers.fromJsValue(raw)

    private fun wrapMessage(message: Any?): JsAny? = NodeJsHelpers.toJsValue(message)

    private inner class NativeChannel(private val raw: JsAny) : KNodeDiagnosticsChannel {
        override val name: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "name")) ?: ""

        override val hasSubscribers: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "hasSubscribers")) ?: false

        override fun publish(message: Any?) {
            NodeJsModuleBridge.call1(raw, "publish", wrapMessage(message))
        }

        override fun subscribe(onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
            val fn = NodeJsModuleBridge.fn2 { msg, chName ->
                onMessage(unwrapMessage(msg), NodeJsModuleBridge.asString(chName) ?: name)
            }
            NodeJsModuleBridge.call1(raw, "subscribe", fn)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        NodeJsModuleBridge.call1(raw, "unsubscribe", fn)
                    }
                }
            }
        }
    }

    private inner class NativeTracingChannel(private val raw: JsAny) : KNodeTracingChannel {
        override val hasSubscribers: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "hasSubscribers")) ?: false

        override fun <R> traceSync(fn: () -> R, context: MutableMap<String, Any?>): R {
            val jsCtx = wrapContext(context)
            var result: R? = null
            var hasResult = false
            val jsFn = NodeJsModuleBridge.fn0 {
                result = fn()
                hasResult = true
            }
            try {
                NodeJsModuleBridge.call2(raw, "traceSync", jsFn, jsCtx)
            } finally {
                syncBackContext(jsCtx, context)
            }
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw IllegalStateException("traceSync function did not complete")
        }

        override fun <R> tracePromise(fn: () -> KNodePromise<R>, context: MutableMap<String, Any?>): KNodePromise<R> {
            val startCh = NodeJsModuleBridge.getProp(raw, "start")!!
            val endCh = NodeJsModuleBridge.getProp(raw, "end")!!
            val asyncStartCh = NodeJsModuleBridge.getProp(raw, "asyncStart")!!
            val asyncEndCh = NodeJsModuleBridge.getProp(raw, "asyncEnd")!!
            val errorCh = NodeJsModuleBridge.getProp(raw, "error")!!

            val jsCtx = wrapContext(context)
            NodeJsModuleBridge.call1(startCh, "publish", jsCtx)
            val promise = try {
                fn()
            } catch (t: Throwable) {
                NodeJsModuleBridge.setProp(jsCtx, "error", NodeJsModuleBridge.toJsError(t))
                NodeJsModuleBridge.call1(errorCh, "publish", jsCtx)
                NodeJsModuleBridge.call1(endCh, "publish", jsCtx)
                syncBackContext(jsCtx, context)
                throw t
            }
            NodeJsModuleBridge.call1(endCh, "publish", jsCtx)
            return promise.then(
                onFulfilled = { value ->
                    NodeJsModuleBridge.setProp(jsCtx, "result", wrapMessage(value))
                    NodeJsModuleBridge.call1(asyncStartCh, "publish", jsCtx)
                    NodeJsModuleBridge.call1(asyncEndCh, "publish", jsCtx)
                    syncBackContext(jsCtx, context)
                    value
                },
                onRejected = { err ->
                    NodeJsModuleBridge.setProp(jsCtx, "error", NodeJsModuleBridge.toJsError(err))
                    NodeJsModuleBridge.call1(asyncStartCh, "publish", jsCtx)
                    NodeJsModuleBridge.call1(errorCh, "publish", jsCtx)
                    NodeJsModuleBridge.call1(asyncEndCh, "publish", jsCtx)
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
            val handlers = NodeJsModuleBridge.newObject()
            onStart?.let { cb ->
                NodeJsModuleBridge.setProp(handlers, "start", NodeJsModuleBridge.fn1 { ctx -> cb(unwrapContext(ctx)) })
            }
            onEnd?.let { cb ->
                NodeJsModuleBridge.setProp(handlers, "end", NodeJsModuleBridge.fn1 { ctx -> cb(unwrapContext(ctx)) })
            }
            onAsyncStart?.let { cb ->
                NodeJsModuleBridge.setProp(handlers, "asyncStart", NodeJsModuleBridge.fn1 { ctx -> cb(unwrapContext(ctx)) })
            }
            onAsyncEnd?.let { cb ->
                NodeJsModuleBridge.setProp(handlers, "asyncEnd", NodeJsModuleBridge.fn1 { ctx -> cb(unwrapContext(ctx)) })
            }
            onError?.let { cb ->
                NodeJsModuleBridge.setProp(handlers, "error", NodeJsModuleBridge.fn1 { ctx -> cb(unwrapContext(ctx)) })
            }
            NodeJsModuleBridge.call1(raw, "subscribe", handlers)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        NodeJsModuleBridge.call1(raw, "unsubscribe", handlers)
                    }
                }
            }
        }

        private fun wrapContext(context: Map<String, Any?>): JsAny {
            val obj = NodeJsModuleBridge.newObject()
            for ((k, v) in context) {
                NodeJsModuleBridge.setProp(obj, k, wrapMessage(v))
            }
            return obj
        }

        private fun unwrapContext(rawCtx: JsAny?): Map<String, Any?> {
            if (rawCtx == null || NodeJsModuleBridge.isNullOrUndefined(rawCtx)) return emptyMap()
            val out = linkedMapOf<String, Any?>()
            for (k in NodeJsModuleBridge.objectKeys(rawCtx)) {
                out[k] = unwrapMessage(NodeJsModuleBridge.getProp(rawCtx, k))
            }
            return out
        }

        private fun syncBackContext(jsCtx: JsAny, target: MutableMap<String, Any?>) {
            for (k in NodeJsModuleBridge.objectKeys(jsCtx)) {
                target[k] = unwrapMessage(NodeJsModuleBridge.getProp(jsCtx, k))
            }
        }
    }
}
