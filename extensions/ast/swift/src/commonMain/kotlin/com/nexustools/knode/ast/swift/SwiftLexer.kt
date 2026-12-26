package com.nexustools.knode.ast.swift

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstTokenCategory

private const val SW_MASK_IDENT_START: Int = 1
private const val SW_MASK_IDENT_PART: Int = 2
private const val SW_MASK_HEX: Int = 4
private const val SW_MASK_WS: Int = 8
private const val SW_MASK_NL: Int = 16
private const val SW_MASK_NUM_SPECIAL: Int = 32

private val SWIFT_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(SW_MASK_IDENT_START or SW_MASK_IDENT_PART, 'a'..'z')
    .add(SW_MASK_IDENT_START or SW_MASK_IDENT_PART, 'A'..'Z')
    .add(SW_MASK_IDENT_START or SW_MASK_IDENT_PART, "_")
    .add(SW_MASK_IDENT_PART, '0'..'9')
    .add(SW_MASK_HEX, '0'..'9')
    .add(SW_MASK_HEX, 'a'..'f')
    .add(SW_MASK_HEX, 'A'..'F')
    .add(SW_MASK_WS, " \t\u000B\u000C\n\r")
    .add(SW_MASK_NL, "\n\r")
    .add(SW_MASK_NUM_SPECIAL, ".eEpP_xXbBoO")
    .build()

private val SW_CAT_ORDINAL_LUT: IntArray = IntArray(256) { k ->
    SwiftTokenKind.categoryOf(k).ordinal and SwiftTokenKind.CATEGORY_MASK
}

private val SW_CAT_COMMENT: Int = AstTokenCategory.COMMENT.ordinal and SwiftTokenKind.CATEGORY_MASK
private val SW_CAT_DOC_COMMENT: Int = AstTokenCategory.DOC_COMMENT.ordinal and SwiftTokenKind.CATEGORY_MASK

private val SW_CAN_REGEX_LUT: BooleanArray = BooleanArray(256).apply {
    this[SwiftTokenKind.KW_RETURN] = true
    this[SwiftTokenKind.KW_TRY] = true
    this[SwiftTokenKind.KW_AWAIT] = true
    this[SwiftTokenKind.KW_THROW] = true
    this[SwiftTokenKind.KW_CASE] = true
    this[SwiftTokenKind.KW_IN] = true
}

private val SWIFT_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("as", SwiftTokenKind.KW_AS)
    .add("do", SwiftTokenKind.KW_DO)
    .add("if", SwiftTokenKind.KW_IF)
    .add("in", SwiftTokenKind.KW_IN)
    .add("is", SwiftTokenKind.KW_IS)
    .add("any", SwiftTokenKind.KW_ANY)
    .add("for", SwiftTokenKind.KW_FOR)
    .add("get", SwiftTokenKind.KW_GET)
    .add("let", SwiftTokenKind.KW_LET)
    .add("nil", SwiftTokenKind.KW_NIL)
    .add("set", SwiftTokenKind.KW_SET)
    .add("try", SwiftTokenKind.KW_TRY)
    .add("var", SwiftTokenKind.KW_VAR)
    .add("Self", SwiftTokenKind.KW_CAP_SELF)
    .add("case", SwiftTokenKind.KW_CASE)
    .add("else", SwiftTokenKind.KW_ELSE)
    .add("enum", SwiftTokenKind.KW_ENUM)
    .add("func", SwiftTokenKind.KW_FUNC)
    .add("init", SwiftTokenKind.KW_INIT)
    .add("lazy", SwiftTokenKind.KW_LAZY)
    .add("open", SwiftTokenKind.KW_OPEN)
    .add("self", SwiftTokenKind.KW_SELF)
    .add("some", SwiftTokenKind.KW_SOME)
    .add("true", SwiftTokenKind.KW_TRUE)
    .add("weak", SwiftTokenKind.KW_WEAK)
    .add("actor", SwiftTokenKind.KW_ACTOR)
    .add("async", SwiftTokenKind.KW_ASYNC)
    .add("await", SwiftTokenKind.KW_AWAIT)
    .add("break", SwiftTokenKind.KW_BREAK)
    .add("class", SwiftTokenKind.KW_CLASS)
    .add("catch", SwiftTokenKind.KW_CATCH)
    .add("defer", SwiftTokenKind.KW_DEFER)
    .add("false", SwiftTokenKind.KW_FALSE)
    .add("final", SwiftTokenKind.KW_FINAL)
    .add("guard", SwiftTokenKind.KW_GUARD)
    .add("inout", SwiftTokenKind.KW_INOUT)
    .add("macro", SwiftTokenKind.KW_MACRO)
    .add("super", SwiftTokenKind.KW_SUPER)
    .add("throw", SwiftTokenKind.KW_THROW)
    .add("where", SwiftTokenKind.KW_WHERE)
    .add("while", SwiftTokenKind.KW_WHILE)
    .add("deinit", SwiftTokenKind.KW_DEINIT)
    .add("didSet", SwiftTokenKind.KW_DIDSET)
    .add("import", SwiftTokenKind.KW_IMPORT)
    .add("public", SwiftTokenKind.KW_PUBLIC)
    .add("return", SwiftTokenKind.KW_RETURN)
    .add("repeat", SwiftTokenKind.KW_REPEAT)
    .add("struct", SwiftTokenKind.KW_STRUCT)
    .add("static", SwiftTokenKind.KW_STATIC)
    .add("switch", SwiftTokenKind.KW_SWITCH)
    .add("throws", SwiftTokenKind.KW_THROWS)
    .add("default", SwiftTokenKind.KW_DEFAULT)
    .add("private", SwiftTokenKind.KW_PRIVATE)
    .add("package", SwiftTokenKind.KW_PACKAGE)
    .add("sending", SwiftTokenKind.KW_SENDING)
    .add("unowned", SwiftTokenKind.KW_UNOWNED)
    .add("willSet", SwiftTokenKind.KW_WILLSET)
    .add("continue", SwiftTokenKind.KW_CONTINUE)
    .add("internal", SwiftTokenKind.KW_INTERNAL)
    .add("isolated", SwiftTokenKind.KW_ISOLATED)
    .add("indirect", SwiftTokenKind.KW_INDIRECT)
    .add("mutating", SwiftTokenKind.KW_MUTATING)
    .add("operator", SwiftTokenKind.KW_OPERATOR)
    .add("override", SwiftTokenKind.KW_OVERRIDE)
    .add("protocol", SwiftTokenKind.KW_PROTOCOL)
    .add("rethrows", SwiftTokenKind.KW_RETHROWS)
    .add("required", SwiftTokenKind.KW_REQUIRED)
    .add("borrowing", SwiftTokenKind.KW_BORROWING)
    .add("consuming", SwiftTokenKind.KW_CONSUMING)
    .add("extension", SwiftTokenKind.KW_EXTENSION)
    .add("subscript", SwiftTokenKind.KW_SUBSCRIPT)
    .add("typealias", SwiftTokenKind.KW_TYPEALIAS)
    .add("convenience", SwiftTokenKind.KW_CONVENIENCE)
    .add("distributed", SwiftTokenKind.KW_DISTRIBUTED)
    .add("fileprivate", SwiftTokenKind.KW_FILEPRIVATE)
    .add("fallthrough", SwiftTokenKind.KW_FALLTHROUGH)
    .add("nonisolated", SwiftTokenKind.KW_NONISOLATED)
    .add("nonmutating", SwiftTokenKind.KW_NONMUTATING)
    .add("associatedtype", SwiftTokenKind.KW_ASSOCIATEDTYPE)
    .add("precedencegroup", SwiftTokenKind.KW_PRECEDENCEGROUP)
    .build()

private const val CTX_REGEX_START: Int = 0
private const val CTX_AFTER_OPERAND: Int = 1
private const val CTX_BLOCK_COMMENT: Int = 2
private const val CTX_DOC_COMMENT: Int = 3
private const val CTX_STR_SINGLE: Int = 4
private const val CTX_STR_MULTI: Int = 5

// Contiguous route IDs 0..38 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_SLASH_REGEX: Int = 3
private const val R_SLASH_DIV: Int = 4
private const val R_HASH: Int = 5
private const val R_DQUOTE: Int = 6
private const val R_BACKTICK: Int = 7
private const val R_DOLLAR: Int = 8
private const val R_AT: Int = 9
private const val R_LPAREN: Int = 10
private const val R_RPAREN: Int = 11
private const val R_LBRACE: Int = 12
private const val R_RBRACE: Int = 13
private const val R_LBRACKET: Int = 14
private const val R_RBRACKET: Int = 15
private const val R_SEMI: Int = 16
private const val R_COMMA: Int = 17
private const val R_COLON: Int = 18
private const val R_TILDE: Int = 19
private const val R_QUESTION: Int = 20
private const val R_DOT: Int = 21
private const val R_EQ: Int = 22
private const val R_BANG: Int = 23
private const val R_MINUS: Int = 24
private const val R_PLUS: Int = 25
private const val R_STAR: Int = 26
private const val R_PERCENT: Int = 27
private const val R_LT: Int = 28
private const val R_GT: Int = 29
private const val R_AMP: Int = 30
private const val R_PIPE: Int = 31
private const val R_CARET: Int = 32
private const val R_NON_ASCII: Int = 33
private const val R_INVALID: Int = 34
private const val R_CONT_BLOCK_COMMENT: Int = 35
private const val R_CONT_DOC_COMMENT: Int = 36
private const val R_CONT_STR_SINGLE: Int = 37
private const val R_CONT_STR_MULTI: Int = 38

private fun LexRouteTableBuilder.ContextBuilder.addSwiftCodeRoutes(slashRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C\n\r", R_WS)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route('_', R_IDENT)
    route('0'..'9', R_NUM)

    route('/', slashRoute)
    route('#', R_HASH)
    route('"', R_DQUOTE)
    route('`', R_BACKTICK)
    route('$', R_DOLLAR)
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
    route('~', R_TILDE)
    route('?', R_QUESTION)
    route('.', R_DOT)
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

private val SWIFT_ROUTES: LexRouteTable = LexRouteTableBuilder(6)
    .context(CTX_REGEX_START) { addSwiftCodeRoutes(R_SLASH_REGEX) }
    .context(CTX_AFTER_OPERAND) { addSwiftCodeRoutes(R_SLASH_DIV) }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_DOC_COMMENT) {
        default(R_CONT_DOC_COMMENT)
        nonLatin1(R_CONT_DOC_COMMENT)
    }
    .context(CTX_STR_SINGLE) {
        default(R_CONT_STR_SINGLE)
        nonLatin1(R_CONT_STR_SINGLE)
    }
    .context(CTX_STR_MULTI) {
        default(R_CONT_STR_MULTI)
        nonLatin1(R_CONT_STR_MULTI)
    }
    .build()

internal class SwiftLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var stringStackIsMultiline = BooleanArray(8)
    private var stringStackHashCount = IntArray(8)
    private var stringStackParenDepth = IntArray(8)
    private var stringDepth: Int = 0
    private var commentDepth: Int = 0
    private var commentIsDoc: Boolean = false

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
        val clsTbl = SWIFT_CHAR_CLASSES.raw()
        val catLut = SW_CAT_ORDINAL_LUT
        val regexLut = SW_CAN_REGEX_LUT
        val routes = SWIFT_ROUTES.raw()
        val fallback = SWIFT_ROUTES.rawNonLatin1()
        val dfaCls = SWIFT_KW_DFA.rawCharClass()
        val dfaTrans = SWIFT_KW_DFA.rawTrans()
        val dfaAccept = SWIFT_KW_DFA.rawAccept()
        val dfaClasses = SWIFT_KW_DFA.classCount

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
        stringDepth = 0
        commentDepth = 0
        commentIsDoc = false

        hasComments = false
        errorIndices = null
        errorCount = 0
        commentFoldIndices = null
        commentFoldCount = 0

        var ctx = CTX_REGEX_START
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
                MODE_MULTILINE_STRING -> {
                    val hashes = (initialState.modeStackHash and 0xFFL).toInt()
                    pushStringState(isMultiline = true, hashCount = hashes, parenDepth = 0)
                    ctx = CTX_STR_MULTI
                }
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
                    if ((clsTbl[c].toInt() and SW_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and SW_MASK_WS) == 0) break
                        if ((mask and SW_MASK_NL) != 0) precededByNewline = true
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
                        if (ch >= 128 || (clsTbl[ch].toInt() and SW_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else SwiftTokenKind.IDENT
                    tokEnd = q
                    ctx = if (regexLut[tokKind]) CTX_REGEX_START else CTX_AFTER_OPERAND
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        tokEnd = if (ch < 128 && (clsTbl[ch].toInt() and SW_MASK_NUM_SPECIAL) != 0) {
                            scanNumberEnd(src, p, end, clsTbl)
                        } else {
                            q
                        }
                    } else {
                        tokEnd = q
                    }
                    tokKind = SwiftTokenKind.NUMBER
                    ctx = CTX_AFTER_OPERAND
                }

                R_SLASH_REGEX -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && src[p + 2] == '/'
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = if (isDoc) SwiftTokenKind.DOC_COMMENT else SwiftTokenKind.COMMENT
                        if (isDoc) tokExtra = SwiftTokenKind.FLAG_DOC_COMMENT
                        tokEnd = q
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        commentDepth = 1
                        commentIsDoc = isDoc
                        tokenCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, 1, isDoc, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        commentDepth = packed.toInt() ushr 1
                        p = (packed ushr 32).toInt()
                        if (commentDepth > 0) {
                            ctx = if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
                            break
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (n1 != ' ' && n1 != '\t' && n1 != '=' && n1 != '\n' && n1 != '\r' && n1 != '\u0000') {
                        val packed = scanSlashRegexEndAndFlags(src, tokStart, end)
                        tokKind = SwiftTokenKind.REGEX
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                        ctx = CTX_AFTER_OPERAND
                    } else if (n1 == '=') {
                        tokKind = SwiftTokenKind.SLASH_ASSIGN; tokEnd = p + 2; ctx = CTX_REGEX_START
                    } else {
                        tokKind = SwiftTokenKind.SLASH; tokEnd = p + 1; ctx = CTX_REGEX_START
                    }
                }

                R_SLASH_DIV -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '/') {
                        val isDoc = p + 2 < end && src[p + 2] == '/'
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = if (isDoc) SwiftTokenKind.DOC_COMMENT else SwiftTokenKind.COMMENT
                        if (isDoc) tokExtra = SwiftTokenKind.FLAG_DOC_COMMENT
                        tokEnd = q
                    } else if (n1 == '*') {
                        val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                        commentDepth = 1
                        commentIsDoc = isDoc
                        tokenCount = count
                        val packed = handleBlockCommentSlow(src, tokStart, p + 2, end, 1, isDoc, precededByNewline)
                        count = tokenCount
                        if (rawCap != cap) {
                            cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                        }
                        precededByNewline = (packed and 1L) != 0L
                        commentDepth = packed.toInt() ushr 1
                        p = (packed ushr 32).toInt()
                        if (commentDepth > 0) {
                            ctx = if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
                            break
                        }
                        if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                        continue
                    } else if (n1 == '=') {
                        tokKind = SwiftTokenKind.SLASH_ASSIGN; tokEnd = p + 2; ctx = CTX_REGEX_START
                    } else {
                        tokKind = SwiftTokenKind.SLASH; tokEnd = p + 1; ctx = CTX_REGEX_START
                    }
                }

                R_HASH -> {
                    tokenCount = count
                    val packed = handleHashSlow(src, p, end, precededByNewline, clsTbl)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    ctx = ((packed ushr 1) and 7L).toInt()
                    p = (packed ushr 32).toInt()
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_DQUOTE -> {
                    val isMl = p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"'
                    if (isMl) {
                        tokKind = SwiftTokenKind.MULTILINE_STRING_OPEN
                        tokEnd = p + 3
                        ctx = CTX_STR_MULTI
                    } else {
                        tokKind = SwiftTokenKind.STRING_OPEN
                        tokEnd = p + 1
                        ctx = CTX_STR_SINGLE
                    }
                    pushStringState(isMultiline = isMl, hashCount = 0, parenDepth = 0)
                }

                R_BACKTICK -> {
                    val packed = scanBacktickEndAndFlags(src, p, end)
                    tokKind = SwiftTokenKind.IDENT
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                    ctx = CTX_AFTER_OPERAND
                }

                R_DOLLAR -> {
                    tokKind = SwiftTokenKind.DOLLAR_IDENT
                    tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    ctx = CTX_AFTER_OPERAND
                }

                R_AT -> { tokKind = SwiftTokenKind.AT; tokEnd = p + 1; ctx = CTX_AFTER_OPERAND }

                R_LPAREN -> {
                    if (stringDepth > 0 && stringStackParenDepth[stringDepth - 1] > 0) {
                        stringStackParenDepth[stringDepth - 1]++
                    }
                    tokKind = SwiftTokenKind.LPAREN; tokEnd = p + 1; ctx = CTX_REGEX_START
                }

                R_RPAREN -> {
                    tokEnd = p + 1
                    if (stringDepth > 0 && stringStackParenDepth[stringDepth - 1] > 0 && --stringStackParenDepth[stringDepth - 1] == 0) {
                        tokKind = SwiftTokenKind.INTERP_CLOSE
                        ctx = if (stringStackIsMultiline[stringDepth - 1]) CTX_STR_MULTI else CTX_STR_SINGLE
                    } else {
                        tokKind = SwiftTokenKind.RPAREN
                        ctx = CTX_AFTER_OPERAND
                    }
                }

                R_LBRACE -> { tokKind = SwiftTokenKind.LBRACE; tokEnd = p + 1; ctx = CTX_REGEX_START }
                R_RBRACE -> { tokKind = SwiftTokenKind.RBRACE; tokEnd = p + 1; ctx = CTX_AFTER_OPERAND }
                R_LBRACKET -> { tokKind = SwiftTokenKind.LBRACKET; tokEnd = p + 1; ctx = CTX_REGEX_START }
                R_RBRACKET -> { tokKind = SwiftTokenKind.RBRACKET; tokEnd = p + 1; ctx = CTX_AFTER_OPERAND }
                R_SEMI -> { tokKind = SwiftTokenKind.SEMI; tokEnd = p + 1; ctx = CTX_REGEX_START }
                R_COMMA -> { tokKind = SwiftTokenKind.COMMA; tokEnd = p + 1; ctx = CTX_REGEX_START }
                R_COLON -> { tokKind = SwiftTokenKind.COLON; tokEnd = p + 1; ctx = CTX_REGEX_START }
                R_TILDE -> { tokKind = SwiftTokenKind.TILDE; tokEnd = p + 1; ctx = CTX_REGEX_START }

                R_QUESTION -> {
                    val dbl = p + 1 < end && src[p + 1] == '?'
                    tokKind = if (dbl) SwiftTokenKind.NIL_COALESCE else SwiftTokenKind.QUESTION
                    tokEnd = if (dbl) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = SwiftTokenKind.ELLIPSIS; tokEnd = p + 3
                    } else if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '<') {
                        tokKind = SwiftTokenKind.HALF_OPEN_RANGE; tokEnd = p + 3
                    } else {
                        tokKind = SwiftTokenKind.DOT; tokEnd = p + 1
                    }
                    ctx = CTX_REGEX_START
                }

                R_EQ -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = SwiftTokenKind.IDENTICAL; tokEnd = p + 3
                        } else {
                            tokKind = SwiftTokenKind.EQ; tokEnd = p + 2
                        }
                    } else {
                        tokKind = SwiftTokenKind.ASSIGN; tokEnd = p + 1
                    }
                    ctx = CTX_REGEX_START
                }

                R_BANG -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = SwiftTokenKind.NOT_IDENTICAL; tokEnd = p + 3
                        } else {
                            tokKind = SwiftTokenKind.NEQ; tokEnd = p + 2
                        }
                    } else {
                        tokKind = SwiftTokenKind.BANG; tokEnd = p + 1
                    }
                    ctx = CTX_REGEX_START
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = SwiftTokenKind.ARROW; tokEnd = p + 2 }
                        '=' -> { tokKind = SwiftTokenKind.MINUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = SwiftTokenKind.MINUS; tokEnd = p + 1 }
                    }
                    ctx = CTX_REGEX_START
                }

                R_PLUS -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) SwiftTokenKind.PLUS_ASSIGN else SwiftTokenKind.PLUS
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_STAR -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) SwiftTokenKind.STAR_ASSIGN else SwiftTokenKind.STAR
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_PERCENT -> { tokKind = SwiftTokenKind.PERCENT; tokEnd = p + 1; ctx = CTX_REGEX_START }

                R_LT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) SwiftTokenKind.LTE else SwiftTokenKind.LT
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_GT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) SwiftTokenKind.GTE else SwiftTokenKind.GT
                    tokEnd = if (eq) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_AMP -> {
                    val dbl = p + 1 < end && src[p + 1] == '&'
                    tokKind = if (dbl) SwiftTokenKind.AND_AND else SwiftTokenKind.AMP
                    tokEnd = if (dbl) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_PIPE -> {
                    val dbl = p + 1 < end && src[p + 1] == '|'
                    tokKind = if (dbl) SwiftTokenKind.OR_OR else SwiftTokenKind.PIPE
                    tokEnd = if (dbl) p + 2 else p + 1
                    ctx = CTX_REGEX_START
                }

                R_CARET -> { tokKind = SwiftTokenKind.CARET; tokEnd = p + 1; ctx = CTX_REGEX_START }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = SwiftTokenKind.IDENT
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                        ctx = CTX_AFTER_OPERAND
                    } else {
                        tokKind = SwiftTokenKind.INVALID; tokEnd = p + 1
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
                    commentDepth = packed.toInt() ushr 1
                    p = (packed ushr 32).toInt()
                    if (commentDepth > 0) break
                    ctx = CTX_REGEX_START
                    continue
                }

                R_CONT_STR_SINGLE -> {
                    tokenCount = count
                    val packed = handleSingleStringBodySlow(src, p, end, precededByNewline)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = false
                    ctx = packed.toInt()
                    p = (packed ushr 32).toInt()
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                R_CONT_STR_MULTI -> {
                    tokenCount = count
                    val packed = handleMultilineStringBodySlow(src, p, end, precededByNewline)
                    count = tokenCount
                    if (rawCap != cap) {
                        cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
                    }
                    precededByNewline = (packed and 1L) != 0L
                    ctx = ((packed ushr 1) and 7L).toInt()
                    p = (packed ushr 32).toInt()
                    if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
                    continue
                }

                else -> {
                    tokKind = SwiftTokenKind.INVALID; tokEnd = p + 1
                }
            }

            // Single shared emit site for all single-token arms
            if (count + 1 >= cap) {
                tokenCount = count
                growOutArrays(2)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = false
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            val packedFlags = if (tokKind == SwiftTokenKind.COMMENT || tokKind == SwiftTokenKind.DOC_COMMENT) {
                hasComments = true
                if ((tokExtra and SwiftTokenKind.FLAG_MULTILINE) != 0) recordCommentFoldIndex(count)
                (if (tokKind == SwiftTokenKind.DOC_COMMENT) SW_CAT_DOC_COMMENT else SW_CAT_COMMENT) or nlFlag or tokExtra
            } else {
                catLut[tokKind] or nlFlag or tokExtra
            }
            flags[count] = packedFlags
            if (tokKind == SwiftTokenKind.INVALID || (tokExtra and SwiftTokenKind.FLAG_UNTERMINATED) != 0) {
                recordErrorIndex(count)
            }
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        kinds[count] = SwiftTokenKind.EOF
        starts[count] = end
        ends[count] = end
        flags[count] = 0
        rawKinds = kinds
        rawStarts = starts
        rawEnds = ends
        rawFlags = flags
        tokenCount = count

        val mode = when {
            commentDepth > 0 -> if (commentIsDoc) MODE_DOC_COMMENT else MODE_BLOCK_COMMENT
            stringDepth > 0 && stringStackIsMultiline[stringDepth - 1] && stringStackParenDepth[stringDepth - 1] == 0 -> MODE_MULTILINE_STRING
            else -> MODE_NORMAL
        }
        val hash = when {
            commentDepth > 0 -> commentDepth.toLong()
            mode == MODE_MULTILINE_STRING -> stringStackHashCount[stringDepth - 1].toLong()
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

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and SW_MASK_IDENT_PART) != 0) q++ else break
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
        initialDepth: Int,
        isDoc: Boolean,
        nlBefore: Boolean
    ): Long {
        var p = scanFrom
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
        val closed = depth == 0
        if (p > tokStart) {
            val nlFlag = if (nlBefore) SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            val cFlags = nlFlag or SwiftTokenKind.FLAG_MULTILINE or
                (if (isDoc) SwiftTokenKind.FLAG_DOC_COMMENT else 0) or
                (if (closed) 0 else SwiftTokenKind.FLAG_UNTERMINATED)
            val cKind = if (isDoc) SwiftTokenKind.DOC_COMMENT else SwiftTokenKind.COMMENT
            val catBits = if (isDoc) SW_CAT_DOC_COMMENT else SW_CAT_COMMENT
            val idx = appendOutToken(cKind, tokStart, p, catBits or cFlags)
            hasComments = true
            recordCommentFoldIndex(idx)
            if (!closed) recordErrorIndex(idx)
        }
        return (p.toLong() shl 32) or (((depth shl 1) or hasNl).toLong() and 0xFFFFFFFFL)
    }

    private fun handleHashSlow(
        src: String,
        tokStart: Int,
        end: Int,
        nlBefore: Boolean,
        clsTbl: ByteArray
    ): Long {
        var hashCount = 0
        var p = tokStart
        while (p < end && src[p] == '#') {
            hashCount++
            p++
        }
        val nlFlag = if (nlBefore) SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        val catLut = SW_CAT_ORDINAL_LUT
        if (p < end && src[p] == '"') {
            val isMl = p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"'
            val kind = if (isMl) SwiftTokenKind.MULTILINE_STRING_OPEN else SwiftTokenKind.STRING_OPEN
            val openEnd = p + if (isMl) 3 else 1
            appendOutToken(kind, tokStart, openEnd, catLut[kind] or nlFlag or SwiftTokenKind.FLAG_RAW_STRING)
            pushStringState(isMultiline = isMl, hashCount = hashCount, parenDepth = 0)
            val nextCtx = if (isMl) CTX_STR_MULTI else CTX_STR_SINGLE
            return (openEnd.toLong() shl 32) or (nextCtx.toLong() shl 1)
        }
        if (p < end && src[p] == '/') {
            var q = p + 1
            var closed = false
            var hasNl = 0L
            while (q < end) {
                val c = src[q]
                if (c == '/' && matchesHashes(src, q + 1, end, hashCount)) {
                    q += 1 + hashCount
                    closed = true
                    break
                }
                if (c == '\n' || c == '\r') hasNl = 1L
                q++
            }
            val extra = SwiftTokenKind.FLAG_RAW_STRING or (if (closed) 0 else SwiftTokenKind.FLAG_UNTERMINATED)
            val idx = appendOutToken(SwiftTokenKind.REGEX, tokStart, q, catLut[SwiftTokenKind.REGEX] or nlFlag or extra)
            if (!closed) recordErrorIndex(idx)
            return (q.toLong() shl 32) or hasNl or (CTX_AFTER_OPERAND.toLong() shl 1)
        }
        if (hashCount == 1 && p < end) {
            val c1 = src[p]
            val code1 = c1.code
            val isId = if (code1 < 128) (clsTbl[code1].toInt() and SW_MASK_IDENT_START) != 0 else c1.isLetter()
            if (isId) {
                val q = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                appendOutToken(SwiftTokenKind.DIRECTIVE, tokStart, q, catLut[SwiftTokenKind.DIRECTIVE] or nlFlag)
                return (q.toLong() shl 32) or (CTX_AFTER_OPERAND.toLong() shl 1)
            }
        }
        appendOutToken(SwiftTokenKind.HASH, tokStart, tokStart + 1, catLut[SwiftTokenKind.HASH] or nlFlag)
        return ((tokStart + 1).toLong() shl 32) or (CTX_REGEX_START.toLong() shl 1)
    }

    private fun handleSingleStringBodySlow(
        src: String,
        partStart: Int,
        end: Int,
        nlBefore: Boolean
    ): Long {
        val hashCount = stringStackHashCount[stringDepth - 1]
        var extra = if (hashCount > 0) SwiftTokenKind.FLAG_RAW_STRING else 0
        val catLut = SW_CAT_ORDINAL_LUT
        var nl = if (nlBefore) SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        var p = partStart
        while (p < end) {
            val c = src[p]
            if (c == '"' && matchesHashes(src, p + 1, end, hashCount)) {
                if (p > partStart) {
                    appendOutToken(SwiftTokenKind.STRING_PART, partStart, p, catLut[SwiftTokenKind.STRING_PART] or nl or extra)
                    nl = 0
                }
                val closeEnd = p + 1 + hashCount
                appendOutToken(SwiftTokenKind.STRING_CLOSE, p, closeEnd, catLut[SwiftTokenKind.STRING_CLOSE] or nl or extra)
                popStringState()
                return (closeEnd.toLong() shl 32) or CTX_AFTER_OPERAND.toLong()
            } else if (c == '\\' && matchesHashes(src, p + 1, end, hashCount)) {
                val afterHashes = p + 1 + hashCount
                if (afterHashes < end && src[afterHashes] == '(') {
                    if (p > partStart) {
                        appendOutToken(SwiftTokenKind.STRING_PART, partStart, p, catLut[SwiftTokenKind.STRING_PART] or nl or extra)
                        nl = 0
                    }
                    val interpEnd = afterHashes + 1
                    appendOutToken(SwiftTokenKind.INTERP_OPEN, p, interpEnd, catLut[SwiftTokenKind.INTERP_OPEN] or nl)
                    stringStackParenDepth[stringDepth - 1] = 1
                    return (interpEnd.toLong() shl 32) or CTX_REGEX_START.toLong()
                } else {
                    extra = extra or SwiftTokenKind.FLAG_ESCAPED
                    p = (afterHashes + 1).coerceAtMost(end)
                }
            } else if (c == '\n' || c == '\r') {
                if (p > partStart) {
                    val idx = appendOutToken(
                        SwiftTokenKind.STRING_PART,
                        partStart,
                        p,
                        catLut[SwiftTokenKind.STRING_PART] or nl or extra or SwiftTokenKind.FLAG_UNTERMINATED
                    )
                    recordErrorIndex(idx)
                }
                popStringState()
                return (p.toLong() shl 32) or CTX_REGEX_START.toLong()
            } else {
                p++
            }
        }
        if (p > partStart) {
            val idx = appendOutToken(
                SwiftTokenKind.STRING_PART,
                partStart,
                p,
                catLut[SwiftTokenKind.STRING_PART] or nl or extra or SwiftTokenKind.FLAG_UNTERMINATED
            )
            recordErrorIndex(idx)
        }
        popStringState()
        return (p.toLong() shl 32) or CTX_REGEX_START.toLong()
    }

    private fun handleMultilineStringBodySlow(
        src: String,
        partStart: Int,
        end: Int,
        nlBefore: Boolean
    ): Long {
        val hashCount = stringStackHashCount[stringDepth - 1]
        var extra = SwiftTokenKind.FLAG_MULTILINE or (if (hashCount > 0) SwiftTokenKind.FLAG_RAW_STRING else 0)
        val catLut = SW_CAT_ORDINAL_LUT
        var nl = if (nlBefore) SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        var hasNl = 0L
        var p = partStart
        while (p < end) {
            val c = src[p]
            if (c == '"' && p + 2 < end && src[p + 1] == '"' && src[p + 2] == '"' &&
                matchesHashes(src, p + 3, end, hashCount)
            ) {
                if (p > partStart) {
                    appendOutToken(SwiftTokenKind.STRING_PART, partStart, p, catLut[SwiftTokenKind.STRING_PART] or nl or extra)
                    nl = 0
                }
                val closeEnd = p + 3 + hashCount
                appendOutToken(
                    SwiftTokenKind.MULTILINE_STRING_CLOSE,
                    p,
                    closeEnd,
                    catLut[SwiftTokenKind.MULTILINE_STRING_CLOSE] or nl or extra
                )
                popStringState()
                return (closeEnd.toLong() shl 32) or (CTX_AFTER_OPERAND.toLong() shl 1)
            } else if (c == '\\' && matchesHashes(src, p + 1, end, hashCount)) {
                val afterHashes = p + 1 + hashCount
                if (afterHashes < end && src[afterHashes] == '(') {
                    if (p > partStart) {
                        appendOutToken(SwiftTokenKind.STRING_PART, partStart, p, catLut[SwiftTokenKind.STRING_PART] or nl or extra)
                        nl = 0
                    }
                    val interpEnd = afterHashes + 1
                    appendOutToken(SwiftTokenKind.INTERP_OPEN, p, interpEnd, catLut[SwiftTokenKind.INTERP_OPEN] or nl)
                    stringStackParenDepth[stringDepth - 1] = 1
                    return (interpEnd.toLong() shl 32) or (CTX_REGEX_START.toLong() shl 1)
                } else {
                    extra = extra or SwiftTokenKind.FLAG_ESCAPED
                    p = (afterHashes + 1).coerceAtMost(end)
                }
            } else {
                if (c == '\n' || c == '\r') hasNl = 1L
                p++
            }
        }
        if (p > partStart) {
            val idx = appendOutToken(
                SwiftTokenKind.STRING_PART,
                partStart,
                p,
                catLut[SwiftTokenKind.STRING_PART] or nl or extra or SwiftTokenKind.FLAG_UNTERMINATED
            )
            recordErrorIndex(idx)
        }
        return (p.toLong() shl 32) or hasNl or (CTX_STR_MULTI.toLong() shl 1)
    }

    private fun matchesHashes(src: String, pos: Int, end: Int, hashCount: Int): Boolean {
        if (hashCount == 0) return true
        if (pos + hashCount > end) return false
        for (i in 0 until hashCount) {
            if (src[pos + i] != '#') return false
        }
        return true
    }

    private fun scanSlashRegexEndAndFlags(src: String, start: Int, end: Int): Long {
        var p = start + 1
        var closed = false
        while (p < end) {
            val c = src[p]
            if (c == '\n' || c == '\r') break
            if (c == '\\') {
                p++
                if (p < end && src[p] != '\n' && src[p] != '\r') p++
            } else if (c == '/') {
                p++
                closed = true
                break
            } else {
                p++
            }
        }
        val extra = if (closed) 0 else SwiftTokenKind.FLAG_UNTERMINATED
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
        val extra = SwiftTokenKind.FLAG_BACKTICK_IDENT or (if (closed) 0 else SwiftTokenKind.FLAG_UNTERMINATED)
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
                        if ((code < 128 && (clsTbl[code].toInt() and SW_MASK_HEX) != 0) || ch == '_') p++ else break
                    }
                    if (p < end && src[p] == '.' && p + 1 < end) {
                        val c1 = src[p + 1].code
                        if (c1 < 128 && (clsTbl[c1].toInt() and SW_MASK_HEX) != 0) {
                            p++
                            while (p < end) {
                                val ch = src[p]
                                val code = ch.code
                                if ((code < 128 && (clsTbl[code].toInt() and SW_MASK_HEX) != 0) || ch == '_') p++ else break
                            }
                        }
                    }
                    if (p < end && (src[p] == 'p' || src[p] == 'P')) {
                        p++
                        if (p < end && (src[p] == '+' || src[p] == '-')) p++
                        while (p < end && (src[p] in '0'..'9' || src[p] == '_')) p++
                    }
                    return p
                }
                'b', 'B' -> {
                    p += 2
                    while (p < end && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    return p
                }
                'o', 'O' -> {
                    p += 2
                    while (p < end && (src[p] in '0'..'7' || src[p] == '_')) p++
                    return p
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
        return p
    }

    private fun pushStringState(isMultiline: Boolean, hashCount: Int, parenDepth: Int) {
        if (stringDepth == stringStackIsMultiline.size) {
            val cap = stringDepth shl 1
            stringStackIsMultiline = stringStackIsMultiline.copyOf(cap)
            stringStackHashCount = stringStackHashCount.copyOf(cap)
            stringStackParenDepth = stringStackParenDepth.copyOf(cap)
        }
        stringStackIsMultiline[stringDepth] = isMultiline
        stringStackHashCount[stringDepth] = hashCount
        stringStackParenDepth[stringDepth] = parenDepth
        stringDepth++
    }

    private fun popStringState() {
        if (stringDepth > 0) stringDepth--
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
        const val MODE_MULTILINE_STRING: Int = 3

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
