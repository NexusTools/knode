package com.nexustools.knode.ast.yaml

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

private const val Y_MASK_WS: Int = 1
private const val Y_MASK_NL: Int = 2
private const val Y_MASK_PLAIN_STOP_FLOW: Int = 4
private const val Y_MASK_HEX: Int = 8
private const val Y_MASK_OCT: Int = 16
private const val Y_MASK_ANCHOR_STOP: Int = 32

private val YAML_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(Y_MASK_WS, " \t")
    .add(Y_MASK_NL, "\n\r")
    .add(Y_MASK_PLAIN_STOP_FLOW, ",{}[]")
    .add(Y_MASK_HEX, '0'..'9')
    .add(Y_MASK_HEX, 'a'..'f')
    .add(Y_MASK_HEX, 'A'..'F')
    .add(Y_MASK_OCT, '0'..'7')
    .add(Y_MASK_ANCHOR_STOP, " \t\n\r,{}[]")
    .build()

private val YAML_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("true", YamlTokenKind.BOOLEAN)
    .add("True", YamlTokenKind.BOOLEAN)
    .add("TRUE", YamlTokenKind.BOOLEAN)
    .add("false", YamlTokenKind.BOOLEAN)
    .add("False", YamlTokenKind.BOOLEAN)
    .add("FALSE", YamlTokenKind.BOOLEAN)
    .add("null", YamlTokenKind.NULL)
    .add("Null", YamlTokenKind.NULL)
    .add("NULL", YamlTokenKind.NULL)
    .add("~", YamlTokenKind.NULL)
    .build()

private val YAML_INF_NAN_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = true)
    .add(".inf", YamlTokenKind.NUMBER)
    .add("+.inf", YamlTokenKind.NUMBER)
    .add("-.inf", YamlTokenKind.NUMBER)
    .add(".nan", YamlTokenKind.NUMBER)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_NORMAL: Int = 1
private const val CTX_FLOW: Int = 2
private const val CTX_BLOCK_SCALAR: Int = 3
private const val CTX_DOUBLE_QUOTE: Int = 4
private const val CTX_SINGLE_QUOTE: Int = 5

// Contiguous dense route IDs 0..18 -> JVM tableswitch
private const val R_LINE_START: Int = 0
private const val R_WS: Int = 1
private const val R_NL: Int = 2
private const val R_HASH: Int = 3
private const val R_LBRACE: Int = 4
private const val R_RBRACE: Int = 5
private const val R_LBRACKET: Int = 6
private const val R_RBRACKET: Int = 7
private const val R_COMMA: Int = 8
private const val R_DQUOTE: Int = 9
private const val R_SQUOTE: Int = 10
private const val R_AMP: Int = 11
private const val R_STAR: Int = 12
private const val R_BANG: Int = 13
private const val R_PIPE_GT: Int = 14
private const val R_DASH_QMARK: Int = 15
private const val R_COLON: Int = 16
private const val R_SCALAR: Int = 17
private const val R_CONT: Int = 18

private fun LexRouteTableBuilder.ContextBuilder.addYamlBodyRoutes(isFlow: Boolean) {
    default(R_SCALAR)
    nonLatin1(R_SCALAR)
    route(" \t", R_WS)
    route("\n\r", R_NL)
    route('#', R_HASH)
    route('{', R_LBRACE)
    route('}', R_RBRACE)
    route('[', R_LBRACKET)
    route(']', R_RBRACKET)
    if (isFlow) route(',', R_COMMA)
    route('"', R_DQUOTE)
    route('\'', R_SQUOTE)
    route('&', R_AMP)
    route('*', R_STAR)
    route('!', R_BANG)
    if (!isFlow) {
        route("|>", R_PIPE_GT)
        route("-?", R_DASH_QMARK)
    } else {
        route('?', R_DASH_QMARK)
    }
    route(':', R_COLON)
}

private val YAML_ROUTES: LexRouteTable = LexRouteTableBuilder(6)
    .context(CTX_LINE_START) {
        default(R_LINE_START)
        nonLatin1(R_LINE_START)
        route("\n\r", R_NL)
    }
    .context(CTX_NORMAL) { addYamlBodyRoutes(isFlow = false) }
    .context(CTX_FLOW) { addYamlBodyRoutes(isFlow = true) }
    .context(CTX_BLOCK_SCALAR) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_DOUBLE_QUOTE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_SINGLE_QUOTE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class YamlLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private var flowDepth: Int = 0
    private var blockMinIndent: Int = 0
    private var activeBlockHeaderIndent: Int = 0
    private var pendingBlockScalar: Boolean = false
    private var pendingExplicitIndent: Int = 0
    private var currentLineIndent: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        val c = outCount
        outKinds[c] = YamlTokenKind.EOF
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
        outKinds[c] = YamlTokenKind.EOF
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
        val clsTbl = YAML_CHAR_CLASSES.raw()
        val routes = YAML_ROUTES.raw()
        val fallback = YAML_ROUTES.rawNonLatin1()

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        var p = startOffset
        var budgetOps = 0

        var ctx = CTX_LINE_START
        flowDepth = 0
        blockMinIndent = 0
        activeBlockHeaderIndent = 0
        pendingBlockScalar = false
        pendingExplicitIndent = 0
        currentLineIndent = 0

        if (initialState != null) {
            val meta = initialState.modeStackHash
            blockMinIndent = (meta and 0xFFFFL).toInt()
            flowDepth = ((meta ushr 16) and 0xFFFFL).toInt()
            activeBlockHeaderIndent = ((meta ushr 32) and 0xFFL).toInt()
            pendingBlockScalar = ((meta ushr 40) and 1L) != 0L
            pendingExplicitIndent = ((meta ushr 41) and 0xFL).toInt()
            ctx = when (initialState.primaryMode) {
                MODE_BLOCK_SCALAR -> CTX_BLOCK_SCALAR
                MODE_DOUBLE_QUOTE -> CTX_DOUBLE_QUOTE
                MODE_SINGLE_QUOTE -> CTX_SINGLE_QUOTE
                else -> if (p == 0 || src[p - 1] == '\n' || src[p - 1] == '\r') {
                    if (pendingBlockScalar) CTX_BLOCK_SCALAR else CTX_LINE_START
                } else if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
            }
        }

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokFlags = 0

            when (route) {
                R_LINE_START -> {
                    if (pendingBlockScalar) {
                        pendingBlockScalar = false
                        ctx = CTX_BLOCK_SCALAR
                        continue
                    }
                    val packed = handleLineStartSlow(src, p, end)
                    val nextP = (packed ushr 32).toInt()
                    val code = packed.toInt()
                    if (code == LS_EMPTY) {
                        ctx = if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
                        p = nextP
                        continue
                    }
                    tokKind = code and 0xFF
                    tokFlags = (code ushr 8) and 0xFFFF
                    tokEnd = nextP
                    if (tokKind == YamlTokenKind.DOC_START || tokKind == YamlTokenKind.DOC_END) {
                        pendingBlockScalar = false
                    }
                    ctx = if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
                }

                R_WS -> {
                    var q = p + 1
                    while (q < end && (src[q] == ' ' || src[q] == '\t')) q++
                    p = q
                    continue
                }

                R_NL -> {
                    p = consumeNewlineOffset(src, p, end)
                    if (pendingBlockScalar) {
                        pendingBlockScalar = false
                        ctx = CTX_BLOCK_SCALAR
                    } else {
                        ctx = CTX_LINE_START
                    }
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_HASH -> {
                    if (p == 0 || src[p - 1] == ' ' || src[p - 1] == '\t' || src[p - 1] == '\n' || src[p - 1] == '\r') {
                        var q = p + 1
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = YamlTokenKind.COMMENT
                        tokEnd = q
                    } else {
                        val packed = scanPlainScalarFast(src, p, end, clsTbl, flowDepth)
                        tokKind = packed.toInt() and 0xFF
                        tokEnd = (packed ushr 32).toInt()
                    }
                }

                R_LBRACE -> { flowDepth++; ctx = CTX_FLOW; tokKind = YamlTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> {
                    if (flowDepth > 0) flowDepth--
                    ctx = if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
                    tokKind = YamlTokenKind.RBRACE; tokEnd = p + 1
                }
                R_LBRACKET -> { flowDepth++; ctx = CTX_FLOW; tokKind = YamlTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> {
                    if (flowDepth > 0) flowDepth--
                    ctx = if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
                    tokKind = YamlTokenKind.RBRACKET; tokEnd = p + 1
                }
                R_COMMA -> { tokKind = YamlTokenKind.COMMA; tokEnd = p + 1 }

                R_DQUOTE -> {
                    val packed = scanQuotedSlow(src, p + 1, end, '"', YamlTokenKind.STRING_DOUBLE)
                    tokKind = YamlTokenKind.STRING_DOUBLE
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = (low ushr 8) and 0xFFFF
                    if ((low and QUOTED_UNTERM_BIT) != 0) ctx = CTX_DOUBLE_QUOTE
                }

                R_SQUOTE -> {
                    val packed = scanQuotedSlow(src, p + 1, end, '\'', YamlTokenKind.STRING_SINGLE)
                    tokKind = YamlTokenKind.STRING_SINGLE
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = (low ushr 8) and 0xFFFF
                    if ((low and QUOTED_UNTERM_BIT) != 0) ctx = CTX_SINGLE_QUOTE
                }

                R_AMP, R_STAR -> {
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch < 256 && (clsTbl[ch].toInt() and Y_MASK_ANCHOR_STOP) != 0) break
                        q++
                    }
                    tokKind = if (q == p + 1) YamlTokenKind.INVALID
                    else if (route == R_AMP) YamlTokenKind.ANCHOR else YamlTokenKind.ALIAS
                    tokEnd = q
                }

                R_BANG -> {
                    val packed = scanTagSlow(src, p, end, clsTbl, flowDepth)
                    tokKind = YamlTokenKind.TAG
                    tokEnd = (packed ushr 32).toInt()
                }

                R_PIPE_GT -> {
                    if (isBlockScalarHeader(src, p, end)) {
                        val packed = scanBlockHeaderSlow(src, p, end)
                        tokKind = YamlTokenKind.BLOCK_SCALAR_HEADER
                        tokFlags = packed.toInt()
                        tokEnd = (packed ushr 32).toInt()
                        activeBlockHeaderIndent = currentLineIndent
                    } else {
                        val packed = scanPlainScalarFast(src, p, end, clsTbl, flowDepth)
                        tokKind = packed.toInt() and 0xFF
                        tokEnd = (packed ushr 32).toInt()
                    }
                }

                R_DASH_QMARK -> {
                    val next = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (p + 1 >= end || next == ' ' || next == '\t' || next == '\n' || next == '\r') {
                        tokKind = if (c == '-'.code) YamlTokenKind.DASH else YamlTokenKind.QUESTION
                        tokEnd = p + 1
                        if (c == '-'.code) activeBlockHeaderIndent = currentLineIndent
                    } else {
                        val packed = scanPlainScalarFast(src, p, end, clsTbl, flowDepth)
                        tokKind = packed.toInt() and 0xFF
                        tokEnd = (packed ushr 32).toInt()
                    }
                }

                R_COLON -> {
                    val next = if (p + 1 < end) src[p + 1] else '\u0000'
                    val isSep = p + 1 >= end || next == ' ' || next == '\t' || next == '\n' || next == '\r' ||
                        (flowDepth > 0 && (next == ',' || next == '}' || next == ']'))
                    if (isSep) {
                        tokKind = YamlTokenKind.COLON
                        tokEnd = p + 1
                    } else {
                        val packed = scanPlainScalarFast(src, p, end, clsTbl, flowDepth)
                        tokKind = packed.toInt() and 0xFF
                        tokEnd = (packed ushr 32).toInt()
                    }
                }

                R_SCALAR -> {
                    if (c == '<'.code && p + 2 <= end && src[p + 1] == '<' &&
                        isFollowedByColonSep(src, p + 2, end, flowDepth)
                    ) {
                        tokKind = YamlTokenKind.MERGE_KEY
                        tokEnd = p + 2
                    } else {
                        val packed = scanPlainScalarFast(src, p, end, clsTbl, flowDepth)
                        tokKind = packed.toInt() and 0xFF
                        tokEnd = (packed ushr 32).toInt()
                    }
                }

                R_CONT -> {
                    val packed = handleContinuationSlow(src, p, end, ctx)
                    val nextP = (packed ushr 32).toInt()
                    val code = packed.toInt()
                    if (code == CONT_RETRY_LINE_START) {
                        ctx = CTX_LINE_START
                        p = nextP
                        continue
                    }
                    tokKind = code and 0xFF
                    tokFlags = (code ushr 8) and 0xFFFF
                    tokEnd = nextP
                    if (ctx != CTX_BLOCK_SCALAR && (code and QUOTED_UNTERM_BIT) == 0) {
                        ctx = if (flowDepth > 0) CTX_FLOW else CTX_NORMAL
                    }
                }

                else -> {
                    tokKind = YamlTokenKind.INVALID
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
            p = if (tokKind == YamlTokenKind.BLOCK_SCALAR_TEXT) consumeNewlineOffset(src, tokEnd, end) else tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        val endMode = when (ctx) {
            CTX_BLOCK_SCALAR -> MODE_BLOCK_SCALAR
            CTX_DOUBLE_QUOTE -> MODE_DOUBLE_QUOTE
            CTX_SINGLE_QUOTE -> MODE_SINGLE_QUOTE
            else -> MODE_NORMAL
        }
        val packedMeta = ((pendingExplicitIndent.toLong() and 0xFL) shl 41) or
            ((if (pendingBlockScalar) 1L else 0L) shl 40) or
            ((activeBlockHeaderIndent.toLong() and 0xFFL) shl 32) or
            ((flowDepth.toLong() and 0xFFFFL) shl 16) or
            (blockMinIndent.toLong() and 0xFFFFL)
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = packedMeta, primaryMode = endMode)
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

    private fun handleLineStartSlow(src: String, start: Int, end: Int): Long {
        var p = start
        var spaces = 0
        var hasTab = false
        while (p < end) {
            val ch = src[p]
            if (ch == ' ') {
                spaces++
                p++
            } else if (ch == '\t' && flowDepth == 0) {
                hasTab = true
                p++
            } else {
                break
            }
        }
        currentLineIndent = spaces
        if (hasTab && p < end && src[p] != '\n' && src[p] != '\r' && src[p] != '#') {
            val fl = YamlTokenKind.FLAG_TAB_INDENT shl 8
            return (p.toLong() shl 32) or (YamlTokenKind.INVALID or fl).toLong()
        }
        if (spaces == 0 && !hasTab && p < end) {
            if (isDocMarker(src, p, end, "---")) {
                return ((p + 3).toLong() shl 32) or YamlTokenKind.DOC_START.toLong()
            }
            if (isDocMarker(src, p, end, "...")) {
                return ((p + 3).toLong() shl 32) or YamlTokenKind.DOC_END.toLong()
            }
            if (src[p] == '%') {
                var q = p + 1
                while (q < end && src[q] != '\n' && src[q] != '\r') q++
                return (q.toLong() shl 32) or YamlTokenKind.DIRECTIVE.toLong()
            }
        }
        return (p.toLong() shl 32) or LS_EMPTY.toLong()
    }

    private fun handleContinuationSlow(src: String, start: Int, end: Int, ctx: Int): Long {
        if (ctx == CTX_DOUBLE_QUOTE) {
            return scanQuotedSlow(src, start, end, '"', YamlTokenKind.STRING_DOUBLE)
        }
        if (ctx == CTX_SINGLE_QUOTE) {
            return scanQuotedSlow(src, start, end, '\'', YamlTokenKind.STRING_SINGLE)
        }
        // CTX_BLOCK_SCALAR
        var p = start
        var spaces = 0
        while (p < end && src[p] == ' ') {
            spaces++
            p++
        }
        if (p < end && (src[p] == '\n' || src[p] == '\r')) {
            return (p.toLong() shl 32) or YamlTokenKind.BLOCK_SCALAR_TEXT.toLong()
        }
        if (blockMinIndent == 0) {
            if (pendingExplicitIndent > 0) {
                blockMinIndent = activeBlockHeaderIndent + pendingExplicitIndent
            } else if (spaces > activeBlockHeaderIndent) {
                blockMinIndent = spaces
            } else {
                return (start.toLong() shl 32) or CONT_RETRY_LINE_START.toLong()
            }
        }
        if (spaces >= blockMinIndent && !(spaces == 0 && isDocumentMarker(src, start, end))) {
            while (p < end && src[p] != '\n' && src[p] != '\r') p++
            return (p.toLong() shl 32) or YamlTokenKind.BLOCK_SCALAR_TEXT.toLong()
        }
        blockMinIndent = 0
        return (start.toLong() shl 32) or CONT_RETRY_LINE_START.toLong()
    }

    private fun scanQuotedSlow(src: String, scanFrom: Int, end: Int, quote: Char, kind: Int): Long {
        var p = scanFrom
        var flags = 0
        while (p < end) {
            val ch = src[p]
            if (quote == '\'' && ch == '\'') {
                if (p + 1 < end && src[p + 1] == '\'') {
                    flags = flags or YamlTokenKind.FLAG_ESCAPED
                    p += 2
                    continue
                }
                return ((p + 1).toLong() shl 32) or (kind or (flags shl 8)).toLong()
            }
            if (quote == '"' && ch == '"') {
                return ((p + 1).toLong() shl 32) or (kind or (flags shl 8)).toLong()
            }
            if (quote == '"' && ch == '\\') {
                flags = flags or YamlTokenKind.FLAG_ESCAPED
                p++
                if (p < end) {
                    if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') p += 2 else p++
                }
                continue
            }
            p++
        }
        flags = flags or YamlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (kind or (flags shl 8) or QUOTED_UNTERM_BIT).toLong()
    }

    private fun scanTagSlow(src: String, start: Int, end: Int, clsTbl: ByteArray, flow: Int): Long {
        var p = start + 1
        if (p < end && src[p] == '<') {
            p++
            while (p < end && src[p] != '>' && src[p] != '\n' && src[p] != '\r') p++
            if (p < end && src[p] == '>') p++
        } else {
            val stopMask = Y_MASK_WS or Y_MASK_NL or (if (flow > 0) Y_MASK_PLAIN_STOP_FLOW else 0)
            while (p < end) {
                val c = src[p].code
                if (c < 256 && (clsTbl[c].toInt() and stopMask) != 0) break
                p++
            }
        }
        return (p.toLong() shl 32)
    }

    private fun scanBlockHeaderSlow(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var flags = if (src[start] == '>') YamlTokenKind.FLAG_FOLDED else 0
        var explicitInd = 0
        while (p < end) {
            val h = src[p]
            if (h == '-') {
                flags = flags or YamlTokenKind.FLAG_CHOMP_STRIP
                p++
            } else if (h == '+') {
                flags = flags or YamlTokenKind.FLAG_CHOMP_KEEP
                p++
            } else if (h in '1'..'9') {
                explicitInd = h.code - '0'.code
                p++
            } else {
                break
            }
        }
        if (explicitInd > 0) {
            flags = flags or (explicitInd shl YamlTokenKind.EXPLICIT_INDENT_SHIFT)
        }
        pendingBlockScalar = true
        pendingExplicitIndent = explicitInd
        blockMinIndent = 0
        return (p.toLong() shl 32) or flags.toLong()
    }

    private fun scanPlainScalarFast(src: String, start: Int, end: Int, clsTbl: ByteArray, flow: Int): Long {
        var p = start
        var lastNonWs = start
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            val code = ch.code
            if (flow > 0 && code < 256 && (clsTbl[code].toInt() and Y_MASK_PLAIN_STOP_FLOW) != 0) break
            if (ch == ':') {
                val next = if (p + 1 < end) src[p + 1] else '\u0000'
                if (p + 1 >= end || next == ' ' || next == '\t' || next == '\n' || next == '\r' ||
                    (flow > 0 && (next == ',' || next == '{' || next == '}' || next == '[' || next == ']'))
                ) {
                    break
                }
            }
            if (ch == '#' && p > start && (src[p - 1] == ' ' || src[p - 1] == '\t')) break
            p++
            if (ch != ' ' && ch != '\t') lastNonWs = p
        }
        val tokEnd = if (lastNonWs > start) lastNonWs else p
        val kind = classifyPlainScalarDfa(src, start, tokEnd, clsTbl)
        return (tokEnd.toLong() shl 32) or kind.toLong()
    }

    private fun classifyPlainScalarDfa(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        if (start >= end) return YamlTokenKind.SCALAR
        val first = src[start]
        if (first == 't' || first == 'T' || first == 'f' || first == 'F' ||
            first == 'n' || first == 'N' || first == '~'
        ) {
            val dfa = YAML_KW_DFA
            val cls = dfa.rawCharClass()
            val trans = dfa.rawTrans()
            val classes = dfa.classCount
            var st = KeywordDfa.START
            for (i in start until end) {
                val ch = src[i].code
                if (ch >= 256) { st = KeywordDfa.DEAD; break }
                st = trans[st * classes + (cls[ch].toInt() and 0xFF)].toInt()
                if (st == KeywordDfa.DEAD) break
            }
            val acc = dfa.acceptOr(st, -1)
            if (acc >= 0) return acc
        }
        if (first in '0'..'9' || first == '+' || first == '-' || first == '.') {
            if (looksLikeYamlNumber(src, start, end, clsTbl)) return YamlTokenKind.NUMBER
        }
        return YamlTokenKind.SCALAR
    }

    private fun looksLikeYamlNumber(src: String, start: Int, end: Int, clsTbl: ByteArray): Boolean {
        if (src[start] == '.' || (start + 1 < end && src[start + 1] == '.')) {
            val dfa = YAML_INF_NAN_DFA
            val cls = dfa.rawCharClass()
            val trans = dfa.rawTrans()
            val classes = dfa.classCount
            var st = KeywordDfa.START
            for (i in start until end) {
                val ch = src[i].code
                if (ch >= 256) { st = KeywordDfa.DEAD; break }
                st = trans[st * classes + (cls[ch].toInt() and 0xFF)].toInt()
                if (st == KeywordDfa.DEAD) break
            }
            if (dfa.acceptOr(st, -1) >= 0) return true
        }
        var p = start
        if (src[p] == '+' || src[p] == '-') p++
        if (p >= end) return false
        if (p + 2 <= end && src[p] == '0' && (src[p + 1] == 'x' || src[p + 1] == 'o')) {
            if (p + 2 == end) return false
            val mask = if (src[p + 1] == 'x') Y_MASK_HEX else Y_MASK_OCT
            for (i in p + 2 until end) {
                val ch = src[i].code
                if (ch >= 256 || (clsTbl[ch].toInt() and mask) == 0) return false
            }
            return true
        }
        var hasDigits = false
        while (p < end && src[p] in '0'..'9') { hasDigits = true; p++ }
        if (p < end && src[p] == '.') {
            p++
            while (p < end && src[p] in '0'..'9') { hasDigits = true; p++ }
        }
        if (!hasDigits) return false
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            val expStart = p
            while (p < end && src[p] in '0'..'9') p++
            if (p == expStart) return false
        }
        return p == end
    }

    private fun isBlockScalarHeader(src: String, start: Int, end: Int): Boolean {
        var p = start + 1
        var sawChomp = false
        var sawIndent = false
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') return true
            if (ch == ' ' || ch == '\t') {
                p++
                while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
                return p >= end || src[p] == '\n' || src[p] == '\r' || src[p] == '#'
            }
            if ((ch == '-' || ch == '+') && !sawChomp) { sawChomp = true; p++; continue }
            if (ch in '1'..'9' && !sawIndent) { sawIndent = true; p++; continue }
            return false
        }
        return true
    }

    private fun isDocMarker(src: String, start: Int, end: Int, marker: String): Boolean {
        if (start + 3 > end) return false
        if (src[start] != marker[0] || src[start + 1] != marker[1] || src[start + 2] != marker[2]) return false
        if (start + 3 == end) return true
        val c = src[start + 3]
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
    }

    private fun isDocumentMarker(src: String, start: Int, end: Int): Boolean =
        isDocMarker(src, start, end, "---") || isDocMarker(src, start, end, "...")

    private fun isFollowedByColonSep(src: String, afterOffset: Int, end: Int, flow: Int): Boolean {
        var p = afterOffset
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        if (p >= end || src[p] != ':') return false
        if (p + 1 >= end) return true
        val a = src[p + 1]
        return a == ' ' || a == '\t' || a == '\n' || a == '\r' ||
            (flow > 0 && (a == ',' || a == '{' || a == '}' || a == '[' || a == ']'))
    }

    private fun consumeNewlineOffset(src: String, pos: Int, end: Int): Int {
        var p = pos
        if (p < end && src[p] == '\r') p++
        if (p < end && src[p] == '\n') p++
        return p
    }

    companion object {
        private const val MODE_NORMAL: Int = 0
        private const val MODE_BLOCK_SCALAR: Int = 1
        private const val MODE_DOUBLE_QUOTE: Int = 2
        private const val MODE_SINGLE_QUOTE: Int = 3

        private const val LS_EMPTY: Int = 1 shl 28
        private const val CONT_RETRY_LINE_START: Int = 1 shl 29
        private const val QUOTED_UNTERM_BIT: Int = 1 shl 24

        fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
            YamlLexer(doc.text, options.budgetCheck).tokenizeAll()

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
            return YamlLexer(doc.text, null).tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
