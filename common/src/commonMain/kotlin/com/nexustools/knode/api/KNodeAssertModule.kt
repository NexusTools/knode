package com.nexustools.knode.api

import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:assert` module contract throwing [com.nexustools.knode.exception.KNodeAssertionError].
 */
interface KNodeAssertModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.ASSERT

    fun ok(value: Any?, message: String? = null)
    fun equal(actual: Any?, expected: Any?, message: String? = null)
    fun notEqual(actual: Any?, expected: Any?, message: String? = null)
    fun strictEqual(actual: Any?, expected: Any?, message: String? = null)
    fun notStrictEqual(actual: Any?, expected: Any?, message: String? = null)
    fun deepStrictEqual(actual: Any?, expected: Any?, message: String? = null)
    fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String? = null)
    fun throws(block: () -> Unit, message: String? = null): Throwable
    fun doesNotThrow(block: () -> Unit, message: String? = null)
    fun rejects(promise: KNodePromise<*>, message: String? = null): KNodePromise<Throwable>
    fun doesNotReject(promise: KNodePromise<*>, message: String? = null): KNodePromise<Unit>
    fun match(value: String, regex: Regex, message: String? = null)
    fun doesNotMatch(value: String, regex: Regex, message: String? = null)
    fun fail(message: String? = null): Nothing
}
