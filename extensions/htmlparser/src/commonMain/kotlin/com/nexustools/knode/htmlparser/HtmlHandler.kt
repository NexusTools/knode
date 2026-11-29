package com.nexustools.knode.htmlparser

/**
 * Streaming callback interface matching `htmlparser2`'s handler lifecycle.
 *
 * Implement only the callbacks you need; all methods provide default no-op implementations.
 */
interface HtmlHandler {
    /**
     * Called when an [HtmlParser] binds to this handler or resets.
     */
    fun onParserInit(parser: HtmlParser) {}

    /**
     * Called when [HtmlParser.reset] resets parser state.
     */
    fun onReset() {}

    /**
     * Called when [HtmlParser.end] completes parsing all input.
     */
    fun onEnd() {}

    /**
     * Called when an unrecoverable parsing or callback error is reported.
     */
    fun onError(error: Throwable) {}

    /**
     * Called as soon as an opening tag's name is parsed, before its attributes.
     */
    fun onOpenTagName(name: String) {}

    /**
     * Called for each attribute parsed on the current opening tag.
     *
     * [quote] is `"\""` for double-quoted values, `"'"` for single-quoted values,
     * or `null` for unquoted or valueless boolean attributes.
     */
    fun onAttribute(name: String, value: String, quote: String? = null) {}

    /**
     * Called when an opening tag is complete (`>` or `/>`), or synthesized via [isImplied].
     */
    fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean = false) {}

    /**
     * Called for decoded text, RCDATA, rawtext, or CDATA text segments.
     */
    fun onText(data: String) {}

    /**
     * Called when a tag is closed explicitly, self-closed, or auto-closed ([isImplied] = `true`).
     */
    fun onCloseTag(name: String, isImplied: Boolean = false) {}

    /**
     * Called with comment content inside `<!-- ... -->` (may be called multiple times across chunks).
     */
    fun onComment(data: String) {}

    /**
     * Called when the closing `-->` (or EOF) of a comment is reached.
     */
    fun onCommentEnd() {}

    /**
     * Called when `<![CDATA[` opens a CDATA section.
     */
    fun onCdataStart() {}

    /**
     * Called when `]]>` (or EOF) closes a CDATA section.
     */
    fun onCdataEnd() {}

    /**
     * Called for `<!DOCTYPE ...>` declarations (`name = "!doctype"`) and `<?...?>` processing
     * instructions (`name = "?xml"`, etc.), matching `htmlparser2` conventions.
     */
    fun onProcessingInstruction(name: String, data: String) {}
}
