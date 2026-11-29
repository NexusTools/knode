package com.nexustools.knode.jest.expect

import com.nexustools.knode.jest.snapshot.PrettyFormat
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.Deferred
import kotlin.reflect.KClass

/**
 * Asynchronous expectation returned by `expect(target).resolves` and `expect(target).rejects`,
 * supporting [KNodePromise], Kotlin [Deferred], thunk functions returning async results,
 * and `suspend () -> Any?` lambdas.
 */
class SuspendExpectation internal constructor(
    private val target: Any?,
    private val expectRejection: Boolean,
    private val factory: ExpectFactory,
    val isNot: Boolean = false
) {
    val not: SuspendExpectation
        get() = SuspendExpectation(
            target = target,
            expectRejection = expectRejection,
            factory = factory,
            isNot = !isNot
        )

    suspend fun toBe(expected: Any?) = resolveToExpectation().toBe(expected)

    suspend fun toEqual(expected: Any?) = resolveToExpectation().toEqual(expected)

    suspend fun toStrictEqual(expected: Any?) = resolveToExpectation().toStrictEqual(expected)

    suspend fun toBeNull() = resolveToExpectation().toBeNull()

    suspend fun toBeNotNull() = resolveToExpectation().toBeNotNull()

    suspend fun toBeDefined() = resolveToExpectation().toBeDefined()

    suspend fun toBeUndefined() = resolveToExpectation().toBeUndefined()

    suspend fun toBeTruthy() = resolveToExpectation().toBeTruthy()

    suspend fun toBeFalsy() = resolveToExpectation().toBeFalsy()

    suspend fun toBeNaN() = resolveToExpectation().toBeNaN()

    suspend fun toBeGreaterThan(expected: Number) = resolveToExpectation().toBeGreaterThan(expected)

    suspend fun toBeGreaterThanOrEqual(expected: Number) = resolveToExpectation().toBeGreaterThanOrEqual(expected)

    suspend fun toBeLessThan(expected: Number) = resolveToExpectation().toBeLessThan(expected)

    suspend fun toBeLessThanOrEqual(expected: Number) = resolveToExpectation().toBeLessThanOrEqual(expected)

    suspend fun toBeCloseTo(expected: Number, numDigits: Int = 2) =
        resolveToExpectation().toBeCloseTo(expected, numDigits)

    suspend fun toMatch(pattern: Regex) = resolveToExpectation().toMatch(pattern)

    suspend fun toMatch(pattern: String) = resolveToExpectation().toMatch(pattern)

    suspend fun toContain(item: Any?) = resolveToExpectation().toContain(item)

    suspend fun toContainEqual(expected: Any?) = resolveToExpectation().toContainEqual(expected)

    suspend fun toHaveLength(expected: Int) = resolveToExpectation().toHaveLength(expected)

    suspend fun toHaveProperty(keyPath: String, expectedValue: Any? = UnsetMatcherValue) =
        resolveToExpectation().toHaveProperty(keyPath, expectedValue)

    suspend fun toHaveProperty(keyPath: List<String>, expectedValue: Any? = UnsetMatcherValue) =
        resolveToExpectation().toHaveProperty(keyPath, expectedValue)

    suspend fun toMatchObject(subset: Map<String, Any?>) = resolveToExpectation().toMatchObject(subset)

    suspend fun toMatchObject(subset: Any) = resolveToExpectation().toMatchObject(subset)

    suspend fun toBeInstanceOf(expectedClass: KClass<*>) =
        resolveToExpectation().toBeInstanceOf(expectedClass)

    suspend fun toThrow() = resolveToExpectation().toThrow()

    suspend fun toThrow(expectedMessage: String) = resolveToExpectation().toThrow(expectedMessage)

    suspend fun toThrow(expectedPattern: Regex) = resolveToExpectation().toThrow(expectedPattern)

    suspend fun toThrow(expectedClass: KClass<out Throwable>) =
        resolveToExpectation().toThrow(expectedClass)

    suspend fun toThrow(expectedError: Throwable) = resolveToExpectation().toThrow(expectedError)

    suspend fun toThrow(matcher: AsymmetricMatcher) = resolveToExpectation().toThrow(matcher)

    suspend fun toMatchSnapshot(hint: String? = null) = resolveToExpectation().toMatchSnapshot(hint)

    suspend fun toMatchInlineSnapshot(inlineSnapshot: String? = null) =
        resolveToExpectation().toMatchInlineSnapshot(inlineSnapshot)

    suspend fun toThrowErrorMatchingSnapshot(hint: String? = null) =
        resolveToExpectation().toThrowErrorMatchingSnapshot(hint)

    suspend fun toThrowErrorMatchingInlineSnapshot(inlineSnapshot: String? = null) =
        resolveToExpectation().toThrowErrorMatchingInlineSnapshot(inlineSnapshot)

    suspend fun toMatchCustom(name: String, vararg expected: Any?) =
        resolveToExpectation().toMatchCustom(name, *expected)

    private suspend fun resolveToExpectation(): Expectation<Any?> {
        var resolvedValue: Any? = null
        var rejectedError: Throwable? = null
        try {
            resolvedValue = awaitTarget(target)
        } catch (t: Throwable) {
            rejectedError = t
        }
        return if (expectRejection) {
            val err = rejectedError ?: run {
                factory.recordAssertion()
                throw AssertionFailureError(
                    message = "Expected promise/async call to reject, but it resolved to ${PrettyFormat.formatCompact(resolvedValue)}",
                    matcherName = "rejects",
                    expected = "<rejected>",
                    actual = resolvedValue,
                    isNot = isNot
                )
            }
            Expectation(actual = err, factory = factory, isNot = isNot)
        } else {
            val err = rejectedError
            if (err != null) {
                factory.recordAssertion()
                throw AssertionFailureError(
                    message = "Expected promise/async call to resolve, but it rejected with ${err::class.simpleName ?: "Throwable"}: ${err.message ?: err}",
                    matcherName = "resolves",
                    expected = "<resolved>",
                    actual = err,
                    isNot = isNot,
                    cause = err
                )
            }
            Expectation(actual = resolvedValue, factory = factory, isNot = isNot)
        }
    }

    private suspend fun awaitTarget(candidate: Any?): Any? {
        var current = candidate
        while (true) {
            when (current) {
                is KNodePromise<*> -> current = current.await()
                is Deferred<*> -> current = current.await()
                is JestSuspendingThunk -> current = current.block()
                is Function0<*> -> current = current.invoke()
                else -> return current
            }
        }
    }
}
