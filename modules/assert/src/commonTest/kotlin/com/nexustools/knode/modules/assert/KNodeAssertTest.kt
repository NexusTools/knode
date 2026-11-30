package com.nexustools.knode.modules.assert

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeAssertTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun legacyAndStrictEqualityDeepEqualityAndMatchWork() {
        KNodeAssert(true)
        KNodeAssert.ok(1)
        KNodeAssert.ok(1L)
        KNodeAssert.ok(1.5f)
        KNodeAssert.ok(1.5)
        KNodeAssert.ok("non-empty")
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok("") }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(0) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(0L) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(Double.NaN) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(Float.NaN) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(null) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(Unit) }

        KNodeAssert.equal(1, "1")
        KNodeAssert.equal(true, 1)
        KNodeAssert.equal(1, true)
        KNodeAssert.notEqual(1, 2)
        KNodeAssert.notEqual(Double.NaN, Double.NaN)
        assertFailsWith<KNodeAssertionError> { KNodeAssert.equal(1, 2, "custom eq") }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.notEqual(1, "1") }

        assertFailsWith<KNodeAssertionError> { KNodeAssert.strict.equal(1, "1") }
        KNodeAssert.strict.notEqual(1, "1")
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strict.notEqual(1, 1) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strictEqual(0.0, -0.0) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strictEqual(0.0f, -0.0f) }
        KNodeAssert.strictEqual(Double.NaN, Double.NaN)
        KNodeAssert.strictEqual(Float.NaN, Float.NaN)
        KNodeAssert.notStrictEqual(0.0, -0.0)
        assertFailsWith<KNodeAssertionError> { KNodeAssert.notStrictEqual("x", "x") }

        KNodeAssert.deepEqual(listOf(1, "2"), listOf(1L, 2))
        KNodeAssert.notDeepEqual(listOf(1), listOf(2))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.deepEqual(listOf(1), listOf(2)) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.notDeepEqual(listOf(1, "2"), listOf(1L, 2)) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strict.deepEqual(listOf(1, "2"), listOf(1L, 2)) }
        KNodeAssert.strict.notDeepEqual(listOf(1, "2"), listOf(1L, 2))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.deepStrictEqual(listOf(1, "2"), listOf(1L, 2)) }
        KNodeAssert.deepStrictEqual(mapOf("a" to listOf(1, 2)), mapOf("a" to listOf(1, 2)))
        KNodeAssert.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1L))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1)) }

        KNodeAssert.match("knode-v20", Regex("knode-v\\d+"))
        KNodeAssert.doesNotMatch("knode", Regex("\\d+"))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.match("abc", Regex("\\d+")) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.doesNotMatch("123", Regex("\\d+")) }

        KNodeAssert.ifError(null)
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ifError(IllegalStateException("oops")) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ifError("error string") }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.fail("explicit failure") }
        val detailedFail = assertFailsWith<KNodeAssertionError> {
            KNodeAssert.fail(actual = 1, expected = 2, message = "mismatch", operator = "===")
        }
        assertEquals("mismatch", detailedFail.message)
    }

    @Test
    fun throwsDoesNotThrowAndRejectsVerifyAllValidatorOverloads() {
        val caught = KNodeAssert.throws({ throw IllegalArgumentException("bad arg") }, IllegalArgumentException::class)
        assertEquals("bad arg", caught.message)
        KNodeAssert.throws({ throw IllegalStateException("regex match 42") }, Regex("match \\d+"))
        KNodeAssert.throws({ throw KNodeException("custom", code = "ERR_X") }, { (it as? KNodeException)?.code == "ERR_X" })

        assertFailsWith<KNodeAssertionError> {
            KNodeAssert.throws({ throw IllegalArgumentException("wrong type") }, IllegalStateException::class)
        }
        assertFailsWith<KNodeAssertionError> {
            KNodeAssert.throws({ throw IllegalArgumentException("nope") }, Regex("missing"))
        }
        assertFailsWith<KNodeAssertionError> {
            KNodeAssert.throws({ throw IllegalArgumentException("nope") }, { false })
        }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.throws({ /* no error */ }) }

        KNodeAssert.doesNotThrow({ /* ok */ })
        KNodeAssert.doesNotThrow({ /* ok */ }, IllegalStateException::class)
        assertFailsWith<KNodeAssertionError> { KNodeAssert.doesNotThrow({ error("boom") }) }
        assertFailsWith<KNodeAssertionError> {
            KNodeAssert.doesNotThrow({ throw IllegalStateException("unwanted") }, IllegalStateException::class)
        }
        // Unrelated exception type passes through doesNotThrow(expectedType)
        assertFailsWith<IllegalArgumentException> {
            KNodeAssert.doesNotThrow({ throw IllegalArgumentException("other") }, IllegalStateException::class)
        }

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

        assertEquals("rej", rejectedErr?.message)
        assertEquals("sync-throw-in-block", rejectedBlockErr?.message)
        assertEquals("typed-rej", rejectedTypeErr?.message)
        assertEquals("regex-123", rejectedRegexErr?.message)
        assertTrue(didNotRejectDone)
        assertTrue(didNotRejectBlockDone)
        assertTrue(unexpectedResolveErr is KNodeAssertionError)
        assertTrue(wrongTypeRejectErr is KNodeAssertionError)
        assertTrue(wrongRegexRejectErr is KNodeAssertionError)
        assertTrue(unwantedRejectErr is KNodeAssertionError)
        assertTrue(syncThrowInDoesNotRejectErr is KNodeAssertionError)

        KNodeModuleRegistry.registerProvider(KNodeAssertModuleProvider)
        assertSame(KNodeAssert, KNode.assert)
        assertSame(KNodeAssert, KNode.require(KNodeModuleId.ASSERT.specifier))
    }
}
