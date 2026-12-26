package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.js.AbortController
import com.nexustools.knode.js.Blob
import com.nexustools.knode.js.Date
import com.nexustools.knode.js.Event
import com.nexustools.knode.js.EventTarget
import com.nexustools.knode.js.FormData
import com.nexustools.knode.js.Headers
import com.nexustools.knode.js.JSON
import com.nexustools.knode.js.Performance
import com.nexustools.knode.js.RegExp
import com.nexustools.knode.js.TextDecoder
import com.nexustools.knode.js.TextEncoder
import com.nexustools.knode.js.URL
import com.nexustools.knode.js.URLSearchParams
import com.nexustools.knode.js.atob
import com.nexustools.knode.js.btoa
import com.nexustools.knode.js.clearImmediate
import com.nexustools.knode.js.clearInterval
import com.nexustools.knode.js.clearTimeout
import com.nexustools.knode.js.decodeURI
import com.nexustools.knode.js.decodeURIComponent
import com.nexustools.knode.js.encodeURI
import com.nexustools.knode.js.encodeURIComponent
import com.nexustools.knode.js.isFinite
import com.nexustools.knode.js.isNaN
import com.nexustools.knode.js.parseFloat
import com.nexustools.knode.js.parseInt
import com.nexustools.knode.js.queueMicrotask
import com.nexustools.knode.js.setImmediate
import com.nexustools.knode.js.setInterval
import com.nexustools.knode.js.setTimeout
import com.nexustools.knode.js.structuredClone
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite("NodeJsGlobalsDelegation")
val nodeJsGlobalsDelegationSuite = jestSuite("NodeJsGlobalsDelegation") {
    describe("NodeJsGlobalsDelegation") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("delegatesOneToOneToGlobalThisFunctionsWithoutLoadingAnyModules") {
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isLoaded(id)).toBe(false)
            }

            NodeJsGlobalSpyBridge.withGlobalSpies { counts ->
                val th = setTimeout(100L) {}
                clearTimeout(th)
                val ih = setInterval(100L) {}
                clearInterval(ih)
                val imm = setImmediate {}
                clearImmediate(imm)
                queueMicrotask {}

                val jsonText = JSON.stringify(linkedMapOf("hello" to "node", "n" to 9))
                expect(jsonText).toBe("""{"hello":"node","n":9}""")
                @Suppress("UNCHECKED_CAST")
                val parsed = JSON.parse(jsonText!!) as Map<String, Any?>
                expect(parsed["hello"]).toBe("node")
                expect(parsed["n"]).toBe(9)

                val b64 = btoa("knode-node")
                expect(atob(b64)).toBe("knode-node")
                expect(encodeURIComponent("a b?c")).toBe("a%20b%3Fc")
                expect(decodeURIComponent("a%20b%3Fc")).toBe("a b?c")
                expect(encodeURI("https://nodejs.org/a b")).toBe("https://nodejs.org/a%20b")
                expect(decodeURI("https://nodejs.org/a%20b")).toBe("https://nodejs.org/a b")

                @Suppress("UNCHECKED_CAST")
                val cloned = structuredClone(mapOf("k" to listOf(1, 2))) as Map<String, Any?>
                expect(cloned["k"]).toEqual(listOf(1, 2))

                expect(parseInt("2a", 16)).toBe(42.0)
                expect(parseFloat("3.25em")).toBe(3.25)
                expect(isNaN(Double.NaN)).toBe(true)
                expect(isFinite(10.0)).toBe(true)
                expect(Date.now()).toBeGreaterThan(0.0)
                expect(Performance.global.now()).toBeGreaterThanOrEqual(0.0)

                expect(counts.setTimeoutCalls).toBe(1)
                expect(counts.clearTimeoutCalls).toBe(1)
                expect(counts.setIntervalCalls).toBe(1)
                expect(counts.clearIntervalCalls).toBe(1)
                expect(counts.setImmediateCalls).toBe(1)
                expect(counts.clearImmediateCalls).toBe(1)
                expect(counts.queueMicrotaskCalls).toBe(1)
                expect(counts.jsonParseCalls).toBe(1)
                expect(counts.jsonStringifyCalls).toBe(1)
                expect(counts.atobCalls).toBe(1)
                expect(counts.btoaCalls).toBe(1)
                expect(counts.encodeUriComponentCalls).toBe(1)
                expect(counts.structuredCloneCalls).toBe(1)
            }

            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }

        it("verifiesNativeInstanceofIdentityForAllHeadlessBuiltinClasses") {
            val d = Date(0.0)
            val re = RegExp("a+", "g")
            val url = URL("https://nodejs.org/docs?k=1")
            val sp = URLSearchParams("k=1")
            val headers = Headers(mapOf("X-Test" to "1"))
            val formData = FormData()
            val blob = Blob(listOf("hi"), "text/plain")
            val ac = AbortController()
            val ev = Event("ping")
            val et = EventTarget()
            val enc = TextEncoder()
            val dec = TextDecoder()

            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(d, "Date")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(re, "RegExp")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(url, "URL")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(sp, "URLSearchParams")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(headers, "Headers")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(formData, "FormData")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(blob, "Blob")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(ac, "AbortController")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(ac.signal, "AbortSignal")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(ev, "Event")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(et, "EventTarget")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(enc, "TextEncoder")).toBe(true)
            expect(NodeJsGlobalSpyBridge.isInstanceOfGlobal(dec, "TextDecoder")).toBe(true)

            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }

        it("supportsNativeNodeTimerHandleRefUnrefRefreshCancelAndAsyncExecution") {
            val handle = setTimeout(500L) {}
            try {
                expect(handle.isRef).toBe(true)
                expect(handle.unref()).toBe(handle)
                expect(handle.isRef).toBe(false)
                expect(handle.ref()).toBe(handle)
                expect(handle.isRef).toBe(true)
                expect(handle.refresh()).toBe(handle)
                expect(handle.isCancelled).toBe(false)
            } finally {
                handle.cancel()
            }
            expect(handle.isCancelled).toBe(true)

            val immHandle = setImmediate {}
            try {
                expect(immHandle.isRef).toBe(true)
                expect(immHandle.unref()).toBe(immHandle)
                expect(immHandle.isRef).toBe(false)
                expect(immHandle.ref()).toBe(immHandle)
                expect(immHandle.isRef).toBe(true)
            } finally {
                immHandle.cancel()
            }
            expect(immHandle.isCancelled).toBe(true)

            val immFired = CompletableDeferred<Boolean>()
            setImmediate { immFired.complete(true) }
            expect(withTimeout(2_000L) { immFired.await() }).toBe(true)

            val timeoutFired = CompletableDeferred<Boolean>()
            setTimeout(5L) { timeoutFired.complete(true) }
            expect(withTimeout(2_000L) { timeoutFired.await() }).toBe(true)

            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isLoaded(id)).toBe(false)
            }
        }
    }
}
