package com.nexustools.knode.modules.assert

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeAssert")
val knodeAssertSuite = jestSuite("KNodeAssert") {
    describe("KNodeAssert") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("legacyAndStrictEqualityDeepEqualityAndMatchWork") {
            KNodeAssert(true)
            KNodeAssert.ok(1)
            KNodeAssert.ok(1L)
            KNodeAssert.ok(1.5f)
            KNodeAssert.ok(1.5)
            KNodeAssert.ok("non-empty")
            expect { KNodeAssert.ok("") }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(0) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(0L) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(Double.NaN) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(Float.NaN) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(null) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ok(Unit) }.toThrow(KNodeAssertionError::class)

            KNodeAssert.equal(1, "1")
            KNodeAssert.equal(true, 1)
            KNodeAssert.equal(1, true)
            KNodeAssert.notEqual(1, 2)
            KNodeAssert.notEqual(Double.NaN, Double.NaN)
            KNodeAssert.notEqual(Float.NaN, Float.NaN)
            expect { KNodeAssert.equal(1, 2, "custom eq") }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.notEqual(1, "1") }.toThrow(KNodeAssertionError::class)

            expect { KNodeAssert.strict.equal(1, "1") }.toThrow(KNodeAssertionError::class)
            KNodeAssert.strict.notEqual(1, "1")
            expect { KNodeAssert.strict.notEqual(1, 1) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.strictEqual(0.0, -0.0) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.strictEqual(0.0f, -0.0f) }.toThrow(KNodeAssertionError::class)
            KNodeAssert.strictEqual(Double.NaN, Double.NaN)
            KNodeAssert.strictEqual(Float.NaN, Float.NaN)
            KNodeAssert.notStrictEqual(0.0, -0.0)
            expect { KNodeAssert.notStrictEqual("x", "x") }.toThrow(KNodeAssertionError::class)

            KNodeAssert.deepEqual(listOf(1, "2"), listOf(1L, 2))
            KNodeAssert.notDeepEqual(listOf(1), listOf(2))
            expect { KNodeAssert.deepEqual(listOf(1), listOf(2)) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.notDeepEqual(listOf(1, "2"), listOf(1L, 2)) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.strict.deepEqual(listOf(1, "2"), listOf(1L, 2)) }.toThrow(KNodeAssertionError::class)
            KNodeAssert.strict.notDeepEqual(listOf(1, "2"), listOf(1L, 2))
            expect { KNodeAssert.deepStrictEqual(listOf(1, "2"), listOf(1L, 2)) }.toThrow(KNodeAssertionError::class)
            KNodeAssert.deepStrictEqual(mapOf("a" to listOf(1, 2)), mapOf("a" to listOf(1, 2)))
            KNodeAssert.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1L))
            expect { KNodeAssert.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1)) }.toThrow(KNodeAssertionError::class)

            KNodeAssert.match("knode-v20", Regex("knode-v\\d+"))
            KNodeAssert.doesNotMatch("knode", Regex("\\d+"))
            expect { KNodeAssert.match("abc", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.doesNotMatch("123", Regex("\\d+")) }.toThrow(KNodeAssertionError::class)

            KNodeAssert.ifError(null)
            expect { KNodeAssert.ifError(IllegalStateException("oops")) }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.ifError("error string") }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.fail("explicit failure") }.toThrow(KNodeAssertionError::class)

            var detailedFail: KNodeAssertionError? = null
            try {
                KNodeAssert.fail(actual = 1, expected = 2, message = "mismatch", operator = "===")
            } catch (err: KNodeAssertionError) {
                detailedFail = err
            }
            expect(detailedFail).toBeNotNull()
            expect(detailedFail!!.message).toBe("mismatch")
        }

        it("throwsDoesNotThrowAndRejectsVerifyAllValidatorOverloads") {
            val caught = KNodeAssert.throws({ throw IllegalArgumentException("bad arg") }, IllegalArgumentException::class)
            expect(caught.message).toBe("bad arg")
            KNodeAssert.throws({ throw IllegalStateException("regex match 42") }, Regex("match \\d+"))
            KNodeAssert.throws({ throw KNodeException("custom", code = "ERR_X") }, { (it as? KNodeException)?.code == "ERR_X" })

            expect {
                KNodeAssert.throws({ throw IllegalArgumentException("wrong type") }, IllegalStateException::class)
            }.toThrow(KNodeAssertionError::class)
            expect {
                KNodeAssert.throws({ throw IllegalArgumentException("nope") }, Regex("missing"))
            }.toThrow(KNodeAssertionError::class)
            expect {
                KNodeAssert.throws({ throw IllegalArgumentException("nope") }, { false })
            }.toThrow(KNodeAssertionError::class)
            expect { KNodeAssert.throws({ /* no error */ }) }.toThrow(KNodeAssertionError::class)

            KNodeAssert.doesNotThrow({ /* ok */ })
            KNodeAssert.doesNotThrow({ /* ok */ }, IllegalStateException::class)
            expect { KNodeAssert.doesNotThrow({ error("boom") }) }.toThrow(KNodeAssertionError::class)
            expect {
                KNodeAssert.doesNotThrow({ throw IllegalStateException("unwanted") }, IllegalStateException::class)
            }.toThrow(KNodeAssertionError::class)
            // Unrelated exception type passes through doesNotThrow(expectedType)
            expect {
                KNodeAssert.doesNotThrow({ throw IllegalArgumentException("other") }, IllegalStateException::class)
            }.toThrow(IllegalArgumentException::class)

            val loop = KNodeEventLoop()
            var rejectedErr: Throwable? = null
            var rejectedBlockErr: Throwable? = null
            var rejectedTypeErr: Throwable? = null
            var rejectedRegexErr: Throwable? = null
            var didNotRejectDone = false
            var didNotRejectBlockDone = false
            var unexpectedResolveErr: Throwable? = null
            var wrongTypeRejectErr: Throwable? = null
            var wrongRegexRejectErr: Throwable? = null
            var unwantedRejectErr: Throwable? = null
            var syncThrowInDoesNotRejectErr: Throwable? = null

            loop.withCurrent {
                KNodeAssert.rejects(KNodePromise.reject<Int>(KNodeException("rej"), loop)).then {
                    rejectedErr = it
                }
                KNodeAssert.rejects({ throw IllegalStateException("sync-throw-in-block") }).then {
                    rejectedBlockErr = it
                }
                KNodeAssert.rejects(
                    KNodePromise.reject<Int>(IllegalArgumentException("typed-rej"), loop),
                    IllegalArgumentException::class
                ).then { rejectedTypeErr = it }
                KNodeAssert.rejects(
                    KNodePromise.reject<Int>(IllegalArgumentException("regex-123"), loop),
                    Regex("123")
                ).then { rejectedRegexErr = it }

                KNodeAssert.rejects(
                    KNodePromise.reject<Int>(IllegalArgumentException("bad"), loop),
                    IllegalStateException::class
                ).catchError { wrongTypeRejectErr = it; it }
                KNodeAssert.rejects(
                    KNodePromise.reject<Int>(IllegalArgumentException("bad"), loop),
                    Regex("missing")
                ).catchError { wrongRegexRejectErr = it; it }

                KNodeAssert.doesNotReject(KNodePromise.resolve(123, loop)).then {
                    didNotRejectDone = true
                }
                KNodeAssert.doesNotReject({ KNodePromise.resolve("ok", loop) }).then {
                    didNotRejectBlockDone = true
                }
                KNodeAssert.doesNotReject(KNodePromise.reject<Int>(KNodeException("boom"), loop)).catchError {
                    unwantedRejectErr = it
                }
                KNodeAssert.doesNotReject({ throw IllegalStateException("sync-boom") }).catchError {
                    syncThrowInDoesNotRejectErr = it
                }
                KNodeAssert.rejects(KNodePromise.resolve(1, loop)).catchError {
                    unexpectedResolveErr = it
                    KNodeException("fallback")
                }
            }
            loop.run()

            expect(rejectedErr?.message).toBe("rej")
            expect(rejectedBlockErr?.message).toBe("sync-throw-in-block")
            expect(rejectedTypeErr?.message).toBe("typed-rej")
            expect(rejectedRegexErr?.message).toBe("regex-123")
            expect(didNotRejectDone).toBe(true)
            expect(didNotRejectBlockDone).toBe(true)
            expect(unexpectedResolveErr is KNodeAssertionError).toBe(true)
            expect(wrongTypeRejectErr is KNodeAssertionError).toBe(true)
            expect(wrongRegexRejectErr is KNodeAssertionError).toBe(true)
            expect(unwantedRejectErr is KNodeAssertionError).toBe(true)
            expect(syncThrowInDoesNotRejectErr is KNodeAssertionError).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeAssertModuleProvider)
            expect(KNode.assert).toBe(KNodeAssert)
            expect(KNode.require(KNodeModuleId.ASSERT.specifier)).toBe(KNodeAssert)
        }
    }
}
