package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val HTML_MASK_WS: Int = 1
private const val HTML_MASK_TAG_START: Int = 2
private const val HTML_MASK_TAG_CHAR: Int = 4
private const val HTML_MASK_ATTR_END: Int = 8
private const val HTML_MASK_UNQUOTED_END: Int = 16
private const val HTML_MASK_IDENT_START: Int = 32
private const val HTML_MASK_IDENT_PART: Int = 64
private const val HTML_MASK_HEX: Int = 128

private val HTML_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(HTML_MASK_WS, " \t\u000B\u000C\n\r")
    .add(HTML_MASK_TAG_START or HTML_MASK_TAG_CHAR, 'a'..'z')
    .add(HTML_MASK_TAG_START or HTML_MASK_TAG_CHAR, 'A'..'Z')
    .add(HTML_MASK_TAG_START or HTML_MASK_TAG_CHAR, "_:")
    .add(HTML_MASK_TAG_CHAR, '0'..'9')
    .add(HTML_MASK_TAG_CHAR, "-.")
    .add(HTML_MASK_ATTR_END, " \t\u000B\u000C\n\r=>/<")
    .add(HTML_MASK_UNQUOTED_END, " \t\u000B\u000C\n\r>\"'=<>`")
    .add(HTML_MASK_IDENT_START or HTML_MASK_IDENT_PART, 'a'..'z')
    .add(HTML_MASK_IDENT_START or HTML_MASK_IDENT_PART, 'A'..'Z')
    .add(HTML_MASK_IDENT_START or HTML_MASK_IDENT_PART, "_")
    .add(HTML_MASK_IDENT_PART, '0'..'9')
    .add(HTML_MASK_HEX, '0'..'9')
    .add(HTML_MASK_HEX, 'a'..'f')
    .add(HTML_MASK_HEX, 'A'..'F')
    .build()

private const val CTX_DATA: Int = 0
private const val CTX_TAG: Int = 1
private const val CTX_COMMENT: Int = 2
private const val CTX_CDATA: Int = 3
private const val CTX_PI: Int = 4
private const val CTX_RAWTEXT: Int = 5

// Contiguous dense route IDs 0..13 to guarantee JVM tableswitch compilation
private const val R_DATA_WS: Int = 0
private const val R_DATA_LT: Int = 1
private const val R_DATA_AMP: Int = 2
private const val R_DATA_TEXT: Int = 3
private const val R_TAG_WS: Int = 4
private const val R_TAG_GT: Int = 5
private const val R_TAG_SLASH: Int = 6
private const val R_TAG_EQ: Int = 7
private const val R_TAG_QUOTE: Int = 8
private const val R_TAG_ATTR_OR_VAL: Int = 9
private const val R_CONT_COMMENT: Int = 10
private const val R_CONT_CDATA: Int = 11
private const val R_CONT_PI: Int = 12
private const val R_CONT_RAWTEXT: Int = 13

private val HTML_ROUTES: LexRouteTable = LexRouteTableBuilder(6)
    .context(CTX_DATA) {
        default(R_DATA_TEXT)
        nonLatin1(R_DATA_TEXT)
        route(" \t\u000B\u000C\n\r", R_DATA_WS)
        route('<', R_DATA_LT)
        route('&', R_DATA_AMP)
    }
    .context(CTX_TAG) {
        default(R_TAG_ATTR_OR_VAL)
        nonLatin1(R_TAG_ATTR_OR_VAL)
        route(" \t\u000B\u000C\n\r", R_TAG_WS)
        route('>', R_TAG_GT)
        route('/', R_TAG_SLASH)
        route('=', R_TAG_EQ)
        route("\"'", R_TAG_QUOTE)
    }
    .context(CTX_COMMENT) {
        default(R_CONT_COMMENT)
        nonLatin1(R_CONT_COMMENT)
    }
    .context(CTX_CDATA) {
        default(R_CONT_CDATA)
        nonLatin1(R_CONT_CDATA)
    }
    .context(CTX_PI) {
        default(R_CONT_PI)
        nonLatin1(R_CONT_PI)
    }
    .context(CTX_RAWTEXT) {
        default(R_CONT_RAWTEXT)
        nonLatin1(R_CONT_RAWTEXT)
    }
    .build()

/**
 * Layer 0 HTML5 / XML / SVG lexer backed by [LexRouteTable] and [LexCharClassTable],
 * supporting doctypes, void/self-closing tags, attributes, entities, comments, CDATA, PI, and rawtext tags.
 */
internal class HtmlLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var rawKinds: IntArray = EMPTY_INT_ARRAY
    private var rawStarts: IntArray = EMPTY_INT_ARRAY
    private var rawEnds: IntArray = EMPTY_INT_ARRAY
    private var rawFlags: IntArray = EMPTY_INT_ARRAY
    private var rawCap: Int = 0
    private var tokenCount: Int = 0

    private var inCloseTag: Boolean = false
    private var expectAttrValue: Boolean = false
    private var pendingRawTextTag: String? = null
    private var rawTextTag: String? = null

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount)
    }

    fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        if (doc.lineCount == 0) {
            return AstLineLexResult(TokenBuffer(0), AstLineLexState(0, 0L, MODE_DATA))
        }
        val sLine = startLine.coerceIn(0, doc.lineCount - 1)
        val eLine = endLine.coerceIn(sLine, doc.lineCount - 1)
        val startOffset = doc.lineRange(sLine).start
        val endOffset = doc.lineRange(eLine).end
        val cap = (((endOffset - startOffset) ushr 1) + 16).coerceAtLeast(16)
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, eLine, cap)
        return AstLineLexResult(
            TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount),
            endState
        )
    }

    private fun tokenizeRangeInto(
        startOffset: Int,
        endOffset: Int,
        initialState: AstLineLexState?,
        lineIndex: Int,
        initialCap: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = HTML_CHAR_CLASSES.raw()
        val routes = HTML_ROUTES.raw()
        val fallback = HTML_ROUTES.rawNonLatin1()

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap

        var p = startOffset
        var budgetOps = 0
        var ctx = CTX_DATA
        inCloseTag = false
        expectAttrValue = false
        pendingRawTextTag = null
        rawTextTag = null

        if (initialState != null) {
            val hash = initialState.modeStackHash
            inCloseTag = (hash and 1L) != 0L
            expectAttrValue = (hash and 2L) != 0L
            when (initialState.primaryMode) {
                MODE_TAG -> { ctx = CTX_TAG; pendingRawTextTag = initialState.delimiter }
                MODE_COMMENT -> ctx = CTX_COMMENT
                MODE_CDATA -> ctx = CTX_CDATA
                MODE_PI -> ctx = CTX_PI
                MODE_RAWTEXT -> { ctx = CTX_RAWTEXT; rawTextTag = initialState.delimiter }
            }
        }

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokExtra = 0

            when (route) {
                R_DATA_WS, R_TAG_WS -> {
                    var q = p + 1
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256 || (clsTbl[w].toInt() and HTML_MASK_WS) == 0) break
                        q++
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) { budgetOps = 0; check.invoke() }
                    }
                    p = q
                    continue
                }

                R_DATA_LT -> {
                    if (p + 2 < end && src[p + 1] == '/' &&
                        src[p + 2].code < 128 && (clsTbl[src[p + 2].code].toInt() and HTML_MASK_TAG_START) != 0
                    ) {
                        tokenCount = count
                        p = emitTagOpenSlow(src, p, end, isClose = true, clsTbl)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        ctx = CTX_TAG
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (p + 1 < end && src[p + 1].code < 128 &&
                        (clsTbl[src[p + 1].code].toInt() and HTML_MASK_TAG_START) != 0
                    ) {
                        tokenCount = count
                        p = emitTagOpenSlow(src, p, end, isClose = false, clsTbl)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        ctx = CTX_TAG
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else {
                        val packed = scanSpecialLtSlow(src, p, end)
                        tokEnd = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokKind = low and 0xFF
                        val nextCtx = (low ushr 8) and 0xFF
                        tokExtra = low ushr 16
                        if (nextCtx != CTX_DATA) ctx = nextCtx
                    }
                }

                R_DATA_AMP -> {
                    val entityEnd = tryMatchEntity(src, p, end, clsTbl)
                    if (entityEnd > p) {
                        tokKind = HtmlTokenKind.ENTITY_REF
                        tokEnd = entityEnd
                    } else {
                        val packed = scanTextRun(src, p + 1, end, clsTbl)
                        tokKind = HtmlTokenKind.TEXT
                        tokEnd = packed
                    }
                }

                R_DATA_TEXT -> {
                    val q = scanTextRun(src, p, end, clsTbl)
                    tokKind = HtmlTokenKind.TEXT
                    tokEnd = q
                }

                R_TAG_GT -> {
                    tokKind = HtmlTokenKind.TAG_CLOSE
                    tokEnd = p + 1
                    val rawTag = pendingRawTextTag
                    if (!inCloseTag && rawTag != null) {
                        ctx = CTX_RAWTEXT
                        rawTextTag = rawTag
                    } else {
                        ctx = CTX_DATA
                        rawTextTag = null
                    }
                    inCloseTag = false
                    expectAttrValue = false
                    pendingRawTextTag = null
                }

                R_TAG_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '>') {
                        tokKind = HtmlTokenKind.TAG_SELF_CLOSE
                        tokEnd = p + 2
                        ctx = CTX_DATA
                        inCloseTag = false
                        expectAttrValue = false
                        pendingRawTextTag = null
                    } else {
                        tokKind = HtmlTokenKind.INVALID
                        tokEnd = p + 1
                    }
                }

                R_TAG_EQ -> {
                    tokKind = HtmlTokenKind.EQUALS
                    tokEnd = p + 1
                    expectAttrValue = true
                }

                R_TAG_QUOTE -> {
                    val packed = scanQuotedAttrEndAndFlags(src, p, end, src[p])
                    tokKind = HtmlTokenKind.ATTR_VALUE
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                    expectAttrValue = false
                }

                R_TAG_ATTR_OR_VAL -> {
                    if (expectAttrValue) {
                        var q = p
                        while (q < end) {
                            val ch = src[q].code
                            if (ch < 256 && (clsTbl[ch].toInt() and HTML_MASK_UNQUOTED_END) != 0) break
                            if (ch == '/'.code && q + 1 < end && src[q + 1] == '>') break
                            q++
                        }
                        tokKind = HtmlTokenKind.ATTR_VALUE
                        tokEnd = q
                        tokExtra = HtmlTokenKind.FLAG_UNQUOTED
                        expectAttrValue = false
                    } else {
                        var q = p
                        while (q < end) {
                            val ch = src[q].code
                            if (ch < 256 && (clsTbl[ch].toInt() and HTML_MASK_ATTR_END) != 0) break
                            q++
                        }
                        if (q > p) {
                            tokKind = HtmlTokenKind.ATTR_NAME
                            tokEnd = q
                        } else {
                            tokKind = HtmlTokenKind.INVALID
                            tokEnd = p + 1
                        }
                    }
                }

                R_CONT_COMMENT -> {
                    val packed = scanUntil3(src, p, end, '-', '-', '>')
                    tokKind = HtmlTokenKind.COMMENT
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = HtmlTokenKind.FLAG_MULTILINE
                    if (packed.toInt() != 0) ctx = CTX_DATA
                }

                R_CONT_CDATA -> {
                    val packed = scanUntil3(src, p, end, ']', ']', '>')
                    tokKind = HtmlTokenKind.CDATA
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = HtmlTokenKind.FLAG_MULTILINE
                    if (packed.toInt() != 0) ctx = CTX_DATA
                }

                R_CONT_PI -> {
                    val packed = scanUntil2(src, p, end, '?', '>')
                    tokKind = HtmlTokenKind.PI
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = HtmlTokenKind.FLAG_MULTILINE
                    if (packed.toInt() != 0) ctx = CTX_DATA
                }

                R_CONT_RAWTEXT -> {
                    val tag = rawTextTag ?: "script"
                    val packed = scanRawTextEnd(src, p, end, tag)
                    val q = (packed ushr 32).toInt()
                    val closed = packed.toInt() != 0
                    if (q > p) {
                        tokKind = HtmlTokenKind.RAW_TEXT
                        tokEnd = q
                        tokExtra = if (closed) 0 else HtmlTokenKind.FLAG_MULTILINE
                        if (closed) {
                            ctx = CTX_DATA
                            rawTextTag = null
                        }
                    } else {
                        ctx = CTX_DATA
                        rawTextTag = null
                        continue
                    }
                }

                else -> { tokKind = HtmlTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count >= cap) {
                tokenCount = count
                growOutArrays(1)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = tokExtra
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags
        tokenCount = count
        val outMode = when (ctx) {
            CTX_TAG -> MODE_TAG
            CTX_COMMENT -> MODE_COMMENT
            CTX_CDATA -> MODE_CDATA
            CTX_PI -> MODE_PI
            CTX_RAWTEXT -> MODE_RAWTEXT
            else -> MODE_DATA
        }
        val delim = when (ctx) {
            CTX_RAWTEXT -> rawTextTag
            CTX_TAG -> pendingRawTextTag
            else -> null
        }
        val outHash = (if (inCloseTag) 1L else 0L) or (if (expectAttrValue) 2L else 0L)
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = outHash, primaryMode = outMode, delimiter = delim)
    }

    private fun growOutArrays(minExtra: Int) {
        val needed = tokenCount + minExtra
        var newCap = (rawCap shl 1).coerceAtLeast(16)
        while (newCap < needed) newCap = newCap shl 1
        rawKinds = rawKinds.copyOf(newCap)
        rawStarts = rawStarts.copyOf(newCap)
        rawEnds = rawEnds.copyOf(newCap)
        rawFlags = rawFlags.copyOf(newCap)
        rawCap = newCap
    }

    private fun appendOutToken(kind: Int, start: Int, end: Int, tokenFlags: Int) {
        val c = tokenCount
        if (c >= rawCap) growOutArrays(1)
        rawKinds[c] = kind
        rawStarts[c] = start
        rawEnds[c] = end
        rawFlags[c] = tokenFlags
        tokenCount = c + 1
    }

    private fun emitTagOpenSlow(src: String, start: Int, end: Int, isClose: Boolean, clsTbl: ByteArray): Int {
        val openEnd = if (isClose) start + 2 else start + 1
        appendOutToken(if (isClose) HtmlTokenKind.TAG_CLOSE_OPEN else HtmlTokenKind.TAG_OPEN, start, openEnd, 0)
        var q = openEnd
        while (q < end) {
            val ch = src[q].code
            if (ch >= 128 || (clsTbl[ch].toInt() and HTML_MASK_TAG_CHAR) == 0) break
            q++
        }
        appendOutToken(HtmlTokenKind.TAG_NAME, openEnd, q, 0)
        inCloseTag = isClose
        expectAttrValue = false
        pendingRawTextTag = if (!isClose) matchRawTextTag(src, openEnd, q) else null
        return q
    }

    private fun matchRawTextTag(src: String, s: Int, e: Int): String? {
        val len = e - s
        return when (len) {
            5 -> when {
                src.regionMatches(s, "style", 0, 5, ignoreCase = true) -> "style"
                src.regionMatches(s, "title", 0, 5, ignoreCase = true) -> "title"
                else -> null
            }
            6 -> if (src.regionMatches(s, "script", 0, 6, ignoreCase = true)) "script" else null
            8 -> if (src.regionMatches(s, "textarea", 0, 8, ignoreCase = true)) "textarea" else null
            else -> null
        }
    }

    private fun scanSpecialLtSlow(src: String, start: Int, end: Int): Long {
        if (start + 4 <= end && src.regionMatches(start, "<!--", 0, 4)) {
            val packed = scanUntil3(src, start + 4, end, '-', '-', '>')
            val q = (packed ushr 32).toInt()
            val closed = packed.toInt() != 0
            val nextCtx = if (!closed && end < src.length) CTX_COMMENT else CTX_DATA
            val flags = (if (!closed && end >= src.length) HtmlTokenKind.FLAG_UNTERMINATED else 0) or
                (if (!closed) HtmlTokenKind.FLAG_MULTILINE else 0)
            return (q.toLong() shl 32) or ((HtmlTokenKind.COMMENT or (nextCtx shl 8) or (flags shl 16)).toLong() and 0xFFFFFFFFL)
        }
        if (start + 9 <= end && src.regionMatches(start, "<![CDATA[", 0, 9)) {
            val packed = scanUntil3(src, start + 9, end, ']', ']', '>')
            val q = (packed ushr 32).toInt()
            val closed = packed.toInt() != 0
            val nextCtx = if (!closed && end < src.length) CTX_CDATA else CTX_DATA
            val flags = (if (!closed && end >= src.length) HtmlTokenKind.FLAG_UNTERMINATED else 0) or
                (if (!closed) HtmlTokenKind.FLAG_MULTILINE else 0)
            return (q.toLong() shl 32) or ((HtmlTokenKind.CDATA or (nextCtx shl 8) or (flags shl 16)).toLong() and 0xFFFFFFFFL)
        }
        if (start + 1 < end && src[start + 1] == '?') {
            val packed = scanUntil2(src, start + 2, end, '?', '>')
            val q = (packed ushr 32).toInt()
            val closed = packed.toInt() != 0
            val nextCtx = if (!closed && end < src.length) CTX_PI else CTX_DATA
            val flags = (if (!closed && end >= src.length) HtmlTokenKind.FLAG_UNTERMINATED else 0) or
                (if (!closed) HtmlTokenKind.FLAG_MULTILINE else 0)
            return (q.toLong() shl 32) or ((HtmlTokenKind.PI or (nextCtx shl 8) or (flags shl 16)).toLong() and 0xFFFFFFFFL)
        }
        if (start + 1 < end && src[start + 1] == '!') {
            var q = start + 2
            var closed = false
            while (q < end) {
                if (src[q++] == '>') { closed = true; break }
            }
            val flags = if (closed) 0 else HtmlTokenKind.FLAG_UNTERMINATED
            return (q.toLong() shl 32) or ((HtmlTokenKind.DOCTYPE or (CTX_DATA shl 8) or (flags shl 16)).toLong() and 0xFFFFFFFFL)
        }
        return ((start + 1).toLong() shl 32) or ((HtmlTokenKind.TEXT or (CTX_DATA shl 8)).toLong() and 0xFFFFFFFFL)
    }

    private fun scanTextRun(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '<') break
            if (ch == '&' && tryMatchEntity(src, p, end, clsTbl) > p) break
            p++
        }
        // Trim trailing pure whitespace-only tail? No, keep non-ws text slice intact
        return p
    }

    private fun tryMatchEntity(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        if (start + 2 >= end || src[start] != '&') return -1
        var p = start + 1
        if (src[p] == '#') {
            p++
            if (p < end && (src[p] == 'x' || src[p] == 'X')) {
                p++
                val hs = p
                while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and HTML_MASK_HEX) != 0) p++
                return if (p > hs && p < end && src[p] == ';') p + 1 else -1
            }
            val ds = p
            while (p < end && src[p] in '0'..'9') p++
            return if (p > ds && p < end && src[p] == ';') p + 1 else -1
        }
        val c1 = src[p].code
        if (c1 < 128 && (clsTbl[c1].toInt() and HTML_MASK_IDENT_START) != 0) {
            p++
            while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and HTML_MASK_IDENT_PART) != 0) || src[p] == '-')) p++
            if (p < end && src[p] == ';') return p + 1
        }
        return -1
    }

    private fun scanQuotedAttrEndAndFlags(src: String, start: Int, end: Int, quote: Char): Long {
        var p = start + 1
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == quote) { closed = true; break }
        }
        var flags = if (quote == '"') HtmlTokenKind.FLAG_QUOTED_DOUBLE else HtmlTokenKind.FLAG_QUOTED_SINGLE
        if (multiline) flags = flags or HtmlTokenKind.FLAG_MULTILINE
        if (!closed) flags = flags or HtmlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanRawTextEnd(src: String, start: Int, end: Int, tag: String): Long {
        var p = start
        val tLen = tag.length
        while (p < end) {
            if (src[p] == '<' && p + 2 + tLen <= end && src[p + 1] == '/' &&
                src.regionMatches(p + 2, tag, 0, tLen, ignoreCase = true)
            ) {
                val after = p + 2 + tLen
                if (after >= end || src[after] == '>' || src[after] == ' ' || src[after] == '\t' ||
                    src[after] == '\n' || src[after] == '\r' || src[after] == '/'
                ) {
                    return (p.toLong() shl 32) or 1L
                }
            }
            p++
        }
        return (p.toLong() shl 32)
    }

    private fun scanUntil2(src: String, start: Int, end: Int, c0: Char, c1: Char): Long {
        var p = start
        while (p < end) {
            if (src[p] == c0 && p + 1 < end && src[p + 1] == c1) {
                return ((p + 2).toLong() shl 32) or 1L
            }
            p++
        }
        return (p.toLong() shl 32)
    }

    private fun scanUntil3(src: String, start: Int, end: Int, c0: Char, c1: Char, c2: Char): Long {
        var p = start
        while (p < end) {
            if (src[p] == c0 && p + 2 < end && src[p + 1] == c1 && src[p + 2] == c2) {
                return ((p + 3).toLong() shl 32) or 1L
            }
            p++
        }
        return (p.toLong() shl 32)
    }

    companion object {
        const val MODE_DATA: Int = 0
        const val MODE_TAG: Int = 1
        const val MODE_COMMENT: Int = 2
        const val MODE_CDATA: Int = 3
        const val MODE_PI: Int = 4
        const val MODE_RAWTEXT: Int = 5

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
