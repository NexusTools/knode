package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.promise.KNodePromise

/**
 * Browser implementation of `node:assert` throwing [KNodeAssertionError].
 */
object WebAssertModule : KNodeAssertModule {
    override fun ok(value: Any?, message: String?) {
        if (!isTruthy(value)) {
            throw KNodeAssertionError(
                message = message ?: "The expression evaluated to a falsy value: $value",
                operator = "==",
                actual = value,
                expected = true,
                generatedMessage = message == null
            )
        }
    }

    override fun equal(actual: Any?, expected: Any?, message: String?) {
        if (!looseEquals(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "==",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun notEqual(actual: Any?, expected: Any?, message: String?) {
        if (looseEquals(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "!=",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun strictEqual(actual: Any?, expected: Any?, message: String?) {
        if (!sameValue(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "===",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (sameValue(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "!==",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (!deepEquals(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "deepStrictEqual",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        if (deepEquals(actual, expected)) {
            throw KNodeAssertionError(
                message = message,
                operator = "notDeepStrictEqual",
                actual = actual,
                expected = expected,
                generatedMessage = message == null
            )
        }
    }

    override fun throws(block: () -> Unit, message: String?): Throwable {
        try {
            block()
        } catch (t: Throwable) {
            return t
        }
        throw KNodeAssertionError(
            message = message ?: "Missing expected exception.",
            operator = "throws",
            generatedMessage = message == null
        )
    }

    override fun doesNotThrow(block: () -> Unit, message: String?) {
        try {
            block()
        } catch (t: Throwable) {
            throw KNodeAssertionError(
                message = message ?: "Got unwanted exception: ${t.message}",
                operator = "doesNotThrow",
                actual = t,
                generatedMessage = message == null,
                cause = t
            )
        }
    }

    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> =
        promise.then(
            onFulfilled = {
                throw KNodeAssertionError(
                    message = message ?: "Missing expected rejection.",
                    operator = "rejects",
                    generatedMessage = message == null
                )
            },
            onRejected = { error -> error }
        )

    override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> =
        promise.then(
            onFulfilled = { Unit },
            onRejected = { error ->
                throw KNodeAssertionError(
                    message = message ?: "Got unwanted rejection: ${error.message}",
                    operator = "doesNotReject",
                    actual = error,
                    generatedMessage = message == null,
                    cause = error
                )
            }
        )

    override fun match(value: String, regex: Regex, message: String?) {
        if (!regex.containsMatchIn(value)) {
            throw KNodeAssertionError(
                message = message ?: "The input did not match the regular expression /${regex.pattern}/.",
                operator = "match",
                actual = value,
                expected = regex.pattern,
                generatedMessage = message == null
            )
        }
    }

    override fun doesNotMatch(value: String, regex: Regex, message: String?) {
        if (regex.containsMatchIn(value)) {
            throw KNodeAssertionError(
                message = message ?: "The input was expected to not match the regular expression /${regex.pattern}/.",
                operator = "doesNotMatch",
                actual = value,
                expected = regex.pattern,
                generatedMessage = message == null
            )
        }
    }

    override fun fail(message: String?): Nothing {
        throw KNodeAssertionError(
            message = message ?: "Failed",
            operator = "fail",
            generatedMessage = message == null
        )
    }

    private fun isTruthy(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> {
            val d = value.toDouble()
            d != 0.0 && !d.isNaN()
        }
        is String -> value.isNotEmpty()
        else -> true
    }

    private fun looseEquals(a: Any?, b: Any?): Boolean {
        if (sameValue(a, b)) return true
        if (a == null || b == null) return false
        if (a is Number && b is Number) {
            return a.toDouble() == b.toDouble()
        }
        return a == b
    }

    private fun sameValue(a: Any?, b: Any?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        if (a is Double && b is Double) {
            if (a.isNaN() && b.isNaN()) return true
            return a.toBits() == b.toBits()
        }
        if (a is Float && b is Float) {
            if (a.isNaN() && b.isNaN()) return true
            return a.toBits() == b.toBits()
        }
        return a == b
    }

    private fun deepEquals(a: Any?, b: Any?): Boolean {
        if (sameValue(a, b)) return true
        if (a == null || b == null) return false
        return when {
            a is KNodeBuffer && b is KNodeBuffer -> a.toByteArray().contentEquals(b.toByteArray())
            a is ByteArray && b is ByteArray -> a.contentEquals(b)
            a is IntArray && b is IntArray -> a.contentEquals(b)
            a is LongArray && b is LongArray -> a.contentEquals(b)
            a is FloatArray && b is FloatArray -> {
                a.size == b.size && a.indices.all { i -> sameValue(a[i], b[i]) }
            }
            a is DoubleArray && b is DoubleArray -> {
                a.size == b.size && a.indices.all { i -> sameValue(a[i], b[i]) }
            }
            a is BooleanArray && b is BooleanArray -> a.contentEquals(b)
            a is Array<*> && b is Array<*> -> {
                a.size == b.size && a.indices.all { i -> deepEquals(a[i], b[i]) }
            }
            a is List<*> && b is List<*> -> {
                a.size == b.size && a.indices.all { i -> deepEquals(a[i], b[i]) }
            }
            a is Set<*> && b is Set<*> -> {
                a.size == b.size && a.all { itemA -> b.any { itemB -> deepEquals(itemA, itemB) } }
            }
            a is Map<*, *> && b is Map<*, *> -> {
                a.size == b.size && a.entries.all { (k, v) ->
                    b.containsKey(k) && deepEquals(v, b[k])
                }
            }
            else -> sameValue(a, b)
        }
    }
}
