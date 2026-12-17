package com.nexustools.knode.jest

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.CustomMatcher
import com.nexustools.knode.jest.expect.CustomMatcherResult
import com.nexustools.knode.jest.expect.UnsetMatcherValue
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred

@JestSuite
val jestExpectSelfTestSuite: JestSuiteNode = jestSuite("JestExpectSelfTest") {
    describe("identity, structural equality, and strict equality") {
        it("implements Object.is semantics in toBe") {
            expect(Double.NaN).toBe(Double.NaN)
            expect(0.0).not.toBe(-0.0)
            expect(1000).toBe(1000)
            expect("hello").toBe("hello")
            val sameList = listOf(1, 2)
            expect(sameList).toBe(sameList)
            expect(listOf(1, 2)).not.toBe(listOf(1, 2))
        }

        it("supports deep toEqual and toStrictEqual with buffers, arrays, maps, and cycles") {
            val bufA = KNodeBuffer.from("knode")
            val bufB = KNodeBuffer.from("knode")
            expect(bufA).toEqual(bufB)
            expect(intArrayOf(1, 2, 3)).toEqual(intArrayOf(1, 2, 3))
            expect(mapOf("a" to 1, "b" to UnsetMatcherValue)).toEqual(mapOf("a" to 1))
            expect(mapOf("a" to 1, "b" to UnsetMatcherValue)).not.toStrictEqual(mapOf("a" to 1))

            val cyclicA = linkedMapOf<String, Any?>("name" to "root")
            cyclicA["self"] = cyclicA
            val cyclicB = linkedMapOf<String, Any?>("name" to "root")
            cyclicB["self"] = cyclicB
            expect(cyclicA).toEqual(cyclicB)
        }
    }

    describe("truthiness, numbers, strings, collections, properties, and errors") {
        it("checks nullability, truthiness, and numeric comparisons") {
            expect(null).toBeNull()
            expect(null).toBeUndefined()
            expect(UnsetMatcherValue).toBeUndefined()
            expect("ok").toBeNotNull()
            expect("ok").toBeDefined()
            expect(null).not.toBeDefined()
            expect(true).toBeTruthy()
            expect(1).toBeTruthy()
            expect(0).toBeFalsy()
            expect("").toBeFalsy()
            expect(Double.NaN).toBeNaN()

            expect(10).toBeGreaterThan(5)
            expect(10).toBeGreaterThanOrEqual(10)
            expect(3).toBeLessThan(7)
            expect(7).toBeLessThanOrEqual(7)
            expect(0.1 + 0.2).toBeCloseTo(0.3, 5)
        }

        it("checks regex, contains, length, properties, matchObject, instanceOf, and throws") {
            expect("hello knode world").toMatch(Regex("knode\\s+world"))
            expect("hello knode").toMatch("knode")
            expect("hello knode").toContain("knode")
            expect(listOf("a", "b")).toContain("b")
            expect(listOf(mapOf("id" to 1), mapOf("id" to 2))).toContainEqual(mapOf("id" to 2))
            expect(listOf(1, 2, 3)).toHaveLength(3)

            val payload = mapOf(
                "user" to mapOf(
                    "name" to "Ada",
                    "nullable" to null,
                    "tags" to listOf("core", "kmp")
                )
            )
            expect(payload).toHaveProperty("user.name", "Ada")
            expect(payload).toHaveProperty("user.nullable", null)
            expect(payload).toHaveProperty("user.tags[1]", "kmp")
            expect(payload).not.toHaveProperty("user.missing")
            expect(payload).toMatchObject(
                mapOf("user" to mapOf("name" to expect.stringContaining("Ad")))
            )
            expect(KNodeException("boom", code = "E_FAIL")).toBeInstanceOf(KNodeException::class)

            expect { throw IllegalArgumentException("bad argument 42") }.toThrow()
            expect { throw IllegalArgumentException("bad argument 42") }.toThrow("argument 42")
            expect { throw IllegalArgumentException("bad argument 42") }.toThrow(Regex("\\d+"))
            expect { throw IllegalArgumentException("bad argument 42") }.toThrow(IllegalArgumentException::class)
            expect { 123 }.not.toThrow()
        }
    }

    describe("asymmetric matchers, custom matchers, and async resolves/rejects") {
        it("matches nested asymmetric expectations and negated asymmetric matchers") {
            val actual = mapOf(
                "id" to 42,
                "label" to "knode-jest-runner",
                "items" to listOf(10, 20, 30),
                "score" to 0.30000004
            )
            expect(actual).toEqual(
                mapOf(
                    "id" to expect.any(Int::class),
                    "label" to expect.stringMatching("^knode-.*runner$"),
                    "items" to expect.arrayContaining(10, 30),
                    "score" to expect.closeTo(0.3, 4)
                )
            )
            expect(listOf(1, 2)).toEqual(expect.not.arrayContaining(99))
            expect(mapOf("a" to 1)).toEqual(expect.not.objectContaining("b" to 2))
            expect("abc").toEqual(expect.not.stringContaining("xyz"))
            expect("abc").toEqual(expect.not.stringMatching("\\d+"))
        }

        it("supports expect.extend custom matchers") {
            expect.extend(
                "toBeWithinRange",
                CustomMatcher { actual, expected ->
                    val v = actual as Int
                    val lo = expected[0] as Int
                    val hi = expected[1] as Int
                    CustomMatcherResult(v in lo..hi) {
                        "Expected $v to be within $lo..$hi"
                    }
                }
            )
            expect(15).toMatchCustom("toBeWithinRange", 10, 20)
            expect(25).not.toMatchCustom("toBeWithinRange", 10, 20)
        }

        it("supports .resolves and .rejects across KNodePromise, Deferred, and suspending thunks") {
            val resolvedPromise = KNodePromise.resolve("ok-promise")
            expect(resolvedPromise).resolves.toBe("ok-promise")
            expect(resolvedPromise).resolves.not.toBe("other")

            val rejectedPromise = KNodePromise.reject<String>(KNodeException("promise-boom", code = "ERR_TEST"))
            expect(rejectedPromise).rejects.toThrow("promise-boom")
            expect(rejectedPromise).rejects.toMatchObject(mapOf("code" to "ERR_TEST"))

            val deferred = CompletableDeferred(123)
            expect(deferred).resolves.toBe(123)

            expect.suspending {
                throw AssertionFailureError("inner-fail", matcherName = "custom")
            }.rejects.toThrow("inner-fail")
        }
    }
}
