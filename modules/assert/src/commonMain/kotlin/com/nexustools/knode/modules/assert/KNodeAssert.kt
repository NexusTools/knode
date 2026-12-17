package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

internal val defaultAssertEngine: KNodeAssertEngine = KNodeAssertEngine(strictMode = false)

/**
 * Built-in `node:assert` module entry point providing legacy and `strict` assertion APIs.
 */
expect object KNodeAssert : KNodeAssertModule {
    val strict: KNodeAssertEngine

    operator fun invoke(value: Any?, message: String? = null)

    fun deepEqual(actual: Any?, expected: Any?, message: String? = null)
    fun notDeepEqual(actual: Any?, expected: Any?, message: String? = null)

    fun throws(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String? = null
    ): Throwable

    fun throws(
        block: () -> Unit,
        regex: Regex,
        message: String? = null
    ): Throwable

    fun throws(
        block: () -> Unit,
        validator: (Throwable) -> Boolean,
        message: String? = null
    ): Throwable

    fun doesNotThrow(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String? = null
    )

    fun rejects(
        block: () -> KNodePromise<*>,
        message: String? = null
    ): KNodePromise<Throwable>

    fun rejects(
        promise: KNodePromise<*>,
        expectedType: KClass<out Throwable>,
        message: String? = null
    ): KNodePromise<Throwable>

    fun rejects(
        promise: KNodePromise<*>,
        regex: Regex,
        message: String? = null
    ): KNodePromise<Throwable>

    fun doesNotReject(
        block: () -> KNodePromise<*>,
        message: String? = null
    ): KNodePromise<Unit>

    fun ifError(value: Any?)

    fun fail(
        actual: Any?,
        expected: Any?,
        message: String? = null,
        operator: String = "!="
    ): Nothing
}
