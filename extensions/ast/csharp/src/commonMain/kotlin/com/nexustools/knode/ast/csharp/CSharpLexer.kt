package com.nexustools.knode.ast.csharp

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

private const val CS_MASK_IDENT_START: Int = 1
private const val CS_MASK_IDENT_PART: Int = 2
private const val CS_MASK_HEX: Int = 4
private const val CS_MASK_WS: Int = 8
private const val CS_MASK_NUM_SPECIAL: Int = 16

private val CS_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(CS_MASK_IDENT_START or CS_MASK_IDENT_PART, 'a'..'z')
    .add(CS_MASK_IDENT_START or CS_MASK_IDENT_PART, 'A'..'Z')
    .add(CS_MASK_IDENT_START or CS_MASK_IDENT_PART, "_")
    .add(CS_MASK_IDENT_PART, '0'..'9')
    .add(CS_MASK_HEX, '0'..'9')
    .add(CS_MASK_HEX, 'a'..'f')
    .add(CS_MASK_HEX, 'A'..'F')
    .add(CS_MASK_WS, " \t\u000B\u000C")
    .add(CS_MASK_NUM_SPECIAL, ".eE_xXbBuUlLfFdDmM")
    .build()

private val CS_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("if", CSharpTokenKind.CONTROL_KEYWORD)
    .add("else", CSharpTokenKind.CONTROL_KEYWORD)
    .add("for", CSharpTokenKind.CONTROL_KEYWORD)
    .add("foreach", CSharpTokenKind.CONTROL_KEYWORD)
    .add("while", CSharpTokenKind.CONTROL_KEYWORD)
    .add("do", CSharpTokenKind.CONTROL_KEYWORD)
    .add("switch", CSharpTokenKind.CONTROL_KEYWORD)
    .add("case", CSharpTokenKind.CONTROL_KEYWORD)
    .add("default", CSharpTokenKind.CONTROL_KEYWORD)
    .add("break", CSharpTokenKind.CONTROL_KEYWORD)
    .add("continue", CSharpTokenKind.CONTROL_KEYWORD)
    .add("return", CSharpTokenKind.CONTROL_KEYWORD)
    .add("goto", CSharpTokenKind.CONTROL_KEYWORD)
    .add("try", CSharpTokenKind.CONTROL_KEYWORD)
    .add("catch", CSharpTokenKind.CONTROL_KEYWORD)
    .add("finally", CSharpTokenKind.CONTROL_KEYWORD)
    .add("throw", CSharpTokenKind.CONTROL_KEYWORD)
    .add("yield", CSharpTokenKind.CONTROL_KEYWORD)
    .add("async", CSharpTokenKind.SOFT_KEYWORD)
    .add("await", CSharpTokenKind.SOFT_KEYWORD)
    .add("record", CSharpTokenKind.SOFT_KEYWORD)
    .add("init", CSharpTokenKind.SOFT_KEYWORD)
    .add("get", CSharpTokenKind.SOFT_KEYWORD)
    .add("set", CSharpTokenKind.SOFT_KEYWORD)
    .add("var", CSharpTokenKind.SOFT_KEYWORD)
    .add("required", CSharpTokenKind.SOFT_KEYWORD)
    .add("file", CSharpTokenKind.SOFT_KEYWORD)
    .add("scoped", CSharpTokenKind.SOFT_KEYWORD)
    .add("field", CSharpTokenKind.SOFT_KEYWORD)
    .add("allows", CSharpTokenKind.SOFT_KEYWORD)
    .add("partial", CSharpTokenKind.SOFT_KEYWORD)
    .add("global", CSharpTokenKind.SOFT_KEYWORD)
    .add("from", CSharpTokenKind.SOFT_KEYWORD)
    .add("where", CSharpTokenKind.SOFT_KEYWORD)
    .add("select", CSharpTokenKind.SOFT_KEYWORD)
    .add("orderby", CSharpTokenKind.SOFT_KEYWORD)
    .add("group", CSharpTokenKind.SOFT_KEYWORD)
    .add("into", CSharpTokenKind.SOFT_KEYWORD)
    .add("join", CSharpTokenKind.SOFT_KEYWORD)
    .add("let", CSharpTokenKind.SOFT_KEYWORD)
    .add("when", CSharpTokenKind.SOFT_KEYWORD)
    .add("with", CSharpTokenKind.SOFT_KEYWORD)
    .add("and", CSharpTokenKind.SOFT_KEYWORD)
    .add("or", CSharpTokenKind.SOFT_KEYWORD)
    .add("not", CSharpTokenKind.SOFT_KEYWORD)
    .add("nameof", CSharpTokenKind.SOFT_KEYWORD)
    .add("bool", CSharpTokenKind.TYPE_KEYWORD)
    .add("byte", CSharpTokenKind.TYPE_KEYWORD)
    .add("sbyte", CSharpTokenKind.TYPE_KEYWORD)
    .add("char", CSharpTokenKind.TYPE_KEYWORD)
    .add("short", CSharpTokenKind.TYPE_KEYWORD)
    .add("ushort", CSharpTokenKind.TYPE_KEYWORD)
    .add("int", CSharpTokenKind.TYPE_KEYWORD)
    .add("uint", CSharpTokenKind.TYPE_KEYWORD)
    .add("long", CSharpTokenKind.TYPE_KEYWORD)
    .add("ulong", CSharpTokenKind.TYPE_KEYWORD)
    .add("float", CSharpTokenKind.TYPE_KEYWORD)
    .add("double", CSharpTokenKind.TYPE_KEYWORD)
    .add("decimal", CSharpTokenKind.TYPE_KEYWORD)
    .add("string", CSharpTokenKind.TYPE_KEYWORD)
    .add("object", CSharpTokenKind.TYPE_KEYWORD)
    .add("void", CSharpTokenKind.TYPE_KEYWORD)
    .add("nint", CSharpTokenKind.TYPE_KEYWORD)
    .add("nuint", CSharpTokenKind.TYPE_KEYWORD)
    .add("abstract", CSharpTokenKind.KEYWORD)
    .add("as", CSharpTokenKind.KEYWORD)
    .add("base", CSharpTokenKind.KEYWORD)
    .add("class", CSharpTokenKind.KEYWORD)
    .add("const", CSharpTokenKind.KEYWORD)
    .add("delegate", CSharpTokenKind.KEYWORD)
    .add("enum", CSharpTokenKind.KEYWORD)
    .add("event", CSharpTokenKind.KEYWORD)
    .add("explicit", CSharpTokenKind.KEYWORD)
    .add("extern", CSharpTokenKind.KEYWORD)
    .add("false", CSharpTokenKind.KEYWORD)
    .add("implicit", CSharpTokenKind.KEYWORD)
    .add("in", CSharpTokenKind.KEYWORD)
    .add("interface", CSharpTokenKind.KEYWORD)
    .add("internal", CSharpTokenKind.KEYWORD)
    .add("is", CSharpTokenKind.KEYWORD)
    .add("lock", CSharpTokenKind.KEYWORD)
    .add("namespace", CSharpTokenKind.KEYWORD)
    .add("new", CSharpTokenKind.KEYWORD)
    .add("null", CSharpTokenKind.KEYWORD)
    .add("operator", CSharpTokenKind.KEYWORD)
    .add("out", CSharpTokenKind.KEYWORD)
    .add("override", CSharpTokenKind.KEYWORD)
    .add("params", CSharpTokenKind.KEYWORD)
    .add("private", CSharpTokenKind.KEYWORD)
    .add("protected", CSharpTokenKind.KEYWORD)
    .add("public", CSharpTokenKind.KEYWORD)
    .add("readonly", CSharpTokenKind.KEYWORD)
    .add("ref", CSharpTokenKind.KEYWORD)
    .add("sealed", CSharpTokenKind.KEYWORD)
    .add("sizeof", CSharpTokenKind.KEYWORD)
    .add("static", CSharpTokenKind.KEYWORD)
    .add("struct", CSharpTokenKind.KEYWORD)
    .add("this", CSharpTokenKind.KEYWORD)
    .add("true", CSharpTokenKind.KEYWORD)
    .add("typeof", CSharpTokenKind.KEYWORD)
    .add("unsafe", CSharpTokenKind.KEYWORD)
    .add("using", CSharpTokenKind.KEYWORD)
    .add("virtual", CSharpTokenKind.KEYWORD)
    .add("volatile", CSharpTokenKind.KEYWORD)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_CODE: Int = 1

// Contiguous route IDs 0..29 for JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_NL: Int = 1
private const val R_PP_HASH: Int = 2
private const val R_DOLLAR: Int = 3
private const val R_AT: Int = 4
private const val R_DQUOTE: Int = 5
private const val R_SQUOTE: Int = 6
private const val R_IDENT: Int = 7
private const val R_NUM: Int = 8
private const val R_SLASH: Int = 9
private const val R_LPAREN: Int = 10
private const val R_RPAREN: Int = 11
private const val R_LBRACKET: Int = 12
private const val R_RBRACKET: Int = 13
private const val R_LBRACE: Int = 14
private const val R_RBRACE: Int = 15
private const val R_SEMI: Int = 16
private const val R_COMMA: Int = 17
private const val R_TILDE: Int = 18
private const val R_COLON: Int = 19
private const val R_DOT: Int = 20
private const val R_QUESTION: Int = 21
private const val R_EQ: Int = 22
private const val R_LT: Int = 23
private const val R_GT: Int = 24
private const val R_AMP_PIPE: Int = 25
private const val R_PLUS_MINUS: Int = 26
private const val R_OP_ASSIGN: Int = 27
private const val R_NON_ASCII: Int = 28
private const val R_INVALID: Int = 29

private fun LexRouteTableBuilder.ContextBuilder.addCommonCsRoutes(hashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C", R_WS)
    route("\n\r", R_NL)
    route('#', hashRoute)
    route('$', R_DOLLAR)
    route('@', R_AT)
    route('"', R_DQUOTE)
    route('\'', R_SQUOTE)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route('_', R_IDENT)
    route('0'..'9', R_NUM)
    route('/', R_SLASH)
    route('(', R_LPAREN)
    route(')', R_RPAREN)
    route('[', R_LBRACKET)
    route(']', R_RBRACKET)
    route('{', R_LBRACE)
    route('}', R_RBRACE)
    route(';', R_SEMI)
    route(',', R_COMMA)
    route('~', R_TILDE)
    route(':', R_COLON)
    route('.', R_DOT)
    route('?', R_QUESTION)
    route('=', R_EQ)
    route('<', R_LT)
    route('>', R_GT)
    route("&|", R_AMP_PIPE)
    route("+-", R_PLUS_MINUS)
    route("!*^%", R_OP_ASSIGN)
}

private val CS_ROUTES: LexRouteTable = LexRouteTableBuilder(2)
    .context(CTX_LINE_START) { addCommonCsRoutes(R_PP_HASH) }
    .context(CTX_CODE) { addCommonCsRoutes(R_INVALID) }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class CSharpLexer(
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
        tokenizeRangeInto(0, len, 0, cap)
        appendOutToken(CSharpTokenKind.EOF, len, len, 0)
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
        var quoteCount = (initialState?.modeStackHash ?: 0L).toInt()
        var delim = initialState?.delimiter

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
            val st = tokenizeSingleLine(range.start, range.end, lineIdx, mode, quoteCount, delim)
            mode = st.primaryMode
            quoteCount = st.modeStackHash.toInt()
            delim = st.delimiter
        }
        return AstLineLexResult(
            tokens = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount),
            endState = AstLineLexState(clampedEnd, quoteCount.toLong(), mode, delim)
        )
    }

    private fun tokenizeSingleLine(
        start: Int,
        end: Int,
        lineIndex: Int,
        startMode: Int,
        startQuotes: Int,
        startDelim: String?
    ): AstLineLexState {
        val src = text
        var p = start
        var mode = startMode
        var quoteCount = startQuotes
        var delim = startDelim

        if (mode == MODE_BLOCK_COMMENT) {
            val cStart = p
            var closed = false
            while (p < end) {
                if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                p++
            }
            appendOutToken(CSharpTokenKind.COMMENT, cStart, p, 0)
            if (closed) mode = MODE_NORMAL else return AstLineLexState(lineIndex, 0L, MODE_BLOCK_COMMENT)
        }
        if (mode == MODE_RAW_STRING && quoteCount >= 3) {
            val rStart = p
            val closeQuotes = "\"".repeat(quoteCount)
            var closed = false
            while (p < end) {
                if (p + quoteCount <= end && src.regionMatches(p, closeQuotes, 0, quoteCount)) {
                    p += quoteCount; closed = true; break
                }
                p++
            }
            appendOutToken(CSharpTokenKind.RAW_STRING, rStart, p, CSharpTokenKind.FLAG_RAW_STRING)
            if (closed) { mode = MODE_NORMAL; quoteCount = 0; delim = null }
            else return AstLineLexState(lineIndex, quoteCount.toLong(), MODE_RAW_STRING, delim)
        }

        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        if (p < end && src[p] == '#') {
            appendOutToken(CSharpTokenKind.PREPROCESSOR_DIRECTIVE, p, end, CSharpTokenKind.FLAG_PREPROCESSOR_LINE)
            return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
        }

        val clsTbl = CS_CHAR_CLASSES.raw()
        val routes = CS_ROUTES.raw()
        val fallback = CS_ROUTES.rawNonLatin1()
        val dfa = CS_KW_DFA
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
                    appendOutToken(CSharpTokenKind.WHITESPACE, wsStart, p, 0)
                }
                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        val isDoc = p + 2 < end && src[p + 2] == '/' && !(p + 3 < end && src[p + 3] == '/')
                        appendOutToken(if (isDoc) CSharpTokenKind.DOC_COMMENT else CSharpTokenKind.COMMENT, p, end, 0)
                        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
                    } else if (p + 1 < end && src[p + 1] == '*') {
                        val cStart = p
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        p += 2
                        var closed = false
                        while (p < end) {
                            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                            p++
                        }
                        appendOutToken(if (isDoc) CSharpTokenKind.DOC_COMMENT else CSharpTokenKind.COMMENT, cStart, p, 0)
                        if (!closed) return AstLineLexState(lineIndex, 0L, MODE_BLOCK_COMMENT)
                    } else {
                        val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                        appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0)
                        p = q
                    }
                }
                R_DOLLAR, R_DQUOTE -> {
                    val rawHeader = detectRawHeader(src, p, end)
                    if (rawHeader != null) {
                        val rStart = p
                        val dollars = rawHeader ushr 16
                        val quotes = rawHeader and 0xFFFF
                        p += dollars + quotes
                        val closeQuotes = "\"".repeat(quotes)
                        var closed = false
                        while (p < end) {
                            if (p + quotes <= end && src.regionMatches(p, closeQuotes, 0, quotes)) {
                                p += quotes; closed = true; break
                            }
                            p++
                        }
                        appendOutToken(CSharpTokenKind.RAW_STRING, rStart, p, CSharpTokenKind.FLAG_RAW_STRING)
                        if (!closed) return AstLineLexState(lineIndex, quotes.toLong(), MODE_RAW_STRING, closeQuotes)
                    } else if (route == R_DOLLAR) {
                        p = handleDollarSlow(src, p, end)
                    } else {
                        val packed = scanRegularQuotedEnd(src, p, end, '"')
                        val q = (packed ushr 32).toInt()
                        appendOutToken(CSharpTokenKind.STRING, p, q, 0)
                        p = q
                    }
                }
                R_AT -> p = handleAtSlow(src, p, end, clsTbl)
                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and CS_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    appendOutToken(if (acc >= 0) acc else CSharpTokenKind.IDENTIFIER, p, q, 0)
                    p = q
                }
                else -> p = emitSingleLineToken(src, p, end, route, clsTbl)
            }
        }
        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
    }

    private fun tokenizeRangeInto(
        startOffset: Int,
        endOffset: Int,
        lineIndex: Int,
        initialCap: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = CS_CHAR_CLASSES.raw()
        val routes = CS_ROUTES.raw()
        val fallback = CS_ROUTES.rawNonLatin1()
        val dfa = CS_KW_DFA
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
            var nextCtx = CTX_CODE

            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and CS_MASK_WS) != 0) q++
                    p = q
                    continue
                }

                R_NL -> {
                    p = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                    ctx = CTX_LINE_START
                    continue
                }

                R_PP_HASH -> {
                    outCount = count
                    p = handlePreprocessorSlow(src, p, end)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    ctx = CTX_LINE_START
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_DOLLAR -> {
                    outCount = count
                    p = handleDollarSlow(src, p, end)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    ctx = CTX_CODE
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_AT -> {
                    outCount = count
                    p = handleAtSlow(src, p, end, clsTbl)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    ctx = CTX_CODE
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_DQUOTE -> {
                    if (p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                        outCount = count
                        p = handleRawStringSlow(src, p, end)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        ctx = CTX_CODE
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                    val packed = scanRegularQuotedEnd(src, p, end, '"')
                    tokKind = CSharpTokenKind.STRING
                    tokEnd = (packed ushr 32).toInt()
                    if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "CS_UNTERMINATED_STRING", "Unterminated string literal")
                }

                R_SQUOTE -> {
                    val packed = scanRegularQuotedEnd(src, p, end, '\'')
                    tokKind = CSharpTokenKind.CHAR_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "CS_UNTERMINATED_CHAR", "Unterminated character literal")
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and CS_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else CSharpTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and CS_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = CSharpTokenKind.NUMBER
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && src[p + 2] == '/' && !(p + 3 < end && src[p + 3] == '/')
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = if (isDoc) CSharpTokenKind.DOC_COMMENT else CSharpTokenKind.COMMENT
                        tokEnd = q
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        val packed = scanBlockCommentEnd(src, p + 2, end)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = if (isDoc) CSharpTokenKind.DOC_COMMENT else CSharpTokenKind.COMMENT
                        if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "CS_UNTERMINATED_COMMENT", "Unterminated block comment")
                    } else {
                        tokKind = CSharpTokenKind.OPERATOR
                        tokEnd = if (n1 == '=') p + 2 else p + 1
                    }
                }

                R_LPAREN -> { tokKind = CSharpTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = CSharpTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = CSharpTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = CSharpTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = CSharpTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = CSharpTokenKind.RBRACE; tokEnd = p + 1 }
                R_SEMI -> { tokKind = CSharpTokenKind.SEMICOLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = CSharpTokenKind.COMMA; tokEnd = p + 1 }
                R_TILDE -> { tokKind = CSharpTokenKind.TILDE; tokEnd = p + 1 }

                R_COLON -> {
                    tokKind = CSharpTokenKind.COLON
                    tokEnd = if (p + 1 < end && src[p + 1] == ':') p + 2 else p + 1
                }

                R_DOT -> {
                    if (p + 1 < end && src[p + 1] == '.') {
                        tokKind = CSharpTokenKind.OPERATOR; tokEnd = p + 2
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = CSharpTokenKind.NUMBER; tokEnd = scanNumberSlow(src, p, end, clsTbl)
                    } else {
                        tokKind = CSharpTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_QUESTION -> {
                    if (p + 1 < end && src[p + 1] == '?') {
                        tokKind = CSharpTokenKind.OPERATOR
                        tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    } else {
                        tokKind = CSharpTokenKind.QUESTION; tokEnd = p + 1
                    }
                }

                R_EQ -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = CSharpTokenKind.LAMBDA_ARROW; tokEnd = p + 2 }
                        '=' -> { tokKind = CSharpTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CSharpTokenKind.ASSIGN; tokEnd = p + 1 }
                    }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '<' -> { tokKind = CSharpTokenKind.OPERATOR; tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 }
                        '=' -> { tokKind = CSharpTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CSharpTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    val n2 = if (p + 2 < end) src[p + 2] else '\u0000'
                    when {
                        n1 == '>' && n2 == '>' -> {
                            tokKind = CSharpTokenKind.OPERATOR
                            tokEnd = if (p + 3 < end && src[p + 3] == '=') p + 4 else p + 3
                        }
                        n1 == '>' && n2 == '=' -> { tokKind = CSharpTokenKind.OPERATOR; tokEnd = p + 3 }
                        n1 == '>' -> { tokKind = CSharpTokenKind.RSHIFT; tokEnd = p + 2 }
                        n1 == '=' -> { tokKind = CSharpTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CSharpTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_AMP_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CSharpTokenKind.OPERATOR
                    tokEnd = if (n1 == src[p] || n1 == '=') p + 2 else p + 1
                }

                R_PLUS_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CSharpTokenKind.OPERATOR
                    tokEnd = if (n1 == src[p] || n1 == '=' || (src[p] == '-' && n1 == '>')) p + 2 else p + 1
                }

                R_OP_ASSIGN -> {
                    tokKind = CSharpTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = CSharpTokenKind.IDENTIFIER; tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = CSharpTokenKind.INVALID; tokEnd = p + 1
                        addDiagnostic(tokStart, tokEnd, "CS_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = CSharpTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "CS_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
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
            flags[count] = 0
            count++
            p = tokEnd
            ctx = nextCtx
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
    }

    private fun emitSingleLineToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray): Int {
        return when (route) {
            R_SQUOTE -> { val q = (scanRegularQuotedEnd(src, p, end, '\'') ushr 32).toInt(); appendOutToken(CSharpTokenKind.CHAR_LITERAL, p, q, 0); q }
            R_NUM -> { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(CSharpTokenKind.NUMBER, p, q, 0); q }
            R_LPAREN -> { appendOutToken(CSharpTokenKind.LPAREN, p, p + 1, 0); p + 1 }
            R_RPAREN -> { appendOutToken(CSharpTokenKind.RPAREN, p, p + 1, 0); p + 1 }
            R_LBRACKET -> { appendOutToken(CSharpTokenKind.LBRACKET, p, p + 1, 0); p + 1 }
            R_RBRACKET -> { appendOutToken(CSharpTokenKind.RBRACKET, p, p + 1, 0); p + 1 }
            R_LBRACE -> { appendOutToken(CSharpTokenKind.LBRACE, p, p + 1, 0); p + 1 }
            R_RBRACE -> { appendOutToken(CSharpTokenKind.RBRACE, p, p + 1, 0); p + 1 }
            R_SEMI -> { appendOutToken(CSharpTokenKind.SEMICOLON, p, p + 1, 0); p + 1 }
            R_COMMA -> { appendOutToken(CSharpTokenKind.COMMA, p, p + 1, 0); p + 1 }
            R_TILDE -> { appendOutToken(CSharpTokenKind.TILDE, p, p + 1, 0); p + 1 }
            R_COLON -> { val q = if (p + 1 < end && src[p + 1] == ':') p + 2 else p + 1; appendOutToken(CSharpTokenKind.COLON, p, q, 0); q }
            R_DOT -> {
                if (p + 1 < end && src[p + 1] == '.') { appendOutToken(CSharpTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else if (p + 1 < end && src[p + 1] in '0'..'9') { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(CSharpTokenKind.NUMBER, p, q, 0); q }
                else { appendOutToken(CSharpTokenKind.DOT, p, p + 1, 0); p + 1 }
            }
            R_QUESTION -> {
                if (p + 1 < end && src[p + 1] == '?') { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0); q }
                else { appendOutToken(CSharpTokenKind.QUESTION, p, p + 1, 0); p + 1 }
            }
            R_EQ -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(CSharpTokenKind.LAMBDA_ARROW, p, p + 2, 0); p + 2 }
                else if (n1 == '=') { appendOutToken(CSharpTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(CSharpTokenKind.ASSIGN, p, p + 1, 0); p + 1 }
            }
            R_LT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '<') { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0); q }
                else if (n1 == '=') { appendOutToken(CSharpTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(CSharpTokenKind.LT, p, p + 1, 0); p + 1 }
            }
            R_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>' && p + 2 < end && src[p + 2] != '=') { appendOutToken(CSharpTokenKind.RSHIFT, p, p + 2, 0); p + 2 }
                else if (n1 == '=' || n1 == '>') { appendOutToken(CSharpTokenKind.OPERATOR, p, p + 2, 0); p + 2 }
                else { appendOutToken(CSharpTokenKind.GT, p, p + 1, 0); p + 1 }
            }
            R_AMP_PIPE -> { val q = if (p + 1 < end && (src[p + 1] == src[p] || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0); q }
            R_PLUS_MINUS -> { val q = if (p + 1 < end && (src[p + 1] == src[p] || src[p + 1] == '=' || (src[p] == '-' && src[p + 1] == '>'))) p + 2 else p + 1; appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0); q }
            R_OP_ASSIGN -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(CSharpTokenKind.OPERATOR, p, q, 0); q }
            R_NON_ASCII -> {
                if (src[p].isLetter()) { val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl); appendOutToken(CSharpTokenKind.IDENTIFIER, p, q, 0); q }
                else { appendOutToken(CSharpTokenKind.INVALID, p, p + 1, 0); p + 1 }
            }
            else -> { appendOutToken(CSharpTokenKind.INVALID, p, p + 1, 0); p + 1 }
        }
    }

    private fun handlePreprocessorSlow(src: String, start: Int, end: Int): Int {
        var p = start + 1
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        val clsTbl = CS_CHAR_CLASSES.raw()
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CS_MASK_IDENT_PART) != 0) p++
        appendOutToken(CSharpTokenKind.PREPROCESSOR_DIRECTIVE, start, p, CSharpTokenKind.FLAG_PREPROCESSOR_LINE)

        val restStart = p
        var restEnd = p
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') {
                p += if (ch == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                break
            }
            if (ch == '/' && p + 1 < end && src[p + 1] == '/') break
            p++
            restEnd = p
        }
        var trimmedStart = restStart
        while (trimmedStart < restEnd && (src[trimmedStart] == ' ' || src[trimmedStart] == '\t')) trimmedStart++
        if (restEnd > trimmedStart) {
            appendOutToken(CSharpTokenKind.IDENTIFIER, trimmedStart, restEnd, CSharpTokenKind.FLAG_PREPROCESSOR_LINE)
        }
        appendOutToken(CSharpTokenKind.NEWLINE, p, p, CSharpTokenKind.FLAG_PREPROCESSOR_LINE)
        return p
    }

    private fun detectRawHeader(src: String, start: Int, end: Int): Int? {
        var idx = start
        var dollars = 0
        while (idx < end && src[idx] == '$') { dollars++; idx++ }
        var quotes = 0
        while (idx < end && src[idx] == '"') { quotes++; idx++ }
        if (quotes >= 3) return (dollars shl 16) or (quotes and 0xFFFF)
        return null
    }

    private fun handleRawStringSlow(src: String, start: Int, end: Int): Int {
        val header = detectRawHeader(src, start, end) ?: return start + 1
        return scanRawStringWithHeader(src, start, end, header ushr 16, header and 0xFFFF)
    }

    private fun handleDollarSlow(src: String, start: Int, end: Int): Int {
        val header = detectRawHeader(src, start, end)
        if (header != null) {
            return scanRawStringWithHeader(src, start, end, header ushr 16, header and 0xFFFF)
        }
        if (start + 1 < end && src[start + 1] == '"') {
            return scanInterpolatedString(src, start, end, isVerbatim = false, prefixLen = 1)
        }
        if (start + 2 < end && src[start + 1] == '@' && src[start + 2] == '"') {
            return scanInterpolatedString(src, start, end, isVerbatim = true, prefixLen = 2)
        }
        appendOutToken(CSharpTokenKind.INVALID, start, start + 1, 0)
        if (!lineMode) addDiagnostic(start, start + 1, "CS_UNEXPECTED_CHAR", "Unexpected character '$'")
        return start + 1
    }

    private fun handleAtSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        if (start + 1 < end && src[start + 1] == '$' && start + 2 < end && src[start + 2] == '"') {
            return scanInterpolatedString(src, start, end, isVerbatim = true, prefixLen = 2)
        }
        if (start + 1 < end && src[start + 1] == '"') {
            var p = start + 2
            var closed = false
            while (p < end) {
                if (src[p] == '"') {
                    if (p + 1 < end && src[p + 1] == '"') { p += 2; continue }
                    p++; closed = true; break
                }
                p++
            }
            appendOutToken(CSharpTokenKind.STRING, start, p, CSharpTokenKind.FLAG_VERBATIM_STRING)
            if (!closed && !lineMode) addDiagnostic(start, p, "CS_UNTERMINATED_VERBATIM_STRING", "Unterminated verbatim string literal")
            return p
        }
        if (start + 1 < end) {
            val c1 = src[start + 1]
            if ((c1.code < 128 && (clsTbl[c1.code].toInt() and CS_MASK_IDENT_START) != 0) || (c1.code >= 128 && c1.isLetter())) {
                val q = scanNonAsciiIdentTail(src, start + 2, end, clsTbl)
                appendOutToken(CSharpTokenKind.IDENTIFIER, start, q, 0)
                return q
            }
        }
        appendOutToken(CSharpTokenKind.INVALID, start, start + 1, 0)
        return start + 1
    }

    private fun scanRawStringWithHeader(src: String, start: Int, end: Int, dollarCount: Int, quoteCount: Int): Int {
        var p = start + dollarCount + quoteCount
        val flags = CSharpTokenKind.FLAG_RAW_STRING or (if (dollarCount > 0) CSharpTokenKind.FLAG_INTERPOLATED else 0)
        val closeQuotes = "\"".repeat(quoteCount)

        if (dollarCount == 0) {
            var closed = false
            while (p < end) {
                if (p + quoteCount <= end && src.regionMatches(p, closeQuotes, 0, quoteCount)) {
                    p += quoteCount; closed = true; break
                }
                p++
            }
            appendOutToken(CSharpTokenKind.RAW_STRING, start, p, flags)
            if (!closed && !lineMode) addDiagnostic(start, p, "CS_UNTERMINATED_RAW_STRING", "Unterminated raw string literal")
            return p
        }

        appendOutToken(CSharpTokenKind.INTERP_START, start, p, flags)
        var segStart = p
        var closed = false
        while (p < end) {
            if (p + quoteCount <= end && src.regionMatches(p, closeQuotes, 0, quoteCount)) {
                if (p > segStart) appendOutToken(CSharpTokenKind.RAW_STRING, segStart, p, flags)
                appendOutToken(CSharpTokenKind.INTERP_END, p, p + quoteCount, flags)
                p += quoteCount; closed = true; break
            }
            if (src[p] == '{') {
                var openCount = 0
                while (p + openCount < end && src[p + openCount] == '{') openCount++
                if (openCount >= dollarCount) {
                    val litBraces = openCount - dollarCount
                    if (litBraces > 0) p += litBraces
                    if (p > segStart) appendOutToken(CSharpTokenKind.RAW_STRING, segStart, p, flags)
                    appendOutToken(CSharpTokenKind.INTERP_EXPR_START, p, p + dollarCount, flags)
                    p = scanRawInterpExpr(src, p + dollarCount, end, dollarCount)
                    segStart = p
                    continue
                } else {
                    p += openCount
                    continue
                }
            }
            p++
        }
        if (!closed) {
            if (p > segStart) appendOutToken(CSharpTokenKind.RAW_STRING, segStart, p, flags)
            if (!lineMode) addDiagnostic(start, p, "CS_UNTERMINATED_RAW_STRING", "Unterminated interpolated raw string literal")
        }
        return p
    }

    private fun scanRawInterpExpr(src: String, start: Int, end: Int, dollarCount: Int): Int {
        var p = start
        var braceDepth = 0
        val closeBraces = "}".repeat(dollarCount)
        val clsTbl = CS_CHAR_CLASSES.raw()
        val routes = CS_ROUTES.raw()
        val fallback = CS_ROUTES.rawNonLatin1()
        while (p < end) {
            val ch = src[p]
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') { p++; continue }
            if (braceDepth == 0 && p + dollarCount <= end && src.regionMatches(p, closeBraces, 0, dollarCount)) {
                appendOutToken(CSharpTokenKind.INTERP_EXPR_END, p, p + dollarCount, 0)
                return p + dollarCount
            }
            if (ch == '{') { braceDepth++; appendOutToken(CSharpTokenKind.LBRACE, p, p + 1, 0); p++; continue }
            if (ch == '}') { if (braceDepth > 0) braceDepth--; appendOutToken(CSharpTokenKind.RBRACE, p, p + 1, 0); p++; continue }
            p = scanAnyExprToken(src, p, end, clsTbl, routes, fallback)
        }
        return p
    }

    private fun scanInterpolatedString(src: String, start: Int, end: Int, isVerbatim: Boolean, prefixLen: Int): Int {
        var p = start + prefixLen + 1
        val flags = CSharpTokenKind.FLAG_INTERPOLATED or (if (isVerbatim) CSharpTokenKind.FLAG_VERBATIM_STRING else 0)
        appendOutToken(CSharpTokenKind.INTERP_START, start, p, flags)
        var segStart = p
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (!isVerbatim && (ch == '\n' || ch == '\r')) break
            if (isVerbatim && ch == '"' && p + 1 < end && src[p + 1] == '"') {
                if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
                appendOutToken(CSharpTokenKind.STRING_ESCAPE, p, p + 2, 0)
                p += 2; segStart = p; continue
            }
            if (!isVerbatim && ch == '\\') {
                if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
                val eStart = p; p += if (p + 1 < end) 2 else 1
                appendOutToken(CSharpTokenKind.STRING_ESCAPE, eStart, p, 0)
                segStart = p; continue
            }
            if (ch == '"') {
                if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
                appendOutToken(CSharpTokenKind.INTERP_END, p, p + 1, flags)
                p++; closed = true; break
            }
            if ((ch == '{' || ch == '}') && p + 1 < end && src[p + 1] == ch) {
                if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
                appendOutToken(CSharpTokenKind.STRING_ESCAPE, p, p + 2, 0)
                p += 2; segStart = p; continue
            }
            if (ch == '{') {
                if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
                appendOutToken(CSharpTokenKind.INTERP_EXPR_START, p, p + 1, flags)
                p = scanInterpolatedExpr(src, p + 1, end, isVerbatim)
                segStart = p; continue
            }
            p++
        }
        if (!closed) {
            if (p > segStart) appendOutToken(CSharpTokenKind.STRING, segStart, p, flags)
            if (!lineMode) addDiagnostic(start, p, "CS_UNTERMINATED_INTERP_STRING", "Unterminated interpolated string literal")
        }
        return p
    }

    private fun scanInterpolatedExpr(src: String, start: Int, end: Int, isVerbatim: Boolean): Int {
        var p = start
        var nesting = 0
        val clsTbl = CS_CHAR_CLASSES.raw()
        val routes = CS_ROUTES.raw()
        val fallback = CS_ROUTES.rawNonLatin1()
        while (p < end) {
            val ch = src[p]
            if (ch == ' ' || ch == '\t' || (isVerbatim && (ch == '\n' || ch == '\r'))) { p++; continue }
            if (!isVerbatim && (ch == '\n' || ch == '\r')) return p
            if (nesting == 0) {
                if (ch == '}') { appendOutToken(CSharpTokenKind.INTERP_EXPR_END, p, p + 1, 0); return p + 1 }
                if (ch == ':') {
                    appendOutToken(CSharpTokenKind.COLON, p, p + 1, 0); p++
                    val fmtStart = p
                    while (p < end && src[p] != '}' && (isVerbatim || (src[p] != '\n' && src[p] != '\r'))) p++
                    if (p > fmtStart) appendOutToken(CSharpTokenKind.INTERP_FORMAT_SPEC, fmtStart, p, 0)
                    if (p < end && src[p] == '}') { appendOutToken(CSharpTokenKind.INTERP_EXPR_END, p, p + 1, 0); p++ }
                    return p
                }
            }
            if (ch == '(' || ch == '[' || ch == '{') nesting++
            else if ((ch == ')' || ch == ']' || ch == '}') && nesting > 0) nesting--
            p = scanAnyExprToken(src, p, end, clsTbl, routes, fallback)
        }
        return p
    }

    private fun scanAnyExprToken(src: String, p: Int, end: Int, clsTbl: ByteArray, routes: ByteArray, fallback: ByteArray): Int {
        val c = src[p].code
        val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
        return when (route) {
            R_DOLLAR -> handleDollarSlow(src, p, end)
            R_AT -> handleAtSlow(src, p, end, clsTbl)
            R_DQUOTE -> {
                if (p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') handleRawStringSlow(src, p, end)
                else { val q = (scanRegularQuotedEnd(src, p, end, '"') ushr 32).toInt(); appendOutToken(CSharpTokenKind.STRING, p, q, 0); q }
            }
            R_IDENT -> {
                var st = CS_KW_DFA.step(KeywordDfa.START, c)
                var q = p + 1
                while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and CS_MASK_IDENT_PART) != 0) {
                    st = CS_KW_DFA.step(st, src[q].code); q++
                }
                if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                    st = KeywordDfa.DEAD; q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                }
                appendOutToken(CS_KW_DFA.acceptOr(st, CSharpTokenKind.IDENTIFIER), p, q, 0); q
            }
            else -> emitSingleLineToken(src, p, end, route, clsTbl)
        }
    }

    private fun scanRegularQuotedEnd(src: String, start: Int, end: Int, quote: Char): Long {
        var p = start + 1
        var closed = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            if (ch == '\\') { p += if (p + 1 < end) 2 else 1; continue }
            if (ch == quote) { p++; closed = 1; break }
            p++
        }
        return (p.toLong() shl 32) or closed.toLong()
    }

    private fun scanBlockCommentEnd(src: String, start: Int, end: Int): Long {
        var p = start
        while (p < end) {
            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') return ((p + 2).toLong() shl 32) or 1L
            p++
        }
        return (p.toLong() shl 32)
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (src[p] == '0' && p + 1 < end) {
            val c1 = src[p + 1]
            if (c1 == 'x' || c1 == 'X') {
                p += 2
                while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and CS_MASK_HEX) != 0) || src[p] == '_')) p++
                while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CS_MASK_IDENT_PART) != 0) p++
                return p
            }
            if (c1 == 'b' || c1 == 'B') {
                p += 2
                while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CS_MASK_IDENT_PART) != 0) p++
                return p
            }
        }
        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        if (p < end && src[p] == '.' && !(p + 1 < end && src[p + 1] == '.')) {
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CS_MASK_IDENT_PART) != 0) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and CS_MASK_IDENT_PART) != 0) q++ else break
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
