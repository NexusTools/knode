@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.HtmlParseException
import com.nexustools.knode.htmlparser.HtmlTokenizerCallbacks

/**
 * Low-level token callback base class for [JsHtmlTokenizer].
 *
 * Subclass [JsHtmlTokenizerCallbacks] or pass a plain JavaScript object with callback methods
 * directly to `new HtmlTokenizer(options, callbacks)`.
 */
@JsExport
@JsName("HtmlTokenizerCallbacks")
open class JsHtmlTokenizerCallbacks {
    open fun onText(data: String, startIndex: Int, endIndex: Int) {}
    open fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) {}
    open fun onOpenTagEnd(endIndex: Int) {}
    open fun onSelfClosingTag(endIndex: Int) {}
    open fun onCloseTag(name: String, startIndex: Int, endIndex: Int) {}
    open fun onAttribName(name: String, startIndex: Int) {}
    open fun onAttribData(data: String) {}
    open fun onAttribEnd(quote: String?, endIndex: Int) {}
    open fun onDeclaration(data: String, startIndex: Int, endIndex: Int) {}
    open fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int) {}
    open fun onComment(data: String, startIndex: Int) {}
    open fun onCommentEnd(endIndex: Int) {}
    open fun onCdataStart(startIndex: Int) {}
    open fun onCdataEnd(endIndex: Int) {}
    open fun onEnd() {}
}

internal fun toCommonTokenizerCallbacks(callbacks: dynamic): HtmlTokenizerCallbacks {
    if (callbacks is JsHtmlTokenizerCallbacks) {
        return JsTokenizerCallbacksAdapter(callbacks as JsHtmlTokenizerCallbacks)
    }
    if (callbacks != null && callbacks !== undefined && (js("typeof callbacks === 'object'") as Boolean)) {
        return PlainJsTokenizerCallbacksAdapter(callbacks)
    }
    throwJsParseError(
        HtmlParseException(
            "Expected HtmlTokenizerCallbacks, HtmlHandler, or callback object",
            code = "ERR_HTMLPARSER_CALLBACKS"
        )
    )
}

internal fun isTokenizerCallbacksTarget(target: dynamic): Boolean {
    if (target is JsHtmlTokenizerCallbacks) return true
    if (target is JsHtmlHandler) return false
    if (target == null || target === undefined || !(js("typeof target === 'object'") as Boolean)) return false
    val hasTokenizerOnly = js(
        "typeof target.onOpenTagEnd === 'function' || " +
            "typeof target.onSelfClosingTag === 'function' || " +
            "typeof target.onAttribName === 'function' || " +
            "typeof target.onAttribData === 'function' || " +
            "typeof target.onAttribEnd === 'function' || " +
            "typeof target.onDeclaration === 'function'"
    ) as Boolean
    if (hasTokenizerOnly) return true
    val hasHandlerOnly = js(
        "typeof target.onOpenTag === 'function' || typeof target.onopentag === 'function' || " +
            "typeof target.onAttribute === 'function' || typeof target.onattribute === 'function'"
    ) as Boolean
    return !hasHandlerOnly
}

private class JsTokenizerCallbacksAdapter(
    private val delegate: JsHtmlTokenizerCallbacks
) : HtmlTokenizerCallbacks {
    override fun onText(data: String, startIndex: Int, endIndex: Int) =
        delegate.onText(data, startIndex, endIndex)

    override fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) =
        delegate.onOpenTagName(name, startIndex, endIndex)

    override fun onOpenTagEnd(endIndex: Int) =
        delegate.onOpenTagEnd(endIndex)

    override fun onSelfClosingTag(endIndex: Int) =
        delegate.onSelfClosingTag(endIndex)

    override fun onCloseTag(name: String, startIndex: Int, endIndex: Int) =
        delegate.onCloseTag(name, startIndex, endIndex)

    override fun onAttribName(name: String, startIndex: Int) =
        delegate.onAttribName(name, startIndex)

    override fun onAttribData(data: String) =
        delegate.onAttribData(data)

    override fun onAttribEnd(quote: String?, endIndex: Int) =
        delegate.onAttribEnd(quote, endIndex)

    override fun onDeclaration(data: String, startIndex: Int, endIndex: Int) =
        delegate.onDeclaration(data, startIndex, endIndex)

    override fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int) =
        delegate.onProcessingInstruction(data, startIndex, endIndex)

    override fun onComment(data: String, startIndex: Int) =
        delegate.onComment(data, startIndex)

    override fun onCommentEnd(endIndex: Int) =
        delegate.onCommentEnd(endIndex)

    override fun onCdataStart(startIndex: Int) =
        delegate.onCdataStart(startIndex)

    override fun onCdataEnd(endIndex: Int) =
        delegate.onCdataEnd(endIndex)

    override fun onEnd() =
        delegate.onEnd()
}

private class PlainJsTokenizerCallbacksAdapter(
    private val target: dynamic
) : HtmlTokenizerCallbacks {
    override fun onText(data: String, startIndex: Int, endIndex: Int) {
        val fn = resolveFn("onText", "ontext") ?: return
        fn.call(target, data, startIndex, endIndex)
    }

    override fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) {
        val fn = resolveFn("onOpenTagName", "onopentagname") ?: return
        fn.call(target, name, startIndex, endIndex)
    }

    override fun onOpenTagEnd(endIndex: Int) {
        val fn = resolveFn("onOpenTagEnd", "onopentagend") ?: return
        fn.call(target, endIndex)
    }

    override fun onSelfClosingTag(endIndex: Int) {
        val fn = resolveFn("onSelfClosingTag", "onselfclosingtag") ?: return
        fn.call(target, endIndex)
    }

    override fun onCloseTag(name: String, startIndex: Int, endIndex: Int) {
        val fn = resolveFn("onCloseTag", "onclosetag") ?: return
        fn.call(target, name, startIndex, endIndex)
    }

    override fun onAttribName(name: String, startIndex: Int) {
        val fn = resolveFn("onAttribName", "onattribname") ?: return
        fn.call(target, name, startIndex)
    }

    override fun onAttribData(data: String) {
        val fn = resolveFn("onAttribData", "onattribdata") ?: return
        fn.call(target, data)
    }

    override fun onAttribEnd(quote: String?, endIndex: Int) {
        val fn = resolveFn("onAttribEnd", "onattribend") ?: return
        fn.call(target, quote, endIndex)
    }

    override fun onDeclaration(data: String, startIndex: Int, endIndex: Int) {
        val fn = resolveFn("onDeclaration", "ondeclaration") ?: return
        fn.call(target, data, startIndex, endIndex)
    }

    override fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int) {
        val fn = resolveFn("onProcessingInstruction", "onprocessinginstruction") ?: return
        fn.call(target, data, startIndex, endIndex)
    }

    override fun onComment(data: String, startIndex: Int) {
        val fn = resolveFn("onComment", "oncomment") ?: return
        fn.call(target, data, startIndex)
    }

    override fun onCommentEnd(endIndex: Int) {
        val fn = resolveFn("onCommentEnd", "oncommentend") ?: return
        fn.call(target, endIndex)
    }

    override fun onCdataStart(startIndex: Int) {
        val fn = resolveFn("onCdataStart", "oncdatastart") ?: return
        fn.call(target, startIndex)
    }

    override fun onCdataEnd(endIndex: Int) {
        val fn = resolveFn("onCdataEnd", "oncdataend") ?: return
        fn.call(target, endIndex)
    }

    override fun onEnd() {
        val fn = resolveFn("onEnd", "onend") ?: return
        fn.call(target)
    }

    private fun resolveFn(camel: String, lower: String): dynamic =
        resolveJsCallback(target, camel, lower)
}
