package com.nexustools.knode.jest.expect

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.runner.JestPlatformRuntime

/**
 * Structural deep equality and subset matching engine supporting asymmetric matchers,
 * `Object.is` number rules (`NaN`, `-0`), buffers, typed arrays, and cyclic references.
 */
object DeepEqualityEngine {
    fun isObjectIs(actual: Any?, expected: Any?): Boolean =
        JestPlatformRuntime.isIdentityEqual(actual, expected)

    fun isEqual(actual: Any?, expected: Any?, strict: Boolean = false): Boolean =
        deepEqual(actual, expected, strict, mutableListOf())

    fun matchObject(actual: Any?, subset: Any?): Boolean =
        matchObjectInternal(actual, subset, mutableListOf())

    private fun deepEqual(
        a: Any?,
        b: Any?,
        strict: Boolean,
        seen: MutableList<Pair<Any, Any>>
    ): Boolean {
        if (b is AsymmetricMatcher) {
            return b.asymmetricMatch(a)
        }
        if (a is AsymmetricMatcher) {
            return a.asymmetricMatch(b)
        }
        if (a === UnsetMatcherValue || b === UnsetMatcherValue) {
            return a === b
        }
        if (a == null || b == null) {
            return a == null && b == null
        }
        if (a is Double && b is Double) {
            return sameDouble(a, b)
        }
        if (a is Float && b is Float) {
            return sameFloat(a, b)
        }
        if (a === b) return true

        if (a is String || a is Boolean || a is Char || a is Number) {
            return a == b
        }
        if (b is String || b is Boolean || b is Char || b is Number) {
            return false
        }

        if (a is Regex && b is Regex) {
            return a.pattern == b.pattern && a.options == b.options
        }
        if (a is KNodeBuffer && b is KNodeBuffer) {
            return a.compare(b) == 0
        }
        if (a is ByteArray && b is ByteArray) return a.contentEquals(b)
        if (a is ShortArray && b is ShortArray) return a.contentEquals(b)
        if (a is IntArray && b is IntArray) return a.contentEquals(b)
        if (a is LongArray && b is LongArray) return a.contentEquals(b)
        if (a is BooleanArray && b is BooleanArray) return a.contentEquals(b)
        if (a is CharArray && b is CharArray) return a.contentEquals(b)
        if (a is FloatArray && b is FloatArray) {
            if (a.size != b.size) return false
            for (i in a.indices) {
                if (!sameFloat(a[i], b[i])) return false
            }
            return true
        }
        if (a is DoubleArray && b is DoubleArray) {
            if (a.size != b.size) return false
            for (i in a.indices) {
                if (!sameDouble(a[i], b[i])) return false
            }
            return true
        }

        if (a is Throwable && b is Throwable) {
            if (strict && a::class != b::class) return false
            if (a.message != b.message) return false
            return deepEqual(a.cause, b.cause, strict, seen)
        }

        if (strict && a::class != b::class) {
            val bothLists = a is List<*> && b is List<*>
            val bothMaps = a is Map<*, *> && b is Map<*, *>
            val bothSets = a is Set<*> && b is Set<*>
            if (!bothLists && !bothMaps && !bothSets) {
                return false
            }
        }

        for ((x, y) in seen) {
            if ((x === a && y === b) || (x === b && y === a)) {
                return true
            }
        }
        seen.add(a to b)
        try {
            return when {
                a is Pair<*, *> && b is Pair<*, *> ->
                    deepEqual(a.first, b.first, strict, seen) &&
                        deepEqual(a.second, b.second, strict, seen)
                a is Triple<*, *, *> && b is Triple<*, *, *> ->
                    deepEqual(a.first, b.first, strict, seen) &&
                        deepEqual(a.second, b.second, strict, seen) &&
                        deepEqual(a.third, b.third, strict, seen)
                a is Array<*> && b is Array<*> -> {
                    if (a.size != b.size) return false
                    for (i in a.indices) {
                        if (!deepEqual(a[i], b[i], strict, seen)) return false
                    }
                    true
                }
                a is List<*> && b is List<*> -> {
                    if (a.size != b.size) return false
                    for (i in a.indices) {
                        if (!deepEqual(a[i], b[i], strict, seen)) return false
                    }
                    true
                }
                a is Set<*> && b is Set<*> -> setsEqual(a, b, strict, seen)
                a is Map<*, *> && b is Map<*, *> -> mapsEqual(a, b, strict, seen)
                else -> a == b
            }
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun setsEqual(
        a: Set<*>,
        b: Set<*>,
        strict: Boolean,
        seen: MutableList<Pair<Any, Any>>
    ): Boolean {
        if (a.size != b.size) return false
        val bList = b.toList()
        val matched = BooleanArray(bList.size)
        for (itemA in a) {
            var found = false
            for (j in bList.indices) {
                if (!matched[j] && deepEqual(itemA, bList[j], strict, seen)) {
                    matched[j] = true
                    found = true
                    break
                }
            }
            if (!found) return false
        }
        return true
    }

    private fun mapsEqual(
        a: Map<*, *>,
        b: Map<*, *>,
        strict: Boolean,
        seen: MutableList<Pair<Any, Any>>
    ): Boolean {
        val entriesA = if (strict) a.entries.toList() else a.entries.filter { it.value !== UnsetMatcherValue }
        val entriesB = if (strict) b.entries.toList() else b.entries.filter { it.value !== UnsetMatcherValue }
        if (entriesA.size != entriesB.size) return false
        val matched = BooleanArray(entriesB.size)
        for ((keyA, valA) in entriesA) {
            var found = false
            for (j in entriesB.indices) {
                if (matched[j]) continue
                val (keyB, valB) = entriesB[j]
                if (deepEqual(keyA, keyB, strict, seen) && deepEqual(valA, valB, strict, seen)) {
                    matched[j] = true
                    found = true
                    break
                }
            }
            if (!found) return false
        }
        return true
    }

    private fun matchObjectInternal(
        actual: Any?,
        subset: Any?,
        seen: MutableList<Pair<Any, Any>>
    ): Boolean {
        if (subset is AsymmetricMatcher) {
            return subset.asymmetricMatch(actual)
        }
        if (actual == null || subset == null) {
            return actual == null && subset == null
        }
        if (actual === subset) return true
        for ((x, y) in seen) {
            if (x === actual && y === subset) return true
        }
        seen.add(actual to subset)
        try {
            return when {
                actual is Map<*, *> && subset is Map<*, *> -> {
                    for ((key, subVal) in subset) {
                        if (!actual.containsKey(key)) return false
                        if (!matchObjectInternal(actual[key], subVal, seen)) return false
                    }
                    true
                }
                actual is List<*> && subset is List<*> -> {
                    if (actual.size != subset.size) return false
                    for (i in actual.indices) {
                        if (!matchObjectInternal(actual[i], subset[i], seen)) return false
                    }
                    true
                }
                actual is Array<*> && subset is Array<*> -> {
                    if (actual.size != subset.size) return false
                    for (i in actual.indices) {
                        if (!matchObjectInternal(actual[i], subset[i], seen)) return false
                    }
                    true
                }
                else -> deepEqual(actual, subset, strict = false, seen = seen)
            }
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun sameDouble(a: Double, b: Double): Boolean {
        if (a.isNaN() && b.isNaN()) return true
        if (a == 0.0 && b == 0.0) return (1.0 / a) == (1.0 / b)
        return a == b
    }

    private fun sameFloat(a: Float, b: Float): Boolean {
        if (a.isNaN() && b.isNaN()) return true
        if (a == 0.0f && b == 0.0f) return (1.0f / a) == (1.0f / b)
        return a == b
    }
}
