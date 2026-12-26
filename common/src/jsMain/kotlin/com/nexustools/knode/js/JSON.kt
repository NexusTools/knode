@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

actual class JSON private actual constructor() {
    actual companion object {
        actual fun parse(text: Any?, reviver: ((key: String, value: Any?) -> Any?)?): Any? {
            val jsonText = JsValueInteropSupport.coerceJsonInputString(text)
            val jsReviver = reviver?.let { fn ->
                KNodeJsInterop.fn2RetSentinel { rawKey, rawVal ->
                    val key = KNodeJsInterop.asString(rawKey) ?: ""
                    val ktVal = if (KNodeJsInterop.isUndefinedSentinel(rawVal)) {
                        Unit
                    } else {
                        JsValueInteropSupport.fromJsLazy(rawVal)
                    }
                    val revived = fn(key, ktVal)
                    if (revived === Unit || revived is Function<*>) {
                        KNodeJsInterop.undefinedSentinel()
                    } else {
                        JsValueInteropSupport.toJsForJson(revived)
                    }
                }
            }
            val raw = parseRaw(jsonText, jsReviver)
            return if (KNodeJsInterop.isUndefinedSentinel(raw)) null else JsValueInteropSupport.fromJsLazy(raw)
        }

        actual fun stringify(value: Any?, replacer: Any?, space: Any?): String? {
            val jsReplacer = JsValueInteropSupport.buildJsonReplacer(replacer)
            val normalizedSpace = JsValueInteropSupport.normalizeJsonSpace(space)
            return stringifyRaw(value, jsReplacer, normalizedSpace)
        }

        private fun parseRaw(text: String, reviver: JsAny?): JsAny? {
            try {
                val res: dynamic = if (reviver != null) {
                    js("globalThis.JSON.parse")(text, reviver)
                } else {
                    js("globalThis.JSON.parse")(text)
                }
                return when {
                    res === undefined -> KNodeJsInterop.undefinedSentinel()
                    res == null -> null
                    else -> (res as Any).unsafeCast<JsAny>()
                }
            } catch (t: Throwable) {
                val d: dynamic = t.asDynamic()
                val msg = if (d.message != null && d.message !== undefined) d.message.toString() as String else t.message ?: t.toString()
                throw SyntaxError(
                    message = msg,
                    cause = t,
                    code = "ERR_JSON_SYNTAX"
                )
            }
        }

        private fun stringifyRaw(value: Any?, replacerOrWhitelist: JsAny?, space: String?): String? {
            val jsInput = JsValueInteropSupport.toJsForJson(value)
            try {
                val jsVal: dynamic = if (KNodeJsInterop.isUndefinedSentinel(jsInput)) undefined else jsInput
                val res: dynamic = when {
                    replacerOrWhitelist != null && space != null ->
                        js("globalThis.JSON.stringify")(jsVal, replacerOrWhitelist, space)
                    replacerOrWhitelist != null ->
                        js("globalThis.JSON.stringify")(jsVal, replacerOrWhitelist)
                    space != null ->
                        js("globalThis.JSON.stringify")(jsVal, null, space)
                    else ->
                        js("globalThis.JSON.stringify")(jsVal)
                }
                return if (res === undefined || res == null) null else res as String
            } catch (t: Throwable) {
                if (t is TypeError) throw t
                val d: dynamic = t.asDynamic()
                val msg = if (d.message != null && d.message !== undefined) d.message.toString() as String else t.message ?: t.toString()
                throw TypeError(
                    message = msg,
                    cause = t,
                    code = if (msg.contains("circular", ignoreCase = true)) "ERR_JSON_CIRCULAR" else "ERR_TYPE_ERROR"
                )
            }
        }
    }
}
