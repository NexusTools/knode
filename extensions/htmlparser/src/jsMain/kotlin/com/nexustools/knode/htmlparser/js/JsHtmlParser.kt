@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomHandler
import com.nexustools.knode.htmlparser.HtmlParser
import com.nexustools.knode.htmlparser.HtmlParserOptions
import kotlin.js.JsStatic

/**
 * Streaming `htmlparser2`-compatible HTML5 & XML parser exported to JavaScript/TypeScript.
 */
@JsExport
@JsName("HtmlParser")
class JsHtmlParser(
    handler: dynamic = null,
    options: dynamic = null
) {
    private val resolvedOptions: JsHtmlParserOptions = toJsHtmlParserOptions(options)

    @JsExport.Ignore
    val rawParser: HtmlParser = HtmlParser(
        handler = toCommonHtmlHandler(handler) { this },
        options = resolvedOptions.toCommon()
    )

    val options: JsHtmlParserOptions
        get() = resolvedOptions

    val startIndex: Int
        get() = rawParser.startIndex

    val endIndex: Int
        get() = rawParser.endIndex

    /**
     * Parses an incremental [chunk] of HTML or XML input.
     */
    fun write(chunk: String) {
        runHtmlParserAction { rawParser.write(chunk) }
    }

    /**
     * Completes parsing (optionally processing a final [chunk]), implied-closes any
     * remaining tags on the open stack, and emits `onEnd`.
     */
    fun end(chunk: String? = null) {
        runHtmlParserAction { rawParser.end(chunk) }
    }

    /**
     * Resets the parser and immediately parses a complete [html] document string.
     */
    fun parseComplete(html: String) {
        runHtmlParserAction { rawParser.parseComplete(html) }
    }

    /**
     * Resets all internal parser and tokenizer state for reuse across multiple documents.
     */
    fun reset() {
        runHtmlParserAction { rawParser.reset() }
    }

    /**
     * Pauses parsing immediately after the active callback returns.
     */
    fun pause() {
        rawParser.pause()
    }

    /**
     * Resumes parsing from the paused stream position and drains any queued chunks.
     */
    fun resume() {
        runHtmlParserAction { rawParser.resume() }
    }

    companion object {
        /**
         * Parses a complete HTML or XML string into a [JsDomDocument] tree.
         */
        @JsStatic
        fun parseDocument(html: String, options: dynamic = null): JsDomDocument =
            JsDomHandler.parseDocument(html, options)

        /**
         * Parses a strict XML string (`xmlMode = true`, CDATA & self-closing enabled) into a [JsDomDocument] tree.
         */
        @JsStatic
        fun parseXml(xml: String): JsDomDocument {
            val doc = DomHandler.parseDocument(xml, HtmlParserOptions(xmlMode = true))
            return JsDomNode.wrap(doc) as JsDomDocument
        }
    }
}
