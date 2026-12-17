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
        null, Unit -> false
        is Boolean -> value
        is Number -> {
            val d = value.toDouble()
            d != 0.0 && !d.isNaN()
        }
        is String -> value.isNotEmpty()
        else -> true
    }

    private fun looseEquals(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a === b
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
        if (a is Boolean && b is String) {
            val parsed = b.trim().toDoubleOrNull() ?: return false
            return (if (a) 1.0 else 0.0) == parsed
        }
        if (a is String && b is Boolean) {
            val parsed = a.trim().toDoubleOrNull() ?: return false
            return parsed == (if (b) 1.0 else 0.0)
        }
        if (a === b) return true
        return a == b
    }

    private fun sameValue(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a === b
        if (a is Double && b is Double) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0 && b == 0.0) return (1.0 / a) == (1.0 / b)
            return a == b
        }
        if (a is Float && b is Float) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0f && b == 0.0f) return (1.0f / a) == (1.0f / b)
            return a == b
        }
        if (a === b) return true
        return a == b
    }

    private fun deepEquals(
        a: Any?,
        b: Any?,
        seen: MutableList<Pair<Any, Any>> = mutableListOf()
    ): Boolean {
        if (a == null || b == null) return a === b
        if ((a is Double && b is Double) || (a is Float && b is Float)) {
            return sameValue(a, b)
        }
        if (a === b) return true
        if (a is KNodeBuffer && b is KNodeBuffer) return a.compare(b) == 0
        if (a is ByteArray && b is ByteArray) return a.contentEquals(b)
        if (a is IntArray && b is IntArray) return a.contentEquals(b)
        if (a is LongArray && b is LongArray) return a.contentEquals(b)
        if (a is FloatArray && b is FloatArray) {
            return a.size == b.size && a.indices.all { i -> sameValue(a[i], b[i]) }
        }
        if (a is DoubleArray && b is DoubleArray) {
            return a.size == b.size && a.indices.all { i -> sameValue(a[i], b[i]) }
        }
        if (a is BooleanArray && b is BooleanArray) return a.contentEquals(b)

        for ((x, y) in seen) {
            if ((x === a && y === b) || (x === b && y === a)) return true
        }
        seen.add(a to b)
        try {
            return when {
                a is Array<*> && b is Array<*> -> {
                    a.size == b.size && a.indices.all { i -> deepEquals(a[i], b[i], seen) }
                }
                a is List<*> && b is List<*> -> {
                    a.size == b.size && a.indices.all { i -> deepEquals(a[i], b[i], seen) }
                }
                a is Set<*> && b is Set<*> -> {
                    a.size == b.size && a.all { itemA -> b.any { itemB -> deepEquals(itemA, itemB, seen) } }
                }
                a is Map<*, *> && b is Map<*, *> -> {
                    a.size == b.size && a.entries.all { (k, v) ->
                        b.containsKey(k) && deepEquals(v, b[k], seen)
                    }
                }
                else -> sameValue(a, b)
            }
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }
}
