@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised for invalid parser usage, stream/state failures, or malformed DOM mutations.
 */
@JsExport
@JsName("HtmlParseException")
class JsHtmlParseException(
    val message: String,
    val code: String = "ERR_HTMLPARSER",
    val causeMessage: String? = null
) {
    val name: String = "HtmlParseException"
    val stack: String

    init {
        ensureErrorPrototype(this)
        val captured: dynamic = js("new Error(this.message).stack")
        stack = if (captured != null && captured !== undefined) captured.toString() else ""
    }

    override fun toString(): String = "$name [$code]: $message"

    @JsExport.Ignore
    companion object {
        private var prototypeLinked = false

        private fun ensureErrorPrototype(instance: JsHtmlParseException) {
            if (!prototypeLinked) {
                prototypeLinked = true
                js(
                    "var proto = Object.getPrototypeOf(instance);" +
                        "if (proto && !(proto instanceof Error)) { Object.setPrototypeOf(proto, Error.prototype); }"
                )
            }
        }

        fun fromThrowable(error: Throwable): JsHtmlParseException {
            val existing: dynamic = error
            if (existing is JsHtmlParseException) {
                return existing as JsHtmlParseException
            }
            val code = (error as? KNodeException)?.code ?: "ERR_HTMLPARSER"
            return JsHtmlParseException(
                message = error.message ?: error.toString(),
                code = code,
                causeMessage = error.cause?.message
            )
        }
    }
}

internal fun throwJsParseError(error: Throwable): Nothing {
    val err: dynamic = JsHtmlParseException.fromThrowable(error)
    js("throw err")
    throw error
}

internal inline fun <T> runHtmlParserAction(block: () -> T): T = try {
    block()
} catch (t: Throwable) {
    throwJsParseError(t)
}
