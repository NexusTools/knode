@file:OptIn(ExperimentalWasmJsInterop::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.js.rawJsObjectOrNull
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlin.js.ExperimentalWasmJsInterop

internal actual object NodeJsGlobalSpyBridge {
    actual fun withGlobalSpies(block: (NodeJsGlobalSpyCounts) -> Unit) {
        val counts = NodeJsGlobalSpyCounts()
        val restore = installSpies(
            onSetTimeout = { counts.setTimeoutCalls++ },
            onClearTimeout = { counts.clearTimeoutCalls++ },
            onSetInterval = { counts.setIntervalCalls++ },
            onClearInterval = { counts.clearIntervalCalls++ },
            onSetImmediate = { counts.setImmediateCalls++ },
            onClearImmediate = { counts.clearImmediateCalls++ },
            onQueueMicrotask = { counts.queueMicrotaskCalls++ },
            onJsonParse = { counts.jsonParseCalls++ },
            onJsonStringify = { counts.jsonStringifyCalls++ },
            onAtob = { counts.atobCalls++ },
            onBtoa = { counts.btoaCalls++ },
            onEncodeUriComponent = { counts.encodeUriComponentCalls++ },
            onStructuredClone = { counts.structuredCloneCalls++ }
        )
        try {
            block(counts)
        } finally {
            restore()
        }
    }

    actual fun isInstanceOfGlobal(value: Any, globalClassName: String): Boolean {
        val raw = rawJsObjectOrNull(value) ?: return false
        return jsCheckInstanceOf(raw, globalClassName)
    }

    private fun jsCheckInstanceOf(obj: dynamic, className: String): Boolean =
        js("typeof globalThis[className] === 'function' && obj instanceof globalThis[className]") as Boolean

    private fun installSpies(
        onSetTimeout: () -> Unit,
        onClearTimeout: () -> Unit,
        onSetInterval: () -> Unit,
        onClearInterval: () -> Unit,
        onSetImmediate: () -> Unit,
        onClearImmediate: () -> Unit,
        onQueueMicrotask: () -> Unit,
        onJsonParse: () -> Unit,
        onJsonStringify: () -> Unit,
        onAtob: () -> Unit,
        onBtoa: () -> Unit,
        onEncodeUriComponent: () -> Unit,
        onStructuredClone: () -> Unit
    ): () -> Unit {
        val restoreFn = js(
            """
            (function(onSetTimeout, onClearTimeout, onSetInterval, onClearInterval, onSetImmediate, onClearImmediate, onQueueMicrotask, onJsonParse, onJsonStringify, onAtob, onBtoa, onEncodeUriComponent, onStructuredClone) {
                const origSetTimeout = globalThis.setTimeout;
                const origClearTimeout = globalThis.clearTimeout;
                const origSetInterval = globalThis.setInterval;
                const origClearInterval = globalThis.clearInterval;
                const origSetImmediate = globalThis.setImmediate;
                const origClearImmediate = globalThis.clearImmediate;
                const origQueueMicrotask = globalThis.queueMicrotask;
                const origJsonParse = globalThis.JSON.parse;
                const origJsonStringify = globalThis.JSON.stringify;
                const origAtob = globalThis.atob;
                const origBtoa = globalThis.btoa;
                const origEncodeUriComponent = globalThis.encodeURIComponent;
                const origStructuredClone = globalThis.structuredClone;

                globalThis.setTimeout = function() { onSetTimeout(); return origSetTimeout.apply(globalThis, arguments); };
                globalThis.clearTimeout = function() { onClearTimeout(); return origClearTimeout.apply(globalThis, arguments); };
                globalThis.setInterval = function() { onSetInterval(); return origSetInterval.apply(globalThis, arguments); };
                globalThis.clearInterval = function() { onClearInterval(); return origClearInterval.apply(globalThis, arguments); };
                globalThis.setImmediate = function() { onSetImmediate(); return origSetImmediate.apply(globalThis, arguments); };
                globalThis.clearImmediate = function() { onClearImmediate(); return origClearImmediate.apply(globalThis, arguments); };
                globalThis.queueMicrotask = function() { onQueueMicrotask(); return origQueueMicrotask.apply(globalThis, arguments); };
                globalThis.JSON.parse = function() { onJsonParse(); return origJsonParse.apply(globalThis.JSON, arguments); };
                globalThis.JSON.stringify = function() { onJsonStringify(); return origJsonStringify.apply(globalThis.JSON, arguments); };
                globalThis.atob = function() { onAtob(); return origAtob.apply(globalThis, arguments); };
                globalThis.btoa = function() { onBtoa(); return origBtoa.apply(globalThis, arguments); };
                globalThis.encodeURIComponent = function() { onEncodeUriComponent(); return origEncodeUriComponent.apply(globalThis, arguments); };
                globalThis.structuredClone = function() { onStructuredClone(); return origStructuredClone.apply(globalThis, arguments); };

                return function() {
                    globalThis.setTimeout = origSetTimeout;
                    globalThis.clearTimeout = origClearTimeout;
                    globalThis.setInterval = origSetInterval;
                    globalThis.clearInterval = origClearInterval;
                    globalThis.setImmediate = origSetImmediate;
                    globalThis.clearImmediate = origClearImmediate;
                    globalThis.queueMicrotask = origQueueMicrotask;
                    globalThis.JSON.parse = origJsonParse;
                    globalThis.JSON.stringify = origJsonStringify;
                    globalThis.atob = origAtob;
                    globalThis.btoa = origBtoa;
                    globalThis.encodeURIComponent = origEncodeUriComponent;
                    globalThis.structuredClone = origStructuredClone;
                };
            })
            """
        )
        val restorer = restoreFn(
            onSetTimeout,
            onClearTimeout,
            onSetInterval,
            onClearInterval,
            onSetImmediate,
            onClearImmediate,
            onQueueMicrotask,
            onJsonParse,
            onJsonStringify,
            onAtob,
            onBtoa,
            onEncodeUriComponent,
            onStructuredClone
        )
        return { restorer() }
    }
}
