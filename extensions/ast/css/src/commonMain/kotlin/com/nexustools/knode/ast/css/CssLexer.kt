package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Layer 0 CSS Level 4 / SCSS / GenericUI lexer using dense byte route tables,
 * bitmask character-class scans, case-insensitive keyword DFA for GenericUI directives,
 * and zero-copy [TokenBuffer.wrapRawArrays] output.
 */
internal class CssLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds = IntArray(0)
    private var outStarts = IntArray(0)
    private var outEnds = IntArray(0)
    private var outFlags = IntArray(0)
    private var outCount = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        initOutArrays(((len ushr 1) + 16).coerceAtLeast(16))
        if (len > 0) {
            tokenizeRangeInto(0, len, initialPrecededBySpace = false, initialCtx = CTX_NORMAL, lineMode = false)
        }
        return TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount)
    }

    fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        if (doc.lineCount == 0) {
            return AstLineLexResult(TokenBuffer(0), AstLineLexState(0, 0L, MODE_NORMAL))
        }
        val clampedStart = startLine.coerceIn(0, doc.lineCount - 1)
        val clampedEnd = endLine.coerceIn(clampedStart, doc.lineCount - 1)
        val firstStart = doc.lineRange(clampedStart).start
        val lastEnd = doc.lineRange(clampedEnd).end
        initOutArrays((((lastEnd - firstStart) ushr 1) + 16).coerceAtLeast(32))

        var ctx = if (initialState?.primaryMode == MODE_BLOCK_COMMENT) CTX_BLOCK_COMMENT else CTX_NORMAL
        for (lineIdx in clampedStart..clampedEnd) {
            val lineRange = doc.lineRange(lineIdx)
            if (lineRange.start < lineRange.end) {
                ctx = tokenizeRangeInto(
                    start = lineRange.start,
                    end = lineRange.end,
                    initialPrecededBySpace = lineIdx > 0,
                    initialCtx = ctx,
                    lineMode = true
                )
            }
        }
        val mode = if (ctx == CTX_BLOCK_COMMENT) MODE_BLOCK_COMMENT else MODE_NORMAL
        val buf = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount)
        return AstLineLexResult(buf, AstLineLexState(clampedEnd, mode.toLong(), mode))
    }

    private fun initOutArrays(cap: Int) {
        outKinds = IntArray(cap)
        outStarts = IntArray(cap)
        outEnds = IntArray(cap)
        outFlags = IntArray(cap)
        outCount = 0
    }

    private fun growOutArrays() {
        val nextCap = (outKinds.size shl 1).coerceAtLeast(32)
        outKinds = outKinds.copyOf(nextCap)
        outStarts = outStarts.copyOf(nextCap)
        outEnds = outEnds.copyOf(nextCap)
        outFlags = outFlags.copyOf(nextCap)
    }

    private fun tokenizeRangeInto(
        start: Int,
        end: Int,
        initialPrecededBySpace: Boolean,
        initialCtx: Int,
        lineMode: Boolean
    ): Int {
        val s = text
        val rt = ROUTES
        val nonLatin = NON_LATIN1
        val cc = CHAR_CLASSES
        val punct = PUNCT_KINDS
        val budget = budgetCheck

        var p = start
        var ctx = initialCtx
        var precededBySpace = initialPrecededBySpace
        var interpDepth = 0
        var braceDepth = 0

        while (p < end) {
            val chCode = s[p].code
            val route = if (chCode < 256) {
                rt[(ctx shl 8) or chCode].toInt() and 0xFF
            } else {
                nonLatin[ctx].toInt() and 0xFF
            }

            if (route == R_WS) {
                p++
                while (p < end) {
                    val wc = s[p].code
                    if (wc >= 128 || (cc[wc].toInt() and CC_WS) == 0) break
                    p++
                }
                precededBySpace = true
                continue
            }

            val tokStart = p
            val baseFlags = if (precededBySpace) CssTokenKind.FLAG_PRECEDED_BY_SPACE else 0
            var tokKind: Int
            var tokFlags = baseFlags

            when (route) {
                R_IDENT -> {
                    p++
                    while (p < end) {
                        val ic = s[p].code
                        if (ic < 128) {
                            if ((cc[ic].toInt() and CC_IDENT_PART) == 0) break
                            p++
                        } else {
                            p++
                        }
                    }
                    if (p < end && s[p] == '(') {
                        if (p - tokStart == 3 &&
                            (s[tokStart] == 'u' || s[tokStart] == 'U') &&
                            (s[tokStart + 1] == 'r' || s[tokStart + 1] == 'R') &&
                            (s[tokStart + 2] == 'l' || s[tokStart + 2] == 'L') &&
                            !startsWithQuotedAfterParen(p + 1, end)
                        ) {
                            p = scanUrlSlow(p, end)
                            tokKind = CssTokenKind.URL_LITERAL
                        } else {
                            tokKind = CssTokenKind.FUNCTION_NAME
                        }
                    } else {
                        tokKind = CssTokenKind.IDENTIFIER
                    }
                }

                R_DIGIT -> {
                    val packed = scanNumberOrDimensionSlow(tokStart, end)
                    p = packed.toInt()
                    tokKind = (packed ushr 32).toInt()
                }

                R_DOT -> {
                    if (p + 1 < end && isDigitChar(s[p + 1])) {
                        val packed = scanNumberOrDimensionSlow(tokStart, end)
                        p = packed.toInt()
                        tokKind = (packed ushr 32).toInt()
                    } else {
                        p++
                        tokKind = CssTokenKind.DOT
                    }
                }

                R_MINUS -> {
                    val packed = scanMinusSlow(tokStart, end)
                    p = packed.toInt()
                    tokKind = (packed ushr 32).toInt()
                }

                R_PLUS -> {
                    if (p + 1 < end && (isDigitChar(s[p + 1]) || (s[p + 1] == '.' && p + 2 < end && isDigitChar(s[p + 2])))) {
                        val packed = scanNumberOrDimensionSlow(tokStart, end)
                        p = packed.toInt()
                        tokKind = (packed ushr 32).toInt()
                    } else {
                        p++
                        tokKind = CssTokenKind.PLUS
                    }
                }

                R_AT -> {
                    if (p + 1 < end && isIdentStartChar(s[p + 1])) {
                        val packed = scanAtKeywordSlow(tokStart, end)
                        p = packed.toInt()
                        tokKind = (packed ushr 32).toInt()
                    } else {
                        p++
                        tokKind = CssTokenKind.INVALID
                    }
                }

                R_DOLLAR -> {
                    if (p + 1 < end && isIdentStartChar(s[p + 1])) {
                        p = scanIdentRest(tokStart + 2, end)
                        tokKind = CssTokenKind.SCSS_VAR
                    } else if (p + 1 < end && s[p + 1] == '=') {
                        p += 2
                        tokKind = CssTokenKind.ATTR_MATCH_OP
                    } else {
                        p++
                        tokKind = CssTokenKind.INVALID
                    }
                }

                R_HASH -> {
                    if (p + 1 < end && s[p + 1] == '{') {
                        p += 2
                        tokKind = CssTokenKind.INTERP_START
                        interpDepth++
                    } else {
                        val packed = scanHashSlow(tokStart, end)
                        p = packed.toInt()
                        tokKind = (packed ushr 32).toInt()
                    }
                }

                R_SLASH -> {
                    val packed = scanSlashSlow(tokStart, end, lineMode)
                    p = packed.toInt()
                    tokKind = (packed ushr 32).toInt() and 0xFF
                    tokFlags = baseFlags or ((packed ushr 40).toInt() and 0xFF)
                    ctx = (packed ushr 48).toInt() and 0xFF
                }

                R_QUOTE -> {
                    val packed = scanStringSlow(tokStart, end)
                    p = packed.toInt()
                    tokKind = CssTokenKind.STRING
                    tokFlags = baseFlags or ((packed ushr 40).toInt() and 0xFF)
                }

                R_COLON -> {
                    if (p + 1 < end && s[p + 1] == ':') {
                        p += 2
                        tokKind = CssTokenKind.DOUBLE_COLON
                    } else {
                        p++
                        tokKind = CssTokenKind.COLON
                    }
                }

                R_STAR_TILDE -> {
                    if (p + 1 < end && s[p + 1] == '=') {
                        p += 2
                        tokKind = CssTokenKind.ATTR_MATCH_OP
                    } else {
                        p++
                        tokKind = if (chCode == '*'.code) CssTokenKind.STAR else CssTokenKind.TILDE
                    }
                }

                R_ATTR_PREFIX -> {
                    if (p + 1 < end && s[p + 1] == '=') {
                        p += 2
                        tokKind = CssTokenKind.ATTR_MATCH_OP
                    } else {
                        p++
                        tokKind = CssTokenKind.INVALID
                    }
                }

                R_LBRACE -> {
                    p++
                    tokKind = CssTokenKind.LBRACE
                    if (interpDepth > 0 || braceDepth < MAX_TRACKED_BRACE_DEPTH) {
                        braceDepth++
                    }
                }

                R_RBRACE -> {
                    p++
                    if (interpDepth > 0 && braceDepth == 0) {
                        tokKind = CssTokenKind.INTERP_END
                        interpDepth--
                    } else {
                        tokKind = CssTokenKind.RBRACE
                        if (braceDepth > 0) braceDepth--
                    }
                }

                R_PUNCT -> {
                    p++
                    tokKind = punct[chCode]
                }

                R_BLOCK_COMMENT -> {
                    val packed = scanBlockCommentContinueSlow(tokStart, end)
                    p = packed.toInt()
                    tokKind = CssTokenKind.BLOCK_COMMENT
                    tokFlags = baseFlags or CssTokenKind.FLAG_MULTILINE
                    ctx = (packed ushr 48).toInt() and 0xFF
                }

                else -> {
                    p++
                    tokKind = CssTokenKind.INVALID
                }
            }

            val idx = outCount
            if (idx == outKinds.size) growOutArrays()
            outKinds[idx] = tokKind
            outStarts[idx] = tokStart
            outEnds[idx] = p
            outFlags[idx] = tokFlags
            outCount = idx + 1
            precededBySpace = false

            if (budget != null && (idx and 0xFF) == 0) {
                budget.invoke()
            }
        }
        return ctx
    }

    private fun scanIdentRest(startPos: Int, end: Int): Int {
        val s = text
        val cc = CHAR_CLASSES
        var p = startPos
        while (p < end) {
            val ch = s[p].code
            if (ch < 128) {
                if ((cc[ch].toInt() and CC_IDENT_PART) == 0) break
                p++
            } else {
                p++
            }
        }
        return p
    }

    private fun startsWithQuotedAfterParen(offset: Int, limit: Int): Boolean {
        val s = text
        var p = offset
        while (p < limit && (s[p] == ' ' || s[p] == '\t')) p++
        return p < limit && (s[p] == '"' || s[p] == '\'')
    }

    private fun scanUrlSlow(parenPos: Int, end: Int): Int {
        val s = text
        var p = parenPos + 1
        while (p < end && s[p] != ')' && s[p] != '\n' && s[p] != '\r') {
            p++
        }
        if (p < end && s[p] == ')') p++
        return p
    }

    private fun scanMinusSlow(start: Int, end: Int): Long {
        val s = text
        val p1 = start + 1
        if (p1 >= end) {
            return packPosKind(p1, CssTokenKind.MINUS)
        }
        val c1 = s[p1]
        if (c1 == '-' && start + 2 < end && isIdentPartChar(s[start + 2])) {
            val q = scanIdentRest(start + 3, end)
            return packPosKind(q, CssTokenKind.CUSTOM_PROP)
        }
        if (isDigitChar(c1) || (c1 == '.' && start + 2 < end && isDigitChar(s[start + 2]))) {
            return scanNumberOrDimensionSlow(start, end)
        }
        if (isIdentStartChar(c1)) {
            val q = scanIdentRest(start + 2, end)
            if (q < end && s[q] == '(') {
                return packPosKind(q, CssTokenKind.FUNCTION_NAME)
            }
            return packPosKind(q, CssTokenKind.IDENTIFIER)
        }
        return packPosKind(p1, CssTokenKind.MINUS)
    }

    private fun scanAtKeywordSlow(start: Int, end: Int): Long {
        val s = text
        val kwStart = start + 1
        val p = scanIdentRest(kwStart + 1, end)
        val kwCc = GENERICUI_KW_CC
        val kwTrans = GENERICUI_KW_TRANS
        val kwAccept = GENERICUI_KW_ACCEPT
        val kwClasses = GENERICUI_KW_CLASS_COUNT
        var state = KeywordDfa.START
        var i = kwStart
        while (i < p) {
            val ch = s[i].code
            if (ch >= 128) {
                state = KeywordDfa.DEAD
                break
            }
            val cls = kwCc[ch].toInt() and 0xFF
            state = kwTrans[state * kwClasses + cls].toInt()
            if (state == KeywordDfa.DEAD) break
            i++
        }
        val dfaKind = if (state > KeywordDfa.DEAD) kwAccept[state] else -1
        val kind = if (dfaKind >= 0) dfaKind else CssTokenKind.AT_KEYWORD
        return packPosKind(p, kind)
    }

    private fun scanHashSlow(start: Int, end: Int): Long {
        val s = text
        val cc = CHAR_CLASSES
        val bodyStart = start + 1
        val p = scanIdentRest(bodyStart, end)
        val bodyLen = p - bodyStart
        var isHexColor = bodyLen == 3 || bodyLen == 4 || bodyLen == 6 || bodyLen == 8
        if (isHexColor) {
            var i = bodyStart
            while (i < p) {
                val hc = s[i].code
                if (hc >= 128 || (cc[hc].toInt() and CC_HEX) == 0) {
                    isHexColor = false
                    break
                }
                i++
            }
        }
        val kind = if (isHexColor) CssTokenKind.HASH_COLOR else CssTokenKind.HASH_ID
        return packPosKind(p, kind)
    }

    private fun scanNumberOrDimensionSlow(start: Int, end: Int): Long {
        val s = text
        var p = start
        if (p < end && (s[p] == '-' || s[p] == '+')) p++
        while (p < end && isDigitChar(s[p])) p++
        if (p + 1 < end && s[p] == '.' && isDigitChar(s[p + 1])) {
            p += 2
            while (p < end && isDigitChar(s[p])) p++
        }
        if (p + 1 < end && (s[p] == 'e' || s[p] == 'E')) {
            val exp1 = s[p + 1]
            if (isDigitChar(exp1)) {
                p += 2
                while (p < end && isDigitChar(s[p])) p++
            } else if ((exp1 == '+' || exp1 == '-') && p + 2 < end && isDigitChar(s[p + 2])) {
                p += 3
                while (p < end && isDigitChar(s[p])) p++
            }
        }
        val kind = if (p < end && s[p] == '%') {
            p++
            CssTokenKind.DIMENSION
        } else if (p < end && isIdentStartChar(s[p])) {
            p = scanIdentRest(p + 1, end)
            CssTokenKind.DIMENSION
        } else {
            CssTokenKind.NUMBER
        }
        return packPosKind(p, kind)
    }

    private fun scanSlashSlow(start: Int, end: Int, lineMode: Boolean): Long {
        val s = text
        val p1 = start + 1
        if (p1 >= end) {
            return packFull(p1, CssTokenKind.SLASH, 0, CTX_NORMAL)
        }
        val c1 = s[p1]
        if (c1 == '/') {
            var p = start + 2
            while (p < end && s[p] != '\n' && s[p] != '\r') p++
            return packFull(p, CssTokenKind.LINE_COMMENT, 0, CTX_NORMAL)
        }
        if (c1 == '*') {
            var p = start + 2
            var multiline = false
            var closed = false
            while (p < end) {
                val ch = s[p]
                p++
                if (!lineMode && (ch == '\n' || ch == '\r')) multiline = true
                if (ch == '*' && p < end && s[p] == '/') {
                    p++
                    closed = true
                    break
                }
            }
            if (lineMode) {
                val flags = if (!closed) CssTokenKind.FLAG_MULTILINE else 0
                val nextCtx = if (closed) CTX_NORMAL else CTX_BLOCK_COMMENT
                return packFull(p, CssTokenKind.BLOCK_COMMENT, flags, nextCtx)
            }
            var flags = 0
            if (multiline) flags = flags or CssTokenKind.FLAG_MULTILINE
            if (!closed) flags = flags or CssTokenKind.FLAG_UNTERMINATED
            return packFull(p, CssTokenKind.BLOCK_COMMENT, flags, CTX_NORMAL)
        }
        return packFull(p1, CssTokenKind.SLASH, 0, CTX_NORMAL)
    }

    private fun scanBlockCommentContinueSlow(start: Int, end: Int): Long {
        val s = text
        var p = start
        var closed = false
        while (p < end) {
            if (s[p] == '*' && p + 1 < end && s[p + 1] == '/') {
                p += 2
                closed = true
                break
            }
            p++
        }
        val nextCtx = if (closed) CTX_NORMAL else CTX_BLOCK_COMMENT
        return packFull(p, CssTokenKind.BLOCK_COMMENT, CssTokenKind.FLAG_MULTILINE, nextCtx)
    }

    private fun scanStringSlow(start: Int, end: Int): Long {
        val s = text
        val quote = s[start]
        var p = start + 1
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = s[p]
            p++
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '\\' && p < end) {
                p++
            } else if (ch == quote) {
                closed = true
                break
            }
        }
        var flags = 0
        if (multiline) flags = flags or CssTokenKind.FLAG_MULTILINE
        if (!closed) flags = flags or CssTokenKind.FLAG_UNTERMINATED
        return packFull(p, CssTokenKind.STRING, flags, CTX_NORMAL)
    }

    private fun isDigitChar(c: Char): Boolean = c in '0'..'9'

    private fun isIdentStartChar(c: Char): Boolean {
        val code = c.code
        return if (code < 128) (CHAR_CLASSES[code].toInt() and CC_IDENT_START) != 0 else true
    }

    private fun isIdentPartChar(c: Char): Boolean {
        val code = c.code
        return if (code < 128) (CHAR_CLASSES[code].toInt() and CC_IDENT_PART) != 0 else true
    }

    private fun packPosKind(pos: Int, kind: Int): Long =
        (pos.toLong() and 0xFFFFFFFFL) or ((kind.toLong() and 0xFFL) shl 32)

    private fun packFull(pos: Int, kind: Int, extraFlags: Int, nextCtx: Int): Long =
        (pos.toLong() and 0xFFFFFFFFL) or
            ((kind.toLong() and 0xFFL) shl 32) or
            ((extraFlags.toLong() and 0xFFL) shl 40) or
            ((nextCtx.toLong() and 0xFFL) shl 48)

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1

        private const val CTX_NORMAL = 0
        private const val CTX_BLOCK_COMMENT = 1
        private const val CTX_COUNT = 2

        private const val MAX_TRACKED_BRACE_DEPTH = 32

        private const val R_WS = 0
        private const val R_IDENT = 1
        private const val R_DIGIT = 2
        private const val R_DOT = 3
        private const val R_MINUS = 4
        private const val R_PLUS = 5
        private const val R_AT = 6
        private const val R_DOLLAR = 7
        private const val R_HASH = 8
        private const val R_SLASH = 9
        private const val R_QUOTE = 10
        private const val R_COLON = 11
        private const val R_STAR_TILDE = 12
        private const val R_ATTR_PREFIX = 13
        private const val R_LBRACE = 14
        private const val R_RBRACE = 15
        private const val R_PUNCT = 16
        private const val R_INVALID = 17
        private const val R_BLOCK_COMMENT = 18

        private const val CC_WS = 1 shl 0
        private const val CC_IDENT_START = 1 shl 1
        private const val CC_IDENT_PART = 1 shl 2
        private const val CC_DIGIT = 1 shl 3
        private const val CC_HEX = 1 shl 4

        private val CHAR_CLASS_TABLE: LexCharClassTable = LexCharClassTable.Builder()
            .add(CC_WS, " \t\u000B\u000C\n\r")
            .add(CC_IDENT_START or CC_IDENT_PART, 'a'..'z')
            .add(CC_IDENT_START or CC_IDENT_PART, 'A'..'Z')
            .add(CC_IDENT_START or CC_IDENT_PART, "_")
            .add(CC_IDENT_PART, "-")
            .add(CC_IDENT_PART or CC_DIGIT or CC_HEX, '0'..'9')
            .add(CC_HEX, 'a'..'f')
            .add(CC_HEX, 'A'..'F')
            .build()

        private val CHAR_CLASSES: ByteArray = CHAR_CLASS_TABLE.raw()

        private val ROUTE_TABLE: LexRouteTable = LexRouteTableBuilder(CTX_COUNT)
            .context(CTX_NORMAL) {
                default(R_INVALID)
                nonLatin1(R_IDENT)
                route(" \t\u000B\u000C\n\r", R_WS)
                route('a'..'z', R_IDENT)
                route('A'..'Z', R_IDENT)
                route('_', R_IDENT)
                route('0'..'9', R_DIGIT)
                route('.', R_DOT)
                route('-', R_MINUS)
                route('+', R_PLUS)
                route('@', R_AT)
                route('$', R_DOLLAR)
                route('#', R_HASH)
                route('/', R_SLASH)
                route("\"'", R_QUOTE)
                route(':', R_COLON)
                route("*~", R_STAR_TILDE)
                route("|^", R_ATTR_PREFIX)
                route('{', R_LBRACE)
                route('}', R_RBRACE)
                route("&%>;,!=()[]", R_PUNCT)
            }
            .context(CTX_BLOCK_COMMENT) {
                default(R_BLOCK_COMMENT)
                nonLatin1(R_BLOCK_COMMENT)
            }
            .build()

        private val ROUTES: ByteArray = ROUTE_TABLE.raw()
        private val NON_LATIN1: ByteArray = ROUTE_TABLE.rawNonLatin1()

        private val PUNCT_KINDS: IntArray = IntArray(128).apply {
            this['&'.code] = CssTokenKind.AMP
            this['%'.code] = CssTokenKind.PERCENT
            this['>'.code] = CssTokenKind.GT
            this[';'.code] = CssTokenKind.SEMI
            this[','.code] = CssTokenKind.COMMA
            this['!'.code] = CssTokenKind.BANG
            this['='.code] = CssTokenKind.EQUALS
            this['('.code] = CssTokenKind.LPAREN
            this[')'.code] = CssTokenKind.RPAREN
            this['['.code] = CssTokenKind.LBRACK
            this[']'.code] = CssTokenKind.RBRACK
        }

        private val GENERICUI_DIRECTIVE_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = true).apply {
            add("windows", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("macos", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("ios", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("ipados", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("android", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("gtk", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("kde", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("swing", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("curses", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("web", CssTokenKind.GENERICUI_AT_KEYWORD)
            add("backend", CssTokenKind.GENERICUI_AT_KEYWORD)
        }.build()

        private val GENERICUI_KW_CC: ByteArray = GENERICUI_DIRECTIVE_DFA.rawCharClass()
        private val GENERICUI_KW_TRANS: ShortArray = GENERICUI_DIRECTIVE_DFA.rawTrans()
        private val GENERICUI_KW_ACCEPT: IntArray = GENERICUI_DIRECTIVE_DFA.rawAccept()
        private val GENERICUI_KW_CLASS_COUNT: Int = GENERICUI_DIRECTIVE_DFA.classCount
    }
}
