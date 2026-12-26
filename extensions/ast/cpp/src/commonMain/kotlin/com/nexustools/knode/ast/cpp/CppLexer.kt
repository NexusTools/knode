package com.nexustools.knode.ast.cpp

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

private const val CPP_MASK_IDENT_START: Int = 1
private const val CPP_MASK_IDENT_PART: Int = 2
private const val CPP_MASK_HEX: Int = 4
private const val CPP_MASK_WS: Int = 8
private const val CPP_MASK_NUM_SPECIAL: Int = 16

private val CPP_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(CPP_MASK_IDENT_START or CPP_MASK_IDENT_PART, 'a'..'z')
    .add(CPP_MASK_IDENT_START or CPP_MASK_IDENT_PART, 'A'..'Z')
    .add(CPP_MASK_IDENT_START or CPP_MASK_IDENT_PART, "_$")
    .add(CPP_MASK_IDENT_PART, '0'..'9')
    .add(CPP_MASK_HEX, '0'..'9')
    .add(CPP_MASK_HEX, 'a'..'f')
    .add(CPP_MASK_HEX, 'A'..'F')
    .add(CPP_MASK_WS, " \t\u000B\u000C")
    .add(CPP_MASK_NUM_SPECIAL, ".eEpP'xXbBuUlLfF")
    .build()

private val CPP_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("if", CppTokenKind.CONTROL_KEYWORD)
    .add("else", CppTokenKind.CONTROL_KEYWORD)
    .add("for", CppTokenKind.CONTROL_KEYWORD)
    .add("while", CppTokenKind.CONTROL_KEYWORD)
    .add("do", CppTokenKind.CONTROL_KEYWORD)
    .add("switch", CppTokenKind.CONTROL_KEYWORD)
    .add("case", CppTokenKind.CONTROL_KEYWORD)
    .add("default", CppTokenKind.CONTROL_KEYWORD)
    .add("break", CppTokenKind.CONTROL_KEYWORD)
    .add("continue", CppTokenKind.CONTROL_KEYWORD)
    .add("return", CppTokenKind.CONTROL_KEYWORD)
    .add("goto", CppTokenKind.CONTROL_KEYWORD)
    .add("try", CppTokenKind.CONTROL_KEYWORD)
    .add("catch", CppTokenKind.CONTROL_KEYWORD)
    .add("throw", CppTokenKind.CONTROL_KEYWORD)
    .add("co_await", CppTokenKind.CONTROL_KEYWORD)
    .add("co_return", CppTokenKind.CONTROL_KEYWORD)
    .add("co_yield", CppTokenKind.CONTROL_KEYWORD)
    .add("module", CppTokenKind.SOFT_KEYWORD)
    .add("import", CppTokenKind.SOFT_KEYWORD)
    .add("override", CppTokenKind.SOFT_KEYWORD)
    .add("final", CppTokenKind.SOFT_KEYWORD)
    .add("void", CppTokenKind.TYPE_KEYWORD)
    .add("bool", CppTokenKind.TYPE_KEYWORD)
    .add("char", CppTokenKind.TYPE_KEYWORD)
    .add("char8_t", CppTokenKind.TYPE_KEYWORD)
    .add("char16_t", CppTokenKind.TYPE_KEYWORD)
    .add("char32_t", CppTokenKind.TYPE_KEYWORD)
    .add("wchar_t", CppTokenKind.TYPE_KEYWORD)
    .add("short", CppTokenKind.TYPE_KEYWORD)
    .add("int", CppTokenKind.TYPE_KEYWORD)
    .add("long", CppTokenKind.TYPE_KEYWORD)
    .add("float", CppTokenKind.TYPE_KEYWORD)
    .add("double", CppTokenKind.TYPE_KEYWORD)
    .add("signed", CppTokenKind.TYPE_KEYWORD)
    .add("unsigned", CppTokenKind.TYPE_KEYWORD)
    .add("auto", CppTokenKind.TYPE_KEYWORD)
    .add("alignas", CppTokenKind.KEYWORD)
    .add("alignof", CppTokenKind.KEYWORD)
    .add("asm", CppTokenKind.KEYWORD)
    .add("class", CppTokenKind.KEYWORD)
    .add("concept", CppTokenKind.KEYWORD)
    .add("const", CppTokenKind.KEYWORD)
    .add("consteval", CppTokenKind.KEYWORD)
    .add("constexpr", CppTokenKind.KEYWORD)
    .add("constinit", CppTokenKind.KEYWORD)
    .add("const_cast", CppTokenKind.KEYWORD)
    .add("decltype", CppTokenKind.KEYWORD)
    .add("delete", CppTokenKind.KEYWORD)
    .add("dynamic_cast", CppTokenKind.KEYWORD)
    .add("enum", CppTokenKind.KEYWORD)
    .add("explicit", CppTokenKind.KEYWORD)
    .add("export", CppTokenKind.KEYWORD)
    .add("extern", CppTokenKind.KEYWORD)
    .add("false", CppTokenKind.KEYWORD)
    .add("friend", CppTokenKind.KEYWORD)
    .add("inline", CppTokenKind.KEYWORD)
    .add("mutable", CppTokenKind.KEYWORD)
    .add("namespace", CppTokenKind.KEYWORD)
    .add("new", CppTokenKind.KEYWORD)
    .add("noexcept", CppTokenKind.KEYWORD)
    .add("nullptr", CppTokenKind.KEYWORD)
    .add("operator", CppTokenKind.KEYWORD)
    .add("private", CppTokenKind.KEYWORD)
    .add("protected", CppTokenKind.KEYWORD)
    .add("public", CppTokenKind.KEYWORD)
    .add("register", CppTokenKind.KEYWORD)
    .add("reinterpret_cast", CppTokenKind.KEYWORD)
    .add("requires", CppTokenKind.KEYWORD)
    .add("sizeof", CppTokenKind.KEYWORD)
    .add("static", CppTokenKind.KEYWORD)
    .add("static_assert", CppTokenKind.KEYWORD)
    .add("static_cast", CppTokenKind.KEYWORD)
    .add("struct", CppTokenKind.KEYWORD)
    .add("template", CppTokenKind.KEYWORD)
    .add("this", CppTokenKind.KEYWORD)
    .add("thread_local", CppTokenKind.KEYWORD)
    .add("true", CppTokenKind.KEYWORD)
    .add("typedef", CppTokenKind.KEYWORD)
    .add("typeid", CppTokenKind.KEYWORD)
    .add("typename", CppTokenKind.KEYWORD)
    .add("union", CppTokenKind.KEYWORD)
    .add("using", CppTokenKind.KEYWORD)
    .add("virtual", CppTokenKind.KEYWORD)
    .add("volatile", CppTokenKind.KEYWORD)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_CODE: Int = 1

// Contiguous route IDs 0..31 for JVM tableswitch compilation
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
private const val R_TILDE: Int = 18
private const val R_COLON: Int = 19
private const val R_DOT: Int = 20
private const val R_MINUS: Int = 21
private const val R_PLUS: Int = 22
private const val R_STAR: Int = 23
private const val R_AMP: Int = 24
private const val R_EQ: Int = 25
private const val R_LT: Int = 26
private const val R_GT: Int = 27
private const val R_PERCENT: Int = 28
private const val R_OP_ASSIGN: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31

private fun LexRouteTableBuilder.ContextBuilder.addCommonCppRoutes(hashRoute: Int) {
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
    route('~', R_TILDE)
    route(':', R_COLON)
    route('.', R_DOT)
    route('-', R_MINUS)
    route('+', R_PLUS)
    route('*', R_STAR)
    route('&', R_AMP)
    route('=', R_EQ)
    route('<', R_LT)
    route('>', R_GT)
    route('%', R_PERCENT)
    route("|!^", R_OP_ASSIGN)
}

private val CPP_ROUTES: LexRouteTable = LexRouteTableBuilder(2)
    .context(CTX_LINE_START) { addCommonCppRoutes(R_PP_HASH) }
    .context(CTX_CODE) { addCommonCppRoutes(R_HASH_OP) }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class CppLexer(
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
        appendOutToken(CppTokenKind.EOF, len, len, 0)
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
        var rawDelim = initialState?.delimiter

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
            val state = tokenizeSingleLine(range.start, range.end, lineIdx, mode, rawDelim)
            mode = state.primaryMode
            rawDelim = state.delimiter
        }
        return AstLineLexResult(
            tokens = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, outCount),
            endState = AstLineLexState(clampedEnd, (rawDelim?.hashCode() ?: 0).toLong(), mode, rawDelim)
        )
    }

    private fun tokenizeSingleLine(start: Int, end: Int, lineIndex: Int, startMode: Int, startDelim: String?): AstLineLexState {
        val src = text
        var p = start
        var mode = startMode
        var rawDelim = startDelim

        if (mode == MODE_BLOCK_COMMENT) {
            val cStart = p
            var closed = false
            while (p < end) {
                if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                p++
            }
            appendOutToken(CppTokenKind.COMMENT, cStart, p, 0)
            if (closed) mode = MODE_NORMAL else return AstLineLexState(lineIndex, 0L, MODE_BLOCK_COMMENT)
        }
        if (mode == MODE_RAW_STRING && rawDelim != null) {
            val rStart = p
            val closeSeq = ")$rawDelim\""
            var closed = false
            while (p < end) {
                if (p + closeSeq.length <= end && src.regionMatches(p, closeSeq, 0, closeSeq.length)) {
                    p += closeSeq.length; closed = true; break
                }
                p++
            }
            appendOutToken(CppTokenKind.RAW_STRING, rStart, p, CppTokenKind.FLAG_RAW_STRING)
            if (closed) { mode = MODE_NORMAL; rawDelim = null }
            else return AstLineLexState(lineIndex, rawDelim.hashCode().toLong(), MODE_RAW_STRING, rawDelim)
        }
        if (mode == MODE_PREPROCESSOR_CONT) {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val tokEnd = if (hasCont) end - 1 else end
            if (tokEnd > p) appendOutToken(CppTokenKind.PREPROCESSOR_DIRECTIVE, p, tokEnd, CppTokenKind.FLAG_MULTILINE_MACRO)
            return AstLineLexState(lineIndex, 0L, if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL)
        }

        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        if (p < end && (src[p] == '#' || (src[p] == '%' && p + 1 < end && src[p + 1] == ':'))) {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val ppEnd = if (hasCont) end - 1 else end
            appendOutToken(CppTokenKind.PREPROCESSOR_DIRECTIVE, p, ppEnd, CppTokenKind.FLAG_PREPROCESSOR_LINE)
            return AstLineLexState(lineIndex, 0L, if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL)
        }

        val clsTbl = CPP_CHAR_CLASSES.raw()
        val routes = CPP_ROUTES.raw()
        val fallback = CPP_ROUTES.rawNonLatin1()
        val dfa = CPP_KW_DFA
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
                    appendOutToken(CppTokenKind.WHITESPACE, wsStart, p, 0)
                }
                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        appendOutToken(CppTokenKind.COMMENT, p, end, 0)
                        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
                    } else if (p + 1 < end && src[p + 1] == '*') {
                        val cStart = p
                        val isDoc = p + 2 < end && src[p + 2] == '*'
                        p += 2
                        var closed = false
                        while (p < end) {
                            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') { p += 2; closed = true; break }
                            p++
                        }
                        appendOutToken(if (isDoc) CppTokenKind.DOC_COMMENT else CppTokenKind.COMMENT, cStart, p, 0)
                        if (!closed) return AstLineLexState(lineIndex, 0L, MODE_BLOCK_COMMENT)
                    } else {
                        val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                        appendOutToken(CppTokenKind.OPERATOR, p, q, 0)
                        p = q
                    }
                }
                R_IDENT -> {
                    val rawPrefix = detectRawStringPrefixLen(src, p, end)
                    if (rawPrefix >= 0) {
                        val rStart = p
                        p += rawPrefix + 2
                        val dStart = p
                        while (p < end && src[p] != '(' && p - dStart <= 16) p++
                        if (p < end && src[p] == '(') {
                            val delim = src.substring(dStart, p)
                            p++
                            val closeSeq = ")$delim\""
                            var closed = false
                            while (p < end) {
                                if (p + closeSeq.length <= end && src.regionMatches(p, closeSeq, 0, closeSeq.length)) {
                                    p += closeSeq.length; closed = true; break
                                }
                                p++
                            }
                            appendOutToken(CppTokenKind.RAW_STRING, rStart, p, CppTokenKind.FLAG_RAW_STRING)
                            if (!closed) return AstLineLexState(lineIndex, delim.hashCode().toLong(), MODE_RAW_STRING, delim)
                            continue
                        } else {
                            p = rStart
                        }
                    }
                    if (isPrefixedLiteralStart(src, p, end)) {
                        p = handlePrefixedLiteralSlow(src, p, end, 0)
                    } else {
                        var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                        var q = p + 1
                        while (q < end) {
                            val ch = src[q].code
                            if (ch >= 128 || (clsTbl[ch].toInt() and CPP_MASK_IDENT_PART) == 0) break
                            st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                            q++
                        }
                        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                            st = KeywordDfa.DEAD
                            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                        }
                        val acc = dfaAccept[st]
                        appendOutToken(if (acc >= 0) acc else CppTokenKind.IDENTIFIER, p, q, 0)
                        p = q
                    }
                }
                else -> p = emitSingleCodeToken(src, p, end, route, clsTbl, 0)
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
        val clsTbl = CPP_CHAR_CLASSES.raw()
        val routes = CPP_ROUTES.raw()
        val fallback = CPP_ROUTES.rawNonLatin1()
        val dfa = CPP_KW_DFA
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
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and CPP_MASK_WS) != 0) q++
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
                    tokKind = CppTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "CPP_UNEXPECTED_CHAR", "Unexpected character '\\'")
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
                    tokKind = CppTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '#') p + 2 else p + 1
                }

                R_IDENT -> {
                    if (isPossibleLiteralPrefix(c) && p + 1 < end && isLiteralPrefixFollow(src, p, end)) {
                        outCount = count
                        val handled = handlePrefixedOrRawSlow(src, p, end, 0)
                        if (handled > p) {
                            count = outCount
                            if (outCap != cap) {
                                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                            }
                            p = handled
                            ctx = CTX_CODE
                            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                            continue
                        }
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and CPP_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else CppTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and CPP_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = CppTokenKind.NUMBER
                }

                R_STRING -> {
                    val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0, clsTbl)
                    tokEnd = (packed ushr 32).toInt()
                    val closed = (packed.toInt() and 1) != 0
                    tokKind = if (src[p] == '\'') CppTokenKind.CHAR_LITERAL else CppTokenKind.STRING
                    if (!closed) addDiagnostic(tokStart, tokEnd, "CPP_UNTERMINATED_LITERAL", "Unterminated literal")
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && (src[p + 2] == '/' || src[p + 2] == '!')
                        tokKind = if (isDoc) CppTokenKind.DOC_COMMENT else CppTokenKind.COMMENT
                        tokEnd = scanLineCommentEnd(src, p + 2, end)
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        val packed = scanBlockCommentEnd(src, p + 2, end)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = if (isDoc) CppTokenKind.DOC_COMMENT else CppTokenKind.COMMENT
                        if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "CPP_UNTERMINATED_COMMENT", "Unterminated block comment")
                    } else {
                        tokKind = CppTokenKind.OPERATOR
                        tokEnd = if (n1 == '=') p + 2 else p + 1
                    }
                }

                R_LPAREN -> { tokKind = CppTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = CppTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> {
                    if (p + 1 < end && src[p + 1] == '[') { tokKind = CppTokenKind.DOUBLE_LBRACKET; tokEnd = p + 2 }
                    else { tokKind = CppTokenKind.LBRACKET; tokEnd = p + 1 }
                }
                R_RBRACKET -> {
                    if (p + 1 < end && src[p + 1] == ']') { tokKind = CppTokenKind.DOUBLE_RBRACKET; tokEnd = p + 2 }
                    else { tokKind = CppTokenKind.RBRACKET; tokEnd = p + 1 }
                }
                R_LBRACE -> { tokKind = CppTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = CppTokenKind.RBRACE; tokEnd = p + 1 }
                R_SEMI -> { tokKind = CppTokenKind.SEMICOLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = CppTokenKind.COMMA; tokEnd = p + 1 }
                R_QUESTION -> { tokKind = CppTokenKind.QUESTION; tokEnd = p + 1 }
                R_TILDE -> { tokKind = CppTokenKind.TILDE; tokEnd = p + 1 }

                R_COLON -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        ':' -> { tokKind = CppTokenKind.SCOPE; tokEnd = p + 2 }
                        '>' -> { tokKind = CppTokenKind.RBRACKET; tokEnd = p + 2; tokExtra = CppTokenKind.FLAG_DIGRAPH }
                        else -> { tokKind = CppTokenKind.COLON; tokEnd = p + 1 }
                    }
                }

                R_DOT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == '.' && p + 2 < end && src[p + 2] == '.' -> { tokKind = CppTokenKind.ELLIPSIS; tokEnd = p + 3 }
                        n1 == '*' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                        n1 in '0'..'9' -> { tokKind = CppTokenKind.NUMBER; tokEnd = scanNumberSlow(src, p, end, clsTbl) }
                        else -> { tokKind = CppTokenKind.DOT; tokEnd = p + 1 }
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == '>' && p + 2 < end && src[p + 2] == '*' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 3 }
                        n1 == '>' -> { tokKind = CppTokenKind.ARROW; tokEnd = p + 2 }
                        n1 == '-' || n1 == '=' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CppTokenKind.OPERATOR
                    tokEnd = if (n1 == '+' || n1 == '=') p + 2 else p + 1
                }

                R_STAR -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = CppTokenKind.STAR; tokEnd = p + 1 }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '&' || n1 == '=') { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = CppTokenKind.AMP; tokEnd = p + 1 }
                }

                R_EQ -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = CppTokenKind.ASSIGN; tokEnd = p + 1 }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == ':' -> { tokKind = CppTokenKind.LBRACKET; tokEnd = p + 2; tokExtra = CppTokenKind.FLAG_DIGRAPH }
                        n1 == '%' -> { tokKind = CppTokenKind.LBRACE; tokEnd = p + 2; tokExtra = CppTokenKind.FLAG_DIGRAPH }
                        n1 == '=' && p + 2 < end && src[p + 2] == '>' -> { tokKind = CppTokenKind.SPACESHIP; tokEnd = p + 3 }
                        n1 == '<' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 }
                        n1 == '=' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CppTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == '>' && p + 2 < end && src[p + 2] == '=' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 3 }
                        n1 == '>' -> { tokKind = CppTokenKind.RSHIFT; tokEnd = p + 2 }
                        n1 == '=' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CppTokenKind.GT; tokEnd = p + 1 }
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
                    when (n1) {
                        '>' -> { tokKind = CppTokenKind.RBRACE; tokEnd = p + 2; tokExtra = CppTokenKind.FLAG_DIGRAPH }
                        '=' -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = CppTokenKind.OPERATOR; tokEnd = p + 1 }
                    }
                }

                R_OP_ASSIGN -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = CppTokenKind.OPERATOR
                    tokEnd = if ((src[p] == '|' && n1 == '|') || n1 == '=') p + 2 else p + 1
                }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = CppTokenKind.IDENTIFIER; tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = CppTokenKind.INVALID; tokEnd = p + 1
                        addDiagnostic(tokStart, tokEnd, "CPP_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = CppTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "CPP_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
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
        return AstLineLexState(lineIndex, 0L, MODE_NORMAL)
    }

    private fun emitSingleCodeToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray, extraFlags: Int): Int {
        return when (route) {
            R_NUM -> { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(CppTokenKind.NUMBER, p, q, extraFlags); q }
            R_STRING -> {
                val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0, clsTbl)
                val q = (packed ushr 32).toInt()
                appendOutToken(if (src[p] == '\'') CppTokenKind.CHAR_LITERAL else CppTokenKind.STRING, p, q, extraFlags); q
            }
            R_LPAREN -> { appendOutToken(CppTokenKind.LPAREN, p, p + 1, extraFlags); p + 1 }
            R_RPAREN -> { appendOutToken(CppTokenKind.RPAREN, p, p + 1, extraFlags); p + 1 }
            R_LBRACKET -> {
                val q = if (p + 1 < end && src[p + 1] == '[') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CppTokenKind.DOUBLE_LBRACKET else CppTokenKind.LBRACKET, p, q, extraFlags); q
            }
            R_RBRACKET -> {
                val q = if (p + 1 < end && src[p + 1] == ']') p + 2 else p + 1
                appendOutToken(if (q - p == 2) CppTokenKind.DOUBLE_RBRACKET else CppTokenKind.RBRACKET, p, q, extraFlags); q
            }
            R_LBRACE -> { appendOutToken(CppTokenKind.LBRACE, p, p + 1, extraFlags); p + 1 }
            R_RBRACE -> { appendOutToken(CppTokenKind.RBRACE, p, p + 1, extraFlags); p + 1 }
            R_SEMI -> { appendOutToken(CppTokenKind.SEMICOLON, p, p + 1, extraFlags); p + 1 }
            R_COMMA -> { appendOutToken(CppTokenKind.COMMA, p, p + 1, extraFlags); p + 1 }
            R_QUESTION -> { appendOutToken(CppTokenKind.QUESTION, p, p + 1, extraFlags); p + 1 }
            R_TILDE -> { appendOutToken(CppTokenKind.TILDE, p, p + 1, extraFlags); p + 1 }
            R_COLON -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when (n1) {
                    ':' -> { appendOutToken(CppTokenKind.SCOPE, p, p + 2, extraFlags); p + 2 }
                    '>' -> { appendOutToken(CppTokenKind.RBRACKET, p, p + 2, extraFlags or CppTokenKind.FLAG_DIGRAPH); p + 2 }
                    else -> { appendOutToken(CppTokenKind.COLON, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_DOT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == '.' && p + 2 < end && src[p + 2] == '.' -> { appendOutToken(CppTokenKind.ELLIPSIS, p, p + 3, extraFlags); p + 3 }
                    n1 == '*' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    n1 in '0'..'9' -> { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(CppTokenKind.NUMBER, p, q, extraFlags); q }
                    else -> { appendOutToken(CppTokenKind.DOT, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_MINUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == '>' && p + 2 < end && src[p + 2] == '*' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 3, extraFlags); p + 3 }
                    n1 == '>' -> { appendOutToken(CppTokenKind.ARROW, p, p + 2, extraFlags); p + 2 }
                    n1 == '-' || n1 == '=' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_PLUS -> { val q = if (p + 1 < end && (src[p + 1] == '+' || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(CppTokenKind.OPERATOR, p, q, extraFlags); q }
            R_STAR -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) CppTokenKind.OPERATOR else CppTokenKind.STAR, p, q, extraFlags); q }
            R_AMP -> { val q = if (p + 1 < end && (src[p + 1] == '&' || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(if (q - p == 2) CppTokenKind.OPERATOR else CppTokenKind.AMP, p, q, extraFlags); q }
            R_EQ -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) CppTokenKind.OPERATOR else CppTokenKind.ASSIGN, p, q, extraFlags); q }
            R_LT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == ':' -> { appendOutToken(CppTokenKind.LBRACKET, p, p + 2, extraFlags or CppTokenKind.FLAG_DIGRAPH); p + 2 }
                    n1 == '%' -> { appendOutToken(CppTokenKind.LBRACE, p, p + 2, extraFlags or CppTokenKind.FLAG_DIGRAPH); p + 2 }
                    n1 == '=' && p + 2 < end && src[p + 2] == '>' -> { appendOutToken(CppTokenKind.SPACESHIP, p, p + 3, extraFlags); p + 3 }
                    n1 == '<' -> { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(CppTokenKind.OPERATOR, p, q, extraFlags); q }
                    n1 == '=' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(CppTokenKind.LT, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == '>' && p + 2 < end && src[p + 2] == '=' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 3, extraFlags); p + 3 }
                    n1 == '>' -> { appendOutToken(CppTokenKind.RSHIFT, p, p + 2, extraFlags); p + 2 }
                    n1 == '=' -> { appendOutToken(CppTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(CppTokenKind.GT, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_PERCENT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(CppTokenKind.RBRACE, p, p + 2, extraFlags or CppTokenKind.FLAG_DIGRAPH); p + 2 }
                else { val q = if (n1 == '=') p + 2 else p + 1; appendOutToken(CppTokenKind.OPERATOR, p, q, extraFlags); q }
            }
            R_OP_ASSIGN -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                val q = if ((src[p] == '|' && n1 == '|') || n1 == '=') p + 2 else p + 1
                appendOutToken(CppTokenKind.OPERATOR, p, q, extraFlags); q
            }
            R_HASH_OP -> { val q = if (p + 1 < end && src[p + 1] == '#') p + 2 else p + 1; appendOutToken(CppTokenKind.OPERATOR, p, q, extraFlags); q }
            R_NON_ASCII -> {
                if (src[p].isLetter()) {
                    val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    appendOutToken(CppTokenKind.IDENTIFIER, p, q, extraFlags); q
                } else {
                    appendOutToken(CppTokenKind.INVALID, p, p + 1, extraFlags); p + 1
                }
            }
            else -> { appendOutToken(CppTokenKind.INVALID, p, p + 1, extraFlags); p + 1 }
        }
    }

    private fun handlePreprocessorSlow(src: String, start: Int, end: Int, isDigraph: Boolean): Int {
        var p = start + (if (isDigraph) 2 else 1)
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        val nameStart = p
        val clsTbl = CPP_CHAR_CLASSES.raw()
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_PART) != 0) p++
        val dirName = src.substring(nameStart, p)
        appendOutToken(
            CppTokenKind.PREPROCESSOR_DIRECTIVE,
            start,
            p,
            CppTokenKind.FLAG_PREPROCESSOR_LINE or (if (isDigraph) CppTokenKind.FLAG_DIGRAPH else 0)
        )
        val isIncludeLike = dirName == "include" || dirName == "embed"
        var isMultiline = false
        val routes = CPP_ROUTES.raw()
        val fallback = CPP_ROUTES.rawNonLatin1()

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
                val cStart = p; p = scanLineCommentEnd(src, p + 2, end); appendOutToken(CppTokenKind.COMMENT, cStart, p, 0); break
            }
            if (ch == '/' && p + 1 < end && src[p + 1] == '*') {
                val cStart = p; val packed = scanBlockCommentEnd(src, p + 2, end); p = (packed ushr 32).toInt()
                appendOutToken(CppTokenKind.COMMENT, cStart, p, 0); continue
            }
            if (isIncludeLike && (ch == '<' || ch == '"')) {
                val close = if (ch == '<') '>' else '"'
                val hStart = p; p++
                while (p < end && src[p] != close && src[p] != '\n' && src[p] != '\r') p++
                if (p < end && src[p] == close) p++
                appendOutToken(CppTokenKind.PREPROCESSOR_HEADER, hStart, p, CppTokenKind.FLAG_PREPROCESSOR_LINE)
                continue
            }
            val flags = CppTokenKind.FLAG_PREPROCESSOR_LINE or (if (isMultiline) CppTokenKind.FLAG_MULTILINE_MACRO else 0)
            val c = ch.code
            val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
            if (route == R_IDENT) {
                var st = CPP_KW_DFA.step(KeywordDfa.START, c)
                var q = p + 1
                while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and CPP_MASK_IDENT_PART) != 0) {
                    st = CPP_KW_DFA.step(st, src[q].code)
                    q++
                }
                appendOutToken(CPP_KW_DFA.acceptOr(st, CppTokenKind.IDENTIFIER), p, q, flags)
                p = q
            } else {
                p = emitSingleCodeToken(src, p, end, route, clsTbl, flags)
            }
        }
        appendOutToken(CppTokenKind.NEWLINE, p, p, CppTokenKind.FLAG_PREPROCESSOR_LINE)
        return p
    }

    private fun isPossibleLiteralPrefix(c: Int): Boolean =
        c == 'R'.code || c == 'u'.code || c == 'U'.code || c == 'L'.code

    private fun isLiteralPrefixFollow(src: String, p: Int, end: Int): Boolean {
        val c1 = src[p + 1]
        if (c1 == '"' || c1 == '\'' || c1 == 'R') return true
        return c1 == '8' && p + 2 < end && (src[p + 2] == '"' || src[p + 2] == '\'' || src[p + 2] == 'R')
    }

    private fun detectRawStringPrefixLen(src: String, p: Int, end: Int): Int {
        val c0 = src[p]
        if (c0 == 'R' && p + 1 < end && src[p + 1] == '"') return 0
        if ((c0 == 'u' || c0 == 'U' || c0 == 'L') && p + 2 < end && src[p + 1] == 'R' && src[p + 2] == '"') return 1
        if (c0 == 'u' && p + 3 < end && src[p + 1] == '8' && src[p + 2] == 'R' && src[p + 3] == '"') return 2
        return -1
    }

    private fun handlePrefixedOrRawSlow(src: String, start: Int, end: Int, extraFlags: Int): Int {
        val rawPref = detectRawStringPrefixLen(src, start, end)
        if (rawPref >= 0) {
            var p = start + rawPref + 2
            val dStart = p
            while (p < end && p - dStart <= 16) {
                val c = src[p]
                if (c == '(') break
                if (c == ')' || c == '\\' || c == ' ' || c == '\t' || c == '\n' || c == '\r') return -1
                p++
            }
            if (p >= end || src[p] != '(') return -1
            val delim = src.substring(dStart, p)
            p++
            val closeSeq = ")$delim\""
            var closed = false
            while (p < end) {
                if (p + closeSeq.length <= end && src.regionMatches(p, closeSeq, 0, closeSeq.length)) {
                    p += closeSeq.length; closed = true; break
                }
                p++
            }
            val clsTbl = CPP_CHAR_CLASSES.raw()
            if (closed && p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_START) != 0) {
                while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_PART) != 0) p++
            }
            appendOutToken(CppTokenKind.RAW_STRING, start, p, extraFlags or CppTokenKind.FLAG_RAW_STRING)
            if (!closed && !lineMode) addDiagnostic(start, p, "CPP_UNTERMINATED_RAW_STRING", "Unterminated raw string literal")
            return p
        }
        if (isPrefixedLiteralStart(src, start, end)) {
            return handlePrefixedLiteralSlow(src, start, end, extraFlags)
        }
        return -1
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
        val packed = scanQuotedLiteralEnd(src, p, end, quote, qPos - p, CPP_CHAR_CLASSES.raw())
        val tokEnd = (packed ushr 32).toInt()
        val closed = (packed.toInt() and 1) != 0
        appendOutToken(if (quote == '\'') CppTokenKind.CHAR_LITERAL else CppTokenKind.STRING, p, tokEnd, extraFlags)
        if (!closed && !lineMode) addDiagnostic(p, tokEnd, "CPP_UNTERMINATED_LITERAL", "Unterminated literal")
        return tokEnd
    }

    private fun scanQuotedLiteralEnd(src: String, start: Int, end: Int, quote: Char, prefixLen: Int, clsTbl: ByteArray): Long {
        var p = start + prefixLen + 1
        var closed = 0
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') break
            if (ch == '\\') {
                p++
                if (p < end) p += if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                continue
            }
            if (ch == quote) { p++; closed = 1; break }
            p++
        }
        if (closed == 1 && p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_START) != 0) {
            while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_PART) != 0) p++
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
            if (src[p] == '*' && p + 1 < end && src[p + 1] == '/') return ((p + 2).toLong() shl 32) or 1L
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
                while (p < end && ((src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_HEX) != 0) || src[p] == '\'')) p++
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
                (isHex && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_HEX) != 0) ||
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
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and CPP_MASK_IDENT_PART) != 0) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and CPP_MASK_IDENT_PART) != 0) q++ else break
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
        const val MODE_RAW_STRING: Int = 3
    }
}
