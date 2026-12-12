package com.nexustools.knode.htmlparser

/**
 * Streaming `htmlparser2`-compatible HTML5 & XML parser built on top of [HtmlTokenizer].
 *
 * Maintains the open-tag stack, enforces HTML5 void elements and implied closing tags,
 * handles `<svg>`/`<math>` foreign integration points, coordinates rawtext/RCDATA modes
 * (`<script>`, `<style>`, `<textarea>`, `<title>`, `<xmp>`), and dispatches lifecycle
 * callbacks to [handler].
 */
class HtmlParser(
    private val handler: HtmlHandler? = null,
    val options: HtmlParserOptions = HtmlParserOptions()
) {
    private val stack = mutableListOf<String>()
    private val foreignContext = mutableListOf<Boolean>()
    private val currentAttribs = LinkedHashMap<String, String>()

    private var openTagName: String? = null
    private var openTagLowerName: String = ""
    private var openTagStartIndex: Int = 0
    private var currentAttribName: String? = null
    private val currentAttribValue = StringBuilder()

    var startIndex: Int = 0
        private set

    var endIndex: Int = 0
        private set

    private val tokenizerCallbacks = ParserTokenizerCallbacks()
    private val tokenizer = HtmlTokenizer(options, tokenizerCallbacks)
    private val delegateTreeBuilder: Boolean
        get() = !options.xmlMode && handler is DomHandler

    init {
        handler?.onParserInit(this)
    }

    internal fun setForeignModeFromTreeBuilder(enabled: Boolean) {
        tokenizer.setForeignMode(enabled)
    }

    internal fun enterRawTextFromTreeBuilder(tagName: String) {
        tokenizer.enterRawText(tagName)
    }

    internal fun enterRcdataFromTreeBuilder(tagName: String) {
        tokenizer.enterRcdata(tagName)
    }

    /**
     * Parses an incremental [chunk] of HTML or XML input.
     */
    fun write(chunk: String) {
        tokenizer.write(chunk)
    }

    /**
     * Completes parsing (optionally processing a final [chunk]), implied-closes any
     * remaining tags on the open stack, and emits [HtmlHandler.onEnd].
     */
    fun end(chunk: String? = null) {
        tokenizer.end(chunk)
    }

    /**
     * Resets the parser and immediately parses a complete [html] document string.
     */
    fun parseComplete(html: String) {
        reset()
        end(html)
    }

    /**
     * Resets all internal parser and tokenizer state for reuse across multiple documents.
     */
    fun reset() {
        stack.clear()
        foreignContext.clear()
        currentAttribs.clear()
        openTagName = null
        openTagLowerName = ""
        currentAttribName = null
        currentAttribValue.clear()
        startIndex = 0
        endIndex = 0
        tokenizer.reset()
        handler?.onReset()
        handler?.onParserInit(this)
    }

    /**
     * Pauses parsing immediately after the active callback returns.
     */
    fun pause() {
        tokenizer.pause()
    }

    /**
     * Resumes parsing from the paused stream position and drains any queued chunks.
     */
    fun resume() {
        tokenizer.resume()
    }

    private fun handleOpenTagName(name: String, tagStart: Int, tagNameEnd: Int) {
        val resolvedName = if (options.lowerCaseTags) name.lowercase() else name
        val lower = resolvedName.lowercase()

        if (!options.xmlMode && !delegateTreeBuilder) {
            autoCloseImpliedForOpening(lower, tagStart)
        }

        startIndex = tagStart
        endIndex = tagNameEnd
        openTagStartIndex = tagStart
        openTagName = resolvedName
        openTagLowerName = lower
        currentAttribs.clear()
        currentAttribName = null
        currentAttribValue.clear()
        handler?.onOpenTagName(resolvedName)
    }

    private fun autoCloseImpliedForOpening(openingLower: String, tagStart: Int) {
        val closeTargets = impliedCloseTargetsForOpening(openingLower) ?: return
        while (stack.isNotEmpty()) {
            val top = stack.last()
            val topLower = top.lowercase()
            if (topLower !in closeTargets) break
            // Preserve implied end index right before the opening '<' of the new tag
            endIndex = (tagStart - 1).coerceAtLeast(0)
            popAndEmitClose(isImplied = true)
        }
    }

    private fun handleAttribName(name: String) {
        currentAttribName = if (options.lowerCaseAttributeNames) name.lowercase() else name
        currentAttribValue.clear()
    }

    private fun handleAttribData(data: String) {
        currentAttribValue.append(data)
    }

    private fun handleAttribEnd(quote: String?) {
        val attrName = currentAttribName ?: return
        val attrValue = currentAttribValue.toString()
        currentAttribName = null
        currentAttribValue.clear()
        if (!currentAttribs.containsKey(attrName)) {
            currentAttribs[attrName] = attrValue
        }
        handler?.onAttribute(attrName, attrValue, quote)
    }

    private fun handleOpenTagEnd(endIdx: Int, selfClosing: Boolean) {
        val tag = openTagName ?: return
        val lower = openTagLowerName
        val attribsSnapshot = LinkedHashMap(currentAttribs)

        openTagName = null
        openTagLowerName = ""
        currentAttribs.clear()
        startIndex = openTagStartIndex
        endIndex = endIdx

        val inForeignBefore = if (delegateTreeBuilder) {
            tokenizer.isForeignMode
        } else {
            foreignContext.lastOrNull() == true
        }
        val selfClosingRecognized = selfClosing && (
            options.xmlMode || options.recognizeSelfClosing || inForeignBefore
        )

        handler?.onOpenTag(tag, attribsSnapshot, isImplied = false)

        if (selfClosingRecognized) {
            val isHtmlVoid = !options.xmlMode && !inForeignBefore && lower in VOID_ELEMENTS
            handler?.onCloseTag(tag, isImplied = isHtmlVoid)
            startIndex = endIdx + 1
            return
        }

        if (!options.xmlMode && !inForeignBefore && lower in VOID_ELEMENTS) {
            handler?.onCloseTag(tag, isImplied = true)
            startIndex = endIdx + 1
            return
        }

        val childForeign = if (options.xmlMode) {
            false
        } else if (lower == "svg" || lower == "math") {
            true
        } else if (inForeignBefore) {
            if (lower in HTML_INTEGRATION_POINTS) {
                false
            } else if (lower == "annotation-xml") {
                val enc = attribsSnapshot.entries
                    .firstOrNull { it.key.equals("encoding", ignoreCase = true) }
                    ?.value
                    ?.trim()
                    ?.lowercase()
                enc != "text/html" && enc != "application/xhtml+xml"
            } else {
                true
            }
        } else {
            false
        }

        if (!delegateTreeBuilder) {
            stack.add(tag)
            foreignContext.add(childForeign)
            tokenizer.setForeignMode(childForeign)
        }

        if (!options.xmlMode && !inForeignBefore) {
            when (lower) {
                "script", "style", "xmp" -> tokenizer.enterRawText(lower)
                "textarea", "title" -> tokenizer.enterRcdata(lower)
            }
        }
    }

    private fun handleCloseTag(rawName: String, closeStart: Int, closeEnd: Int) {
        val resolvedName = if (options.lowerCaseTags) rawName.lowercase() else rawName
        val lower = resolvedName.lowercase()

        startIndex = closeStart
        endIndex = closeEnd

        if (delegateTreeBuilder) {
            handler?.onCloseTag(resolvedName, isImplied = false)
            return
        }

        if (!options.xmlMode && lower in VOID_ELEMENTS) {
            // Browser HTML5 recovery for unmatched </br> vs ignoring void closing tags
            if (lower == "br") {
                handler?.onOpenTagName(resolvedName)
                handler?.onOpenTag(resolvedName, emptyMap(), isImplied = true)
                handler?.onCloseTag(resolvedName, isImplied = false)
            }
            return
        }

        var matchIdx = -1
        for (i in stack.lastIndex downTo 0) {
            val candidate = stack[i]
            val matches = if (options.xmlMode) {
                candidate == resolvedName
            } else {
                candidate.equals(resolvedName, ignoreCase = true)
            }
            if (matches) {
                matchIdx = i
                break
            }
        }

        if (matchIdx >= 0) {
            while (stack.size - 1 > matchIdx) {
                popAndEmitClose(isImplied = true)
            }
            popAndEmitClose(isImplied = false)
        } else if (!options.xmlMode && lower == "p") {
            // HTML5 stray </p> synthesizes an empty <p>
            handler?.onOpenTagName(resolvedName)
            handler?.onOpenTag(resolvedName, emptyMap(), isImplied = true)
            handler?.onCloseTag(resolvedName, isImplied = false)
        }
    }

    private fun popAndEmitClose(isImplied: Boolean) {
        if (stack.isEmpty()) return
        val popped = stack.removeAt(stack.lastIndex)
        if (foreignContext.isNotEmpty()) {
            foreignContext.removeAt(foreignContext.lastIndex)
        }
        tokenizer.setForeignMode(foreignContext.lastOrNull() == true)
        handler?.onCloseTag(popped, isImplied = isImplied)
    }

    private fun handleEnd() {
        if (!delegateTreeBuilder) {
            while (stack.isNotEmpty()) {
                popAndEmitClose(isImplied = true)
            }
        }
        handler?.onEnd()
    }

    private inner class ParserTokenizerCallbacks : HtmlTokenizerCallbacks {
        override fun onText(data: String, startIndex: Int, endIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            this@HtmlParser.endIndex = endIndex
            handler?.onText(data)
        }

        override fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) {
            handleOpenTagName(name, startIndex, endIndex)
        }

        override fun onAttribName(name: String, startIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            handleAttribName(name)
        }

        override fun onAttribData(data: String) {
            handleAttribData(data)
        }

        override fun onAttribEnd(quote: String?, endIndex: Int) {
            handleAttribEnd(quote)
        }

        override fun onOpenTagEnd(endIndex: Int) {
            handleOpenTagEnd(endIndex, selfClosing = false)
        }

        override fun onSelfClosingTag(endIndex: Int) {
            handleOpenTagEnd(endIndex, selfClosing = true)
        }

        override fun onCloseTag(name: String, startIndex: Int, endIndex: Int) {
            handleCloseTag(name, startIndex, endIndex)
        }

        override fun onDeclaration(data: String, startIndex: Int, endIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            this@HtmlParser.endIndex = endIndex
            val ws = data.indexOfFirst { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '/' }
            val rawName = if (ws < 0) data else data.substring(0, ws)
            val piName = "!" + if (options.lowerCaseTags) rawName.lowercase() else rawName
            handler?.onProcessingInstruction(piName, "!$data")
        }

        override fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            this@HtmlParser.endIndex = endIndex
            val ws = data.indexOfFirst { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '/' }
            val rawName = if (ws < 0) data else data.substring(0, ws)
            val piName = if (options.lowerCaseTags) rawName.lowercase() else rawName
            handler?.onProcessingInstruction(piName, data)
        }

        override fun onComment(data: String, startIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            handler?.onComment(data)
        }

        override fun onCommentEnd(endIndex: Int) {
            this@HtmlParser.endIndex = endIndex
            handler?.onCommentEnd()
        }

        override fun onCdataStart(startIndex: Int) {
            this@HtmlParser.startIndex = startIndex
            handler?.onCdataStart()
        }

        override fun onCdataEnd(endIndex: Int) {
            this@HtmlParser.endIndex = endIndex
            handler?.onCdataEnd()
        }

        override fun onEnd() {
            handleEnd()
        }
    }

    companion object {
        internal val VOID_ELEMENTS: Set<String> = hashSetOf(
            "area",
            "base",
            "basefont",
            "br",
            "col",
            "embed",
            "frame",
            "hr",
            "img",
            "input",
            "link",
            "meta",
            "param",
            "source",
            "track",
            "wbr"
        )

        private val HTML_INTEGRATION_POINTS: Set<String> = hashSetOf(
            "foreignobject",
            "desc",
            "title",
            "mi",
            "mo",
            "mn",
            "ms",
            "mtext"
        )

        private val P_AUTO_CLOSERS: Set<String> = hashSetOf(
            "p",
            "address",
            "article",
            "aside",
            "blockquote",
            "details",
            "div",
            "dl",
            "fieldset",
            "figcaption",
            "figure",
            "footer",
            "form",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "header",
            "hgroup",
            "hr",
            "main",
            "menu",
            "nav",
            "ol",
            "pre",
            "section",
            "summary",
            "table",
            "ul"
        )

        private val TABLE_SECTION_CLOSERS: Set<String> = hashSetOf(
            "colgroup",
            "caption",
            "thead",
            "tbody",
            "tfoot",
            "tr",
            "td",
            "th"
        )

        private val CELL_CLOSERS: Set<String> = hashSetOf("td", "th")
        private val TR_CLOSERS: Set<String> = hashSetOf("tr", "td", "th", "colgroup", "caption")
        private val DT_DD_CLOSERS: Set<String> = hashSetOf("dt", "dd")
        private val LI_CLOSERS: Set<String> = hashSetOf("li")
        private val OPTION_CLOSERS: Set<String> = hashSetOf("option")
        private val OPTGROUP_CLOSERS: Set<String> = hashSetOf("option", "optgroup")
        private val COLGROUP_CAPTION_CLOSERS: Set<String> = hashSetOf("colgroup", "caption")
        private val HEAD_CLOSERS: Set<String> = hashSetOf("head")
        private val RUBY_CLOSERS: Set<String> = hashSetOf("rb", "rt", "rp", "rtc")
        private val P_ONLY: Set<String> = hashSetOf("p")

        private fun impliedCloseTargetsForOpening(openingLower: String): Set<String>? = when (openingLower) {
            "li" -> LI_CLOSERS
            "dt", "dd" -> DT_DD_CLOSERS
            "option" -> OPTION_CLOSERS
            "optgroup" -> OPTGROUP_CLOSERS
            "td", "th" -> CELL_CLOSERS
            "tr" -> TR_CLOSERS
            "colgroup", "caption" -> COLGROUP_CAPTION_CLOSERS
            "thead", "tbody", "tfoot" -> TABLE_SECTION_CLOSERS
            "body" -> HEAD_CLOSERS
            "rb", "rt", "rtc", "rp" -> RUBY_CLOSERS
            in P_AUTO_CLOSERS -> P_ONLY
            else -> null
        }
    }
}
