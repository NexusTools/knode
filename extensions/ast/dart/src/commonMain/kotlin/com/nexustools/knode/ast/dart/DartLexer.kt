package com.nexustools.knode.ast.dart

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val DART_MASK_IDENT_START: Int = 1
private const val DART_MASK_IDENT_PART: Int = 2
private const val DART_MASK_HEX: Int = 4
private const val DART_MASK_WS: Int = 8
private const val DART_MASK_NL: Int = 16
private const val DART_MASK_NUM_SPECIAL: Int = 32

private val DART_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(DART_MASK_IDENT_START or DART_MASK_IDENT_PART, 'a'..'z')
    .add(DART_MASK_IDENT_START or DART_MASK_IDENT_PART, 'A'..'Z')
    .add(DART_MASK_IDENT_START or DART_MASK_IDENT_PART, "_$")
    .add(DART_MASK_IDENT_PART, '0'..'9')
    .add(DART_MASK_HEX, '0'..'9')
    .add(DART_MASK_HEX, 'a'..'f')
    .add(DART_MASK_HEX, 'A'..'F')
    .add(DART_MASK_WS, " \t\u000B\u000C\n\r")
    .add(DART_MASK_NL, "\n\r")
    .add(DART_MASK_NUM_SPECIAL, ".eE_xX")
    .build()

private val DART_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("as", DartTokenKind.KW_AS)
    .add("do", DartTokenKind.KW_DO)
    .add("if", DartTokenKind.KW_IF)
    .add("in", DartTokenKind.KW_IN)
    .add("is", DartTokenKind.KW_IS)
    .add("of", DartTokenKind.KW_OF)
    .add("on", DartTokenKind.KW_ON)
    .add("for", DartTokenKind.KW_FOR)
    .add("get", DartTokenKind.KW_GET)
    .add("new", DartTokenKind.KW_NEW)
    .add("set", DartTokenKind.KW_SET)
    .add("try", DartTokenKind.KW_TRY)
    .add("var", DartTokenKind.KW_VAR)
    .add("base", DartTokenKind.KW_BASE)
    .add("case", DartTokenKind.KW_CASE)
    .add("else", DartTokenKind.KW_ELSE)
    .add("enum", DartTokenKind.KW_ENUM)
    .add("hide", DartTokenKind.KW_HIDE)
    .add("late", DartTokenKind.KW_LATE)
    .add("null", DartTokenKind.KW_NULL)
    .add("part", DartTokenKind.KW_PART)
    .add("show", DartTokenKind.KW_SHOW)
    .add("sync", DartTokenKind.KW_SYNC)
    .add("this", DartTokenKind.KW_THIS)
    .add("true", DartTokenKind.KW_TRUE)
    .add("type", DartTokenKind.KW_TYPE)
    .add("void", DartTokenKind.KW_VOID)
    .add("when", DartTokenKind.KW_WHEN)
    .add("with", DartTokenKind.KW_WITH)
    .add("async", DartTokenKind.KW_ASYNC)
    .add("await", DartTokenKind.KW_AWAIT)
    .add("break", DartTokenKind.KW_BREAK)
    .add("catch", DartTokenKind.KW_CATCH)
    .add("class", DartTokenKind.KW_CLASS)
    .add("const", DartTokenKind.KW_CONST)
    .add("false", DartTokenKind.KW_FALSE)
    .add("final", DartTokenKind.KW_FINAL)
    .add("mixin", DartTokenKind.KW_MIXIN)
    .add("super", DartTokenKind.KW_SUPER)
    .add("throw", DartTokenKind.KW_THROW)
    .add("while", DartTokenKind.KW_WHILE)
    .add("yield", DartTokenKind.KW_YIELD)
    .add("assert", DartTokenKind.KW_ASSERT)
    .add("export", DartTokenKind.KW_EXPORT)
    .add("import", DartTokenKind.KW_IMPORT)
    .add("return", DartTokenKind.KW_RETURN)
    .add("sealed", DartTokenKind.KW_SEALED)
    .add("static", DartTokenKind.KW_STATIC)
    .add("switch", DartTokenKind.KW_SWITCH)
    .add("default", DartTokenKind.KW_DEFAULT)
    .add("dynamic", DartTokenKind.KW_DYNAMIC)
    .add("extends", DartTokenKind.KW_EXTENDS)
    .add("factory", DartTokenKind.KW_FACTORY)
    .add("finally", DartTokenKind.KW_FINALLY)
    .add("library", DartTokenKind.KW_LIBRARY)
    .add("rethrow", DartTokenKind.KW_RETHROW)
    .add("typedef", DartTokenKind.KW_TYPEDEF)
    .add("Function", DartTokenKind.KW_FUNCTION)
    .add("abstract", DartTokenKind.KW_ABSTRACT)
    .add("continue", DartTokenKind.KW_CONTINUE)
    .add("deferred", DartTokenKind.KW_DEFERRED)
    .add("external", DartTokenKind.KW_EXTERNAL)
    .add("operator", DartTokenKind.KW_OPERATOR)
    .add("required", DartTokenKind.KW_REQUIRED)
    .add("covariant", DartTokenKind.KW_COVARIANT)
    .add("extension", DartTokenKind.KW_EXTENSION)
    .add("interface", DartTokenKind.KW_INTERFACE)
    .add("implements", DartTokenKind.KW_IMPLEMENTS)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_TRIPLE_SINGLE: Int = 2
private const val CTX_TRIPLE_DOUBLE: Int = 3
private const val CTX_RAW_TRIPLE_SINGLE: Int = 4
private const val CTX_RAW_TRIPLE_DOUBLE: Int = 5

// Contiguous dense route IDs 0..37 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_SLASH: Int = 3
private const val R_SQUOTE: Int = 4
private const val R_DQUOTE: Int = 5
private const val R_LPAREN: Int = 6
private const val R_RPAREN: Int = 7
private const val R_LBRACK: Int = 8
private const val R_RBRACK: Int = 9
private const val R_LBRACE: Int = 10
private const val R_RBRACE: Int = 11
private const val R_COMMA: Int = 12
private const val R_SEMI: Int = 13
private const val R_COLON: Int = 14
private const val R_AT: Int = 15
private const val R_HASH: Int = 16
private const val R_DOT: Int = 17
private const val R_QUESTION: Int = 18
private const val R_PLUS: Int = 19
private const val R_MINUS: Int = 20
private const val R_STAR: Int = 21
private const val R_PERCENT: Int = 22
private const val R_CARET: Int = 23
private const val R_BANG: Int = 24
private const val R_EQ: Int = 25
private const val R_TILDE: Int = 26
private const val R_AMP: Int = 27
private const val R_PIPE: Int = 28
private const val R_LT: Int = 29
private const val R_GT: Int = 30
private const val R_NON_ASCII: Int = 31
private const val R_INVALID: Int = 32
private const val R_CONT_BLOCK_COMMENT: Int = 33
private const val R_CONT_TRIPLE_SINGLE: Int = 34
private const val R_CONT_TRIPLE_DOUBLE: Int = 35
private const val R_CONT_RAW_TRIPLE_SINGLE: Int = 36
private const val R_CONT_RAW_TRIPLE_DOUBLE: Int = 37

private val DART_ROUTES: LexRouteTable = LexRouteTableBuilder(6)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000B\u000C\n\r", R_WS)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route("_$", R_IDENT)
        route('0'..'9', R_NUM)

        route('/', R_SLASH)
        route('\'', R_SQUOTE)
        route('"', R_DQUOTE)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('[', R_LBRACK)
        route(']', R_RBRACK)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route(',', R_COMMA)
        route(';', R_SEMI)
        route(':', R_COLON)
        route('@', R_AT)
        route('#', R_HASH)
        route('.', R_DOT)
        route('?', R_QUESTION)
        route('+', R_PLUS)
        route('-', R_MINUS)
        route('*', R_STAR)
        route('%', R_PERCENT)
        route('^', R_CARET)
        route('!', R_BANG)
        route('=', R_EQ)
        route('~', R_TILDE)
        route('&', R_AMP)
        route('|', R_PIPE)
        route('<', R_LT)
        route('>', R_GT)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_TRIPLE_SINGLE) {
        default(R_CONT_TRIPLE_SINGLE)
        nonLatin1(R_CONT_TRIPLE_SINGLE)
    }
    .context(CTX_TRIPLE_DOUBLE) {
        default(R_CONT_TRIPLE_DOUBLE)
        nonLatin1(R_CONT_TRIPLE_DOUBLE)
    }
    .context(CTX_RAW_TRIPLE_SINGLE) {
        default(R_CONT_RAW_TRIPLE_SINGLE)
        nonLatin1(R_CONT_RAW_TRIPLE_SINGLE)
    }
    .context(CTX_RAW_TRIPLE_DOUBLE) {
        default(R_CONT_RAW_TRIPLE_DOUBLE)
        nonLatin1(R_CONT_RAW_TRIPLE_DOUBLE)
    }
    .build()

/**
 * Layer 0 Dart 3.7 lexer backed by [LexRouteTable], [LexCharClassTable], and [KeywordDfa],
 * supporting nestable block comments, raw/triple-quoted strings, and `$x`/`${expr}` interpolation.
 */
internal class DartLexer(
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
    private var interpTriple: BooleanArray? = null
    private var interpBraces: IntArray? = null
    private var interpDepth: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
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
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, eLine, cap)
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
        initialCap: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val clsTbl = DART_CHAR_CLASSES.raw()
        val routes = DART_ROUTES.raw()
        val fallback = DART_ROUTES.rawNonLatin1()
        val dfaCls = DART_KW_DFA.rawCharClass()
        val dfaTrans = DART_KW_DFA.rawTrans()
        val dfaAccept = DART_KW_DFA.rawAccept()
        val dfaClasses = DART_KW_DFA.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap
        interpDepth = 0

        var p = startOffset
        var budgetOps = 0
        var precededByNewline = startOffset > 0 && (src[startOffset - 1] == '\n' || src[startOffset - 1] == '\r')
        var commentDepth = 0
        var commentIsDoc = false

        var ctx = when (initialState?.primaryMode) {
            MODE_BLOCK_COMMENT -> {
                commentDepth = (initialState.modeStackHash.toInt()).coerceAtLeast(1)
                CTX_BLOCK_COMMENT
            }
            MODE_TRIPLE_SINGLE -> CTX_TRIPLE_SINGLE
            MODE_TRIPLE_DOUBLE -> CTX_TRIPLE_DOUBLE
            MODE_RAW_TRIPLE_SINGLE -> CTX_RAW_TRIPLE_SINGLE
            MODE_RAW_TRIPLE_DOUBLE -> CTX_RAW_TRIPLE_DOUBLE
            else -> CTX_NORMAL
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
                    if ((clsTbl[c].toInt() and DART_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and DART_MASK_WS) == 0) break
                        if ((mask and DART_MASK_NL) != 0) precededByNewline = true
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

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and DART_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q == p + 1 && c == 'r'.code && q < end && (src[q] == '\'' || src[q] == '"')) {
                        val packed = scanRawStringEndAndFlags(src, p, end)
                        tokKind = DartTokenKind.STRING_LITERAL
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                        if ((tokExtra and DartTokenKind.FLAG_UNTERMINATED) != 0 &&
                            (tokExtra and DartTokenKind.FLAG_TRIPLE_QUOTE) != 0 && end < src.length
                        ) {
                            tokExtra = tokExtra and DartTokenKind.FLAG_UNTERMINATED.inv() or DartTokenKind.FLAG_MULTILINE
                            ctx = if (src[p + 1] == '\'') CTX_RAW_TRIPLE_SINGLE else CTX_RAW_TRIPLE_DOUBLE
                        }
                    } else {
                        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                            st = KeywordDfa.DEAD
                            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                        }
                        val acc = dfaAccept[st]
                        tokKind = if (acc >= 0) acc else DartTokenKind.IDENTIFIER
                        tokEnd = q
                    }
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    tokEnd = if (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and DART_MASK_NUM_SPECIAL) != 0) {
                        scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        q
                    }
                    tokKind = DartTokenKind.NUMBER_LITERAL
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '/' -> {
                            val isDoc = p + 2 < end && src[p + 2] == '/'
                            var q = p + 2
                            while (q < end && src[q] != '\n' && src[q] != '\r') q++
                            tokKind = if (isDoc) DartTokenKind.DOC_COMMENT else DartTokenKind.LINE_COMMENT
                            tokEnd = q
                        }
                        '*' -> {
                            val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                            val packed = scanNestedBlockComment(src, p + 2, end, 1)
                            tokEnd = (packed ushr 32).toInt()
                            val low = packed.toInt()
                            val remDepth = low ushr 1
                            tokKind = if (isDoc) DartTokenKind.DOC_COMMENT else DartTokenKind.BLOCK_COMMENT
                            tokExtra = if ((low and 1) != 0) DartTokenKind.FLAG_MULTILINE else 0
                            if (remDepth > 0) {
                                if (end < src.length) {
                                    tokExtra = tokExtra or DartTokenKind.FLAG_MULTILINE
                                    commentDepth = remDepth
                                    commentIsDoc = isDoc
                                    ctx = CTX_BLOCK_COMMENT
                                } else {
                                    tokExtra = tokExtra or DartTokenKind.FLAG_UNTERMINATED
                                }
                            }
                            if ((tokExtra and DartTokenKind.FLAG_MULTILINE) != 0) precededByNewline = true
                        }
                        '=' -> { tokKind = DartTokenKind.SLASH_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.SLASH; tokEnd = p + 1 }
                    }
                }

                R_CONT_BLOCK_COMMENT -> {
                    val packed = scanNestedBlockComment(src, p, end, commentDepth)
                    tokEnd = (packed ushr 32).toInt()
                    val remDepth = packed.toInt() ushr 1
                    commentDepth = remDepth
                    tokKind = if (commentIsDoc) DartTokenKind.DOC_COMMENT else DartTokenKind.BLOCK_COMMENT
                    tokExtra = DartTokenKind.FLAG_MULTILINE
                    if (remDepth == 0) {
                        ctx = CTX_NORMAL
                    } else if (end >= src.length) {
                        tokExtra = tokExtra or DartTokenKind.FLAG_UNTERMINATED
                    }
                }

                R_SQUOTE, R_DQUOTE -> {
                    val qChar = src[p]
                    val isTriple = p + 2 < end && src[p + 1] == qChar && src[p + 2] == qChar
                    val fastEnd = if (!isTriple) tryScanSimpleStringFast(src, p + 1, end, qChar) else -1
                    if (fastEnd >= 0) {
                        tokKind = DartTokenKind.STRING_LITERAL
                        tokEnd = fastEnd
                    } else {
                        tokenCount = count
                        val packed = handleStringSlow(src, p, end, qChar, isTriple, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        val nextCtx = ((packed ushr 1) and 7L).toInt()
                        if (nextCtx != CTX_NORMAL) ctx = nextCtx
                        p = (packed ushr 32).toInt()
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                }

                R_CONT_TRIPLE_SINGLE, R_CONT_TRIPLE_DOUBLE,
                R_CONT_RAW_TRIPLE_SINGLE, R_CONT_RAW_TRIPLE_DOUBLE -> {
                    val qChar = if (route == R_CONT_TRIPLE_SINGLE || route == R_CONT_RAW_TRIPLE_SINGLE) '\'' else '"'
                    val isRaw = route == R_CONT_RAW_TRIPLE_SINGLE || route == R_CONT_RAW_TRIPLE_DOUBLE
                    val packed = scanTripleCont(src, p, end, qChar, isRaw)
                    tokKind = DartTokenKind.STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt() or DartTokenKind.FLAG_MULTILINE or DartTokenKind.FLAG_TRIPLE_QUOTE or
                        (if (isRaw) DartTokenKind.FLAG_RAW_STRING else 0)
                    if ((tokExtra and DartTokenKind.FLAG_UNTERMINATED) == 0) {
                        ctx = CTX_NORMAL
                    } else if (end < src.length) {
                        tokExtra = tokExtra and DartTokenKind.FLAG_UNTERMINATED.inv()
                    }
                }

                R_LBRACE -> {
                    if (interpDepth > 0) interpBraces!![interpDepth - 1]++
                    tokKind = DartTokenKind.LBRACE; tokEnd = p + 1
                }

                R_RBRACE -> {
                    if (interpDepth > 0) {
                        val top = interpDepth - 1
                        val b = interpBraces!![top]
                        if (b == 0) {
                            tokenCount = count
                            p = handleInterpCloseSlow(src, p, end, precededByNewline)
                            count = tokenCount
                            if (rawCap != cap) {
                                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                            }
                            precededByNewline = false
                            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                            continue
                        } else {
                            interpBraces!![top] = b - 1
                        }
                    }
                    tokKind = DartTokenKind.RBRACE; tokEnd = p + 1
                }

                R_LPAREN -> { tokKind = DartTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = DartTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACK -> { tokKind = DartTokenKind.LBRACK; tokEnd = p + 1 }
                R_RBRACK -> { tokKind = DartTokenKind.RBRACK; tokEnd = p + 1 }
                R_COMMA -> { tokKind = DartTokenKind.COMMA; tokEnd = p + 1 }
                R_SEMI -> { tokKind = DartTokenKind.SEMI; tokEnd = p + 1 }
                R_COLON -> { tokKind = DartTokenKind.COLON; tokEnd = p + 1 }
                R_AT -> { tokKind = DartTokenKind.AT; tokEnd = p + 1 }
                R_HASH -> { tokKind = DartTokenKind.HASH; tokEnd = p + 1 }

                R_DOT -> {
                    if (p + 1 < end && src[p + 1] == '.') {
                        if (p + 2 < end && src[p + 2] == '.') {
                            if (p + 3 < end && src[p + 3] == '?') {
                                tokKind = DartTokenKind.SPREAD_NULL; tokEnd = p + 4
                            } else {
                                tokKind = DartTokenKind.SPREAD; tokEnd = p + 3
                            }
                        } else {
                            tokKind = DartTokenKind.CASCADE; tokEnd = p + 2
                        }
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = DartTokenKind.NUMBER_LITERAL; tokEnd = scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        tokKind = DartTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_QUESTION -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '.' -> if (p + 2 < end && src[p + 2] == '.') {
                            tokKind = DartTokenKind.QUESTION_CASCADE; tokEnd = p + 3
                        } else {
                            tokKind = DartTokenKind.QUESTION_DOT; tokEnd = p + 2
                        }
                        '?' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = DartTokenKind.QUESTION_QUESTION_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = DartTokenKind.QUESTION_QUESTION; tokEnd = p + 2
                        }
                        else -> { tokKind = DartTokenKind.QUESTION; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { tokKind = DartTokenKind.PLUS_PLUS; tokEnd = p + 2 }
                        '=' -> { tokKind = DartTokenKind.PLUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.PLUS; tokEnd = p + 1 }
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '-' -> { tokKind = DartTokenKind.MINUS_MINUS; tokEnd = p + 2 }
                        '=' -> { tokKind = DartTokenKind.MINUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_STAR -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) DartTokenKind.STAR_ASSIGN else DartTokenKind.STAR
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_PERCENT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) DartTokenKind.PERCENT_ASSIGN else DartTokenKind.PERCENT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_CARET -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) DartTokenKind.CARET_ASSIGN else DartTokenKind.CARET
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_BANG -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) DartTokenKind.NEQ else DartTokenKind.BANG
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_EQ -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = DartTokenKind.EQ; tokEnd = p + 2 }
                        '>' -> { tokKind = DartTokenKind.ARROW; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.ASSIGN; tokEnd = p + 1 }
                    }
                }

                R_TILDE -> {
                    if (p + 1 < end && src[p + 1] == '/') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = DartTokenKind.TILDE_SLASH_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = DartTokenKind.TILDE_SLASH; tokEnd = p + 2
                        }
                    } else {
                        tokKind = DartTokenKind.TILDE; tokEnd = p + 1
                    }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> { tokKind = DartTokenKind.LAND; tokEnd = p + 2 }
                        '=' -> { tokKind = DartTokenKind.AMP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.AMP; tokEnd = p + 1 }
                    }
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> { tokKind = DartTokenKind.LOR; tokEnd = p + 2 }
                        '=' -> { tokKind = DartTokenKind.PIPE_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = DartTokenKind.PIPE; tokEnd = p + 1 }
                    }
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = DartTokenKind.LTE; tokEnd = p + 2 }
                        '<' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = DartTokenKind.SHL_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = DartTokenKind.SHL; tokEnd = p + 2
                        }
                        else -> { tokKind = DartTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = DartTokenKind.GTE; tokEnd = p + 2 }
                        '>' -> {
                            val n2 = if (p + 2 < end) src[p + 2] else '\u0000'
                            if (n2 == '>') {
                                if (p + 3 < end && src[p + 3] == '=') {
                                    tokKind = DartTokenKind.USHR_ASSIGN; tokEnd = p + 4
                                } else {
                                    tokKind = DartTokenKind.USHR; tokEnd = p + 3
                                }
                            } else if (n2 == '=') {
                                tokKind = DartTokenKind.SHR_ASSIGN; tokEnd = p + 3
                            } else {
                                tokKind = DartTokenKind.SHR; tokEnd = p + 2
                            }
                        }
                        else -> { tokKind = DartTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = DartTokenKind.IDENTIFIER
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = DartTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                else -> { tokKind = DartTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count >= cap) {
                tokenCount = count
                growOutArrays(1)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) DartTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = (tokKind == DartTokenKind.BLOCK_COMMENT || tokKind == DartTokenKind.DOC_COMMENT) &&
                (tokExtra and DartTokenKind.FLAG_MULTILINE) != 0
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = nlFlag or tokExtra
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags
        tokenCount = count
        val outMode = when (ctx) {
            CTX_BLOCK_COMMENT -> MODE_BLOCK_COMMENT
            CTX_TRIPLE_SINGLE -> MODE_TRIPLE_SINGLE
            CTX_TRIPLE_DOUBLE -> MODE_TRIPLE_DOUBLE
            CTX_RAW_TRIPLE_SINGLE -> MODE_RAW_TRIPLE_SINGLE
            CTX_RAW_TRIPLE_DOUBLE -> MODE_RAW_TRIPLE_DOUBLE
            else -> MODE_NORMAL
        }
        val hash = if (outMode == MODE_BLOCK_COMMENT) commentDepth.toLong() else outMode.toLong()
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = hash, primaryMode = outMode)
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

    private fun tryScanSimpleStringFast(src: String, start: Int, end: Int, quote: Char): Int {
        var p = start
        while (p < end) {
            val c = src[p]
            if (c == quote) return p + 1
            if (c == '\\' || c == '$' || c == '\n' || c == '\r') return -1
            p++
        }
        return -1
    }

    private fun handleStringSlow(
        src: String,
        start: Int,
        end: Int,
        quote: Char,
        isTriple: Boolean,
        nlBefore: Boolean
    ): Long {
        val bodyStart = start + (if (isTriple) 3 else 1)
        val packed = scanStringSegment(src, start, bodyStart, end, quote, isTriple, nlBefore)
        val nextPos = (packed ushr 32).toInt()
        val low = packed.toInt()
        val outCtx = if ((low and 2) != 0 && isTriple && end < src.length) {
            if (quote == '\'') CTX_TRIPLE_SINGLE else CTX_TRIPLE_DOUBLE
        } else {
            CTX_NORMAL
        }
        return (nextPos.toLong() shl 32) or ((outCtx.toLong() and 7L) shl 1) or (low and 1).toLong()
    }

    private fun handleInterpCloseSlow(src: String, closeBracePos: Int, end: Int, nlBefore: Boolean): Int {
        val top = --interpDepth
        val quote = interpQuotes!![top]
        val isTriple = interpTriple!![top]
        val nlFlag = if (nlBefore) DartTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        appendOutToken(DartTokenKind.INTERP_END, closeBracePos, closeBracePos + 1, nlFlag)
        val packed = scanStringSegment(src, closeBracePos + 1, closeBracePos + 1, end, quote, isTriple, false)
        return (packed ushr 32).toInt()
    }

    private fun scanStringSegment(
        src: String,
        segStart: Int,
        scanFrom: Int,
        end: Int,
        quote: Char,
        isTriple: Boolean,
        nlBefore: Boolean
    ): Long {
        val clsTbl = DART_CHAR_CLASSES.raw()
        var p = scanFrom
        var curSegStart = segStart
        var multiline = false
        var closed = false
        var hasInterp = segStart == scanFrom && segStart > 0 && src[segStart - 1] == '}'
        var curNl = if (nlBefore) DartTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0

        while (p < end) {
            val ch = src[p]
            if (!isTriple && (ch == '\n' || ch == '\r')) break
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '\\' && p + 1 < end) {
                p += 2
                continue
            }
            if (ch == '$' && p + 1 < end) {
                val next = src[p + 1]
                if (next == '{') {
                    if (p > curSegStart) {
                        appendOutToken(DartTokenKind.STRING_PART, curSegStart, p, curNl)
                        curNl = 0
                    }
                    appendOutToken(DartTokenKind.INTERP_START, p, p + 2, curNl)
                    pushInterp(quote, isTriple)
                    return ((p + 2).toLong() shl 32)
                } else if (next.code < 128 && (clsTbl[next.code].toInt() and DART_MASK_IDENT_START) != 0) {
                    hasInterp = true
                    if (p > curSegStart) {
                        appendOutToken(DartTokenKind.STRING_PART, curSegStart, p, curNl)
                        curNl = 0
                    }
                    appendOutToken(DartTokenKind.INTERP_START, p, p + 1, curNl)
                    curNl = 0
                    val idStart = p + 1
                    var idEnd = idStart + 1
                    while (idEnd < end && src[idEnd].code < 128 && (clsTbl[src[idEnd].code].toInt() and DART_MASK_IDENT_PART) != 0) {
                        idEnd++
                    }
                    appendOutToken(DartTokenKind.IDENTIFIER, idStart, idEnd, 0)
                    p = idEnd
                    curSegStart = idEnd
                    continue
                }
            }
            if (ch == quote) {
                if (isTriple) {
                    if (p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                        p += 3
                        closed = true
                        break
                    }
                } else {
                    p++
                    closed = true
                    break
                }
            }
            p++
        }

        var flags = curNl
        if (isTriple) flags = flags or DartTokenKind.FLAG_TRIPLE_QUOTE
        if (multiline) flags = flags or DartTokenKind.FLAG_MULTILINE
        val untermBit = if (!closed) {
            if (!(isTriple && end < src.length)) flags = flags or DartTokenKind.FLAG_UNTERMINATED
            2
        } else {
            0
        }
        val kind = if (hasInterp || segStart == p) DartTokenKind.STRING_PART else DartTokenKind.STRING_LITERAL
        if (p > curSegStart || !hasInterp) {
            appendOutToken(kind, curSegStart, p, flags)
        }
        return (p.toLong() shl 32) or untermBit.toLong()
    }

    private fun pushInterp(quote: Char, isTriple: Boolean) {
        val d = interpDepth
        var qArr = interpQuotes
        var tArr = interpTriple
        var bArr = interpBraces
        if (qArr == null) {
            qArr = CharArray(4)
            tArr = BooleanArray(4)
            bArr = IntArray(4)
            interpQuotes = qArr; interpTriple = tArr; interpBraces = bArr
        } else if (d == qArr.size) {
            val nc = d shl 1
            qArr = qArr.copyOf(nc); tArr = tArr!!.copyOf(nc); bArr = bArr!!.copyOf(nc)
            interpQuotes = qArr; interpTriple = tArr; interpBraces = bArr
        }
        qArr[d] = quote
        tArr!![d] = isTriple
        bArr!![d] = 0
        interpDepth = d + 1
    }

    private fun scanRawStringEndAndFlags(src: String, start: Int, end: Int): Long {
        val quote = src[start + 1]
        val isTriple = start + 3 < end && src[start + 2] == quote && src[start + 3] == quote
        var p = start + (if (isTriple) 4 else 2)
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (!isTriple && (ch == '\n' || ch == '\r')) break
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == quote) {
                if (isTriple) {
                    if (p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                        p += 3
                        closed = true
                        break
                    }
                } else {
                    p++
                    closed = true
                    break
                }
            }
            p++
        }
        var flags = DartTokenKind.FLAG_RAW_STRING
        if (isTriple) flags = flags or DartTokenKind.FLAG_TRIPLE_QUOTE
        if (multiline) flags = flags or DartTokenKind.FLAG_MULTILINE
        if (!closed) flags = flags or DartTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanTripleCont(src: String, start: Int, end: Int, quote: Char, isRaw: Boolean): Long {
        var p = start
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (ch == quote && p + 2 < end && src[p + 1] == quote && src[p + 2] == quote) {
                p += 3
                closed = true
                break
            }
            if (!isRaw && ch == '\\' && p + 1 < end) p += 2 else p++
        }
        val extra = if (closed) 0 else DartTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanNestedBlockComment(src: String, start: Int, end: Int, initialDepth: Int): Long {
        var p = start
        var depth = initialDepth
        var hasNl = 0
        while (p < end && depth > 0) {
            val ch = src[p]
            if (ch == '/' && p + 1 < end && src[p + 1] == '*') {
                depth++; p += 2
            } else if (ch == '*' && p + 1 < end && src[p + 1] == '/') {
                depth--; p += 2
            } else {
                if (ch == '\n' || ch == '\r') hasNl = 1
                p++
            }
        }
        return (p.toLong() shl 32) or ((depth shl 1) or hasNl).toLong()
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and DART_MASK_IDENT_PART) != 0) q++ else break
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
        if (src[p] == '0' && p + 1 < end && (src[p + 1] == 'x' || src[p + 1] == 'X')) {
            p += 2
            while (p < end) {
                val ch = src[p]
                if ((ch.code < 256 && (clsTbl[ch.code].toInt() and DART_MASK_HEX) != 0) || ch == '_') p++ else break
            }
            return p
        }
        if (src[p] != '.') {
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p + 1 < end && src[p] == '.' && src[p + 1] in '0'..'9') {
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        return p
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_TRIPLE_SINGLE: Int = 2
        const val MODE_TRIPLE_DOUBLE: Int = 3
        const val MODE_RAW_TRIPLE_SINGLE: Int = 4
        const val MODE_RAW_TRIPLE_DOUBLE: Int = 5

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
