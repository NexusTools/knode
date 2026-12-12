package com.nexustools.knode.jest

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.AsymmetricMatchers
import com.nexustools.knode.jest.expect.MatcherDiffFormatter
import com.nexustools.knode.jest.expect.NegatedAsymmetricMatchers
import com.nexustools.knode.jest.expect.UnsetMatcherValue
import com.nexustools.knode.jest.snapshot.PrettyFormat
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
}
