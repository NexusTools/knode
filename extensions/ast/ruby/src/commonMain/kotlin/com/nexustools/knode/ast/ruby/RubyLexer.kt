package com.nexustools.knode.ast.ruby

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val RB_MASK_IDENT_START: Int = 1
private const val RB_MASK_IDENT_PART: Int = 2
private const val RB_MASK_HEX: Int = 4
private const val RB_MASK_WS: Int = 8
private const val RB_MASK_NL: Int = 16
private const val RB_MASK_NUM_SPECIAL: Int = 32

private val RB_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(RB_MASK_IDENT_START or RB_MASK_IDENT_PART, 'a'..'z')
    .add(RB_MASK_IDENT_START or RB_MASK_IDENT_PART, 'A'..'Z')
    .add(RB_MASK_IDENT_START or RB_MASK_IDENT_PART, "_")
    .add(RB_MASK_IDENT_PART, '0'..'9')
    .add(RB_MASK_HEX, '0'..'9')
    .add(RB_MASK_HEX, 'a'..'f')
    .add(RB_MASK_HEX, 'A'..'F')
    .add(RB_MASK_WS, " \t\u000B\u000C\n\r")
    .add(RB_MASK_NL, "\n\r")
    .add(RB_MASK_NUM_SPECIAL, ".eE_xXbBoOdri")
    .build()

private val RB_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("BEGIN", RubyTokenKind.KW_BEGIN_UPPER)
    .add("END", RubyTokenKind.KW_END_UPPER)
    .add("do", RubyTokenKind.KW_DO)
    .add("if", RubyTokenKind.KW_IF)
    .add("in", RubyTokenKind.KW_IN)
    .add("or", RubyTokenKind.KW_OR)
    .add("and", RubyTokenKind.KW_AND)
    .add("def", RubyTokenKind.KW_DEF)
    .add("end", RubyTokenKind.KW_END)
    .add("for", RubyTokenKind.KW_FOR)
    .add("nil", RubyTokenKind.KW_NIL)
    .add("not", RubyTokenKind.KW_NOT)
    .add("case", RubyTokenKind.KW_CASE)
    .add("else", RubyTokenKind.KW_ELSE)
    .add("next", RubyTokenKind.KW_NEXT)
    .add("redo", RubyTokenKind.KW_REDO)
    .add("self", RubyTokenKind.KW_SELF)
    .add("then", RubyTokenKind.KW_THEN)
    .add("true", RubyTokenKind.KW_TRUE)
    .add("when", RubyTokenKind.KW_WHEN)
    .add("alias", RubyTokenKind.KW_ALIAS)
    .add("begin", RubyTokenKind.KW_BEGIN)
    .add("break", RubyTokenKind.KW_BREAK)
    .add("class", RubyTokenKind.KW_CLASS)
    .add("elsif", RubyTokenKind.KW_ELSIF)
    .add("false", RubyTokenKind.KW_FALSE)
    .add("retry", RubyTokenKind.KW_RETRY)
    .add("super", RubyTokenKind.KW_SUPER)
    .add("undef", RubyTokenKind.KW_UNDEF)
    .add("until", RubyTokenKind.KW_UNTIL)
    .add("while", RubyTokenKind.KW_WHILE)
    .add("yield", RubyTokenKind.KW_YIELD)
    .add("ensure", RubyTokenKind.KW_ENSURE)
    .add("module", RubyTokenKind.KW_MODULE)
    .add("rescue", RubyTokenKind.KW_RESCUE)
    .add("return", RubyTokenKind.KW_RETURN)
    .add("unless", RubyTokenKind.KW_UNLESS)
    .build()

private val RB_CAN_REGEX_LUT: ByteArray = ByteArray(140).apply {
    val canStart = intArrayOf(
        RubyTokenKind.EOF, RubyTokenKind.LPAREN, RubyTokenKind.LBRACK, RubyTokenKind.LBRACE,
        RubyTokenKind.COMMA, RubyTokenKind.SEMI, RubyTokenKind.COLON, RubyTokenKind.ASSIGN,
        RubyTokenKind.OP_ASSIGN, RubyTokenKind.HASH_ROCKET, RubyTokenKind.MATCH,
        RubyTokenKind.NOT_MATCH, RubyTokenKind.EQ, RubyTokenKind.EQQ, RubyTokenKind.NEQ,
        RubyTokenKind.LT, RubyTokenKind.GT, RubyTokenKind.LTE, RubyTokenKind.GTE,
        RubyTokenKind.PLUS, RubyTokenKind.MINUS, RubyTokenKind.STAR, RubyTokenKind.SLASH,
        RubyTokenKind.PERCENT, RubyTokenKind.LAND, RubyTokenKind.LOR, RubyTokenKind.BANG,
        RubyTokenKind.TILDE, RubyTokenKind.QUESTION, RubyTokenKind.LAMBDA,
        RubyTokenKind.KW_IF, RubyTokenKind.KW_UNLESS, RubyTokenKind.KW_WHILE,
        RubyTokenKind.KW_UNTIL, RubyTokenKind.KW_WHEN, RubyTokenKind.KW_CASE,
        RubyTokenKind.KW_AND, RubyTokenKind.KW_OR, RubyTokenKind.KW_NOT,
        RubyTokenKind.KW_RETURN, RubyTokenKind.KW_YIELD, RubyTokenKind.KW_THEN,
        RubyTokenKind.KW_ELSE, RubyTokenKind.KW_ELSIF, RubyTokenKind.KW_DO,
        RubyTokenKind.KW_IN, RubyTokenKind.LABEL
    )
    for (k in canStart) this[k] = 1
}

private const val CTX_REGEX_START: Int = 0
private const val CTX_AFTER_OPERAND: Int = 1
private const val CTX_DOC_BLOCK: Int = 2
private const val CTX_HEREDOC: Int = 3

// Contiguous dense route IDs 0..35 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_HASH: Int = 3
private const val R_SQUOTE: Int = 4
private const val R_DQUOTE: Int = 5
private const val R_BACKTICK: Int = 6
private const val R_PERCENT: Int = 7
private const val R_SLASH_REGEX: Int = 8
private const val R_SLASH_DIV: Int = 9
private const val R_COLON: Int = 10
private const val R_AT: Int = 11
private const val R_DOLLAR: Int = 12
private const val R_EQ: Int = 13
private const val R_LT: Int = 14
private const val R_GT: Int = 15
private const val R_PLUS: Int = 16
private const val R_MINUS: Int = 17
private const val R_STAR: Int = 18
private const val R_BANG: Int = 19
private const val R_AMP: Int = 20
private const val R_PIPE: Int = 21
private const val R_CARET: Int = 22
private const val R_TILDE: Int = 23
private const val R_DOT: Int = 24
private const val R_QUESTION: Int = 25
private const val R_LPAREN: Int = 26
private const val R_RPAREN: Int = 27
private const val R_LBRACK: Int = 28
private const val R_RBRACK: Int = 29
private const val R_LBRACE: Int = 30
private const val R_RBRACE: Int = 31
private const val R_COMMA: Int = 32
private const val R_SEMI: Int = 33
private const val R_NON_ASCII: Int = 34
private const val R_INVALID: Int = 35
private const val R_CONT_DOC_BLOCK: Int = 36
private const val R_CONT_HEREDOC: Int = 37

private fun LexRouteTableBuilder.ContextBuilder.addRubyCommonRoutes(slashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C\n\r", R_WS)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route('_', R_IDENT)
    route('0'..'9', R_NUM)

    route('#', R_HASH)
    route('\'', R_SQUOTE)
    route('"', R_DQUOTE)
    route('`', R_BACKTICK)
    route('%', R_PERCENT)
    route('/', slashRoute)
    route(':', R_COLON)
    route('@', R_AT)
    route('$', R_DOLLAR)
    route('=', R_EQ)
    route('<', R_LT)
    route('>', R_GT)
    route('+', R_PLUS)
    route('-', R_MINUS)
    route('*', R_STAR)
    route('!', R_BANG)
    route('&', R_AMP)
    route('|', R_PIPE)
    route('^', R_CARET)
    route('~', R_TILDE)
    route('.', R_DOT)
    route('?', R_QUESTION)
    route('(', R_LPAREN)
    route(')', R_RPAREN)
    route('[', R_LBRACK)
    route(']', R_RBRACK)
    route('{', R_LBRACE)
    route('}', R_RBRACE)
    route(',', R_COMMA)
    route(';', R_SEMI)
}

private val RB_ROUTES: LexRouteTable = LexRouteTableBuilder(4)
    .context(CTX_REGEX_START) { addRubyCommonRoutes(R_SLASH_REGEX) }
    .context(CTX_AFTER_OPERAND) { addRubyCommonRoutes(R_SLASH_DIV) }
    .context(CTX_DOC_BLOCK) {
        default(R_CONT_DOC_BLOCK)
        nonLatin1(R_CONT_DOC_BLOCK)
    }
    .context(CTX_HEREDOC) {
        default(R_CONT_HEREDOC)
        nonLatin1(R_CONT_HEREDOC)
    }
    .build()

/**
 * Layer 0 Ruby 3.4 lexer backed by [LexRouteTable], [LexCharClassTable], and [KeywordDfa],
 * supporting `=begin..=end`, heredocs, regex `/` vs division `/`, `#{expr}` interpolation,
 * symbols `:sym`/`sym:`, and `%w[]`/`%i[]`/`%r//` percent literals.
 */
internal class RubyLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var rawKinds: IntArray = EMPTY_INT_ARRAY
    private var rawStarts: IntArray = EMPTY_INT_ARRAY
    private var rawEnds: IntArray = EMPTY_INT_ARRAY
    private var rawFlags: IntArray = EMPTY_INT_ARRAY
    private var rawCap: Int = 0
    private var tokenCount: Int = 0

    private var interpQuotes: CharArray? = null
    private var interpBraces: IntArray? = null
    private var interpDepth: Int = 0

    private var heredocDelims: Array<String?>? = null
    private var heredocIndented: BooleanArray? = null
    private var heredocInterp: BooleanArray? = null
    private var heredocCount: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap, isLineRange = false)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount)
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
        val sLine = startLine.coerceIn(0, doc.lineCount - 1)
        val eLine = endLine.coerceIn(sLine, doc.lineCount - 1)
        val startOffset = doc.lineRange(sLine).start
        val endOffset = doc.lineRange(eLine).end
        val cap = (((endOffset - startOffset) ushr 1) + 16).coerceAtLeast(16)
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, eLine, cap, isLineRange = true)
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
        initialCap: Int,
        isLineRange: Boolean
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = RB_CHAR_CLASSES.raw()
        val routes = RB_ROUTES.raw()
        val fallback = RB_ROUTES.rawNonLatin1()
        val dfaCls = RB_KW_DFA.rawCharClass()
        val dfaTrans = RB_KW_DFA.rawTrans()
        val dfaAccept = RB_KW_DFA.rawAccept()
        val dfaClasses = RB_KW_DFA.classCount
        val regexLut = RB_CAN_REGEX_LUT

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap
        interpDepth = 0
        heredocCount = 0

        var p = startOffset
        var budgetOps = 0
        var precededByNewline = startOffset > 0 && (src[startOffset - 1] == '\n' || src[startOffset - 1] == '\r')
        var atLineStart = startOffset == 0 || precededByNewline
        var lastSigKind = RubyTokenKind.EOF
        var contHeredocDelim = initialState?.delimiter
        var contHeredocIndented = ((initialState?.modeStackHash ?: 0L) and 1L) != 0L

        var ctx = when (initialState?.primaryMode) {
            MODE_DOC_BLOCK -> CTX_DOC_BLOCK
            MODE_HEREDOC -> CTX_HEREDOC
            else -> CTX_REGEX_START
        }

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokExtra = 0

            when (route) {
                R_WS -> {
                    var q = p + 1
                    var sawNl = (clsTbl[c].toInt() and RB_MASK_NL) != 0
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and RB_MASK_WS) == 0) break
                        if ((mask and RB_MASK_NL) != 0) sawNl = true
                        q++
                    }
                    if (sawNl) {
                        precededByNewline = true
                        atLineStart = true
                        if (heredocCount > 0) {
                            tokenCount = count
                            // Consume heredocs starting right after the first newline in [p..q)
                            var nlEnd = p
                            while (nlEnd < q && src[nlEnd] != '\n' && src[nlEnd] != '\r') nlEnd++
                            if (nlEnd < q && src[nlEnd] == '\r') nlEnd++
                            if (nlEnd < q && src[nlEnd] == '\n') nlEnd++
                            p = consumePendingHeredocsSlow(src, nlEnd, end)
                            count = tokenCount
                            if (rawCap != cap) {
                                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                            }
                            if (isLineRange && heredocCount > 0) {
                                val nextHdDelim = heredocDelims!![0]
                                val nextHdIndented = heredocIndented!![0]
                                heredocCount = 0
                                contHeredocDelim = nextHdDelim
                                contHeredocIndented = nextHdIndented
                                ctx = CTX_HEREDOC
                            }
                            continue
                        }
                    } else {
                        atLineStart = false
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) { budgetOps = 0; check.invoke() }
                    }
                    p = q
                    continue
                }

                R_CONT_DOC_BLOCK -> {
                    val isEnd = src.regionMatches(p, "=end", 0, 4) && isLineBoundaryAfter(src, p + 4, end)
                    var q = p
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    tokKind = RubyTokenKind.DOC_BLOCK
                    tokEnd = q
                    tokExtra = RubyTokenKind.FLAG_MULTILINE
                    if (isEnd) ctx = CTX_REGEX_START
                }

                R_CONT_HEREDOC -> {
                    val delim = contHeredocDelim ?: "EOF"
                    var q = p
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    val rawLine = src.substring(p, q)
                    val matched = if (contHeredocIndented) rawLine.trim() == delim else rawLine == delim
                    tokEnd = q
                    tokExtra = RubyTokenKind.FLAG_MULTILINE
                    if (matched) {
                        tokKind = RubyTokenKind.HEREDOC_END
                        ctx = CTX_REGEX_START
                        contHeredocDelim = null
                    } else {
                        tokKind = RubyTokenKind.HEREDOC_BODY
                    }
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and RB_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    var hasSuffix = false
                    if (q < end && (src[q] == '?' || (src[q] == '!' && !(q + 1 < end && src[q + 1] == '=')))) {
                        q++
                        hasSuffix = true
                    }
                    if (q < end && src[q] == ':' && !(q + 1 < end && src[q + 1] == ':')) {
                        tokKind = RubyTokenKind.LABEL
                        tokEnd = q + 1
                    } else if (hasSuffix) {
                        tokKind = if (q - p == 8 && src.regionMatches(p, "defined?", 0, 8)) {
                            RubyTokenKind.KW_DEFINED
                        } else {
                            RubyTokenKind.IDENTIFIER
                        }
                        tokEnd = q
                    } else {
                        val acc = dfaAccept[st]
                        tokKind = if (acc >= 0) acc else if (c in 'A'.code..'Z'.code) RubyTokenKind.CONSTANT else RubyTokenKind.IDENTIFIER
                        tokEnd = q
                    }
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    tokEnd = if (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RB_MASK_NUM_SPECIAL) != 0) {
                        scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        q
                    }
                    tokKind = RubyTokenKind.NUMBER_LITERAL
                }

                R_HASH -> {
                    var q = p + 1
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    tokKind = RubyTokenKind.LINE_COMMENT
                    tokEnd = q
                }

                R_SQUOTE -> {
                    val packed = scanSingleStringEndAndFlags(src, p, end)
                    tokKind = RubyTokenKind.STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_DQUOTE, R_BACKTICK -> {
                    val qChar = src[p]
                    val fastEnd = tryScanSimpleDoubleStringFast(src, p + 1, end, qChar)
                    if (fastEnd >= 0) {
                        tokKind = RubyTokenKind.STRING_LITERAL
                        tokEnd = fastEnd
                    } else {
                        tokenCount = count
                        val packed = handleDoubleStringSlow(src, p, end, qChar, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        val lastK = ((packed ushr 1) and 0xFFL).toInt()
                        if (lastK != RubyTokenKind.LINE_COMMENT) lastSigKind = lastK
                        ctx = if (regexLut[lastSigKind].toInt() != 0) CTX_REGEX_START else CTX_AFTER_OPERAND
                        atLineStart = false
                        p = (packed ushr 32).toInt()
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                }

                R_PERCENT -> {
                    if (p + 1 < end && canBePercentLiteral(src, p, end, clsTbl)) {
                        val packed = scanPercentLiteralEndAndKind(src, p, end, clsTbl)
                        tokEnd = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokKind = low and 0xFF
                        tokExtra = low ushr 16
                    } else if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2
                    } else {
                        tokKind = RubyTokenKind.PERCENT; tokEnd = p + 1
                    }
                }

                R_SLASH_REGEX -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2
                    } else {
                        val packed = scanRegexEndAndFlags(src, p, end)
                        tokKind = RubyTokenKind.REGEX_LITERAL
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                    }
                }

                R_SLASH_DIV -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2
                    } else if (lastSigKind == RubyTokenKind.IDENTIFIER && p > 0 && (src[p - 1] == ' ' || src[p - 1] == '\t') &&
                        p + 1 < end && src[p + 1] != ' ' && src[p + 1] != '\t'
                    ) {
                        val packed = scanRegexEndAndFlags(src, p, end)
                        tokKind = RubyTokenKind.REGEX_LITERAL
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                    } else {
                        tokKind = RubyTokenKind.SLASH; tokEnd = p + 1
                    }
                }

                R_COLON -> {
                    val packed = scanColonOrSymbol(src, p, end, clsTbl)
                    tokEnd = (packed ushr 32).toInt()
                    tokKind = packed.toInt()
                }

                R_AT -> {
                    var q = p + 1
                    val isCvar = q < end && src[q] == '@'
                    if (isCvar) q++
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RB_MASK_IDENT_PART) != 0) q++
                    tokKind = if (isCvar) RubyTokenKind.CVAR else RubyTokenKind.IVAR
                    tokEnd = q
                }

                R_DOLLAR -> {
                    var q = p + 1
                    if (q < end) {
                        val ch = src[q].code
                        if (ch < 128 && (clsTbl[ch].toInt() and RB_MASK_IDENT_START) != 0) {
                            q++
                            while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RB_MASK_IDENT_PART) != 0) q++
                        } else {
                            q++
                        }
                    }
                    tokKind = RubyTokenKind.GVAR
                    tokEnd = q
                }

                R_EQ -> {
                    if (atLineStart && p + 6 <= end && src.regionMatches(p, "=begin", 0, 6) && isLineBoundaryAfter(src, p + 6, end)) {
                        val packed = scanDocBlockEnd(src, p + 6, end)
                        tokKind = RubyTokenKind.DOC_BLOCK
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = RubyTokenKind.FLAG_MULTILINE
                        if (packed.toInt() == 0 && end < src.length) {
                            ctx = CTX_DOC_BLOCK
                        }
                        atLineStart = true
                        precededByNewline = true
                    } else {
                        val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                        when (n1) {
                            '=' -> if (p + 2 < end && src[p + 2] == '=') {
                                tokKind = RubyTokenKind.EQQ; tokEnd = p + 3
                            } else {
                                tokKind = RubyTokenKind.EQ; tokEnd = p + 2
                            }
                            '~' -> { tokKind = RubyTokenKind.MATCH; tokEnd = p + 2 }
                            '>' -> { tokKind = RubyTokenKind.HASH_ROCKET; tokEnd = p + 2 }
                            else -> { tokKind = RubyTokenKind.ASSIGN; tokEnd = p + 1 }
                        }
                    }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> if (p + 2 < end && src[p + 2] == '>') {
                            tokKind = RubyTokenKind.SPACESHIP; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.LTE; tokEnd = p + 2
                        }
                        '<' -> {
                            val hdEnd = if (canStartHeredoc(lastSigKind, src, p)) tryQueueHeredocHeader(src, p, end, clsTbl) else -1
                            if (hdEnd > 0) {
                                tokKind = RubyTokenKind.HEREDOC_START; tokEnd = hdEnd
                            } else if (p + 2 < end && src[p + 2] == '=') {
                                tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 3
                            } else {
                                tokKind = RubyTokenKind.SHL; tokEnd = p + 2
                            }
                        }
                        else -> { tokKind = RubyTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = RubyTokenKind.GTE; tokEnd = p + 2 }
                        '>' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.SHR; tokEnd = p + 2
                        }
                        else -> { tokKind = RubyTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) RubyTokenKind.OP_ASSIGN else RubyTokenKind.PLUS
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = RubyTokenKind.LAMBDA; tokEnd = p + 2 }
                        '=' -> { tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = RubyTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_STAR -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '*' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.STAR_STAR; tokEnd = p + 2
                        }
                        '=' -> { tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = RubyTokenKind.STAR; tokEnd = p + 1 }
                    }
                }

                R_BANG -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = RubyTokenKind.NEQ; tokEnd = p + 2 }
                        '~' -> { tokKind = RubyTokenKind.NOT_MATCH; tokEnd = p + 2 }
                        else -> { tokKind = RubyTokenKind.BANG; tokEnd = p + 1 }
                    }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.LAND; tokEnd = p + 2
                        }
                        '.' -> { tokKind = RubyTokenKind.SAFE_NAV; tokEnd = p + 2 }
                        '=' -> { tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = RubyTokenKind.AMP; tokEnd = p + 1 }
                    }
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.LOR; tokEnd = p + 2
                        }
                        '=' -> { tokKind = RubyTokenKind.OP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = RubyTokenKind.PIPE; tokEnd = p + 1 }
                    }
                }

                R_CARET -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) RubyTokenKind.OP_ASSIGN else RubyTokenKind.CARET
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_TILDE -> { tokKind = RubyTokenKind.TILDE; tokEnd = p + 1 }

                R_DOT -> {
                    if (p + 1 < end && src[p + 1] == '.') {
                        if (p + 2 < end && src[p + 2] == '.') {
                            tokKind = RubyTokenKind.RANGE_EXC; tokEnd = p + 3
                        } else {
                            tokKind = RubyTokenKind.RANGE_INC; tokEnd = p + 2
                        }
                    } else {
                        tokKind = RubyTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_QUESTION -> { tokKind = RubyTokenKind.QUESTION; tokEnd = p + 1 }
                R_LPAREN -> { tokKind = RubyTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = RubyTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACK -> { tokKind = RubyTokenKind.LBRACK; tokEnd = p + 1 }
                R_RBRACK -> { tokKind = RubyTokenKind.RBRACK; tokEnd = p + 1 }

                R_LBRACE -> {
                    if (interpDepth > 0) interpBraces!![interpDepth - 1]++
                    tokKind = RubyTokenKind.LBRACE; tokEnd = p + 1
                }

                R_RBRACE -> {
                    if (interpDepth > 0) {
                        val top = interpDepth - 1
                        val b = interpBraces!![top]
                        if (b == 0) {
                            tokenCount = count
                            val packed = handleInterpCloseSlow(src, p, end, precededByNewline)
                            count = tokenCount
                            if (rawCap != cap) {
                                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                            }
                            precededByNewline = (packed and 1L) != 0L
                            val lastK = ((packed ushr 1) and 0xFFL).toInt()
                            if (lastK != RubyTokenKind.LINE_COMMENT) lastSigKind = lastK
                            ctx = if (regexLut[lastSigKind].toInt() != 0) CTX_REGEX_START else CTX_AFTER_OPERAND
                            atLineStart = false
                            p = (packed ushr 32).toInt()
                            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                            continue
                        } else {
                            interpBraces!![top] = b - 1
                        }
                    }
                    tokKind = RubyTokenKind.RBRACE; tokEnd = p + 1
                }

                R_COMMA -> { tokKind = RubyTokenKind.COMMA; tokEnd = p + 1 }
                R_SEMI -> { tokKind = RubyTokenKind.SEMI; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = RubyTokenKind.IDENTIFIER
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = RubyTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                else -> { tokKind = RubyTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count >= cap) {
                tokenCount = count
                growOutArrays(1)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) RubyTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = tokKind == RubyTokenKind.DOC_BLOCK
            if (tokKind != RubyTokenKind.DOC_BLOCK) atLineStart = false
            if (tokKind != RubyTokenKind.LINE_COMMENT && tokKind != RubyTokenKind.DOC_BLOCK && tokKind != RubyTokenKind.HEREDOC_BODY && tokKind != RubyTokenKind.HEREDOC_END) {
                lastSigKind = tokKind
                if (ctx != CTX_DOC_BLOCK && ctx != CTX_HEREDOC) {
                    ctx = if (lastSigKind < regexLut.size && regexLut[lastSigKind].toInt() != 0) CTX_REGEX_START else CTX_AFTER_OPERAND
                }
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = nlFlag or tokExtra
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        // Single-line tokenizeLineRange: if a heredoc header was seen on this line, transition to MODE_HEREDOC
        if (isLineRange && heredocCount > 0) {
            contHeredocDelim = heredocDelims!![0]
            contHeredocIndented = heredocIndented!![0]
            ctx = CTX_HEREDOC
        }

        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags
        tokenCount = count
        val outMode = when (ctx) {
            CTX_DOC_BLOCK -> MODE_DOC_BLOCK
            CTX_HEREDOC -> MODE_HEREDOC
            else -> MODE_NORMAL
        }
        val outHash = if (outMode == MODE_HEREDOC && contHeredocIndented) 1L else 0L
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = outHash, primaryMode = outMode, delimiter = contHeredocDelim)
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

    private fun tryScanSimpleDoubleStringFast(src: String, start: Int, end: Int, quote: Char): Int {
        var p = start
        while (p < end) {
            val c = src[p]
            if (c == quote) return p + 1
            if (c == '\\' || c == '#' || c == '\n' || c == '\r') return -1
            p++
        }
        return -1
    }

    private fun handleDoubleStringSlow(src: String, start: Int, end: Int, quote: Char, nlBefore: Boolean): Long =
        scanDoubleSegment(src, start, start + 1, end, quote, nlBefore)

    private fun handleInterpCloseSlow(src: String, closePos: Int, end: Int, nlBefore: Boolean): Long {
        val top = --interpDepth
        val quote = interpQuotes!![top]
        appendOutToken(RubyTokenKind.INTERP_END, closePos, closePos + 1, if (nlBefore) RubyTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0)
        return scanDoubleSegment(src, closePos + 1, closePos + 1, end, quote, false)
    }

    private fun scanDoubleSegment(src: String, segStart: Int, scanFrom: Int, end: Int, quote: Char, nlBefore: Boolean): Long {
        var p = scanFrom
        var multiline = false
        var closed = false
        var hasInterp = segStart == scanFrom && segStart > 0 && src[segStart - 1] == '}'
        val nlFlag = if (nlBefore) RubyTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0

        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '\\' && p + 1 < end) { p += 2; continue }
            if (ch == '#' && p + 1 < end && src[p + 1] == '{') {
                if (p > segStart) appendOutToken(RubyTokenKind.STRING_PART, segStart, p, nlFlag)
                appendOutToken(RubyTokenKind.INTERP_START, p, p + 2, if (p > segStart) 0 else nlFlag)
                pushInterp(quote)
                return ((p + 2).toLong() shl 32) or (RubyTokenKind.INTERP_START.toLong() shl 1)
            }
            if (ch == quote) {
                p++
                closed = true
                break
            }
            p++
        }

        var flags = nlFlag
        if (multiline) flags = flags or RubyTokenKind.FLAG_MULTILINE
        if (!closed) flags = flags or RubyTokenKind.FLAG_UNTERMINATED
        val kind = if (hasInterp || segStart == p) RubyTokenKind.STRING_PART else RubyTokenKind.STRING_LITERAL
        appendOutToken(kind, segStart, p, flags)
        return (p.toLong() shl 32) or (kind.toLong() shl 1)
    }

    private fun pushInterp(quote: Char) {
        val d = interpDepth
        var qArr = interpQuotes
        var bArr = interpBraces
        if (qArr == null) {
            qArr = CharArray(4); bArr = IntArray(4)
            interpQuotes = qArr; interpBraces = bArr
        } else if (d == qArr.size) {
            val nc = d shl 1
            qArr = qArr.copyOf(nc); bArr = bArr!!.copyOf(nc)
            interpQuotes = qArr; interpBraces = bArr
        }
        qArr[d] = quote
        bArr!![d] = 0
        interpDepth = d + 1
    }

    private fun scanSingleStringEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '\\' && p < end && (src[p] == '\'' || src[p] == '\\')) {
                p++
            } else if (ch == '\'') {
                closed = true
                break
            }
        }
        var flags = if (multiline) RubyTokenKind.FLAG_MULTILINE else 0
        if (!closed) flags = flags or RubyTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun canBePercentLiteral(src: String, p: Int, end: Int, clsTbl: ByteArray): Boolean {
        val n1 = src[p + 1]
        val isTyped = n1 in "wWiIqQrxs"
        val delimPos = if (isTyped) p + 2 else p + 1
        if (delimPos >= end) return false
        val ch = src[delimPos].code
        return ch >= 128 || (clsTbl[ch].toInt() and (RB_MASK_IDENT_PART or RB_MASK_WS)) == 0
    }

    private fun scanPercentLiteralEndAndKind(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        val n1 = src[start + 1]
        val isTyped = n1 in "wWiIqQrxs"
        val delimPos = if (isTyped) start + 2 else start + 1
        val openDelim = src[delimPos]
        val closeDelim = when (openDelim) {
            '(' -> ')'; '[' -> ']'; '{' -> '}'; '<' -> '>'; else -> openDelim
        }
        val isPaired = closeDelim != openDelim
        var p = delimPos + 1
        var depth = 1
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '\\' && p < end) { p++; continue }
            if (isPaired && ch == openDelim) {
                depth++
            } else if (ch == closeDelim) {
                depth--
                if (depth == 0) { closed = true; break }
            }
        }
        if (isTyped && n1 == 'r') {
            while (p < end && src[p] in "imxo") p++
        }
        var flags = if (multiline) RubyTokenKind.FLAG_MULTILINE else 0
        if (!closed) flags = flags or RubyTokenKind.FLAG_UNTERMINATED
        val kind = if (isTyped && n1 == 'r') RubyTokenKind.REGEX_LITERAL else RubyTokenKind.PERCENT_LITERAL
        return (p.toLong() shl 32) or ((kind or (flags shl 16)).toLong() and 0xFFFFFFFFL)
    }

    private fun scanRegexEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            p++
            if (ch == '\\' && p < end) p++
            else if (ch == '/') { closed = true; break }
        }
        while (p < end && src[p] in "imxoune") p++
        val flags = if (closed) 0 else RubyTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanColonOrSymbol(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        if (start + 1 >= end) return ((start + 1).toLong() shl 32) or RubyTokenKind.COLON.toLong()
        val n1 = src[start + 1]
        if (n1 == ':') return ((start + 2).toLong() shl 32) or RubyTokenKind.COLON_COLON.toLong()
        val n1Code = n1.code
        if (n1Code < 128 && (clsTbl[n1Code].toInt() and RB_MASK_IDENT_START) != 0) {
            var q = start + 2
            while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RB_MASK_IDENT_PART) != 0) q++
            if (q < end && (src[q] == '?' || src[q] == '!' || src[q] == '=')) q++
            return (q.toLong() shl 32) or RubyTokenKind.SYMBOL.toLong()
        }
        if (n1 == '"' || n1 == '\'') {
            var q = start + 2
            while (q < end) {
                val ch = src[q++]
                if (ch == '\\' && q < end) q++
                else if (ch == n1) break
            }
            return (q.toLong() shl 32) or RubyTokenKind.SYMBOL.toLong()
        }
        return ((start + 1).toLong() shl 32) or RubyTokenKind.COLON.toLong()
    }

    private fun scanDocBlockEnd(src: String, start: Int, end: Int): Long {
        var p = start
        var closed = 0
        while (p < end) {
            while (p < end && src[p] != '\n' && src[p] != '\r') p++
            if (p < end && src[p] == '\r') p++
            if (p < end && src[p] == '\n') p++
            if (p + 4 <= end && src.regionMatches(p, "=end", 0, 4) && isLineBoundaryAfter(src, p + 4, end)) {
                p += 4
                while (p < end && src[p] != '\n' && src[p] != '\r') p++
                closed = 1
                break
            }
        }
        return (p.toLong() shl 32) or closed.toLong()
    }

    private fun canStartHeredoc(lastSigKind: Int, src: String, p: Int): Boolean {
        if (lastSigKind == RubyTokenKind.KW_CLASS) return false
        return when (lastSigKind) {
            RubyTokenKind.IDENTIFIER, RubyTokenKind.CONSTANT, RubyTokenKind.NUMBER_LITERAL,
            RubyTokenKind.STRING_LITERAL, RubyTokenKind.RPAREN, RubyTokenKind.RBRACK,
            RubyTokenKind.RBRACE, RubyTokenKind.KW_SELF, RubyTokenKind.KW_TRUE,
            RubyTokenKind.KW_FALSE, RubyTokenKind.KW_NIL -> {
                val hadSpace = p > 0 && (src[p - 1] == ' ' || src[p - 1] == '\t')
                val after = if (p + 2 < src.length) src[p + 2] else '\u0000'
                hadSpace && (after == '~' || after == '-' || after == '\'' || after == '"' || after == '`')
            }
            else -> true
        }
    }

    private fun tryQueueHeredocHeader(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start + 2
        var allowIndented = false
        if (q < end && (src[q] == '-' || src[q] == '~')) {
            allowIndented = true
            q++
        }
        if (q >= end) return -1
        val quote = src[q]
        var isQuoted = false
        var isInterp = true
        if (quote == '\'' || quote == '"' || quote == '`') {
            isQuoted = true
            isInterp = quote != '\''
            q++
        }
        if (q >= end || src[q].code >= 128 || (clsTbl[src[q].code].toInt() and RB_MASK_IDENT_START) == 0) return -1
        val tagStart = q
        q++
        while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RB_MASK_IDENT_PART) != 0) q++
        val tag = src.substring(tagStart, q)
        if (isQuoted) {
            if (q >= end || src[q] != quote) return -1
            q++
        }
        val hc = heredocCount
        var dArr = heredocDelims
        var iArr = heredocIndented
        var tArr = heredocInterp
        if (dArr == null) {
            dArr = arrayOfNulls(4); iArr = BooleanArray(4); tArr = BooleanArray(4)
            heredocDelims = dArr; heredocIndented = iArr; heredocInterp = tArr
        } else if (hc == dArr.size) {
            val nc = hc shl 1
            dArr = dArr.copyOf(nc); iArr = iArr!!.copyOf(nc); tArr = tArr!!.copyOf(nc)
            heredocDelims = dArr; heredocIndented = iArr; heredocInterp = tArr
        }
        dArr[hc] = tag
        iArr!![hc] = allowIndented
        tArr!![hc] = isInterp
        heredocCount = hc + 1
        return q
    }

    private fun consumePendingHeredocsSlow(src: String, start: Int, end: Int): Int {
        var p = start
        var idx = 0
        while (idx < heredocCount && p < end) {
            val delim = heredocDelims!![idx]!!
            val indented = heredocIndented!![idx]
            val interp = heredocInterp!![idx]
            idx++
            val bodyStart = p
            var bodyEnd = p
            var closed = false
            while (p < end) {
                val lineStart = p
                while (p < end && src[p] != '\n' && src[p] != '\r') p++
                val lineEnd = p
                val slice = src.substring(lineStart, lineEnd)
                val matches = if (indented) slice.trim() == delim else slice == delim
                if (matches) {
                    if (lineStart > bodyStart) {
                        appendOutToken(
                            RubyTokenKind.HEREDOC_BODY,
                            bodyStart,
                            lineStart,
                            RubyTokenKind.FLAG_MULTILINE or (if (interp) RubyTokenKind.FLAG_INTERPOLATED else 0)
                        )
                    }
                    appendOutToken(RubyTokenKind.HEREDOC_END, lineStart, lineEnd, RubyTokenKind.FLAG_PRECEDED_BY_NEWLINE)
                    if (p < end && src[p] == '\r') p++
                    if (p < end && src[p] == '\n') p++
                    closed = true
                    break
                }
                bodyEnd = lineEnd
                if (p < end && src[p] == '\r') p++
                if (p < end && src[p] == '\n') p++
            }
            if (!closed && p > bodyStart) {
                appendOutToken(
                    RubyTokenKind.HEREDOC_BODY,
                    bodyStart,
                    bodyEnd.coerceAtLeast(bodyStart),
                    RubyTokenKind.FLAG_MULTILINE or RubyTokenKind.FLAG_UNTERMINATED
                )
            }
        }
        if (idx >= heredocCount) {
            heredocCount = 0
        } else {
            val rem = heredocCount - idx
            for (k in 0 until rem) {
                heredocDelims!![k] = heredocDelims!![idx + k]
                heredocIndented!![k] = heredocIndented!![idx + k]
                heredocInterp!![k] = heredocInterp!![idx + k]
            }
            heredocCount = rem
        }
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and RB_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
    }

    private fun scanNumberEnd(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and RB_MASK_HEX) != 0) || src[p] == '_')) p++
                    return p
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    return p
                }
                'o', 'O' -> {
                    p += 2
                    while (p < end && (src[p] in '0'..'7' || src[p] == '_')) p++
                    return p
                }
            }
        }
        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        if (p + 1 < end && src[p] == '.' && src[p + 1] in '0'..'9') {
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'r' || src[p] == 'i')) p++
        return p
    }

    private fun isLineBoundaryAfter(src: String, offset: Int, end: Int): Boolean {
        if (offset >= end) return true
        val c = src[offset]
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_DOC_BLOCK: Int = 1
        const val MODE_HEREDOC: Int = 2

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
