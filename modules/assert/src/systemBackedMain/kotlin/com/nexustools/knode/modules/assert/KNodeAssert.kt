package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Native/JVM `node:assert` implementation backed by [KNodeAssertEngine].
 */
actual object KNodeAssert : KNodeAssertModule by defaultAssertEngine {
    actual val strict: KNodeAssertEngine = KNodeAssertEngine(strictMode = true)

    actual operator fun invoke(value: Any?, message: String?) =
        defaultAssertEngine.invoke(value, message)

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
