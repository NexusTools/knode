@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("(text, reviver, sentinel) => { const r = reviver !== null ? globalThis.JSON.parse(text, reviver) : globalThis.JSON.parse(text); return r === undefined ? sentinel : r; }")
private external fun wJsonParse(text: String, reviver: JsAny?, sentinel: JsAny): JsAny?

@JsFun("(val, replacer, space, sentinel) => { const v = val === sentinel ? undefined : val; const r = (replacer !== null && space !== null) ? globalThis.JSON.stringify(v, replacer, space) : (replacer !== null ? globalThis.JSON.stringify(v, replacer) : (space !== null ? globalThis.JSON.stringify(v, null, space) : globalThis.JSON.stringify(v))); return r === undefined ? null : r; }")
private external fun wJsonStringify(valOrSentinel: JsAny?, replacer: JsAny?, space: String?, sentinel: JsAny): String?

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
                return wJsonParse(text, reviver, KNodeJsInterop.undefinedSentinel())
            } catch (ex: JsException) {
                val raw = ex.thrownValue
                val msg = if (raw != null && !KNodeJsInterop.isNullOrUndefined(raw)) {
                    KNodeJsInterop.asString(KNodeJsInterop.getProp(raw, "message"))
                        ?: KNodeJsInterop.asString(raw)
                        ?: ex.message
                        ?: "JSON parse error"
                } else {
                    ex.message ?: "JSON parse error"
                }
                throw SyntaxError(
                    message = msg,
                    cause = ex,
                    code = "ERR_JSON_SYNTAX"
                )
            }
        }

        private fun stringifyRaw(value: Any?, replacerOrWhitelist: JsAny?, space: String?): String? {
            val jsInput = JsValueInteropSupport.toJsForJson(value)
            try {
                return wJsonStringify(jsInput, replacerOrWhitelist, space, KNodeJsInterop.undefinedSentinel())
            } catch (ex: JsException) {
                val raw = ex.thrownValue
                val msg = if (raw != null && !KNodeJsInterop.isNullOrUndefined(raw)) {
                    KNodeJsInterop.asString(KNodeJsInterop.getProp(raw, "message"))
                        ?: KNodeJsInterop.asString(raw)
                        ?: ex.message
                        ?: "JSON stringify error"
                } else {
                    ex.message ?: "JSON stringify error"
                }
                throw TypeError(
                    message = msg,
                    cause = ex,
                    code = if (msg.contains("circular", ignoreCase = true)) "ERR_JSON_CIRCULAR" else "ERR_TYPE_ERROR"
                )
            }
        }
    }
}
