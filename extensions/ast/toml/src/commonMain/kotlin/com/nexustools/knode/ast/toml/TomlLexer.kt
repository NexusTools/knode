package com.nexustools.knode.ast.toml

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

private const val T_MASK_WS: Int = 1
private const val T_MASK_BARE_KEY: Int = 2
private const val T_MASK_HEX: Int = 4
private const val T_MASK_OCT: Int = 8
private const val T_MASK_BIN: Int = 16
private const val T_MASK_NUM_EXTRA: Int = 32

private val TOML_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(T_MASK_WS, " \t")
    .add(T_MASK_BARE_KEY, 'a'..'z')
    .add(T_MASK_BARE_KEY, 'A'..'Z')
    .add(T_MASK_BARE_KEY, '0'..'9')
    .add(T_MASK_BARE_KEY, "_-")
    .add(T_MASK_HEX, '0'..'9')
    .add(T_MASK_HEX, 'a'..'f')
    .add(T_MASK_HEX, 'A'..'F')
    .add(T_MASK_OCT, '0'..'7')
    .add(T_MASK_BIN, "01")
    .add(T_MASK_NUM_EXTRA, "._eExXbBoOaAcCdDfF-")
    .build()

private val TOML_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("true", TomlTokenKind.BOOLEAN)
    .add("false", TomlTokenKind.BOOLEAN)
    .add("inf", TomlTokenKind.FLOAT)
    .add("nan", TomlTokenKind.FLOAT)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_MULTILINE_BASIC: Int = 1
private const val CTX_MULTILINE_LITERAL: Int = 2

// Contiguous dense route IDs 0..16 -> JVM tableswitch
private const val R_WS: Int = 0
private const val R_NL: Int = 1
private const val R_HASH: Int = 2
private const val R_LBRACKET: Int = 3
private const val R_RBRACKET: Int = 4
private const val R_LBRACE: Int = 5
private const val R_RBRACE: Int = 6
private const val R_EQUALS: Int = 7
private const val R_DOT: Int = 8
private const val R_COMMA: Int = 9
private const val R_DQUOTE: Int = 10
private const val R_SQUOTE: Int = 11
private const val R_DIGIT: Int = 12
private const val R_SIGN: Int = 13
private const val R_BARE: Int = 14
private const val R_INVALID: Int = 15
private const val R_CONT: Int = 16

private val TOML_ROUTES: LexRouteTable = LexRouteTableBuilder(3)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        nonLatin1(R_INVALID)
        route(" \t", R_WS)
        route("\n\r", R_NL)
        route('#', R_HASH)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('=', R_EQUALS)
        route('.', R_DOT)
        route(',', R_COMMA)
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('0'..'9', R_DIGIT)
        route("+-", R_SIGN)
        route('a'..'z', R_BARE)
        route('A'..'Z', R_BARE)
        route('_', R_BARE)
    }
    .context(CTX_MULTILINE_BASIC) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_MULTILINE_LITERAL) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class TomlLexer(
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
        outKinds[c] = TomlTokenKind.EOF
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
        outKinds[c] = TomlTokenKind.EOF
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
        val clsTbl = TOML_CHAR_CLASSES.raw()
        val routes = TOML_ROUTES.raw()
        val fallback = TOML_ROUTES.rawNonLatin1()
        val dfaCls = TOML_KW_DFA.rawCharClass()
        val dfaTrans = TOML_KW_DFA.rawTrans()
        val dfaAccept = TOML_KW_DFA.rawAccept()
        val dfaClasses = TOML_KW_DFA.classCount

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
                    while (q < end && (src[q] == ' ' || src[q] == '\t')) q++
                    p = q
                    continue
                }

                R_NL -> {
                    tokKind = TomlTokenKind.NEWLINE
                    tokEnd = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                }

                R_HASH -> {
                    var q = p + 1
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    tokKind = TomlTokenKind.COMMENT
                    tokEnd = q
                }

                R_LBRACKET -> { tokKind = TomlTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = TomlTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = TomlTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = TomlTokenKind.RBRACE; tokEnd = p + 1 }
                R_EQUALS -> { tokKind = TomlTokenKind.EQUALS; tokEnd = p + 1 }
                R_DOT -> { tokKind = TomlTokenKind.DOT; tokEnd = p + 1 }
                R_COMMA -> { tokKind = TomlTokenKind.COMMA; tokEnd = p + 1 }

                R_DQUOTE -> {
                    if (p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                        val packed = scanMultilineBasicSlow(src, p + 3, end)
                        tokKind = TomlTokenKind.MULTILINE_BASIC_STRING
                        tokEnd = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokFlags = (low ushr 8) and 0xFFFF
                        if ((low and CONT_STAY_BIT) != 0) ctx = CTX_MULTILINE_BASIC
                    } else {
                        val packed = scanBasicStringFastOrSlow(src, p, end)
                        tokKind = TomlTokenKind.BASIC_STRING
                        tokEnd = (packed ushr 32).toInt()
                        tokFlags = packed.toInt()
                    }
                }

                R_SQUOTE -> {
                    if (p + 2 < end && src[p + 1] == '\'' && src[p + 2] == '\'') {
                        val packed = scanMultilineLiteralSlow(src, p + 3, end)
                        tokKind = TomlTokenKind.MULTILINE_LITERAL_STRING
                        tokEnd = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokFlags = (low ushr 8) and 0xFFFF
                        if ((low and CONT_STAY_BIT) != 0) ctx = CTX_MULTILINE_LITERAL
                    } else {
                        val packed = scanLiteralStringFast(src, p, end)
                        tokKind = TomlTokenKind.LITERAL_STRING
                        tokEnd = (packed ushr 32).toInt()
                        tokFlags = packed.toInt()
                    }
                }

                R_DIGIT -> {
                    val hasDtCue = (p + 4 < end && (src[p + 2] == ':' || src[p + 4] == '-'))
                    if (hasDtCue) {
                        val dt = tryScanDateTime(src, p, end, clsTbl)
                        if (dt != 0L) {
                            tokKind = TomlTokenKind.DATETIME
                            tokFlags = dt.toInt() and 0xFFFF
                            tokEnd = (dt ushr 32).toInt()
                        } else {
                            val packed = scanNumberOrBareSlow(src, p, end, clsTbl)
                            tokKind = packed.toInt() and 0xFF
                            tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                            tokEnd = (packed ushr 32).toInt()
                        }
                    } else {
                        var q = p + 1
                        while (q < end && src[q] in '0'..'9') q++
                        if (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and (T_MASK_NUM_EXTRA or T_MASK_BARE_KEY)) != 0) {
                            val packed = scanNumberOrBareSlow(src, p, end, clsTbl)
                            tokKind = packed.toInt() and 0xFF
                            tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                            tokEnd = (packed ushr 32).toInt()
                        } else {
                            tokKind = TomlTokenKind.INTEGER
                            tokEnd = q
                        }
                    }
                }

                R_SIGN -> {
                    val packed = scanSignedSlow(src, p, end, clsTbl)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                }

                R_BARE -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and T_MASK_BARE_KEY) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    val acc = dfaAccept[st]
                    if (acc >= 0) {
                        tokKind = acc
                        if (acc == TomlTokenKind.FLOAT) tokFlags = TomlTokenKind.FLAG_SPECIAL_FLOAT
                    } else {
                        tokKind = TomlTokenKind.BARE_KEY
                    }
                    tokEnd = q
                }

                R_CONT -> {
                    val packed = if (ctx == CTX_MULTILINE_BASIC) {
                        scanMultilineBasicSlow(src, p, end)
                    } else {
                        scanMultilineLiteralSlow(src, p, end)
                    }
                    tokKind = if (ctx == CTX_MULTILINE_BASIC) {
                        TomlTokenKind.MULTILINE_BASIC_STRING
                    } else {
                        TomlTokenKind.MULTILINE_LITERAL_STRING
                    }
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = (low ushr 8) and 0xFFFF
                    if ((low and CONT_STAY_BIT) == 0) ctx = CTX_NORMAL
                }

                else -> {
                    tokKind = TomlTokenKind.INVALID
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
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = ctx.toLong(), primaryMode = ctx)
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

    private fun scanBasicStringFastOrSlow(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var flags = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '"') return ((p + 1).toLong() shl 32) or flags.toLong()
            if (ch == '\n' || ch == '\r') {
                return (p.toLong() shl 32) or (flags or TomlTokenKind.FLAG_UNTERMINATED).toLong()
            }
            if (ch == '\\') {
                flags = flags or TomlTokenKind.FLAG_ESCAPED
                p += if (p + 1 < end) 2 else 1
                continue
            }
            p++
        }
        return (p.toLong() shl 32) or (flags or TomlTokenKind.FLAG_UNTERMINATED).toLong()
    }

    private fun scanLiteralStringFast(src: String, start: Int, end: Int): Long {
        var p = start + 1
        while (p < end) {
            val ch = src[p]
            if (ch == '\'') return ((p + 1).toLong() shl 32)
            if (ch == '\n' || ch == '\r') {
                return (p.toLong() shl 32) or TomlTokenKind.FLAG_UNTERMINATED.toLong()
            }
            p++
        }
        return (p.toLong() shl 32) or TomlTokenKind.FLAG_UNTERMINATED.toLong()
    }

    private fun scanMultilineBasicSlow(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        var flags = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '"' && p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                p += 3
                var extra = 0
                while (extra < 2 && p < end && src[p] == '"') {
                    p++
                    extra++
                }
                return (p.toLong() shl 32) or (flags shl 8).toLong()
            }
            if (ch == '\\') {
                flags = flags or TomlTokenKind.FLAG_ESCAPED
                p += if (p + 1 < end) 2 else 1
                continue
            }
            p++
        }
        flags = flags or TomlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or ((flags shl 8) or CONT_STAY_BIT).toLong()
    }

    private fun scanMultilineLiteralSlow(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        while (p < end) {
            if (src[p] == '\'' && p + 2 < end && src[p + 1] == '\'' && src[p + 2] == '\'') {
                p += 3
                var extra = 0
                while (extra < 2 && p < end && src[p] == '\'') {
                    p++
                    extra++
                }
                return (p.toLong() shl 32)
            }
            p++
        }
        val fl = TomlTokenKind.FLAG_UNTERMINATED shl 8
        return (p.toLong() shl 32) or (fl or CONT_STAY_BIT).toLong()
    }

    private fun tryScanDateTime(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        if (start + 10 <= end &&
            isDigit(src[start]) && isDigit(src[start + 1]) && isDigit(src[start + 2]) && isDigit(src[start + 3]) &&
            src[start + 4] == '-' &&
            isDigit(src[start + 5]) && isDigit(src[start + 6]) &&
            src[start + 7] == '-' &&
            isDigit(src[start + 8]) && isDigit(src[start + 9])
        ) {
            var p = start + 10
            if (p < end && (src[p] == 'T' || src[p] == 't' || (src[p] == ' ' && p + 5 < end && isTimePrefix(src, p + 1, end)))) {
                val timeEnd = scanTimePart(src, p + 1, end)
                if (timeEnd > p + 1) {
                    val offEnd = scanOffsetPart(src, timeEnd, end)
                    val flag = if (offEnd > timeEnd) TomlTokenKind.FLAG_OFFSET_DATETIME else TomlTokenKind.FLAG_LOCAL_DATETIME
                    return (offEnd.toLong() shl 32) or flag.toLong()
                }
            }
            if (p >= end || !isBareKeyChar(src[p], clsTbl)) {
                return (p.toLong() shl 32) or TomlTokenKind.FLAG_LOCAL_DATE.toLong()
            }
        }
        if (isTimePrefix(src, start, end)) {
            val tEnd = scanTimePart(src, start, end)
            if (tEnd > start && (tEnd >= end || !isBareKeyChar(src[tEnd], clsTbl))) {
                return (tEnd.toLong() shl 32) or TomlTokenKind.FLAG_LOCAL_TIME.toLong()
            }
        }
        return 0L
    }

    private fun scanSignedSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        val c = src[start]
        if (start + 1 >= end) {
            return if (c == '-') ((start + 1).toLong() shl 32) or TomlTokenKind.BARE_KEY.toLong()
            else ((start + 1).toLong() shl 32) or TomlTokenKind.INVALID.toLong()
        }
        val next = src[start + 1]
        if (next in '0'..'9') {
            return scanNumberOrBareSlow(src, start, end, clsTbl)
        }
        if (start + 4 <= end &&
            (src.regionMatches(start + 1, "inf", 0, 3) || src.regionMatches(start + 1, "nan", 0, 3)) &&
            (start + 4 == end || !isBareKeyChar(src[start + 4], clsTbl))
        ) {
            val fl = TomlTokenKind.FLAG_SPECIAL_FLOAT shl 8
            return ((start + 4).toLong() shl 32) or (TomlTokenKind.FLOAT or fl).toLong()
        }
        if (c == '-') {
            var q = start + 1
            while (q < end && isBareKeyChar(src[q], clsTbl)) q++
            return (q.toLong() shl 32) or TomlTokenKind.BARE_KEY.toLong()
        }
        return ((start + 1).toLong() shl 32) or TomlTokenKind.INVALID.toLong()
    }

    private fun scanNumberOrBareSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        var p = start
        if (src[p] == '+' || src[p] == '-') p++
        if (p + 2 <= end && src[p] == '0') {
            val base = src[p + 1]
            if (base == 'x' || base == 'o' || base == 'b') {
                p += 2
                val mask = when (base) {
                    'x' -> T_MASK_HEX
                    'o' -> T_MASK_OCT
                    else -> T_MASK_BIN
                }
                val flag = when (base) {
                    'x' -> TomlTokenKind.FLAG_HEX
                    'o' -> TomlTokenKind.FLAG_OCT
                    else -> TomlTokenKind.FLAG_BIN
                }
                while (p < end) {
                    val ch = src[p]
                    val code = ch.code
                    if (ch == '_' || (code < 128 && (clsTbl[code].toInt() and mask) != 0)) p++ else break
                }
                return (p.toLong() shl 32) or (TomlTokenKind.INTEGER or (flag shl 8)).toLong()
            }
        }
        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        if (p < end && (src[p] in 'a'..'z' || src[p] in 'A'..'Z' || src[p] == '-')) {
            if (src[p] != 'e' && src[p] != 'E') {
                while (p < end && isBareKeyChar(src[p], clsTbl)) p++
                return (p.toLong() shl 32) or TomlTokenKind.BARE_KEY.toLong()
            }
        }
        var isFloat = false
        if (p + 1 < end && src[p] == '.' && src[p + 1] in '0'..'9') {
            isFloat = true
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            val next = if (p + 1 < end) src[p + 1] else '\u0000'
            if (next in '0'..'9' || ((next == '+' || next == '-') && p + 2 < end && src[p + 2] in '0'..'9')) {
                isFloat = true
                p++
                if (src[p] == '+' || src[p] == '-') p++
                while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
            }
        }
        val kind = if (isFloat) TomlTokenKind.FLOAT else TomlTokenKind.INTEGER
        return (p.toLong() shl 32) or kind.toLong()
    }

    private fun isTimePrefix(src: String, offset: Int, end: Int): Boolean =
        offset + 5 <= end &&
            isDigit(src[offset]) && isDigit(src[offset + 1]) &&
            src[offset + 2] == ':' &&
            isDigit(src[offset + 3]) && isDigit(src[offset + 4])

    private fun scanTimePart(src: String, start: Int, end: Int): Int {
        if (!isTimePrefix(src, start, end)) return start
        var p = start + 5
        if (p + 3 <= end && src[p] == ':' && isDigit(src[p + 1]) && isDigit(src[p + 2])) {
            p += 3
            if (p + 1 < end && src[p] == '.' && isDigit(src[p + 1])) {
                p++
                while (p < end && isDigit(src[p])) p++
            }
        }
        return p
    }

    private fun scanOffsetPart(src: String, start: Int, end: Int): Int {
        if (start >= end) return start
        val ch = src[start]
        if (ch == 'Z' || ch == 'z') return start + 1
        if ((ch == '+' || ch == '-') && start + 6 <= end &&
            isDigit(src[start + 1]) && isDigit(src[start + 2]) &&
            src[start + 3] == ':' &&
            isDigit(src[start + 4]) && isDigit(src[start + 5])
        ) {
            return start + 6
        }
        return start
    }

    private fun isDigit(c: Char): Boolean = c in '0'..'9'

    private fun isBareKeyChar(c: Char, clsTbl: ByteArray): Boolean {
        val code = c.code
        return code < 128 && (clsTbl[code].toInt() and T_MASK_BARE_KEY) != 0
    }

    companion object {
        private const val CONT_STAY_BIT: Int = 1 shl 24

        fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
            TomlLexer(doc.text, options.budgetCheck).tokenizeAll()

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
            return TomlLexer(doc.text, null).tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
