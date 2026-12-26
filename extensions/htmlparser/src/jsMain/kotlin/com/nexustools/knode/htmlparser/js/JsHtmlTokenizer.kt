@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.HtmlParseException
import com.nexustools.knode.htmlparser.HtmlTokenizer

/**
 * Incremental streaming HTML5 & XML character state-machine tokenizer exported to JavaScript/TypeScript.
 *
 * Accepts either [JsHtmlTokenizerCallbacks] or [JsHtmlHandler] (or a plain JS callback object)
 * as the second constructor argument.
 */
@JsExport
@JsName("HtmlTokenizer")
class JsHtmlTokenizer(
    options: dynamic = null,
    callbacksOrHandler: dynamic = null
) {
    @JsExport.Ignore
    val rawTokenizer: HtmlTokenizer

    init {
        val commonOpts = toHtmlParserOptions(options)
        rawTokenizer = if (callbacksOrHandler == null || callbacksOrHandler === undefined) {
            HtmlTokenizer(commonOpts, JsHtmlTokenizerCallbacks().let { toCommonTokenizerCallbacks(it) })
        } else if (isTokenizerCallbacksTarget(callbacksOrHandler)) {
            HtmlTokenizer(commonOpts, toCommonTokenizerCallbacks(callbacksOrHandler))
        } else {
            val handler = toCommonHtmlHandler(callbacksOrHandler) {
                throwJsParseError(
                    HtmlParseException(
                        "onParserInit is not available when running HtmlTokenizer standalone",
                        code = "ERR_HTMLPARSER_TOKENIZER_INIT"
                    )
                )
            }
            HtmlTokenizer(commonOpts, handler!!)
        }
    }

    val isPaused: Boolean
        get() = rawTokenizer.isPaused

    /**
     * Feeds [chunk] incrementally into the tokenizer.
     */
    fun write(chunk: String) {
        runHtmlParserAction { rawTokenizer.write(chunk) }
    }

    /**
     * Signals end-of-stream (optionally processing a final [chunk]) and flushes any remaining open tokens.
     */
    fun end(chunk: String? = null) {
        runHtmlParserAction { rawTokenizer.end(chunk) }
    }

    /**
     * Pauses tokenization immediately after the current callback completes.
     */
    fun pause() {
        rawTokenizer.pause()
    }

    /**
     * Resumes tokenization from the exact saved character position and drains queued chunks.
     */
    fun resume() {
        runHtmlParserAction { rawTokenizer.resume() }
    }

    /**
     * Resets the tokenizer to its initial clean state so it can parse a new document.
     */
    fun reset() {
        runHtmlParserAction { rawTokenizer.reset() }
    }
}
