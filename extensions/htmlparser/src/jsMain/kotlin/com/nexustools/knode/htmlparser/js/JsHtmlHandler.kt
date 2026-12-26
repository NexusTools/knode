@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.HtmlHandler
import com.nexustools.knode.htmlparser.HtmlParseException
import com.nexustools.knode.htmlparser.HtmlParser

/**
 * Streaming callback base class matching `htmlparser2`'s handler lifecycle.
 *
 * Subclass [JsHtmlHandler] or pass a plain JavaScript object with callback methods
 * to [JsHtmlParser], [JsHtmlParserStream], or [JsHtmlTokenizer].
 */
@JsExport
@JsName("HtmlHandler")
open class JsHtmlHandler {
    open fun onParserInit(parser: JsHtmlParser) {}
    open fun onReset() {}
    open fun onEnd() {}
    open fun onError(error: JsHtmlParseException) {}
    open fun onOpenTagName(name: String) {}
    open fun onAttribute(name: String, value: String, quote: String? = null) {}
    open fun onOpenTag(name: String, attribs: dynamic, isImplied: Boolean = false) {}
    open fun onText(data: String) {}
    open fun onCloseTag(name: String, isImplied: Boolean = false) {}
    open fun onComment(data: String) {}
    open fun onCommentEnd() {}
    open fun onCdataStart() {}
    open fun onCdataEnd() {}
    open fun onProcessingInstruction(name: String, data: String) {}
}

internal fun toCommonHtmlHandler(handler: dynamic, parserRef: () -> JsHtmlParser): HtmlHandler? {
    if (handler == null || handler === undefined) return null
    if (handler is JsDomHandler) {
        return (handler as JsDomHandler).rawHandler
    }
    if (handler is JsHtmlHandler) {
        return JsHtmlHandlerAdapter(handler as JsHtmlHandler, parserRef)
    }
    if (js("typeof handler === 'object'") as Boolean) {
        return PlainJsHtmlHandlerAdapter(handler, parserRef)
    }
    throwJsParseError(
        HtmlParseException(
            "Expected HtmlHandler, DomHandler, or callback object",
            code = "ERR_HTMLPARSER_HANDLER"
        )
    )
}

private class JsHtmlHandlerAdapter(
    private val delegate: JsHtmlHandler,
    private val parserRef: () -> JsHtmlParser
) : HtmlHandler {
    override fun onParserInit(parser: HtmlParser) {
        delegate.onParserInit(parserRef())
    }

    override fun onReset() {
        delegate.onReset()
    }

    override fun onEnd() {
        delegate.onEnd()
    }

    override fun onError(error: Throwable) {
        delegate.onError(JsHtmlParseException.fromThrowable(error))
    }

    override fun onOpenTagName(name: String) {
        delegate.onOpenTagName(name)
    }

    override fun onAttribute(name: String, value: String, quote: String?) {
        delegate.onAttribute(name, value, quote)
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        delegate.onOpenTag(name, stringMapToJsObject(attribs), isImplied)
    }

    override fun onText(data: String) {
        delegate.onText(data)
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        delegate.onCloseTag(name, isImplied)
    }

    override fun onComment(data: String) {
        delegate.onComment(data)
    }

    override fun onCommentEnd() {
        delegate.onCommentEnd()
    }

    override fun onCdataStart() {
        delegate.onCdataStart()
    }

    override fun onCdataEnd() {
        delegate.onCdataEnd()
    }

    override fun onProcessingInstruction(name: String, data: String) {
        delegate.onProcessingInstruction(name, data)
    }
}

private class PlainJsHtmlHandlerAdapter(
    private val target: dynamic,
    private val parserRef: () -> JsHtmlParser
) : HtmlHandler {
    override fun onParserInit(parser: HtmlParser) {
        val fn = resolveFn("onParserInit", "onparserinit") ?: return
        fn.call(target, parserRef())
    }

    override fun onReset() {
        val fn = resolveFn("onReset", "onreset") ?: return
        fn.call(target)
    }

    override fun onEnd() {
        val fn = resolveFn("onEnd", "onend") ?: return
        fn.call(target)
    }

    override fun onError(error: Throwable) {
        val fn = resolveFn("onError", "onerror") ?: return
        fn.call(target, JsHtmlParseException.fromThrowable(error))
    }

    override fun onOpenTagName(name: String) {
        val fn = resolveFn("onOpenTagName", "onopentagname") ?: return
        fn.call(target, name)
    }

    override fun onAttribute(name: String, value: String, quote: String?) {
        val fn = resolveFn("onAttribute", "onattribute") ?: return
        fn.call(target, name, value, quote)
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        val fn = resolveFn("onOpenTag", "onopentag") ?: return
        fn.call(target, name, stringMapToJsObject(attribs), isImplied)
    }

    override fun onText(data: String) {
        val fn = resolveFn("onText", "ontext") ?: return
        fn.call(target, data)
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        val fn = resolveFn("onCloseTag", "onclosetag") ?: return
        fn.call(target, name, isImplied)
    }

    override fun onComment(data: String) {
        val fn = resolveFn("onComment", "oncomment") ?: return
        fn.call(target, data)
    }

    override fun onCommentEnd() {
        val fn = resolveFn("onCommentEnd", "oncommentend") ?: return
        fn.call(target)
    }

    override fun onCdataStart() {
        val fn = resolveFn("onCdataStart", "oncdatastart") ?: return
        fn.call(target)
    }

    override fun onCdataEnd() {
        val fn = resolveFn("onCdataEnd", "oncdataend") ?: return
        fn.call(target)
    }

    override fun onProcessingInstruction(name: String, data: String) {
        val fn = resolveFn("onProcessingInstruction", "onprocessinginstruction") ?: return
        fn.call(target, name, data)
    }

    private fun resolveFn(camel: String, lower: String): dynamic =
        resolveJsCallback(target, camel, lower)
}

internal fun resolveJsCallback(target: dynamic, camel: String, lower: String): dynamic {
    val primary: dynamic = target[camel]
    if (js("typeof primary === 'function'") as Boolean) return primary
    val fallback: dynamic = target[lower]
    if (js("typeof fallback === 'function'") as Boolean) return fallback
    return null
}
