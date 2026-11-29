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

class KNodeAssertTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun legacyAndStrictEqualityDeepEqualityAndMatchWork() {
        KNodeAssert(true)
        KNodeAssert.ok(1)
        KNodeAssert.ok("non-empty")
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok("") }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ok(0) }

        KNodeAssert.equal(1, "1")
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strict.equal(1, "1") }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.strictEqual(0.0, -0.0) }
        KNodeAssert.strictEqual(Double.NaN, Double.NaN)

        KNodeAssert.deepEqual(listOf(1, "2"), listOf(1L, 2))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.deepStrictEqual(listOf(1, "2"), listOf(1L, 2)) }
        KNodeAssert.deepStrictEqual(mapOf("a" to listOf(1, 2)), mapOf("a" to listOf(1, 2)))
        KNodeAssert.notDeepStrictEqual(mapOf("a" to 1), mapOf("a" to 1L))

        KNodeAssert.match("knode-v20", Regex("knode-v\\d+"))
        KNodeAssert.doesNotMatch("knode", Regex("\\d+"))
        assertFailsWith<KNodeAssertionError> { KNodeAssert.match("abc", Regex("\\d+")) }

        KNodeAssert.ifError(null)
        assertFailsWith<KNodeAssertionError> { KNodeAssert.ifError(IllegalStateException("oops")) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.fail("explicit failure") }
    }

    @Test
    fun throwsAndRejectsVerifyErrorsAndPromises() {
        val caught = KNodeAssert.throws({ throw IllegalArgumentException("bad arg") }, IllegalArgumentException::class)
        assertEquals("bad arg", caught.message)
        KNodeAssert.doesNotThrow({ /* ok */ })
        assertFailsWith<KNodeAssertionError> { KNodeAssert.throws({ /* no error */ }) }
        assertFailsWith<KNodeAssertionError> { KNodeAssert.doesNotThrow({ error("boom") }) }

        val loop = KNodeEventLoop()
        var rejectedErr: Throwable? = null
        var didNotRejectDone = false
        var unexpectedResolveErr: Throwable? = null
        loop.withCurrent {
            KNodeAssert.rejects(KNodePromise.reject<Int>(KNodeException("rej"), loop)).then {
                rejectedErr = it
            }
            KNodeAssert.doesNotReject(KNodePromise.resolve(123, loop)).then {
                didNotRejectDone = true
            }
            KNodeAssert.rejects(KNodePromise.resolve(1, loop)).catchError {
                unexpectedResolveErr = it
                KNodeException("fallback")
            }
        }
        loop.run()

        assertEquals("rej", rejectedErr?.message)
        assertEquals(true, didNotRejectDone)
        assertEquals(true, unexpectedResolveErr is KNodeAssertionError)

        KNodeModuleRegistry.registerProvider(KNodeAssertModuleProvider)
        assertSame(KNodeAssert, KNode.assert)
        assertSame(KNodeAssert, KNode.require(KNodeModuleId.ASSERT.specifier))
    }
}
