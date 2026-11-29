@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:timers` and `node:timers/promises`.
 */
class NodeJsTimersModule : KNodeTimersModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:timers")
    }

    private val rawPromisesModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:timers/promises")
    }

    private var nextId: Long = 1L

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val raw = NodeJsModuleBridge.call2(
            rawModule,
            "setTimeout",
            NodeJsModuleBridge.fn0(callback),
            NodeJsModuleBridge.fromDouble(delayMs.coerceAtLeast(0L).toDouble())
        )!!
        return NativeTimerHandle(nextId++, delayMs.coerceAtLeast(0L), isInterval = false, raw = raw, timersModule = rawModule)
    }

    override fun clearTimeout(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val raw = NodeJsModuleBridge.call2(
            rawModule,
            "setInterval",
            NodeJsModuleBridge.fn0(callback),
            NodeJsModuleBridge.fromDouble(intervalMs.coerceAtLeast(1L).toDouble())
        )!!
        return NativeTimerHandle(nextId++, intervalMs.coerceAtLeast(1L), isInterval = true, raw = raw, timersModule = rawModule)
    }

    override fun clearInterval(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        val raw = NodeJsModuleBridge.call1(rawModule, "setImmediate", NodeJsModuleBridge.fn0(callback))!!
        return NativeImmediateHandle(nextId++, raw, rawModule)
    }

    override fun clearImmediate(handle: KNodeImmediateHandle) {
        handle.cancel()
    }

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> {
        val opts = NodeJsModuleBridge.newObject()
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
        if (jsSig != null) {
            NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        }
        val p = NodeJsModuleBridge.call3(
            rawPromisesModule,
            "setTimeout",
            NodeJsModuleBridge.fromDouble(delayMs.coerceAtLeast(0L).toDouble()),
            null,
            opts
        )!!
        return NodeJsModuleBridge.promiseToKNodeFinally(
            rawPromise = p,
            onFinally = { disp?.dispose() }
        ) {
            Unit
        }
    }

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> {
        val opts = NodeJsModuleBridge.newObject()
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
        if (jsSig != null) {
            NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        }
        val p = NodeJsModuleBridge.call2(rawPromisesModule, "setImmediate", null, opts)!!
        return NodeJsModuleBridge.promiseToKNodeFinally(
            rawPromise = p,
            onFinally = { disp?.dispose() }
        ) {
            Unit
        }
    }

    private class NativeTimerHandle(
        override val id: Long,
        override val delayMs: Long,
        override val isInterval: Boolean,
        private val raw: JsAny,
        private val timersModule: JsAny
    ) : KNodeTimerHandle {
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        override fun ref(): KNodeTimerHandle {
            isRef = true
            NodeJsModuleBridge.call0(raw, "ref")
            return this
        }

        override fun unref(): KNodeTimerHandle {
            isRef = false
            NodeJsModuleBridge.call0(raw, "unref")
            return this
        }

        override fun refresh(): KNodeTimerHandle {
            NodeJsModuleBridge.call0(raw, "refresh")
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                val fn = if (isInterval) "clearInterval" else "clearTimeout"
                NodeJsModuleBridge.call1(timersModule, fn, raw)
            }
        }
    }

    private class NativeImmediateHandle(
        override val id: Long,
        private val raw: JsAny,
        private val timersModule: JsAny
    ) : KNodeImmediateHandle {
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        override fun ref(): KNodeImmediateHandle {
            isRef = true
            NodeJsModuleBridge.call0(raw, "ref")
            return this
        }

        override fun unref(): KNodeImmediateHandle {
            isRef = false
            NodeJsModuleBridge.call0(raw, "unref")
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                NodeJsModuleBridge.call1(timersModule, "clearImmediate", raw)
            }
        }
    }
}
