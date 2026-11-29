package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.assert.KNodeAssert
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("AssertConformance")
val assertConformanceSpec = jestSuite("AssertConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:assert edge cases mirrored from test-assert-*.js") {
        it("enforces legacy ok/equal vs strict strictEqual/NaN/negative-zero semantics") {
            val assertMod = KNode.assert
            assertMod.ok(true)
            assertMod.ok(1)
            assertMod.ok("non-empty")
            expect { assertMod.ok(false) }.toThrow(KNodeAssertionError::class)
            expect { assertMod.ok(0) }.toThrow(KNodeAssertionError::class)
            expect { assertMod.ok("") }.toThrow(KNodeAssertionError::class)
            expect { assertMod.ok(null) }.toThrow(KNodeAssertionError::class)

            assertMod.equal(1, "1")
            assertMod.notEqual(1, 2)
            expect { assertMod.strictEqual(1, "1") }.toThrow(KNodeAssertionError::class)
            assertMod.strictEqual(Double.NaN, Double.NaN)
            assertMod.notStrictEqual(0.0, -0.0)
            expect { assertMod.strictEqual(0.0, -0.0) }.toThrow(KNodeAssertionError::class)
        }

        it("validates deepStrictEqual, notDeepStrictEqual, match, doesNotMatch, ifError, and fail") {
            val assertMod = KNode.assert
            val nestedA = mapOf("x" to listOf(1, 2), "y" to mapOf("ok" to true))
            val nestedB = mapOf("x" to listOf(1, 2), "y" to mapOf("ok" to true))
            assertMod.deepStrictEqual(nestedA, nestedB)
            assertMod.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1L))
            expect { assertMod.deepStrictEqual(mapOf("a" to 1), mapOf("a" to "1")) }
                .toThrow(KNodeAssertionError::class)

            assertMod.match("node-v20.18.0", Regex("^node-v\\d+"))
            assertMod.doesNotMatch("knode", Regex("\\d+"))
            expect { assertMod.match("abc", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)
            expect { assertMod.doesNotMatch("abc1", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)

            KNodeAssert.ifError(null)
            expect { KNodeAssert.ifError(IllegalStateException("boom")) }.toThrow(KNodeAssertionError::class)
            expect { assertMod.fail("explicit failure") }.toThrow("explicit failure")
        }

        it("validates throws, doesNotThrow, rejects, and doesNotReject") {
            val assertMod = KNode.assert
            val caught = assertMod.throws({ throw IllegalArgumentException("bad input") }, "bad")
            expect(caught.message).toContain("bad input")
            assertMod.doesNotThrow({ /* no throw */ })
            expect { assertMod.throws({ /* nothing thrown */ }) }.toThrow(KNodeAssertionError::class)
            expect { assertMod.doesNotThrow({ error("unexpected") }) }.toThrow(KNodeAssertionError::class)

            val rejectedErr = ConformanceLoopHelper.awaitPromise { loop ->
                assertMod.rejects(KNodePromise.reject<String>(KNodeException("async-fail"), loop))
            }
            expect(rejectedErr.message).toBe("async-fail")

            ConformanceLoopHelper.awaitPromise { loop ->
                assertMod.doesNotReject(KNodePromise.resolve("ok", loop))
            }

            expect.suspending {
                ConformanceLoopHelper.awaitPromise { loop ->
                    assertMod.rejects(KNodePromise.resolve(42, loop))
                }
            }.rejects.toBeInstanceOf(KNodeAssertionError::class)

            expect(KNode.require(KNodeModuleId.ASSERT.specifier)).toBeNotNull()
        }
    }
}
