package com.nexustools.knode.ast.rust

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

private const val RS_MASK_IDENT_START: Int = 1
private const val RS_MASK_IDENT_PART: Int = 2
private const val RS_MASK_HEX: Int = 4
private const val RS_MASK_WS: Int = 8
private const val RS_MASK_NUM_SPECIAL: Int = 16

private val RS_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(RS_MASK_IDENT_START or RS_MASK_IDENT_PART, 'a'..'z')
    .add(RS_MASK_IDENT_START or RS_MASK_IDENT_PART, 'A'..'Z')
    .add(RS_MASK_IDENT_START or RS_MASK_IDENT_PART, "_")
    .add(RS_MASK_IDENT_PART, '0'..'9')
    .add(RS_MASK_HEX, '0'..'9')
    .add(RS_MASK_HEX, 'a'..'f')
    .add(RS_MASK_HEX, 'A'..'F')
    .add(RS_MASK_WS, " \t\u000B\u000C\n\r")
    .add(RS_MASK_NUM_SPECIAL, ".eE_xXoObBiIuUfF")
    .build()

private val RS_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("if", RustTokenKind.CONTROL_KEYWORD)
    .add("else", RustTokenKind.CONTROL_KEYWORD)
    .add("match", RustTokenKind.CONTROL_KEYWORD)
    .add("for", RustTokenKind.CONTROL_KEYWORD)
    .add("while", RustTokenKind.CONTROL_KEYWORD)
    .add("loop", RustTokenKind.CONTROL_KEYWORD)
    .add("break", RustTokenKind.CONTROL_KEYWORD)
    .add("continue", RustTokenKind.CONTROL_KEYWORD)
    .add("return", RustTokenKind.CONTROL_KEYWORD)
    .add("yield", RustTokenKind.CONTROL_KEYWORD)
    .add("await", RustTokenKind.CONTROL_KEYWORD)
    .add("union", RustTokenKind.SOFT_KEYWORD)
    .add("raw", RustTokenKind.SOFT_KEYWORD)
    .add("safe", RustTokenKind.SOFT_KEYWORD)
    .add("macro_rules", RustTokenKind.SOFT_KEYWORD)
    .add("bool", RustTokenKind.TYPE_KEYWORD)
    .add("char", RustTokenKind.TYPE_KEYWORD)
    .add("str", RustTokenKind.TYPE_KEYWORD)
    .add("i8", RustTokenKind.TYPE_KEYWORD)
    .add("i16", RustTokenKind.TYPE_KEYWORD)
    .add("i32", RustTokenKind.TYPE_KEYWORD)
    .add("i64", RustTokenKind.TYPE_KEYWORD)
    .add("i128", RustTokenKind.TYPE_KEYWORD)
    .add("isize", RustTokenKind.TYPE_KEYWORD)
    .add("u8", RustTokenKind.TYPE_KEYWORD)
    .add("u16", RustTokenKind.TYPE_KEYWORD)
    .add("u32", RustTokenKind.TYPE_KEYWORD)
    .add("u64", RustTokenKind.TYPE_KEYWORD)
    .add("u128", RustTokenKind.TYPE_KEYWORD)
    .add("usize", RustTokenKind.TYPE_KEYWORD)
    .add("f32", RustTokenKind.TYPE_KEYWORD)
    .add("f64", RustTokenKind.TYPE_KEYWORD)
    .add("as", RustTokenKind.KEYWORD)
    .add("async", RustTokenKind.KEYWORD)
    .add("const", RustTokenKind.KEYWORD)
    .add("crate", RustTokenKind.KEYWORD)
    .add("dyn", RustTokenKind.KEYWORD)
    .add("enum", RustTokenKind.KEYWORD)
    .add("extern", RustTokenKind.KEYWORD)
    .add("false", RustTokenKind.KEYWORD)
    .add("fn", RustTokenKind.KEYWORD)
    .add("gen", RustTokenKind.KEYWORD)
    .add("impl", RustTokenKind.KEYWORD)
    .add("in", RustTokenKind.KEYWORD)
    .add("let", RustTokenKind.KEYWORD)
    .add("mod", RustTokenKind.KEYWORD)
    .add("move", RustTokenKind.KEYWORD)
    .add("mut", RustTokenKind.KEYWORD)
    .add("pub", RustTokenKind.KEYWORD)
    .add("ref", RustTokenKind.KEYWORD)
    .add("self", RustTokenKind.KEYWORD)
    .add("Self", RustTokenKind.KEYWORD)
    .add("static", RustTokenKind.KEYWORD)
    .add("struct", RustTokenKind.KEYWORD)
    .add("super", RustTokenKind.KEYWORD)
    .add("trait", RustTokenKind.KEYWORD)
    .add("true", RustTokenKind.KEYWORD)
    .add("type", RustTokenKind.KEYWORD)
    .add("unsafe", RustTokenKind.KEYWORD)
    .add("use", RustTokenKind.KEYWORD)
    .add("where", RustTokenKind.KEYWORD)
    .build()

private const val CTX_CODE: Int = 0

// Contiguous route IDs 0..29 for JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_DQUOTE: Int = 3
private const val R_SQUOTE: Int = 4
private const val R_SLASH: Int = 5
private const val R_LPAREN: Int = 6
private const val R_RPAREN: Int = 7
private const val R_LBRACKET: Int = 8
private const val R_RBRACKET: Int = 9
private const val R_LBRACE: Int = 10
private const val R_RBRACE: Int = 11
private const val R_SEMI: Int = 12
private const val R_COMMA: Int = 13
private const val R_HASH: Int = 14
private const val R_QUESTION: Int = 15
private const val R_AT: Int = 16
private const val R_DOLLAR: Int = 17
private const val R_COLON: Int = 18
private const val R_DOT: Int = 19
private const val R_MINUS: Int = 20
private const val R_EQ: Int = 21
private const val R_LT: Int = 22
private const val R_GT: Int = 23
private const val R_BANG: Int = 24
private const val R_STAR: Int = 25
private const val R_AMP: Int = 26
private const val R_PIPE: Int = 27
private const val R_OP_ASSIGN: Int = 28
private const val R_TILDE: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31

private val RS_ROUTES: LexRouteTable = LexRouteTableBuilder(1)
    .context(CTX_CODE) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000B\u000C\n\r", R_WS)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
        route('0'..'9', R_NUM)
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('/', R_SLASH)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route(';', R_SEMI)
        route(',', R_COMMA)
        route('#', R_HASH)
        route('?', R_QUESTION)
        route('@', R_AT)
        route('$', R_DOLLAR)
        route(':', R_COLON)
        route('.', R_DOT)
        route('-', R_MINUS)
        route('=', R_EQ)
        route('<', R_LT)
        route('>', R_GT)
        route('!', R_BANG)
        route('*', R_STAR)
        route('&', R_AMP)
        route('|', R_PIPE)
        route("+%^", R_OP_ASSIGN)
        route('~', R_TILDE)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class RustLexer(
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
    private var lineMode: Boolean = false

    var diagnosticsList: MutableList<AstDiagnostic>? = null
        private set

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        lineMode = false
        tokenizeRangeInto(0, len, cap)
        appendOutToken(RustTokenKind.EOF, len, len, 0)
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
        var stateNum = (initialState?.modeStackHash ?: 0L).toInt()

        val totalEst = (doc.lineRange(clampedEnd).end - doc.lineRange(clampedStart).start).coerceAtLeast(16)
        val cap = ((totalEst ushr 1) + 16).coerceAtLeast(16)
        outKinds = IntArray(cap)
        outStarts = IntArray(cap)
        outEnds = IntArray(cap)
        outFlags = IntArray(cap)
        outCap = cap
        outCount = 0
        diagnosticsList = null

        for (lineIdx in clampedStart..clampedEnd) {
            val range = doc.lineRange(lineIdx)
            val st = tokenizeSingleLine(range.start, range.end, lineIdx, mode, stateNum)
            mode = st.primaryMode
            stateNum = st.modeStackHash.toInt()
        }
        return AstLineLexResult(
            tokens = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount),
            endState = AstLineLexState(clampedEnd, stateNum.toLong(), mode)
        )
    }

    private fun tokenizeSingleLine(start: Int, end: Int, lineIndex: Int, startMode: Int, startStateNum: Int): AstLineLexState {
        val src = text
        var p = start
        var mode = startMode
        var stateNum = startStateNum

        if (mode == MODE_BLOCK_COMMENT && stateNum > 0) {
            val cStart = p
            var depth = stateNum
            while (p < end && depth > 0) {
                if (src[p] == '/' && p + 1 < end && src[p + 1] == '*') { depth++; p += 2 }
                else if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { depth--; p += 2 }
                else p++
            }
            appendOutToken(RustTokenKind.COMMENT, cStart, p, 0)
            if (depth == 0) { mode = MODE_NORMAL; stateNum = 0 }
            else return AstLineLexState(lineIndex, depth.toLong(), MODE_BLOCK_COMMENT)
        }
        if (mode == MODE_RAW_STRING) {
            val rStart = p
            val hashes = stateNum
            var closed = false
            while (p < end) {
                if (src[p] == '"' && hasClosingHashes(src, p, end, hashes)) { p += 1 + hashes; closed = true; break }
                p++
            }
            appendOutToken(RustTokenKind.RAW_STRING, rStart, p, RustTokenKind.FLAG_RAW_STRING)
            if (closed) { mode = MODE_NORMAL; stateNum = 0 }
            else return AstLineLexState(lineIndex, hashes.toLong(), MODE_RAW_STRING)
        }

        val clsTbl = RS_CHAR_CLASSES.raw()
        val routes = RS_ROUTES.raw()
        val fallback = RS_ROUTES.rawNonLatin1()
        val dfa = RS_KW_DFA
        val dfaCls = dfa.rawCharClass()
        val dfaTrans = dfa.rawTrans()
        val dfaAccept = dfa.rawAccept()
        val dfaClasses = dfa.classCount

        while (p < end) {
            val c = src[p].code
            val route = if (c < 256) routes[c].toInt() else fallback[CTX_CODE].toInt()
            when (route) {
                R_WS -> {
                    val wsStart = p
                    while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
                    appendOutToken(RustTokenKind.WHITESPACE, wsStart, p, 0)
                }
                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        val isDoc = p + 2 < end && ((src[p + 2] == '/' && !(p + 3 < end && src[p + 3] == '/')) || src[p + 2] == '!')
                        appendOutToken(if (isDoc) RustTokenKind.DOC_COMMENT else RustTokenKind.COMMENT, p, end, 0)
                        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
                    } else if (p + 1 < end && src[p + 1] == '*') {
                        val cStart = p
                        val isDoc = p + 2 < end && ((src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')) || src[p + 2] == '!')
                        p += 2
                        var depth = 1
                        while (p < end && depth > 0) {
                            if (src[p] == '/' && p + 1 < end && src[p + 1] == '*') { depth++; p += 2 }
                            else if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { depth--; p += 2 }
                            else p++
                        }
                        appendOutToken(if (isDoc) RustTokenKind.DOC_COMMENT else RustTokenKind.COMMENT, cStart, p, 0)
                        if (depth > 0) return AstLineLexState(lineIndex, depth.toLong(), MODE_BLOCK_COMMENT)
                    } else {
                        val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                        appendOutToken(RustTokenKind.OPERATOR, p, q, 0)
                        p = q
                    }
                }
                R_IDENT -> {
                    val rawPref = detectRawStringHeader(src, p, end)
                    if (rawPref != null) {
                        val rStart = p
                        val prefLen = rawPref ushr 24
                        val hashes = (rawPref ushr 8) and 0xFFFF
                        val rFlags = rawPref and 0xFF
                        p += prefLen + hashes + 1
                        var closed = false
                        while (p < end) {
                            if (src[p] == '"' && hasClosingHashes(src, p, end, hashes)) { p += 1 + hashes; closed = true; break }
                            p++
                        }
                        appendOutToken(RustTokenKind.RAW_STRING, rStart, p, rFlags)
                        if (!closed) return AstLineLexState(lineIndex, hashes.toLong(), MODE_RAW_STRING)
                        continue
                    }
                    if (isPossibleByteOrRawPrefix(c) && p + 1 < end && isPrefixFollow(src, p)) {
                        val handled = handlePrefixOrRawSlow(src, p, end, clsTbl)
                        if (handled > p) { p = handled; continue }
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and RS_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    appendOutToken(if (acc >= 0) acc else RustTokenKind.IDENTIFIER, p, q, 0)
                    p = q
                }
                else -> p = emitSingleCodeToken(src, p, end, route, clsTbl)
            }
        }
        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
    }

    private fun tokenizeRangeInto(
        startOffset: Int,
        endOffset: Int,
        initialCap: Int
    ) {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = RS_CHAR_CLASSES.raw()
        val routes = RS_ROUTES.raw()
        val fallback = RS_ROUTES.rawNonLatin1()
        val dfa = RS_KW_DFA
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
        diagnosticsList = null

        var p = startOffset
        var budgetOps = 0

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[c].toInt() else fallback[CTX_CODE].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokExtra = 0

            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and RS_MASK_WS) != 0) q++
                    p = q
                    continue
                }

                R_IDENT -> {
                    if (isPossibleByteOrRawPrefix(c) && p + 1 < end && isPrefixFollow(src, p)) {
                        outCount = count
                        val handled = handlePrefixOrRawSlow(src, p, end, clsTbl)
                        if (handled > p) {
                            count = outCount
                            if (outCap != cap) {
                                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                            }
                            p = handled
                            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                            continue
                        }
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and RS_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else RustTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and RS_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = RustTokenKind.NUMBER
                }

                R_DQUOTE -> {
                    val packed = scanQuotedStringEnd(src, p, end, 0)
                    tokKind = RustTokenKind.STRING
                    tokEnd = (packed ushr 32).toInt()
                    if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "RS_UNTERMINATED_STRING", "Unterminated string literal")
                }

                R_SQUOTE -> {
                    val packed = scanLifetimeOrCharSlow(src, p, end, clsTbl)
                    tokEnd = (packed ushr 32).toInt()
                    val code = packed.toInt()
                    tokKind = if ((code and 2) != 0) RustTokenKind.LIFETIME else RustTokenKind.CHAR_LITERAL
                    if ((code and 2) == 0 && (code and 1) == 0) {
                        addDiagnostic(tokStart, tokEnd, "RS_UNTERMINATED_CHAR", "Unterminated character literal")
                    }
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val c2 = if (p + 2 < end) src[p + 2] else '\u0000'
                        val isDoc = (c2 == '/' && !(p + 3 < end && src[p + 3] == '/')) || c2 == '!'
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = if (isDoc) RustTokenKind.DOC_COMMENT else RustTokenKind.COMMENT
                        tokEnd = q
                    } else if (n1 == '*') {
                        val c2 = if (p + 2 < end) src[p + 2] else '\u0000'
                        val c3 = if (p + 3 < end) src[p + 3] else '\u0000'
                        val isDoc = (c2 == '*' && c3 != '/' && c3 != '*') || c2 == '!'
                        val packed = scanNestedBlockCommentEnd(src, p + 2, end)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = if (isDoc) RustTokenKind.DOC_COMMENT else RustTokenKind.COMMENT
                        if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "RS_UNTERMINATED_BLOCK_COMMENT", "Unterminated nested block comment")
                    } else {
                        tokKind = RustTokenKind.OPERATOR
                        tokEnd = if (n1 == '=') p + 2 else p + 1
                    }
                }

                R_LPAREN -> { tokKind = RustTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = RustTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = RustTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = RustTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = RustTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = RustTokenKind.RBRACE; tokEnd = p + 1 }
                R_SEMI -> { tokKind = RustTokenKind.SEMICOLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = RustTokenKind.COMMA; tokEnd = p + 1 }
                R_HASH -> { tokKind = RustTokenKind.HASH; tokEnd = p + 1 }
                R_QUESTION -> { tokKind = RustTokenKind.QUESTION; tokEnd = p + 1 }
                R_AT -> { tokKind = RustTokenKind.AT; tokEnd = p + 1 }
                R_DOLLAR -> { tokKind = RustTokenKind.DOLLAR; tokEnd = p + 1 }

                R_COLON -> {
                    if (p + 1 < end && src[p + 1] == ':') { tokKind = RustTokenKind.PATH_SEP; tokEnd = p + 2 }
                    else { tokKind = RustTokenKind.COLON; tokEnd = p + 1 }
                }

                R_DOT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '.') {
                        val n2 = if (p + 2 < end) src[p + 2] else '\u0000'
                        if (n2 == '=') { tokKind = RustTokenKind.DOTDOTEQ; tokEnd = p + 3 }
                        else if (n2 == '.') { tokKind = RustTokenKind.DOTDOT; tokEnd = p + 3 }
                        else { tokKind = RustTokenKind.DOTDOT; tokEnd = p + 2 }
                    } else {
                        tokKind = RustTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = RustTokenKind.ARROW; tokEnd = p + 2 }
                        '=' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_EQ -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = RustTokenKind.FAT_ARROW; tokEnd = p + 2 }
                        '=' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = RustTokenKind.ASSIGN; tokEnd = p + 1 }
                    }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '<' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 }
                        '=' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = RustTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == '>' && p + 2 < end && src[p + 2] == '=' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 3 }
                        n1 == '>' -> { tokKind = RustTokenKind.RSHIFT; tokEnd = p + 2 }
                        n1 == '=' -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = RustTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_BANG -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = RustTokenKind.BANG; tokEnd = p + 1 }
                }

                R_STAR -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = RustTokenKind.STAR; tokEnd = p + 1 }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '&' || n1 == '=') { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = RustTokenKind.AMP; tokEnd = p + 1 }
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '|' || n1 == '=') { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = RustTokenKind.PIPE; tokEnd = p + 1 }
                }

                R_OP_ASSIGN -> {
                    tokKind = RustTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                }

                R_TILDE -> { tokKind = RustTokenKind.OPERATOR; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = RustTokenKind.IDENTIFIER; tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = RustTokenKind.INVALID; tokEnd = p + 1
                        addDiagnostic(tokStart, tokEnd, "RS_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = RustTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "RS_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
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
    }

    private fun emitSingleCodeToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray): Int {
        return when (route) {
            R_NUM -> { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(RustTokenKind.NUMBER, p, q, 0); q }
            R_DQUOTE -> { val q = (scanQuotedStringEnd(src, p, end, 0) ushr 32).toInt(); appendOutToken(RustTokenKind.STRING, p, q, 0); q }
            R_SQUOTE -> {
                val packed = scanLifetimeOrCharSlow(src, p, end, clsTbl)
                val q = (packed ushr 32).toInt()
                appendOutToken(if ((packed.toInt() and 2) != 0) RustTokenKind.LIFETIME else RustTokenKind.CHAR_LITERAL, p, q, 0); q
            }
            R_LPAREN -> { appendOutToken(RustTokenKind.LPAREN, p, p + 1, 0); p + 1 }
            R_RPAREN -> { appendOutToken(RustTokenKind.RPAREN, p, p + 1, 0); p + 1 }
            R_LBRACKET -> { appendOutToken(RustTokenKind.LBRACKET, p, p + 1, 0); p + 1 }
            R_RBRACKET -> { appendOutToken(RustTokenKind.RBRACKET, p, p + 1, 0); p + 1 }
            R_LBRACE -> { appendOutToken(RustTokenKind.LBRACE, p, p + 1, 0); p + 1 }
            R_RBRACE -> { appendOutToken(RustTokenKind.RBRACE, p, p + 1, 0); p + 1 }
            R_SEMI -> { appendOutToken(RustTokenKind.SEMICOLON, p, p + 1, 0); p + 1 }
            R_COMMA -> { appendOutToken(RustTokenKind.COMMA, p, p + 1, 0); p + 1 }
            R_HASH -> { appendOutToken(RustTokenKind.HASH, p, p + 1, 0); p + 1 }
            R_QUESTION -> { appendOutToken(RustTokenKind.QUESTION, p, p + 1, 0); p + 1 }
            R_AT -> { appendOutToken(RustTokenKind.AT, p, p + 1, 0); p + 1 }
            R_DOLLAR -> { appendOutToken(RustTokenKind.DOLLAR, p, p + 1, 0); p + 1 }
            R_COLON -> { val q = if (p + 1 < end && src[p + 1] == ':') p + 2 else p + 1; appendOutToken(if (q - p == 2) RustTokenKind.PATH_SEP else RustTokenKind.COLON, p, q, 0); q }
            R_DOT -> {
                if (p + 1 < end && src[p + 1] == '.') {
                    if (p + 2 < end && src[p + 2] == '=') { appendOutToken(RustTokenKind.DOTDOTEQ, p, p + 3, 0); p + 3 }
                    else if (p + 2 < end && src[p + 2] == '.') { appendOutToken(RustTokenKind.DOTDOT, p, p + 3, 0); p + 3 }
                    else { appendOutToken(RustTokenKind.DOTDOT, p, p + 2, 0); p + 2 }
                } else { appendOutToken(RustTokenKind.DOT, p, p + 1, 0); p + 1 }
            }
            R_MINUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(RustTokenKind.ARROW, p, p + 2, 0); p + 2 }
                else { val q = if (n1 == '=') p + 2 else p + 1; appendOutToken(RustTokenKind.OPERATOR, p, q, 0); q }
            }
            R_EQ -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(RustTokenKind.FAT_ARROW, p, p + 2, 0); p + 2 }
                else if (n1 == '=') { appendOutToken(RustTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(RustTokenKind.ASSIGN, p, p + 1, 0); p + 1 }
            }
            R_LT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '<') { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(RustTokenKind.OPERATOR, p, q, 0); q }
                else if (n1 == '=') { appendOutToken(RustTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(RustTokenKind.LT, p, p + 1, 0); p + 1 }
            }
            R_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>' && p + 2 < end && src[p + 2] == '=') { appendOutToken(RustTokenKind.OPERATOR, p, p + 3, 0); p + 3 }
                else if (n1 == '>') { appendOutToken(RustTokenKind.RSHIFT, p, p + 2, 0); p + 2 }
                else if (n1 == '=') { appendOutToken(RustTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(RustTokenKind.GT, p, p + 1, 0); p + 1 }
            }
            R_BANG -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) RustTokenKind.OPERATOR else RustTokenKind.BANG, p, q, 0); q }
            R_STAR -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) RustTokenKind.OPERATOR else RustTokenKind.STAR, p, q, 0); q }
            R_AMP -> { val q = if (p + 1 < end && (src[p + 1] == '&' || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(if (q - p == 2) RustTokenKind.OPERATOR else RustTokenKind.AMP, p, q, 0); q }
            R_PIPE -> { val q = if (p + 1 < end && (src[p + 1] == '|' || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(if (q - p == 2) RustTokenKind.OPERATOR else RustTokenKind.PIPE, p, q, 0); q }
            R_OP_ASSIGN -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(RustTokenKind.OPERATOR, p, q, 0); q }
            R_TILDE -> { appendOutToken(RustTokenKind.OPERATOR, p, p + 1, 0); p + 1 }
            R_NON_ASCII -> {
                if (src[p].isLetter()) { val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl); appendOutToken(RustTokenKind.IDENTIFIER, p, q, 0); q }
                else { appendOutToken(RustTokenKind.INVALID, p, p + 1, 0); p + 1 }
            }
            else -> { appendOutToken(RustTokenKind.INVALID, p, p + 1, 0); p + 1 }
        }
    }

    private fun isPossibleByteOrRawPrefix(c: Int): Boolean =
        c == 'r'.code || c == 'b'.code || c == 'c'.code

    private fun isPrefixFollow(src: String, p: Int): Boolean {
        val c1 = src[p + 1]
        return c1 == '"' || c1 == '#' || c1 == '\'' || c1 == 'r'
    }

    private fun detectRawStringHeader(src: String, start: Int, end: Int): Int? {
        val c0 = src[start]
        val prefLen: Int
        val baseFlags: Int
        if (c0 == 'r') {
            prefLen = 1; baseFlags = RustTokenKind.FLAG_RAW_STRING
        } else if ((c0 == 'b' || c0 == 'c') && start + 1 < end && src[start + 1] == 'r') {
            prefLen = 2
            baseFlags = RustTokenKind.FLAG_RAW_STRING or (if (c0 == 'b') RustTokenKind.FLAG_BYTE_LITERAL else RustTokenKind.FLAG_C_STRING)
        } else {
            return null
        }
        var idx = start + prefLen
        var hashes = 0
        while (idx < end && src[idx] == '#') { hashes++; idx++ }
        if (idx < end && src[idx] == '"') {
            return (prefLen shl 24) or ((hashes and 0xFFFF) shl 8) or (baseFlags and 0xFF)
        }
        return null
    }

    private fun handlePrefixOrRawSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        val rawHeader = detectRawStringHeader(src, start, end)
        if (rawHeader != null) {
            val prefLen = rawHeader ushr 24
            val hashes = (rawHeader ushr 8) and 0xFFFF
            val flags = rawHeader and 0xFF
            var p = start + prefLen + hashes + 1
            var closed = false
            while (p < end) {
                if (src[p] == '"' && hasClosingHashes(src, p, end, hashes)) { p += 1 + hashes; closed = true; break }
                p++
            }
            appendOutToken(RustTokenKind.RAW_STRING, start, p, flags)
            if (!closed && !lineMode) addDiagnostic(start, p, "RS_UNTERMINATED_RAW_STRING", "Unterminated raw string literal")
            return p
        }

        val c0 = src[start]
        if (c0 == 'r' && start + 2 < end && src[start + 1] == '#') {
            val c2 = src[start + 2]
            if ((c2.code < 128 && (clsTbl[c2.code].toInt() and RS_MASK_IDENT_START) != 0) || (c2.code >= 128 && c2.isLetter())) {
                val q = scanNonAsciiIdentTail(src, start + 3, end, clsTbl)
                appendOutToken(RustTokenKind.IDENTIFIER, start, q, RustTokenKind.FLAG_RAW_IDENT)
                return q
            }
        }
        if ((c0 == 'b' || c0 == 'c') && start + 1 < end) {
            val c1 = src[start + 1]
            if (c1 == '"') {
                val packed = scanQuotedStringEnd(src, start, end, 1)
                val q = (packed ushr 32).toInt()
                val kind = if (c0 == 'b') RustTokenKind.BYTE_STRING else RustTokenKind.C_STRING
                val flags = if (c0 == 'b') RustTokenKind.FLAG_BYTE_LITERAL else RustTokenKind.FLAG_C_STRING
                appendOutToken(kind, start, q, flags)
                if (packed.toInt() == 0 && !lineMode) addDiagnostic(start, q, "RS_UNTERMINATED_STRING", "Unterminated string literal")
                return q
            }
            if (c0 == 'b' && c1 == '\'') {
                val packed = scanCharEnd(src, start + 1, end)
                val q = (packed ushr 32).toInt()
                appendOutToken(RustTokenKind.CHAR_LITERAL, start, q, RustTokenKind.FLAG_BYTE_LITERAL)
                if (packed.toInt() == 0 && !lineMode) addDiagnostic(start, q, "RS_UNTERMINATED_CHAR", "Unterminated character literal")
                return q
            }
        }
        return -1
    }

    private fun hasClosingHashes(src: String, quotePos: Int, end: Int, hashes: Int): Boolean {
        if (quotePos + hashes >= end) return false
        for (i in 1..hashes) {
            if (src[quotePos + i] != '#') return false
        }
        return true
    }

    private fun scanQuotedStringEnd(src: String, start: Int, end: Int, prefixLen: Int): Long {
        var p = start + prefixLen + 1
        var closed = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '\\') { p += if (p + 1 < end) 2 else 1; continue }
            if (ch == '"') { p++; closed = 1; break }
            p++
        }
        return (p.toLong() shl 32) or closed.toLong()
    }

    private fun scanLifetimeOrCharSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        val next = if (start + 1 < end) src[start + 1] else '\u0000'
        if (next == '\\') return scanCharEnd(src, start, end)
        if (start + 2 < end && next != '\n' && next != '\r' && next != '\'' && src[start + 2] == '\'') {
            return ((start + 3).toLong() shl 32) or 1L
        }
        val nc = next.code
        if ((nc < 128 && (clsTbl[nc].toInt() and RS_MASK_IDENT_START) != 0) || (nc >= 128 && next.isLetter())) {
            val q = scanNonAsciiIdentTail(src, start + 2, end, clsTbl)
            return (q.toLong() shl 32) or 2L
        }
        return scanCharEnd(src, start, end)
    }

    private fun scanCharEnd(src: String, quoteStart: Int, end: Int): Long {
        var p = quoteStart + 1
        var closed = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            if (ch == '\\') { p += if (p + 1 < end) 2 else 1; continue }
            if (ch == '\'') { p++; closed = 1; break }
            p++
        }
        return (p.toLong() shl 32) or closed.toLong()
    }

    private fun scanNestedBlockCommentEnd(src: String, start: Int, end: Int): Long {
        var p = start
        var depth = 1
        while (p < end && depth > 0) {
            val ch = src[p]
            if (ch == '/' && p + 1 < end && src[p + 1] == '*') { depth++; p += 2 }
            else if (ch == '*' && p + 1 < end && src[p + 1] == '/') { depth--; p += 2 }
            else p++
        }
        return (p.toLong() shl 32) or (if (depth == 0) 1L else 0L)
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and RS_MASK_HEX) != 0) || src[p] == '_')) p++
                    while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and RS_MASK_IDENT_PART) != 0) p++
                    return p
                }
                'o', 'O' -> {
                    p += 2
                    while (p < end && (src[p] in '0'..'7' || src[p] == '_')) p++
                    while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and RS_MASK_IDENT_PART) != 0) p++
                    return p
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and RS_MASK_IDENT_PART) != 0) p++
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
            val next = if (p + 1 < end) src[p + 1] else '\u0000'
            val hasExpDigits = next in '0'..'9' || ((next == '+' || next == '-') && p + 2 < end && src[p + 2] in '0'..'9')
            if (hasExpDigits) {
                p++
                if (src[p] == '+' || src[p] == '-') p++
                while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
            }
        }
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and RS_MASK_IDENT_PART) != 0) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and RS_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) q++ else break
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

    private fun addDiagnostic(start: Int, end: Int, code: String, message: String) {
        if (lineMode) return
        var list = diagnosticsList
        if (list == null) {
            list = ArrayList(8)
            diagnosticsList = list
        }
        if (list.size < maxDiagnostics) {
            list.add(AstDiagnostic(TextRange.of(start, end), AstDiagnosticSeverity.ERROR, code, message))
        }
    }

    private companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_RAW_STRING: Int = 2
    }
}
