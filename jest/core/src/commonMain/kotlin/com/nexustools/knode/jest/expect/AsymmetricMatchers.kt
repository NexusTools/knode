package com.nexustools.knode.jest.expect

import kotlin.math.abs
import kotlin.math.pow
import kotlin.reflect.KClass

/**
 * Factory helpers for Jest asymmetric matchers (`expect.any`, `expect.anything`,
 * `expect.arrayContaining`, `expect.objectContaining`, `expect.stringContaining`,
 * `expect.stringMatching`, `expect.closeTo`).
 */
object AsymmetricMatchers {
    private class PredicateAsymmetricMatcher(
        override val negated: Boolean,
        private val label: String,
        private val matcher: (Any?) -> Boolean
    ) : AsymmetricMatcher {
        override fun asymmetricMatch(other: Any?): Boolean = matcher(other) xor negated

        override fun describe(): String = if (negated) "not.$label" else label

        override fun toString(): String = describe()
    }

    fun any(kClass: KClass<*>): AsymmetricMatcher = createAny(kClass, negated = false)

    fun anything(): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = false,
        label = "Any<anything>"
    ) { other -> other != null && other !== UnsetMatcherValue }

    fun arrayContaining(expected: List<Any?>): AsymmetricMatcher =
        createArrayContaining(expected, negated = false)

    fun arrayContaining(vararg expected: Any?): AsymmetricMatcher =
        createArrayContaining(expected.toList(), negated = false)

    fun objectContaining(expected: Map<String, Any?>): AsymmetricMatcher =
        createObjectContaining(expected, negated = false)

    fun objectContaining(vararg expected: Pair<String, Any?>): AsymmetricMatcher =
        createObjectContaining(expected.toMap(), negated = false)

    fun stringContaining(expected: String): AsymmetricMatcher =
        createStringContaining(expected, negated = false)

    fun stringMatching(expected: Regex): AsymmetricMatcher =
        createStringMatching(expected, negated = false)

    fun stringMatching(expected: String): AsymmetricMatcher =
        createStringMatching(Regex(expected), negated = false)

    fun closeTo(expected: Double, digits: Int = 2): AsymmetricMatcher =
        createCloseTo(expected, digits, negated = false)

    internal fun createAny(kClass: KClass<*>, negated: Boolean): AsymmetricMatcher =
        PredicateAsymmetricMatcher(
            negated = negated,
            label = "Any<${kClass.simpleName ?: "Class"}>"
        ) { other -> other != null && kClass.isInstance(other) }

    internal fun createArrayContaining(
        expected: List<Any?>,
        negated: Boolean
    ): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = negated,
        label = "ArrayContaining($expected)"
    ) { other ->
        val actualList = extractList(other) ?: return@PredicateAsymmetricMatcher false
        expected.all { expItem ->
            actualList.any { actItem -> DeepEqualityEngine.isEqual(actItem, expItem) }
        }
    }

    internal fun createObjectContaining(
        expected: Map<String, Any?>,
        negated: Boolean
    ): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = negated,
        label = "ObjectContaining($expected)"
    ) { other ->
        if (other !is Map<*, *>) return@PredicateAsymmetricMatcher false
        expected.entries.all { (key, expVal) ->
            other.containsKey(key) && DeepEqualityEngine.isEqual(other[key], expVal)
        }
    }

    internal fun createStringContaining(
        expected: String,
        negated: Boolean
    ): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = negated,
        label = "StringContaining(\"$expected\")"
    ) { other -> other is String && other.contains(expected) }

    internal fun createStringMatching(
        expected: Regex,
        negated: Boolean
    ): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = negated,
        label = "StringMatching(/${expected.pattern}/)"
    ) { other -> other is String && expected.containsMatchIn(other) }

    internal fun createCloseTo(
        expected: Double,
        digits: Int,
        negated: Boolean
    ): AsymmetricMatcher = PredicateAsymmetricMatcher(
        negated = negated,
        label = "CloseTo($expected, digits=$digits)"
    ) { other ->
        if (other !is Number) return@PredicateAsymmetricMatcher false
        isCloseTo(other.toDouble(), expected, digits)
    }

    internal fun isCloseTo(actual: Double, expected: Double, digits: Int): Boolean {
        if (actual.isNaN() || expected.isNaN()) return false
        if (actual == Double.POSITIVE_INFINITY && expected == Double.POSITIVE_INFINITY) return true
        if (actual == Double.NEGATIVE_INFINITY && expected == Double.NEGATIVE_INFINITY) return true
        if (!actual.isFinite() || !expected.isFinite()) return false
        val tolerance = 10.0.pow(-digits) / 2.0
        return abs(expected - actual) < tolerance
    }

    private fun extractList(value: Any?): List<Any?>? = when (value) {
        is List<*> -> value
        is Iterable<*> -> value.toList()
        is Array<*> -> value.toList()
        is ByteArray -> value.map { it }
        is ShortArray -> value.map { it }
        is IntArray -> value.map { it }
        is LongArray -> value.map { it }
        is FloatArray -> value.map { it }
        is DoubleArray -> value.map { it }
        is BooleanArray -> value.map { it }
        is CharArray -> value.map { it }
        else -> null
    }
}
