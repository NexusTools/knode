package com.nexustools.knode.ast.markdown

import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val MD_MASK_SPECIAL: Int = 1

private val MD_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(MD_MASK_SPECIAL, "\n\r\\`|![]()<*_~:")
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_INLINE: Int = 1
private const val CTX_FRONTMATTER: Int = 2
private const val CTX_CODE_FENCE: Int = 3

// Contiguous dense route IDs 0..14 -> JVM tableswitch
private const val R_LINE_START: Int = 0
private const val R_FRONTMATTER: Int = 1
private const val R_CODE_FENCE: Int = 2
private const val R_TEXT: Int = 3
private const val R_NL: Int = 4
private const val R_BACKSLASH: Int = 5
private const val R_BACKTICK: Int = 6
private const val R_PIPE: Int = 7
private const val R_BANG: Int = 8
private const val R_LBRACKET: Int = 9
private const val R_RBRACKET: Int = 10
private const val R_LPAREN: Int = 11
private const val R_RPAREN: Int = 12
private const val R_LT_H: Int = 13
private const val R_EMPH_DELIM: Int = 14

private val MD_ROUTES: LexRouteTable = LexRouteTableBuilder(4)
    .context(CTX_LINE_START) {
        default(R_LINE_START)
        nonLatin1(R_LINE_START)
        route("\n\r", R_NL)
    }
    .context(CTX_INLINE) {
        default(R_TEXT)
        nonLatin1(R_TEXT)
        route("\n\r", R_NL)
        route('\\', R_BACKSLASH)
        route('`', R_BACKTICK)
        route('|', R_PIPE)
        route('!', R_BANG)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route("<h", R_LT_H)
        route("*_~", R_EMPH_DELIM)
    }
    .context(CTX_FRONTMATTER) {
        default(R_FRONTMATTER)
        nonLatin1(R_FRONTMATTER)
    }
    .context(CTX_CODE_FENCE) {
        default(R_CODE_FENCE)
        nonLatin1(R_CODE_FENCE)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class MarkdownLexer(
    private val text: String,
    private val includeNewlines: Boolean,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private var fenceLen: Int = 0
    private var fenceChar: Char = '`'
    private var currentLineEnd: Int = 0
    private var currentInlineStart: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        val c = outCount
        outKinds[c] = MarkdownTokenKind.EOF
        outStarts[c] = len
        outEnds[c] = len
        outFlags[c] = 0
        return TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, c)
    }

    fun tokenizeRange(
        startOffset: Int,
        endOffset: Int,
        lineIndex: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        val span = endOffset - startOffset
        val cap = ((span ushr 1) + 16).coerceAtLeast(16)
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, lineIndex, cap)
        val c = outCount
        outKinds[c] = MarkdownTokenKind.EOF
        outStarts[c] = endOffset
        outEnds[c] = endOffset
        outFlags[c] = 0
        val buf = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, c)
        return AstLineLexResult(buf, endState)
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
        val clsTbl = MD_CHAR_CLASSES.raw()
        val routes = MD_ROUTES.raw()
        val fallback = MD_ROUTES.rawNonLatin1()

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        var p = startOffset
        var budgetOps = 0
        fenceLen = (initialState?.modeStackHash ?: 0L).toInt()
        fenceChar = initialState?.delimiter?.firstOrNull() ?: '`'
        var ctx = when (initialState?.primaryMode ?: MODE_NORMAL) {
            MODE_FRONTMATTER -> CTX_FRONTMATTER
            MODE_CODE_FENCE -> CTX_CODE_FENCE
            else -> CTX_LINE_START
        }

        while (p < end) {
            var tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokFlags = 0

            when (route) {
                R_LINE_START -> {
                    outCount = count
                    val packed = handleLineStartSlow(src, p, end)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    p = (packed ushr 32).toInt()
                    val code = packed.toInt()
                    ctx = when (code) {
                        LS_FRONTMATTER -> CTX_FRONTMATTER
                        LS_CODE_FENCE -> CTX_CODE_FENCE
                        LS_DONE_LINE -> CTX_LINE_START
                        else -> CTX_INLINE
                    }
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_FRONTMATTER -> {
                    var le = p
                    while (le < end && src[le] != '\n' && src[le] != '\r') le++
                    val trimmed = trimRange(src, p, le)
                    val lineKind = if (trimmed == "---" || trimmed == "...") {
                        ctx = CTX_LINE_START
                        MarkdownTokenKind.FRONTMATTER_DELIM
                    } else {
                        MarkdownTokenKind.FRONTMATTER_LINE
                    }
                    outCount = count
                    appendToken(lineKind, p, le)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    if (includeNewlines && le < end) {
                        tokStart = le
                        tokKind = MarkdownTokenKind.NEWLINE
                        tokEnd = if (src[le] == '\r' && le + 1 < end && src[le + 1] == '\n') le + 2 else le + 1
                    } else {
                        p = if (le < end && src[le] == '\r' && le + 1 < end && src[le + 1] == '\n') le + 2
                        else if (le < end) le + 1 else le
                        continue
                    }
                }

                R_CODE_FENCE -> {
                    var le = p
                    while (le < end && src[le] != '\n' && src[le] != '\r') le++
                    val lineKind: Int
                    var lineFlags = 0
                    if (isClosingFence(src, p, le, fenceChar, fenceLen)) {
                        lineKind = MarkdownTokenKind.CODE_FENCE_CLOSE
                        if (fenceChar == '~') lineFlags = MarkdownTokenKind.FLAG_TILDE_FENCE
                        ctx = CTX_LINE_START
                        fenceLen = 0
                    } else {
                        lineKind = MarkdownTokenKind.CODE_FENCE_LINE
                    }
                    outCount = count
                    appendToken(lineKind, p, le, lineFlags)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    if (includeNewlines && le < end) {
                        tokStart = le
                        tokKind = MarkdownTokenKind.NEWLINE
                        tokEnd = if (src[le] == '\r' && le + 1 < end && src[le + 1] == '\n') le + 2 else le + 1
                    } else {
                        p = if (le < end && src[le] == '\r' && le + 1 < end && src[le + 1] == '\n') le + 2
                        else if (le < end) le + 1 else le
                        continue
                    }
                }

                R_NL -> {
                    val nlEnd = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                    if (ctx == CTX_INLINE) ctx = CTX_LINE_START
                    if (includeNewlines) {
                        tokKind = MarkdownTokenKind.NEWLINE
                        tokEnd = nlEnd
                    } else {
                        p = nlEnd
                        continue
                    }
                }

                R_BACKSLASH -> {
                    val adv = if (p + 1 < currentLineEnd) p + 2 else p + 1
                    tokKind = MarkdownTokenKind.TEXT
                    tokEnd = scanTextRun(src, adv, currentLineEnd, tokStart, clsTbl)
                }

                R_BACKTICK -> {
                    var ticks = 1
                    while (p + ticks < currentLineEnd && src[p + ticks] == '`') ticks++
                    val closePos = findClosingBackticks(src, p + ticks, currentLineEnd, ticks)
                    if (closePos >= 0) {
                        tokKind = MarkdownTokenKind.INLINE_CODE
                        tokEnd = closePos + ticks
                    } else {
                        tokKind = MarkdownTokenKind.TEXT
                        tokEnd = scanTextRun(src, p + ticks, currentLineEnd, tokStart, clsTbl)
                    }
                }

                R_PIPE -> { tokKind = MarkdownTokenKind.TABLE_PIPE; tokEnd = p + 1 }

                R_BANG -> {
                    if (p + 1 < currentLineEnd && src[p + 1] == '[') {
                        tokKind = MarkdownTokenKind.IMAGE_BANG
                        tokEnd = p + 2
                    } else {
                        tokKind = MarkdownTokenKind.TEXT
                        tokEnd = scanTextRun(src, p + 1, currentLineEnd, tokStart, clsTbl)
                    }
                }

                R_LBRACKET -> { tokKind = MarkdownTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = MarkdownTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LPAREN -> { tokKind = MarkdownTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = MarkdownTokenKind.RPAREN; tokEnd = p + 1 }

                R_LT_H -> {
                    if (c == '<'.code) {
                        val autoEnd = matchAngleAutolink(src, p, currentLineEnd)
                        if (autoEnd > p) {
                            tokKind = MarkdownTokenKind.AUTOLINK
                            tokEnd = autoEnd
                        } else {
                            tokKind = MarkdownTokenKind.TEXT
                            tokEnd = scanTextRun(src, p + 1, currentLineEnd, tokStart, clsTbl)
                        }
                    } else {
                        val bareEnd = if (p == currentInlineStart || src[p - 1] == ' ' || src[p - 1] == '\t' || src[p - 1] == '(') {
                            matchBareUrl(src, p, currentLineEnd)
                        } else -1
                        if (bareEnd > p) {
                            tokKind = MarkdownTokenKind.AUTOLINK
                            tokFlags = MarkdownTokenKind.FLAG_BARE_AUTOLINK
                            tokEnd = bareEnd
                        } else {
                            tokKind = MarkdownTokenKind.TEXT
                            tokEnd = scanTextRun(src, p + 1, currentLineEnd, tokStart, clsTbl)
                        }
                    }
                }

                R_EMPH_DELIM -> {
                    if (c == '~'.code) {
                        if (p + 1 < currentLineEnd && src[p + 1] == '~') {
                            tokKind = MarkdownTokenKind.STRIKE_DELIM
                            tokEnd = p + 2
                        } else {
                            tokKind = MarkdownTokenKind.TEXT
                            tokEnd = scanTextRun(src, p + 1, currentLineEnd, tokStart, clsTbl)
                        }
                    } else if (p + 1 < currentLineEnd && src[p + 1].code == c) {
                        tokKind = MarkdownTokenKind.STRONG_DELIM
                        tokEnd = p + 2
                    } else {
                        tokKind = MarkdownTokenKind.EMPHASIS_DELIM
                        tokEnd = p + 1
                    }
                }

                else -> {
                    tokKind = MarkdownTokenKind.TEXT
                    tokEnd = scanTextRun(src, p + 1, currentLineEnd, tokStart, clsTbl)
                }
            }

            // Single shared emit site
            if (count + 1 >= cap) {
                outCount = count
                growOutArrays(2)
                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = tokFlags
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        val endMode = when (ctx) {
            CTX_FRONTMATTER -> MODE_FRONTMATTER
            CTX_CODE_FENCE -> MODE_CODE_FENCE
            else -> MODE_NORMAL
        }
        val endDelim = if (endMode == MODE_CODE_FENCE && fenceLen > 0) fenceChar.toString().repeat(fenceLen) else null
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = fenceLen.toLong(),
            primaryMode = endMode,
            delimiter = endDelim
        )
    }

    private fun growOutArrays(minExtra: Int) {
        val needed = outCount + minExtra + 1
        var newCap = (outCap shl 1).coerceAtLeast(16)
        while (newCap < needed) newCap = newCap shl 1
        outKinds = outKinds.copyOf(newCap)
        outStarts = outStarts.copyOf(newCap)
        outEnds = outEnds.copyOf(newCap)
        outFlags = outFlags.copyOf(newCap)
        outCap = newCap
    }

    private fun appendToken(kind: Int, start: Int, end: Int, tokenFlags: Int = 0) {
        val c = outCount
        if (c + 1 >= outCap) growOutArrays(2)
        outKinds[c] = kind
        outStarts[c] = start
        outEnds[c] = end
        outFlags[c] = tokenFlags
        outCount = c + 1
    }

    private fun emitOptionalNewline(src: String, le: Int, end: Int): Int {
        if (le >= end) return le
        val nlEnd = if (src[le] == '\r' && le + 1 < end && src[le + 1] == '\n') le + 2 else le + 1
        if (includeNewlines) {
            appendToken(MarkdownTokenKind.NEWLINE, le, nlEnd)
        }
        return nlEnd
    }

    private fun handleLineStartSlow(src: String, ls: Int, end: Int): Long {
        var le = ls
        while (le < end && src[le] != '\n' && src[le] != '\r') le++
        currentLineEnd = le

        if (ls == 0 && trimRange(src, ls, le) == "---") {
            appendToken(MarkdownTokenKind.FRONTMATTER_DELIM, ls, le)
            val nlEnd = emitOptionalNewline(src, le, end)
            return (nlEnd.toLong() shl 32) or LS_FRONTMATTER.toLong()
        }

        var p = ls
        var spaces = 0
        while (p < le && src[p] == ' ' && spaces < 4) { spaces++; p++ }
        if (p >= le) return (le.toLong() shl 32) or LS_DONE_LINE.toLong()

        // Fenced code block open
        if (spaces < 4 && (src[p] == '`' || src[p] == '~')) {
            val fChar = src[p]
            var fCount = 0
            while (p + fCount < le && src[p + fCount] == fChar) fCount++
            if (fCount >= 3) {
                var validInfo = true
                if (fChar == '`') {
                    for (i in p + fCount until le) {
                        if (src[i] == '`') { validInfo = false; break }
                    }
                }
                if (validInfo) {
                    val fl = if (fChar == '~') MarkdownTokenKind.FLAG_TILDE_FENCE else 0
                    appendToken(MarkdownTokenKind.CODE_FENCE_OPEN, ls, le, fl)
                    fenceChar = fChar
                    fenceLen = fCount
                    val nlEnd = emitOptionalNewline(src, le, end)
                    return (nlEnd.toLong() shl 32) or LS_CODE_FENCE.toLong()
                }
            }
        }

        // Setext underline
        if (spaces < 4 && (src[p] == '=' || src[p] == '-')) {
            val ch = src[p]
            var q = p
            while (q < le && src[q] == ch) q++
            var r = q
            while (r < le && (src[r] == ' ' || src[r] == '\t')) r++
            if (r == le && q > p) {
                val fl = if (ch == '=') MarkdownTokenKind.FLAG_SETEXT_H1 else 0
                appendToken(MarkdownTokenKind.SETEXT_UNDERLINE, p, q, fl)
                return (le.toLong() shl 32) or LS_DONE_LINE.toLong()
            }
        }

        // Thematic break
        if (spaces < 4 && isThematicBreak(src, p, le)) {
            appendToken(MarkdownTokenKind.THEMATIC_BREAK, p, le)
            return (le.toLong() shl 32) or LS_DONE_LINE.toLong()
        }

        // Blockquotes
        while (spaces < 4 && p < le && src[p] == '>') {
            appendToken(MarkdownTokenKind.BLOCKQUOTE, p, p + 1)
            p++
            if (p < le && src[p] == ' ') p++
            spaces = 0
            while (p < le && src[p] == ' ' && spaces < 4) { spaces++; p++ }
        }
        if (p >= le) return (le.toLong() shl 32) or LS_DONE_LINE.toLong()

        // ATX Heading
        if (spaces < 4 && src[p] == '#') {
            var h = p
            while (h < le && src[h] == '#' && h - p < 6) h++
            if (h < le && (src[h] == ' ' || src[h] == '\t')) {
                appendToken(MarkdownTokenKind.ATX_HEADING, p, h)
                p = h + 1
                while (p < le && (src[p] == ' ' || src[p] == '\t')) p++
                currentInlineStart = p
                return (p.toLong() shl 32) or LS_INLINE.toLong()
            } else if (h == le) {
                appendToken(MarkdownTokenKind.ATX_HEADING, p, h)
                return (le.toLong() shl 32) or LS_DONE_LINE.toLong()
            }
        }

        // List marker + optional task checkbox
        if (spaces < 4) {
            val listEnd = matchListMarker(src, p, le)
            if (listEnd > p) {
                val fl = if (src[p] in '0'..'9') MarkdownTokenKind.FLAG_ORDERED_LIST else 0
                appendToken(MarkdownTokenKind.LIST_MARKER, p, listEnd, fl)
                p = listEnd
                while (p < le && (src[p] == ' ' || src[p] == '\t')) p++
                if (p + 3 <= le && src[p] == '[' &&
                    (src[p + 1] == ' ' || src[p + 1] == 'x' || src[p + 1] == 'X') &&
                    src[p + 2] == ']' &&
                    (p + 3 == le || src[p + 3] == ' ' || src[p + 3] == '\t')
                ) {
                    val cbFl = if (src[p + 1] != ' ') MarkdownTokenKind.FLAG_TASK_CHECKED else 0
                    appendToken(MarkdownTokenKind.TASK_CHECKBOX, p, p + 3, cbFl)
                    p += 3
                    while (p < le && (src[p] == ' ' || src[p] == '\t')) p++
                }
            }
        }

        currentInlineStart = p
        return (p.toLong() shl 32) or LS_INLINE.toLong()
    }

    private fun scanTextRun(
        src: String,
        start: Int,
        lineEnd: Int,
        tokStart: Int,
        clsTbl: ByteArray
    ): Int {
        var p = start
        while (p < lineEnd) {
            val ch = src[p]
            val code = ch.code
            if (code < 128 && (clsTbl[code].toInt() and MD_MASK_SPECIAL) != 0) {
                if (ch == ':') {
                    // Check if ':' belongs to http:// or https://
                    val urlStart = if (p >= tokStart + 5 && src.regionMatches(p - 5, "https://", 0, 8)) p - 5
                    else if (p >= tokStart + 4 && src.regionMatches(p - 4, "http://", 0, 7)) p - 4
                    else -1
                    if (urlStart > tokStart &&
                        (src[urlStart - 1] == ' ' || src[urlStart - 1] == '\t' || src[urlStart - 1] == '(')
                    ) {
                        return urlStart
                    }
                    p++
                    continue
                }
                break
            }
            p++
        }
        return p
    }

    private fun isClosingFence(src: String, ls: Int, le: Int, delimChar: Char, minLen: Int): Boolean {
        var p = ls
        var spaces = 0
        while (p < le && src[p] == ' ' && spaces < 4) { spaces++; p++ }
        if (spaces >= 4 || p >= le || src[p] != delimChar) return false
        var count = 0
        while (p + count < le && src[p + count] == delimChar) count++
        if (count < minLen) return false
        var r = p + count
        while (r < le) {
            if (src[r] != ' ' && src[r] != '\t') return false
            r++
        }
        return true
    }

    private fun isThematicBreak(src: String, start: Int, end: Int): Boolean {
        val ch = src[start]
        if (ch != '*' && ch != '-' && ch != '_') return false
        var count = 0
        for (i in start until end) {
            val c = src[i]
            if (c == ch) count++ else if (c != ' ' && c != '\t') return false
        }
        return count >= 3
    }

    private fun matchListMarker(src: String, p: Int, le: Int): Int {
        if (p >= le) return -1
        val c = src[p]
        if ((c == '-' || c == '*' || c == '+') && (p + 1 == le || src[p + 1] == ' ' || src[p + 1] == '\t')) {
            return p + 1
        }
        if (c in '0'..'9') {
            var q = p
            while (q < le && src[q] in '0'..'9' && q - p < 9) q++
            if (q < le && (src[q] == '.' || src[q] == ')') && (q + 1 == le || src[q + 1] == ' ' || src[q + 1] == '\t')) {
                return q + 1
            }
        }
        return -1
    }

    private fun findClosingBackticks(src: String, start: Int, end: Int, count: Int): Int {
        var p = start
        while (p < end) {
            if (src[p] == '`') {
                var c = 0
                while (p + c < end && src[p + c] == '`') c++
                if (c == count) return p
                p += c
            } else {
                p++
            }
        }
        return -1
    }

    private fun matchAngleAutolink(src: String, start: Int, end: Int): Int {
        var p = start + 1
        var hasSchemeOrAt = false
        while (p < end) {
            val c = src[p]
            if (c == '>') return if (hasSchemeOrAt && p > start + 2) p + 1 else -1
            if (c == ' ' || c == '\t' || c == '<') return -1
            if (c == ':' || c == '@') hasSchemeOrAt = true
            p++
        }
        return -1
    }

    private fun matchBareUrl(src: String, start: Int, end: Int): Int {
        val isHttps = start + 8 <= end && src.regionMatches(start, "https://", 0, 8)
        val isHttp = !isHttps && start + 7 <= end && src.regionMatches(start, "http://", 0, 7)
        if (!isHttps && !isHttp) return -1
        var p = start + if (isHttps) 8 else 7
        val hostStart = p
        while (p < end) {
            val c = src[p]
            if (c == ' ' || c == '\t' || c == '<' || c == '>' || c == '"' || c == '\'') break
            p++
        }
        while (p > hostStart && (src[p - 1] == '.' || src[p - 1] == ',' || src[p - 1] == ')')) p--
        return if (p > hostStart) p else -1
    }

    private fun trimRange(src: String, start: Int, end: Int): String {
        var s = start
        var e = end
        while (s < e && (src[s] == ' ' || src[s] == '\t')) s++
        while (e > s && (src[e - 1] == ' ' || src[e - 1] == '\t')) e--
        return src.substring(s, e)
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_FRONTMATTER: Int = 1
        const val MODE_CODE_FENCE: Int = 2

        private const val LS_INLINE: Int = 0
        private const val LS_FRONTMATTER: Int = 1
        private const val LS_CODE_FENCE: Int = 2
        private const val LS_DONE_LINE: Int = 3

        fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
            MarkdownLexer(doc.text, includeNewlines = true, budgetCheck = options.budgetCheck).tokenizeAll()

        fun tokenizeLineRange(
            doc: SourceDocument,
            startLine: Int,
            endLine: Int,
            initialState: AstLineLexState?
        ): AstLineLexResult {
            val clampedStart = startLine.coerceIn(0, doc.lineCount - 1)
            val clampedEnd = endLine.coerceIn(clampedStart, doc.lineCount - 1)
            val startOffset = doc.lineRange(clampedStart).start
            val endOffset = doc.lineRange(clampedEnd).end
            return MarkdownLexer(doc.text, includeNewlines = false, budgetCheck = null)
                .tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
