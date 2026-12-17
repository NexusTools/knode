package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeAssertModule : KNodeAssertModule {
    val calls = mutableListOf<String>()
    override fun ok(value: Any?, message: String?) { calls.add("ok") }
    override fun equal(actual: Any?, expected: Any?, message: String?) { calls.add("equal") }
    override fun notEqual(actual: Any?, expected: Any?, message: String?) { calls.add("notEqual") }
    override fun strictEqual(actual: Any?, expected: Any?, message: String?) { calls.add("strictEqual") }
    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) { calls.add("notStrictEqual") }
    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) { calls.add("deepStrictEqual") }
    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) { calls.add("notDeepStrictEqual") }
    override fun throws(block: () -> Unit, message: String?): Throwable {
        calls.add("throws")
        return IllegalStateException("fake")
    }
    override fun doesNotThrow(block: () -> Unit, message: String?) { calls.add("doesNotThrow") }
    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> {
        calls.add("rejects")
        return KNodePromise.resolve(IllegalStateException("fake"))
    }
    override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> {
        calls.add("doesNotReject")
        return KNodePromise.resolve(Unit)
    }
    override fun match(value: String, regex: Regex, message: String?) { calls.add("match") }
    override fun doesNotMatch(value: String, regex: Regex, message: String?) { calls.add("doesNotMatch") }
    override fun fail(message: String?): Nothing {
        calls.add("fail")
        throw KNodeAssertionError(message = message ?: "fake-fail", operator = "fail")
    }
}

@JestSuite("AssertJsDelegation")
val assertJsDelegationSuite = jestSuite("AssertJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("AssertJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            KNodeAssert(true)
            KNodeAssert.strict.ok(1)
            KNodeAssert.deepEqual(listOf(1), listOf(1))
            KNodeAssert.notDeepEqual(listOf(1), listOf(2))
            KNodeAssert.ifError(null)

            KNodeModuleRegistry.registerProvider(KNodeAssertModuleProvider)
            KNodeAssert.ok(1)

            val fake = FakeAssertModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.ASSERT, fake)
            KNodeAssert(false)
            KNodeAssert.ok(false)
            KNodeAssert.equal(1, 2)
            KNodeAssert.notEqual(1, 1)
            KNodeAssert.strictEqual(1, 2)
            KNodeAssert.notStrictEqual(1, 1)
            KNodeAssert.deepStrictEqual(1, 2)
            KNodeAssert.notDeepStrictEqual(1, 1)
            KNodeAssert.throws({}, "m")
            KNodeAssert.doesNotThrow({}, "m")
            KNodeAssert.rejects(KNodePromise.resolve(1), "m")
            KNodeAssert.doesNotReject(KNodePromise.resolve(1), "m")
            KNodeAssert.match("a", Regex("b"))
            KNodeAssert.doesNotMatch("a", Regex("a"))
            expect { KNodeAssert.fail("boom") }.toThrow(KNodeAssertionError::class)
            expect(fake.calls).toEqual(
                listOf(
                    "ok", "ok", "equal", "notEqual", "strictEqual", "notStrictEqual",
                    "deepStrictEqual", "notDeepStrictEqual", "throws", "doesNotThrow",
                    "rejects", "doesNotReject", "match", "doesNotMatch", "fail"
                )
            )
        }
    }
}
