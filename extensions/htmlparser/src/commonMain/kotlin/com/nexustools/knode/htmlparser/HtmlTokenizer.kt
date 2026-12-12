package com.nexustools.knode.htmlparser

/**
 * Incremental streaming HTML5 & XML character state-machine tokenizer.
 *
 * Processes arbitrarily split string chunks (even 1 character/byte at a time) across tags,
 * attributes, named/numeric entities, comments, CDATA sections, processing instructions,
 * declarations, and rawtext/RCDATA blocks (`<script>`, `<style>`, `<textarea>`, `<title>`, `<xmp>`)
 * without buffering the entire document.
 */
class HtmlTokenizer internal constructor(
    private var options: HtmlParserOptions,
    private val callbacks: HtmlTokenizerCallbacks
) {
    /**
     * Public constructor wiring low-level tokenizer events directly to an [HtmlHandler].
     */
    constructor(
        options: HtmlParserOptions = HtmlParserOptions(),
        handler: HtmlHandler
    ) : this(options, HandlerCallbackAdapter(handler, options))

    private var state: HtmlTokenizerState = HtmlTokenizerState.TEXT
    private var running: Boolean = true
    private var endedPending: Boolean = false
    private var finished: Boolean = false
    private var xmlMode: Boolean = options.xmlMode
    private var decodeEntities: Boolean = options.decodeEntities
    private var recognizeCdata: Boolean = options.recognizeCDATA
    private var foreignMode: Boolean = false

    private val pendingChunks = ArrayDeque<String>()
    private var activeChunk: String? = null
    private var activePos: Int = 0
    private var globalIndex: Int = 0
    private var lastCharWasCr: Boolean = false

    // Token buffers (strictly bounded to active token slice / current chunk)
    private var tokenStartIndex: Int = 0
    private val nameBuffer = StringBuilder()
    private val textBuffer = StringBuilder()
    private var textSegmentStart: Int = -1
    private val attrBuffer = StringBuilder()
    private var attrStartIndex: Int = 0
    private var attrQuote: String? = null
    private val declBuffer = StringBuilder()
    private val piBuffer = StringBuilder()
    private var piSawQuestion: Boolean = false

    // CDATA matching & terminator state
    private var cdataMatchIndex: Int = 0
    private var cdataEndState: Int = 0
    private var commentStartedEmitting: Boolean = false

    // Special rawtext / RCDATA closing tag matcher
    private var specialEndTarget: String = ""
    private var specialMatchPos: Int = 0
    private val specialSeenRaw = StringBuilder()
    private var specialTagStartIndex: Int = 0

    // Entity decoder state (max named entity length = 32)
    private var entityReturnState: HtmlTokenizerState = HtmlTokenizerState.TEXT
    private var entityInAttribute: Boolean = false
    private var entityStartIndex: Int = 0
    private var entityTrieNode: Int = 0
    private var entityMatchedValue: String? = null
    private var entityMatchedLen: Int = 0
    private var entityMatchedWithSemi: Boolean = false
    private val entityRawBuffer = StringBuilder()
    private var entityNumericHex: Boolean = false
    private var entityNumericHasDigits: Boolean = false
    private var entityCodePoint: Long = 0L

    val isPaused: Boolean
        get() = !running

    /**
     * Feeds [chunk] incrementally into the tokenizer. If currently paused, [chunk] is queued
     * until [resume] is called.
     */
    fun write(chunk: String) {
        if (finished) {
            throw HtmlParseException("Cannot write after tokenizer has ended", code = "ERR_HTMLPARSER_ENDED")
        }
        if (chunk.isEmpty()) return
        pendingChunks.addLast(chunk)
        if (running) {
            drain()
        }
    }

    /**
     * Signals end-of-stream (optionally processing a final [chunk]) and flushes any remaining open tokens.
     */
    fun end(chunk: String? = null) {
        if (finished) return
        if (chunk != null && chunk.isNotEmpty()) {
            pendingChunks.addLast(chunk)
        }
        endedPending = true
        if (running) {
            drain()
            if (running && activeChunk == null && pendingChunks.isEmpty()) {
                finishInternal()
            }
        }
    }

    /**
     * Pauses tokenization immediately after the current callback completes.
     */
    fun pause() {
        running = false
    }

    /**
     * Resumes tokenization from the exact saved character position and drains queued chunks.
     */
    fun resume() {
        if (running) return
        running = true
        drain()
        if (running && endedPending && activeChunk == null && pendingChunks.isEmpty() && !finished) {
            finishInternal()
        }
    }

    /**
     * Resets the tokenizer to its initial clean state so it can parse a new document.
     */
    fun reset() {
        state = HtmlTokenizerState.TEXT
        running = true
        endedPending = false
        finished = false
        xmlMode = options.xmlMode
        decodeEntities = options.decodeEntities
        recognizeCdata = options.recognizeCDATA
        foreignMode = false
        pendingChunks.clear()
        activeChunk = null
        activePos = 0
        globalIndex = 0
        lastCharWasCr = false
        tokenStartIndex = 0
        nameBuffer.clear()
        textBuffer.clear()
        textSegmentStart = -1
        attrBuffer.clear()
        attrStartIndex = 0
        attrQuote = null
        declBuffer.clear()
        piBuffer.clear()
        piSawQuestion = false
        cdataMatchIndex = 0
        cdataEndState = 0
        commentStartedEmitting = false
        specialEndTarget = ""
        specialMatchPos = 0
        specialSeenRaw.clear()
        specialTagStartIndex = 0
        resetEntityState()
    }

    internal fun updateOptions(newOptions: HtmlParserOptions) {
        options = newOptions
        xmlMode = newOptions.xmlMode
        decodeEntities = newOptions.decodeEntities
        recognizeCdata = newOptions.recognizeCDATA
    }

    internal val isForeignMode: Boolean
        get() = foreignMode

    internal fun setForeignMode(enabled: Boolean) {
        foreignMode = enabled
    }

    internal fun enterRawText(tagName: String) {
        specialEndTarget = "</" + tagName.lowercase()
        specialMatchPos = 0
        specialSeenRaw.clear()
        state = HtmlTokenizerState.IN_SPECIAL_RAW_TEXT
    }

    internal fun enterRcdata(tagName: String) {
        specialEndTarget = "</" + tagName.lowercase()
        specialMatchPos = 0
        specialSeenRaw.clear()
        state = HtmlTokenizerState.IN_SPECIAL_RCDATA
    }

    private fun drain() {
        while (running) {
            val chunk = activeChunk ?: if (pendingChunks.isNotEmpty()) {
                val next = pendingChunks.removeFirst()
                activeChunk = next
                activePos = 0
                next
            } else {
                break
            }

            while (running && activePos < chunk.length) {
                val rawChar = chunk[activePos]
                if (lastCharWasCr && rawChar == '\n') {
                    lastCharWasCr = false
                    activePos++
                    globalIndex++
                    continue
                }
                lastCharWasCr = false
                val normalized = if (rawChar == '\r') '\n' else rawChar
                stepChar(normalized)
            }

            if (activePos >= chunk.length) {
                flushAtChunkBoundary()
                activeChunk = null
                activePos = 0
            }
        }
    }

    private fun consume() {
        val raw = activeChunk?.getOrNull(activePos)
        activePos++
        globalIndex++
        lastCharWasCr = (raw == '\r')
    }

    private fun stepChar(c: Char) {
        when (state) {
            HtmlTokenizerState.TEXT -> stepText(c)
            HtmlTokenizerState.BEFORE_TAG_NAME -> stepBeforeTagName(c)
            HtmlTokenizerState.IN_TAG_NAME -> stepInTagName(c)
            HtmlTokenizerState.IN_SELF_CLOSING_TAG -> stepInSelfClosingTag(c)
            HtmlTokenizerState.BEFORE_CLOSING_TAG_NAME -> stepBeforeClosingTagName(c)
            HtmlTokenizerState.IN_CLOSING_TAG_NAME -> stepInClosingTagName(c)
            HtmlTokenizerState.AFTER_CLOSING_TAG_NAME -> stepAfterClosingTagName(c)
            HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME -> stepBeforeAttributeName(c)
            HtmlTokenizerState.IN_ATTRIBUTE_NAME -> stepInAttributeName(c)
            HtmlTokenizerState.AFTER_ATTRIBUTE_NAME -> stepAfterAttributeName(c)
            HtmlTokenizerState.BEFORE_ATTRIBUTE_VALUE -> stepBeforeAttributeValue(c)
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_DQ -> stepInAttributeValueQuoted(c, '"')
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_SQ -> stepInAttributeValueQuoted(c, '\'')
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_NQ -> stepInAttributeValueNq(c)
            HtmlTokenizerState.BEFORE_DECLARATION -> stepBeforeDeclaration(c)
            HtmlTokenizerState.IN_DECLARATION -> stepInDeclaration(c)
            HtmlTokenizerState.BEFORE_CDATA -> stepBeforeCdata(c)
            HtmlTokenizerState.IN_CDATA -> stepInCdata(c)
            HtmlTokenizerState.BEFORE_COMMENT -> stepBeforeComment(c)
            HtmlTokenizerState.IN_COMMENT_START -> stepInCommentStart(c)
            HtmlTokenizerState.IN_COMMENT_START_DASH -> stepInCommentStartDash(c)
            HtmlTokenizerState.IN_COMMENT -> stepInComment(c)
            HtmlTokenizerState.IN_COMMENT_DASH1 -> stepInCommentDash1(c)
            HtmlTokenizerState.IN_COMMENT_DASH2 -> stepInCommentDash2(c)
            HtmlTokenizerState.IN_COMMENT_BANG -> stepInCommentBang(c)
            HtmlTokenizerState.IN_SPECIAL_COMMENT -> stepInSpecialComment(c)
            HtmlTokenizerState.IN_PROCESSING_INSTRUCTION -> stepInProcessingInstruction(c)
            HtmlTokenizerState.IN_SPECIAL_RAW_TEXT -> stepInSpecial(c, isRcdata = false)
            HtmlTokenizerState.IN_SPECIAL_RCDATA -> stepInSpecial(c, isRcdata = true)
            HtmlTokenizerState.ENTITY_START -> stepEntityStart(c)
            HtmlTokenizerState.ENTITY_NUMERIC_START -> stepEntityNumericStart(c)
            HtmlTokenizerState.ENTITY_HEX_START -> stepEntityHexStart(c)
            HtmlTokenizerState.ENTITY_DEC -> stepEntityDigits(c, isHex = false)
            HtmlTokenizerState.ENTITY_HEX -> stepEntityDigits(c, isHex = true)
            HtmlTokenizerState.ENTITY_NAMED -> stepEntityNamed(c)
        }
    }

    private fun stepText(c: Char) {
        when {
            c == '<' -> {
                val endIdx = globalIndex - 1
                flushTextBuffer(endIdx)
                tokenStartIndex = globalIndex
                state = HtmlTokenizerState.BEFORE_TAG_NAME
                consume()
            }
            c == '&' && decodeEntities -> {
                val endIdx = globalIndex - 1
                flushTextBuffer(endIdx)
                startEntity(HtmlTokenizerState.TEXT, inAttribute = false)
                consume()
            }
            else -> {
                appendTextChar(c, globalIndex)
                consume()
            }
        }
    }

    private fun stepBeforeTagName(c: Char) {
        when {
            c == '/' -> {
                state = HtmlTokenizerState.BEFORE_CLOSING_TAG_NAME
                consume()
            }
            c == '!' -> {
                state = HtmlTokenizerState.BEFORE_DECLARATION
                consume()
            }
            c == '?' -> {
                if (!xmlMode) {
                    // WHATWG §13.2.5.10: '<?' in HTML mode enters bogus comment state keeping leading '?'
                    textBuffer.clear()
                    textBuffer.append('?')
                    textSegmentStart = tokenStartIndex
                    commentStartedEmitting = false
                    state = HtmlTokenizerState.IN_SPECIAL_COMMENT
                } else {
                    piBuffer.clear()
                    piBuffer.append('?')
                    piSawQuestion = false
                    state = HtmlTokenizerState.IN_PROCESSING_INSTRUCTION
                }
                consume()
            }
            c == '<' -> {
                val ltIndex = tokenStartIndex
                tokenStartIndex = globalIndex
                consume()
                callbacks.onText("<", ltIndex, ltIndex)
            }
            isTagStartChar(c) -> {
                nameBuffer.clear()
                nameBuffer.append(c)
                state = HtmlTokenizerState.IN_TAG_NAME
                consume()
            }
            else -> {
                val ltIndex = tokenStartIndex
                state = HtmlTokenizerState.TEXT
                // Do not consume c; re-process c in TEXT after emitting literal '<'
                callbacks.onText("<", ltIndex, ltIndex)
            }
        }
    }

    private fun stepInTagName(c: Char) {
        when {
            c == '/' -> {
                val tag = takeName()
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.IN_SELF_CLOSING_TAG
                consume()
                callbacks.onOpenTagName(tag, startIdx, endIdx)
            }
            c == '>' -> {
                val tag = takeName()
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onOpenTagName(tag, startIdx, endIdx)
                if (running) {
                    callbacks.onOpenTagEnd(endIdx)
                }
            }
            isHtmlWhitespace(c) -> {
                val tag = takeName()
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME
                consume()
                callbacks.onOpenTagName(tag, startIdx, endIdx)
            }
            else -> {
                nameBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepInSelfClosingTag(c: Char) {
        when {
            c == '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onSelfClosingTag(endIdx)
            }
            c == '/' -> {
                consume()
            }
            isHtmlWhitespace(c) -> {
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME
                consume()
            }
            else -> {
                nameBuffer.clear()
                nameBuffer.append(c)
                attrStartIndex = globalIndex
                state = HtmlTokenizerState.IN_ATTRIBUTE_NAME
                consume()
            }
        }
    }

    private fun stepBeforeClosingTagName(c: Char) {
        when {
            c == '>' -> {
                state = HtmlTokenizerState.TEXT
                consume()
            }
            isHtmlWhitespace(c) -> {
                consume()
            }
            isClosingTagStartChar(c) -> {
                nameBuffer.clear()
                nameBuffer.append(c)
                state = HtmlTokenizerState.IN_CLOSING_TAG_NAME
                consume()
            }
            else -> {
                // HTML5 bogus comment recovery for malformed closing tags like </123> or </!>
                textBuffer.clear()
                textSegmentStart = tokenStartIndex
                commentStartedEmitting = false
                state = HtmlTokenizerState.IN_SPECIAL_COMMENT
            }
        }
    }

    private fun stepInClosingTagName(c: Char) {
        when {
            c == '>' -> {
                val tag = takeName()
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onCloseTag(tag, startIdx, endIdx)
            }
            isHtmlWhitespace(c) -> {
                state = HtmlTokenizerState.AFTER_CLOSING_TAG_NAME
                consume()
            }
            else -> {
                nameBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepAfterClosingTagName(c: Char) {
        if (c == '>') {
            val tag = takeName()
            val startIdx = tokenStartIndex
            val endIdx = globalIndex
            state = HtmlTokenizerState.TEXT
            consume()
            callbacks.onCloseTag(tag, startIdx, endIdx)
        } else {
            consume()
        }
    }

    private fun stepBeforeAttributeName(c: Char) {
        when {
            c == '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onOpenTagEnd(endIdx)
            }
            c == '/' -> {
                state = HtmlTokenizerState.IN_SELF_CLOSING_TAG
                consume()
            }
            isHtmlWhitespace(c) -> {
                consume()
            }
            else -> {
                nameBuffer.clear()
                nameBuffer.append(c)
                attrStartIndex = globalIndex
                state = HtmlTokenizerState.IN_ATTRIBUTE_NAME
                consume()
            }
        }
    }

    private fun stepInAttributeName(c: Char) {
        when {
            c == '=' -> {
                val attrName = takeName()
                val startIdx = attrStartIndex
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_VALUE
                consume()
                callbacks.onAttribName(attrName, startIdx)
            }
            c == '/' -> {
                val attrName = takeName()
                val startIdx = attrStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.IN_SELF_CLOSING_TAG
                consume()
                callbacks.onAttribName(attrName, startIdx)
                if (running) {
                    callbacks.onAttribEnd(null, endIdx)
                }
            }
            c == '>' -> {
                val attrName = takeName()
                val startIdx = attrStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onAttribName(attrName, startIdx)
                if (running) {
                    callbacks.onAttribEnd(null, endIdx)
                }
                if (running) {
                    callbacks.onOpenTagEnd(endIdx)
                }
            }
            isHtmlWhitespace(c) -> {
                val attrName = takeName()
                val startIdx = attrStartIndex
                state = HtmlTokenizerState.AFTER_ATTRIBUTE_NAME
                consume()
                callbacks.onAttribName(attrName, startIdx)
            }
            else -> {
                nameBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepAfterAttributeName(c: Char) {
        when {
            c == '=' -> {
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_VALUE
                consume()
            }
            c == '/' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.IN_SELF_CLOSING_TAG
                consume()
                callbacks.onAttribEnd(null, endIdx)
            }
            c == '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onAttribEnd(null, endIdx)
                if (running) {
                    callbacks.onOpenTagEnd(endIdx)
                }
            }
            isHtmlWhitespace(c) -> {
                consume()
            }
            else -> {
                val endIdx = globalIndex - 1
                nameBuffer.clear()
                nameBuffer.append(c)
                attrStartIndex = globalIndex
                state = HtmlTokenizerState.IN_ATTRIBUTE_NAME
                consume()
                callbacks.onAttribEnd(null, endIdx)
            }
        }
    }

    private fun stepBeforeAttributeValue(c: Char) {
        when {
            isHtmlWhitespace(c) -> {
                consume()
            }
            c == '"' -> {
                attrQuote = "\""
                attrBuffer.clear()
                state = HtmlTokenizerState.IN_ATTRIBUTE_VALUE_DQ
                consume()
            }
            c == '\'' -> {
                attrQuote = "'"
                attrBuffer.clear()
                state = HtmlTokenizerState.IN_ATTRIBUTE_VALUE_SQ
                consume()
            }
            c == '>' -> {
                val endIdx = globalIndex
                attrQuote = null
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onAttribEnd(null, endIdx)
                if (running) {
                    callbacks.onOpenTagEnd(endIdx)
                }
            }
            else -> {
                attrQuote = null
                attrBuffer.clear()
                state = HtmlTokenizerState.IN_ATTRIBUTE_VALUE_NQ
                // Re-process c in IN_ATTRIBUTE_VALUE_NQ
            }
        }
    }

    private fun stepInAttributeValueQuoted(c: Char, quoteChar: Char) {
        when {
            c == quoteChar -> {
                val endIdx = globalIndex
                val q = attrQuote
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME
                consume()
                flushAttrBuffer()
                if (running) {
                    callbacks.onAttribEnd(q, endIdx)
                }
            }
            c == '&' && decodeEntities -> {
                val returnState = if (quoteChar == '"') {
                    HtmlTokenizerState.IN_ATTRIBUTE_VALUE_DQ
                } else {
                    HtmlTokenizerState.IN_ATTRIBUTE_VALUE_SQ
                }
                flushAttrBuffer()
                startEntity(returnState, inAttribute = true)
                consume()
            }
            else -> {
                attrBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepInAttributeValueNq(c: Char) {
        when {
            isHtmlWhitespace(c) -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME
                consume()
                flushAttrBuffer()
                if (running) {
                    callbacks.onAttribEnd(null, endIdx)
                }
            }
            c == '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                flushAttrBuffer()
                if (running) {
                    callbacks.onAttribEnd(null, endIdx)
                }
                if (running) {
                    callbacks.onOpenTagEnd(endIdx)
                }
            }
            c == '&' && decodeEntities -> {
                flushAttrBuffer()
                startEntity(HtmlTokenizerState.IN_ATTRIBUTE_VALUE_NQ, inAttribute = true)
                consume()
            }
            else -> {
                attrBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepBeforeDeclaration(c: Char) {
        when (c) {
            '[' -> {
                if (recognizeCdata || xmlMode || foreignMode) {
                    cdataMatchIndex = 0
                    state = HtmlTokenizerState.BEFORE_CDATA
                } else {
                    // WHATWG §13.2.5.41: '<![CDATA[...]]>' outside foreign content emits a bogus comment
                    textBuffer.clear()
                    textBuffer.append('[')
                    textSegmentStart = tokenStartIndex
                    commentStartedEmitting = false
                    state = HtmlTokenizerState.IN_SPECIAL_COMMENT
                }
                consume()
            }
            '-' -> {
                state = HtmlTokenizerState.BEFORE_COMMENT
                consume()
            }
            else -> {
                declBuffer.clear()
                state = HtmlTokenizerState.IN_DECLARATION
                // Re-process c in IN_DECLARATION
            }
        }
    }

    private fun stepInDeclaration(c: Char) {
        if (c == '>') {
            val data = declBuffer.toString()
            declBuffer.clear()
            val startIdx = tokenStartIndex
            val endIdx = globalIndex
            state = HtmlTokenizerState.TEXT
            consume()
            callbacks.onDeclaration(data, startIdx, endIdx)
        } else {
            declBuffer.append(c)
            consume()
        }
    }

    private fun stepBeforeCdata(c: Char) {
        val target = "CDATA["
        if (c == target[cdataMatchIndex]) {
            cdataMatchIndex++
            consume()
            if (cdataMatchIndex == target.length) {
                cdataEndState = 0
                textBuffer.clear()
                textSegmentStart = globalIndex
                state = HtmlTokenizerState.IN_CDATA
                callbacks.onCdataStart(tokenStartIndex)
            }
        } else {
            declBuffer.clear()
            declBuffer.append('[')
            declBuffer.append(target, 0, cdataMatchIndex)
            state = HtmlTokenizerState.IN_DECLARATION
            // Re-process c in IN_DECLARATION
        }
    }

    private fun stepInCdata(c: Char) {
        when (cdataEndState) {
            0 -> {
                if (c == ']') {
                    cdataEndState = 1
                } else {
                    appendTextChar(c, globalIndex)
                }
                consume()
            }
            1 -> {
                if (c == ']') {
                    cdataEndState = 2
                } else {
                    appendTextChar(']', globalIndex - 1)
                    appendTextChar(c, globalIndex)
                    cdataEndState = 0
                }
                consume()
            }
            else -> {
                when (c) {
                    '>' -> {
                        val textEnd = globalIndex - 3
                        val cdataEnd = globalIndex
                        cdataEndState = 0
                        state = HtmlTokenizerState.TEXT
                        consume()
                        flushTextBuffer(textEnd)
                        if (running) {
                            callbacks.onCdataEnd(cdataEnd)
                        }
                    }
                    ']' -> {
                        appendTextChar(']', globalIndex - 2)
                        consume()
                    }
                    else -> {
                        appendTextChar(']', globalIndex - 2)
                        appendTextChar(']', globalIndex - 1)
                        appendTextChar(c, globalIndex)
                        cdataEndState = 0
                        consume()
                    }
                }
            }
        }
    }

    private fun stepBeforeComment(c: Char) {
        if (c == '-') {
            textBuffer.clear()
            textSegmentStart = tokenStartIndex
            commentStartedEmitting = false
            state = HtmlTokenizerState.IN_COMMENT_START
            consume()
        } else {
            textBuffer.clear()
            textBuffer.append('-')
            textSegmentStart = tokenStartIndex
            commentStartedEmitting = false
            state = HtmlTokenizerState.IN_SPECIAL_COMMENT
            // Re-process c in IN_SPECIAL_COMMENT
        }
    }

    private fun stepInSpecialComment(c: Char) {
        if (c == '>') {
            val endIdx = globalIndex
            state = HtmlTokenizerState.TEXT
            consume()
            flushCommentBuffer(forceIfNeverEmitted = true)
            if (running) {
                callbacks.onCommentEnd(endIdx)
            }
        } else {
            textBuffer.append(c)
            consume()
        }
    }

    private fun stepInCommentStart(c: Char) {
        when {
            !xmlMode && c == '>' -> {
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onComment("", startIdx)
                if (running) {
                    callbacks.onCommentEnd(endIdx)
                }
            }
            !xmlMode && c == '-' -> {
                state = HtmlTokenizerState.IN_COMMENT_START_DASH
                consume()
            }
            else -> {
                state = HtmlTokenizerState.IN_COMMENT
                // Re-process c in IN_COMMENT
            }
        }
    }

    private fun stepInCommentStartDash(c: Char) {
        when {
            !xmlMode && c == '>' -> {
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onComment("", startIdx)
                if (running) {
                    callbacks.onCommentEnd(endIdx)
                }
            }
            c == '-' -> {
                state = HtmlTokenizerState.IN_COMMENT_DASH2
                consume()
            }
            else -> {
                textBuffer.append('-')
                state = HtmlTokenizerState.IN_COMMENT
                // Re-process c in IN_COMMENT
            }
        }
    }

    private fun stepInComment(c: Char) {
        if (c == '-') {
            state = HtmlTokenizerState.IN_COMMENT_DASH1
        } else {
            textBuffer.append(c)
        }
        consume()
    }

    private fun stepInCommentDash1(c: Char) {
        if (c == '-') {
            state = HtmlTokenizerState.IN_COMMENT_DASH2
            consume()
        } else {
            textBuffer.append('-')
            state = HtmlTokenizerState.IN_COMMENT
            // Re-process c in IN_COMMENT
        }
    }

    private fun stepInCommentDash2(c: Char) {
        when {
            c == '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                flushCommentBuffer(forceIfNeverEmitted = true)
                if (running) {
                    callbacks.onCommentEnd(endIdx)
                }
            }
            c == '-' -> {
                textBuffer.append('-')
                consume()
            }
            c == '!' && !xmlMode -> {
                state = HtmlTokenizerState.IN_COMMENT_BANG
                consume()
            }
            else -> {
                textBuffer.append("--")
                state = HtmlTokenizerState.IN_COMMENT
                // Re-process c in IN_COMMENT
            }
        }
    }

    private fun stepInCommentBang(c: Char) {
        when (c) {
            '>' -> {
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                flushCommentBuffer(forceIfNeverEmitted = true)
                if (running) {
                    callbacks.onCommentEnd(endIdx)
                }
            }
            '-' -> {
                textBuffer.append("--!")
                state = HtmlTokenizerState.IN_COMMENT_DASH1
                consume()
            }
            else -> {
                textBuffer.append("--!")
                state = HtmlTokenizerState.IN_COMMENT
                // Re-process c in IN_COMMENT
            }
        }
    }

    private fun stepInProcessingInstruction(c: Char) {
        if (!xmlMode) {
            if (c == '>') {
                val data = piBuffer.toString()
                piBuffer.clear()
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onProcessingInstruction(data, startIdx, endIdx)
            } else {
                piBuffer.append(c)
                consume()
            }
        } else {
            if (c == '>' && piSawQuestion) {
                val data = piBuffer.toString()
                piBuffer.clear()
                piSawQuestion = false
                val startIdx = tokenStartIndex
                val endIdx = globalIndex
                state = HtmlTokenizerState.TEXT
                consume()
                callbacks.onProcessingInstruction(data, startIdx, endIdx)
            } else {
                piSawQuestion = (c == '?')
                piBuffer.append(c)
                consume()
            }
        }
    }

    private fun stepInSpecial(c: Char, isRcdata: Boolean) {
        val targetLen = specialEndTarget.length
        if (specialMatchPos < targetLen) {
            if (c.lowercaseChar() == specialEndTarget[specialMatchPos]) {
                if (specialMatchPos == 0) {
                    specialTagStartIndex = globalIndex
                }
                specialSeenRaw.append(c)
                specialMatchPos++
                consume()
                return
            }
            if (specialMatchPos > 0) {
                val prefixStart = specialTagStartIndex
                for (i in 0 until specialSeenRaw.length) {
                    appendTextChar(specialSeenRaw[i], prefixStart + i)
                }
                specialSeenRaw.clear()
                specialMatchPos = 0
                // Re-process c in case c == '<' or '&'
                return
            }
            if (isRcdata && decodeEntities && c == '&') {
                val endIdx = globalIndex - 1
                flushTextBuffer(endIdx)
                startEntity(HtmlTokenizerState.IN_SPECIAL_RCDATA, inAttribute = false)
                consume()
                return
            }
            appendTextChar(c, globalIndex)
            consume()
            return
        }

        // Full "</tag" matched; inspect following char
        when {
            c == '>' -> {
                val tag = specialSeenRaw.substring(2)
                val closeStart = specialTagStartIndex
                val closeEnd = globalIndex
                specialSeenRaw.clear()
                specialMatchPos = 0
                specialEndTarget = ""
                state = HtmlTokenizerState.TEXT
                consume()
                flushTextBuffer(closeStart - 1)
                if (running) {
                    callbacks.onCloseTag(tag, closeStart, closeEnd)
                }
            }
            c == '/' || isHtmlWhitespace(c) -> {
                val tag = specialSeenRaw.substring(2)
                nameBuffer.clear()
                nameBuffer.append(tag)
                tokenStartIndex = specialTagStartIndex
                specialSeenRaw.clear()
                specialMatchPos = 0
                specialEndTarget = ""
                state = HtmlTokenizerState.AFTER_CLOSING_TAG_NAME
                consume()
                flushTextBuffer(tokenStartIndex - 1)
            }
            else -> {
                val prefixStart = specialTagStartIndex
                for (i in 0 until specialSeenRaw.length) {
                    appendTextChar(specialSeenRaw[i], prefixStart + i)
                }
                specialSeenRaw.clear()
                specialMatchPos = 0
                // Re-process c
            }
        }
    }

    private fun startEntity(returnState: HtmlTokenizerState, inAttribute: Boolean) {
        resetEntityState()
        entityReturnState = returnState
        entityInAttribute = inAttribute
        entityStartIndex = globalIndex
        state = HtmlTokenizerState.ENTITY_START
    }

    private fun resetEntityState() {
        entityTrieNode = 0
        entityMatchedValue = null
        entityMatchedLen = 0
        entityMatchedWithSemi = false
        entityRawBuffer.clear()
        entityNumericHex = false
        entityNumericHasDigits = false
        entityCodePoint = 0L
    }

    private fun stepEntityStart(c: Char) {
        if (c == '#') {
            entityRawBuffer.append('#')
            state = HtmlTokenizerState.ENTITY_NUMERIC_START
            consume()
            return
        }
        val trie = HtmlEntityDecoder.trieFor(xmlMode)
        val next = trie.step(0, c)
        if (next < 0) {
            state = entityReturnState
            emitEntityLiteral("&", entityStartIndex, entityStartIndex)
            return
        }
        entityRawBuffer.append(c)
        entityTrieNode = next
        val matched = trie.valueAt(next)
        if (matched != null) {
            entityMatchedValue = matched
            entityMatchedLen = 1
            entityMatchedWithSemi = (c == ';')
        }
        state = HtmlTokenizerState.ENTITY_NAMED
        consume()
    }

    private fun stepEntityNumericStart(c: Char) {
        when {
            c == 'x' || c == 'X' -> {
                entityRawBuffer.append(c)
                entityNumericHex = true
                entityNumericHasDigits = false
                entityCodePoint = 0L
                state = HtmlTokenizerState.ENTITY_HEX_START
                consume()
            }
            c in '0'..'9' -> {
                entityRawBuffer.append(c)
                entityNumericHex = false
                entityNumericHasDigits = true
                entityCodePoint = (c - '0').toLong()
                state = HtmlTokenizerState.ENTITY_DEC
                consume()
            }
            else -> {
                val raw = "&" + entityRawBuffer.toString()
                val startIdx = entityStartIndex
                val endIdx = globalIndex - 1
                state = entityReturnState
                resetEntityState()
                emitEntityLiteral(raw, startIdx, endIdx)
            }
        }
    }

    private fun stepEntityHexStart(c: Char) {
        val digit = hexDigit(c)
        if (digit >= 0) {
            entityRawBuffer.append(c)
            entityNumericHasDigits = true
            entityCodePoint = digit.toLong()
            state = HtmlTokenizerState.ENTITY_HEX
            consume()
        } else {
            val raw = "&" + entityRawBuffer.toString()
            val startIdx = entityStartIndex
            val endIdx = globalIndex - 1
            state = entityReturnState
            resetEntityState()
            emitEntityLiteral(raw, startIdx, endIdx)
        }
    }

    private fun stepEntityDigits(c: Char, isHex: Boolean) {
        val digit = if (isHex) hexDigit(c) else if (c in '0'..'9') c - '0' else -1
        if (digit >= 0) {
            if (xmlMode || entityRawBuffer.length < 16) {
                entityRawBuffer.append(c)
            }
            if (entityCodePoint <= 0x10FFFFL) {
                entityCodePoint = entityCodePoint * (if (isHex) 16L else 10L) + digit
                if (entityCodePoint > 0x10FFFFL) {
                    entityCodePoint = 0x110000L
                }
            }
            consume()
            return
        }

        if (c == ';') {
            val startIdx = entityStartIndex
            val endIdx = globalIndex
            val decoded = HtmlEntityDecoder.decodeCodePoint(entityCodePoint.toInt(), applyHtmlC1Remap = !xmlMode)
            state = entityReturnState
            resetEntityState()
            consume()
            emitEntityLiteral(decoded, startIdx, endIdx)
            return
        }

        val startIdx = entityStartIndex
        val endIdx = globalIndex - 1
        state = entityReturnState
        if (xmlMode) {
            val raw = "&" + entityRawBuffer.toString()
            resetEntityState()
            emitEntityLiteral(raw, startIdx, endIdx)
        } else {
            val decoded = HtmlEntityDecoder.decodeCodePoint(entityCodePoint.toInt(), applyHtmlC1Remap = true)
            resetEntityState()
            emitEntityLiteral(decoded, startIdx, endIdx)
        }
    }

    private fun stepEntityNamed(c: Char) {
        val trie = HtmlEntityDecoder.trieFor(xmlMode)
        val next = trie.step(entityTrieNode, c)
        if (next >= 0) {
            entityRawBuffer.append(c)
            entityTrieNode = next
            val matched = trie.valueAt(next)
            if (matched != null) {
                entityMatchedValue = matched
                entityMatchedLen = entityRawBuffer.length
                entityMatchedWithSemi = (c == ';')
                if (entityMatchedWithSemi) {
                    val startIdx = entityStartIndex
                    val endIdx = globalIndex
                    state = entityReturnState
                    resetEntityState()
                    consume()
                    emitEntityLiteral(matched, startIdx, endIdx)
                    return
                }
            }
            consume()
            return
        }

        // Trie path ended before c; resolve best match (if any) and re-process c
        resolveNamedEntity(atEof = false, lookaheadChar = c)
    }

    private fun resolveNamedEntity(atEof: Boolean, lookaheadChar: Char? = null) {
        val matched = entityMatchedValue
        val matchedLen = entityMatchedLen
        val withSemi = entityMatchedWithSemi
        val startIdx = entityStartIndex
        val rawLen = entityRawBuffer.length
        val endIdx = startIdx + rawLen
        val nextAfterMatch: Char? = when {
            matchedLen < rawLen -> entityRawBuffer[matchedLen]
            !atEof -> lookaheadChar
            else -> null
        }
        val suppressedInAttr = matched != null &&
            !xmlMode &&
            entityInAttribute &&
            !withSemi &&
            nextAfterMatch != null &&
            HtmlEntityDecoder.isAttributeSuppressionChar(nextAfterMatch)

        val emitted: String = if (matched != null && !suppressedInAttr) {
            if (matchedLen == rawLen) {
                matched
            } else {
                matched + entityRawBuffer.substring(matchedLen)
            }
        } else {
            "&" + entityRawBuffer.toString()
        }

        // Note: if atEof is false, c is NOT yet consumed so globalIndex points at c
        val literalEndIdx = if (atEof) endIdx else globalIndex - 1
        state = entityReturnState
        resetEntityState()
        emitEntityLiteral(emitted, startIdx, literalEndIdx)
    }

    private fun emitEntityLiteral(value: String, startIndex: Int, endIndex: Int) {
        if (entityInAttribute) {
            attrBuffer.append(value)
        } else {
            callbacks.onText(value, startIndex, endIndex)
        }
    }

    private fun flushAtChunkBoundary() {
        when (state) {
            HtmlTokenizerState.TEXT,
            HtmlTokenizerState.IN_CDATA,
            HtmlTokenizerState.IN_SPECIAL_RAW_TEXT,
            HtmlTokenizerState.IN_SPECIAL_RCDATA -> {
                flushTextBuffer(globalIndex - 1)
            }
            HtmlTokenizerState.IN_COMMENT_START,
            HtmlTokenizerState.IN_COMMENT_START_DASH,
            HtmlTokenizerState.IN_COMMENT,
            HtmlTokenizerState.IN_COMMENT_DASH1,
            HtmlTokenizerState.IN_COMMENT_DASH2,
            HtmlTokenizerState.IN_COMMENT_BANG,
            HtmlTokenizerState.IN_SPECIAL_COMMENT -> {
                flushCommentBuffer()
            }
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_DQ,
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_SQ,
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_NQ -> {
                flushAttrBuffer()
            }
            else -> Unit
        }
    }

    private fun finishInternal() {
        if (finished) return
        finished = true
        val eofEnd = (globalIndex - 1).coerceAtLeast(0)

        when (state) {
            HtmlTokenizerState.BEFORE_TAG_NAME -> {
                callbacks.onText("<", tokenStartIndex, tokenStartIndex)
            }
            HtmlTokenizerState.IN_TAG_NAME -> {
                val tag = takeName()
                callbacks.onOpenTagName(tag, tokenStartIndex, eofEnd)
                if (running) {
                    callbacks.onOpenTagEnd(eofEnd)
                }
            }
            HtmlTokenizerState.IN_SELF_CLOSING_TAG,
            HtmlTokenizerState.BEFORE_ATTRIBUTE_NAME -> {
                callbacks.onOpenTagEnd(eofEnd)
            }
            HtmlTokenizerState.IN_ATTRIBUTE_NAME -> {
                val attrName = takeName()
                callbacks.onAttribName(attrName, attrStartIndex)
                if (running) callbacks.onAttribEnd(null, eofEnd)
                if (running) callbacks.onOpenTagEnd(eofEnd)
            }
            HtmlTokenizerState.AFTER_ATTRIBUTE_NAME,
            HtmlTokenizerState.BEFORE_ATTRIBUTE_VALUE -> {
                callbacks.onAttribEnd(null, eofEnd)
                if (running) callbacks.onOpenTagEnd(eofEnd)
            }
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_DQ,
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_SQ,
            HtmlTokenizerState.IN_ATTRIBUTE_VALUE_NQ -> {
                flushAttrBuffer()
                if (running) callbacks.onAttribEnd(attrQuote, eofEnd)
                if (running) callbacks.onOpenTagEnd(eofEnd)
            }
            HtmlTokenizerState.IN_CLOSING_TAG_NAME,
            HtmlTokenizerState.AFTER_CLOSING_TAG_NAME -> {
                val tag = takeName()
                if (tag.isNotEmpty()) {
                    callbacks.onCloseTag(tag, tokenStartIndex, eofEnd)
                }
            }
            HtmlTokenizerState.BEFORE_COMMENT -> {
                callbacks.onDeclaration("-", tokenStartIndex, eofEnd)
            }
            HtmlTokenizerState.IN_COMMENT_START -> {
                callbacks.onComment("", tokenStartIndex)
                if (running) callbacks.onCommentEnd(eofEnd)
            }
            HtmlTokenizerState.IN_COMMENT_START_DASH -> {
                textBuffer.append('-')
                flushCommentBuffer(forceIfNeverEmitted = true)
                if (running) callbacks.onCommentEnd(eofEnd)
            }
            HtmlTokenizerState.IN_COMMENT,
            HtmlTokenizerState.IN_COMMENT_DASH1,
            HtmlTokenizerState.IN_COMMENT_DASH2,
            HtmlTokenizerState.IN_COMMENT_BANG,
            HtmlTokenizerState.IN_SPECIAL_COMMENT -> {
                when (state) {
                    HtmlTokenizerState.IN_COMMENT_DASH1 -> textBuffer.append('-')
                    HtmlTokenizerState.IN_COMMENT_DASH2 -> textBuffer.append("--")
                    HtmlTokenizerState.IN_COMMENT_BANG -> textBuffer.append("--!")
                    else -> Unit
                }
                flushCommentBuffer(forceIfNeverEmitted = true)
                if (running) callbacks.onCommentEnd(eofEnd)
            }
            HtmlTokenizerState.BEFORE_CDATA -> {
                declBuffer.clear()
                declBuffer.append('[')
                declBuffer.append("CDATA[", 0, cdataMatchIndex)
                val data = declBuffer.toString()
                declBuffer.clear()
                callbacks.onDeclaration(data, tokenStartIndex, eofEnd)
            }
            HtmlTokenizerState.IN_CDATA -> {
                if (cdataEndState == 1) appendTextChar(']', globalIndex - 1)
                else if (cdataEndState == 2) {
                    appendTextChar(']', globalIndex - 2)
                    appendTextChar(']', globalIndex - 1)
                }
                cdataEndState = 0
                flushTextBuffer(eofEnd)
                if (running) callbacks.onCdataEnd(eofEnd)
            }
            HtmlTokenizerState.IN_DECLARATION -> {
                val data = declBuffer.toString()
                declBuffer.clear()
                callbacks.onDeclaration(data, tokenStartIndex, eofEnd)
            }
            HtmlTokenizerState.IN_PROCESSING_INSTRUCTION -> {
                val data = piBuffer.toString()
                piBuffer.clear()
                callbacks.onProcessingInstruction(data, tokenStartIndex, eofEnd)
            }
            HtmlTokenizerState.IN_SPECIAL_RAW_TEXT,
            HtmlTokenizerState.IN_SPECIAL_RCDATA -> {
                if (specialSeenRaw.isNotEmpty()) {
                    val prefixStart = specialTagStartIndex
                    for (i in 0 until specialSeenRaw.length) {
                        appendTextChar(specialSeenRaw[i], prefixStart + i)
                    }
                    specialSeenRaw.clear()
                    specialMatchPos = 0
                }
                flushTextBuffer(eofEnd)
            }
            HtmlTokenizerState.ENTITY_START -> {
                val wasInAttr = entityInAttribute
                val startIdx = entityStartIndex
                state = entityReturnState
                resetEntityState()
                if (wasInAttr) {
                    attrBuffer.append('&')
                    flushAttrBuffer()
                    if (running) callbacks.onAttribEnd(attrQuote, eofEnd)
                    if (running) callbacks.onOpenTagEnd(eofEnd)
                } else {
                    callbacks.onText("&", startIdx, startIdx)
                }
            }
            HtmlTokenizerState.ENTITY_NUMERIC_START,
            HtmlTokenizerState.ENTITY_HEX_START -> {
                val wasInAttr = entityInAttribute
                val startIdx = entityStartIndex
                val raw = "&" + entityRawBuffer.toString()
                state = entityReturnState
                resetEntityState()
                if (wasInAttr) {
                    attrBuffer.append(raw)
                    flushAttrBuffer()
                    if (running) callbacks.onAttribEnd(attrQuote, eofEnd)
                    if (running) callbacks.onOpenTagEnd(eofEnd)
                } else {
                    callbacks.onText(raw, startIdx, eofEnd)
                }
            }
            HtmlTokenizerState.ENTITY_DEC,
            HtmlTokenizerState.ENTITY_HEX -> {
                val wasInAttr = entityInAttribute
                val startIdx = entityStartIndex
                val out = if (xmlMode) {
                    "&" + entityRawBuffer.toString()
                } else {
                    HtmlEntityDecoder.decodeCodePoint(entityCodePoint.toInt(), applyHtmlC1Remap = true)
                }
                state = entityReturnState
                resetEntityState()
                if (wasInAttr) {
                    attrBuffer.append(out)
                    flushAttrBuffer()
                    if (running) callbacks.onAttribEnd(attrQuote, eofEnd)
                    if (running) callbacks.onOpenTagEnd(eofEnd)
                } else {
                    callbacks.onText(out, startIdx, eofEnd)
                }
            }
            HtmlTokenizerState.ENTITY_NAMED -> {
                val wasInAttr = entityInAttribute
                resolveNamedEntity(atEof = true)
                if (wasInAttr) {
                    flushAttrBuffer()
                    if (running) callbacks.onAttribEnd(attrQuote, eofEnd)
                    if (running) callbacks.onOpenTagEnd(eofEnd)
                }
            }
            HtmlTokenizerState.TEXT,
            HtmlTokenizerState.BEFORE_CLOSING_TAG_NAME,
            HtmlTokenizerState.BEFORE_DECLARATION -> {
                if (state == HtmlTokenizerState.BEFORE_DECLARATION) {
                    callbacks.onDeclaration("", tokenStartIndex, eofEnd)
                } else {
                    flushTextBuffer(eofEnd)
                }
            }
        }

        if (running) {
            callbacks.onEnd()
        }
    }

    private fun appendTextChar(c: Char, index: Int) {
        if (textSegmentStart < 0) {
            textSegmentStart = index
        }
        textBuffer.append(c)
    }

    private fun flushTextBuffer(endIndex: Int) {
        if (textBuffer.isEmpty()) {
            textSegmentStart = -1
            return
        }
        val text = textBuffer.toString()
        val startIdx = if (textSegmentStart >= 0) textSegmentStart else (endIndex - text.length + 1).coerceAtLeast(0)
        textBuffer.clear()
        textSegmentStart = -1
        callbacks.onText(text, startIdx, endIndex.coerceAtLeast(startIdx))
    }

    private fun flushCommentBuffer(forceIfNeverEmitted: Boolean = false) {
        if (textBuffer.isEmpty() && (!forceIfNeverEmitted || commentStartedEmitting)) return
        commentStartedEmitting = true
        val data = textBuffer.toString()
        textBuffer.clear()
        callbacks.onComment(data, tokenStartIndex)
    }

    private fun flushAttrBuffer() {
        if (attrBuffer.isEmpty()) return
        val data = attrBuffer.toString()
        attrBuffer.clear()
        callbacks.onAttribData(data)
    }

    private fun takeName(): String {
        val name = nameBuffer.toString()
        nameBuffer.clear()
        return name
    }

    private fun isTagStartChar(c: Char): Boolean {
        if (c in 'a'..'z' || c in 'A'..'Z') return true
        if (!xmlMode) return false
        return c == '_' || c == ':' || c.code >= 0x80
    }

    private fun isClosingTagStartChar(c: Char): Boolean {
        if (c in 'a'..'z' || c in 'A'..'Z') return true
        if (!xmlMode) return false
        return c == '_' || c == ':' || c.code >= 0x80
    }

    private fun isHtmlWhitespace(c: Char): Boolean =
        c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000C'

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private class HandlerCallbackAdapter(
        private val handler: HtmlHandler,
        private val options: HtmlParserOptions
    ) : HtmlTokenizerCallbacks {
        private var currentTag: String = ""
        private var currentAttrName: String? = null
        private val currentAttrValue = StringBuilder()
        private val currentAttribs = LinkedHashMap<String, String>()

        override fun onText(data: String, startIndex: Int, endIndex: Int) {
            handler.onText(data)
        }

        override fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) {
            currentTag = if (options.lowerCaseTags) name.lowercase() else name
            currentAttribs.clear()
            currentAttrName = null
            currentAttrValue.clear()
            handler.onOpenTagName(currentTag)
        }

        override fun onAttribName(name: String, startIndex: Int) {
            currentAttrName = if (options.lowerCaseAttributeNames) name.lowercase() else name
            currentAttrValue.clear()
        }

        override fun onAttribData(data: String) {
            currentAttrValue.append(data)
        }

        override fun onAttribEnd(quote: String?, endIndex: Int) {
            val name = currentAttrName ?: return
            val value = currentAttrValue.toString()
            currentAttrName = null
            currentAttrValue.clear()
            if (!currentAttribs.containsKey(name)) {
                currentAttribs[name] = value
            }
            handler.onAttribute(name, value, quote)
        }

        override fun onOpenTagEnd(endIndex: Int) {
            val attribsSnapshot = LinkedHashMap(currentAttribs)
            val tag = currentTag
            currentTag = ""
            currentAttribs.clear()
            handler.onOpenTag(tag, attribsSnapshot, isImplied = false)
        }

        override fun onSelfClosingTag(endIndex: Int) {
            val attribsSnapshot = LinkedHashMap(currentAttribs)
            val tag = currentTag
            currentTag = ""
            currentAttribs.clear()
            handler.onOpenTag(tag, attribsSnapshot, isImplied = false)
            handler.onCloseTag(tag, isImplied = false)
        }

        override fun onCloseTag(name: String, startIndex: Int, endIndex: Int) {
            val resolved = if (options.lowerCaseTags) name.lowercase() else name
            handler.onCloseTag(resolved, isImplied = false)
        }

        override fun onDeclaration(data: String, startIndex: Int, endIndex: Int) {
            val ws = data.indexOfFirst { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '/' }
            val rawName = if (ws < 0) data else data.substring(0, ws)
            val piName = "!" + if (options.lowerCaseTags) rawName.lowercase() else rawName
            handler.onProcessingInstruction(piName, "!$data")
        }

        override fun onProcessingInstruction(data: String, startIndex: Int, endIndex: Int) {
            val ws = data.indexOfFirst { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '/' }
            val rawName = if (ws < 0) data else data.substring(0, ws)
            val piName = if (options.lowerCaseTags) rawName.lowercase() else rawName
            handler.onProcessingInstruction(piName, data)
        }

        override fun onComment(data: String, startIndex: Int) {
            handler.onComment(data)
        }

        override fun onCommentEnd(endIndex: Int) {
            handler.onCommentEnd()
        }

        override fun onCdataStart(startIndex: Int) {
            handler.onCdataStart()
        }

        override fun onCdataEnd(endIndex: Int) {
            handler.onCdataEnd()
        }

        override fun onEnd() {
            handler.onEnd()
        }
    }
}
