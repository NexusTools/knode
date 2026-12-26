package com.nexustools.knode.ast.objc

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

private const val OBJC_MASK_IDENT_START: Int = 1
private const val OBJC_MASK_IDENT_PART: Int = 2
private const val OBJC_MASK_HEX: Int = 4
private const val OBJC_MASK_WS: Int = 8
private const val OBJC_MASK_NUM_SPECIAL: Int = 16

private val OBJC_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(OBJC_MASK_IDENT_START or OBJC_MASK_IDENT_PART, 'a'..'z')
    .add(OBJC_MASK_IDENT_START or OBJC_MASK_IDENT_PART, 'A'..'Z')
    .add(OBJC_MASK_IDENT_START or OBJC_MASK_IDENT_PART, "_$")
    .add(OBJC_MASK_IDENT_PART, '0'..'9')
    .add(OBJC_MASK_HEX, '0'..'9')
    .add(OBJC_MASK_HEX, 'a'..'f')
    .add(OBJC_MASK_HEX, 'A'..'F')
    .add(OBJC_MASK_WS, " \t\u000B\u000C")
    .add(OBJC_MASK_NUM_SPECIAL, ".eExXbBuUlLfF")
    .build()

private val OBJC_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("if", ObjCTokenKind.CONTROL_KEYWORD)
    .add("else", ObjCTokenKind.CONTROL_KEYWORD)
    .add("for", ObjCTokenKind.CONTROL_KEYWORD)
    .add("while", ObjCTokenKind.CONTROL_KEYWORD)
    .add("do", ObjCTokenKind.CONTROL_KEYWORD)
    .add("switch", ObjCTokenKind.CONTROL_KEYWORD)
    .add("case", ObjCTokenKind.CONTROL_KEYWORD)
    .add("default", ObjCTokenKind.CONTROL_KEYWORD)
    .add("break", ObjCTokenKind.CONTROL_KEYWORD)
    .add("continue", ObjCTokenKind.CONTROL_KEYWORD)
    .add("return", ObjCTokenKind.CONTROL_KEYWORD)
    .add("goto", ObjCTokenKind.CONTROL_KEYWORD)
    .add("in", ObjCTokenKind.CONTROL_KEYWORD)
    .add("id", ObjCTokenKind.TYPE_KEYWORD)
    .add("Class", ObjCTokenKind.TYPE_KEYWORD)
    .add("SEL", ObjCTokenKind.TYPE_KEYWORD)
    .add("IMP", ObjCTokenKind.TYPE_KEYWORD)
    .add("BOOL", ObjCTokenKind.TYPE_KEYWORD)
    .add("instancetype", ObjCTokenKind.TYPE_KEYWORD)
    .add("void", ObjCTokenKind.TYPE_KEYWORD)
    .add("char", ObjCTokenKind.TYPE_KEYWORD)
    .add("short", ObjCTokenKind.TYPE_KEYWORD)
    .add("int", ObjCTokenKind.TYPE_KEYWORD)
    .add("long", ObjCTokenKind.TYPE_KEYWORD)
    .add("float", ObjCTokenKind.TYPE_KEYWORD)
    .add("double", ObjCTokenKind.TYPE_KEYWORD)
    .add("signed", ObjCTokenKind.TYPE_KEYWORD)
    .add("unsigned", ObjCTokenKind.TYPE_KEYWORD)
    .add("bool", ObjCTokenKind.TYPE_KEYWORD)
    .add("nil", ObjCTokenKind.KEYWORD)
    .add("Nil", ObjCTokenKind.KEYWORD)
    .add("NULL", ObjCTokenKind.KEYWORD)
    .add("YES", ObjCTokenKind.KEYWORD)
    .add("NO", ObjCTokenKind.KEYWORD)
    .add("self", ObjCTokenKind.KEYWORD)
    .add("super", ObjCTokenKind.KEYWORD)
    .add("const", ObjCTokenKind.KEYWORD)
    .add("static", ObjCTokenKind.KEYWORD)
    .add("extern", ObjCTokenKind.KEYWORD)
    .add("inline", ObjCTokenKind.KEYWORD)
    .add("struct", ObjCTokenKind.KEYWORD)
    .add("union", ObjCTokenKind.KEYWORD)
    .add("enum", ObjCTokenKind.KEYWORD)
    .add("typedef", ObjCTokenKind.KEYWORD)
    .add("sizeof", ObjCTokenKind.KEYWORD)
    .add("class", ObjCTokenKind.KEYWORD)
    .add("namespace", ObjCTokenKind.KEYWORD)
    .add("template", ObjCTokenKind.KEYWORD)
    .add("__strong", ObjCTokenKind.KEYWORD)
    .add("__weak", ObjCTokenKind.KEYWORD)
    .add("__unsafe_unretained", ObjCTokenKind.KEYWORD)
    .add("__autoreleasing", ObjCTokenKind.KEYWORD)
    .add("__block", ObjCTokenKind.KEYWORD)
    .add("__covariant", ObjCTokenKind.KEYWORD)
    .add("__contravariant", ObjCTokenKind.KEYWORD)
    .add("nullable", ObjCTokenKind.KEYWORD)
    .add("nonnull", ObjCTokenKind.KEYWORD)
    .build()

private val OBJC_AT_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("try", ObjCTokenKind.CONTROL_KEYWORD)
    .add("catch", ObjCTokenKind.CONTROL_KEYWORD)
    .add("finally", ObjCTokenKind.CONTROL_KEYWORD)
    .add("throw", ObjCTokenKind.CONTROL_KEYWORD)
    .add("synchronized", ObjCTokenKind.CONTROL_KEYWORD)
    .add("autoreleasepool", ObjCTokenKind.CONTROL_KEYWORD)
    .build()

private const val CTX_LINE_START: Int = 0
private const val CTX_CODE: Int = 1

// Contiguous route IDs 0..31 for JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_NL: Int = 1
private const val R_BACKSLASH: Int = 2
private const val R_PP_HASH: Int = 3
private const val R_INVALID_HASH: Int = 4
private const val R_AT: Int = 5
private const val R_IDENT: Int = 6
private const val R_NUM: Int = 7
private const val R_STRING: Int = 8
private const val R_SLASH: Int = 9
private const val R_LPAREN: Int = 10
private const val R_RPAREN: Int = 11
private const val R_LBRACKET: Int = 12
private const val R_RBRACKET: Int = 13
private const val R_LBRACE: Int = 14
private const val R_RBRACE: Int = 15
private const val R_SEMI: Int = 16
private const val R_COMMA: Int = 17
private const val R_CARET: Int = 18
private const val R_COLON: Int = 19
private const val R_DOT: Int = 20
private const val R_MINUS: Int = 21
private const val R_PLUS: Int = 22
private const val R_STAR: Int = 23
private const val R_LT: Int = 24
private const val R_GT: Int = 25
private const val R_EQ: Int = 26
private const val R_AMP_PIPE: Int = 27
private const val R_OP_ASSIGN: Int = 28
private const val R_SINGLE_OP: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31

private fun LexRouteTableBuilder.ContextBuilder.addCommonObjCRoutes(hashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C", R_WS)
    route("\n\r", R_NL)
    route('\\', R_BACKSLASH)
    route('#', hashRoute)
    route('@', R_AT)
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
    route('^', R_CARET)
    route(':', R_COLON)
    route('.', R_DOT)
    route('-', R_MINUS)
    route('+', R_PLUS)
    route('*', R_STAR)
    route('<', R_LT)
    route('>', R_GT)
    route('=', R_EQ)
    route("&|", R_AMP_PIPE)
    route("!%", R_OP_ASSIGN)
    route("~?", R_SINGLE_OP)
}

private val OBJC_ROUTES: LexRouteTable = LexRouteTableBuilder(2)
    .context(CTX_LINE_START) { addCommonObjCRoutes(R_PP_HASH) }
    .context(CTX_CODE) { addCommonObjCRoutes(R_INVALID_HASH) }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class ObjCLexer(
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
        appendOutToken(ObjCTokenKind.EOF, len, len, 0)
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
            appendOutToken(ObjCTokenKind.COMMENT, cStart, p, 0)
            if (closed) mode = MODE_NORMAL else return MODE_BLOCK_COMMENT
        }
        if (mode == MODE_PREPROCESSOR_CONT) {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val tokEnd = if (hasCont) end - 1 else end
            if (tokEnd > p) appendOutToken(ObjCTokenKind.PREPROCESSOR_DIRECTIVE, p, tokEnd, ObjCTokenKind.FLAG_MULTILINE_MACRO)
            return if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL
        }
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        if (p < end && src[p] == '#') {
            val hasCont = lineEndsWithBackslash(src, p, end)
            val ppEnd = if (hasCont) end - 1 else end
            appendOutToken(ObjCTokenKind.PREPROCESSOR_DIRECTIVE, p, ppEnd, ObjCTokenKind.FLAG_PREPROCESSOR_LINE)
            return if (hasCont) MODE_PREPROCESSOR_CONT else MODE_NORMAL
        }

        val clsTbl = OBJC_CHAR_CLASSES.raw()
        val routes = OBJC_ROUTES.raw()
        val fallback = OBJC_ROUTES.rawNonLatin1()
        val dfa = OBJC_KW_DFA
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
                    appendOutToken(ObjCTokenKind.WHITESPACE, wsStart, p, 0)
                }
                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        appendOutToken(ObjCTokenKind.COMMENT, p, end, 0)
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
                        appendOutToken(if (isDoc) ObjCTokenKind.DOC_COMMENT else ObjCTokenKind.COMMENT, cStart, p, 0)
                        if (!closed) return MODE_BLOCK_COMMENT
                    } else {
                        val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                        appendOutToken(ObjCTokenKind.OPERATOR, p, q, 0)
                        p = q
                    }
                }
                R_AT -> p = handleAtSlow(src, p, end, clsTbl, 0)
                R_IDENT -> {
                    if (c == 'R'.code && p + 1 < end && src[p + 1] == '"') {
                        val rEnd = tryScanRawStringSlow(src, p, end, 0)
                        if (rEnd > p) { p = rEnd; continue }
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and OBJC_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    appendOutToken(if (acc >= 0) acc else ObjCTokenKind.IDENTIFIER, p, q, 0)
                    p = q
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
        initialCap: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = OBJC_CHAR_CLASSES.raw()
        val routes = OBJC_ROUTES.raw()
        val fallback = OBJC_ROUTES.rawNonLatin1()
        val dfa = OBJC_KW_DFA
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
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and OBJC_MASK_WS) != 0) q++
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
                    tokKind = ObjCTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "OBJC_UNEXPECTED_CHAR", "Unexpected character '\\'")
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

                R_AT -> {
                    outCount = count
                    p = handleAtSlow(src, p, end, clsTbl, 0)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    ctx = CTX_CODE
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_IDENT -> {
                    if (c == 'R'.code && p + 1 < end && src[p + 1] == '"') {
                        outCount = count
                        val rEnd = tryScanRawStringSlow(src, p, end, 0)
                        if (rEnd > p) {
                            count = outCount
                            if (outCap != cap) {
                                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                            }
                            p = rEnd
                            ctx = CTX_CODE
                            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                            continue
                        }
                    }
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and OBJC_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else ObjCTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and OBJC_MASK_NUM_SPECIAL) != 0) {
                            scanNumberSlow(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = ObjCTokenKind.NUMBER
                }

                R_STRING -> {
                    val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0)
                    tokEnd = (packed ushr 32).toInt()
                    val closed = (packed.toInt() and 1) != 0
                    tokKind = if (src[p] == '\'') ObjCTokenKind.CHAR_LITERAL else ObjCTokenKind.STRING
                    if (!closed) addDiagnostic(tokStart, tokEnd, "OBJC_UNTERMINATED_STRING", "Unterminated literal")
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && (src[p + 2] == '/' || src[p + 2] == '!')
                        tokKind = if (isDoc) ObjCTokenKind.DOC_COMMENT else ObjCTokenKind.COMMENT
                        tokEnd = scanLineCommentEnd(src, p + 2, end)
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        val packed = scanBlockCommentEnd(src, p + 2, end)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = if (isDoc) ObjCTokenKind.DOC_COMMENT else ObjCTokenKind.COMMENT
                        if (packed.toInt() == 0) addDiagnostic(tokStart, tokEnd, "OBJC_UNTERMINATED_COMMENT", "Unterminated block comment")
                    } else {
                        tokKind = ObjCTokenKind.OPERATOR
                        tokEnd = if (n1 == '=') p + 2 else p + 1
                    }
                }

                R_LPAREN -> { tokKind = ObjCTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = ObjCTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = ObjCTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = ObjCTokenKind.RBRACKET; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = ObjCTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = ObjCTokenKind.RBRACE; tokEnd = p + 1 }
                R_SEMI -> { tokKind = ObjCTokenKind.SEMICOLON; tokEnd = p + 1 }
                R_COMMA -> { tokKind = ObjCTokenKind.COMMA; tokEnd = p + 1 }

                R_CARET -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = ObjCTokenKind.CARET; tokEnd = p + 1 }
                }

                R_COLON -> {
                    if (p + 1 < end && src[p + 1] == ':') { tokKind = ObjCTokenKind.SCOPE; tokEnd = p + 2 }
                    else { tokKind = ObjCTokenKind.COLON; tokEnd = p + 1 }
                }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') { tokKind = ObjCTokenKind.ELLIPSIS; tokEnd = p + 3 }
                    else if (p + 1 < end && src[p + 1] in '0'..'9') { tokKind = ObjCTokenKind.NUMBER; tokEnd = scanNumberSlow(src, p, end, clsTbl) }
                    else { tokKind = ObjCTokenKind.DOT; tokEnd = p + 1 }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = ObjCTokenKind.ARROW; tokEnd = p + 2 }
                        '-', '=' -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = ObjCTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '+' || n1 == '=') { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = ObjCTokenKind.PLUS; tokEnd = p + 1 }
                }

                R_STAR -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = ObjCTokenKind.STAR; tokEnd = p + 1 }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '<' -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2 }
                        '=' -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = ObjCTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == '>' && p + 2 < end && src[p + 2] == '=' -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 3 }
                        n1 == '>' -> { tokKind = ObjCTokenKind.RSHIFT; tokEnd = p + 2 }
                        n1 == '=' -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                        else -> { tokKind = ObjCTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_EQ -> {
                    if (p + 1 < end && src[p + 1] == '=') { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = ObjCTokenKind.ASSIGN; tokEnd = p + 1 }
                }

                R_AMP_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokKind = ObjCTokenKind.OPERATOR
                    tokEnd = if (n1 == src[p] || n1 == '=') p + 2 else p + 1
                }

                R_OP_ASSIGN -> {
                    tokKind = ObjCTokenKind.OPERATOR
                    tokEnd = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                }

                R_SINGLE_OP -> { tokKind = ObjCTokenKind.OPERATOR; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = ObjCTokenKind.IDENTIFIER; tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = ObjCTokenKind.INVALID; tokEnd = p + 1
                        addDiagnostic(tokStart, tokEnd, "OBJC_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
                    }
                }

                else -> {
                    tokKind = ObjCTokenKind.INVALID; tokEnd = p + 1
                    addDiagnostic(tokStart, tokEnd, "OBJC_UNEXPECTED_CHAR", "Unexpected character '${src[p]}'")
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

    private fun emitSingleCodeToken(src: String, p: Int, end: Int, route: Int, clsTbl: ByteArray, extraFlags: Int): Int {
        return when (route) {
            R_NUM -> { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(ObjCTokenKind.NUMBER, p, q, extraFlags); q }
            R_STRING -> {
                val packed = scanQuotedLiteralEnd(src, p, end, src[p], 0)
                val q = (packed ushr 32).toInt()
                appendOutToken(if (src[p] == '\'') ObjCTokenKind.CHAR_LITERAL else ObjCTokenKind.STRING, p, q, extraFlags); q
            }
            R_LPAREN -> { appendOutToken(ObjCTokenKind.LPAREN, p, p + 1, extraFlags); p + 1 }
            R_RPAREN -> { appendOutToken(ObjCTokenKind.RPAREN, p, p + 1, extraFlags); p + 1 }
            R_LBRACKET -> { appendOutToken(ObjCTokenKind.LBRACKET, p, p + 1, extraFlags); p + 1 }
            R_RBRACKET -> { appendOutToken(ObjCTokenKind.RBRACKET, p, p + 1, extraFlags); p + 1 }
            R_LBRACE -> { appendOutToken(ObjCTokenKind.LBRACE, p, p + 1, extraFlags); p + 1 }
            R_RBRACE -> { appendOutToken(ObjCTokenKind.RBRACE, p, p + 1, extraFlags); p + 1 }
            R_SEMI -> { appendOutToken(ObjCTokenKind.SEMICOLON, p, p + 1, extraFlags); p + 1 }
            R_COMMA -> { appendOutToken(ObjCTokenKind.COMMA, p, p + 1, extraFlags); p + 1 }
            R_CARET -> {
                val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1
                appendOutToken(if (q - p == 2) ObjCTokenKind.OPERATOR else ObjCTokenKind.CARET, p, q, extraFlags); q
            }
            R_COLON -> {
                val q = if (p + 1 < end && src[p + 1] == ':') p + 2 else p + 1
                appendOutToken(if (q - p == 2) ObjCTokenKind.SCOPE else ObjCTokenKind.COLON, p, q, extraFlags); q
            }
            R_DOT -> {
                if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') { appendOutToken(ObjCTokenKind.ELLIPSIS, p, p + 3, extraFlags); p + 3 }
                else if (p + 1 < end && src[p + 1] in '0'..'9') { val q = scanNumberSlow(src, p, end, clsTbl); appendOutToken(ObjCTokenKind.NUMBER, p, q, extraFlags); q }
                else { appendOutToken(ObjCTokenKind.DOT, p, p + 1, extraFlags); p + 1 }
            }
            R_MINUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '>') { appendOutToken(ObjCTokenKind.ARROW, p, p + 2, extraFlags); p + 2 }
                else if (n1 == '-' || n1 == '=') { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                else { appendOutToken(ObjCTokenKind.MINUS, p, p + 1, extraFlags); p + 1 }
            }
            R_PLUS -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                if (n1 == '+' || n1 == '=') { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                else { appendOutToken(ObjCTokenKind.PLUS, p, p + 1, extraFlags); p + 1 }
            }
            R_STAR -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) ObjCTokenKind.OPERATOR else ObjCTokenKind.STAR, p, q, extraFlags); q }
            R_LT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when (n1) {
                    '<' -> { val q = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2; appendOutToken(ObjCTokenKind.OPERATOR, p, q, extraFlags); q }
                    '=' -> { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(ObjCTokenKind.LT, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_GT -> {
                val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                when {
                    n1 == '>' && p + 2 < end && src[p + 2] == '=' -> { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 3, extraFlags); p + 3 }
                    n1 == '>' -> { appendOutToken(ObjCTokenKind.RSHIFT, p, p + 2, extraFlags); p + 2 }
                    n1 == '=' -> { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 2, extraFlags); p + 2 }
                    else -> { appendOutToken(ObjCTokenKind.GT, p, p + 1, extraFlags); p + 1 }
                }
            }
            R_EQ -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(if (q - p == 2) ObjCTokenKind.OPERATOR else ObjCTokenKind.ASSIGN, p, q, extraFlags); q }
            R_AMP_PIPE -> { val q = if (p + 1 < end && (src[p + 1] == src[p] || src[p + 1] == '=')) p + 2 else p + 1; appendOutToken(ObjCTokenKind.OPERATOR, p, q, extraFlags); q }
            R_OP_ASSIGN -> { val q = if (p + 1 < end && src[p + 1] == '=') p + 2 else p + 1; appendOutToken(ObjCTokenKind.OPERATOR, p, q, extraFlags); q }
            R_SINGLE_OP -> { appendOutToken(ObjCTokenKind.OPERATOR, p, p + 1, extraFlags); p + 1 }
            R_NON_ASCII -> {
                if (src[p].isLetter()) {
                    val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    appendOutToken(ObjCTokenKind.IDENTIFIER, p, q, extraFlags); q
                } else {
                    appendOutToken(ObjCTokenKind.INVALID, p, p + 1, extraFlags); p + 1
                }
            }
            else -> { appendOutToken(ObjCTokenKind.INVALID, p, p + 1, extraFlags); p + 1 }
        }
    }

    private fun handleAtSlow(src: String, start: Int, end: Int, clsTbl: ByteArray, extraFlags: Int): Int {
        if (start + 1 >= end) {
            appendOutToken(ObjCTokenKind.AT, start, start + 1, extraFlags)
            return start + 1
        }
        val next = src[start + 1]
        if (next == '"' || next == '\'') {
            val packed = scanQuotedLiteralEnd(src, start, end, next, 1)
            val tokEnd = (packed ushr 32).toInt()
            val closed = (packed.toInt() and 1) != 0
            appendOutToken(if (next == '"') ObjCTokenKind.OBJC_STRING else ObjCTokenKind.CHAR_LITERAL, start, tokEnd, extraFlags)
            if (!closed && !lineMode) addDiagnostic(start, tokEnd, "OBJC_UNTERMINATED_STRING", "Unterminated literal")
            return tokEnd
        }
        val nc = next.code
        if ((nc < 128 && (clsTbl[nc].toInt() and OBJC_MASK_IDENT_START) != 0) || (nc >= 128 && next.isLetter())) {
            var st = OBJC_AT_KW_DFA.step(KeywordDfa.START, nc)
            var q = start + 2
            while (q < end) {
                val ch = src[q].code
                if (ch >= 128 || (clsTbl[ch].toInt() and OBJC_MASK_IDENT_PART) == 0) break
                st = OBJC_AT_KW_DFA.step(st, ch)
                q++
            }
            if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                st = KeywordDfa.DEAD
                q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
            }
            appendOutToken(OBJC_AT_KW_DFA.acceptOr(st, ObjCTokenKind.AT_KEYWORD), start, q, extraFlags)
            return q
        }
        appendOutToken(ObjCTokenKind.AT, start, start + 1, extraFlags)
        return start + 1
    }

    private fun handlePreprocessorSlow(src: String, start: Int, end: Int): Int {
        var p = start + 1
        while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
        val nameStart = p
        val clsTbl = OBJC_CHAR_CLASSES.raw()
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and OBJC_MASK_IDENT_PART) != 0) p++
        val dirName = src.substring(nameStart, p)
        appendOutToken(ObjCTokenKind.PREPROCESSOR_DIRECTIVE, start, p, ObjCTokenKind.FLAG_PREPROCESSOR_LINE)
        val isImportOrInclude = dirName == "import" || dirName == "include"
        var isMultiline = false
        val routes = OBJC_ROUTES.raw()
        val fallback = OBJC_ROUTES.rawNonLatin1()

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
                val cStart = p; p = scanLineCommentEnd(src, p + 2, end); appendOutToken(ObjCTokenKind.COMMENT, cStart, p, 0); break
            }
            if (ch == '/' && p + 1 < end && src[p + 1] == '*') {
                val cStart = p; val packed = scanBlockCommentEnd(src, p + 2, end); p = (packed ushr 32).toInt()
                appendOutToken(ObjCTokenKind.COMMENT, cStart, p, 0); continue
            }
            if (isImportOrInclude && (ch == '<' || ch == '"')) {
                val close = if (ch == '<') '>' else '"'
                val hStart = p; p++
                while (p < end && src[p] != close && src[p] != '\n' && src[p] != '\r') p++
                if (p < end && src[p] == close) p++
                appendOutToken(ObjCTokenKind.PREPROCESSOR_HEADER, hStart, p, ObjCTokenKind.FLAG_PREPROCESSOR_LINE)
                continue
            }
            val flags = ObjCTokenKind.FLAG_PREPROCESSOR_LINE or (if (isMultiline) ObjCTokenKind.FLAG_MULTILINE_MACRO else 0)
            val c = ch.code
            val route = if (c < 256) routes[(CTX_CODE shl 8) or c].toInt() else fallback[CTX_CODE].toInt()
            if (route == R_AT) {
                p = handleAtSlow(src, p, end, clsTbl, flags)
            } else if (route == R_IDENT) {
                var st = OBJC_KW_DFA.step(KeywordDfa.START, c)
                var q = p + 1
                while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and OBJC_MASK_IDENT_PART) != 0) {
                    st = OBJC_KW_DFA.step(st, src[q].code)
                    q++
                }
                appendOutToken(OBJC_KW_DFA.acceptOr(st, ObjCTokenKind.IDENTIFIER), p, q, flags)
                p = q
            } else {
                p = emitSingleCodeToken(src, p, end, route, clsTbl, flags)
            }
        }
        appendOutToken(ObjCTokenKind.NEWLINE, p, p, ObjCTokenKind.FLAG_PREPROCESSOR_LINE)
        return p
    }

    private fun tryScanRawStringSlow(src: String, start: Int, end: Int, extraFlags: Int): Int {
        var p = start + 2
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
        appendOutToken(ObjCTokenKind.RAW_STRING, start, p, extraFlags or ObjCTokenKind.FLAG_RAW_STRING)
        if (!closed && !lineMode) addDiagnostic(start, p, "OBJC_UNTERMINATED_RAW_STRING", "Unterminated raw string literal")
        return p
    }

    private fun scanQuotedLiteralEnd(src: String, start: Int, end: Int, quote: Char, prefixLen: Int): Long {
        var p = start + prefixLen + 1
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
                while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and OBJC_MASK_HEX) != 0) p++
            } else if (c1 == 'b' || c1 == 'B') {
                p += 2
                while (p < end && (src[p] == '0' || src[p] == '1')) p++
            }
        }
        if (!isHex) {
            while (p < end && src[p] in '0'..'9') p++
        }
        if (p < end && src[p] == '.' && !(p + 1 < end && src[p + 1] == '.')) {
            p++
            while (p < end && src[p] in '0'..'9') p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && src[p] in '0'..'9') p++
        }
        while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and OBJC_MASK_IDENT_PART) != 0) p++
        return p
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and OBJC_MASK_IDENT_PART) != 0) q++ else break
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
