@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:assert`.
 */
class NodeJsAssertModule : KNodeAssertModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:assert")
    }

    override fun ok(value: Any?, message: String?) {
        if (message != null) {
            NodeJsModuleBridge.call2(rawModule, "ok", NodeJsHelpers.toJsValue(value), NodeJsModuleBridge.fromString(message))
        } else {
            NodeJsModuleBridge.call1(rawModule, "ok", NodeJsHelpers.toJsValue(value))
        }
    }

    override fun equal(actual: Any?, expected: Any?, message: String?) {
        callCompare("equal", actual, expected, message)
    }

    override fun notEqual(actual: Any?, expected: Any?, message: String?) {
        callCompare("notEqual", actual, expected, message)
    }

    override fun strictEqual(actual: Any?, expected: Any?, message: String?) {
        callCompare("strictEqual", actual, expected, message)
    }

    override fun notStrictEqual(actual: Any?, expected: Any?, message: String?) {
        callCompare("notStrictEqual", actual, expected, message)
    }

    override fun deepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        callCompare("deepStrictEqual", actual, expected, message)
    }

    override fun notDeepStrictEqual(actual: Any?, expected: Any?, message: String?) {
        callCompare("notDeepStrictEqual", actual, expected, message)
    }

    override fun throws(block: () -> Unit, message: String?): Throwable {
        var captured: Throwable? = null
        val fn = NodeJsModuleBridge.fn0 {
            try {
                block()
            } catch (t: Throwable) {
                captured = t
                throw t
            }
        }
        val validator = NodeJsModuleBridge.fn1Ret { NodeJsModuleBridge.fromBoolean(true) }
        if (message != null) {
            NodeJsModuleBridge.call3(rawModule, "throws", fn, validator, NodeJsModuleBridge.fromString(message))
        } else {
            NodeJsModuleBridge.call2(rawModule, "throws", fn, validator)
        }
        return captured ?: KNodeAssertionError(message = message ?: "Expected function to throw")
    }

    override fun doesNotThrow(block: () -> Unit, message: String?) {
        val fn = NodeJsModuleBridge.fn0(block)
        if (message != null) {
            NodeJsModuleBridge.call2(rawModule, "doesNotThrow", fn, NodeJsModuleBridge.fromString(message))
        } else {
            NodeJsModuleBridge.call1(rawModule, "doesNotThrow", fn)
        }
    }

    override fun rejects(promise: KNodePromise<*>, message: String?): KNodePromise<Throwable> {
        val resolvers = KNodePromise.withResolvers<Throwable>(NodeJsHelpers.activeEventLoop())
        promise.then(
            onFulfilled = {
                val err = KNodeAssertionError(
                    message = message ?: "Missing expected rejection",
                    operator = "rejects"
                )
                resolvers.reject(err)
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
                val err = KNodeAssertionError(
                    message = message ?: "Got unwanted rejection: ${reason.message ?: reason}",
                    operator = "doesNotReject",
                    actual = reason,
                    cause = reason
                )
                resolvers.reject(err)
            }
        )
        return resolvers.promise
    }

    override fun match(value: String, regex: Regex, message: String?) {
        val jsRegex = NodeJsModuleBridge.construct1(
            NodeJsModuleBridge.globalThisObject(),
            "RegExp",
            NodeJsModuleBridge.fromString(regex.pattern)
        )
        if (message != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "match",
                NodeJsModuleBridge.fromString(value),
                jsRegex,
                NodeJsModuleBridge.fromString(message)
            )
        } else {
            NodeJsModuleBridge.call2(rawModule, "match", NodeJsModuleBridge.fromString(value), jsRegex)
        }
    }

    override fun doesNotMatch(value: String, regex: Regex, message: String?) {
        val jsRegex = NodeJsModuleBridge.construct1(
            NodeJsModuleBridge.globalThisObject(),
            "RegExp",
            NodeJsModuleBridge.fromString(regex.pattern)
        )
        if (message != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "doesNotMatch",
                NodeJsModuleBridge.fromString(value),
                jsRegex,
                NodeJsModuleBridge.fromString(message)
            )
        } else {
            NodeJsModuleBridge.call2(rawModule, "doesNotMatch", NodeJsModuleBridge.fromString(value), jsRegex)
        }
    }

    override fun fail(message: String?): Nothing {
        if (message != null) {
            NodeJsModuleBridge.call1(rawModule, "fail", NodeJsModuleBridge.fromString(message))
        } else {
            NodeJsModuleBridge.call0(rawModule, "fail")
        }
        throw KNodeAssertionError(message = message)
    }

    private fun callCompare(method: String, actual: Any?, expected: Any?, message: String?) {
        if (message != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                method,
                NodeJsHelpers.toJsValue(actual),
                NodeJsHelpers.toJsValue(expected),
                NodeJsModuleBridge.fromString(message)
            )
        } else {
            NodeJsModuleBridge.call2(rawModule, method, NodeJsHelpers.toJsValue(actual), NodeJsHelpers.toJsValue(expected))
        }
    }
}
