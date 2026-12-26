@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomHandler
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.HtmlParseException
import kotlin.js.JsStatic

/**
 * Streaming [JsHtmlHandler] constructing a `domhandler`-compatible [JsDomDocument] tree with
 * parent/child/prev/next pointers and optional `withStartIndices` / `withEndIndices` tracking.
 */
@JsExport
@JsName("DomHandler")
class JsDomHandler(
    options: dynamic = null,
    callback: ((JsHtmlParseException?, Array<JsDomNode>) -> Unit)? = null
) : JsHtmlHandler() {
    @JsExport.Ignore
    val rawHandler: DomHandler

    init {
        val commonOpts = toHtmlParserOptions(options)
        val commonCallback: ((Throwable?, List<DomNode>) -> Unit)? = if (callback != null) {
            { err, nodes ->
                val jsErr = err?.let { JsHtmlParseException.fromThrowable(it) }
                val jsNodes = Array(nodes.size) { i -> JsDomNode.wrap(nodes[i]) }
                callback(jsErr, jsNodes)
            }
        } else {
            null
        }
        rawHandler = DomHandler(commonOpts, commonCallback)
    }

    val root: JsDomDocument
        get() = JsDomNode.wrap(rawHandler.root) as JsDomDocument

    val dom: Array<JsDomNode>
        get() {
            val list = rawHandler.dom
            return Array(list.size) { i -> JsDomNode.wrap(list[i]) }
        }

    override fun onParserInit(parser: JsHtmlParser) {
        rawHandler.onParserInit(parser.rawParser)
    }

    override fun onReset() {
        rawHandler.onReset()
    }

    override fun onEnd() {
        rawHandler.onEnd()
    }

    override fun onError(error: JsHtmlParseException) {
        rawHandler.onError(HtmlParseException(error.message, code = error.code))
    }

    override fun onOpenTag(name: String, attribs: dynamic, isImplied: Boolean) {
        rawHandler.onOpenTag(name, jsDynamicToMutableStringMap(attribs), isImplied)
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        rawHandler.onCloseTag(name, isImplied)
    }

    override fun onText(data: String) {
        rawHandler.onText(data)
    }

    override fun onComment(data: String) {
        rawHandler.onComment(data)
    }

    override fun onCommentEnd() {
        rawHandler.onCommentEnd()
    }

    override fun onCdataStart() {
        rawHandler.onCdataStart()
    }

    override fun onCdataEnd() {
        rawHandler.onCdataEnd()
    }

    override fun onProcessingInstruction(name: String, data: String) {
        rawHandler.onProcessingInstruction(name, data)
    }

    companion object {
        /**
         * Parses a complete HTML or XML string into a [JsDomDocument] tree.
         */
        @JsStatic
        fun parseDocument(html: String, options: dynamic = null): JsDomDocument {
            val doc = DomHandler.parseDocument(html, toHtmlParserOptions(options))
            return JsDomNode.wrap(doc) as JsDomDocument
        }

        /**
         * Parses an HTML or XML fragment relative to a WHATWG context element ([contextTag] and
         * optional [contextNamespace]), returning detached top-level DOM nodes.
         */
        @JsStatic
        fun parseFragment(
            html: String,
            contextTag: String? = null,
            contextNamespace: String? = null,
            options: dynamic = null
        ): Array<JsDomNode> {
            val nodes = DomHandler.parseFragment(
                html = html,
                contextTag = contextTag,
                contextNamespace = contextNamespace,
                options = toHtmlParserOptions(options)
            )
            return Array(nodes.size) { i -> JsDomNode.wrap(nodes[i]) }
        }
    }
}
