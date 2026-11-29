package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.modules.util.UtilDeepStrictEqual
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Node.js-compatible assertion engine supporting both legacy and `strict` assertion semantics.
 */
open class KNodeAssertEngine(
    private val strictMode: Boolean = false
) : KNodeAssertModule {
    operator fun invoke(value: Any?, message: String? = null) {
        ok(value, message)
    }

    override fun ok(value: Any?, message: String?) {
        if (!isTruthy(value)) {
            throw KNodeAssertionError(
                message = message,
                operator = "==",
                actual = value,
                expected = true
            )
        }
    }

    override fun equal(actual: Any?, expected: Any?, message: String?) {
        if (strictMode) {
            strictEqual(actual, expected, message)
            return
        }
        if (!isLooseEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "==",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun notEqual(actual: Any?, expected: Any?, message: String?) {
        if (strictMode) {
            notStrictEqual(actual, expected, message)
            return
        }
        if (isLooseEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "!=",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun strictEqual(actual: Any?, expected: Any?, message: String?) {
        if (!isStrictEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "strictEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (isStrictEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "notStrictEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    fun deepEqual(actual: Any?, expected: Any?, message: String? = null) {
        if (strictMode) {
            deepStrictEqual(actual, expected, message)
            return
        }
        if (!UtilDeepStrictEqual.isDeepEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "deepEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    fun notDeepEqual(actual: Any?, expected: Any?, message: String? = null) {
        if (strictMode) {
            notDeepStrictEqual(actual, expected, message)
            return
        }
        if (UtilDeepStrictEqual.isDeepEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "notDeepEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (!UtilDeepStrictEqual.isDeepStrictEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "deepStrictEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (UtilDeepStrictEqual.isDeepStrictEqual(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "notDeepStrictEqual",
                actual = actual,
                expected = expected
            )
        }
    }

    override fun throws(block: () -> Unit, message: String?): Throwable {
        val caught = captureThrowable(block)
            ?: throw KNodeAssertionError(
                message = message ?: "Missing expected exception.",
                operator = "throws"
            )
        return caught
    }

    fun throws(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String? = null
    ): Throwable {
        val caught = throws(block, message)
        if (!expectedType.isInstance(caught)) {
            throw KNodeAssertionError(
                message = message ?: "The error is expected to be an instance of \"${expectedType.simpleName}\". Received \"$caught\"",
                operator = "throws",
                actual = caught,
                expected = expectedType.simpleName,
                cause = caught
            )
        }
        return caught
    }

    fun throws(
        block: () -> Unit,
        regex: Regex,
        message: String? = null
    ): Throwable {
        val caught = throws(block, message)
        val text = caught.message ?: caught.toString()
        if (!regex.containsMatchIn(text)) {
            throw KNodeAssertionError(
                message = message ?: "The input did not match the regular expression ${regex.pattern}. Input: '$text'",
                operator = "throws",
                actual = caught,
                expected = regex.pattern,
                cause = caught
            )
        }
        return caught
    }

    fun throws(
        block: () -> Unit,
        validator: (Throwable) -> Boolean,
        message: String? = null
    ): Throwable {
        val caught = throws(block, message)
        if (!validator(caught)) {
            throw KNodeAssertionError(
                message = message ?: "The validation function failed for thrown error: $caught",
                operator = "throws",
                actual = caught,
                expected = "matching error",
                cause = caught
            )
        }
        return caught
    }

    override fun doesNotThrow(block: () -> Unit, message: String?) {
        val caught = captureThrowable(block) ?: return
        throw KNodeAssertionError(
            message = message ?: "Got unwanted exception: ${caught.message ?: caught}",
            operator = "doesNotThrow",
            actual = caught,
            cause = caught
        )
    }

    fun doesNotThrow(
        block: () -> Unit,
        expectedType: KClass<out Throwable>,
        message: String? = null
    ) {
        val caught = captureThrowable(block) ?: return
        if (expectedType.isInstance(caught)) {
            throw KNodeAssertionError(
                message = message ?: "Got unwanted exception: ${caught.message ?: caught}",
                operator = "doesNotThrow",
                actual = caught,
                cause = caught
            )
        }
        throw caught
    }

    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> =
        promise.thenCompose(
            onFulfilled = {
                KNodePromise.reject(
                    KNodeAssertionError(
                        message = message ?: "Missing expected rejection.",
                        operator = "rejects"
                    )
                )
            },
            onRejected = { err ->
                KNodePromise.resolve(err)
            }
        )

    fun rejects(
        block: () -> KNodePromise<*>,
        message: String? = null
    ): KNodePromise<Throwable> {
        val p = try {
            block()
        } catch (t: Throwable) {
            return KNodePromise.resolve(t)
        }
        return rejects(p, message)
    }

    fun rejects(
        promise: KNodePromise<*>,
        expectedType: KClass<out Throwable>,
        message: String? = null
    ): KNodePromise<Throwable> =
        rejects(promise, message).then { err ->
            if (!expectedType.isInstance(err)) {
                throw KNodeAssertionError(
                    message = message ?: "The rejection error is expected to be an instance of \"${expectedType.simpleName}\". Received \"$err\"",
                    operator = "rejects",
                    actual = err,
                    expected = expectedType.simpleName,
                    cause = err
                )
            }
            err
        }

    fun rejects(
        promise: KNodePromise<*>,
        regex: Regex,
        message: String? = null
    ): KNodePromise<Throwable> =
        rejects(promise, message).then { err ->
            val text = err.message ?: err.toString()
            if (!regex.containsMatchIn(text)) {
                throw KNodeAssertionError(
                    message = message ?: "The rejection message did not match regex ${regex.pattern}. Input: '$text'",
                    operator = "rejects",
                    actual = err,
                    expected = regex.pattern,
                    cause = err
                )
            }
            err
        }

    override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> =
        promise.thenCompose(
            onFulfilled = { KNodePromise.resolve(Unit) },
            onRejected = { err ->
                KNodePromise.reject(
                    KNodeAssertionError(
                        message = message ?: "Got unwanted rejection: ${err.message ?: err}",
                        operator = "doesNotReject",
                        actual = err,
                        cause = err
                    )
                )
            }
        )

    fun doesNotReject(
        block: () -> KNodePromise<*>,
        message: String? = null
    ): KNodePromise<Unit> {
        val p = try {
            block()
        } catch (t: Throwable) {
            return KNodePromise.reject(
                KNodeAssertionError(
                    message = message ?: "Got unwanted exception: ${t.message ?: t}",
                    operator = "doesNotReject",
                    actual = t,
                    cause = t
                )
            )
        }
        return doesNotReject(p, message)
    }

    override fun match(value: String, regex: Regex, message: String?) {
        if (!regex.containsMatchIn(value)) {
            throw KNodeAssertionError(
                message = message ?: "The input did not match the regular expression ${regex.pattern}. Input: '$value'",
                operator = "match",
                actual = value,
                expected = regex.pattern
            )
        }
    }

    override fun doesNotMatch(value: String, regex: Regex, message: String?) {
        if (regex.containsMatchIn(value)) {
            throw KNodeAssertionError(
                message = message ?: "The input was expected to not match the regular expression ${regex.pattern}. Input: '$value'",
                operator = "doesNotMatch",
                actual = value,
                expected = regex.pattern
            )
        }
    }

    fun ifError(value: Any?) {
        if (value != null) {
            val detail = (value as? Throwable)?.let { it.message ?: it.toString() } ?: value.toString()
            throw KNodeAssertionError(
                message = "ifError got unwanted exception: $detail",
                operator = "ifError",
                actual = value,
                expected = null,
                cause = value as? Throwable
            )
        }
    }

    override fun fail(message: String?): Nothing {
        throw KNodeAssertionError(
            message = message ?: "Failed",
            operator = "fail"
        )
    }

    fun fail(
        actual: Any?,
        expected: Any?,
        message: String? = null,
        operator: String = "!="
    ): Nothing {
        throw KNodeAssertionError(
            message = message,
            operator = operator,
            actual = actual,
            expected = expected
        )
    }

    private fun captureThrowable(block: () -> Unit): Throwable? {
        return try {
            block()
            null
        } catch (t: Throwable) {
            t
        }
    }

    private fun isTruthy(value: Any?): Boolean = when (value) {
        null, Unit -> false
        is Boolean -> value
        is Byte -> value != 0.toByte()
        is Short -> value != 0.toShort()
        is Int -> value != 0
        is Long -> value != 0L
        is Float -> value != 0.0f && !value.isNaN()
        is Double -> value != 0.0 && !value.isNaN()
        is String -> value.isNotEmpty()
        else -> true
    }

    private fun isStrictEqual(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a is Double && b is Double) {
            return (a.isNaN() && b.isNaN()) || a.toRawBits() == b.toRawBits()
        }
        if (a is Float && b is Float) {
            return (a.isNaN() && b.isNaN()) || a.toRawBits() == b.toRawBits()
        }
        if (a === b) return true
        if (a::class != b::class) return false
        return when (a) {
            is String, is Boolean, is Char, is Byte, is Short, is Int, is Long,
            is UByte, is UShort, is UInt, is ULong -> a == b
            else -> false
        }
    }

    private fun isLooseEqual(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a === b) return true
        if (a is Double && a.isNaN()) return false
        if (b is Double && b.isNaN()) return false
        if (a is Float && a.isNaN()) return false
        if (b is Float && b.isNaN()) return false
        if (a is Number && b is Number) {
            if (a is Long && b is Long) return a == b
            if ((a is Int || a is Short || a is Byte) && (b is Int || b is Short || b is Byte)) {
                return a.toLong() == b.toLong()
            }
            return a.toDouble() == b.toDouble()
        }
        if (a is Number && b is String) {
            val parsed = b.trim().toDoubleOrNull() ?: return false
            return a.toDouble() == parsed
        }
        if (a is String && b is Number) {
            val parsed = a.trim().toDoubleOrNull() ?: return false
            return parsed == b.toDouble()
        }
        if (a is Boolean && b is Number) return (if (a) 1.0 else 0.0) == b.toDouble()
        if (a is Number && b is Boolean) return a.toDouble() == (if (b) 1.0 else 0.0)
        return a == b
    }
}
