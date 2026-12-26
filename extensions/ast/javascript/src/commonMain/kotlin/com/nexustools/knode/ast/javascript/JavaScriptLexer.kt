package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstTokenCategory

private const val JS_MASK_IDENT_START: Int = 1
private const val JS_MASK_IDENT_PART: Int = 2
private const val JS_MASK_HEX: Int = 4
private const val JS_MASK_WS: Int = 8
private const val JS_MASK_NL: Int = 16
private const val JS_MASK_NUM_SPECIAL: Int = 32

private val JS_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(JS_MASK_IDENT_START or JS_MASK_IDENT_PART, 'a'..'z')
    .add(JS_MASK_IDENT_START or JS_MASK_IDENT_PART, 'A'..'Z')
    .add(JS_MASK_IDENT_START or JS_MASK_IDENT_PART, "_$")
    .add(JS_MASK_IDENT_PART, '0'..'9')
    .add(JS_MASK_HEX, '0'..'9')
    .add(JS_MASK_HEX, 'a'..'f')
    .add(JS_MASK_HEX, 'A'..'F')
    .add(JS_MASK_WS, " \t\u000B\u000C\u00A0\n\r")
    .add(JS_MASK_NL, "\n\r")
    .add(JS_MASK_NUM_SPECIAL, ".eE_nxXbBoO")
    .build()

private val JS_CAT_ORDINAL_LUT: IntArray = IntArray(256) { k ->
    JavaScriptTokenKind.categoryOf(k).ordinal and JavaScriptTokenKind.CATEGORY_MASK
}

private val JS_CAT_COMMENT: Int = AstTokenCategory.COMMENT.ordinal and JavaScriptTokenKind.CATEGORY_MASK
private val JS_CAT_DOC_COMMENT: Int = AstTokenCategory.DOC_COMMENT.ordinal and JavaScriptTokenKind.CATEGORY_MASK

private const val META_CAN_REGEX: Int = 1
private const val META_CONTROL_HEADER: Int = 2
private const val META_OBJECT_BRACE: Int = 4

private val JS_TOKEN_META_LUT: ByteArray = ByteArray(256).apply {
    val regexKws = intArrayOf(
        JavaScriptTokenKind.KW_RETURN, JavaScriptTokenKind.KW_THROW, JavaScriptTokenKind.KW_CASE,
        JavaScriptTokenKind.KW_DEFAULT, JavaScriptTokenKind.KW_DELETE, JavaScriptTokenKind.KW_VOID,
        JavaScriptTokenKind.KW_TYPEOF, JavaScriptTokenKind.KW_YIELD, JavaScriptTokenKind.KW_AWAIT,
        JavaScriptTokenKind.KW_IN, JavaScriptTokenKind.KW_INSTANCEOF, JavaScriptTokenKind.KW_NEW,
        JavaScriptTokenKind.KW_OF, JavaScriptTokenKind.KW_ELSE, JavaScriptTokenKind.KW_DO,
        JavaScriptTokenKind.KW_EXPORT
    )
    for (k in regexKws) this[k] = (this[k].toInt() or META_CAN_REGEX).toByte()

    val controlKws = intArrayOf(
        JavaScriptTokenKind.KW_IF, JavaScriptTokenKind.KW_WHILE,
        JavaScriptTokenKind.KW_FOR, JavaScriptTokenKind.KW_WITH
    )
    for (k in controlKws) this[k] = (this[k].toInt() or META_CONTROL_HEADER).toByte()

    val objBracePrevs = intArrayOf(
        JavaScriptTokenKind.ASSIGN, JavaScriptTokenKind.KW_RETURN, JavaScriptTokenKind.KW_THROW,
        JavaScriptTokenKind.KW_YIELD, JavaScriptTokenKind.KW_AWAIT, JavaScriptTokenKind.LPAREN,
        JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.COMMA, JavaScriptTokenKind.COLON,
        JavaScriptTokenKind.QUESTION, JavaScriptTokenKind.ARROW, JavaScriptTokenKind.PLUS,
        JavaScriptTokenKind.MINUS, JavaScriptTokenKind.STAR, JavaScriptTokenKind.SLASH,
        JavaScriptTokenKind.AND_AND, JavaScriptTokenKind.OR_OR, JavaScriptTokenKind.NULLISH
    )
    for (k in objBracePrevs) this[k] = (this[k].toInt() or META_OBJECT_BRACE).toByte()
}

private fun addJsKeywords(builder: KeywordDfaBuilder) {
    builder
        .add("as", JavaScriptTokenKind.KW_AS)
        .add("do", JavaScriptTokenKind.KW_DO)
        .add("if", JavaScriptTokenKind.KW_IF)
        .add("in", JavaScriptTokenKind.KW_IN)
        .add("of", JavaScriptTokenKind.KW_OF)
        .add("for", JavaScriptTokenKind.KW_FOR)
        .add("get", JavaScriptTokenKind.KW_GET)
        .add("let", JavaScriptTokenKind.KW_LET)
        .add("new", JavaScriptTokenKind.KW_NEW)
        .add("set", JavaScriptTokenKind.KW_SET)
        .add("try", JavaScriptTokenKind.KW_TRY)
        .add("var", JavaScriptTokenKind.KW_VAR)
        .add("case", JavaScriptTokenKind.KW_CASE)
        .add("else", JavaScriptTokenKind.KW_ELSE)
        .add("enum", JavaScriptTokenKind.KW_ENUM)
        .add("from", JavaScriptTokenKind.KW_FROM)
        .add("null", JavaScriptTokenKind.KW_NULL)
        .add("this", JavaScriptTokenKind.KW_THIS)
        .add("true", JavaScriptTokenKind.KW_TRUE)
        .add("void", JavaScriptTokenKind.KW_VOID)
        .add("with", JavaScriptTokenKind.KW_WITH)
        .add("async", JavaScriptTokenKind.KW_ASYNC)
        .add("await", JavaScriptTokenKind.KW_AWAIT)
        .add("break", JavaScriptTokenKind.KW_BREAK)
        .add("class", JavaScriptTokenKind.KW_CLASS)
        .add("const", JavaScriptTokenKind.KW_CONST)
        .add("catch", JavaScriptTokenKind.KW_CATCH)
        .add("false", JavaScriptTokenKind.KW_FALSE)
        .add("super", JavaScriptTokenKind.KW_SUPER)
        .add("throw", JavaScriptTokenKind.KW_THROW)
        .add("using", JavaScriptTokenKind.KW_USING)
        .add("while", JavaScriptTokenKind.KW_WHILE)
        .add("yield", JavaScriptTokenKind.KW_YIELD)
        .add("delete", JavaScriptTokenKind.KW_DELETE)
        .add("export", JavaScriptTokenKind.KW_EXPORT)
        .add("import", JavaScriptTokenKind.KW_IMPORT)
        .add("return", JavaScriptTokenKind.KW_RETURN)
        .add("static", JavaScriptTokenKind.KW_STATIC)
        .add("switch", JavaScriptTokenKind.KW_SWITCH)
        .add("typeof", JavaScriptTokenKind.KW_TYPEOF)
        .add("default", JavaScriptTokenKind.KW_DEFAULT)
        .add("extends", JavaScriptTokenKind.KW_EXTENDS)
        .add("finally", JavaScriptTokenKind.KW_FINALLY)
        .add("accessor", JavaScriptTokenKind.KW_ACCESSOR)
        .add("continue", JavaScriptTokenKind.KW_CONTINUE)
        .add("debugger", JavaScriptTokenKind.KW_DEBUGGER)
        .add("function", JavaScriptTokenKind.KW_FUNCTION)
        .add("instanceof", JavaScriptTokenKind.KW_INSTANCEOF)
}

private val JS_KW_DFA: KeywordDfa = KeywordDfaBuilder().apply {
    addJsKeywords(this)
}.build()

private val TS_KW_DFA: KeywordDfa = KeywordDfaBuilder().apply {
    addJsKeywords(this)
    add("is", JavaScriptTokenKind.KW_IS)
    add("any", JavaScriptTokenKind.KW_ANY)
    add("out", JavaScriptTokenKind.KW_OUT)
    add("type", JavaScriptTokenKind.KW_TYPE)
    add("infer", JavaScriptTokenKind.KW_INFER)
    add("keyof", JavaScriptTokenKind.KW_KEYOF)
    add("never", JavaScriptTokenKind.KW_NEVER)
    add("global", JavaScriptTokenKind.KW_GLOBAL)
    add("module", JavaScriptTokenKind.KW_MODULE)
    add("public", JavaScriptTokenKind.KW_PUBLIC)
    add("unique", JavaScriptTokenKind.KW_UNIQUE)
    add("asserts", JavaScriptTokenKind.KW_ASSERTS)
    add("declare", JavaScriptTokenKind.KW_DECLARE)
    add("private", JavaScriptTokenKind.KW_PRIVATE)
    add("unknown", JavaScriptTokenKind.KW_UNKNOWN)
    add("abstract", JavaScriptTokenKind.KW_ABSTRACT)
    add("override", JavaScriptTokenKind.KW_OVERRIDE)
    add("readonly", JavaScriptTokenKind.KW_READONLY)
    add("interface", JavaScriptTokenKind.KW_INTERFACE)
    add("namespace", JavaScriptTokenKind.KW_NAMESPACE)
    add("protected", JavaScriptTokenKind.KW_PROTECTED)
    add("satisfies", JavaScriptTokenKind.KW_SATISFIES)
    add("implements", JavaScriptTokenKind.KW_IMPLEMENTS)
}.build()

private const val CTX_EXPR_START: Int = 0
private const val CTX_AFTER_OPERAND: Int = 1
private const val CTX_TEMPLATE_BODY: Int = 2
private const val CTX_BLOCK_COMMENT: Int = 3
private const val CTX_DOC_COMMENT: Int = 4

// Contiguous route IDs 0..36 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_LPAREN: Int = 3
private const val R_RPAREN: Int = 4
private const val R_LBRACE: Int = 5
private const val R_RBRACE: Int = 6
private const val R_LBRACKET: Int = 7
private const val R_RBRACKET: Int = 8
private const val R_SEMI: Int = 9
private const val R_COMMA: Int = 10
private const val R_COLON: Int = 11
private const val R_DOT: Int = 12
private const val R_EQ: Int = 13
private const val R_PLUS: Int = 14
private const val R_MINUS: Int = 15
private const val R_STAR: Int = 16
private const val R_HASH: Int = 17
private const val R_STRING: Int = 18
private const val R_BACKTICK: Int = 19
private const val R_SLASH_REGEX: Int = 20
private const val R_SLASH_DIV: Int = 21
private const val R_TILDE: Int = 22
private const val R_AT: Int = 23
private const val R_QUESTION: Int = 24
private const val R_BANG: Int = 25
private const val R_PERCENT: Int = 26
private const val R_LT: Int = 27
private const val R_GT: Int = 28
private const val R_AMP: Int = 29
private const val R_PIPE: Int = 30
private const val R_CARET: Int = 31
private const val R_NON_ASCII: Int = 32
private const val R_INVALID: Int = 33
private const val R_CONT_BLOCK_COMMENT: Int = 34
private const val R_CONT_DOC_COMMENT: Int = 35
private const val R_CONT_TEMPLATE: Int = 36
private const val R_BACKSLASH: Int = 37

private fun LexRouteTableBuilder.ContextBuilder.addCommonCodeRoutes(slashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C\u00A0\n\r", R_WS)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route("_$", R_IDENT)
    route('0'..'9', R_NUM)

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
    route('=', R_EQ)
    route('+', R_PLUS)
    route('-', R_MINUS)
    route('*', R_STAR)
    route('#', R_HASH)
    route("'\"", R_STRING)
    route('`', R_BACKTICK)
    route('/', slashRoute)
    route('~', R_TILDE)
    route('@', R_AT)
    route('?', R_QUESTION)
    route('!', R_BANG)
    route('%', R_PERCENT)
    route('<', R_LT)
    route('>', R_GT)
    route('&', R_AMP)
    route('|', R_PIPE)
    route('^', R_CARET)
    route('\\', R_BACKSLASH)
}

private val JS_ROUTES: LexRouteTable = LexRouteTableBuilder(5)
    .context(CTX_EXPR_START) { addCommonCodeRoutes(R_SLASH_REGEX) }
    .context(CTX_AFTER_OPERAND) { addCommonCodeRoutes(R_SLASH_DIV) }
    .context(CTX_TEMPLATE_BODY) {
        default(R_CONT_TEMPLATE)
        nonLatin1(R_CONT_TEMPLATE)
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

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

class JavaScriptLexer(
    private val text: String,
    private val isTypeScript: Boolean = false,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private var templateBraceDepths: IntArray? = null
    private var tplDepth: Int = 0
    private var tplDepth0: Int = 0
    private var tplOpenBody: Boolean = false
    private var outLastNonComment: Int = JavaScriptTokenKind.EOF
    private var parenOverflow: BooleanArray? = null
    private var braceOverflow: BooleanArray? = null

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
        val c = outCount
        outKinds[c] = JavaScriptTokenKind.EOF
        outStarts[c] = len
        outEnds[c] = len
        outFlags[c] = 0
        return TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, c)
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
        val c = outCount
        outKinds[c] = JavaScriptTokenKind.EOF
        outStarts[c] = endOffset
        outEnds[c] = endOffset
        outFlags[c] = 0
        return TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, c) to endState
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
        val clsTbl = JS_CHAR_CLASSES.raw()
        val metaLut = JS_TOKEN_META_LUT
        val catLut = JS_CAT_ORDINAL_LUT
        val routes = JS_ROUTES.raw()
        val fallback = JS_ROUTES.rawNonLatin1()
        val dfa = if (isTypeScript) TS_KW_DFA else JS_KW_DFA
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

        var p = startOffset
        var budgetOps = 0
        var precededByNewline = false
        var lastNonCommentKind = JavaScriptTokenKind.EOF
        tplDepth = 0
        tplDepth0 = 0
        tplOpenBody = false
        outLastNonComment = JavaScriptTokenKind.EOF
        var parenBits = 0L
        var parenDepth = 0
        var braceBits = 0L
        var braceDepth = 0

        hasComments = false
        errorIndices = null
        errorCount = 0
        commentFoldIndices = null
        commentFoldCount = 0

        var ctx = CTX_EXPR_START
        if (initialState != null) {
            val d = decodeTemplateStack(initialState.modeStackHash)
            tplDepth = d
            tplDepth0 = if (d > 0) (templateBraceDepths?.get(0) ?: 1) else 0
            when (initialState.primaryMode) {
                MODE_TEMPLATE -> if (d == 0) {
                    ctx = CTX_TEMPLATE_BODY
                    tplOpenBody = true
                }
                MODE_BLOCK_COMMENT -> ctx = CTX_BLOCK_COMMENT
                MODE_DOC_COMMENT -> ctx = CTX_DOC_COMMENT
            }
        }

        if (startOffset == 0 && end >= 2 && src[0] == '#' && src[1] == '!') {
            var q = 2
            while (q < end && !isJsLineTerminator(src[q])) q++
            kinds[0] = JavaScriptTokenKind.SHEBANG
            starts[0] = 0
            ends[0] = q
            flags[0] = catLut[JavaScriptTokenKind.SHEBANG]
            count = 1
            lastNonCommentKind = JavaScriptTokenKind.SHEBANG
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
                    if ((clsTbl[c].toInt() and JS_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and JS_MASK_WS) == 0) break
                        if ((mask and JS_MASK_NL) != 0) precededByNewline = true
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
                        if (ch >= 128 || (clsTbl[ch].toInt() and JS_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end) {
                        val nc = src[q].code
                        if (nc == '\\'.code || nc >= 128) {
                            val packed = scanIdentRareTail(src, q, end, nc, clsTbl)
                            if (packed >= 0L) {
                                st = KeywordDfa.DEAD
                                q = (packed ushr 32).toInt()
                                tokExtra = tokExtra or packed.toInt()
                            }
                        }
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else JavaScriptTokenKind.IDENT
                    tokEnd = q
                    ctx = if ((metaLut[tokKind].toInt() and META_CAN_REGEX) != 0) CTX_EXPR_START else CTX_AFTER_OPERAND
                }

                R_BACKSLASH -> {
                    val escEnd = scanBackslashIdentEnd(src, p, end, clsTbl)
                    if (escEnd > p) {
                        tokKind = JavaScriptTokenKind.IDENT
                        tokExtra = JavaScriptTokenKind.FLAG_ESCAPED
                        tokEnd = escEnd
                        ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = JavaScriptTokenKind.INVALID
                        tokEnd = p + 1
                    }
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        if (ch < 128 && (clsTbl[ch].toInt() and JS_MASK_NUM_SPECIAL) != 0) {
                            val packed = scanNumberEndAndFlags(src, p, end, clsTbl)
                            tokEnd = (packed ushr 32).toInt()
                            tokExtra = packed.toInt()
                        } else {
                            tokEnd = q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = JavaScriptTokenKind.NUMBER
                    ctx = CTX_AFTER_OPERAND
                }

                R_LPAREN -> {
                    val hdr = (metaLut[lastNonCommentKind].toInt() and META_CONTROL_HEADER) != 0
                    if (parenDepth < 64) {
                        parenBits = (parenBits shl 1) or (if (hdr) 1L else 0L)
                    } else {
                        pushParenOverflow(parenDepth - 64, hdr)
                    }
                    parenDepth++
                    tokKind = JavaScriptTokenKind.LPAREN
                    tokEnd = p + 1
                    ctx = CTX_EXPR_START
                }

                R_RPAREN -> {
                    var wasHeader = false
                    if (parenDepth > 0) {
                        parenDepth--
                        if (parenDepth < 64) {
                            wasHeader = (parenBits and 1L) != 0L
                            parenBits = parenBits ushr 1
                        } else {
                            wasHeader = parenOverflow!![parenDepth - 64]
                        }
                    }
                    tokKind = JavaScriptTokenKind.RPAREN
                    tokEnd = p + 1
                    ctx = if (wasHeader) CTX_EXPR_START else CTX_AFTER_OPERAND
                }

                R_LBRACE -> {
                    val isExprBrace = (metaLut[lastNonCommentKind].toInt() and META_OBJECT_BRACE) != 0
                    if (braceDepth < 64) {
                        braceBits = (braceBits shl 1) or (if (isExprBrace) 1L else 0L)
                    } else {
                        pushBraceOverflow(braceDepth - 64, isExprBrace)
                    }
                    braceDepth++
                    if (tplDepth > 0) incTemplateBrace()
                    tokKind = JavaScriptTokenKind.LBRACE
                    tokEnd = p + 1
                    ctx = CTX_EXPR_START
                }

                R_RBRACE -> {
                    var wasExpr = false
                    if (braceDepth > 0) {
                        braceDepth--
                        if (braceDepth < 64) {
                            wasExpr = (braceBits and 1L) != 0L
                            braceBits = braceBits ushr 1
                        } else {
                            wasExpr = braceOverflow!![braceDepth - 64]
                        }
                    }
                    if (tplDepth > 0 && decTemplateBraceIsZero()) {
                        outCount = count
                        val packed = handleTemplateCloseBraceSlow(src, p, end, precededByNewline)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        ctx = ((packed ushr 1) and 7L).toInt()
                        lastNonCommentKind = outLastNonComment
                        p = (packed ushr 32).toInt()
                        if ((packed and 16L) != 0L) break
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    }
                    tokKind = JavaScriptTokenKind.RBRACE
                    tokEnd = p + 1
                    ctx = if (wasExpr) CTX_AFTER_OPERAND else CTX_EXPR_START
                }

                R_LBRACKET -> { tokKind = JavaScriptTokenKind.LBRACKET; tokEnd = p + 1; ctx = CTX_EXPR_START }
                R_RBRACKET -> { tokKind = JavaScriptTokenKind.RBRACKET; tokEnd = p + 1; ctx = CTX_AFTER_OPERAND }
                R_SEMI -> { tokKind = JavaScriptTokenKind.SEMI; tokEnd = p + 1; ctx = CTX_EXPR_START }
                R_COMMA -> { tokKind = JavaScriptTokenKind.COMMA; tokEnd = p + 1; ctx = CTX_EXPR_START }
                R_COLON -> { tokKind = JavaScriptTokenKind.COLON; tokEnd = p + 1; ctx = CTX_EXPR_START }
                R_TILDE -> { tokKind = JavaScriptTokenKind.TILDE; tokEnd = p + 1; ctx = CTX_EXPR_START }
                R_AT -> { tokKind = JavaScriptTokenKind.AT; tokEnd = p + 1; ctx = CTX_EXPR_START }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = JavaScriptTokenKind.ELLIPSIS; tokEnd = p + 3; ctx = CTX_EXPR_START
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        val packed = scanNumberEndAndFlags(src, p, end, clsTbl)
                        tokKind = JavaScriptTokenKind.NUMBER; tokEnd = (packed ushr 32).toInt(); ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = JavaScriptTokenKind.DOT; tokEnd = p + 1; ctx = CTX_AFTER_OPERAND
                    }
                }

                R_EQ -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.STRICT_EQ; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.EQ; tokEnd = p + 2
                        }
                        '>' -> { tokKind = JavaScriptTokenKind.ARROW; tokEnd = p + 2 }
                        else -> { tokKind = JavaScriptTokenKind.ASSIGN; tokEnd = p + 1 }
                    }
                    ctx = CTX_EXPR_START
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { tokKind = JavaScriptTokenKind.PLUS_PLUS; tokEnd = p + 2; ctx = CTX_AFTER_OPERAND }
                        '=' -> { tokKind = JavaScriptTokenKind.PLUS_ASSIGN; tokEnd = p + 2; ctx = CTX_EXPR_START }
                        else -> { tokKind = JavaScriptTokenKind.PLUS; tokEnd = p + 1; ctx = CTX_EXPR_START }
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '-' -> {
                            if (p + 2 < end && src[p + 2] == '>' && (precededByNewline || count == 0 || onlyWsOrBlockCommentsOnLine(src, p))) {
                                tokKind = JavaScriptTokenKind.COMMENT
                                tokEnd = scanLineCommentEnd(src, p + 3, end)
                            } else {
                                tokKind = JavaScriptTokenKind.MINUS_MINUS; tokEnd = p + 2; ctx = CTX_AFTER_OPERAND
                            }
                        }
                        '=' -> { tokKind = JavaScriptTokenKind.MINUS_ASSIGN; tokEnd = p + 2; ctx = CTX_EXPR_START }
                        else -> { tokKind = JavaScriptTokenKind.MINUS; tokEnd = p + 1; ctx = CTX_EXPR_START }
                    }
                }

                R_STAR -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '*') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.STAR_STAR_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.STAR_STAR; tokEnd = p + 2
                        }
                    } else if (n1 == '=') {
                        tokKind = JavaScriptTokenKind.STAR_ASSIGN; tokEnd = p + 2
                    } else {
                        tokKind = JavaScriptTokenKind.STAR; tokEnd = p + 1
                    }
                    ctx = CTX_EXPR_START
                }

                R_HASH -> {
                    val packed = scanPrivateIdent(src, p, end, clsTbl)
                    tokEnd = (packed ushr 32).toInt()
                    if (packed.toInt() != 0) {
                        tokKind = JavaScriptTokenKind.PRIVATE_IDENT
                        tokExtra = JavaScriptTokenKind.FLAG_PRIVATE_ID
                        ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = JavaScriptTokenKind.INVALID
                    }
                }

                R_STRING -> {
                    val packed = scanStringEndAndFlags(src, p, end, src[p])
                    tokKind = JavaScriptTokenKind.STRING
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                    ctx = CTX_AFTER_OPERAND
                }

                R_BACKTICK -> {
                    outCount = count
                    val packed = handleBacktickSlow(src, p, end, precededByNewline)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    ctx = ((packed ushr 1) and 7L).toInt()
                    lastNonCommentKind = outLastNonComment
                    p = (packed ushr 32).toInt()
                    if ((packed and 16L) != 0L) break
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_SLASH_REGEX -> {
                    val next = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (next == '/') {
                        var q = p + 2
                        while (q < end && !isJsLineTerminator(src[q])) q++
                        tokKind = JavaScriptTokenKind.COMMENT; tokEnd = q
                    } else if (next == '*') {
                        outCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/'), precededByNewline, ctx)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        ctx = ((packed ushr 1) and 7L).toInt()
                        p = (packed ushr 32).toInt()
                        if ((packed and 16L) != 0L) break
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (!(lastNonCommentKind == JavaScriptTokenKind.LT && tokStart > 0 && src[tokStart - 1] == '<')) {
                        val packed = scanRegexEndAndFlags(src, tokStart, end, clsTbl)
                        tokKind = JavaScriptTokenKind.REGEX
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                        ctx = CTX_AFTER_OPERAND
                    } else if (next == '=') {
                        tokKind = JavaScriptTokenKind.SLASH_ASSIGN; tokEnd = p + 2
                    } else {
                        tokKind = JavaScriptTokenKind.SLASH; tokEnd = p + 1
                    }
                }

                R_SLASH_DIV -> {
                    val next = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (next == '/') {
                        var q = p + 2
                        while (q < end && !isJsLineTerminator(src[q])) q++
                        tokKind = JavaScriptTokenKind.COMMENT; tokEnd = q
                    } else if (next == '*') {
                        outCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/'), precededByNewline, ctx)
                        count = outCount
                        if (outCap != cap) {
                            cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        ctx = ((packed ushr 1) and 7L).toInt()
                        p = (packed ushr 32).toInt()
                        if ((packed and 16L) != 0L) break
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (next == '=') {
                        tokKind = JavaScriptTokenKind.SLASH_ASSIGN; tokEnd = p + 2; ctx = CTX_EXPR_START
                    } else {
                        tokKind = JavaScriptTokenKind.SLASH; tokEnd = p + 1; ctx = CTX_EXPR_START
                    }
                }

                R_QUESTION -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '?') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.NULLISH_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.NULLISH; tokEnd = p + 2
                        }
                        ctx = CTX_EXPR_START
                    } else if (n1 == '.' && !(p + 2 < end && src[p + 2] in '0'..'9')) {
                        tokKind = JavaScriptTokenKind.OPTIONAL_CHAIN; tokEnd = p + 2; ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = JavaScriptTokenKind.QUESTION; tokEnd = p + 1; ctx = CTX_EXPR_START
                    }
                }

                R_BANG -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '=') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.STRICT_NEQ; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.NEQ; tokEnd = p + 2
                        }
                    } else {
                        tokKind = JavaScriptTokenKind.BANG; tokEnd = p + 1
                    }
                    ctx = CTX_EXPR_START
                }

                R_PERCENT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaScriptTokenKind.PERCENT_ASSIGN else JavaScriptTokenKind.PERCENT
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_EXPR_START
                }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '!' -> if (p + 3 < end && src[p + 2] == '-' && src[p + 3] == '-') {
                            tokKind = JavaScriptTokenKind.COMMENT
                            tokEnd = scanLineCommentEnd(src, p + 4, end)
                        } else {
                            tokKind = JavaScriptTokenKind.LT; tokEnd = p + 1
                            ctx = CTX_EXPR_START
                        }
                        '<' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.SHL_ASSIGN; tokEnd = p + 3
                            ctx = CTX_EXPR_START
                        } else {
                            tokKind = JavaScriptTokenKind.SHL; tokEnd = p + 2
                            ctx = CTX_EXPR_START
                        }
                        '=' -> { tokKind = JavaScriptTokenKind.LTE; tokEnd = p + 2; ctx = CTX_EXPR_START }
                        else -> { tokKind = JavaScriptTokenKind.LT; tokEnd = p + 1; ctx = CTX_EXPR_START }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> {
                            val n2 = if (p + 2 < end) src[p + 2] else '\u0000'
                            if (n2 == '>') {
                                if (p + 3 < end && src[p + 3] == '=') {
                                    tokKind = JavaScriptTokenKind.USHR_ASSIGN; tokEnd = p + 4
                                } else {
                                    tokKind = JavaScriptTokenKind.USHR; tokEnd = p + 3
                                }
                            } else if (n2 == '=') {
                                tokKind = JavaScriptTokenKind.SHR_ASSIGN; tokEnd = p + 3
                            } else {
                                tokKind = JavaScriptTokenKind.SHR; tokEnd = p + 2
                            }
                        }
                        '=' -> { tokKind = JavaScriptTokenKind.GTE; tokEnd = p + 2 }
                        else -> { tokKind = JavaScriptTokenKind.GT; tokEnd = p + 1 }
                    }
                    ctx = CTX_EXPR_START
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.AND_AND_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.AND_AND; tokEnd = p + 2
                        }
                        '=' -> { tokKind = JavaScriptTokenKind.AMP_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaScriptTokenKind.AMP; tokEnd = p + 1 }
                    }
                    ctx = CTX_EXPR_START
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = JavaScriptTokenKind.OR_OR_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = JavaScriptTokenKind.OR_OR; tokEnd = p + 2
                        }
                        '=' -> { tokKind = JavaScriptTokenKind.PIPE_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = JavaScriptTokenKind.PIPE; tokEnd = p + 1 }
                    }
                    ctx = CTX_EXPR_START
                }

                R_CARET -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) JavaScriptTokenKind.CARET_ASSIGN else JavaScriptTokenKind.CARET
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_EXPR_START
                }

                R_NON_ASCII -> {
                    val ch = src[p]
                    if (ch == '\u2028' || ch == '\u2029') {
                        precededByNewline = true
                        p++
                        continue
                    } else if (ch.isLetter()) {
                        tokKind = JavaScriptTokenKind.IDENT
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                        ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = JavaScriptTokenKind.INVALID
                        tokEnd = p + 1
                    }
                }

                R_CONT_BLOCK_COMMENT, R_CONT_DOC_COMMENT -> {
                    outCount = count
                    val packed = handleBlockCommentSlow(src, tokStart, p, end, route == R_CONT_DOC_COMMENT, precededByNewline, CTX_EXPR_START)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    ctx = ((packed ushr 1) and 7L).toInt()
                    p = (packed ushr 32).toInt()
                    if ((packed and 16L) != 0L) break
                    continue
                }

                R_CONT_TEMPLATE -> {
                    outCount = count
                    val packed = handleTemplateContSlow(src, p, end, precededByNewline)
                    count = outCount
                    if (outCap != cap) {
                        cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    ctx = ((packed ushr 1) and 7L).toInt()
                    lastNonCommentKind = outLastNonComment
                    p = (packed ushr 32).toInt()
                    if ((packed and 16L) != 0L) break
                    continue
                }

                else -> {
                    tokKind = JavaScriptTokenKind.INVALID
                    tokEnd = p + 1
                }
            }

            // Single shared emit site for all single-token arms
            if (count + 1 >= cap) {
                growOutArrays(2)
                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
            }
            val nlFlag = if (precededByNewline) JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = false
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            val packedFlags = if (tokKind == JavaScriptTokenKind.COMMENT || tokKind == JavaScriptTokenKind.DOC_COMMENT) {
                hasComments = true
                if ((tokExtra and JavaScriptTokenKind.FLAG_MULTILINE) != 0) recordCommentFoldIndex(count)
                (if (tokKind == JavaScriptTokenKind.DOC_COMMENT) JS_CAT_DOC_COMMENT else JS_CAT_COMMENT) or nlFlag or tokExtra
            } else {
                lastNonCommentKind = tokKind
                catLut[tokKind] or nlFlag or tokExtra
            }
            flags[count] = packedFlags
            if (tokKind == JavaScriptTokenKind.INVALID ||
                (tokExtra and (JavaScriptTokenKind.FLAG_UNTERMINATED or JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS)) != 0
            ) {
                recordErrorIndex(count)
            }
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count

        val mode = when (ctx) {
            CTX_BLOCK_COMMENT -> MODE_BLOCK_COMMENT
            CTX_DOC_COMMENT -> MODE_DOC_COMMENT
            CTX_TEMPLATE_BODY -> if (tplOpenBody) MODE_TEMPLATE else MODE_NORMAL
            else -> MODE_NORMAL
        }
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = encodeTemplateStack(tplDepth, tplDepth0),
            primaryMode = mode
        )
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

    private fun appendOutToken(kind: Int, start: Int, end: Int, fullFlags: Int): Int {
        val c = outCount
        if (c + 1 >= outCap) growOutArrays(2)
        outKinds[c] = kind
        outStarts[c] = start
        outEnds[c] = end
        outFlags[c] = fullFlags
        outCount = c + 1
        return c
    }

    private fun incTemplateBrace() {
        if (tplDepth == 1) tplDepth0++ else templateBraceDepths!![tplDepth - 1]++
    }

    private fun decTemplateBraceIsZero(): Boolean {
        val rem = if (tplDepth == 1) --tplDepth0 else --templateBraceDepths!![tplDepth - 1]
        return rem == 0
    }

    private fun handleBlockCommentSlow(
        src: String,
        tokStart: Int,
        scanFrom: Int,
        end: Int,
        isDoc: Boolean,
        nlBefore: Boolean,
        ctxIfClosed: Int
    ): Long {
        val packed = scanBlockCommentEnd(src, scanFrom, end)
        val cEnd = (packed ushr 32).toInt()
        val low = packed.toInt()
        val closed = (low and 1) != 0
        val hasNl = (low and 2) != 0
        if (cEnd > tokStart) {
            val nlFlag = if (nlBefore) JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            val cFlags = nlFlag or JavaScriptTokenKind.FLAG_MULTILINE or
                (if (isDoc) JavaScriptTokenKind.FLAG_DOC_COMMENT else 0) or
                (if (closed) 0 else JavaScriptTokenKind.FLAG_UNTERMINATED)
            val cKind = if (isDoc) JavaScriptTokenKind.DOC_COMMENT else JavaScriptTokenKind.COMMENT
            val catBits = if (isDoc) JS_CAT_DOC_COMMENT else JS_CAT_COMMENT
            val idx = appendOutToken(cKind, tokStart, cEnd, catBits or cFlags)
            hasComments = true
            recordCommentFoldIndex(idx)
            if (!closed) recordErrorIndex(idx)
        }
        val nextCtx = if (closed) ctxIfClosed else if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
        val nextNlBit = if (hasNl) 1L else 0L
        val breakBit = if (closed) 0L else 16L
        return (cEnd.toLong() shl 32) or nextNlBit or (nextCtx.toLong() shl 1) or breakBit
    }

    private fun handleBacktickSlow(src: String, p: Int, end: Int, nlBefore: Boolean): Long =
        emitTemplateAfterScan(
            src,
            tokStart = p,
            scanFrom = p + 1,
            end = end,
            closedKind = JavaScriptTokenKind.TEMPLATE_NO_SUBST,
            exprKind = JavaScriptTokenKind.TEMPLATE_HEAD,
            nlBefore = nlBefore,
            emitEmptyUnterm = true
        )

    private fun handleTemplateCloseBraceSlow(src: String, p: Int, end: Int, nlBefore: Boolean): Long {
        tplDepth--
        val nl = if (nlBefore) JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        appendOutToken(
            JavaScriptTokenKind.TEMPLATE_EXPR_END,
            p,
            p + 1,
            JS_CAT_ORDINAL_LUT[JavaScriptTokenKind.TEMPLATE_EXPR_END] or nl
        )
        outLastNonComment = JavaScriptTokenKind.TEMPLATE_EXPR_END
        return emitTemplateAfterScan(
            src,
            tokStart = p + 1,
            scanFrom = p + 1,
            end = end,
            closedKind = JavaScriptTokenKind.TEMPLATE_TAIL,
            exprKind = JavaScriptTokenKind.TEMPLATE_MIDDLE,
            nlBefore = false,
            emitEmptyUnterm = false
        )
    }

    private fun handleTemplateContSlow(src: String, p: Int, end: Int, nlBefore: Boolean): Long =
        emitTemplateAfterScan(
            src,
            tokStart = p,
            scanFrom = p,
            end = end,
            closedKind = JavaScriptTokenKind.TEMPLATE_TAIL,
            exprKind = JavaScriptTokenKind.TEMPLATE_MIDDLE,
            nlBefore = nlBefore,
            emitEmptyUnterm = false
        )

    private fun emitTemplateAfterScan(
        src: String,
        tokStart: Int,
        scanFrom: Int,
        end: Int,
        closedKind: Int,
        exprKind: Int,
        nlBefore: Boolean,
        emitEmptyUnterm: Boolean
    ): Long {
        val packed = scanTemplateEndAndFlags(src, scanFrom, end)
        val segEnd = (packed ushr 32).toInt()
        val low = packed.toInt()
        val resCode = low and TPL_RES_MASK
        val tokExtra = low and TPL_EXTRA_FLAGS_MASK
        val nl = if (nlBefore || (low and TPL_HAS_NL) != 0) JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        val catLut = JS_CAT_ORDINAL_LUT
        tplOpenBody = false
        return if (resCode == TPL_RES_CLOSED) {
            appendOutToken(closedKind, tokStart, segEnd, catLut[closedKind] or nl or tokExtra)
            outLastNonComment = closedKind
            (segEnd.toLong() shl 32) or (CTX_AFTER_OPERAND.toLong() shl 1)
        } else if (resCode == TPL_RES_EXPR) {
            appendOutToken(exprKind, tokStart, segEnd, catLut[exprKind] or nl or tokExtra)
            val exprEnd = segEnd + 2
            appendOutToken(
                JavaScriptTokenKind.TEMPLATE_EXPR_START,
                segEnd,
                exprEnd,
                catLut[JavaScriptTokenKind.TEMPLATE_EXPR_START]
            )
            outLastNonComment = JavaScriptTokenKind.TEMPLATE_EXPR_START
            if (tplDepth == 0) {
                tplDepth0 = 1
                tplDepth = 1
            } else {
                tplDepth = pushTemplateOverflow(tplDepth, tplDepth0, 1)
            }
            (exprEnd.toLong() shl 32) or (CTX_EXPR_START.toLong() shl 1)
        } else {
            tplOpenBody = true
            if (emitEmptyUnterm || segEnd > tokStart) {
                val idx = appendOutToken(
                    closedKind,
                    tokStart,
                    segEnd,
                    catLut[closedKind] or nl or tokExtra or JavaScriptTokenKind.FLAG_UNTERMINATED
                )
                recordErrorIndex(idx)
                outLastNonComment = closedKind
            }
            (segEnd.toLong() shl 32) or (CTX_TEMPLATE_BODY.toLong() shl 1) or 16L
        }
    }

    private fun scanIdentRareTail(src: String, q: Int, end: Int, nc: Int, clsTbl: ByteArray): Long {
        if (nc == '\\'.code && q + 1 < end && src[q + 1] == 'u') {
            val escEnd = scanUnicodeEscape(src, q, end)
            if (escEnd > q) {
                val newQ = scanNonAsciiIdentTail(src, escEnd, end, clsTbl)
                return (newQ.toLong() shl 32) or JavaScriptTokenKind.FLAG_ESCAPED.toLong()
            }
        } else if (nc >= 128 && nc.toChar().isLetterOrDigit()) {
            val newQ = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
            return newQ.toLong() shl 32
        }
        return -1L
    }

    private fun scanBackslashIdentEnd(src: String, p: Int, end: Int, clsTbl: ByteArray): Int {
        val escEnd = scanUnicodeEscape(src, p, end)
        return if (escEnd > p) scanNonAsciiIdentTail(src, escEnd, end, clsTbl) else p
    }

    private fun scanLineCommentEnd(src: String, start: Int, end: Int): Int {
        var q = start
        while (q < end && !isJsLineTerminator(src[q])) q++
        return q
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and JS_MASK_IDENT_PART) != 0) {
                    q++
                } else if (ch == '\\' && q + 1 < end && src[q + 1] == 'u') {
                    val escEnd = scanUnicodeEscape(src, q, end)
                    if (escEnd > q) q = escEnd else break
                } else {
                    break
                }
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
    }

    private fun scanUnicodeEscape(src: String, start: Int, end: Int): Int {
        if (start + 1 >= end || src[start] != '\\' || src[start + 1] != 'u') return start
        if (start + 2 < end && src[start + 2] == '{') {
            var q = start + 3
            var digits = 0
            while (q < end && src[q] != '}') {
                if (!isHexChar(src[q])) return start
                digits++
                q++
            }
            return if (digits > 0 && q < end && src[q] == '}') q + 1 else start
        }
        if (start + 5 < end) {
            for (i in 2..5) {
                if (!isHexChar(src[start + i])) return start
            }
            return start + 6
        }
        return start
    }

    private fun isHexChar(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun isJsLineTerminator(c: Char): Boolean =
        c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029'

    private fun scanPrivateIdent(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        if (start + 1 >= end) return ((start + 1).toLong() shl 32)
        val c1 = src[start + 1]
        val code1 = c1.code
        val ok = if (code1 < 128) (clsTbl[code1].toInt() and JS_MASK_IDENT_START) != 0 else c1.isLetter()
        if (!ok) return ((start + 1).toLong() shl 32)
        val q = scanNonAsciiIdentTail(src, start + 2, end, clsTbl)
        return (q.toLong() shl 32) or 1L
    }

    private fun scanBlockCommentEnd(src: String, start: Int, end: Int): Long {
        var p = start
        var hasNl = 0
        while (p < end) {
            val c = src[p]
            if (c == '*' && p + 1 < end && src[p + 1] == '/') {
                return ((p + 2).toLong() shl 32) or (1 or hasNl).toLong()
            }
            if (isJsLineTerminator(c)) hasNl = 2
            p++
        }
        return (p.toLong() shl 32) or hasNl.toLong()
    }

    private fun scanStringEndAndFlags(src: String, start: Int, end: Int, quote: Char): Long {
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
                extra = extra or JavaScriptTokenKind.FLAG_ESCAPED
                p++
                if (p < end) {
                    val esc = src[p]
                    if (esc == '\r' && p + 1 < end && src[p + 1] == '\n') {
                        p += 2
                        extra = extra or JavaScriptTokenKind.FLAG_MULTILINE
                    } else {
                        if (isJsLineTerminator(esc)) extra = extra or JavaScriptTokenKind.FLAG_MULTILINE
                        p++
                    }
                }
            } else if (isJsLineTerminator(c)) {
                break
            } else {
                p++
            }
        }
        if (!closed) extra = extra or JavaScriptTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanTemplateEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start
        var extra = 0
        var hasNl = 0
        while (p < end) {
            val c = src[p]
            if (c == '`') {
                return ((p + 1).toLong() shl 32) or ((TPL_RES_CLOSED or hasNl or extra).toLong() and 0xFFFFFFFFL)
            } else if (c == '$' && p + 1 < end && src[p + 1] == '{') {
                return (p.toLong() shl 32) or ((TPL_RES_EXPR or hasNl or extra).toLong() and 0xFFFFFFFFL)
            } else if (c == '\\') {
                extra = extra or JavaScriptTokenKind.FLAG_ESCAPED
                p++
                if (p < end) {
                    if (src[p] == '\n' || src[p] == '\r') extra = extra or JavaScriptTokenKind.FLAG_MULTILINE
                    p++
                }
            } else {
                if (c == '\n' || c == '\r') {
                    extra = extra or JavaScriptTokenKind.FLAG_MULTILINE
                    hasNl = TPL_HAS_NL
                }
                p++
            }
        }
        return (p.toLong() shl 32) or ((TPL_RES_UNTERM or hasNl or extra).toLong() and 0xFFFFFFFFL)
    }

    private fun scanRegexEndAndFlags(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        var p = start + 1
        var inCharClass = false
        var closed = false
        var extra = 0
        while (p < end) {
            val c = src[p]
            if (isJsLineTerminator(c)) {
                break
            } else if (c == '\\') {
                extra = extra or JavaScriptTokenKind.FLAG_ESCAPED
                p++
                if (p < end && !isJsLineTerminator(src[p])) p++
            } else if (c == '[') {
                inCharClass = true
                p++
            } else if (c == ']') {
                inCharClass = false
                p++
            } else if (c == '/' && !inCharClass) {
                p++
                closed = true
                break
            } else {
                p++
            }
        }
        if (closed) {
            return scanRegexFlagsAndValidate(src, p, end, clsTbl, extra)
        }
        extra = extra or JavaScriptTokenKind.FLAG_UNTERMINATED or JavaScriptTokenKind.FLAG_REGEX_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanRegexFlagsAndValidate(
        src: String,
        start: Int,
        end: Int,
        clsTbl: ByteArray,
        initialExtra: Int
    ): Long {
        var p = start
        var extra = initialExtra
        var flagMask = 0
        while (p < end) {
            val fc = src[p]
            val bit = when (fc) {
                'd' -> 1 shl 0
                'g' -> 1 shl 1
                'i' -> 1 shl 2
                'm' -> 1 shl 3
                's' -> 1 shl 4
                'u' -> 1 shl 5
                'v' -> 1 shl 6
                'y' -> 1 shl 7
                else -> -1
            }
            if (bit > 0) {
                if ((flagMask and bit) != 0) {
                    extra = extra or JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS
                }
                flagMask = flagMask or bit
                p++
            } else if ((fc.code < 128 && (clsTbl[fc.code].toInt() and JS_MASK_IDENT_PART) != 0) ||
                (fc.code >= 128 && fc.isLetterOrDigit())
            ) {
                extra = extra or JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS
                p++
            } else {
                break
            }
        }
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanNumberEndAndFlags(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        var p = start
        var extra = 0
        if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < end) {
                        val ch = src[p]
                        val code = ch.code
                        if ((code < 128 && (clsTbl[code].toInt() and JS_MASK_HEX) != 0) || ch == '_') p++ else break
                    }
                    if (p < end && src[p] == 'n') { p++; extra = extra or JavaScriptTokenKind.FLAG_BIGINT }
                    return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    if (p < end && src[p] == 'n') { p++; extra = extra or JavaScriptTokenKind.FLAG_BIGINT }
                    return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
                }
                'o', 'O' -> {
                    p += 2
                    while (p < end && (src[p] in '0'..'7' || src[p] == '_')) p++
                    if (p < end && src[p] == 'n') { p++; extra = extra or JavaScriptTokenKind.FLAG_BIGINT }
                    return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
                }
            }
        }
        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        var isFloat = false
        if (p < end && src[p] == '.') {
            isFloat = true
            p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            isFloat = true
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (!isFloat && p < end && src[p] == 'n') {
            p++
            extra = extra or JavaScriptTokenKind.FLAG_BIGINT
        }
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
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

    private fun pushTemplateOverflow(d: Int, depth0: Int, newVal: Int): Int {
        var arr = templateBraceDepths
        if (arr == null) {
            arr = IntArray(8)
            arr[0] = depth0
            templateBraceDepths = arr
        } else if (d == arr.size) {
            arr = arr.copyOf(arr.size shl 1)
            templateBraceDepths = arr
        }
        if (d == 1) arr[0] = depth0
        arr[d] = newVal
        return d + 1
    }

    private fun pushParenOverflow(idx: Int, flag: Boolean) {
        var arr = parenOverflow
        if (arr == null) {
            arr = BooleanArray(32)
            parenOverflow = arr
        } else if (idx >= arr.size) {
            arr = arr.copyOf(arr.size shl 1)
            parenOverflow = arr
        }
        arr[idx] = flag
    }

    private fun pushBraceOverflow(idx: Int, flag: Boolean) {
        var arr = braceOverflow
        if (arr == null) {
            arr = BooleanArray(32)
            braceOverflow = arr
        } else if (idx >= arr.size) {
            arr = arr.copyOf(arr.size shl 1)
            braceOverflow = arr
        }
        arr[idx] = flag
    }

    private fun encodeTemplateStack(d: Int, depth0: Int): Long {
        if (d == 0) return 0L
        if (d == 1) return (1L shl 8) or (depth0.toLong() and 0xFFL)
        val arr = templateBraceDepths ?: return 0L
        var h = d.toLong()
        val count = minOf(d, 6)
        h = (h shl 8) or (depth0.toLong() and 0xFFL)
        for (i in 1 until count) {
            h = (h shl 8) or (arr[i].toLong() and 0xFFL)
        }
        return h
    }

    private fun decodeTemplateStack(hash: Long): Int {
        if (hash == 0L) return 0
        var d = 0
        var tmp = hash
        val entries = IntArray(6)
        while (tmp > 7L && d < 6) {
            entries[d++] = (tmp and 0xFFL).toInt()
            tmp = tmp ushr 8
        }
        val declared = tmp.toInt().coerceIn(0, 6)
        if (declared == 0) return 0
        var arr = templateBraceDepths
        if (arr == null) {
            arr = IntArray(8)
            templateBraceDepths = arr
        }
        for (i in 0 until declared) {
            arr[i] = entries[declared - 1 - i].coerceAtLeast(1)
        }
        return declared
    }

    private fun onlyWsOrBlockCommentsOnLine(src: String, pos: Int): Boolean {
        var i = pos - 1
        while (i >= 0) {
            val ch = src[i]
            if (ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029') return true
            if (ch == ' ' || ch == '\t' || ch == '\u000B' || ch == '\u000C' || ch == '\u00A0' || ch == '\uFEFF') {
                i--
                continue
            }
            if (ch == '/' && i > 0 && src[i - 1] == '*') {
                i -= 2
                var closed = false
                while (i >= 0) {
                    val c = src[i]
                    if (c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029') return false
                    if (c == '*' && i > 0 && src[i - 1] == '/') {
                        i -= 2
                        closed = true
                        break
                    }
                    i--
                }
                if (!closed) return false
                continue
            }
            return false
        }
        return true
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_DOC_COMMENT: Int = 2
        const val MODE_TEMPLATE: Int = 3

        private const val TPL_RES_CLOSED: Int = 0
        private const val TPL_RES_EXPR: Int = 1
        private const val TPL_RES_UNTERM: Int = 2
        private const val TPL_RES_MASK: Int = 3
        private const val TPL_HAS_NL: Int = 4
        private const val TPL_EXTRA_FLAGS_MASK: Int =
            JavaScriptTokenKind.FLAG_ESCAPED or JavaScriptTokenKind.FLAG_MULTILINE
    }
}
