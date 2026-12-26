package com.nexustools.knode.ast.java

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstTokenCategory

private const val JAVA_MASK_IDENT_START: Int = 1
private const val JAVA_MASK_IDENT_PART: Int = 2
private const val JAVA_MASK_HEX: Int = 4
private const val JAVA_MASK_WS: Int = 8
private const val JAVA_MASK_NL: Int = 16
private const val JAVA_MASK_NUM_SPECIAL: Int = 32

private val JAVA_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(JAVA_MASK_IDENT_START or JAVA_MASK_IDENT_PART, 'a'..'z')
    .add(JAVA_MASK_IDENT_START or JAVA_MASK_IDENT_PART, 'A'..'Z')
    .add(JAVA_MASK_IDENT_START or JAVA_MASK_IDENT_PART, "_$")
    .add(JAVA_MASK_IDENT_PART, '0'..'9')
    .add(JAVA_MASK_HEX, '0'..'9')
    .add(JAVA_MASK_HEX, 'a'..'f')
    .add(JAVA_MASK_HEX, 'A'..'F')
    .add(JAVA_MASK_WS, " \t\u000B\u000C\n\r")
    .add(JAVA_MASK_NL, "\n\r")
    .add(JAVA_MASK_NUM_SPECIAL, ".eEpP_xXbBlLfFdD")
    .build()

private val JAVA_CAT_ORDINAL_LUT: IntArray = IntArray(256) { k ->
    JavaTokenKind.categoryOf(k).ordinal and JavaTokenKind.CATEGORY_MASK
}

private val JAVA_CAT_COMMENT: Int = AstTokenCategory.COMMENT.ordinal and JavaTokenKind.CATEGORY_MASK
private val JAVA_CAT_DOC_COMMENT: Int = AstTokenCategory.DOC_COMMENT.ordinal and JavaTokenKind.CATEGORY_MASK

private val JAVA_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("do", JavaTokenKind.KW_DO)
    .add("if", JavaTokenKind.KW_IF)
    .add("to", JavaTokenKind.KW_TO)
    .add("for", JavaTokenKind.KW_FOR)
    .add("int", JavaTokenKind.KW_INT)
    .add("new", JavaTokenKind.KW_NEW)
    .add("try", JavaTokenKind.KW_TRY)
    .add("var", JavaTokenKind.KW_VAR)
    .add("byte", JavaTokenKind.KW_BYTE)
    .add("case", JavaTokenKind.KW_CASE)
    .add("char", JavaTokenKind.KW_CHAR)
    .add("else", JavaTokenKind.KW_ELSE)
    .add("enum", JavaTokenKind.KW_ENUM)
    .add("long", JavaTokenKind.KW_LONG)
    .add("null", JavaTokenKind.KW_NULL)
    .add("open", JavaTokenKind.KW_OPEN)
    .add("this", JavaTokenKind.KW_THIS)
    .add("true", JavaTokenKind.KW_TRUE)
    .add("uses", JavaTokenKind.KW_USES)
    .add("void", JavaTokenKind.KW_VOID)
    .add("when", JavaTokenKind.KW_WHEN)
    .add("with", JavaTokenKind.KW_WITH)
    .add("break", JavaTokenKind.KW_BREAK)
    .add("class", JavaTokenKind.KW_CLASS)
    .add("catch", JavaTokenKind.KW_CATCH)
    .add("final", JavaTokenKind.KW_FINAL)
    .add("float", JavaTokenKind.KW_FLOAT)
    .add("false", JavaTokenKind.KW_FALSE)
    .add("opens", JavaTokenKind.KW_OPENS)
    .add("short", JavaTokenKind.KW_SHORT)
    .add("super", JavaTokenKind.KW_SUPER)
    .add("throw", JavaTokenKind.KW_THROW)
    .add("while", JavaTokenKind.KW_WHILE)
    .add("yield", JavaTokenKind.KW_YIELD)
    .add("assert", JavaTokenKind.KW_ASSERT)
    .add("double", JavaTokenKind.KW_DOUBLE)
    .add("import", JavaTokenKind.KW_IMPORT)
    .add("module", JavaTokenKind.KW_MODULE)
    .add("native", JavaTokenKind.KW_NATIVE)
    .add("public", JavaTokenKind.KW_PUBLIC)
    .add("record", JavaTokenKind.KW_RECORD)
    .add("return", JavaTokenKind.KW_RETURN)
    .add("static", JavaTokenKind.KW_STATIC)
    .add("sealed", JavaTokenKind.KW_SEALED)
    .add("switch", JavaTokenKind.KW_SWITCH)
    .add("throws", JavaTokenKind.KW_THROWS)
    .add("boolean", JavaTokenKind.KW_BOOLEAN)
    .add("default", JavaTokenKind.KW_DEFAULT)
    .add("extends", JavaTokenKind.KW_EXTENDS)
    .add("exports", JavaTokenKind.KW_EXPORTS)
    .add("finally", JavaTokenKind.KW_FINALLY)
    .add("package", JavaTokenKind.KW_PACKAGE)
    .add("private", JavaTokenKind.KW_PRIVATE)
    .add("permits", JavaTokenKind.KW_PERMITS)
    .add("abstract", JavaTokenKind.KW_ABSTRACT)
    .add("continue", JavaTokenKind.KW_CONTINUE)
    .add("provides", JavaTokenKind.KW_PROVIDES)
    .add("requires", JavaTokenKind.KW_REQUIRES)
    .add("strictfp", JavaTokenKind.KW_STRICTFP)
    .add("volatile", JavaTokenKind.KW_VOLATILE)
    .add("interface", JavaTokenKind.KW_INTERFACE)
    .add("protected", JavaTokenKind.KW_PROTECTED)
    .add("transient", JavaTokenKind.KW_TRANSIENT)
    .add("implements", JavaTokenKind.KW_IMPLEMENTS)
    .add("instanceof", JavaTokenKind.KW_INSTANCEOF)
    .add("transitive", JavaTokenKind.KW_TRANSITIVE)
    .add("synchronized", JavaTokenKind.KW_SYNCHRONIZED)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_DOC_COMMENT: Int = 2
private const val CTX_TEXT_BLOCK: Int = 3

// Contiguous route IDs 0..34 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_SLASH: Int = 3
private const val R_DQUOTE: Int = 4
private const val R_SQUOTE: Int = 5
private const val R_AT: Int = 6
private const val R_LPAREN: Int = 7
private const val R_RPAREN: Int = 8
private const val R_LBRACE: Int = 9
private const val R_RBRACE: Int = 10
private const val R_LBRACKET: Int = 11
private const val R_RBRACKET: Int = 12
private const val R_SEMI: Int = 13
private const val R_COMMA: Int = 14
private const val R_DOT: Int = 15
private const val R_COLON: Int = 16
private const val R_TILDE: Int = 17
private const val R_QUESTION: Int = 18
private const val R_EQ: Int = 19
private const val R_BANG: Int = 20
private const val R_MINUS: Int = 21
private const val R_PLUS: Int = 22
private const val R_STAR: Int = 23
private const val R_PERCENT: Int = 24
private const val R_LT: Int = 25
private const val R_GT: Int = 26
private const val R_AMP: Int = 27
private const val R_PIPE: Int = 28
private const val R_CARET: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31
private const val R_CONT_BLOCK_COMMENT: Int = 32
private const val R_CONT_DOC_COMMENT: Int = 33
private const val R_CONT_TEXT_BLOCK: Int = 34

private val JAVA_ROUTES: LexRouteTable = LexRouteTableBuilder(4)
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
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('@', R_AT)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route(';', R_SEMI)
        route(',', R_COMMA)
        route('.', R_DOT)
        route(':', R_COLON)
        route('~', R_TILDE)
        route('?', R_QUESTION)
        route('=', R_EQ)
        route('!', R_BANG)
        route('-', R_MINUS)
        route('+', R_PLUS)
        route('*', R_STAR)
        route('%', R_PERCENT)
        route('<', R_LT)
        route('>', R_GT)
        route('&', R_AMP)
        route('|', R_PIPE)
        route('^', R_CARET)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_DOC_COMMENT) {
        default(R_CONT_DOC_COMMENT)
        nonLatin1(R_CONT_DOC_COMMENT)
    }
    .context(CTX_TEXT_BLOCK) {
        default(R_CONT_TEXT_BLOCK)
        nonLatin1(R_CONT_TEXT_BLOCK)
    }
    .build()

internal class JavaLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    var rawKinds: IntArray = EMPTY_INT_ARRAY
        private set
    var rawStarts: IntArray = EMPTY_INT_ARRAY
        private set
    var rawEnds: IntArray = EMPTY_INT_ARRAY
        private set
    var rawFlags: IntArray = EMPTY_INT_ARRAY
        private set
    private var rawCap: Int = 0
    var tokenCount: Int = 0
        private set
    var hasComments: Boolean = false
        private set
    var errorIndices: IntArray? = null
        private set
    var errorCount: Int = 0
        private set
    var commentFoldIndices: IntArray? = null
        private set
    var commentFoldCount: Int = 0
        private set

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount)
    }

    fun tokenizeRange(
        startOffset: Int,
        endOffset: Int,
        lineIndex: Int,
        initialState: AstLineLexState?
    ): Pair<TokenBuffer, AstLineLexState> {
        val span = endOffset - startOffset
        val cap = ((span ushr 1) + 16).coerceAtLeast(16)
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, lineIndex, cap)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount) to endState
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
        val clsTbl = JAVA_CHAR_CLASSES.raw()
        val catLut = JAVA_CAT_ORDINAL_LUT
        val routes = JAVA_ROUTES.raw()
        val fallback = JAVA_ROUTES.rawNonLatin1()
        val dfaCls = JAVA_KW_DFA.rawCharClass()
        val dfaTrans = JAVA_KW_DFA.rawTrans()
        val dfaAccept = JAVA_KW_DFA.rawAccept()
        val dfaClasses = JAVA_KW_DFA.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap

        var p = startOffset
        var budgetOps = 0
        var precededByNewline = false

        hasComments = false
        errorIndices = null
        errorCount = 0
        commentFoldIndices = null
        commentFoldCount = 0

        var ctx = CTX_NORMAL
        if (initialState != null) {
            when (initialState.primaryMode) {
                MODE_BLOCK_COMMENT -> ctx = CTX_BLOCK_COMMENT
                MODE_DOC_COMMENT -> ctx = CTX_DOC_COMMENT
                MODE_TEXT_BLOCK -> ctx = CTX_TEXT_BLOCK
            }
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
                    if ((clsTbl[c].toInt() and JAVA_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and JAVA_MASK_WS) == 0) break
                        if ((mask and JAVA_MASK_NL) != 0) precededByNewline = true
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
                        if (ch >= 128 || (clsTbl[ch].toInt() and JAVA_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    if (q - p == 3 && c == 'n'.code && q + 7 <= end &&
                        src[p + 1] == 'o' && src[p + 2] == 'n' &&
                        src.regionMatches(q, "-sealed", 0, 7) &&
                        (q + 7 == end || !isJavaIdentPartChar(src[q + 7], clsTbl))
                    ) {
                        tokKind = JavaTokenKind.KW_NON_SEALED
                        tokEnd = q + 7
                    } else {
                        val acc = dfaAccept[st]
                        tokKind = if (acc >= 0) acc else JavaTokenKind.IDENT
                        tokEnd = q
                    }
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and JAVA_MASK_NUM_SPECIAL) != 0) {
                            scanNumberEnd(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = JavaTokenKind.NUMBER
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = JavaTokenKind.COMMENT; tokEnd = q
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        tokenCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, isDoc, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        p = (packed ushr 32).toInt()
                        if ((packed and 2L) == 0L) {
                            ctx = if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
                            break
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (n1 == '=') {
                        tokKind = JavaTokenKind.SLASH_ASSIGN; tokEnd = p + 2
                    } else {
                        tokKind = JavaTokenKind.SLASH; tokEnd = p + 1
                    }
                }

                R_DQUOTE -> {
                    if (p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                        tokenCount = count
                        val packed = handleTextBlockSlow(src, tokStart, p + 3, end, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        p = (packed ushr 32).toInt()
                        if ((packed and 2L) == 0L) {
                            ctx = CTX_TEXT_BLOCK
                            break
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else {
                        val packed = scanQuotedLiteralEndAndFlags(src, p, end, '"')
                        tokKind = JavaTokenKind.STRING
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                    }
                }

                R_SQUOTE -> {
                    val packed = scanQuotedLiteralEndAndFlags(src, p, end, '\'')
                    tokKind = JavaTokenKind.CHAR
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_AT -> { tokKind = JavaTokenKind.AT; tokEnd = p + 1 }
                R_LPAREN -> { tokKind = JavaTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = JavaTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = JavaTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = JavaTokenKind.RBRACE; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = JavaTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = JavaTokenKind.RBRACKET; tokEnd = p + 1 }
                R_SEMI -> { tokKind = JavaTokenKind.SEMI; tokEnd = p + 1 }
                R_COMMA -> { tokKind = JavaTokenKind.COMMA; tokEnd = p + 1 }
                R_TILDE -> { tokKind = JavaTokenKind.TILDE; tokEnd = p + 1 }
                R_QUESTION -> { tokKind = JavaTokenKind.QUESTION; tokEnd = p + 1 }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = JavaTokenKind.ELLIPSIS; tokEnd = p + 3
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = JavaTokenKind.NUMBER; tokEnd = scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        tokKind = JavaTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_COLON -> {
                    val dbl = p + 1 < end && src[p + 1] == ':'
                    tokKind = if (dbl) JavaTokenKind.DOUBLE_COLON else JavaTokenKind.COLON
                    tokEnd = if (dbl) p + 2 else p + 1
                }

                R_EQ -> {
                    val dbl = p + 1 < end && src[p + 1] == '='
                    tokKind = if (dbl) JavaTokenKind.EQ else JavaTokenKind.ASSIGN
                    tokEnd = if (dbl) p + 2 else p + 1
                }

                R_BANG -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaTokenKind.NEQ else JavaTokenKind.BANG
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = JavaTokenKind.ARROW; tokEnd = p + 2 }
                        '-' -> { tokKind = JavaTokenKind.MINUS_MINUS; tokEnd = p + 2 }
                        '=' -> { tokKind = JavaTokenKind.MINUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { tokKind = JavaTokenKind.PLUS_PLUS; tokEnd = p + 2 }
                        '=' -> { tokKind = JavaTokenKind.PLUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaTokenKind.PLUS; tokEnd = p + 1 }
                    }
                }

                R_STAR -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaTokenKind.STAR_ASSIGN else JavaTokenKind.STAR
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_PERCENT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaTokenKind.PERCENT_ASSIGN else JavaTokenKind.PERCENT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '<' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaTokenKind.SHL_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaTokenKind.SHL; tokEnd = p + 2
                        }
                        '=' -> { tokKind = JavaTokenKind.LTE; tokEnd = p + 2 }
                        else -> { tokKind = JavaTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '>') {
                        val n2 = if (p + 2 < end) src[p + 2] else '\u0000'
                        if (n2 == '>') {
                            if (p + 3 < end && src[p + 3] == '=') {
                                tokKind = JavaTokenKind.USHR_ASSIGN; tokEnd = p + 4
                            } else {
                                tokKind = JavaTokenKind.USHR; tokEnd = p + 3
                            }
                        } else if (n2 == '=') {
                            tokKind = JavaTokenKind.SHR_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaTokenKind.SHR; tokEnd = p + 2
                        }
                    } else if (n1 == '=') {
                        tokKind = JavaTokenKind.GTE; tokEnd = p + 2
                    } else {
                        tokKind = JavaTokenKind.GT; tokEnd = p + 1
                    }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> { tokKind = JavaTokenKind.AND_AND; tokEnd = p + 2 }
                        '=' -> { tokKind = JavaTokenKind.AMP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaTokenKind.AMP; tokEnd = p + 1 }
                    }
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> { tokKind = JavaTokenKind.OR_OR; tokEnd = p + 2 }
                        '=' -> { tokKind = JavaTokenKind.PIPE_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaTokenKind.PIPE; tokEnd = p + 1 }
                    }
                }

                R_CARET -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaTokenKind.CARET_ASSIGN else JavaTokenKind.CARET
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = JavaTokenKind.IDENT
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = JavaTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                R_CONT_BLOCK_COMMENT, R_CONT_DOC_COMMENT -> {
                    val isDoc = route == R_CONT_DOC_COMMENT
                    tokenCount = count
                    val packed = handleBlockCommentSlow(src, tokStart, p, end, isDoc, precededByNewline)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    p = (packed ushr 32).toInt()
                    if ((packed and 2L) == 0L) break
                    ctx = CTX_NORMAL
                    continue
                }

                R_CONT_TEXT_BLOCK -> {
                    tokenCount = count
                    val packed = handleTextBlockSlow(src, tokStart, p, end, precededByNewline)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    p = (packed ushr 32).toInt()
                    if ((packed and 2L) == 0L) break
                    ctx = CTX_NORMAL
                    continue
                }

                else -> {
                    tokKind = JavaTokenKind.INVALID; tokEnd = p + 1
                }
            }

            // Single shared emit site for all single-token arms
            if (count + 1 >= cap) {
                tokenCount = count
                growOutArrays(2)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) JavaTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = false
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            val packedFlags = if (tokKind == JavaTokenKind.COMMENT || tokKind == JavaTokenKind.DOC_COMMENT) {
                hasComments = true
                if ((tokExtra and JavaTokenKind.FLAG_MULTILINE) != 0) recordCommentFoldIndex(count)
                (if (tokKind == JavaTokenKind.DOC_COMMENT) JAVA_CAT_DOC_COMMENT else JAVA_CAT_COMMENT) or nlFlag or tokExtra
            } else {
                catLut[tokKind] or nlFlag or tokExtra
            }
            flags[count] = packedFlags
            if (tokKind == JavaTokenKind.INVALID || (tokExtra and JavaTokenKind.FLAG_UNTERMINATED) != 0) {
                recordErrorIndex(count)
            }
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        kinds[count] = JavaTokenKind.EOF
        starts[count] = end
        ends[count] = end
        flags[count] = 0
        rawKinds = kinds
        rawStarts = starts
        rawEnds = ends
        rawFlags = flags
        tokenCount = count

        val mode = when (ctx) {
            CTX_DOC_COMMENT -> MODE_DOC_COMMENT
            CTX_BLOCK_COMMENT -> MODE_BLOCK_COMMENT
            CTX_TEXT_BLOCK -> MODE_TEXT_BLOCK
            else -> MODE_NORMAL
        }
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = mode.toLong(), primaryMode = mode)
    }

    private fun growOutArrays(minExtra: Int) {
        val needed = tokenCount + minExtra + 1
        var newCap = (rawCap shl 1).coerceAtLeast(16)
        while (newCap < needed) newCap = newCap shl 1
        rawKinds = rawKinds.copyOf(newCap)
        rawStarts = rawStarts.copyOf(newCap)
        rawEnds = rawEnds.copyOf(newCap)
        rawFlags = rawFlags.copyOf(newCap)
        rawCap = newCap
    }

    private fun appendOutToken(kind: Int, start: Int, end: Int, fullFlags: Int): Int {
        val c = tokenCount
        if (c + 1 >= rawCap) growOutArrays(2)
        rawKinds[c] = kind
        rawStarts[c] = start
        rawEnds[c] = end
        rawFlags[c] = fullFlags
        tokenCount = c + 1
        return c
    }

    private fun isJavaIdentPartChar(ch: Char, clsTbl: ByteArray): Boolean {
        val code = ch.code
        return if (code < 128) (clsTbl[code].toInt() and JAVA_MASK_IDENT_PART) != 0 else ch.isLetterOrDigit()
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and JAVA_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
    }

    private fun handleBlockCommentSlow(
        src: String,
        tokStart: Int,
        scanFrom: Int,
        end: Int,
        isDoc: Boolean,
        nlBefore: Boolean
    ): Long {
        var p = scanFrom
        var closed = false
        var hasNl = false
        while (p < end) {
            val c = src[p]
            if (c == '*' && p + 1 < end && src[p + 1] == '/') {
                p += 2
                closed = true
                break
            }
            if (c == '\n' || c == '\r') hasNl = true
            p++
        }
        if (p > tokStart) {
            val nlFlag = if (nlBefore) JavaTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            val cFlags = nlFlag or JavaTokenKind.FLAG_MULTILINE or
                (if (isDoc) JavaTokenKind.FLAG_DOC_COMMENT else 0) or
                (if (closed) 0 else JavaTokenKind.FLAG_UNTERMINATED)
            val cKind = if (isDoc) JavaTokenKind.DOC_COMMENT else JavaTokenKind.COMMENT
            val catBits = if (isDoc) JAVA_CAT_DOC_COMMENT else JAVA_CAT_COMMENT
            val idx = appendOutToken(cKind, tokStart, p, catBits or cFlags)
            hasComments = true
            recordCommentFoldIndex(idx)
            if (!closed) recordErrorIndex(idx)
        }
        val low = (if (hasNl) 1L else 0L) or (if (closed) 2L else 0L)
        return (p.toLong() shl 32) or low
    }

    private fun handleTextBlockSlow(
        src: String,
        tokStart: Int,
        scanFrom: Int,
        end: Int,
        nlBefore: Boolean
    ): Long {
        var p = scanFrom
        var closed = false
        var hasNl = false
        while (p < end) {
            val c = src[p]
            if (c == '\\') {
                p++
                if (p < end) p++
            } else if (c == '"' && p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                p += 3
                closed = true
                break
            } else {
                if (c == '\n' || c == '\r') hasNl = true
                p++
            }
        }
        val nlFlag = if (nlBefore) JavaTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        val tFlags = nlFlag or JavaTokenKind.FLAG_TEXT_BLOCK or JavaTokenKind.FLAG_MULTILINE or
            (if (closed) 0 else JavaTokenKind.FLAG_UNTERMINATED)
        val idx = appendOutToken(
            JavaTokenKind.TEXT_BLOCK,
            tokStart,
            p,
            JAVA_CAT_ORDINAL_LUT[JavaTokenKind.TEXT_BLOCK] or tFlags
        )
        if (!closed) recordErrorIndex(idx)
        val low = (if (hasNl) 1L else 0L) or (if (closed) 2L else 0L)
        return (p.toLong() shl 32) or low
    }

    private fun scanQuotedLiteralEndAndFlags(src: String, start: Int, end: Int, quote: Char): Long {
        var p = start + 1
        var extra = 0
        var closed = false
        while (p < end) {
            val c = src[p]
            if (c == quote) {
                p++
                closed = true
                break
            } else if (c == '\\') {
                extra = extra or JavaTokenKind.FLAG_ESCAPED
                p++
                if (p < end && src[p] != '\n' && src[p] != '\r') p++
            } else if (c == '\n' || c == '\r') {
                break
            } else {
                p++
            }
        }
        if (!closed) extra = extra or JavaTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanNumberEnd(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < end) {
                        val ch = src[p]
                        val code = ch.code
                        if ((code < 128 && (clsTbl[code].toInt() and JAVA_MASK_HEX) != 0) || ch == '_') p++ else break
                    }
                    if (p < end && src[p] == '.') {
                        p++
                        while (p < end) {
                            val ch = src[p]
                            val code = ch.code
                            if ((code < 128 && (clsTbl[code].toInt() and JAVA_MASK_HEX) != 0) || ch == '_') p++ else break
                        }
                    }
                    if (p < end && (src[p] == 'p' || src[p] == 'P')) {
                        p++
                        if (p < end && (src[p] == '+' || src[p] == '-')) p++
                        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
                    }
                    return consumeNumberSuffixAt(src, p, end)
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    return consumeNumberSuffixAt(src, p, end)
                }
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
        return consumeNumberSuffixAt(src, p, end)
    }

    private fun consumeNumberSuffixAt(src: String, startP: Int, end: Int): Int {
        var p = startP
        if (p < end) {
            val c = src[p]
            if (c == 'L' || c == 'l' || c == 'f' || c == 'F' || c == 'd' || c == 'D') p++
        }
        return p
    }

    private fun recordErrorIndex(idx: Int) {
        var arr = errorIndices
        val c = errorCount
        if (arr == null) {
            arr = IntArray(8)
            errorIndices = arr
        } else if (c == arr.size) {
            arr = arr.copyOf(c shl 1)
            errorIndices = arr
        }
        arr[c] = idx
        errorCount = c + 1
    }

    private fun recordCommentFoldIndex(idx: Int) {
        var arr = commentFoldIndices
        val c = commentFoldCount
        if (arr == null) {
            arr = IntArray(16)
            commentFoldIndices = arr
        } else if (c == arr.size) {
            arr = arr.copyOf(c shl 1)
            commentFoldIndices = arr
        }
        arr[c] = idx
        commentFoldCount = c + 1
    }

    private companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_DOC_COMMENT: Int = 2
        const val MODE_TEXT_BLOCK: Int = 3

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
