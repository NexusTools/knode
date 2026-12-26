package com.nexustools.knode.ast.c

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

private const val C_MASK_IDENT_START: Int = 1
private const val C_MASK_IDENT_PART: Int = 2
private const val C_MASK_HEX: Int = 4
private const val C_MASK_WS: Int = 8
private const val C_MASK_NUM_SPECIAL: Int = 16

private val C_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(C_MASK_IDENT_START or C_MASK_IDENT_PART, 'a'..'z')
    .add(C_MASK_IDENT_START or C_MASK_IDENT_PART, 'A'..'Z')
    .add(C_MASK_IDENT_START or C_MASK_IDENT_PART, "_$")
    .add(C_MASK_IDENT_PART, '0'..'9')
    .add(C_MASK_HEX, '0'..'9')
    .add(C_MASK_HEX, 'a'..'f')
    .add(C_MASK_HEX, 'A'..'F')
    .add(C_MASK_WS, " \t\u000B\u000C")
    .add(C_MASK_NUM_SPECIAL, ".eEpP'xXbBuUlLfFwWdD")
    .build()

private val C_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("if", CTokenKind.CONTROL_KEYWORD)
    .add("else", CTokenKind.CONTROL_KEYWORD)
    .add("for", CTokenKind.CONTROL_KEYWORD)
    .add("while", CTokenKind.CONTROL_KEYWORD)
    .add("do", CTokenKind.CONTROL_KEYWORD)
    .add("switch", CTokenKind.CONTROL_KEYWORD)
    .add("case", CTokenKind.CONTROL_KEYWORD)
    .add("default", CTokenKind.CONTROL_KEYWORD)
    .add("break", CTokenKind.CONTROL_KEYWORD)
    .add("continue", CTokenKind.CONTROL_KEYWORD)
    .add("return", CTokenKind.CONTROL_KEYWORD)
    .add("goto", CTokenKind.CONTROL_KEYWORD)
    .add("void", CTokenKind.TYPE_KEYWORD)
    .add("char", CTokenKind.TYPE_KEYWORD)
    .add("short", CTokenKind.TYPE_KEYWORD)
    .add("int", CTokenKind.TYPE_KEYWORD)
    .add("long", CTokenKind.TYPE_KEYWORD)
    .add("float", CTokenKind.TYPE_KEYWORD)
    .add("double", CTokenKind.TYPE_KEYWORD)
    .add("signed", CTokenKind.TYPE_KEYWORD)
    .add("unsigned", CTokenKind.TYPE_KEYWORD)
    .add("bool", CTokenKind.TYPE_KEYWORD)
    .add("_Bool", CTokenKind.TYPE_KEYWORD)
    .add("_BitInt", CTokenKind.TYPE_KEYWORD)
    .add("_Complex", CTokenKind.TYPE_KEYWORD)
    .add("_Imaginary", CTokenKind.TYPE_KEYWORD)
    .add("_Decimal32", CTokenKind.TYPE_KEYWORD)
    .add("_Decimal64", CTokenKind.TYPE_KEYWORD)
    .add("_Decimal128", CTokenKind.TYPE_KEYWORD)
    .add("auto", CTokenKind.KEYWORD)
    .add("const", CTokenKind.KEYWORD)
    .add("constexpr", CTokenKind.KEYWORD)
    .add("enum", CTokenKind.KEYWORD)
    .add("extern", CTokenKind.KEYWORD)
    .add("false", CTokenKind.KEYWORD)
    .add("inline", CTokenKind.KEYWORD)
    .add("nullptr", CTokenKind.KEYWORD)
    .add("register", CTokenKind.KEYWORD)
    .add("restrict", CTokenKind.KEYWORD)
    .add("sizeof", CTokenKind.KEYWORD)
    .add("static", CTokenKind.KEYWORD)
    .add("static_assert", CTokenKind.KEYWORD)
    .add("struct", CTokenKind.KEYWORD)
    .add("thread_local", CTokenKind.KEYWORD)
    .add("true", CTokenKind.KEYWORD)
    .add("typedef", CTokenKind.KEYWORD)
    .add("typeof", CTokenKind.KEYWORD)
    .add("typeof_unqual", CTokenKind.KEYWORD)
    .add("union", CTokenKind.KEYWORD)
    .add("volatile", CTokenKind.KEYWORD)
    .add("alignas", CTokenKind.KEYWORD)
    .add("alignof", CTokenKind.KEYWORD)
    .add("_Alignas", CTokenKind.KEYWORD)
    .add("_Alignof", CTokenKind.KEYWORD)
    .add("_Atomic", CTokenKind.KEYWORD)
    .add("_Generic", CTokenKind.KEYWORD)
    .add("_Noreturn", CTokenKind.KEYWORD)
    .add("_Static_assert", CTokenKind.KEYWORD)
    .add("_Thread_local", CTokenKind.KEYWORD)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_CODE: Int = 1
private const val CTX_BLOCK_COMMENT: Int = 2
private const val CTX_PP_CONT: Int = 3

// Contiguous route IDs 0..29 for JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_NL: Int = 1
private const val R_BACKSLASH: Int = 2
private const val R_PP_HASH: Int = 3
private const val R_HASH_OP: Int = 4
private const val R_IDENT: Int = 5
private const val R_NUM: Int = 6
private const val R_STRING: Int = 7
private const val R_SLASH: Int = 8
private const val R_LPAREN: Int = 9
private const val R_RPAREN: Int = 10
private const val R_LBRACKET: Int = 11
private const val R_RBRACKET: Int = 12
private const val R_LBRACE: Int = 13
private const val R_RBRACE: Int = 14
private const val R_SEMI: Int = 15
private const val R_COMMA: Int = 16
private const val R_QUESTION: Int = 17
private const val R_COLON: Int = 18
private const val R_DOT: Int = 19
private const val R_MINUS: Int = 20
private const val R_PLUS: Int = 21
private const val R_STAR: Int = 22
private const val R_EQ: Int = 23
private const val R_LT: Int = 24
private const val R_GT: Int = 25
private const val R_PERCENT: Int = 26
private const val R_AMP_PIPE: Int = 27
private const val R_OP_ASSIGN: Int = 28
private const val R_TILDE: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31
private const val R_CONT_BLOCK_COMMENT: Int = 32
private const val R_CONT_PP: Int = 33

private fun LexRouteTableBuilder.ContextBuilder.addCommonCRoutes(hashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C", R_WS)
    route("\n\r", R_NL)
    route('\\', R_BACKSLASH)
    route('#', hashRoute)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route("_$", R_IDENT)
    route('0'..'9', R_NUM)
    route("'\"", R_STRING)
    route('/', R_SLASH)
    route('(', R_LPAREN)
    route(')', R_RPAREN)
    route('[', R_LBRACKET)
    route(']', R_RBRACKET)
    route('{', R_LBRACE)
    route('}', R_RBRACE)
    route(';', R_SEMI)
    route(',', R_COMMA)
    route('?', R_QUESTION)
    route(':', R_COLON)
    route('.', R_DOT)
    route('-', R_MINUS)
    route('+', R_PLUS)
    route('*', R_STAR)
    route('=', R_EQ)
    route('<', R_LT)
    route('>', R_GT)
    route('%', R_PERCENT)
    route("&|", R_AMP_PIPE)
    route("!^", R_OP_ASSIGN)
    route('~', R_TILDE)
}

private val C_ROUTES: LexRouteTable = LexRouteTableBuilder(4)
    .context(CTX_LINE_START) { addCommonCRoutes(R_PP_HASH) }
    .context(CTX_CODE) { addCommonCRoutes(R_HASH_OP) }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_PP_CONT) {
        default(R_CONT_PP)
        nonLatin1(R_CONT_PP)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class CLexer(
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
        tokenizeRangeInto(0, len, 0, cap, MODE_NORMAL)
        appendOutToken(CTokenKind.EOF, len, len, 0)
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
            mode = tokenizeSingleLine(range.start, range.end, mode)
        }
        return AstLineLexResult(
            tokens = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount),
            endState = AstLineLexState(clampedEnd, 0L, mode)
        )
    }

    private fun tokenizeSingleLine(start: Int, end: Int, startMode: Int): Int {
        val src = text
        var p = start
        var mode = startMode
        if (mode == MODE_BLOCK_COMMENT) {
            val cStart = p
            var closed = false
            while (p < end) {
                if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                p++
            }
            appendOutToken(CTokenKind.COMMENT, cStart, p, 0)
            if (closed) mode = MODE_NORMAL else return MODE_BLOCK_COMMENT
        }
        if (mode == MODE_PREPROCESSOR_CONT) {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val tokEnd = if (hasCont) end - 1 else end
            if (tokEnd > p) appendOutToken(CTokenKind.PREPROCESSOR_DIRECTIVE, p, tokEnd, CTokenKind.FLAG_MULTILINE_MACRO)
            return if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL
        }
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        if (p < end && (src[p] == '#' || (src[p] == '%' && p + 1 < end && src[p + 1] == ':'))) {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val ppEnd = if (hasCont) end - 1 else end
            appendOutToken(CTokenKind.PREPROCESSOR_DIRECTIVE, p, ppEnd, CTokenKind.FLAG_PREPROCESSOR_LINE)
            return if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL
        }

        val clsTbl = C_CHAR_CLASSES.raw()
        val routes = C_ROUTES.raw()
        val fallback = C_ROUTES.rawNonLatin1()
        val dfa = C_KW_DFA
        val dfaCls = dfa.rawCharClass()
        val dfaTrans = dfa.rawTrans()
        val dfaAccept = dfa.rawAccept()
        val dfaClasses = dfa.classCount

        while (p < end) {
            val c = src[p].code
            val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
            when (route) {
                R_WS -> {
                    val wsStart = p
                    while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
                    appendOutToken(CTokenKind.WHITESPACE, wsStart, p, 0)
                }
                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        appendOutToken(CTokenKind.COMMENT, p, end, 0)
                        return MODE_NORMAL
                    } else if (p + 1 < end && src[p + 1] == '*') {
                        val cStart = p
                        val isDoc = p + 2 < end && src[p + 2] == '*'
                        p += 2
                        var closed = false
                        while (p < end) {
                            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                            p++
                        }
                        appendOutToken(if (isDoc) CTokenKind.DOC_COMMENT else CTokenKind.COMMENT, cStart, p, 0)
                        if (!closed) return MODE_BLOCK_COMMENT
                    } else {
                        val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                        appendOutToken(CTokenKind.OPERATOR, p, q, 0)
                        p = q
                    }
                }
                R_IDENT -> {
                    if (isPrefixedLiteralStart(src, p, end)) {
                        p = handlePrefixedLiteralSlow(src, p, end, 0)
                    } else {
                        var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                        var q = p + 1
                        while (q < end) {
                            val ch = src[q].code
                            if (ch >= 128 || (clsTbl[ch].toInt() and C_MASK_IDENT_PART) == 0) break
                            st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                            q++
                        }
                        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                            st = KeywordDfa.DEAD
                            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                        }
                        val acc = dfaAccept[st]
                        appendOutToken(if (acc >= 0) acc else CTokenKind.IDENTIFIER, p, q, 0)
                        p = q
                    }
                }
                else -> p = emitSingleCodeToken(src, p, end, route, clsTbl, 0)
            }
        }
        return MODE_NORMAL
    }

    private fun tokenizeRangeInto(
        startOffset: Int,
        endOffset: Int,
        lineIndex: Int,
        initialCap: Int,
        initialMode: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = C_CHAR_CLASSES.raw()
        val routes = C_ROUTES.raw()
        val fallback = C_ROUTES.rawNonLatin1()
        val dfa = C_KW_DFA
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
        var ctx = CTX_LINE_START

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokExtra = 0
            var nextCtx = CTX_CODE

            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end && (src[q].code < 128 && (clsTbl[src[q].code].toInt() and C_MASK_WS) != 0)) q++
                    p = q
                    continue
                }

                R_NL -> {
                    p = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                    ctx = CTX_LINE_START
                    continue
                }

                R_BACKSLASH -> {
                    if (p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                        p = if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') p + 3 else p + 2
                        continue
                    }
                    tokKind = CTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "C_UNEXPECTED_CHAR", "Unexpected character '\\'")
                }

                R_PP_HASH -> {
                    outCount = count
                    p = handlePreprocessorSlow(src, p, end, isDigraph = false)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    ctx = CTX_LINE_START
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_HASH_OP -> {
                    tokKind = CTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '#') p + 2 else p + 1
                }

                R_IDENT -> {
                    if (isPrefixedLiteralStart(src, p, end)) {
                        outCount = count
                        p = handlePrefixedLiteralSlow(src, p, end, 0)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        ctx = CTX_CODE
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and C_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else CTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and C_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = CTokenKind.NUMBER
                }

                R_STRING -> {
                    val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0)
                    tokEnd = (packed ushr 32).toInt()
                    val closed = (packed.toInt() and 1) != 0
                    tokKind = if (src[p] == '\'') CTokenKind.CHAR_LITERAL else CTokenKind.STRING
                    if (!closed) addDiagnostic(tokStart, tokEnd, "C_UNTERMINATED_LITERAL", "Unterminated literal")
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && (src[p + 2] == '/' || src[p + 2] == '!')
                        tokKind = if (isDoc) CTokenKind.DOC_COMMENT else CTokenKind.COMMENT
                        tokEnd = scanLineCommentEnd(src, p + 2, end)
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        val packed = scanBlockCommentEnd(src, p + 2, end)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = if (isDoc) CTokenKind.DOC_COMMENT else CTokenKind.COMMENT
                        if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "C_UNTERMINATED_COMMENT", "Unterminated block comment")
                    } else {
                        tokKind = CTokenKind.OPERATOR
                        tokEnd = if (n1 == '=') p + 2 else p + 1
                    }
                }

                R_LPAREN -> { tokKind = CTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = CTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> {
                    if (p + 1 < end && src[p + 1] == '[') { tokKind = CTokenKind.DOUBLE_LBRACKET; tokEnd = p + 2 }
                    else { tokKind = CTokenKind.LBRACKET; tokEnd = p + 1 }
                }
                R_RBRACKET -> {
                    if (p + 1 < end && src[p + 1] == ']') { tokKind = CTokenKind.DOUBLE_RBRACKET; tokEnd = p + 2 }
                    else { tokKind = CTokenKind.RBRACKET; tokEnd = p + 1 }
                }
                R_LBRACE -> { tokKind = CTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = CTokenKind.RBRACE; tokEnd = p + 1 }
                R_SEMI -> { tokKind = CTokenKind.SEMICOLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = CTokenKind.COMMA; tokEnd = p + 1 }
                R_QUESTION -> { tokKind = CTokenKind.QUESTION; tokEnd = p + 1 }

                R_COLON -> {
                    if (p + 1 < end && src[p + 1] == '>') {
                        tokKind = CTokenKind.RBRACKET; tokEnd = p + 2; tokExtra = CTokenKind.FLAG_DIGRAPH
                    } else {
                        tokKind = CTokenKind.COLON; tokEnd = p + 1
                    }
                }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = CTokenKind.ELLIPSIS; tokEnd = p + 3
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = CTokenKind.NUMBER; tokEnd = scanNumberSlow(src, p, end, clsTbl)
                    } else {
                        tokKind = CTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = CTokenKind.ARROW; tokEnd = p + 2 }
                        '-', '=' -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CTokenKind.OPERATOR
                    tokEnd = if (n1 == '+' || n1 == '=') p + 2 else p + 1
                }

                R_STAR -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = CTokenKind.STAR; tokEnd = p + 1 }
                }

                R_EQ -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = CTokenKind.ASSIGN; tokEnd = p + 1 }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        ':' -> { tokKind = CTokenKind.LBRACKET; tokEnd = p + 2; tokExtra = CTokenKind.FLAG_DIGRAPH }
                        '%' -> { tokKind = CTokenKind.LBRACE; tokEnd = p + 2; tokExtra = CTokenKind.FLAG_DIGRAPH }
                        '<' -> { tokKind = CTokenKind.OPERATOR; tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 }
                        '=' -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CTokenKind.OPERATOR
                    tokEnd = when (n1) {
                        '>' -> if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                        '=' -> p + 2
                        else -> p + 1
                    }
                }

                R_PERCENT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (ctx == CTX_LINE_START && n1 == ':') {
                        outCount = count
                        p = handlePreprocessorSlow(src, p, end, isDigraph = true)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        ctx = CTX_LINE_START
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                    when {
                        n1 == '>' -> { tokKind = CTokenKind.RBRACE; tokEnd = p + 2; tokExtra = CTokenKind.FLAG_DIGRAPH }
                        n1 == ':' && p + 3 < end && src[p + 2] == '%' && src[p + 3] == ':' -> {
                            tokKind = CTokenKind.OPERATOR; tokEnd = p + 4; tokExtra = CTokenKind.FLAG_DIGRAPH
                        }
                        n1 == ':' -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2; tokExtra = CTokenKind.FLAG_DIGRAPH }
                        n1 == '=' -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_AMP_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CTokenKind.OPERATOR
                    tokEnd = if (n1 == src[p] || n1 == '=') p + 2 else p + 1
                }

                R_OP_ASSIGN -> {
                    tokKind = CTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                }

                R_TILDE -> { tokKind = CTokenKind.OPERATOR; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = CTokenKind.IDENTIFIER; tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = CTokenKind.INVALID; tokEnd = p + 1
                        addDiagnostic(tokStart, tokEnd, "C_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = CTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "C_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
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
            ctx = nextCtx
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        return AstLineLexState(lineIndex, 0L, initialMode)
    }

    private fun emitSingleCodeToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray, extraFlags: Int): Int {
        return when (route) {
            R_NUM -> {
                val q = scanNumberSlow(src, p, end, clsTbl)
                appendOutToken(CTokenKind.NUMBER, p, q, extraFlags); q
            }
            R_STRING -> {
                val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0)
                val q = (packed ushr 32).toInt()
                appendOutToken(if (src[p] == '\'') CTokenKind.CHAR_LITERAL else CTokenKind.STRING, p, q, extraFlags); q
            }
            R_LPAREN -> { appendOutToken(CTokenKind.LPAREN, p, p + 1, extraFlags); p + 1 }
            R_RPAREN -> { appendOutToken(CTokenKind.RPAREN, p, p + 1, extraFlags); p + 1 }
            R_LBRACKET -> {
                val q = if (p + 1 < end && src[p + 1] == '[') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CTokenKind.DOUBLE_LBRACKET else CTokenKind.LBRACKET, p, q, extraFlags); q
            }
            R_RBRACKET -> {
                val q = if (p + 1 < end && src[p + 1] == ']') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CTokenKind.DOUBLE_RBRACKET else CTokenKind.RBRACKET, p, q, extraFlags); q
            }
            R_LBRACE -> { appendOutToken(CTokenKind.LBRACE, p, p + 1, extraFlags); p + 1 }
            R_RBRACE -> { appendOutToken(CTokenKind.RBRACE, p, p + 1, extraFlags); p + 1 }
            R_SEMI -> { appendOutToken(CTokenKind.SEMICOLON, p, p + 1, extraFlags); p + 1 }
            R_COMMA -> { appendOutToken(CTokenKind.COMMA, p, p + 1, extraFlags); p + 1 }
            R_QUESTION -> { appendOutToken(CTokenKind.QUESTION, p, p + 1, extraFlags); p + 1 }
            R_COLON -> {
                if (p + 1 < end && src[p + 1] == '>') {
                    appendOutToken(CTokenKind.RBRACKET, p, p + 2, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 2
                } else {
                    appendOutToken(CTokenKind.COLON, p, p + 1, extraFlags); p + 1
                }
            }
            R_DOT -> {
                if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                    appendOutToken(CTokenKind.ELLIPSIS, p, p + 3, extraFlags); p + 3
                } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                    val q = scanNumberSlow(src, p, end, clsTbl)
                    appendOutToken(CTokenKind.NUMBER, p, q, extraFlags); q
                } else {
                    appendOutToken(CTokenKind.DOT, p, p + 1, extraFlags); p + 1
                }
            }
            R_MINUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(CTokenKind.ARROW, p, p + 2, extraFlags); p + 2 }
                else { val q = if (n1 == '-' || n1 == '=') p + 2 else p + 1; appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q }
            }
            R_PLUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                val q = if (n1 == '+' || n1 == '=') p + 2 else p + 1
                appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_STAR -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CTokenKind.OPERATOR else CTokenKind.STAR, p, q, extraFlags); q
            }
            R_EQ -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CTokenKind.OPERATOR else CTokenKind.ASSIGN, p, q, extraFlags); q
            }
            R_LT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when (n1) {
                    ':' -> { appendOutToken(CTokenKind.LBRACKET, p, p + 2, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 2 }
                    '%' -> { appendOutToken(CTokenKind.LBRACE, p, p + 2, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 2 }
                    '<' -> { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q }
                    '=' -> { appendOutToken(CTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(CTokenKind.OPERATOR, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                val q = if (n1 == '>') { if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 } else if (n1 == '=') p + 2 else p + 1
                appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_PERCENT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == '>' -> { appendOutToken(CTokenKind.RBRACE, p, p + 2, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 2 }
                    n1 == ':' && p + 3 < end && src[p + 2] == '%' && src[p + 3] == ':' -> {
                        appendOutToken(CTokenKind.OPERATOR, p, p + 4, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 4
                    }
                    n1 == ':' -> { appendOutToken(CTokenKind.OPERATOR, p, p + 2, extraFlags or CTokenKind.FLAG_DIGRAPH); p + 2 }
                    else -> { val q = if (n1 == '=') p + 2 else p + 1; appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q }
                }
            }
            R_AMP_PIPE -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                val q = if (n1 == src[p] || n1 == '=') p + 2 else p + 1
                appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_OP_ASSIGN -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_TILDE -> { appendOutToken(CTokenKind.OPERATOR, p, p + 1, extraFlags); p + 1 }
            R_HASH_OP -> {
                val q = if (p + 1 < end && src[p + 1] == '#') p + 2 else p + 1
                appendOutToken(CTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_NON_ASCII -> {
                if (src[p].isLetter()) {
                    val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    appendOutToken(CTokenKind.IDENTIFIER, p, q, extraFlags); q
                } else {
                    appendOutToken(CTokenKind.INVALID, p, p + 1, extraFlags); p + 1
                }
            }
            else -> { appendOutToken(CTokenKind.INVALID, p, p + 1, extraFlags); p + 1 }
        }
    }

    private fun handlePreprocessorSlow(src: String, start: Int, end: Int, isDigraph: Boolean): Int {
        var p = start + (if (isDigraph) 2 else 1)
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        val nameStart = p
        val clsTbl = C_CHAR_CLASSES.raw()
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and C_MASK_IDENT_PART) != 0) p++
        val dirName = src.substring(nameStart, p)
        appendOutToken(
            CTokenKind.PREPROCESSOR_DIRECTIVE,
            start,
            p,
            CTokenKind.FLAG_PREPROCESSOR_LINE or (if (isDigraph) CTokenKind.FLAG_DIGRAPH else 0)
        )
        val isIncludeLike = dirName == "include" || dirName == "embed"
        var isMultiline = false
        val routes = C_ROUTES.raw()
        val fallback = C_ROUTES.rawNonLatin1()

        while (p < end) {
            val ch = src[p]
            if (ch == ' ' || ch == '\t') { p++; continue }
            if (ch == '\n' || ch == '\r') {
                p += if (ch == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                break
            }
            if (ch == '\\' && p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                isMultiline = true
                p += if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') 3 else 2
                continue
            }
            if (ch == '/' && p + 1 < end && src[p + 1] == '/') {
                val cStart = p
                p = scanLineCommentEnd(src, p + 2, end)
                appendOutToken(CTokenKind.COMMENT, cStart, p, 0)
                break
            }
            if (ch == '/' && p + 1 < end && src[p + 1] == '*') {
                val cStart = p
                val packed = scanBlockCommentEnd(src, p + 2, end)
                p = (packed ushr 32).toInt()
                appendOutToken(CTokenKind.COMMENT, cStart, p, 0)
                continue
            }
            if (isIncludeLike && (ch == '<' || ch == '"')) {
                val close = if (ch == '<') '>' else '"'
                val hStart = p
                p++
                while (p < end && src[p] != close && src[p] != '\n' && src[p] != '\r') p++
                if (p < end && src[p] == close) p++
                appendOutToken(CTokenKind.PREPROCESSOR_HEADER, hStart, p, CTokenKind.FLAG_PREPROCESSOR_LINE)
                continue
            }
            val flags = CTokenKind.FLAG_PREPROCESSOR_LINE or (if (isMultiline) CTokenKind.FLAG_MULTILINE_MACRO else 0)
            val c = ch.code
            val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
            if (route == R_IDENT) {
                if (isPrefixedLiteralStart(src, p, end)) {
                    p = handlePrefixedLiteralSlow(src, p, end, flags)
                } else {
                    var st = C_KW_DFA.step(KeywordDfa.START, c)
                    var q = p + 1
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and C_MASK_IDENT_PART) != 0) {
                        st = C_KW_DFA.step(st, src[q].code)
                        q++
                    }
                    appendOutToken(C_KW_DFA.acceptOr(st, CTokenKind.IDENTIFIER), p, q, flags)
                    p = q
                }
            } else {
                p = emitSingleCodeToken(src, p, end, route, clsTbl, flags)
            }
        }
        appendOutToken(CTokenKind.NEWLINE, p, p, CTokenKind.FLAG_PREPROCESSOR_LINE)
        return p
    }

    private fun isPrefixedLiteralStart(src: String, p: Int, end: Int): Boolean {
        val c0 = src[p]
        if (c0 != 'u' && c0 != 'U' && c0 != 'L') return false
        if (p + 1 >= end) return false
        val c1 = src[p + 1]
        if (c1 == '"' || c1 == '\'') return true
        return c0 == 'u' && c1 == '8' && p + 2 < end && (src[p + 2] == '"' || src[p + 2] == '\'')
    }

    private fun handlePrefixedLiteralSlow(src: String, p: Int, end: Int, extraFlags: Int): Int {
        val qPos = if (src[p] == 'u' && p + 1 < end && src[p + 1] == '8') p + 2 else p + 1
        val quote = src[qPos]
        val packed = scanQuotedLiteralEnd(src, p, end, quote, qPos - p)
        val tokEnd = (packed ushr 32).toInt()
        val closed = (packed.toInt() and 1) != 0
        appendOutToken(if (quote == '\'') CTokenKind.CHAR_LITERAL else CTokenKind.STRING, p, tokEnd, extraFlags)
        if (!closed && !lineMode) addDiagnostic(p, tokEnd, "C_UNTERMINATED_LITERAL", "Unterminated literal")
        return tokEnd
    }

    private fun scanQuotedLiteralEnd(src: String, start: Int, end: Int, quote: Char, prefixLen: Int): Long {
        var p = start + prefixLen + 1
        var closed = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            if (ch == '\\') {
                p++
                if (p < end) {
                    p += if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                }
                continue
            }
            if (ch == quote) { p++; closed = 1; break }
            p++
        }
        return (p.toLong() shl 32) or closed.toLong()
    }

    private fun scanLineCommentEnd(src: String, start: Int, end: Int): Int {
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '\\' && p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                p += if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') 3 else 2
                continue
            }
            if (ch == '\n' || ch == '\r') break
            p++
        }
        return p
    }

    private fun scanBlockCommentEnd(src: String, start: Int, end: Int): Long {
        var p = start
        while (p < end) {
            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') {
                return ((p + 2).toLong() shl 32) or 1L
            }
            p++
        }
        return (p.toLong() shl 32)
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        var isHex = false
        if (src[p] == '0' && p + 1 < end) {
            val c1 = src[p + 1]
            if (c1 == 'x' || c1 == 'X') {
                isHex = true; p += 2
                while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and C_MASK_HEX) != 0) || src[p] == '\'')) p++
            } else if (c1 == 'b' || c1 == 'B') {
                p += 2
                while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '\'')) p++
            }
        }
        if (!isHex) {
            while (p < end && (src[p] in '0'..'9' || src[p] == '\'')) p++
        }
        if (p < end && src[p] == '.' && !(p + 1 < end && src[p + 1] == '.')) {
            p++
            while (p < end && (
                (isHex && src[p].code < 128 && (clsTbl[src[p].code].toInt() and C_MASK_HEX) != 0) ||
                    (!isHex && src[p] in '0'..'9') || src[p] == '\''
                )
            ) p++
        }
        if (p < end) {
            val exp = src[p]
            if ((isHex && (exp == 'p' || exp == 'P')) || (!isHex && (exp == 'e' || exp == 'E'))) {
                p++
                if (p < end && (src[p] == '+' || src[p] == '-')) p++
                while (p < end && (src[p] in '0'..'9' || src[p] == '\'')) p++
            }
        }
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and C_MASK_IDENT_PART) != 0) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and C_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) q++ else break
        }
        return q
    }

    private fun lineEndsWithBackslash(src: String, start: Int, limit: Int): Boolean {
        var i = limit - 1
        while (i >= start && (src[i] == ' ' || src[i] == '\t')) i--
        return i >= start && src[i] == '\\'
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
        const val MODE_PREPROCESSOR_CONT: Int = 2
    }
}
