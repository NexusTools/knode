package com.nexustools.knode.jest.expect

import com.nexustools.knode.jest.dsl.JestTestContext
import com.nexustools.knode.jest.mock.JestController
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.jest.snapshot.SnapshotSerializer
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.reflect.KClass

/**
 * Entry point factory (`expect`) creating [Expectation] assertions, managing custom matchers,
 * snapshot serializers, assertion count assertions, and asymmetric matchers.
 */
class ExpectFactory(
    internal val jestController: JestController? = null,
    internal val snapshotManagerProvider: () -> SnapshotManager? = { null },
    internal val contextProvider: () -> JestTestContext? = { JestTestContext.currentOrNull() },
    internal val colorsProvider: () -> Boolean = { true }
) {
    private val lock = KNodePlatformLock()
    private val customMatchers = linkedMapOf<String, CustomMatcher>()
    private val localSerializers = mutableListOf<SnapshotSerializer>()

    val not: NegatedAsymmetricMatchers = NegatedAsymmetricMatchers

    operator fun <T> invoke(actual: T): Expectation<T> = Expectation(
        actual = actual,
        factory = this,
        isNot = false
    )

    operator fun invoke(block: () -> Any?): Expectation<() -> Any?> = Expectation(
        actual = block,
        factory = this,
        isNot = false
    )

    fun <T> suspending(block: suspend () -> T): Expectation<Any?> = Expectation(
        actual = JestSuspendingThunk { block() },
        factory = this,
        isNot = false
    )

    fun assertions(expectedCount: Int) {
        val ctx = contextProvider()
            ?: error("expect.assertions($expectedCount) can only be called inside a running test")
        ctx.assertions(expectedCount)
    }

    fun hasAssertions() {
        val ctx = contextProvider()
            ?: error("expect.hasAssertions() can only be called inside a running test")
        ctx.hasAssertions()
    }

    fun extend(matchers: Map<String, CustomMatcher>) {
        lock.withLock {
            customMatchers.putAll(matchers)
        }
    }

    fun extend(name: String, matcher: CustomMatcher) {
        lock.withLock {
            customMatchers[name] = matcher
        }
    }

    fun addSnapshotSerializer(serializer: SnapshotSerializer) {
        val mgr = snapshotManagerProvider()
        if (mgr != null) {
            mgr.addSerializer(serializer)
        } else {
            lock.withLock {
                localSerializers.add(serializer)
            }
        }
    }

    fun any(kClass: KClass<*>): AsymmetricMatcher = AsymmetricMatchers.any(kClass)

    fun anything(): AsymmetricMatcher = AsymmetricMatchers.anything()

    fun arrayContaining(expected: List<Any?>): AsymmetricMatcher =
        AsymmetricMatchers.arrayContaining(expected)

    fun arrayContaining(vararg expected: Any?): AsymmetricMatcher =
        AsymmetricMatchers.arrayContaining(*expected)

    fun objectContaining(expected: Map<String, Any?>): AsymmetricMatcher =
        AsymmetricMatchers.objectContaining(expected)

    fun objectContaining(vararg expected: Pair<String, Any?>): AsymmetricMatcher =
        AsymmetricMatchers.objectContaining(*expected)

    fun stringContaining(expected: String): AsymmetricMatcher =
        AsymmetricMatchers.stringContaining(expected)

    fun stringMatching(expected: Regex): AsymmetricMatcher =
        AsymmetricMatchers.stringMatching(expected)

    fun stringMatching(expected: String): AsymmetricMatcher =
        AsymmetricMatchers.stringMatching(expected)

    fun closeTo(expected: Double, digits: Int = 2): AsymmetricMatcher =
        AsymmetricMatchers.closeTo(expected, digits)

    fun closeTo(expected: Float, digits: Int = 2): AsymmetricMatcher =
        AsymmetricMatchers.closeTo(expected.toDouble(), digits)

    internal fun findCustomMatcher(name: String): CustomMatcher? = lock.withLock {
        customMatchers[name]
    }

    internal fun snapshotSerializers(): List<SnapshotSerializer> = lock.withLock {
        localSerializers.toList()
    }

    internal fun recordAssertion() {
        contextProvider()?.recordAssertion()
    }
}
