package com.nexustools.knode.jest

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.AsymmetricMatchers
import com.nexustools.knode.jest.expect.CustomMatcher
import com.nexustools.knode.jest.expect.CustomMatcherResult
import com.nexustools.knode.jest.expect.DeepEqualityEngine
import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.expect.Expectation
import com.nexustools.knode.jest.expect.MatcherDiffFormatter
import com.nexustools.knode.jest.expect.NegatedAsymmetricMatchers
import com.nexustools.knode.jest.expect.UnsetMatcherValue
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage
import com.nexustools.knode.jest.snapshot.PrettyFormat
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.jest.snapshot.SnapshotSerializer
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred

@JestSuite
val jestExpectDeepTestSuite: JestSuiteNode = jestSuite("JestExpectDeepTest") {
    describe("DeepEqualityEngine across primitives, arrays, sets, maps, throwables, and cycles") {
        it("compares all typed arrays, Pair, Triple, Regex, Set, and Throwable variants") {
            expect(byteArrayOf(1, 2, 3)).toEqual(byteArrayOf(1, 2, 3))
            expect(shortArrayOf(4, 5)).toEqual(shortArrayOf(4, 5))
            expect(longArrayOf(6L, 7L)).toEqual(longArrayOf(6L, 7L))
            expect(booleanArrayOf(true, false)).toEqual(booleanArrayOf(true, false))
            expect(charArrayOf('a', 'b')).toEqual(charArrayOf('a', 'b'))
            expect(floatArrayOf(Float.NaN, -0.0f, 1.5f)).toEqual(floatArrayOf(Float.NaN, -0.0f, 1.5f))
            expect(floatArrayOf(0.0f)).not.toEqual(floatArrayOf(-0.0f))
            expect(doubleArrayOf(Double.NaN, -0.0, 2.5)).toEqual(doubleArrayOf(Double.NaN, -0.0, 2.5))
            expect(doubleArrayOf(0.0)).not.toEqual(doubleArrayOf(-0.0))
            expect(arrayOf<Any?>("x", 1, null)).toEqual(arrayOf<Any?>("x", 1, null))

            expect(Pair("k", 1)).toEqual(Pair("k", 1))
            expect(Triple(1, "two", true)).toEqual(Triple(1, "two", true))
            expect(Regex("abc")).toEqual(Regex("abc"))
            expect(Regex("abc")).not.toEqual(Regex("def"))

            expect(setOf(listOf(1, 2), listOf(3, 4))).toEqual(setOf(listOf(3, 4), listOf(1, 2)))
            expect(setOf(1, 2)).not.toEqual(setOf(1, 2, 3))

            val errA = IllegalArgumentException("bad", IllegalStateException("root"))
            val errB = IllegalArgumentException("bad", IllegalStateException("root"))
            val errC = RuntimeException("bad", IllegalStateException("root"))
            expect(errA).toStrictEqual(errB)
            expect(errA).not.toStrictEqual(errC)
            expect(errA).toEqual(errC)
        }

        it("evaluates asymmetric matchers and negated asymmetric matchers") {
            expect(42).toEqual(AsymmetricMatchers.anything())
            expect(null).not.toEqual(AsymmetricMatchers.anything())
            expect(UnsetMatcherValue).not.toEqual(AsymmetricMatchers.anything())

            expect(intArrayOf(10, 20, 30)).toEqual(expect.arrayContaining(listOf(20, 10)))
            expect(mapOf("a" to 1, "b" to 2)).toEqual(expect.objectContaining("a" to 1))
            expect(mapOf("a" to 1)).toEqual(expect.objectContaining(mapOf("a" to 1)))
            expect(Double.POSITIVE_INFINITY).toEqual(expect.closeTo(Double.POSITIVE_INFINITY, 2))
            expect(Double.NEGATIVE_INFINITY).toEqual(expect.closeTo(Double.NEGATIVE_INFINITY, 2))
            expect(Double.NaN).not.toEqual(expect.closeTo(0.0, 2))

            expect(42).toEqual(NegatedAsymmetricMatchers.any(String::class))
            expect(listOf(1, 2)).toEqual(NegatedAsymmetricMatchers.arrayContaining(listOf(3)))
            expect(mapOf("a" to 1)).toEqual(NegatedAsymmetricMatchers.objectContaining(mapOf("b" to 2)))
            expect("hello").toEqual(NegatedAsymmetricMatchers.stringMatching(Regex("\\d+")))
            expect(10.0).toEqual(NegatedAsymmetricMatchers.closeTo(0.0, 2))
            expect(expect.not.stringContaining("xyz").describe()).toBe("not.StringContaining(\"xyz\")")
        }
    }

    describe("Expectation matchers, error branches, and SuspendExpectation") {
        it("validates truthiness, NaN, numeric edge cases, containers, key paths, and throws") {
            expect(0.0).toBeFalsy()
            expect(Double.NaN).toBeFalsy()
            expect(0.0f).toBeFalsy()
            expect(0L).toBeFalsy()
            expect(0.toShort()).toBeFalsy()
            expect(0.toByte()).toBeFalsy()
            expect(Float.NaN).toBeNaN()
            expect(1.0).not.toBeNaN()

            expect(100L).toBeGreaterThan(99)
            expect(100L).toBeGreaterThanOrEqual(100.0)
            expect(99L).toBeLessThan(100.0)
            expect(100L).toBeLessThanOrEqual(100)

            expect(KNodeBuffer.from("hello")).toContain("ell")
            expect(KNodeBuffer.from("hello")).toContain(KNodeBuffer.from("lo"))
            expect(KNodeBuffer.from("hello")).toContain('h'.code)
            expect(KNodeBuffer.from("hello")).toContain('e'.code.toByte())
            expect(KNodeBuffer.from("hello")).toHaveLength(5)
            expect(intArrayOf(1, 2, 3)).toContain(2)
            expect(longArrayOf(1L, 2L)).toHaveLength(2)
            expect(booleanArrayOf(true)).toHaveLength(1)
            expect(charArrayOf('a', 'b')).toHaveLength(2)
            expect(shortArrayOf(1, 2)).toHaveLength(2)
            expect(byteArrayOf(1)).toHaveLength(1)
            expect(floatArrayOf(1f)).toHaveLength(1)
            expect(doubleArrayOf(1.0)).toHaveLength(1)
            expect(mapOf("k" to 1)).toHaveLength(1)

            val nested = mapOf(
                "pair" to ("left" to "right"),
                "triple" to Triple("a", "b", "c"),
                "err" to KNodeException("boom", code = "E_CODE"),
                "arr" to arrayOf("p0", "p1"),
                "dotted.key" to 77,
                10 to "int-key"
            )
            expect(nested).toHaveProperty(listOf("pair", "first"), "left")
            expect(nested).toHaveProperty("pair[1]", "right")
            expect(nested).toHaveProperty("triple.third", "c")
            expect(nested).toHaveProperty("err.code", "E_CODE")
            expect(nested).toHaveProperty("arr[1]", "p1")
            expect(nested).toHaveProperty("dotted.key", 77)
            expect(nested).toHaveProperty("10", "int-key")

            val err = IllegalArgumentException("bad 99")
            expect(err).toThrow(IllegalArgumentException("bad 99"))
            expect(err).toThrow(expect.any(IllegalArgumentException::class))
            expect(listOf(mapOf("a" to 1))).toMatchObject(listOf(mapOf("a" to 1)))

            expect { expect(1).toBe(2) }.toThrow(AssertionFailureError::class)
            expect { expect(Double.NaN).toBeGreaterThan(1) }.toThrow(AssertionFailureError::class)
            expect { expect("not-num").toBeCloseTo(1.0) }.toThrow(AssertionFailureError::class)
            expect { expect(123).toMatch("x") }.toThrow(AssertionFailureError::class)
            expect { expect(123).toContain("x") }.toThrow(AssertionFailureError::class)
            expect { expect(123).toHaveLength(1) }.toThrow(AssertionFailureError::class)
            expect { expect(123).toThrow() }.toThrow(AssertionFailureError::class)
            expect { expect(1).toMatchCustom("missingMatcher") }.toThrow(IllegalArgumentException::class)
        }

        it("exercises SuspendExpectation resolves/rejects delegation and failure paths") {
            expect(KNodePromise.resolve(listOf(1, 2, 3))).resolves.toEqual(listOf(1, 2, 3))
            expect(KNodePromise.resolve(listOf(1, 2))).resolves.toHaveLength(2)
            expect(KNodePromise.resolve(listOf(1, 2))).resolves.toContain(2)
            expect(KNodePromise.resolve(listOf(mapOf("a" to 1)))).resolves.toContainEqual(mapOf("a" to 1))
            expect(KNodePromise.resolve(mapOf("a" to 1, "b" to 2))).resolves.toHaveProperty("a", 1)
            expect(KNodePromise.resolve(mapOf("a" to 1, "b" to 2))).resolves.toMatchObject(mapOf("a" to 1))
            expect(KNodePromise.resolve("hello")).resolves.toMatch("ell")
            expect(KNodePromise.resolve("hello")).resolves.toMatch(Regex("^he"))
            expect(KNodePromise.resolve(10)).resolves.toBeGreaterThan(5)
            expect(KNodePromise.resolve(10)).resolves.toBeGreaterThanOrEqual(10)
            expect(KNodePromise.resolve(10)).resolves.toBeLessThan(20)
            expect(KNodePromise.resolve(10)).resolves.toBeLessThanOrEqual(10)
            expect(KNodePromise.resolve(0.3001)).resolves.toBeCloseTo(0.3, 3)
            expect(KNodePromise.resolve(null)).resolves.toBeNull()
            expect(KNodePromise.resolve(null)).resolves.toBeUndefined()
            expect(KNodePromise.resolve(1)).resolves.toBeNotNull()
            expect(KNodePromise.resolve(1)).resolves.toBeDefined()
            expect(KNodePromise.resolve(true)).resolves.toBeTruthy()
            expect(KNodePromise.resolve(false)).resolves.toBeFalsy()
            expect(KNodePromise.resolve(Double.NaN)).resolves.toBeNaN()
            expect(KNodePromise.resolve("ok")).resolves.toBeInstanceOf(String::class)

            val rejected = KNodePromise.reject<String>(IllegalStateException("rej-boom"))
            expect(rejected).rejects.toThrow(IllegalStateException::class)
            expect(rejected).rejects.toThrow(Regex("rej-.*"))
            expect(rejected).rejects.toThrow(IllegalStateException("rej-boom"))
            expect(rejected).rejects.toThrow(expect.any(IllegalStateException::class))

            expect(CompletableDeferred { "nested-fn" }).resolves.toBe("nested-fn")

            var failedResolve = false
            try {
                expect(rejected).resolves.toBe("anything")
            } catch (_: AssertionFailureError) {
                failedResolve = true
            }
            expect(failedResolve).toBe(true)

            var failedReject = false
            try {
                expect(KNodePromise.resolve("ok")).rejects.toThrow()
            } catch (_: AssertionFailureError) {
                failedReject = true
            }
            expect(failedReject).toBe(true)
        }
    }

    describe("PrettyFormat and MatcherDiffFormatter") {
        it("formats cyclic structures, special numbers, escaped strings, and large diffs") {
            val cyclic = linkedMapOf<String, Any?>("a" to "line1\nline2\t\"q\"\\")
            cyclic["self"] = cyclic
            val formatted = PrettyFormat.format(cyclic)
            expect(formatted).toContain("[Circular]")
            expect(formatted).toContain("\\n")
            expect(formatted).toContain("\\t")
            expect(formatted).toContain("\\\"")
            expect(formatted).toContain("\\\\")

            expect(PrettyFormat.formatCompact(-0.0)).toBe("-0")
            expect(PrettyFormat.formatCompact(Double.POSITIVE_INFINITY)).toBe("Infinity")
            expect(PrettyFormat.formatCompact(Double.NEGATIVE_INFINITY)).toBe("-Infinity")
            expect(PrettyFormat.formatCompact(Float.NaN)).toBe("NaN")
            expect(PrettyFormat.formatCompact(-0.0f)).toBe("-0")
            expect(PrettyFormat.formatCompact(KNodeBuffer.alloc(0))).toBe("<Buffer>")
            expect(PrettyFormat.formatCompact(KNodeBuffer.from(byteArrayOf(0x0A, 0x1B)))).toBe("<Buffer 0a 1b>")
            expect(PrettyFormat.formatCompact('z')).toBe("'z'")
            expect(PrettyFormat.formatCompact(Regex("ab+"))).toBe("/ab+/")
            expect(PrettyFormat.format(emptyMap<String, Any?>())).toBe("Object {}")
            expect(PrettyFormat.format(emptyList<Any?>())).toBe("Array []")

            val diff = MatcherDiffFormatter.formatExpectedReceived(
                matcherName = "toEqual",
                expected = mapOf("a" to 1, "b" to 2),
                actual = mapOf("a" to 1, "b" to 3),
                colors = true
            )
            expect(diff).toContain("- Expected")
            expect(diff).toContain("+ Received")

            val bigA = (1..250).joinToString("\n") { "line-$it" }
            val bigB = (1..250).joinToString("\n") { "other-$it" }
            val fallbackDiff = MatcherDiffFormatter.formatDiff(bigA, bigB, colors = false)
            expect(fallbackDiff).toContain("- line-1")
            expect(fallbackDiff).toContain("+ other-250")
        }
    }

    describe("ExpectFactory, DeepEqualityEngine, Expectation, SuspendExpectation, and PrettyFormat edge branches") {
        it("exercises ExpectFactory standalone assertions guards, extend(map), addSnapshotSerializer, and matchers") {
            val detached = ExpectFactory(contextProvider = { null }, colorsProvider = { false })
            expect { detached.assertions(1) }.toThrow(IllegalStateException::class)
            expect { detached.hasAssertions() }.toThrow(IllegalStateException::class)

            val standalone = ExpectFactory(colorsProvider = { false })
            standalone.hasAssertions()
            val assertionCountSuite = com.nexustools.knode.jest.dsl.jestSuite("factory-assertions") {
                it("verifies ExpectFactory.assertions(1)") {
                    standalone.assertions(1)
                    standalone("checked").toBe("checked")
                }
            }
            com.nexustools.knode.jest.dsl.JestSuiteRegistry.remove(assertionCountSuite)
            val countReport = com.nexustools.knode.jest.runner.JestRunnerEngine(
                config = com.nexustools.knode.jest.runner.JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(assertionCountSuite))
            expect(countReport.passedCount).toBe(1)

            standalone.extend(
                mapOf(
                    "divisibleBy" to CustomMatcher { actual, expected ->
                        val v = (actual as Number).toInt()
                        val d = (expected[0] as Number).toInt()
                        CustomMatcherResult(v % d == 0) { "Expected $v to be divisible by $d" }
                    }
                )
            )
            standalone(12).toMatchCustom("divisibleBy", 3)
            expect { standalone(12).not.toMatchCustom("divisibleBy", 3) }.toThrow(AssertionFailureError::class)
            expect { standalone(13).toMatchCustom("divisibleBy", 3) }.toThrow("Expected 13 to be divisible by 3")

            val serializer = object : SnapshotSerializer {
                override fun test(value: Any?): Boolean = value is Pair<*, *>
                override fun print(value: Any?, serialize: (Any?, Int) -> String, indent: Int): String {
                    val p = value as Pair<*, *>
                    return "P(${serialize(p.first, indent + 1)}, ${serialize(p.second, indent + 1)})"
                }
            }
            standalone.addSnapshotSerializer(serializer)
            expect(standalone.snapshotSerializers()).toHaveLength(1)

            val snapDir = "build/test-tmp/factory-snap/__snapshots__"
            val snapPath = PlatformSnapshotStorage.resolveSnapshotPath("FactorySpec.kt", snapDir)
            PlatformSnapshotStorage.delete(snapPath)
            try {
                val mgr = SnapshotManager(updateSnapshots = true, snapshotDir = snapDir, colors = false)
                val managedFactory = ExpectFactory(
                    colorsProvider = { false },
                    snapshotManagerProvider = { mgr }
                )
                managedFactory.addSnapshotSerializer(serializer)
                expect(mgr.getSerializers()).toHaveLength(1)

                managedFactory("v1").toMatchSnapshot()
                managedFactory("v2").toMatchSnapshot("custom-hint")
                managedFactory("v3").toMatchInlineSnapshot()
                managedFactory { throw IllegalStateException("snap-err") }.toThrowErrorMatchingSnapshot()
                managedFactory { throw IllegalStateException("snap-err") }.toThrowErrorMatchingSnapshot("err-hint")
                managedFactory { throw IllegalStateException("snap-err") }.toThrowErrorMatchingInlineSnapshot()

                // Standalone factory without explicit manager uses default manager fallback for inline snapshots
                standalone("inline-ok").toMatchInlineSnapshot("\"inline-ok\"")
                standalone { throw IllegalStateException("inline-err") }.toThrowErrorMatchingInlineSnapshot("\"IllegalStateException: inline-err\"")
            } finally {
                PlatformSnapshotStorage.delete(snapPath)
            }

            // ExpectFactory asymmetric helpers
            expect(standalone(99).actual).toBe(99)
            expect("hello").toEqual(standalone.anything())
            expect("abc-123").toEqual(standalone.stringMatching(Regex("\\w+-\\d+")))
            expect(1.234).toEqual(standalone.closeTo(1.23))
            expect(1.234f).toEqual(standalone.closeTo(1.23f))
            expect(AsymmetricMatchers.anything().toString()).toBe("Any<anything>")
            expect(AsymmetricMatchers.stringMatching(Regex("x")).asymmetricMatch("axb")).toBe(true)
            expect(AsymmetricMatchers.closeTo(1.0).asymmetricMatch(1.004)).toBe(true)
        }

        it("covers DeepEqualityEngine, Expectation properties/arrays, SuspendExpectation, and PrettyFormat edges") {
            // DeepEqualityEngine symmetry, UnsetMatcherValue, NaN/-0.0, primitive vs non-primitive, strict types, matchObject arrays
            expect(DeepEqualityEngine.isEqual(expect.any(Int::class), 7)).toBe(true)
            expect(DeepEqualityEngine.isEqual(UnsetMatcherValue, UnsetMatcherValue)).toBe(true)
            expect(DeepEqualityEngine.isEqual(UnsetMatcherValue, 1)).toBe(false)
            expect(DeepEqualityEngine.isEqual(1, UnsetMatcherValue)).toBe(false)
            expect(DeepEqualityEngine.isEqual(Double.NaN, Double.NaN)).toBe(true)
            expect(DeepEqualityEngine.isEqual(0.0, -0.0)).toBe(false)
            expect(DeepEqualityEngine.isEqual(Float.NaN, Float.NaN)).toBe(true)
            expect(DeepEqualityEngine.isEqual(0.0f, -0.0f)).toBe(false)
            expect(DeepEqualityEngine.isEqual(Any(), "text")).toBe(false)
            expect(DeepEqualityEngine.isEqual(Any(), false)).toBe(false)
            expect(DeepEqualityEngine.isEqual(Any(), 'c')).toBe(false)
            expect(DeepEqualityEngine.isEqual(Any(), 42)).toBe(false)
            expect(DeepEqualityEngine.isEqual(listOf(1), setOf(1), strict = true)).toBe(false)

            expect(mapOf("k" to null)).toMatchObject(mapOf("k" to null))
            expect { expect(mapOf("k" to null)).toMatchObject(mapOf("k" to 1)) }.toThrow(AssertionFailureError::class)
            expect(arrayOf(1, 2)).toMatchObject(arrayOf(1, 2))
            expect { expect(arrayOf(1, 2)).toMatchObject(arrayOf(1)) }.toThrow(AssertionFailureError::class)
            expect { expect(arrayOf(1, 2)).toMatchObject(arrayOf(1, 9)) }.toThrow(AssertionFailureError::class)

            // Expectation single-arg toHaveProperty and Triple property lookup
            val sample = mapOf("triple" to Triple("t0", "t1", "t2"), "flag" to true)
            expect(sample).toHaveProperty("flag")
            expect(sample).toHaveProperty(listOf("triple", "second"))
            expect(sample).toHaveProperty("triple.first", "t0")
            expect(sample).toHaveProperty("triple.second", "t1")
            expect(sample).toHaveProperty("triple.1", "t1")
            expect(sample).toHaveProperty("triple.2", "t2")
            expect(Expectation(actual = "ok", factory = expect).actual).toBe("ok")

            // AsymmetricMatchers extractList across all primitive array variants
            expect(AsymmetricMatchers.arrayContaining(listOf(1.toByte())).asymmetricMatch(byteArrayOf(1, 2))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf(2.toShort())).asymmetricMatch(shortArrayOf(1, 2))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf(10L)).asymmetricMatch(longArrayOf(10L))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf(1.5f)).asymmetricMatch(floatArrayOf(1.5f))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf(2.5)).asymmetricMatch(doubleArrayOf(2.5))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf(true)).asymmetricMatch(booleanArrayOf(false, true))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(listOf('z')).asymmetricMatch(charArrayOf('a', 'z'))).toBe(true)

            // SuspendExpectation remaining methods + null-message rejection
            expect(KNodePromise.resolve(mapOf("a" to 1))).resolves.toStrictEqual(mapOf("a" to 1))
            expect(KNodePromise.resolve(0.3001)).resolves.toBeCloseTo(0.3)
            expect(KNodePromise.resolve(mapOf("a" to 1))).resolves.toHaveProperty("a")
            expect(KNodePromise.resolve(mapOf("a" to 1))).resolves.toHaveProperty(listOf("a"))
            expect(KNodePromise.resolve(Pair("x", 1))).resolves.toMatchObject(Pair("x", 1) as Any)
            expect(KNodePromise.resolve(RuntimeException("boom"))).resolves.toThrow()
            expect.suspending { throw RuntimeException() }.rejects.toThrow()
            expect(expect(KNodePromise.resolve(1)).resolves.isNot).toBe(false)
            expect(expect(KNodePromise.resolve(1)).resolves.not.isNot).toBe(true)
            val nullMsgErr = IllegalStateException()
            var nullRejected = false
            try {
                expect(KNodePromise.reject<String>(nullMsgErr)).resolves.toBe("nope")
            } catch (e: AssertionFailureError) {
                nullRejected = e.message?.contains("IllegalStateException") == true
            }
            expect(nullRejected).toBe(true)

            val snapDir = "build/test-tmp/suspend-snap/__snapshots__"
            val snapPath = PlatformSnapshotStorage.resolveSnapshotPath("SuspendSpec.kt", snapDir)
            PlatformSnapshotStorage.delete(snapPath)
            try {
                val mgr = SnapshotManager(updateSnapshots = true, snapshotDir = snapDir, colors = false)
                val f = ExpectFactory(colorsProvider = { false }, snapshotManagerProvider = { mgr })
                f(KNodePromise.resolve("snap-ok")).resolves.toMatchSnapshot()
                f(KNodePromise.resolve("inline-ok")).resolves.toMatchInlineSnapshot()
                f(KNodePromise.resolve(IllegalArgumentException("err-snap"))).resolves.toThrowErrorMatchingSnapshot()
                f(KNodePromise.resolve(IllegalArgumentException("err-inline"))).resolves.toThrowErrorMatchingInlineSnapshot()
                f.extend("alwaysTrue", CustomMatcher { _, _ -> CustomMatcherResult(true) { "ok" } })
                f(KNodePromise.resolve(1)).resolves.toMatchCustom("alwaysTrue")
            } finally {
                PlatformSnapshotStorage.delete(snapPath)
            }

            // PrettyFormat & MatcherDiffFormatter & PlatformSnapshotStorage edges
            val childSerializer = object : SnapshotSerializer {
                override fun test(value: Any?): Boolean = value is Pair<*, *>
                override fun print(value: Any?, serialize: (Any?, Int) -> String, indent: Int): String {
                    val p = value as Pair<*, *>
                    return "Pair(${serialize(p.first, indent + 1)},${serialize(p.second, indent + 1)})"
                }
            }
            expect(PrettyFormat.format(1 to 2, listOf(childSerializer))).toBe("Pair(1,2)")
            expect(PrettyFormat.formatCompact(1.25)).toBe("1.25")
            expect(PrettyFormat.formatCompact(2.5f)).toBe("2.5")
            expect(PrettyFormat.format(Float.POSITIVE_INFINITY)).toBe("Infinity")
            expect(PrettyFormat.format(Float.NEGATIVE_INFINITY)).toBe("-Infinity")
            expect(PrettyFormat.format("a\rb")).toBe("\"a\\rb\"")
            expect(MatcherDiffFormatter.formatValue(listOf(1))).toContain("Array [")
            val notMsg = MatcherDiffFormatter.formatExpectedReceived("toBe", 1, 2, isNot = true, colors = false, includeDiff = false)
            expect(notMsg).toContain("Expected: not 1")
            expect(MatcherDiffFormatter.formatDiff("a\nb\nc", "a", colors = false)).toContain("- c")
            expect(PlatformSnapshotStorage.resolveSnapshotPath("JustName.kt", null)).toContain("__snapshots__")
            expect(PlatformSnapshotStorage.resolveSnapshotPath("nested/Spec.kt", null)).toContain("__snapshots__")
            expect(PlatformSnapshotStorage.delete("build/test-tmp/definitely-missing-file.snap")).toBe(false)
            expect(PlatformSnapshotStorage.readText("build/test-tmp/definitely-missing-file.snap")).toBeNull()
        }
    }
}
