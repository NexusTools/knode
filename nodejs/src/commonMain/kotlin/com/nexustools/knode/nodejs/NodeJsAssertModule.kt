@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:assert`.
 */
class NodeJsAssertModule : KNodeAssertModule {
    private var cached: NodeAssertExternal? = null

    private inline fun raw(): NodeAssertExternal =
        cached ?: loadNodeBuiltin<NodeAssertExternal>("node:assert").also { cached = it }

    override fun ok(value: Any?, message: String?) {
        val v = NodeJsHelpers.toJsValue(value)
        mapNodeError {
            if (message != null) raw().ok(v, message) else raw().ok(v)
        }
    }

    override fun equal(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual)
        val e = NodeJsHelpers.toJsValue(expected)
        mapNodeError {
            if (message != null) raw().equal(a, e, message) else raw().equal(a, e)
        }
    }

    override fun notEqual(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual)
        val e = NodeJsHelpers.toJsValue(expected)
        mapNodeError {
            if (message != null) raw().notEqual(a, e, message) else raw().notEqual(a, e)
        }
    }

    override fun strictEqual(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual, longAsBigInt = true)
        val e = NodeJsHelpers.toJsValue(expected, longAsBigInt = true)
        mapNodeError {
            if (message != null) raw().strictEqual(a, e, message) else raw().strictEqual(a, e)
        }
    }

    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual, longAsBigInt = true)
        val e = NodeJsHelpers.toJsValue(expected, longAsBigInt = true)
        mapNodeError {
            if (message != null) raw().notStrictEqual(a, e, message) else raw().notStrictEqual(a, e)
        }
    }

    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual, longAsBigInt = true)
        val e = NodeJsHelpers.toJsValue(expected, longAsBigInt = true)
        mapNodeError {
            if (message != null) raw().deepStrictEqual(a, e, message) else raw().deepStrictEqual(a, e)
        }
    }

    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        val a = NodeJsHelpers.toJsValue(actual, longAsBigInt = true)
        val e = NodeJsHelpers.toJsValue(expected, longAsBigInt = true)
        mapNodeError {
            if (message != null) raw().notDeepStrictEqual(a, e, message) else raw().notDeepStrictEqual(a, e)
        }
    }

    override fun throws(block: () -> Unit, message: String?): Throwable {
        var captured: Throwable? = null
        val fn = jsFn0 {
            try {
                block()
            } catch (t: Throwable) {
                captured = t
                throw t
            }
        }
        val validator = jsFn1Ret { jsFromBoolean(true) }
        mapNodeError {
            if (message != null) raw().throws(fn, validator, message) else raw().throws(fn, validator)
        }
        return captured ?: KNodeAssertionError(message = message ?: "Expected function to throw")
    }

    override fun doesNotThrow(block: () -> Unit, message: String?) {
        val fn = jsFn0(block)
        mapNodeError {
            if (message != null) raw().doesNotThrow(fn, message) else raw().doesNotThrow(fn)
        }
    }

    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> {
        val resolvers = KNodePromise.withResolvers<Throwable>(NodeJsHelpers.activeEventLoop())
        promise.then(
            onFulfilled = {
                resolvers.reject(
                    KNodeAssertionError(
                        message = message ?: "Missing expected rejection",
                        operator = "rejects"
                    )
                )
            },
            onRejected = { reason ->
                resolvers.resolve(reason)
            }
        )
        return resolvers.promise
    }

    override fun doesNotReject(promise: KNodePromise<*>, message: String?): KNodePromise<Unit> {
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        promise.then(
            onFulfilled = {
                resolvers.resolve(Unit)
            },
            onRejected = { reason ->
                resolvers.reject(
                    KNodeAssertionError(
                        message = message ?: "Got unwanted rejection: ${reason.message ?: reason}",
                        operator = "doesNotReject",
                        actual = reason,
                        cause = reason
                    )
                )
            }
        )
        return resolvers.promise
    }

    override fun match(value: String, regex: Regex, message: String?) {
        val jsRegex = jsNewRegExp(regex.pattern)
        mapNodeError {
            if (message != null) raw().match(value, jsRegex, message) else raw().match(value, jsRegex)
        }
    }

    override fun doesNotMatch(value: String, regex: Regex, message: String?) {
        val jsRegex = jsNewRegExp(regex.pattern)
        mapNodeError {
            if (message != null) raw().doesNotMatch(value, jsRegex, message) else raw().doesNotMatch(value, jsRegex)
        }
    }

    override fun fail(message: String?): Nothing {
        mapNodeError {
            if (message != null) raw().fail(message) else raw().fail()
        }
        throw KNodeAssertionError(message = message)
    }
}
