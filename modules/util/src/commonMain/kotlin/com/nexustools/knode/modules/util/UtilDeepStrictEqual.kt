package com.nexustools.knode.modules.util

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException

/**
 * Recursive deep equality engine implementing Node.js `util.isDeepStrictEqual` (`SameValue`
 * semantics for `NaN`/`-0.0`, container & typed buffer structural equality, and cycle safety)
 * as well as loose `isDeepEqual`.
 */
object UtilDeepStrictEqual {
    fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        deepEqualInternal(val1, val2, strict = true, seen = mutableListOf())

    fun isDeepEqual(val1: Any?, val2: Any?): Boolean =
        deepEqualInternal(val1, val2, strict = false, seen = mutableListOf())

    private fun deepEqualInternal(
        a: Any?,
        b: Any?,
        strict: Boolean,
        seen: MutableList<Pair<Any, Any>>
    ): Boolean {
        if (a == null || b == null) return a == null && b == null

        if (a is Double && b is Double) {
            return if (strict) sameDouble(a, b) else sameLooseNumber(a, b)
        }
        if (a is Float && b is Float) {
            return if (strict) sameFloat(a, b) else sameLooseNumber(a.toDouble(), b.toDouble())
        }
        if (!strict && a is Number && b is Number) {
            return compareLooseNumbers(a, b)
        }

        if (a === b) return true

        if (strict && a::class != b::class) {
            // Allow compatible Map/List/Set implementations while keeping distinct primitive/value types distinct.
            val bothMaps = a is Map<*, *> && b is Map<*, *>
            val bothLists = a is List<*> && b is List<*>
            val bothSets = a is Set<*> && b is Set<*>
            if (!bothMaps && !bothLists && !bothSets) {
                return false
            }
        }

        if (a is String || a is Boolean || a is Char || a is Number) {
            return if (strict) a == b else loosePrimitiveEqual(a, b)
        }

        if (!strict && (b is String || b is Boolean || b is Char || b is Number)) {
            return loosePrimitiveEqual(a, b)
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
                val eq = if (strict) sameFloat(a[i], b[i]) else sameLooseNumber(a[i].toDouble(), b[i].toDouble())
                if (!eq) return false
            }
            return true
        }
        if (a is DoubleArray && b is DoubleArray) {
            if (a.size != b.size) return false
            for (i in a.indices) {
                val eq = if (strict) sameDouble(a[i], b[i]) else sameLooseNumber(a[i], b[i])
                if (!eq) return false
            }
            return true
        }

        if (a is Throwable && b is Throwable) {
            if (strict && a::class != b::class) return false
            if (a.message != b.message) return false
            if (a is KNodeException && b is KNodeException && a.code != b.code) return false
            return deepEqualInternal(a.cause, b.cause, strict, seen)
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
                    deepEqualInternal(a.first, b.first, strict, seen) &&
                        deepEqualInternal(a.second, b.second, strict, seen)
                a is Triple<*, *, *> && b is Triple<*, *, *> ->
                    deepEqualInternal(a.first, b.first, strict, seen) &&
                        deepEqualInternal(a.second, b.second, strict, seen) &&
                        deepEqualInternal(a.third, b.third, strict, seen)
                a is Array<*> && b is Array<*> -> {
                    if (a.size != b.size) return false
                    for (i in a.indices) {
                        if (!deepEqualInternal(a[i], b[i], strict, seen)) return false
                    }
                    true
                }
                a is List<*> && b is List<*> -> {
                    if (a.size != b.size) return false
                    for (i in a.indices) {
                        if (!deepEqualInternal(a[i], b[i], strict, seen)) return false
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
                if (!matched[j] && deepEqualInternal(itemA, bList[j], strict, seen)) {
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
        if (a.size != b.size) return false
        val bEntries = b.entries.toList()
        val matched = BooleanArray(bEntries.size)
        for ((keyA, valA) in a) {
            var found = false
            for (j in bEntries.indices) {
                if (matched[j]) continue
                val (keyB, valB) = bEntries[j]
                if (deepEqualInternal(keyA, keyB, strict, seen) &&
                    deepEqualInternal(valA, valB, strict, seen)
                ) {
                    matched[j] = true
                    found = true
                    break
                }
            }
            if (!found) return false
        }
        return true
    }

    private fun sameDouble(a: Double, b: Double): Boolean {
        if (a.isNaN() && b.isNaN()) return true
        return a.toRawBits() == b.toRawBits()
    }

    private fun sameFloat(a: Float, b: Float): Boolean {
        if (a.isNaN() && b.isNaN()) return true
        return a.toRawBits() == b.toRawBits()
    }

    private fun sameLooseNumber(a: Double, b: Double): Boolean =
        if (a.isNaN() && b.isNaN()) false else a == b

    private fun compareLooseNumbers(a: Number, b: Number): Boolean {
        if (a is Long && b is Long) return a == b
        if ((a is Int || a is Short || a is Byte) && (b is Int || b is Short || b is Byte)) {
            return a.toLong() == b.toLong()
        }
        val da = a.toDouble()
        val db = b.toDouble()
        if (da.isNaN() || db.isNaN()) return false
        return da == db
    }

    private fun loosePrimitiveEqual(a: Any, b: Any): Boolean {
        if (a == b) return true
        if (a is Number && b is Number) return compareLooseNumbers(a, b)
        if (a is Number && b is String) {
            val parsed = parseLooseNumericString(b) ?: return false
            return a.toDouble() == parsed
        }
        if (a is String && b is Number) {
            val parsed = parseLooseNumericString(a) ?: return false
            return parsed == b.toDouble()
        }
        if (a is Boolean && b is Number) {
            return (if (a) 1.0 else 0.0) == b.toDouble()
        }
        if (a is Number && b is Boolean) {
            return a.toDouble() == (if (b) 1.0 else 0.0)
        }
        if (a is Boolean && b is String) {
            return (if (a) 1.0 else 0.0) == parseLooseNumericString(b)
        }
        if (a is String && b is Boolean) {
            return parseLooseNumericString(a) == (if (b) 1.0 else 0.0)
        }
        return false
    }

    private fun parseLooseNumericString(value: String): Double? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return 0.0
        return trimmed.toDoubleOrNull()
    }
}
