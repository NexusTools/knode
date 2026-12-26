package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

private const val PY_MASK_IDENT_START: Int = 1
private const val PY_MASK_IDENT_PART: Int = 2
private const val PY_MASK_HEX: Int = 4
private const val PY_MASK_WS: Int = 8
private const val PY_MASK_NUM_SPECIAL: Int = 16

private val PY_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(PY_MASK_IDENT_START or PY_MASK_IDENT_PART, 'a'..'z')
    .add(PY_MASK_IDENT_START or PY_MASK_IDENT_PART, 'A'..'Z')
    .add(PY_MASK_IDENT_START or PY_MASK_IDENT_PART, "_")
    .add(PY_MASK_IDENT_PART, '0'..'9')
    .add(PY_MASK_HEX, '0'..'9')
    .add(PY_MASK_HEX, 'a'..'f')
    .add(PY_MASK_HEX, 'A'..'F')
    .add(PY_MASK_WS, " \t\u000C")
    .add(PY_MASK_NUM_SPECIAL, ".eE_xXoObBjJ")
    .build()

private val PY_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("_", PythonTokenKind.SOFT_KEYWORD)
    .add("match", PythonTokenKind.SOFT_KEYWORD)
    .add("case", PythonTokenKind.SOFT_KEYWORD)
    .add("type", PythonTokenKind.SOFT_KEYWORD)
    .add("if", PythonTokenKind.CONTROL_KEYWORD)
    .add("in", PythonTokenKind.CONTROL_KEYWORD)
    .add("as", PythonTokenKind.CONTROL_KEYWORD)
    .add("is", PythonTokenKind.CONTROL_KEYWORD)
    .add("or", PythonTokenKind.CONTROL_KEYWORD)
    .add("for", PythonTokenKind.CONTROL_KEYWORD)
    .add("try", PythonTokenKind.CONTROL_KEYWORD)
    .add("del", PythonTokenKind.CONTROL_KEYWORD)
    .add("and", PythonTokenKind.CONTROL_KEYWORD)
    .add("not", PythonTokenKind.CONTROL_KEYWORD)
    .add("else", PythonTokenKind.CONTROL_KEYWORD)
    .add("elif", PythonTokenKind.CONTROL_KEYWORD)
    .add("pass", PythonTokenKind.CONTROL_KEYWORD)
    .add("with", PythonTokenKind.CONTROL_KEYWORD)
    .add("from", PythonTokenKind.CONTROL_KEYWORD)
    .add("while", PythonTokenKind.CONTROL_KEYWORD)
    .add("break", PythonTokenKind.CONTROL_KEYWORD)
    .add("yield", PythonTokenKind.CONTROL_KEYWORD)
    .add("raise", PythonTokenKind.CONTROL_KEYWORD)
    .add("return", PythonTokenKind.CONTROL_KEYWORD)
    .add("except", PythonTokenKind.CONTROL_KEYWORD)
    .add("assert", PythonTokenKind.CONTROL_KEYWORD)
    .add("finally", PythonTokenKind.CONTROL_KEYWORD)
    .add("continue", PythonTokenKind.CONTROL_KEYWORD)
    .add("def", PythonTokenKind.KEYWORD)
    .add("True", PythonTokenKind.KEYWORD)
    .add("None", PythonTokenKind.KEYWORD)
    .add("class", PythonTokenKind.KEYWORD)
    .add("async", PythonTokenKind.KEYWORD)
    .add("await", PythonTokenKind.KEYWORD)
    .add("False", PythonTokenKind.KEYWORD)
    .add("import", PythonTokenKind.KEYWORD)
    .add("lambda", PythonTokenKind.KEYWORD)
    .add("global", PythonTokenKind.KEYWORD)
    .add("nonlocal", PythonTokenKind.KEYWORD)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_CODE: Int = 1
private const val CTX_TRIPLE_STRING: Int = 2

// Contiguous route IDs 0..27 for JVM tableswitch compilation
private const val R_LINE_START: Int = 0
private const val R_WS: Int = 1
private const val R_NL: Int = 2
private const val R_BACKSLASH: Int = 3
private const val R_HASH: Int = 4
private const val R_IDENT: Int = 5
private const val R_NUM: Int = 6
private const val R_STRING: Int = 7
private const val R_LPAREN: Int = 8
private const val R_RPAREN: Int = 9
private const val R_LBRACKET: Int = 10
private const val R_RBRACKET: Int = 11
private const val R_LBRACE: Int = 12
private const val R_RBRACE: Int = 13
private const val R_COMMA: Int = 14
private const val R_SEMI: Int = 15
private const val R_COLON: Int = 16
private const val R_DOT: Int = 17
private const val R_AT: Int = 18
private const val R_MINUS: Int = 19
private const val R_EQ: Int = 20
private const val R_STAR: Int = 21
private const val R_SLASH: Int = 22
private const val R_LT_GT: Int = 23
private const val R_BANG: Int = 24
private const val R_OP_ASSIGN: Int = 25
private const val R_TILDE: Int = 26
private const val R_NON_ASCII: Int = 27
private const val R_INVALID: Int = 28
private const val R_CONT_TRIPLE: Int = 29

private val PY_ROUTES: LexRouteTable = LexRouteTableBuilder(3)
    .context(CTX_LINE_START) {
        default(R_LINE_START)
        nonLatin1(R_LINE_START)
    }
    .context(CTX_CODE) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000C", R_WS)
        route("\n\r", R_NL)
        route('\\', R_BACKSLASH)
        route('#', R_HASH)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
        route('0'..'9', R_NUM)
        route("'\"", R_STRING)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route(',', R_COMMA)
        route(';', R_SEMI)
        route(':', R_COLON)
        route('.', R_DOT)
        route('@', R_AT)
        route('-', R_MINUS)
        route('=', R_EQ)
        route('*', R_STAR)
        route('/', R_SLASH)
        route("<>", R_LT_GT)
        route('!', R_BANG)
        route("+%&|^", R_OP_ASSIGN)
        route('~', R_TILDE)
    }
    .context(CTX_TRIPLE_STRING) {
        default(R_CONT_TRIPLE)
        nonLatin1(R_CONT_TRIPLE)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class PythonLexer(
    private val text: String,
    private val maxDiagnostics: Int = 256,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private val indentStack = IntArray(64)
    private var indentTop: Int = 0
    private var bracketDepth: Int = 0
    private var lineMode: Boolean = false
    private var contQuote: Char = '\u0000'
    private var contFlags: Int = 0
    private var contClosed: Boolean = true

    var errorIndices: IntArray? = null
        private set
    var errorCount: Int = 0
        private set
    var diagnosticsList: MutableList<AstDiagnostic>? = null
        private set

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        lineMode = false
        tokenizeRangeInto(0, len, null, 0, cap)
        appendEofAndDedents(len)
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
        lineMode = true
        var mode = initialState?.primaryMode ?: MODE_NORMAL
        var flags = (initialState?.modeStackHash ?: 0L).toInt()
        var delim = initialState?.delimiter

        val totalEst = (doc.lineRange(clampedEnd).end - doc.lineRange(clampedStart).start).coerceAtLeast(16)
        val cap = ((totalEst ushr 1) + 16).coerceAtLeast(16)
        outKinds = IntArray(cap)
        outStarts = IntArray(cap)
        outEnds = IntArray(cap)
        outFlags = IntArray(cap)
        outCap = cap
        outCount = 0
        errorIndices = null
        errorCount = 0
        diagnosticsList = null

        for (lineIdx in clampedStart..clampedEnd) {
            val range = doc.lineRange(lineIdx)
            val initForLine = AstLineLexState(lineIdx, flags.toLong(), mode, delim)
            val endState = tokenizeLineInto(range.start, range.end, initForLine, lineIdx)
            mode = endState.primaryMode
            flags = endState.modeStackHash.toInt()
            delim = endState.delimiter
        }
        return AstLineLexResult(
            tokens = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount),
            endState = AstLineLexState(clampedEnd, flags.toLong(), mode, delim)
        )
    }

    private fun tokenizeLineInto(startOffset: Int, endOffset: Int, state: AstLineLexState, lineIndex: Int): AstLineLexState {
        val src = text
        val end = endOffset
        var p = startOffset
        var mode = state.primaryMode
        var flags = state.modeStackHash.toInt()
        var delim = state.delimiter

        if (mode == MODE_TRIPLE_STRING && delim != null) {
            contQuote = delim[0]
            contFlags = flags
            contClosed = false
            p = scanTripleStringSegment(src, p, end, contQuote, (flags and PythonTokenKind.FLAG_RAW_STRING) != 0, (flags and PythonTokenKind.FLAG_FSTRING_SEGMENT) != 0, p, flags)
            if (contClosed) {
                mode = MODE_NORMAL; flags = 0; delim = null
            } else {
                return AstLineLexState(lineIndex, flags.toLong(), mode, delim)
            }
        }

        val clsTbl = PY_CHAR_CLASSES.raw()
        val routes = PY_ROUTES.raw()
        val fallback = PY_ROUTES.rawNonLatin1()
        val dfa = PY_KW_DFA
        val dfaCls = dfa.rawCharClass()
        val dfaTrans = dfa.rawTrans()
        val dfaAccept = dfa.rawAccept()
        val dfaClasses = dfa.classCount
        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end && (src[q] == ' ' || src[q] == '\t' || src[q] == '\u000C')) q++
                    appendOutToken(PythonTokenKind.WHITESPACE, p, q, 0)
                    p = q
                }
                R_HASH -> {
                    appendOutToken(PythonTokenKind.COMMENT, p, end, 0)
                    p = end
                }
                R_BACKSLASH -> {
                    if (p + 1 == end) {
                        appendOutToken(PythonTokenKind.OPERATOR, p, end, PythonTokenKind.FLAG_EXPLICIT_CONTINUATION)
                        return AstLineLexState(lineIndex, 0L, MODE_CONTINUATION, null)
                    }
                    appendOutToken(PythonTokenKind.INVALID, p, p + 1, 0)
                    p++
                }
                R_IDENT -> {
                    val strRes = tryScanPrefixedStringLine(src, p, end)
                    if (strRes >= 0) {
                        p = strRes
                        if (!contClosed) {
                            return AstLineLexState(lineIndex, contFlags.toLong(), MODE_TRIPLE_STRING, if (contQuote == '"') "\"\"\"" else "'''")
                        }
                    } else {
                        var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                        var q = p + 1
                        while (q < end) {
                            val ch = src[q].code
                            if (ch >= 128 || (clsTbl[ch].toInt() and PY_MASK_IDENT_PART) == 0) break
                            st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                            q++
                        }
                        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                            st = KeywordDfa.DEAD
                            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                        }
                        val acc = dfaAccept[st]
                        appendOutToken(if (acc >= 0) acc else PythonTokenKind.IDENTIFIER, tokStart, q, 0)
                        p = q
                    }
                }
                R_STRING -> {
                    p = handleStringLineSlow(src, p, end, 0, false, false, 0)
                    if (!contClosed) {
                        return AstLineLexState(lineIndex, contFlags.toLong(), MODE_TRIPLE_STRING, if (contQuote == '"') "\"\"\"" else "'''")
                    }
                }
                else -> {
                    p = scanSingleLineToken(src, p, end, route, clsTbl)
                }
            }
        }
        if (mode == MODE_CONTINUATION) mode = MODE_NORMAL
        return AstLineLexState(lineIndex, 0L, mode, null)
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
        val clsTbl = PY_CHAR_CLASSES.raw()
        val routes = PY_ROUTES.raw()
        val fallback = PY_ROUTES.rawNonLatin1()
        val dfa = PY_KW_DFA
        val dfaCls = dfa.rawCharClass()
        val dfaTrans = dfa.rawTrans()
        val dfaAccept = dfa.rawAccept()
        val dfaClasses = dfa.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        indentTop = 0
        indentStack[0] = 0
        bracketDepth = 0
        errorIndices = null
        errorCount = 0
        diagnosticsList = null

        var p = startOffset
        var budgetOps = 0
        var ctx = CTX_LINE_START

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokExtra = 0

            when (route) {
                R_LINE_START -> {
                    outCount = count
                    val nextPacked = handleLineStartSlow(src, p, end)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    p = (nextPacked ushr 32).toInt()
                    ctx = nextPacked.toInt()
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_WS -> {
                    var q = p + 1
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256 || (clsTbl[w].toInt() and PY_MASK_WS) == 0) break
                        q++
                    }
                    p = q
                    continue
                }

                R_NL -> {
                    val q = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                    if (bracketDepth == 0) {
                        tokKind = PythonTokenKind.NEWLINE
                        tokEnd = q
                        ctx = CTX_LINE_START
                    } else {
                        p = q
                        continue
                    }
                }

                R_BACKSLASH -> {
                    if (p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                        p = if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') p + 3 else p + 2
                        continue
                    }
                    tokKind = PythonTokenKind.INVALID
                    tokEnd = p + 1
                    recordDiagnosticError(tokStart, tokEnd, "PY_UNEXPECTED_CHAR", "Unexpected character '\\'")
                }

                R_HASH -> {
                    var q = p + 1
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    tokKind = PythonTokenKind.COMMENT
                    tokEnd = q
                }

                R_IDENT -> {
                    if (isPossibleStringPrefix(c) && p + 1 < end && isQuoteOrPrefixNext(src, p, end)) {
                        outCount = count
                        p = handlePrefixedStringSlow(src, p, end)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and PY_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else PythonTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and PY_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = PythonTokenKind.NUMBER
                }

                R_STRING -> {
                    outCount = count
                    p = handleStringSlow(src, p, end, 0, isRaw = false, isFString = false, baseFlags = 0)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_LPAREN -> { bracketDepth++; tokKind = PythonTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { if (bracketDepth > 0) bracketDepth--; tokKind = PythonTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> { bracketDepth++; tokKind = PythonTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { if (bracketDepth > 0) bracketDepth--; tokKind = PythonTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LBRACE -> { bracketDepth++; tokKind = PythonTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { if (bracketDepth > 0) bracketDepth--; tokKind = PythonTokenKind.RBRACE; tokEnd = p + 1 }
                R_COMMA -> { tokKind = PythonTokenKind.COMMA; tokEnd = p + 1 }
                R_SEMI -> { tokKind = PythonTokenKind.SEMICOLON; tokEnd = p + 1 }

                R_COLON -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = PythonTokenKind.WALRUS; tokEnd = p + 2
                    } else {
                        tokKind = PythonTokenKind.COLON; tokEnd = p + 1
                    }
                }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = PythonTokenKind.ELLIPSIS; tokEnd = p + 3
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = PythonTokenKind.NUMBER; tokEnd = scanNumberSlow(src, p, end, clsTbl)
                    } else {
                        tokKind = PythonTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_AT -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = PythonTokenKind.AT; tokEnd = p + 1
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '>') { tokKind = PythonTokenKind.ARROW; tokEnd = p + 2 }
                    else if (n1 == '=') { tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 1 }
                }

                R_EQ -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = PythonTokenKind.ASSIGN; tokEnd = p + 1
                    }
                }

                R_STAR -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '*') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 3
                        } else {
                            tokKind = PythonTokenKind.DOUBLE_STAR; tokEnd = p + 2
                        }
                    } else if (n1 == '=') {
                        tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = PythonTokenKind.STAR; tokEnd = p + 1
                    }
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = PythonTokenKind.OPERATOR
                    tokEnd = if (n1 == '/') {
                        if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    } else if (n1 == '=') {
                        p + 2
                    } else {
                        p + 1
                    }
                }

                R_LT_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = PythonTokenKind.OPERATOR
                    tokEnd = if (n1 == src[p]) {
                        if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    } else if (n1 == '=') {
                        p + 2
                    } else {
                        p + 1
                    }
                }

                R_BANG -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = PythonTokenKind.INVALID; tokEnd = p + 1
                        recordDiagnosticError(tokStart, tokEnd, "PY_INVALID_BANG", "Unexpected '!' outside '!=' or f-string conversion")
                    }
                }

                R_OP_ASSIGN -> {
                    tokKind = PythonTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                }

                R_TILDE -> { tokKind = PythonTokenKind.OPERATOR; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = PythonTokenKind.IDENTIFIER
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = PythonTokenKind.INVALID
                        tokEnd = p + 1
                        recordDiagnosticError(tokStart, tokEnd, "PY_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = PythonTokenKind.INVALID
                    tokEnd = p + 1
                    recordDiagnosticError(tokStart, tokEnd, "PY_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                }
            }

            if (count + 1 >= cap) {
                outCount = count
                growOutArrays(2)
                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = tokExtra
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        if (ctx == CTX_CODE && count > 0) {
            appendOutToken(PythonTokenKind.NEWLINE, end, end, 0)
        }
        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
    }

    private fun appendEofAndDedents(eofPos: Int) {
        while (indentTop > 0) {
            indentTop--
            appendOutToken(PythonTokenKind.DEDENT, eofPos, eofPos, 0)
        }
        appendOutToken(PythonTokenKind.EOF, eofPos, eofPos, 0)
    }

    private fun handleLineStartSlow(src: String, start: Int, end: Int): Long {
        var p = start
        while (p < end) {
            val lineStart = p
            var col = 0
            var seenSpaces = false
            var seenTabs = false
            var mixed = false
            while (p < end) {
                val ch = src[p]
                if (ch == ' ') {
                    col++
                    seenSpaces = true
                    if (seenTabs) mixed = true
                    p++
                } else if (ch == '\t') {
                    col = ((col / 8) + 1) * 8
                    seenTabs = true
                    if (seenSpaces) mixed = true
                    p++
                } else if (ch == '\u000C') {
                    col = 0
                    p++
                } else {
                    break
                }
            }
            val indentEnd = p
            if (p >= end) {
                return (end.toLong() shl 32) or CTX_LINE_START.toLong()
            }
            val next = src[p]
            if (next == '\n' || next == '\r') {
                p = if (next == '\r' && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                continue
            }
            if (next == '#') {
                val cStart = p
                p++
                while (p < end && src[p] != '\n' && src[p] != '\r') p++
                appendOutToken(PythonTokenKind.COMMENT, cStart, p, 0)
                if (p < end) {
                    p = if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                }
                continue
            }
            if (next == '\\' && p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                p = if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') p + 3 else p + 2
                continue
            }

            if (mixed) {
                addDiagnostic(lineStart, indentEnd, AstDiagnosticSeverity.WARNING, "PY_MIXED_TABS_SPACES", "Inconsistent use of tabs and spaces in indentation")
            }

            val currentIndent = indentStack[indentTop]
            if (col > currentIndent) {
                if (indentTop + 1 >= indentStack.size) {
                    addDiagnostic(lineStart, indentEnd, AstDiagnosticSeverity.ERROR, "PY_INDENT_DEPTH", "Maximum indentation depth exceeded")
                } else {
                    indentStack[++indentTop] = col
                    appendOutToken(PythonTokenKind.INDENT, lineStart, indentEnd, 0)
                }
            } else if (col < currentIndent) {
                while (indentTop > 0 && col < indentStack[indentTop]) {
                    indentTop--
                    appendOutToken(PythonTokenKind.DEDENT, indentEnd, indentEnd, 0)
                }
                if (col != indentStack[indentTop]) {
                    addDiagnostic(lineStart, indentEnd, AstDiagnosticSeverity.ERROR, "PY_UNINDENT_MISMATCH", "Unindent does not match any outer indentation level")
                    if (col > indentStack[indentTop] && indentTop + 1 < indentStack.size) {
                        indentStack[++indentTop] = col
                        appendOutToken(PythonTokenKind.INDENT, lineStart, indentEnd, 0)
                    }
                }
            }
            return (p.toLong() shl 32) or CTX_CODE.toLong()
        }
        return (end.toLong() shl 32) or CTX_LINE_START.toLong()
    }

    private fun isPossibleStringPrefix(c: Int): Boolean =
        c == 'r'.code || c == 'R'.code || c == 'b'.code || c == 'B'.code ||
            c == 'f'.code || c == 'F'.code || c == 'u'.code || c == 'U'.code

    private fun isQuoteOrPrefixNext(src: String, p: Int, end: Int): Boolean {
        val c1 = src[p + 1]
        if (c1 == '\'' || c1 == '"') return true
        return p + 2 < end && (src[p + 2] == '\'' || src[p + 2] == '"')
    }

    private fun handlePrefixedStringSlow(src: String, p: Int, end: Int): Int {
        val c0 = src[p].lowercaseChar()
        val c1 = src[p + 1]
        if (c1 == '\'' || c1 == '"') {
            return when (c0) {
                'r' -> handleStringSlow(src, p, end, 1, isRaw = true, isFString = false, baseFlags = PythonTokenKind.FLAG_RAW_STRING)
                'b' -> handleStringSlow(src, p, end, 1, isRaw = false, isFString = false, baseFlags = PythonTokenKind.FLAG_BYTES_STRING)
                'f' -> handleStringSlow(src, p, end, 1, isRaw = false, isFString = true, baseFlags = PythonTokenKind.FLAG_FSTRING_SEGMENT)
                else -> handleStringSlow(src, p, end, 1, isRaw = false, isFString = false, baseFlags = 0)
            }
        }
        val l1 = c1.lowercaseChar()
        if ((c0 == 'r' && l1 == 'f') || (c0 == 'f' && l1 == 'r')) {
            return handleStringSlow(src, p, end, 2, isRaw = true, isFString = true, baseFlags = PythonTokenKind.FLAG_RAW_STRING or PythonTokenKind.FLAG_FSTRING_SEGMENT)
        }
        if ((c0 == 'r' && l1 == 'b') || (c0 == 'b' && l1 == 'r')) {
            return handleStringSlow(src, p, end, 2, isRaw = true, isFString = false, baseFlags = PythonTokenKind.FLAG_RAW_STRING or PythonTokenKind.FLAG_BYTES_STRING)
        }
        // Fallback: identifier
        val clsTbl = PY_CHAR_CLASSES.raw()
        val dfa = PY_KW_DFA
        var st = dfa.step(KeywordDfa.START, src[p].code)
        var q = p + 1
        while (q < end) {
            val ch = src[q].code
            if (ch >= 128 || (clsTbl[ch].toInt() and PY_MASK_IDENT_PART) == 0) break
            st = dfa.step(st, ch)
            q++
        }
        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
            st = KeywordDfa.DEAD
            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
        }
        appendOutToken(dfa.acceptOr(st, PythonTokenKind.IDENTIFIER), p, q, 0)
        return q
    }

    private fun tryScanPrefixedStringLine(src: String, p: Int, end: Int): Int {
        if (!isPossibleStringPrefix(src[p].code) || p + 1 >= end) return -1
        val c0 = src[p].lowercaseChar()
        val c1 = src[p + 1]
        if (c1 == '\'' || c1 == '"') {
            return when (c0) {
                'r' -> handleStringLineSlow(src, p, end, 1, isRaw = true, isFString = false, baseFlags = PythonTokenKind.FLAG_RAW_STRING)
                'b' -> handleStringLineSlow(src, p, end, 1, isRaw = false, isFString = false, baseFlags = PythonTokenKind.FLAG_BYTES_STRING)
                'f' -> handleStringLineSlow(src, p, end, 1, isRaw = false, isFString = true, baseFlags = PythonTokenKind.FLAG_FSTRING_SEGMENT)
                else -> handleStringLineSlow(src, p, end, 1, isRaw = false, isFString = false, baseFlags = 0)
            }
        }
        if (p + 2 < end && (src[p + 2] == '\'' || src[p + 2] == '"')) {
            val l1 = c1.lowercaseChar()
            if ((c0 == 'r' && l1 == 'f') || (c0 == 'f' && l1 == 'r')) {
                return handleStringLineSlow(src, p, end, 2, isRaw = true, isFString = true, baseFlags = PythonTokenKind.FLAG_RAW_STRING or PythonTokenKind.FLAG_FSTRING_SEGMENT)
            }
            if ((c0 == 'r' && l1 == 'b') || (c0 == 'b' && l1 == 'r')) {
                return handleStringLineSlow(src, p, end, 2, isRaw = true, isFString = false, baseFlags = PythonTokenKind.FLAG_RAW_STRING or PythonTokenKind.FLAG_BYTES_STRING)
            }
        }
        return -1
    }

    private fun handleStringLineSlow(
        src: String,
        tokStart: Int,
        end: Int,
        prefixLen: Int,
        isRaw: Boolean,
        isFString: Boolean,
        baseFlags: Int
    ): Int {
        contClosed = true
        val quotePos = tokStart + prefixLen
        val quote = src[quotePos]
        val isTriple = quotePos + 2 < end && src[quotePos + 1] == quote && src[quotePos + 2] == quote
        if (!isTriple) {
            return handleStringSlow(src, tokStart, end, prefixLen, isRaw, isFString, baseFlags)
        }
        val flags = baseFlags or PythonTokenKind.FLAG_TRIPLE_STRING
        val qEnd = quotePos + 3
        if (isFString) appendOutToken(PythonTokenKind.FSTRING_START, tokStart, qEnd, flags)
        contQuote = quote
        contFlags = flags
        contClosed = false
        return scanTripleStringSegment(src, qEnd, end, quote, isRaw, isFString, if (isFString) qEnd else tokStart, flags)
    }

    private fun scanTripleStringSegment(
        src: String,
        start: Int,
        end: Int,
        quote: Char,
        isRaw: Boolean,
        isFString: Boolean,
        segStart: Int,
        strFlags: Int
    ): Int {
        var p = start
        var textStart = segStart
        while (p < end) {
            val ch = src[p]
            if (ch == quote && p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                if (isFString) {
                    if (p > textStart) appendOutToken(PythonTokenKind.STRING, textStart, p, strFlags)
                    appendOutToken(PythonTokenKind.FSTRING_END, p, p + 3, strFlags)
                } else {
                    appendOutToken(PythonTokenKind.STRING, segStart, p + 3, strFlags)
                }
                contClosed = true
                return p + 3
            }
            if (ch == '\\' && !isRaw && p + 1 < end) {
                p += 2
                continue
            }
            if (isFString && (ch == '{' || ch == '}')) {
                if (p + 1 < end && src[p + 1] == ch) {
                    if (p > textStart) appendOutToken(PythonTokenKind.STRING, textStart, p, strFlags)
                    appendOutToken(PythonTokenKind.STRING_ESCAPE, p, p + 2, 0)
                    p += 2
                    textStart = p
                    continue
                }
                if (ch == '{') {
                    if (p > textStart) appendOutToken(PythonTokenKind.STRING, textStart, p, strFlags)
                    appendOutToken(PythonTokenKind.FSTRING_EXPR_START, p, p + 1, 0)
                    p = scanFStringInterpolation(src, p + 1, end, allowNewline = false)
                    textStart = p
                    continue
                }
            }
            p++
        }
        if (p > textStart) {
            appendOutToken(PythonTokenKind.STRING, if (isFString) textStart else segStart, p, strFlags)
        }
        return p
    }

    private fun handleStringSlow(
        src: String,
        tokStart: Int,
        end: Int,
        prefixLen: Int,
        isRaw: Boolean,
        isFString: Boolean,
        baseFlags: Int
    ): Int {
        var p = tokStart + prefixLen
        val quote = src[p]
        val isTriple = p + 2 < end && src[p + 1] == quote && src[p + 2] == quote
        val quoteLen = if (isTriple) 3 else 1
        p += quoteLen
        val flags = baseFlags or (if (isTriple) PythonTokenKind.FLAG_TRIPLE_STRING else 0)

        if (!isFString) {
            var closed = false
            while (p < end) {
                val ch = src[p]
                if (!isTriple && (ch == '\n' || ch == '\r')) break
                if (ch == '\\') {
                    if (!isRaw) {
                        p++
                        if (p < end) {
                            p += if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                        }
                        continue
                    } else if (p + 1 < end && src[p + 1] == quote) {
                        p += 2
                        continue
                    }
                }
                if (ch == quote) {
                    if (!isTriple) {
                        p++; closed = true; break
                    } else if (p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                        p += 3; closed = true; break
                    }
                }
                p++
            }
            appendOutToken(PythonTokenKind.STRING, tokStart, p, flags)
            if (!closed && !lineMode) {
                addDiagnostic(tokStart, p, AstDiagnosticSeverity.ERROR, "PY_UNTERMINATED_STRING", "Unterminated string literal")
            }
            return p
        }

        appendOutToken(PythonTokenKind.FSTRING_START, tokStart, p, flags)
        var textSegStart = p
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (!isTriple && (ch == '\n' || ch == '\r')) break
            if (ch == '\\') {
                if (!isRaw) {
                    if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                    val escStart = p
                    p++
                    if (p < end) {
                        p += if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                    }
                    appendOutToken(PythonTokenKind.STRING_ESCAPE, escStart, p, 0)
                    textSegStart = p
                    continue
                } else if (p + 1 < end && src[p + 1] == quote) {
                    p += 2
                    continue
                }
            }
            if (ch == quote) {
                if (!isTriple) {
                    if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                    appendOutToken(PythonTokenKind.FSTRING_END, p, p + 1, flags)
                    p++; closed = true; break
                } else if (p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                    if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                    appendOutToken(PythonTokenKind.FSTRING_END, p, p + 3, flags)
                    p += 3; closed = true; break
                }
            }
            if (ch == '{') {
                if (p + 1 < end && src[p + 1] == '{') {
                    if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                    appendOutToken(PythonTokenKind.STRING_ESCAPE, p, p + 2, 0)
                    p += 2; textSegStart = p; continue
                }
                if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                appendOutToken(PythonTokenKind.FSTRING_EXPR_START, p, p + 1, 0)
                p = scanFStringInterpolation(src, p + 1, end, allowNewline = isTriple)
                textSegStart = p
                continue
            }
            if (ch == '}' && p + 1 < end && src[p + 1] == '}') {
                if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
                appendOutToken(PythonTokenKind.STRING_ESCAPE, p, p + 2, 0)
                p += 2; textSegStart = p; continue
            }
            p++
        }
        if (!closed) {
            if (p > textSegStart) appendOutToken(PythonTokenKind.STRING, textSegStart, p, flags)
            if (!lineMode) {
                addDiagnostic(tokStart, p, AstDiagnosticSeverity.ERROR, "PY_UNTERMINATED_FSTRING", "Unterminated f-string literal")
            }
        }
        return p
    }

    private fun scanFStringInterpolation(src: String, start: Int, end: Int, allowNewline: Boolean): Int {
        var p = start
        var nesting = 0
        val clsTbl = PY_CHAR_CLASSES.raw()
        val routes = PY_ROUTES.raw()
        val fallback = PY_ROUTES.rawNonLatin1()
        while (p < end) {
            val ch = src[p]
            if (ch == ' ' || ch == '\t') { p++; continue }
            if (ch == '\n' || ch == '\r') {
                if (!allowNewline && nesting == 0) {
                    if (!lineMode) addDiagnostic(p, p + 1, AstDiagnosticSeverity.ERROR, "PY_UNTERMINATED_FSTRING_EXPR", "Unterminated f-string expression")
                    return p
                }
                p += if (ch == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                continue
            }
            if (ch == '#' && allowNewline) {
                val cStart = p
                while (p < end && src[p] != '\n' && src[p] != '\r') p++
                appendOutToken(PythonTokenKind.COMMENT, cStart, p, 0)
                continue
            }
            if (nesting == 0) {
                if (ch == '}') {
                    appendOutToken(PythonTokenKind.FSTRING_EXPR_END, p, p + 1, 0)
                    return p + 1
                }
                if (ch == '!' && p + 1 < end && (src[p + 1] == 'r' || src[p + 1] == 's' || src[p + 1] == 'a')) {
                    appendOutToken(PythonTokenKind.OPERATOR, p, p + 1, 0)
                    appendOutToken(PythonTokenKind.IDENTIFIER, p + 1, p + 2, 0)
                    p += 2
                    continue
                }
                if (ch == ':') {
                    appendOutToken(PythonTokenKind.COLON, p, p + 1, 0)
                    return scanFStringFormatSpec(src, p + 1, end, allowNewline)
                }
            }
            if (ch == '(' || ch == '[' || ch == '{') nesting++
            else if ((ch == ')' || ch == ']' || ch == '}') && nesting > 0) nesting--

            val nestedStr = tryScanPrefixedStringLine(src, p, end)
            if (nestedStr >= 0) {
                p = nestedStr; continue
            }
            if (ch == '\'' || ch == '"') {
                p = handleStringSlow(src, p, end, 0, isRaw = false, isFString = false, baseFlags = 0)
                continue
            }
            val code = ch.code
            val route = if (code < 256) routes[(CTX_CODE shl 8) or code].toInt() else fallback[CTX_CODE].toInt()
            p = scanSingleLineToken(src, p, end, route, clsTbl)
        }
        return p
    }

    private fun scanFStringFormatSpec(src: String, start: Int, end: Int, allowNewline: Boolean): Int {
        var p = start
        var segStart = start
        while (p < end) {
            val ch = src[p]
            if (!allowNewline && (ch == '\n' || ch == '\r')) {
                if (p > segStart) appendOutToken(PythonTokenKind.FSTRING_FORMAT_SPEC, segStart, p, 0)
                return p
            }
            if (ch == '}') {
                if (p > segStart) appendOutToken(PythonTokenKind.FSTRING_FORMAT_SPEC, segStart, p, 0)
                appendOutToken(PythonTokenKind.FSTRING_EXPR_END, p, p + 1, 0)
                return p + 1
            }
            if (ch == '{') {
                if (p > segStart) appendOutToken(PythonTokenKind.FSTRING_FORMAT_SPEC, segStart, p, 0)
                appendOutToken(PythonTokenKind.FSTRING_EXPR_START, p, p + 1, 0)
                p = scanFStringInterpolation(src, p + 1, end, allowNewline)
                segStart = p
                continue
            }
            p++
        }
        if (p > segStart) appendOutToken(PythonTokenKind.FSTRING_FORMAT_SPEC, segStart, p, 0)
        return p
    }

    private fun scanSingleLineToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray): Int {
        val dfa = PY_KW_DFA
        return when (route) {
            R_IDENT -> {
                var st = dfa.step(KeywordDfa.START, src[p].code)
                var q = p + 1
                while (q < end) {
                    val ch = src[q].code
                    if (ch >= 128 || (clsTbl[ch].toInt() and PY_MASK_IDENT_PART) == 0) break
                    st = dfa.step(st, ch)
                    q++
                }
                if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                    st = KeywordDfa.DEAD
                    q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                }
                appendOutToken(dfa.acceptOr(st, PythonTokenKind.IDENTIFIER), p, q, 0)
                q
            }
            R_NUM -> {
                val q = scanNumberSlow(src, p, end, clsTbl)
                appendOutToken(PythonTokenKind.NUMBER, p, q, 0)
                q
            }
            R_LPAREN -> { appendOutToken(PythonTokenKind.LPAREN, p, p + 1, 0); p + 1 }
            R_RPAREN -> { appendOutToken(PythonTokenKind.RPAREN, p, p + 1, 0); p + 1 }
            R_LBRACKET -> { appendOutToken(PythonTokenKind.LBRACKET, p, p + 1, 0); p + 1 }
            R_RBRACKET -> { appendOutToken(PythonTokenKind.RBRACKET, p, p + 1, 0); p + 1 }
            R_LBRACE -> { appendOutToken(PythonTokenKind.LBRACE, p, p + 1, 0); p + 1 }
            R_RBRACE -> { appendOutToken(PythonTokenKind.RBRACE, p, p + 1, 0); p + 1 }
            R_COMMA -> { appendOutToken(PythonTokenKind.COMMA, p, p + 1, 0); p + 1 }
            R_SEMI -> { appendOutToken(PythonTokenKind.SEMICOLON, p, p + 1, 0); p + 1 }
            R_COLON -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(if (q - p == 2) PythonTokenKind.WALRUS else PythonTokenKind.COLON, p, q, 0)
                q
            }
            R_DOT -> {
                if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                    appendOutToken(PythonTokenKind.ELLIPSIS, p, p + 3, 0); p + 3
                } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                    val q = scanNumberSlow(src, p, end, clsTbl)
                    appendOutToken(PythonTokenKind.NUMBER, p, q, 0); q
                } else {
                    appendOutToken(PythonTokenKind.DOT, p, p + 1, 0); p + 1
                }
            }
            R_AT -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(if (q - p == 2) PythonTokenKind.OPERATOR else PythonTokenKind.AT, p, q, 0)
                q
            }
            R_MINUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(PythonTokenKind.ARROW, p, p + 2, 0); p + 2 }
                else if (n1 == '=') { appendOutToken(PythonTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(PythonTokenKind.OPERATOR, p, p + 1, 0); p + 1 }
            }
            R_EQ -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '=') { appendOutToken(PythonTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(PythonTokenKind.ASSIGN, p, p + 1, 0); p + 1 }
            }
            R_STAR -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '*') {
                    val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    appendOutToken(if (q - p == 2) PythonTokenKind.DOUBLE_STAR else PythonTokenKind.OPERATOR, p, q, 0); q
                } else {
                    val q = if (n1 == '=') p + 2 else p + 1
                    appendOutToken(if (q - p == 1) PythonTokenKind.STAR else PythonTokenKind.OPERATOR, p, q, 0); q
                }
            }
            R_SLASH, R_LT_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                val q = if (n1 == src[p]) { if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 } else if (n1 == '=') p + 2 else p + 1
                appendOutToken(PythonTokenKind.OPERATOR, p, q, 0); q
            }
            R_BANG -> {
                if (p + 1 < end && src[p + 1] == '=') { appendOutToken(PythonTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(PythonTokenKind.INVALID, p, p + 1, 0); p + 1 }
            }
            R_OP_ASSIGN -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(PythonTokenKind.OPERATOR, p, q, 0); q
            }
            R_TILDE -> { appendOutToken(PythonTokenKind.OPERATOR, p, p + 1, 0); p + 1 }
            R_NON_ASCII -> {
                if (src[p].isLetter()) {
                    val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    appendOutToken(PythonTokenKind.IDENTIFIER, p, q, 0); q
                } else {
                    appendOutToken(PythonTokenKind.INVALID, p, p + 1, 0); p + 1
                }
            }
            else -> { appendOutToken(PythonTokenKind.INVALID, p, p + 1, 0); p + 1 }
        }
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < end) {
                        val c = src[p]
                        val code = c.code
                        if ((code < 128 && (clsTbl[code].toInt() and PY_MASK_HEX) != 0) || c == '_') p++ else break
                    }
                    return p
                }
                'o', 'O' -> {
                    p += 2
                    while (p < end && (src[p] in '0'..'7' || src[p] == '_')) p++
                    return p
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    return p
                }
            }
        }
        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        if (p < end && src[p] == '.' && !(p + 1 < end && src[p + 1] == '.')) {
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            val next = if (p + 1 < end) src[p + 1] else '\u0000'
            val hasExpDigit = next in '0'..'9' || ((next == '+' || next == '-') && p + 2 < end && src[p + 2] in '0'..'9')
            if (hasExpDigit) {
                p++
                if (src[p] == '+' || src[p] == '-') p++
                while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
            }
        }
        if (p < end && (src[p] == 'j' || src[p] == 'J')) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and PY_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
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

    private fun appendOutToken(kind: Int, start: Int, end: Int, tokenFlags: Int): Int {
        val c = outCount
        if (c + 1 >= outCap) growOutArrays(2)
        outKinds[c] = kind
        outStarts[c] = start
        outEnds[c] = end
        outFlags[c] = tokenFlags
        outCount = c + 1
        return c
    }

    private fun recordDiagnosticError(start: Int, end: Int, code: String, message: String) {
        addDiagnostic(start, end, AstDiagnosticSeverity.ERROR, code, message)
    }

    private fun addDiagnostic(start: Int, end: Int, severity: AstDiagnosticSeverity, code: String, message: String) {
        if (lineMode) return
        var list = diagnosticsList
        if (list == null) {
            list = ArrayList(8)
            diagnosticsList = list
        }
        if (list.size < maxDiagnostics) {
            list.add(AstDiagnostic(TextRange.of(start, end), severity, code, message))
        }
    }

    private companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_TRIPLE_STRING: Int = 1
        const val MODE_CONTINUATION: Int = 2
    }
}
