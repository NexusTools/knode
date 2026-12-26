package com.nexustools.knode.web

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

@JestSuite("WebJsGlobalsDelegation")
val webJsGlobalsDelegationSuite = jestSuite("WebJsGlobalsDelegation") {
    describe("WebJsGlobalsDelegation") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeWebRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("delegatesOneToOneToGlobalThisFunctionsWithoutLoadingAnyModules") {
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isLoaded(id)).toBe(false)
            }

            WebGlobalSpyBridge.withGlobalSpies { counts ->
                val th = setTimeout(100L) {}
                clearTimeout(th)
                val ih = setInterval(100L) {}
                clearInterval(ih)
                queueMicrotask {}

                val jsonText = JSON.stringify(linkedMapOf("hello" to "web", "n" to 7))
                expect(jsonText).toBe("""{"hello":"web","n":7}""")
                @Suppress("UNCHECKED_CAST")
                val parsed = JSON.parse(jsonText!!) as Map<String, Any?>
                expect(parsed["hello"]).toBe("web")
                expect(parsed["n"]).toBe(7)

                val b64 = btoa("knode-web")
                expect(atob(b64)).toBe("knode-web")
                expect(encodeURIComponent("a b?c")).toBe("a%20b%3Fc")
                expect(decodeURIComponent("a%20b%3Fc")).toBe("a b?c")
                expect(encodeURI("https://example.org/a b")).toBe("https://example.org/a%20b")
                expect(decodeURI("https://example.org/a%20b")).toBe("https://example.org/a b")

                @Suppress("UNCHECKED_CAST")
                val cloned = structuredClone(mapOf("k" to listOf(1, 2))) as Map<String, Any?>
                expect(cloned["k"]).toEqual(listOf(1, 2))

                expect(parseInt("2a", 16)).toBe(42.0)
                expect(parseFloat("3.25px")).toBe(3.25)
                expect(isNaN(Double.NaN)).toBe(true)
                expect(isFinite(10.0)).toBe(true)
                expect(Date.now()).toBeGreaterThan(0.0)
                expect(Performance.global.now()).toBeGreaterThanOrEqual(0.0)

                expect(counts.setTimeoutCalls).toBe(1)
                expect(counts.clearTimeoutCalls).toBe(1)
                expect(counts.setIntervalCalls).toBe(1)
                expect(counts.clearIntervalCalls).toBe(1)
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
            val url = URL("https://example.org/path?k=1")
            val sp = URLSearchParams("k=1")
            val headers = Headers(mapOf("X-Test" to "1"))
            val formData = FormData()
            val blob = Blob(listOf("hi"), "text/plain")
            val ac = AbortController()
            val ev = Event("ping")
            val et = EventTarget()
            val enc = TextEncoder()
            val dec = TextDecoder()

            expect(WebGlobalSpyBridge.isInstanceOfGlobal(d, "Date")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(re, "RegExp")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(url, "URL")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(sp, "URLSearchParams")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(headers, "Headers")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(formData, "FormData")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(blob, "Blob")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(ac, "AbortController")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(ac.signal, "AbortSignal")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(ev, "Event")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(et, "EventTarget")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(enc, "TextEncoder")).toBe(true)
            expect(WebGlobalSpyBridge.isInstanceOfGlobal(dec, "TextDecoder")).toBe(true)

            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }

        it("firesNativeImmediateViaGlobalThis") {
            val immFired = CompletableDeferred<Boolean>()
            val timerFired = CompletableDeferred<Boolean>()
            WebGlobalSpyBridge.withGlobalSpies { counts ->
                val timeoutHandle = setTimeout(1L) {
                    timerFired.complete(true)
                }
                expect(timeoutHandle.isCancelled).toBe(false)
                expect(counts.setTimeoutCalls).toBe(1)
                val immHandle = setImmediate {
                    immFired.complete(true)
                }
                expect(immHandle.isCancelled).toBe(false)
            }
            expect(withTimeout(2_000L) { immFired.await() }).toBe(true)
            expect(withTimeout(2_000L) { timerFired.await() }).toBe(true)

            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }
    }
}
