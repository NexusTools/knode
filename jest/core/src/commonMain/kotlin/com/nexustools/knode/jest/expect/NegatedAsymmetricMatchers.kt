package com.nexustools.knode.jest.expect

import kotlin.reflect.KClass

/**
 * Negated asymmetric matchers exposed via `expect.not.*`.
 */
object NegatedAsymmetricMatchers {
    fun any(kClass: KClass<*>): AsymmetricMatcher =
        AsymmetricMatchers.createAny(kClass, negated = true)

    fun arrayContaining(expected: List<Any?>): AsymmetricMatcher =
        AsymmetricMatchers.createArrayContaining(expected, negated = true)

    fun arrayContaining(vararg expected: Any?): AsymmetricMatcher =
        AsymmetricMatchers.createArrayContaining(expected.toList(), negated = true)

    fun objectContaining(expected: Map<String, Any?>): AsymmetricMatcher =
        AsymmetricMatchers.createObjectContaining(expected, negated = true)

    fun objectContaining(vararg expected: Pair<String, Any?>): AsymmetricMatcher =
        AsymmetricMatchers.createObjectContaining(expected.toMap(), negated = true)

    fun stringContaining(expected: String): AsymmetricMatcher =
        AsymmetricMatchers.createStringContaining(expected, negated = true)

    fun stringMatching(expected: Regex): AsymmetricMatcher =
        AsymmetricMatchers.createStringMatching(expected, negated = true)

    fun stringMatching(expected: String): AsymmetricMatcher =
        AsymmetricMatchers.createStringMatching(Regex(expected), negated = true)

    fun closeTo(expected: Double, digits: Int = 2): AsymmetricMatcher =
        AsymmetricMatchers.createCloseTo(expected, digits, negated = true)
}
