package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.reflect.KClass

/**
 * JS/Wasm `node:assert` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [KNodeAssertEngine].
 */
actual object KNodeAssert : KNodeAssertModule {
    actual val strict: KNodeAssertEngine = KNodeAssertEngine(strictMode = true)

    private fun target(): KNodeAssertModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.ASSERT)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.ASSERT)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeAssertModule
        } else {
            defaultAssertEngine
        }
    }

    actual operator fun invoke(value: Any?, message: String?) = ok(value, message)

    override fun ok(value: Any?, message: String?) = target().ok(value, message)
    override fun equal(actual: Any?, expected: Any?, message: String?) = target().equal(actual, expected, message)
    override fun notEqual(actual: Any?, expected: Any?, message: String?) = target().notEqual(actual, expected, message)
    override fun strictEqual(actual: Any?, expected: Any?, message: String?) = target().strictEqual(actual, expected, message)
    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) = target().notStrictEqual(actual, expected, message)
    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) = target().deepStrictEqual(actual, expected, message)
    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) = target().notDeepStrictEqual(actual, expected, message)
    override fun throws(block: () -> Unit, message: String?): Throwable = target().throws(block, message)
    override fun doesNotThrow(block: () -> Unit, message: String?) = target().doesNotThrow(block, message)
    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> = target().rejects(promise, message)
    override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> = target().doesNotReject(promise, message)
    override fun match(value: String, regex: Regex, message: String?) = target().match(value, regex, message)
    override fun doesNotMatch(value: String, regex: Regex, message: String?) = target().doesNotMatch(value, regex, message)
    override fun fail(message: String?): Nothing = target().fail(message)

    actual fun deepEqual(actual: Any?, expected: Any?, message: String?) =
        defaultAssertEngine.deepEqual(actual, expected, message)

    actual fun notDeepEqual(actual: Any?, expected: Any?, message: String?) =
        defaultAssertEngine.notDeepEqual(actual, expected, message)

    actual fun throws(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String?
    ): Throwable = defaultAssertEngine.throws(block, expectedType, message)

    actual fun throws(
        block: () -> Unit,
        regex: Regex,
        message: String?
    ): Throwable = defaultAssertEngine.throws(block, regex, message)

    actual fun throws(
        block: () -> Unit,
        validator: (Throwable) -> Boolean,
        message: String?
    ): Throwable = defaultAssertEngine.throws(block, validator, message)

    actual fun doesNotThrow(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String?
    ) = defaultAssertEngine.doesNotThrow(block, expectedType, message)

    actual fun rejects(
        block: () -> KNodePromise<*>,
        message: String?
    ): KNodePromise<Throwable> = defaultAssertEngine.rejects(block, message)

    actual fun rejects(
        promise: KNodePromise<*>,
        expectedType: KClass<out Throwable>,
        message: String?
    ): KNodePromise<Throwable> = defaultAssertEngine.rejects(promise, expectedType, message)

    actual fun rejects(
        promise: KNodePromise<*>,
        regex: Regex,
        message: String?
    ): KNodePromise<Throwable> = defaultAssertEngine.rejects(promise, regex, message)

    actual fun doesNotReject(
        block: () -> KNodePromise<*>,
        message: String?
    ): KNodePromise<Unit> = defaultAssertEngine.doesNotReject(block, message)

    actual fun ifError(value: Any?) = defaultAssertEngine.ifError(value)

    actual fun fail(
        actual: Any?,
        expected: Any?,
        message: String?,
        operator: String
    ): Nothing = defaultAssertEngine.fail(actual, expected, message, operator)
}
