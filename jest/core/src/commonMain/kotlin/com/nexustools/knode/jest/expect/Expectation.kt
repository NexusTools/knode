package com.nexustools.knode.jest.expect

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestTestContext
import com.nexustools.knode.jest.mock.HasMockState
import com.nexustools.knode.jest.mock.MockCallResult
import com.nexustools.knode.jest.mock.MockFunctionState
import com.nexustools.knode.jest.snapshot.PrettyFormat
import com.nexustools.knode.jest.snapshot.SnapshotManager
import kotlin.reflect.KClass

/**
 * Full Jest `expect(actual)` assertion matcher API supporting equality, truthiness, numeric,
 * regex/string, collection/object property, exception, mock/spy, snapshot, custom matchers,
 * `.not`, `.resolves`, and `.rejects`.
 */
open class Expectation<T> internal constructor(
    val actual: T,
    internal val factory: ExpectFactory,
    val isNot: Boolean = false
) {
    val not: Expectation<T>
        get() = Expectation(actual = actual, factory = factory, isNot = !isNot)

    val resolves: SuspendExpectation
        get() = SuspendExpectation(
            target = actual,
            expectRejection = false,
            factory = factory,
            isNot = isNot
        )

    val rejects: SuspendExpectation
        get() = SuspendExpectation(
            target = actual,
            expectRejection = true,
            factory = factory,
            isNot = isNot
        )

    fun toBe(expected: Any?) {
        factory.recordAssertion()
        val passed = DeepEqualityEngine.isObjectIs(actual, expected)
        assertOutcome(passed, "toBe", expected, actual)
    }

    fun toEqual(expected: Any?) {
        factory.recordAssertion()
        val passed = DeepEqualityEngine.isEqual(actual, expected, strict = false)
        assertOutcome(passed, "toEqual", expected, actual)
    }

    fun toStrictEqual(expected: Any?) {
        factory.recordAssertion()
        val passed = DeepEqualityEngine.isEqual(actual, expected, strict = true)
        assertOutcome(passed, "toStrictEqual", expected, actual)
    }

    fun toBeNull() {
        factory.recordAssertion()
        val passed = actual == null
        assertOutcome(passed, "toBeNull", null, actual)
    }

    fun toBeNotNull() {
        factory.recordAssertion()
        val passed = actual != null && actual !== UnsetMatcherValue
        assertOutcome(passed, "toBeNotNull", "non-null", actual)
    }

    fun toBeDefined() {
        factory.recordAssertion()
        val passed = actual != null && actual !== UnsetMatcherValue
        assertOutcome(passed, "toBeDefined", "defined", actual)
    }

    fun toBeUndefined() {
        factory.recordAssertion()
        val passed = actual == null || actual === UnsetMatcherValue
        assertOutcome(passed, "toBeUndefined", UnsetMatcherValue, actual)
    }

    fun toBeTruthy() {
        factory.recordAssertion()
        val passed = isTruthy(actual)
        assertOutcome(passed, "toBeTruthy", true, actual)
    }

    fun toBeFalsy() {
        factory.recordAssertion()
        val passed = !isTruthy(actual)
        assertOutcome(passed, "toBeFalsy", false, actual)
    }

    fun toBeNaN() {
        factory.recordAssertion()
        val passed = (actual is Double && actual.isNaN()) || (actual is Float && actual.isNaN())
        assertOutcome(passed, "toBeNaN", Double.NaN, actual)
    }

    fun toBeGreaterThan(expected: Number) {
        factory.recordAssertion()
        val cmp = compareNumbers(actual, expected, "toBeGreaterThan")
        assertOutcome(cmp > 0, "toBeGreaterThan", expected, actual)
    }

    fun toBeGreaterThanOrEqual(expected: Number) {
        factory.recordAssertion()
        val cmp = compareNumbers(actual, expected, "toBeGreaterThanOrEqual")
        assertOutcome(cmp >= 0, "toBeGreaterThanOrEqual", expected, actual)
    }

    fun toBeLessThan(expected: Number) {
        factory.recordAssertion()
        val cmp = compareNumbers(actual, expected, "toBeLessThan")
        assertOutcome(cmp < 0, "toBeLessThan", expected, actual)
    }

    fun toBeLessThanOrEqual(expected: Number) {
        factory.recordAssertion()
        val cmp = compareNumbers(actual, expected, "toBeLessThanOrEqual")
        assertOutcome(cmp <= 0, "toBeLessThanOrEqual", expected, actual)
    }

    fun toBeCloseTo(expected: Number, numDigits: Int = 2) {
        factory.recordAssertion()
        val num = actual as? Number
            ?: throw AssertionFailureError(
                message = "Expected received value to be a Number for toBeCloseTo, got ${PrettyFormat.formatCompact(actual)}",
                matcherName = "toBeCloseTo",
                expected = expected,
                actual = actual,
                isNot = isNot
            )
        val passed = AsymmetricMatchers.isCloseTo(num.toDouble(), expected.toDouble(), numDigits)
        assertOutcome(passed, "toBeCloseTo", expected, actual)
    }

    fun toMatch(pattern: Regex) {
        factory.recordAssertion()
        val str = actual as? CharSequence
            ?: throw AssertionFailureError(
                message = "Expected received value to be a String for toMatch, got ${PrettyFormat.formatCompact(actual)}",
                matcherName = "toMatch",
                expected = pattern,
                actual = actual,
                isNot = isNot
            )
        val passed = pattern.containsMatchIn(str)
        assertOutcome(passed, "toMatch", pattern, actual)
    }

    fun toMatch(pattern: String) {
        toMatch(Regex(pattern))
    }

    fun toContain(item: Any?) {
        factory.recordAssertion()
        val passed = containsValue(actual, item, deepEqual = false)
        assertOutcome(passed, "toContain", item, actual)
    }

    fun toContainEqual(expected: Any?) {
        factory.recordAssertion()
        val passed = containsValue(actual, expected, deepEqual = true)
        assertOutcome(passed, "toContainEqual", expected, actual)
    }

    fun toHaveLength(expected: Int) {
        factory.recordAssertion()
        val len = extractLength(actual)
            ?: throw AssertionFailureError(
                message = "Expected value with length/size, received ${PrettyFormat.formatCompact(actual)}",
                matcherName = "toHaveLength",
                expected = expected,
                actual = actual,
                isNot = isNot
            )
        assertOutcome(len == expected, "toHaveLength", expected, len)
    }

    fun toHaveProperty(keyPath: String, expectedValue: Any? = UnsetMatcherValue) {
        factory.recordAssertion()
        val lookup = lookupKeyPath(actual, splitKeyPath(keyPath))
        val passed = if (!lookup.first) {
            false
        } else if (expectedValue === UnsetMatcherValue) {
            true
        } else {
            DeepEqualityEngine.isEqual(lookup.second, expectedValue)
        }
        val expectedDesc = if (expectedValue === UnsetMatcherValue) keyPath else "$keyPath -> ${PrettyFormat.formatCompact(expectedValue)}"
        val actualDesc = if (lookup.first) lookup.second else UnsetMatcherValue
        assertOutcome(passed, "toHaveProperty", expectedDesc, actualDesc)
    }

    fun toHaveProperty(keyPath: List<String>, expectedValue: Any? = UnsetMatcherValue) {
        factory.recordAssertion()
        val lookup = lookupKeyPath(actual, keyPath)
        val passed = if (!lookup.first) {
            false
        } else if (expectedValue === UnsetMatcherValue) {
            true
        } else {
            DeepEqualityEngine.isEqual(lookup.second, expectedValue)
        }
        val expectedDesc = if (expectedValue === UnsetMatcherValue) keyPath else "$keyPath -> ${PrettyFormat.formatCompact(expectedValue)}"
        val actualDesc = if (lookup.first) lookup.second else UnsetMatcherValue
        assertOutcome(passed, "toHaveProperty", expectedDesc, actualDesc)
    }

    fun toMatchObject(subset: Map<String, Any?>) {
        factory.recordAssertion()
        val passed = matchObjectWithThrowableSupport(actual, subset)
        assertOutcome(passed, "toMatchObject", subset, actual)
    }

    fun toMatchObject(subset: Any) {
        factory.recordAssertion()
        val passed = matchObjectWithThrowableSupport(actual, subset)
        assertOutcome(passed, "toMatchObject", subset, actual)
    }

    fun toBeInstanceOf(expectedClass: KClass<*>) {
        factory.recordAssertion()
        val passed = actual != null && expectedClass.isInstance(actual)
        assertOutcome(passed, "toBeInstanceOf", expectedClass.simpleName ?: "Class", actual?.let { it::class.simpleName ?: it })
    }

    fun toThrow() {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null
        assertOutcome(passed, "toThrow", "<Error>", thrown)
    }

    fun toThrow(expectedMessage: String) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null && (thrown.message?.contains(expectedMessage) == true)
        assertOutcome(passed, "toThrow", expectedMessage, thrown?.message)
    }

    fun toThrow(expectedPattern: Regex) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null && expectedPattern.containsMatchIn(thrown.message ?: "")
        assertOutcome(passed, "toThrow", expectedPattern, thrown?.message)
    }

    fun toThrow(expectedClass: KClass<out Throwable>) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null && expectedClass.isInstance(thrown)
        assertOutcome(passed, "toThrow", expectedClass.simpleName, thrown?.let { it::class.simpleName })
    }

    fun toThrow(expectedError: Throwable) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null &&
            expectedError::class.isInstance(thrown) &&
            thrown.message == expectedError.message
        assertOutcome(passed, "toThrow", expectedError, thrown)
    }

    fun toThrow(matcher: AsymmetricMatcher) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrow")
        val passed = thrown != null && matcher.asymmetricMatch(thrown)
        assertOutcome(passed, "toThrow", matcher, thrown)
    }

    fun toHaveBeenCalled() {
        factory.recordAssertion()
        val state = requireMockState("toHaveBeenCalled")
        assertOutcome(state.calls.isNotEmpty(), "toHaveBeenCalled", ">= 1 call", state.calls.size)
    }

    fun toHaveBeenCalledTimes(expectedCount: Int) {
        factory.recordAssertion()
        val state = requireMockState("toHaveBeenCalledTimes")
        assertOutcome(state.calls.size == expectedCount, "toHaveBeenCalledTimes", expectedCount, state.calls.size)
    }

    fun toHaveBeenCalledWith(vararg expectedArgs: Any?) {
        factory.recordAssertion()
        val state = requireMockState("toHaveBeenCalledWith")
        val expectedList = expectedArgs.toList()
        val passed = state.calls.any { argsEqual(it, expectedList) }
        assertOutcome(passed, "toHaveBeenCalledWith", expectedList, state.calls)
    }

    fun toHaveBeenLastCalledWith(vararg expectedArgs: Any?) {
        factory.recordAssertion()
        val state = requireMockState("toHaveBeenLastCalledWith")
        val expectedList = expectedArgs.toList()
        val last = state.lastCall
        val passed = last != null && argsEqual(last, expectedList)
        assertOutcome(passed, "toHaveBeenLastCalledWith", expectedList, last)
    }

    fun toHaveBeenNthCalledWith(nth: Int, vararg expectedArgs: Any?) {
        factory.recordAssertion()
        require(nth >= 1) { "toHaveBeenNthCalledWith requires 1-based call index >= 1, got $nth" }
        val state = requireMockState("toHaveBeenNthCalledWith")
        val expectedList = expectedArgs.toList()
        val callArgs = state.calls.getOrNull(nth - 1)
        val passed = callArgs != null && argsEqual(callArgs, expectedList)
        assertOutcome(passed, "toHaveBeenNthCalledWith", expectedList, callArgs)
    }

    fun toHaveReturned() {
        factory.recordAssertion()
        val state = requireMockState("toHaveReturned")
        val returnCount = state.results.count { it.type == MockCallResult.Type.RETURN }
        assertOutcome(returnCount > 0, "toHaveReturned", ">= 1 return", returnCount)
    }

    fun toHaveReturnedTimes(expectedCount: Int) {
        factory.recordAssertion()
        val state = requireMockState("toHaveReturnedTimes")
        val returnCount = state.results.count { it.type == MockCallResult.Type.RETURN }
        assertOutcome(returnCount == expectedCount, "toHaveReturnedTimes", expectedCount, returnCount)
    }

    fun toHaveReturnedWith(expectedValue: Any?) {
        factory.recordAssertion()
        val state = requireMockState("toHaveReturnedWith")
        val returnedValues = state.results
            .filter { it.type == MockCallResult.Type.RETURN }
            .map { it.value }
        val passed = returnedValues.any { DeepEqualityEngine.isEqual(it, expectedValue) }
        assertOutcome(passed, "toHaveReturnedWith", expectedValue, returnedValues)
    }

    fun toHaveLastReturnedWith(expectedValue: Any?) {
        factory.recordAssertion()
        val state = requireMockState("toHaveLastReturnedWith")
        val last = state.results.lastOrNull()
        val passed = last != null &&
            last.type == MockCallResult.Type.RETURN &&
            DeepEqualityEngine.isEqual(last.value, expectedValue)
        assertOutcome(passed, "toHaveLastReturnedWith", expectedValue, last?.value)
    }

    fun toHaveNthReturnedWith(nth: Int, expectedValue: Any?) {
        factory.recordAssertion()
        require(nth >= 1) { "toHaveNthReturnedWith requires 1-based call index >= 1, got $nth" }
        val state = requireMockState("toHaveNthReturnedWith")
        val entry = state.results.getOrNull(nth - 1)
        val passed = entry != null &&
            entry.type == MockCallResult.Type.RETURN &&
            DeepEqualityEngine.isEqual(entry.value, expectedValue)
        assertOutcome(passed, "toHaveNthReturnedWith", expectedValue, entry?.value)
    }

    fun toMatchSnapshot(hint: String? = null) {
        factory.recordAssertion()
        val manager = resolveSnapshotManager()
        val ctx = factory.contextProvider() ?: JestTestContext.currentOrNull()
        val filePath = ctx?.filePath ?: "default.spec.kt"
        val fullName = ctx?.fullName ?: "snapshot"
        val key = if (hint.isNullOrBlank()) fullName else "$fullName: $hint"
        val index = ctx?.nextSnapshotIndex(key) ?: 1
        manager.matchSnapshot(
            testFilePath = filePath,
            fullTestName = fullName,
            snapshotIndex = index,
            value = actual,
            hint = hint,
            extraSerializers = factory.snapshotSerializers(),
            isNot = isNot
        )
    }

    fun toMatchInlineSnapshot(inlineSnapshot: String? = null) {
        factory.recordAssertion()
        val manager = resolveSnapshotManager()
        manager.matchInlineSnapshot(
            value = actual,
            inlineSnapshot = inlineSnapshot,
            extraSerializers = factory.snapshotSerializers(),
            isNot = isNot
        )
    }

    fun toThrowErrorMatchingSnapshot(hint: String? = null) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrowErrorMatchingSnapshot")
            ?: throw AssertionFailureError(
                message = "Expected function to throw an error for toThrowErrorMatchingSnapshot",
                matcherName = "toThrowErrorMatchingSnapshot",
                expected = "<Error>",
                actual = null,
                isNot = isNot
            )
        val errorDesc = formatErrorSnapshot(thrown)
        val manager = resolveSnapshotManager()
        val ctx = factory.contextProvider() ?: JestTestContext.currentOrNull()
        val filePath = ctx?.filePath ?: "default.spec.kt"
        val fullName = ctx?.fullName ?: "snapshot"
        val key = if (hint.isNullOrBlank()) fullName else "$fullName: $hint"
        val index = ctx?.nextSnapshotIndex(key) ?: 1
        manager.matchSnapshot(
            testFilePath = filePath,
            fullTestName = fullName,
            snapshotIndex = index,
            value = errorDesc,
            hint = hint,
            extraSerializers = factory.snapshotSerializers(),
            isNot = isNot
        )
    }

    fun toThrowErrorMatchingInlineSnapshot(inlineSnapshot: String? = null) {
        factory.recordAssertion()
        val thrown = captureThrown("toThrowErrorMatchingInlineSnapshot")
            ?: throw AssertionFailureError(
                message = "Expected function to throw an error for toThrowErrorMatchingInlineSnapshot",
                matcherName = "toThrowErrorMatchingInlineSnapshot",
                expected = "<Error>",
                actual = null,
                isNot = isNot
            )
        val errorDesc = formatErrorSnapshot(thrown)
        val manager = resolveSnapshotManager()
        manager.matchInlineSnapshot(
            value = errorDesc,
            inlineSnapshot = inlineSnapshot,
            extraSerializers = factory.snapshotSerializers(),
            isNot = isNot
        )
    }

    fun toMatchCustom(name: String, vararg expected: Any?) {
        factory.recordAssertion()
        val matcher = factory.findCustomMatcher(name)
            ?: throw IllegalArgumentException("No custom Jest matcher registered for '$name'")
        val result = matcher.match(actual, *expected)
        val passed = if (isNot) !result.pass else result.pass
        if (!passed) {
            throw AssertionFailureError(
                message = result.message(),
                matcherName = name,
                expected = expected.toList(),
                actual = actual,
                isNot = isNot
            )
        }
    }

    private fun resolveSnapshotManager(): SnapshotManager =
        factory.snapshotManagerProvider()
            ?: factory.contextProvider()?.snapshotManager
            ?: SnapshotManager(colors = factory.colorsProvider())

    private fun formatErrorSnapshot(error: Throwable): String =
        "${error::class.simpleName ?: "Throwable"}: ${error.message ?: ""}"

    private fun assertOutcome(
        condition: Boolean,
        matcherName: String,
        expected: Any?,
        actualValue: Any?
    ) {
        val passed = if (isNot) !condition else condition
        if (passed) return
        val colors = factory.colorsProvider()
        val formatted = MatcherDiffFormatter.formatExpectedReceived(
            matcherName = matcherName,
            expected = expected,
            actual = actualValue,
            isNot = isNot,
            colors = colors
        )
        val diff = if (!isNot) {
            MatcherDiffFormatter.formatDiff(
                PrettyFormat.format(expected),
                PrettyFormat.format(actualValue),
                colors = colors
            )
        } else {
            null
        }
        throw AssertionFailureError(
            message = formatted,
            matcherName = matcherName,
            expected = expected,
            actual = actualValue,
            diff = diff,
            isNot = isNot
        )
    }

    private fun captureThrown(matcherName: String): Throwable? {
        val current: Any? = actual
        if (current is Throwable) return current
        if (current is Function0<*>) {
            return try {
                current.invoke()
                null
            } catch (t: Throwable) {
                t
            }
        }
        throw AssertionFailureError(
            message = "Expected a function `() -> Any?` or `Throwable` for $matcherName, received ${PrettyFormat.formatCompact(actual)}",
            matcherName = matcherName,
            actual = actual,
            isNot = isNot
        )
    }

    private fun requireMockState(matcherName: String): MockFunctionState {
        val state = (actual as? HasMockState)?.mock
        if (state != null) return state
        throw AssertionFailureError(
            message = "Expected a mock or spy function for $matcherName, received ${PrettyFormat.formatCompact(actual)}",
            matcherName = matcherName,
            actual = actual,
            isNot = isNot
        )
    }

    private fun argsEqual(recorded: List<Any?>, expected: List<Any?>): Boolean {
        if (recorded.size != expected.size) return false
        for (i in recorded.indices) {
            if (!DeepEqualityEngine.isEqual(recorded[i], expected[i])) return false
        }
        return true
    }

    private fun isTruthy(value: Any?): Boolean = when (value) {
        null, UnsetMatcherValue -> false
        is Boolean -> value
        is Double -> value != 0.0 && !value.isNaN()
        is Float -> value != 0.0f && !value.isNaN()
        is Long -> value != 0L
        is Int -> value != 0
        is Short -> value.toInt() != 0
        is Byte -> value.toInt() != 0
        is String -> value.isNotEmpty()
        else -> true
    }

    private fun compareNumbers(actualValue: Any?, expected: Number, matcherName: String): Int {
        val num = actualValue as? Number
            ?: throw AssertionFailureError(
                message = "Expected received value to be a Number for $matcherName, got ${PrettyFormat.formatCompact(actualValue)}",
                matcherName = matcherName,
                expected = expected,
                actual = actualValue,
                isNot = isNot
            )
        if (num is Long && expected is Long) return num.compareTo(expected)
        val da = num.toDouble()
        val db = expected.toDouble()
        if (da.isNaN() || db.isNaN()) {
            throw AssertionFailureError(
                message = "Cannot order NaN in $matcherName: actual=$da, expected=$db",
                matcherName = matcherName,
                expected = expected,
                actual = actualValue,
                isNot = isNot
            )
        }
        val dblCmp = da.compareTo(db)
        if (dblCmp != 0) return dblCmp
        if (num is Long && num.toDouble() == db) {
            if (expected is Long) return num.compareTo(expected)
            val expFloor = db.toLong()
            if (db == expFloor.toDouble()) return num.compareTo(expFloor)
        }
        if (expected is Long && da == expected.toDouble()) {
            val actFloor = da.toLong()
            if (da == actFloor.toDouble()) return actFloor.compareTo(expected)
        }
        return 0
    }

    private fun containsValue(container: Any?, target: Any?, deepEqual: Boolean): Boolean {
        if (container is String) {
            return when (target) {
                is CharSequence -> container.contains(target)
                is Char -> container.contains(target)
                else -> false
            }
        }
        if (container is KNodeBuffer) {
            return when (target) {
                is Byte -> container.includes(target)
                is Int -> container.includes(target)
                is KNodeBuffer -> container.includes(target)
                is String -> container.includes(target)
                else -> false
            }
        }
        val elements: List<Any?> = when (container) {
            is Iterable<*> -> container.toList()
            is Array<*> -> container.toList()
            is ByteArray -> container.map { it }
            is ShortArray -> container.map { it }
            is IntArray -> container.map { it }
            is LongArray -> container.map { it }
            is FloatArray -> container.map { it }
            is DoubleArray -> container.map { it }
            is BooleanArray -> container.map { it }
            is CharArray -> container.map { it }
            else -> throw AssertionFailureError(
                message = "Expected an iterable, string, array, or buffer for toContain, got ${PrettyFormat.formatCompact(container)}",
                matcherName = if (deepEqual) "toContainEqual" else "toContain",
                expected = target,
                actual = container,
                isNot = isNot
            )
        }
        return if (deepEqual) {
            elements.any { DeepEqualityEngine.isEqual(it, target) }
        } else {
            elements.any { DeepEqualityEngine.isObjectIs(it, target) }
        }
    }

    private fun extractLength(value: Any?): Int? = when (value) {
        is CharSequence -> value.length
        is Collection<*> -> value.size
        is Map<*, *> -> value.size
        is Array<*> -> value.size
        is ByteArray -> value.size
        is ShortArray -> value.size
        is IntArray -> value.size
        is LongArray -> value.size
        is FloatArray -> value.size
        is DoubleArray -> value.size
        is BooleanArray -> value.size
        is CharArray -> value.size
        is KNodeBuffer -> value.length
        else -> null
    }

    private fun matchObjectWithThrowableSupport(target: Any?, subset: Any?): Boolean {
        if (target is Throwable && subset is Map<*, *>) {
            val mapView = throwableToPropertyMap(target)
            return DeepEqualityEngine.matchObject(mapView, subset)
        }
        return DeepEqualityEngine.matchObject(target, subset)
    }

    private fun throwableToPropertyMap(t: Throwable): Map<String, Any?> = buildMap {
        put("message", t.message)
        put("name", t::class.simpleName ?: "Throwable")
        put("cause", t.cause)
        if (t is KNodeException) {
            put("code", t.code)
        }
    }

    private fun splitKeyPath(path: String): List<String> {
        val tokens = mutableListOf<String>()
        val buf = StringBuilder()
        var i = 0
        while (i < path.length) {
            val ch = path[i]
            when (ch) {
                '.' -> {
                    if (buf.isNotEmpty()) {
                        tokens.add(buf.toString())
                        buf.clear()
                    }
                }
                '[' -> {
                    if (buf.isNotEmpty()) {
                        tokens.add(buf.toString())
                        buf.clear()
                    }
                    val close = path.indexOf(']', i + 1)
                    if (close > i) {
                        val inner = path.substring(i + 1, close).trim('"', '\'')
                        tokens.add(inner)
                        i = close
                    } else {
                        buf.append(ch)
                    }
                }
                else -> buf.append(ch)
            }
            i++
        }
        if (buf.isNotEmpty()) {
            tokens.add(buf.toString())
        }
        return tokens
    }

    private fun lookupKeyPath(root: Any?, segments: List<String>): Pair<Boolean, Any?> {
        if (segments.isEmpty()) return true to root
        if (root is Map<*, *>) {
            val joined = segments.joinToString(".")
            if (root.containsKey(joined)) return true to root[joined]
        }
        var current: Any? = root
        for (segment in segments) {
            val next = lookupSingleSegment(current, segment)
            if (!next.first) return false to null
            current = next.second
        }
        return true to current
    }

    private fun lookupSingleSegment(target: Any?, key: String): Pair<Boolean, Any?> {
        if (target == null) return false to null
        return when (target) {
            is Map<*, *> -> {
                if (target.containsKey(key)) true to target[key]
                else {
                    val intKey = key.toIntOrNull()
                    if (intKey != null && target.containsKey(intKey)) true to target[intKey]
                    else false to null
                }
            }
            is List<*> -> {
                val idx = key.toIntOrNull()
                if (idx != null && idx in target.indices) true to target[idx] else false to null
            }
            is Array<*> -> {
                val idx = key.toIntOrNull()
                if (idx != null && idx in target.indices) true to target[idx] else false to null
            }
            is Pair<*, *> -> when (key) {
                "first", "0" -> true to target.first
                "second", "1" -> true to target.second
                else -> false to null
            }
            is Triple<*, *, *> -> when (key) {
                "first", "0" -> true to target.first
                "second", "1" -> true to target.second
                "third", "2" -> true to target.third
                else -> false to null
            }
            is Throwable -> {
                val map = throwableToPropertyMap(target)
                if (map.containsKey(key)) true to map[key] else false to null
            }
            else -> false to null
        }
    }
}
