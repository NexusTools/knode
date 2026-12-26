package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val J_MASK_WS: Int = 1
private const val J_MASK_DIGIT: Int = 2
private const val J_MASK_HEX: Int = 4
private const val J_MASK_IDENT_START: Int = 8
private const val J_MASK_IDENT_PART: Int = 16
private const val J_MASK_NUM_EXTRA: Int = 32

private val JSON_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(J_MASK_WS, " \t\u000B\u000C\n\r")
    .add(J_MASK_DIGIT or J_MASK_HEX or J_MASK_IDENT_PART, '0'..'9')
    .add(J_MASK_HEX, 'a'..'f')
    .add(J_MASK_HEX, 'A'..'F')
    .add(J_MASK_IDENT_START or J_MASK_IDENT_PART, 'a'..'z')
    .add(J_MASK_IDENT_START or J_MASK_IDENT_PART, 'A'..'Z')
    .add(J_MASK_IDENT_START or J_MASK_IDENT_PART, "_$")
    .add(J_MASK_NUM_EXTRA, ".eExX")
    .build()

private val JSON_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("true", JsonTokenKind.TRUE)
    .add("false", JsonTokenKind.FALSE)
    .add("null", JsonTokenKind.NULL)
    .add("Infinity", JsonTokenKind.INFINITY)
    .add("NaN", JsonTokenKind.NAN)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_STRING_DOUBLE: Int = 2
private const val CTX_STRING_SINGLE: Int = 3

// Contiguous dense route IDs 0..16 -> JVM tableswitch
private const val R_WS: Int = 0
private const val R_LBRACE: Int = 1
private const val R_RBRACE: Int = 2
private const val R_LBRACKET: Int = 3
private const val R_RBRACKET: Int = 4
private const val R_COLON: Int = 5
private const val R_COMMA: Int = 6
private const val R_DQUOTE: Int = 7
private const val R_SQUOTE: Int = 8
private const val R_SLASH: Int = 9
private const val R_SIGN: Int = 10
private const val R_DOT: Int = 11
private const val R_DIGIT: Int = 12
private const val R_IDENT: Int = 13
private const val R_NON_ASCII: Int = 14
private const val R_INVALID: Int = 15
private const val R_CONT: Int = 16

private val JSON_ROUTES: LexRouteTable = LexRouteTableBuilder(4)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)
        route(" \t\u000B\u000C\n\r", R_WS)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route(':', R_COLON)
        route(',', R_COMMA)
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('/', R_SLASH)
        route("+-", R_SIGN)
        route('.', R_DOT)
        route('0'..'9', R_DIGIT)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route("_$", R_IDENT)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_STRING_DOUBLE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_STRING_SINGLE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class JsonLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        val c = outCount
        outKinds[c] = JsonTokenKind.EOF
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
        outKinds[c] = JsonTokenKind.EOF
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
        val clsTbl = JSON_CHAR_CLASSES.raw()
        val routes = JSON_ROUTES.raw()
        val fallback = JSON_ROUTES.rawNonLatin1()
        val dfaCls = JSON_KW_DFA.rawCharClass()
        val dfaTrans = JSON_KW_DFA.rawTrans()
        val dfaAccept = JSON_KW_DFA.rawAccept()
        val dfaClasses = JSON_KW_DFA.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        var p = startOffset
        var budgetOps = 0
        var ctx = initialState?.primaryMode ?: CTX_NORMAL

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokFlags = 0

            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256 || (clsTbl[w].toInt() and J_MASK_WS) == 0) break
                        q++
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) {
                            budgetOps = 0
                            check.invoke()
                        }
                    }
                    p = q
                    continue
                }

                R_LBRACE -> { tokKind = JsonTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = JsonTokenKind.RBRACE; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = JsonTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = JsonTokenKind.RBRACKET; tokEnd = p + 1 }
                R_COLON -> { tokKind = JsonTokenKind.COLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = JsonTokenKind.COMMA; tokEnd = p + 1 }

                R_DQUOTE -> {
                    val packed = scanStringFastOrSlow(src, p, end, '"')
                    tokKind = JsonTokenKind.STRING
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = low and 0x7FFF
                    if ((low and CONT_FLAG_BIT) != 0) ctx = CTX_STRING_DOUBLE
                }

                R_SQUOTE -> {
                    val packed = scanStringFastOrSlow(src, p, end, '\'')
                    tokKind = JsonTokenKind.SINGLE_STRING
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = low and 0x7FFF
                    if ((low and CONT_FLAG_BIT) != 0) ctx = CTX_STRING_SINGLE
                }

                R_SLASH -> {
                    val next = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (next == '/') {
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = JsonTokenKind.LINE_COMMENT
                        tokEnd = q
                    } else if (next == '*') {
                        val packed = scanBlockCommentBody(src, p + 2, end)
                        tokKind = JsonTokenKind.BLOCK_COMMENT
                        tokEnd = (packed ushr 32).toInt()
                        if (packed.toInt() != 0) {
                            tokFlags = JsonTokenKind.FLAG_UNTERMINATED
                            ctx = CTX_BLOCK_COMMENT
                        }
                    } else {
                        tokKind = JsonTokenKind.INVALID
                        tokEnd = p + 1
                    }
                }

                R_SIGN -> {
                    val packed = scanSignedSlow(src, p, end, clsTbl)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                }

                R_DOT -> {
                    if (p + 1 < end && src[p + 1] in '0'..'9') {
                        val packed = scanNumberSlow(src, p, end, clsTbl)
                        tokKind = packed.toInt() and 0xFF
                        tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                        tokEnd = (packed ushr 32).toInt()
                    } else {
                        tokKind = JsonTokenKind.INVALID
                        tokEnd = p + 1
                    }
                }

                R_DIGIT -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    val hasLeadingZero = (q - p > 1 && c == '0'.code)
                    if (hasLeadingZero || (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and J_MASK_NUM_EXTRA) != 0)) {
                        val packed = scanNumberSlow(src, p, end, clsTbl)
                        tokKind = packed.toInt() and 0xFF
                        tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                        tokEnd = (packed ushr 32).toInt()
                    } else {
                        tokKind = JsonTokenKind.NUMBER
                        tokEnd = q
                    }
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and J_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentEnd(src, q, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else JsonTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NON_ASCII -> {
                    tokKind = JsonTokenKind.IDENTIFIER
                    tokEnd = scanNonAsciiIdentEnd(src, p + 1, end, clsTbl)
                }

                R_CONT -> {
                    val packed = scanContinuationSlow(src, p, end, ctx)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                    if ((tokFlags and JsonTokenKind.FLAG_UNTERMINATED) == 0 || ctx != CTX_BLOCK_COMMENT) {
                        ctx = if ((packed.toInt() and CONT_STAY_FLAG) != 0) ctx else CTX_NORMAL
                    }
                }

                else -> {
                    tokKind = JsonTokenKind.INVALID
                    tokEnd = p + 1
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
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = ctx.toLong(),
            primaryMode = ctx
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

    private fun scanStringFastOrSlow(src: String, start: Int, end: Int, quote: Char): Long {
        var p = start + 1
        while (p < end) {
            val ch = src[p]
            if (ch == quote) return ((p + 1).toLong() shl 32)
            if (ch == '\\' || ch == '\n' || ch == '\r') {
                return scanStringEscapeSlow(src, p, end, quote)
            }
            p++
        }
        return (p.toLong() shl 32) or JsonTokenKind.FLAG_UNTERMINATED.toLong()
    }

    private fun scanStringEscapeSlow(src: String, firstSpecial: Int, end: Int, quote: Char): Long {
        var p = firstSpecial
        var flags = 0
        while (p < end) {
            val ch = src[p]
            if (ch == quote) {
                return ((p + 1).toLong() shl 32) or flags.toLong()
            }
            if (ch == '\n' || ch == '\r') {
                return (p.toLong() shl 32) or (flags or JsonTokenKind.FLAG_UNTERMINATED).toLong()
            }
            if (ch == '\\') {
                flags = flags or JsonTokenKind.FLAG_ESCAPED
                p++
                if (p >= end) {
                    return (p.toLong() shl 32) or (flags or JsonTokenKind.FLAG_UNTERMINATED or CONT_FLAG_BIT).toLong()
                }
                val esc = src[p++]
                if (esc == '\r') {
                    if (p < end && src[p] == '\n') p++
                    if (p >= end) {
                        return (p.toLong() shl 32) or (flags or JsonTokenKind.FLAG_UNTERMINATED or CONT_FLAG_BIT).toLong()
                    }
                } else if (esc == '\n') {
                    if (p >= end) {
                        return (p.toLong() shl 32) or (flags or JsonTokenKind.FLAG_UNTERMINATED or CONT_FLAG_BIT).toLong()
                    }
                }
                continue
            }
            p++
        }
        return (p.toLong() shl 32) or (flags or JsonTokenKind.FLAG_UNTERMINATED).toLong()
    }

    private fun scanBlockCommentBody(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        while (p < end) {
            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') {
                return ((p + 2).toLong() shl 32)
            }
            p++
        }
        return (p.toLong() shl 32) or 1L
    }

    private fun scanContinuationSlow(src: String, start: Int, end: Int, ctx: Int): Long {
        if (ctx == CTX_BLOCK_COMMENT) {
            val packed = scanBlockCommentBody(src, start, end)
            val cEnd = (packed ushr 32).toInt()
            val unterm = packed.toInt() != 0
            val fl = if (unterm) (JsonTokenKind.FLAG_UNTERMINATED shl 8) or CONT_STAY_FLAG else 0
            return (cEnd.toLong() shl 32) or (JsonTokenKind.BLOCK_COMMENT or fl).toLong()
        }
        val quote = if (ctx == CTX_STRING_DOUBLE) '"' else '\''
        val kind = if (ctx == CTX_STRING_DOUBLE) JsonTokenKind.STRING else JsonTokenKind.SINGLE_STRING
        val packed = scanStringEscapeSlow(src, start, end, quote)
        val sEnd = (packed ushr 32).toInt()
        val low = packed.toInt()
        val stay = if ((low and CONT_FLAG_BIT) != 0) CONT_STAY_FLAG else 0
        val fl = (low and 0x7FFF) shl 8
        return (sEnd.toLong() shl 32) or (kind or fl or stay).toLong()
    }

    private fun scanSignedSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        if (start + 1 >= end) {
            return ((start + 1).toLong() shl 32) or JsonTokenKind.INVALID.toLong()
        }
        val next = src[start + 1]
        if (next in '0'..'9' || next == '.') {
            return scanNumberSlow(src, start, end, clsTbl)
        }
        if (start + 9 <= end && src.regionMatches(start + 1, "Infinity", 0, 8) &&
            (start + 9 == end || !isIdentPartChar(src[start + 9], clsTbl))
        ) {
            val fl = JsonTokenKind.FLAG_SIGNED_SPECIAL_NUMBER shl 8
            return ((start + 9).toLong() shl 32) or (JsonTokenKind.INFINITY or fl).toLong()
        }
        if (start + 4 <= end && src.regionMatches(start + 1, "NaN", 0, 3) &&
            (start + 4 == end || !isIdentPartChar(src[start + 4], clsTbl))
        ) {
            val fl = JsonTokenKind.FLAG_SIGNED_SPECIAL_NUMBER shl 8
            return ((start + 4).toLong() shl 32) or (JsonTokenKind.NAN or fl).toLong()
        }
        return ((start + 1).toLong() shl 32) or JsonTokenKind.INVALID.toLong()
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        var p = start
        var flags = 0
        val first = src[p]
        if (first == '+') {
            flags = flags or JsonTokenKind.FLAG_LEADING_PLUS
            p++
        } else if (first == '-') {
            p++
        }

        if (p + 1 < end && src[p] == '0' && (src[p + 1] == 'x' || src[p + 1] == 'X')) {
            flags = flags or JsonTokenKind.FLAG_HEX_NUMBER
            p += 2
            while (p < end) {
                val ch = src[p].code
                if (ch >= 128 || (clsTbl[ch].toInt() and J_MASK_HEX) == 0) break
                p++
            }
            return (p.toLong() shl 32) or (JsonTokenKind.NUMBER or (flags shl 8)).toLong()
        }

        val intStart = p
        while (p < end && src[p] in '0'..'9') p++
        val intLen = p - intStart
        if (intLen == 0) {
            flags = flags or JsonTokenKind.FLAG_LEADING_OR_TRAILING_DOT
        } else if (intLen > 1 && src[intStart] == '0') {
            flags = flags or JsonTokenKind.FLAG_LEADING_ZERO
        }

        if (p < end && src[p] == '.') {
            p++
            val fracStart = p
            while (p < end && src[p] in '0'..'9') p++
            if (p == fracStart) {
                flags = flags or JsonTokenKind.FLAG_LEADING_OR_TRAILING_DOT
            }
        }

        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            val expStart = p
            while (p < end && src[p] in '0'..'9') p++
            if (p == expStart) {
                return (p.toLong() shl 32) or (JsonTokenKind.INVALID or (flags shl 8)).toLong()
            }
        }
        return (p.toLong() shl 32) or (JsonTokenKind.NUMBER or (flags shl 8)).toLong()
    }

    private fun scanNonAsciiIdentEnd(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and J_MASK_IDENT_PART) != 0) q++ else break
            } else {
                q++
            }
        }
        return q
    }

    private fun isIdentPartChar(c: Char, clsTbl: ByteArray): Boolean {
        val code = c.code
        return if (code < 128) (clsTbl[code].toInt() and J_MASK_IDENT_PART) != 0 else true
    }

    companion object {
        private const val CONT_FLAG_BIT: Int = 1 shl 15
        private const val CONT_STAY_FLAG: Int = 1 shl 24

        fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
            JsonLexer(doc.text, options.budgetCheck).tokenizeAll()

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
            return JsonLexer(doc.text, null).tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
