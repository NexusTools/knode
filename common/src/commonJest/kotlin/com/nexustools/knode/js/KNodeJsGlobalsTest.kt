package com.nexustools.knode.js

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite("KNodeJsGlobals")
val knodeJsGlobalsSuite = jestSuite("KNodeJsGlobals") {
    describe("KNodeJsGlobals") {
        it("timersImmediatesAndMicrotasksExecuteAndCancelAccurately") {
            val order = mutableListOf<String>()
            val done = CompletableDeferred<Unit>()
            queueMicrotask { order.add("microtask") }
            val imm = setImmediate { order.add("immediate") }
            expect(imm.isCancelled).toBe(false)

            val cancelledTimeout = setTimeout(1L) { order.add("should-not-run") }
            clearTimeout(cancelledTimeout)
            expect(cancelledTimeout.isCancelled).toBe(true)

            setTimeout({
                order.add("timeout-js-overload")
                done.complete(Unit)
            }, 15L)

            withTimeout(2_000L) { done.await() }
            expect(order.first()).toBe("microtask")
            expect(order.contains("should-not-run")).toBe(false)
            expect(order.contains("timeout-js-overload")).toBe(true)

            var intervalHits = 0
            val intervalDone = CompletableDeferred<Unit>()
            lateinit var intervalHandle: KNodeTimerHandle
            intervalHandle = setInterval(5L) {
                intervalHits++
                if (intervalHits >= 2) {
                    clearInterval(intervalHandle)
                    intervalDone.complete(Unit)
                }
            }
            withTimeout(2_000L) { intervalDone.await() }
            expect(intervalHits).toBeGreaterThanOrEqual(2)
            expect(intervalHandle.isCancelled).toBe(true)
        }

        it("structuredCloneDeepClonesValuesBuffersCollectionsAndCycles") {
            val origBytes = byteArrayOf(1, 2, 3)
            val clonedBytes = structuredClone(origBytes) as ByteArray
            origBytes[0] = 99
            expect(clonedBytes.toList()).toEqual(listOf(1.toByte(), 2.toByte(), 3.toByte()))

            val origBuf = KNodeBuffer.from("hello")
            val clonedBuf = structuredClone(origBuf) as KNodeBuffer
            origBuf[0] = 'X'.code.toByte()
            expect(clonedBuf.toString()).toBe("hello")

            val nested = linkedMapOf<String, Any?>(
                "arr" to mutableListOf(1, "two"),
                "flag" to true,
                "nil" to null
            )
            @Suppress("UNCHECKED_CAST")
            val clonedNested = structuredClone(nested) as MutableMap<String, Any?>
            expect(clonedNested).toEqual(nested)
            expect(clonedNested !== nested).toBe(true)
            @Suppress("UNCHECKED_CAST")
            (clonedNested["arr"] as MutableList<Any?>).add(3)
            expect((nested["arr"] as List<*>).size).toBe(2)

            val origDate = Date.fromEpochMillis(1_700_000_000_000L)
            val clonedDate = structuredClone(origDate) as Date
            expect(clonedDate.getTime()).toBe(1_700_000_000_000.0)
            clonedDate.setTime(0.0)
            expect(origDate.getTime()).toBe(1_700_000_000_000.0)

            val origMap = linkedMapOf<String, Any?>(
                "list" to mutableListOf(1, 2),
                "set" to linkedSetOf("a", "b")
            )
            @Suppress("UNCHECKED_CAST")
            val clonedMap = structuredClone(origMap) as MutableMap<String, Any?>
            (origMap["list"] as MutableList<Any?>).add(3)
            @Suppress("UNCHECKED_CAST")
            expect(clonedMap["list"] as List<Any?>).toEqual(listOf(1, 2))
            @Suppress("UNCHECKED_CAST")
            expect((clonedMap["set"] as Set<Any?>).containsAll(listOf("a", "b"))).toBe(true)

            val cyclic = linkedMapOf<String, Any?>()
            cyclic["self"] = cyclic
            @Suppress("UNCHECKED_CAST")
            val clonedCyclic = structuredClone(cyclic) as Map<String, Any?>
            expect(clonedCyclic !== cyclic).toBe(true)
            expect(clonedCyclic["self"] === clonedCyclic).toBe(true)

            expect { structuredClone({ }) }.toThrow(KNodeException::class)
            expect { DefaultSystemJsRuntime.structuredClone({ }) }.toThrow(KNodeException::class)
        }

        it("atobAndBtoaFollowHtmlAndRfc4648Semantics") {
            val encoded = btoa("Hello, KNode!")
            expect(encoded).toBe("SGVsbG8sIEtOb2RlIQ==")
            expect(atob(encoded)).toBe("Hello, KNode!")
            expect(atob(" SGVs\tbG8s\n IE\r\u000CtOb2RlIQ== ")).toBe("Hello, KNode!")

            val latin1 = buildString {
                for (b in 0..255) append(b.toChar())
            }
            expect(atob(btoa(latin1))).toBe(latin1)

            val badGlobalCases: List<() -> Unit> = listOf(
                { btoa("hi\u0100") },
                { atob("SGVs\u0100") },
                { atob("A") },
                { atob("!!!!") }
            )
            for (action in badGlobalCases) {
                var threw = false
                try {
                    action()
                } catch (ex: Throwable) {
                    threw = true
                    if (ex is KNodeException) {
                        expect(ex.code).toBe("ERR_INVALID_CHAR")
                    }
                }
                expect(threw).toBe(true)
            }

            val badSystemCases: List<() -> Unit> = listOf(
                { DefaultSystemJsRuntime.btoa("hi\u0100") },
                { DefaultSystemJsRuntime.atob("A") },
                { DefaultSystemJsRuntime.atob("SGVs*") }
            )
            for (action in badSystemCases) {
                var err: KNodeException? = null
                try {
                    action()
                } catch (ex: KNodeException) {
                    err = ex
                }
                expect(err).toBeNotNull()
                expect(err!!.code).toBe("ERR_INVALID_CHAR")
            }
        }

        it("uriCodecsAndNumberGlobalsMatchEcma262AndKeepModulesUnloaded") {
            val rawUri = "https://example.com/a b?q=1&x=hello#sec\uD83D\uDE80"
            val encUri = encodeURI(rawUri)
            expect(encUri).toBe("https://example.com/a%20b?q=1&x=hello#sec%F0%9F%9A%80")
            expect(decodeURI(encUri)).toBe(rawUri)
            expect(decodeURI("https://example.com/a%2Fb%23c%20d")).toBe("https://example.com/a%2Fb%23c d")

            val comp = "a/b?c=1&d=2#3 \uD83D\uDE80"
            val encComp = encodeURIComponent(comp)
            expect(encComp).toBe("a%2Fb%3Fc%3D1%26d%3D2%233%20%F0%9F%9A%80")
            expect(decodeURIComponent(encComp)).toBe(comp)

            val badGlobalUris: List<() -> Unit> = listOf(
                { encodeURIComponent("\uD800") },
                { encodeURI("\uDC00") },
                { decodeURIComponent("%") },
                { decodeURIComponent("%ZZ") },
                { decodeURIComponent("%C0%AF") },
                { decodeURIComponent("%ED%A0%80") }
            )
            for (action in badGlobalUris) {
                var threw = false
                try {
                    action()
                } catch (ex: Throwable) {
                    threw = true
                    if (ex is KNodeException) {
                        expect(ex.code).toBe("ERR_URI_MALFORMED")
                    }
                }
                expect(threw).toBe(true)
            }

            val badSystemUris: List<() -> Unit> = listOf(
                { DefaultSystemJsRuntime.encodeURIComponent("\uD800") },
                { DefaultSystemJsRuntime.decodeURI("%E0%A4%A") }
            )
            for (action in badSystemUris) {
                var err: URIError? = null
                try {
                    action()
                } catch (ex: URIError) {
                    err = ex
                }
                expect(err).toBeNotNull()
                expect(err!!.code).toBe("ERR_URI_MALFORMED")
            }

            expect(parseInt("42")).toBe(42.0)
            expect(parseInt("  -0x1f", 16)).toBe(-31.0)
            expect(parseInt("1011", 2)).toBe(11.0)
            expect(parseInt("08")).toBe(8.0)
            expect(parseInt("0x10")).toBe(16.0)
            expect(parseInt("zz", 10)).toBeNaN()
            expect(parseInt("10", 1)).toBeNaN()
            expect(parseInt("10", 37)).toBeNaN()

            expect(parseFloat("  3.14xyz")).toBe(3.14)
            expect(parseFloat("1.5e2abc")).toBe(150.0)
            expect(parseFloat("1eabc")).toBe(1.0)
            expect(parseFloat("-Infinity")).toBe(Double.NEGATIVE_INFINITY)
            expect(parseFloat("nope")).toBeNaN()

            expect(isNaN(Double.NaN)).toBe(true)
            expect(isNaN(1.0)).toBe(false)
            expect(isFinite(123.45)).toBe(true)
            expect(isFinite(Double.POSITIVE_INFINITY)).toBe(false)
            expect(isFinite(Double.NaN)).toBe(false)

            expect(Date.now()).toBeGreaterThan(0.0)
            expect(Performance.global.now()).toBeGreaterThanOrEqual(0.0)

            // Verify KNode.* forwarders work without loading ANY built-in module
            KNodeModuleRegistry.clear()
            expect(KNode.btoa("ok")).toBe("b2s=")
            expect(KNode.atob("b2s=")).toBe("ok")
            expect(KNode.encodeURI("https://a.test/x y")).toBe("https://a.test/x%20y")
            expect(KNode.decodeURI("https://a.test/x%20y")).toBe("https://a.test/x y")
            expect(KNode.encodeURIComponent("a b")).toBe("a%20b")
            expect(KNode.decodeURIComponent("a%20b")).toBe("a b")
            expect(KNode.parseInt("ff", 16)).toBe(255.0)
            expect(KNode.parseFloat("2.5")).toBe(2.5)
            expect(KNode.isNaN(Double.NaN)).toBe(true)
            expect(KNode.isFinite(1.0)).toBe(true)
            expect(KNode.structuredClone(listOf(1, 2))).toEqual(listOf(1, 2))
            val t = KNode.setTimeout(50L) {}
            KNode.clearTimeout(t)
            val i = KNode.setInterval(50L) {}
            KNode.clearInterval(i)
            val immHandle = KNode.setImmediate {}
            KNode.clearImmediate(immHandle)
            KNode.queueMicrotask {}

            for (id in KNodeModuleId.entries) {
                expect(KNode.isModuleLoaded(id)).toBe(false)
            }
        }
    }
}
