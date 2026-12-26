package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstTokenCategory

private const val KT_MASK_IDENT_START: Int = 1
private const val KT_MASK_IDENT_PART: Int = 2
private const val KT_MASK_HEX: Int = 4
private const val KT_MASK_WS: Int = 8
private const val KT_MASK_NL: Int = 16
private const val KT_MASK_NUM_SPECIAL: Int = 32

private val KT_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(KT_MASK_IDENT_START or KT_MASK_IDENT_PART, 'a'..'z')
    .add(KT_MASK_IDENT_START or KT_MASK_IDENT_PART, 'A'..'Z')
    .add(KT_MASK_IDENT_START or KT_MASK_IDENT_PART, "_")
    .add(KT_MASK_IDENT_PART, '0'..'9')
    .add(KT_MASK_HEX, '0'..'9')
    .add(KT_MASK_HEX, 'a'..'f')
    .add(KT_MASK_HEX, 'A'..'F')
    .add(KT_MASK_WS, " \t\u000B\u000C\n\r")
    .add(KT_MASK_NL, "\n\r")
    .add(KT_MASK_NUM_SPECIAL, ".eE_xXbBuULlfF")
    .build()

private val KT_CAT_ORDINAL_LUT: IntArray = IntArray(256) { k ->
    KotlinTokenKind.categoryOf(k).ordinal and KotlinTokenKind.CATEGORY_MASK
}

private val KT_CAT_COMMENT: Int = AstTokenCategory.COMMENT.ordinal and KotlinTokenKind.CATEGORY_MASK
private val KT_CAT_DOC_COMMENT: Int = AstTokenCategory.DOC_COMMENT.ordinal and KotlinTokenKind.CATEGORY_MASK

private val KT_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("as", KotlinTokenKind.KW_AS)
    .add("by", KotlinTokenKind.KW_BY)
    .add("do", KotlinTokenKind.KW_DO)
    .add("if", KotlinTokenKind.KW_IF)
    .add("in", KotlinTokenKind.KW_IN)
    .add("is", KotlinTokenKind.KW_IS)
    .add("fun", KotlinTokenKind.KW_FUN)
    .add("for", KotlinTokenKind.KW_FOR)
    .add("get", KotlinTokenKind.KW_GET)
    .add("out", KotlinTokenKind.KW_OUT)
    .add("set", KotlinTokenKind.KW_SET)
    .add("try", KotlinTokenKind.KW_TRY)
    .add("val", KotlinTokenKind.KW_VAL)
    .add("var", KotlinTokenKind.KW_VAR)
    .add("data", KotlinTokenKind.KW_DATA)
    .add("else", KotlinTokenKind.KW_ELSE)
    .add("enum", KotlinTokenKind.KW_ENUM)
    .add("init", KotlinTokenKind.KW_INIT)
    .add("null", KotlinTokenKind.KW_NULL)
    .add("open", KotlinTokenKind.KW_OPEN)
    .add("this", KotlinTokenKind.KW_THIS)
    .add("true", KotlinTokenKind.KW_TRUE)
    .add("when", KotlinTokenKind.KW_WHEN)
    .add("break", KotlinTokenKind.KW_BREAK)
    .add("class", KotlinTokenKind.KW_CLASS)
    .add("catch", KotlinTokenKind.KW_CATCH)
    .add("const", KotlinTokenKind.KW_CONST)
    .add("false", KotlinTokenKind.KW_FALSE)
    .add("final", KotlinTokenKind.KW_FINAL)
    .add("field", KotlinTokenKind.KW_FIELD)
    .add("infix", KotlinTokenKind.KW_INFIX)
    .add("inner", KotlinTokenKind.KW_INNER)
    .add("super", KotlinTokenKind.KW_SUPER)
    .add("throw", KotlinTokenKind.KW_THROW)
    .add("value", KotlinTokenKind.KW_VALUE)
    .add("where", KotlinTokenKind.KW_WHERE)
    .add("while", KotlinTokenKind.KW_WHILE)
    .add("actual", KotlinTokenKind.KW_ACTUAL)
    .add("expect", KotlinTokenKind.KW_EXPECT)
    .add("import", KotlinTokenKind.KW_IMPORT)
    .add("inline", KotlinTokenKind.KW_INLINE)
    .add("object", KotlinTokenKind.KW_OBJECT)
    .add("public", KotlinTokenKind.KW_PUBLIC)
    .add("return", KotlinTokenKind.KW_RETURN)
    .add("sealed", KotlinTokenKind.KW_SEALED)
    .add("typeof", KotlinTokenKind.KW_TYPEOF)
    .add("vararg", KotlinTokenKind.KW_VARARG)
    .add("context", KotlinTokenKind.KW_CONTEXT)
    .add("finally", KotlinTokenKind.KW_FINALLY)
    .add("package", KotlinTokenKind.KW_PACKAGE)
    .add("private", KotlinTokenKind.KW_PRIVATE)
    .add("reified", KotlinTokenKind.KW_REIFIED)
    .add("suspend", KotlinTokenKind.KW_SUSPEND)
    .add("tailrec", KotlinTokenKind.KW_TAILREC)
    .add("abstract", KotlinTokenKind.KW_ABSTRACT)
    .add("continue", KotlinTokenKind.KW_CONTINUE)
    .add("external", KotlinTokenKind.KW_EXTERNAL)
    .add("internal", KotlinTokenKind.KW_INTERNAL)
    .add("lateinit", KotlinTokenKind.KW_LATEINIT)
    .add("noinline", KotlinTokenKind.KW_NOINLINE)
    .add("override", KotlinTokenKind.KW_OVERRIDE)
    .add("operator", KotlinTokenKind.KW_OPERATOR)
    .add("companion", KotlinTokenKind.KW_COMPANION)
    .add("interface", KotlinTokenKind.KW_INTERFACE)
    .add("protected", KotlinTokenKind.KW_PROTECTED)
    .add("typealias", KotlinTokenKind.KW_TYPEALIAS)
    .add("annotation", KotlinTokenKind.KW_ANNOTATION)
    .add("constructor", KotlinTokenKind.KW_CONSTRUCTOR)
    .add("crossinline", KotlinTokenKind.KW_CROSSINLINE)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_STRING_TEMPLATE: Int = 1
private const val CTX_RAW_STRING: Int = 2
private const val CTX_BLOCK_COMMENT: Int = 3
private const val CTX_DOC_COMMENT: Int = 4

// Contiguous route IDs 0..35 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_SLASH: Int = 3
private const val R_DOLLAR: Int = 4
private const val R_DQUOTE: Int = 5
private const val R_SQUOTE: Int = 6
private const val R_BACKTICK: Int = 7
private const val R_AT: Int = 8
private const val R_LPAREN: Int = 9
private const val R_RPAREN: Int = 10
private const val R_LBRACE: Int = 11
private const val R_RBRACE: Int = 12
private const val R_LBRACKET: Int = 13
private const val R_RBRACKET: Int = 14
private const val R_SEMI: Int = 15
private const val R_COMMA: Int = 16
private const val R_COLON: Int = 17
private const val R_DOT: Int = 18
private const val R_QUESTION: Int = 19
private const val R_EQ: Int = 20
private const val R_BANG: Int = 21
private const val R_MINUS: Int = 22
private const val R_PLUS: Int = 23
private const val R_STAR: Int = 24
private const val R_PERCENT: Int = 25
private const val R_LT: Int = 26
private const val R_GT: Int = 27
private const val R_AMP: Int = 28
private const val R_PIPE: Int = 29
private const val R_NON_ASCII: Int = 30
private const val R_INVALID: Int = 31
private const val R_STR_PART: Int = 32
private const val R_RAW_STR_PART: Int = 33
private const val R_CONT_BLOCK_COMMENT: Int = 34
private const val R_CONT_DOC_COMMENT: Int = 35

private val KT_ROUTES: LexRouteTable = LexRouteTableBuilder(5)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000B\u000C\n\r", R_WS)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
        route('0'..'9', R_NUM)

        route('/', R_SLASH)
        route('$', R_DOLLAR)
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('`', R_BACKTICK)
        route('@', R_AT)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route(';', R_SEMI)
        route(',', R_COMMA)
        route(':', R_COLON)
        route('.', R_DOT)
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
    }
    .context(CTX_STRING_TEMPLATE) {
        default(R_STR_PART)
        nonLatin1(R_STR_PART)
    }
    .context(CTX_RAW_STRING) {
        default(R_RAW_STR_PART)
        nonLatin1(R_RAW_STR_PART)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_DOC_COMMENT) {
        default(R_CONT_DOC_COMMENT)
        nonLatin1(R_CONT_DOC_COMMENT)
    }
    .build()

internal class KotlinLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var stringStackIsRaw: BooleanArray? = null
    private var stringStackDollarCount: IntArray? = null
    private var stringStackBraceDepth: IntArray? = null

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
        val clsTbl = KT_CHAR_CLASSES.raw()
        val catLut = KT_CAT_ORDINAL_LUT
        val routes = KT_ROUTES.raw()
        val fallback = KT_ROUTES.rawNonLatin1()
        val dfaCls = KT_KW_DFA.rawCharClass()
        val dfaTrans = KT_KW_DFA.rawTrans()
        val dfaAccept = KT_KW_DFA.rawAccept()
        val dfaClasses = KT_KW_DFA.classCount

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
        var stringDepth = 0
        var str0IsRaw = false
        var str0Dollars = 0
        var str0BraceDepth = 0
        var commentDepth = 0
        var commentIsDoc = false

        hasComments = false
        errorIndices = null
        errorCount = 0
        commentFoldIndices = null
        commentFoldCount = 0

        var ctx = CTX_NORMAL
        if (initialState != null) {
            when (initialState.primaryMode) {
                MODE_BLOCK_COMMENT -> {
                    commentDepth = (initialState.modeStackHash and 0xFFL).toInt().coerceAtLeast(1)
                    commentIsDoc = false
                    ctx = CTX_BLOCK_COMMENT
                }
                MODE_DOC_COMMENT -> {
                    commentDepth = (initialState.modeStackHash and 0xFFL).toInt().coerceAtLeast(1)
                    commentIsDoc = true
                    ctx = CTX_DOC_COMMENT
                }
                MODE_RAW_STRING -> {
                    val dollars = (initialState.modeStackHash and 0xFFL).toInt().coerceAtLeast(1)
                    stringDepth = 1
                    str0IsRaw = true
                    str0Dollars = dollars
                    str0BraceDepth = 0
                    ctx = CTX_RAW_STRING
                }
            }
        }

        if (startOffset == 0 && end >= 2 && src[0] == '#' && src[1] == '!') {
            var q = 2
            while (q < end && src[q] != '\n' && src[q] != '\r') q++
            kinds[0] = KotlinTokenKind.SHEBANG
            starts[0] = 0
            ends[0] = q
            flags[0] = catLut[KotlinTokenKind.SHEBANG]
            count = 1
            p = q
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
                    if ((clsTbl[c].toInt() and KT_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and KT_MASK_WS) == 0) break
                        if ((mask and KT_MASK_NL) != 0) precededByNewline = true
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
                        if (ch >= 128 || (clsTbl[ch].toInt() and KT_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else KotlinTokenKind.IDENT
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and KT_MASK_NUM_SPECIAL) != 0) {
                            scanNumberEnd(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = KotlinTokenKind.NUMBER
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = KotlinTokenKind.COMMENT; tokEnd = q
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        tokenCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, 1, isDoc, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        val remDepth = packed.toInt() ushr 1
                        p = (packed ushr 32).toInt()
                        if (remDepth > 0) {
                            commentDepth = remDepth; commentIsDoc = isDoc
                            ctx = if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
                            break
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (n1 == '=') {
                        tokKind = KotlinTokenKind.SLASH_ASSIGN; tokEnd = p + 2
                    } else {
                        tokKind = KotlinTokenKind.SLASH; tokEnd = p + 1
                    }
                }

                R_DOLLAR -> {
                    var dollarRun = 1
                    var q = p + 1
                    while (q < end && src[q] == '$') {
                        dollarRun++
                        q++
                    }
                    if (q < end && src[q] == '"') {
                        val isRaw = q + 2 < end && src[q + 1] == '"' && src[q + 2] == '"'
                        if (isRaw) {
                            tokKind = KotlinTokenKind.RAW_STRING_OPEN; tokEnd = q + 3
                            tokExtra = KotlinTokenKind.FLAG_RAW_STRING; ctx = CTX_RAW_STRING
                        } else {
                            tokKind = KotlinTokenKind.STRING_OPEN; tokEnd = q + 1
                            ctx = CTX_STRING_TEMPLATE
                        }
                        if (stringDepth == 0) {
                            str0IsRaw = isRaw; str0Dollars = dollarRun; str0BraceDepth = 0; stringDepth = 1
                        } else {
                            stringDepth = pushStringOverflow(stringDepth, str0IsRaw, str0Dollars, str0BraceDepth, isRaw, dollarRun, 0)
                        }
                    } else {
                        tokKind = KotlinTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                R_DQUOTE -> {
                    val isRaw = p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"'
                    if (isRaw) {
                        tokKind = KotlinTokenKind.RAW_STRING_OPEN; tokEnd = p + 3
                        tokExtra = KotlinTokenKind.FLAG_RAW_STRING; ctx = CTX_RAW_STRING
                    } else {
                        tokKind = KotlinTokenKind.STRING_OPEN; tokEnd = p + 1
                        ctx = CTX_STRING_TEMPLATE
                    }
                    if (stringDepth == 0) {
                        str0IsRaw = isRaw; str0Dollars = 1; str0BraceDepth = 0; stringDepth = 1
                    } else {
                        stringDepth = pushStringOverflow(stringDepth, str0IsRaw, str0Dollars, str0BraceDepth, isRaw, 1, 0)
                    }
                }

                R_SQUOTE -> {
                    val packed = scanCharEndAndFlags(src, p, end)
                    tokKind = KotlinTokenKind.CHAR
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_BACKTICK -> {
                    val packed = scanBacktickEndAndFlags(src, p, end)
                    tokKind = KotlinTokenKind.IDENT
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_AT -> { tokKind = KotlinTokenKind.AT; tokEnd = p + 1 }
                R_LPAREN -> { tokKind = KotlinTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = KotlinTokenKind.RPAREN; tokEnd = p + 1 }

                R_LBRACE -> {
                    if (stringDepth == 1) {
                        if (str0BraceDepth > 0) str0BraceDepth++
                    } else if (stringDepth > 1) {
                        val bArr = stringStackBraceDepth!!
                        if (bArr[stringDepth - 1] > 0) bArr[stringDepth - 1]++
                    }
                    tokKind = KotlinTokenKind.LBRACE; tokEnd = p + 1
                }

                R_RBRACE -> {
                    tokEnd = p + 1
                    if (stringDepth == 1 && str0BraceDepth > 0 && --str0BraceDepth == 0) {
                        tokKind = KotlinTokenKind.TEMPLATE_EXPR_END
                        ctx = if (str0IsRaw) CTX_RAW_STRING else CTX_STRING_TEMPLATE
                    } else if (stringDepth > 1) {
                        val bArr = stringStackBraceDepth!!
                        if (bArr[stringDepth - 1] > 0 && --bArr[stringDepth - 1] == 0) {
                            tokKind = KotlinTokenKind.TEMPLATE_EXPR_END
                            ctx = if (stringStackIsRaw!![stringDepth - 1]) CTX_RAW_STRING else CTX_STRING_TEMPLATE
                        } else {
                            tokKind = KotlinTokenKind.RBRACE
                        }
                    } else {
                        tokKind = KotlinTokenKind.RBRACE
                    }
                }

                R_LBRACKET -> { tokKind = KotlinTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = KotlinTokenKind.RBRACKET; tokEnd = p + 1 }
                R_SEMI -> { tokKind = KotlinTokenKind.SEMI; tokEnd = p + 1 }
                R_COMMA -> { tokKind = KotlinTokenKind.COMMA; tokEnd = p + 1 }

                R_COLON -> {
                    val dbl = p + 1 < end && src[p + 1] == ':'
                    tokKind = if (dbl) KotlinTokenKind.DOUBLE_COLON else KotlinTokenKind.COLON
                    tokEnd = if (dbl) p + 2 else p + 1
                }

                R_DOT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '.' && p + 2 < end && src[p + 2] == '<') {
                        tokKind = KotlinTokenKind.RANGE_UNTIL; tokEnd = p + 3
                    } else if (n1 == '.') {
                        tokKind = KotlinTokenKind.RANGE; tokEnd = p + 2
                    } else if (n1 in '0'..'9') {
                        tokKind = KotlinTokenKind.NUMBER; tokEnd = scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        tokKind = KotlinTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_QUESTION -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '.' -> { tokKind = KotlinTokenKind.SAFE_CALL; tokEnd = p + 2 }
                        ':' -> { tokKind = KotlinTokenKind.ELVIS; tokEnd = p + 2 }
                        else -> { tokKind = KotlinTokenKind.QUESTION; tokEnd = p + 1 }
                    }
                }

                R_EQ -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = KotlinTokenKind.REF_EQ; tokEnd = p + 3
                        } else {
                            tokKind = KotlinTokenKind.EQ; tokEnd = p + 2
                        }
                        '>' -> { tokKind = KotlinTokenKind.DOUBLE_ARROW; tokEnd = p + 2 }
                        else -> { tokKind = KotlinTokenKind.ASSIGN; tokEnd = p + 1 }
                    }
                }

                R_BANG -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = KotlinTokenKind.REF_NEQ; tokEnd = p + 3
                        } else {
                            tokKind = KotlinTokenKind.NEQ; tokEnd = p + 2
                        }
                        '!' -> { tokKind = KotlinTokenKind.NOT_NULL; tokEnd = p + 2 }
                        else -> { tokKind = KotlinTokenKind.BANG; tokEnd = p + 1 }
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = KotlinTokenKind.ARROW; tokEnd = p + 2 }
                        '-' -> { tokKind = KotlinTokenKind.MINUS_MINUS; tokEnd = p + 2 }
                        '=' -> { tokKind = KotlinTokenKind.MINUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = KotlinTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { tokKind = KotlinTokenKind.PLUS_PLUS; tokEnd = p + 2 }
                        '=' -> { tokKind = KotlinTokenKind.PLUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = KotlinTokenKind.PLUS; tokEnd = p + 1 }
                    }
                }

                R_STAR -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) KotlinTokenKind.STAR_ASSIGN else KotlinTokenKind.STAR
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_PERCENT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) KotlinTokenKind.PERCENT_ASSIGN else KotlinTokenKind.PERCENT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_LT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) KotlinTokenKind.LTE else KotlinTokenKind.LT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_GT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) KotlinTokenKind.GTE else KotlinTokenKind.GT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_AMP -> {
                    val dbl = p + 1 < end && src[p + 1] == '&'
                    tokKind = if (dbl) KotlinTokenKind.AND_AND else KotlinTokenKind.INVALID
                    tokEnd = if (dbl) p + 2 else p + 1
                }

                R_PIPE -> {
                    val dbl = p + 1 < end && src[p + 1] == '|'
                    tokKind = if (dbl) KotlinTokenKind.OR_OR else KotlinTokenKind.INVALID
                    tokEnd = if (dbl) p + 2 else p + 1
                }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = KotlinTokenKind.IDENT
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = KotlinTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                R_STR_PART -> {
                    val dollars = if (stringDepth == 1) str0Dollars else stringStackDollarCount!![stringDepth - 1]
                    if (c == '"'.code) {
                        tokKind = KotlinTokenKind.STRING_CLOSE; tokEnd = p + 1
                        if (stringDepth > 0) stringDepth--
                        ctx = CTX_NORMAL
                    } else if (c == '\n'.code || c == '\r'.code) {
                        if (stringDepth > 0) stringDepth--
                        ctx = CTX_NORMAL
                        continue
                    } else if (c == '$'.code && matchDollarInterpolation(src, p, end, dollars, clsTbl)) {
                        val afterIdx = p + dollars
                        if (src[afterIdx] == '{') {
                            tokKind = KotlinTokenKind.TEMPLATE_EXPR_START; tokEnd = afterIdx + 1
                            if (stringDepth == 1) str0BraceDepth = 1 else stringStackBraceDepth!![stringDepth - 1] = 1
                            ctx = CTX_NORMAL
                        } else {
                            tokKind = KotlinTokenKind.TEMPLATE_IDENT
                            tokEnd = scanNonAsciiIdentTail(src, afterIdx + 1, end, clsTbl)
                        }
                    } else {
                        val packed = scanRegularStringChunkEndAndFlags(src, p, end, dollars, clsTbl)
                        val q = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokKind = KotlinTokenKind.STRING_PART; tokEnd = q
                        tokExtra = low and (KotlinTokenKind.FLAG_ESCAPED or KotlinTokenKind.FLAG_UNTERMINATED)
                        if ((low and STR_ENDED_ON_NL_OR_EOF) != 0) {
                            if (stringDepth > 0) stringDepth--
                            ctx = CTX_NORMAL
                        }
                    }
                }

                R_RAW_STR_PART -> {
                    val dollars = if (stringDepth == 1) str0Dollars else stringStackDollarCount!![stringDepth - 1]
                    if (c == '"'.code && p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                        var qRun = 3
                        while (p + qRun < end && src[p + qRun] == '"') qRun++
                        val closeStart = p + (qRun - 3)
                        if (closeStart > p) {
                            tokenCount = count
                            emitRawQuoteCloseSlow(p, closeStart, precededByNewline)
                            count = tokenCount
                            if (rawCap != cap) {
                                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                            }
                            precededByNewline = false
                            if (stringDepth > 0) stringDepth--
                            p = closeStart + 3; ctx = CTX_NORMAL
                            continue
                        }
                        tokKind = KotlinTokenKind.RAW_STRING_CLOSE; tokEnd = p + 3
                        tokExtra = KotlinTokenKind.FLAG_RAW_STRING
                        if (stringDepth > 0) stringDepth--
                        ctx = CTX_NORMAL
                    } else if (c == '$'.code && matchDollarInterpolation(src, p, end, dollars, clsTbl)) {
                        val afterIdx = p + dollars
                        if (src[afterIdx] == '{') {
                            tokKind = KotlinTokenKind.TEMPLATE_EXPR_START; tokEnd = afterIdx + 1
                            if (stringDepth == 1) str0BraceDepth = 1 else stringStackBraceDepth!![stringDepth - 1] = 1
                            ctx = CTX_NORMAL
                        } else {
                            tokKind = KotlinTokenKind.TEMPLATE_IDENT
                            tokEnd = scanNonAsciiIdentTail(src, afterIdx + 1, end, clsTbl)
                        }
                    } else {
                        val packed = scanRawStringChunkEndAndFlags(src, p, end, dollars, clsTbl)
                        val q = (packed ushr 32).toInt()
                        val low = packed.toInt()
                        tokKind = KotlinTokenKind.STRING_PART; tokEnd = q
                        tokExtra = KotlinTokenKind.FLAG_RAW_STRING or KotlinTokenKind.FLAG_MULTILINE or
                            (if ((low and STR_UNTERM_EOF) != 0) KotlinTokenKind.FLAG_UNTERMINATED else 0)
                        if ((low and STR_HAS_NL) != 0) {
                            tokenCount = count
                            val idx = appendOutToken(
                                tokKind,
                                tokStart,
                                tokEnd,
                                catLut[tokKind] or (if (precededByNewline) KotlinTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0) or tokExtra
                            )
                            if ((tokExtra and KotlinTokenKind.FLAG_UNTERMINATED) != 0) recordErrorIndex(idx)
                            count = tokenCount
                            if (rawCap != cap) {
                                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                            }
                            precededByNewline = true
                            p = tokEnd
                            if ((low and STR_UNTERM_EOF) != 0) break else continue
                        }
                    }
                }

                R_CONT_BLOCK_COMMENT, R_CONT_DOC_COMMENT -> {
                    tokenCount = count
                    val packed = handleBlockCommentSlow(src, tokStart, p, end, commentDepth, commentIsDoc, precededByNewline)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    val remDepth = packed.toInt() ushr 1
                    commentDepth = remDepth
                    p = (packed ushr 32).toInt()
                    if (remDepth == 0) {
                        ctx = CTX_NORMAL
                        continue
                    }
                    break
                }

                else -> {
                    tokKind = KotlinTokenKind.INVALID; tokEnd = p + 1
                }
            }

            // Single shared emit site for all single-token arms
            if (count + 1 >= cap) {
                tokenCount = count
                growOutArrays(2)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) KotlinTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = false
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            val packedFlags = if (tokKind == KotlinTokenKind.COMMENT || tokKind == KotlinTokenKind.DOC_COMMENT) {
                hasComments = true
                if ((tokExtra and KotlinTokenKind.FLAG_MULTILINE) != 0) recordCommentFoldIndex(count)
                (if (tokKind == KotlinTokenKind.DOC_COMMENT) KT_CAT_DOC_COMMENT else KT_CAT_COMMENT) or nlFlag or tokExtra
            } else {
                catLut[tokKind] or nlFlag or tokExtra
            }
            flags[count] = packedFlags
            if (tokKind == KotlinTokenKind.INVALID || (tokExtra and KotlinTokenKind.FLAG_UNTERMINATED) != 0) {
                recordErrorIndex(count)
            }
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        kinds[count] = KotlinTokenKind.EOF
        starts[count] = end
        ends[count] = end
        flags[count] = 0
        rawKinds = kinds
        rawStarts = starts
        rawEnds = ends
        rawFlags = flags
        tokenCount = count

        val topIsRaw = if (stringDepth == 1) str0IsRaw else if (stringDepth > 1) stringStackIsRaw!![stringDepth - 1] else false
        val topBrace = if (stringDepth == 1) str0BraceDepth else if (stringDepth > 1) stringStackBraceDepth!![stringDepth - 1] else 0
        val topDollars = if (stringDepth == 1) str0Dollars else if (stringDepth > 1) stringStackDollarCount!![stringDepth - 1] else 0

        val mode = when {
            commentDepth > 0 -> if (commentIsDoc) MODE_DOC_COMMENT else MODE_BLOCK_COMMENT
            stringDepth > 0 && topIsRaw && topBrace == 0 -> MODE_RAW_STRING
            else -> MODE_NORMAL
        }
        val hash = when {
            commentDepth > 0 -> commentDepth.toLong()
            mode == MODE_RAW_STRING -> topDollars.toLong()
            else -> 0L
        }
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = hash, primaryMode = mode)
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

    private fun handleBlockCommentSlow(
        src: String,
        tokStart: Int,
        scanFrom: Int,
        end: Int,
        initialDepth: Int,
        isDoc: Boolean,
        nlBefore: Boolean
    ): Long {
        val packed = scanNestedBlockCommentEnd(src, scanFrom, end, initialDepth)
        val cEnd = (packed ushr 32).toInt()
        val low = packed.toInt()
        val remDepth = low ushr 1
        val closed = remDepth == 0
        if (cEnd > tokStart) {
            val nlFlag = if (nlBefore) KotlinTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            val cFlags = nlFlag or KotlinTokenKind.FLAG_MULTILINE or
                (if (isDoc) KotlinTokenKind.FLAG_DOC_COMMENT else 0) or
                (if (closed) 0 else KotlinTokenKind.FLAG_UNTERMINATED)
            val cKind = if (isDoc) KotlinTokenKind.DOC_COMMENT else KotlinTokenKind.COMMENT
            val catBits = if (isDoc) KT_CAT_DOC_COMMENT else KT_CAT_COMMENT
            val idx = appendOutToken(cKind, tokStart, cEnd, catBits or cFlags)
            hasComments = true
            recordCommentFoldIndex(idx)
            if (!closed) recordErrorIndex(idx)
        }
        return (cEnd.toLong() shl 32) or (low.toLong() and 0xFFFFFFFFL)
    }

    private fun emitRawQuoteCloseSlow(p: Int, closeStart: Int, nlBefore: Boolean) {
        val nlFlag = if (nlBefore) KotlinTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        val catLut = KT_CAT_ORDINAL_LUT
        appendOutToken(
            KotlinTokenKind.STRING_PART,
            p,
            closeStart,
            catLut[KotlinTokenKind.STRING_PART] or nlFlag or KotlinTokenKind.FLAG_RAW_STRING or KotlinTokenKind.FLAG_MULTILINE
        )
        appendOutToken(
            KotlinTokenKind.RAW_STRING_CLOSE,
            closeStart,
            closeStart + 3,
            catLut[KotlinTokenKind.RAW_STRING_CLOSE] or KotlinTokenKind.FLAG_RAW_STRING
        )
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and KT_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
    }

    private fun scanRegularStringChunkEndAndFlags(
        src: String,
        start: Int,
        end: Int,
        dollarCount: Int,
        clsTbl: ByteArray
    ): Long {
        var p = start
        var extra = 0
        while (p < end) {
            val c = src[p]
            if (c == '"') {
                return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
            } else if (c == '\\') {
                extra = extra or KotlinTokenKind.FLAG_ESCAPED
                p++
                if (p < end && src[p] != '\n' && src[p] != '\r') p++
            } else if (c == '\n' || c == '\r') {
                return (p.toLong() shl 32) or ((extra or KotlinTokenKind.FLAG_UNTERMINATED or STR_ENDED_ON_NL_OR_EOF).toLong() and 0xFFFFFFFFL)
            } else if (c == '$' && matchDollarInterpolation(src, p, end, dollarCount, clsTbl)) {
                return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
            } else {
                p++
            }
        }
        return (p.toLong() shl 32) or ((extra or KotlinTokenKind.FLAG_UNTERMINATED or STR_ENDED_ON_NL_OR_EOF).toLong() and 0xFFFFFFFFL)
    }

    private fun scanRawStringChunkEndAndFlags(
        src: String,
        start: Int,
        end: Int,
        dollarCount: Int,
        clsTbl: ByteArray
    ): Long {
        var p = start
        var hasNl = 0
        while (p < end) {
            val c = src[p]
            if (c == '"' && p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"') {
                return (p.toLong() shl 32) or hasNl.toLong()
            } else if (c == '$' && matchDollarInterpolation(src, p, end, dollarCount, clsTbl)) {
                return (p.toLong() shl 32) or hasNl.toLong()
            } else {
                if (c == '\n' || c == '\r') hasNl = STR_HAS_NL
                p++
            }
        }
        return (p.toLong() shl 32) or (hasNl or STR_UNTERM_EOF).toLong()
    }

    private fun scanNestedBlockCommentEnd(src: String, start: Int, end: Int, initialDepth: Int): Long {
        var p = start
        var depth = initialDepth
        var hasNl = 0
        while (p < end && depth > 0) {
            val c = src[p]
            if (c == '/' && p + 1 < end && src[p + 1] == '*') {
                depth++
                p += 2
            } else if (c == '*' && p + 1 < end && src[p + 1] == '/') {
                depth--
                p += 2
            } else {
                if (c == '\n' || c == '\r') hasNl = 1
                p++
            }
        }
        return (p.toLong() shl 32) or ((depth shl 1) or hasNl).toLong()
    }

    private fun matchDollarInterpolation(src: String, p: Int, end: Int, dollarCount: Int, clsTbl: ByteArray): Boolean {
        if (p + dollarCount >= end) return false
        for (i in 0 until dollarCount) {
            if (src[p + i] != '$') return false
        }
        val after = src[p + dollarCount]
        val code = after.code
        return after == '{' || (if (code < 128) (clsTbl[code].toInt() and KT_MASK_IDENT_START) != 0 else after.isLetter())
    }

    private fun scanCharEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var closed = false
        var extra = 0
        while (p < end) {
            val c = src[p]
            if (c == '\'') {
                p++
                closed = true
                break
            } else if (c == '\\') {
                extra = extra or KotlinTokenKind.FLAG_ESCAPED
                p++
                if (p < end && src[p] != '\n' && src[p] != '\r') p++
            } else if (c == '\n' || c == '\r') {
                break
            } else {
                p++
            }
        }
        if (!closed) extra = extra or KotlinTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanBacktickEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var closed = false
        while (p < end) {
            val c = src[p]
            if (c == '`') {
                p++
                closed = true
                break
            } else if (c == '\n' || c == '\r') {
                break
            } else {
                p++
            }
        }
        val extra = KotlinTokenKind.FLAG_BACKTICK_IDENT or (if (closed) 0 else KotlinTokenKind.FLAG_UNTERMINATED)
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
                        if ((code < 256 && (clsTbl[code].toInt() and KT_MASK_HEX) != 0) || ch == '_') p++ else break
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
        if (p < end && src[p] == '.' && p + 1 < end && src[p + 1] in '0'..'9') {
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
        if (p < end && (src[p] == 'u' || src[p] == 'U')) p++
        if (p < end && (src[p] == 'L' || src[p] == 'l' || src[p] == 'f' || src[p] == 'F')) p++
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

    private fun pushStringOverflow(
        depth: Int,
        isRaw0: Boolean,
        dollars0: Int,
        brace0: Int,
        isRaw: Boolean,
        dollars: Int,
        brace: Int
    ): Int {
        var rArr = stringStackIsRaw
        var dArr = stringStackDollarCount
        var bArr = stringStackBraceDepth
        if (rArr == null) {
            rArr = BooleanArray(8)
            dArr = IntArray(8)
            bArr = IntArray(8)
            rArr[0] = isRaw0
            dArr[0] = dollars0
            bArr[0] = brace0
            stringStackIsRaw = rArr
            stringStackDollarCount = dArr
            stringStackBraceDepth = bArr
        } else if (depth == rArr.size) {
            val cap = depth shl 1
            rArr = rArr.copyOf(cap)
            dArr = dArr!!.copyOf(cap)
            bArr = bArr!!.copyOf(cap)
            stringStackIsRaw = rArr
            stringStackDollarCount = dArr
            stringStackBraceDepth = bArr
        }
        if (depth == 1) {
            rArr[0] = isRaw0
            dArr!![0] = dollars0
            bArr!![0] = brace0
        }
        rArr[depth] = isRaw
        dArr!![depth] = dollars
        bArr!![depth] = brace
        return depth + 1
    }

    private companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_DOC_COMMENT: Int = 2
        const val MODE_RAW_STRING: Int = 3

        private const val STR_ENDED_ON_NL_OR_EOF: Int = 1
        private const val STR_HAS_NL: Int = 2
        private const val STR_UNTERM_EOF: Int = 4

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
