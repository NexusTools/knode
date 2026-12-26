package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstTokenCategory

private const val PHP_MASK_IDENT_START: Int = 1
private const val PHP_MASK_IDENT_PART: Int = 2
private const val PHP_MASK_HEX: Int = 4
private const val PHP_MASK_WS: Int = 8
private const val PHP_MASK_NL: Int = 16

private val PHP_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(PHP_MASK_IDENT_START or PHP_MASK_IDENT_PART, 'a'..'z')
    .add(PHP_MASK_IDENT_START or PHP_MASK_IDENT_PART, 'A'..'Z')
    .add(PHP_MASK_IDENT_START or PHP_MASK_IDENT_PART, "_")
    .add(PHP_MASK_IDENT_PART, '0'..'9')
    .add(PHP_MASK_HEX, '0'..'9')
    .add(PHP_MASK_HEX, 'a'..'f')
    .add(PHP_MASK_HEX, 'A'..'F')
    .add(PHP_MASK_WS, " \t\u000B\u000C\n\r")
    .add(PHP_MASK_NL, "\n\r")
    .build()

private val PHP_CAT_ORDINAL_LUT: IntArray = IntArray(256) { k ->
    PhpTokenKind.categoryOf(k).ordinal and PhpTokenKind.CATEGORY_MASK
}

private val PHP_CAT_COMMENT: Int = AstTokenCategory.COMMENT.ordinal and PhpTokenKind.CATEGORY_MASK
private val PHP_CAT_DOC_COMMENT: Int = AstTokenCategory.DOC_COMMENT.ordinal and PhpTokenKind.CATEGORY_MASK

private val PHP_KW_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = true)
    .add("as", PhpTokenKind.KW_AS)
    .add("do", PhpTokenKind.KW_DO)
    .add("fn", PhpTokenKind.KW_FN)
    .add("if", PhpTokenKind.KW_IF)
    .add("or", PhpTokenKind.KW_OR)
    .add("and", PhpTokenKind.KW_AND)
    .add("for", PhpTokenKind.KW_FOR)
    .add("get", PhpTokenKind.KW_GET)
    .add("new", PhpTokenKind.KW_NEW)
    .add("set", PhpTokenKind.KW_SET)
    .add("try", PhpTokenKind.KW_TRY)
    .add("use", PhpTokenKind.KW_USE)
    .add("var", PhpTokenKind.KW_VAR)
    .add("xor", PhpTokenKind.KW_XOR)
    .add("case", PhpTokenKind.KW_CASE)
    .add("echo", PhpTokenKind.KW_ECHO)
    .add("else", PhpTokenKind.KW_ELSE)
    .add("enum", PhpTokenKind.KW_ENUM)
    .add("goto", PhpTokenKind.KW_GOTO)
    .add("list", PhpTokenKind.KW_LIST)
    .add("null", PhpTokenKind.KW_NULL)
    .add("self", PhpTokenKind.KW_SELF)
    .add("true", PhpTokenKind.KW_TRUE)
    .add("array", PhpTokenKind.KW_ARRAY)
    .add("break", PhpTokenKind.KW_BREAK)
    .add("class", PhpTokenKind.KW_CLASS)
    .add("clone", PhpTokenKind.KW_CLONE)
    .add("const", PhpTokenKind.KW_CONST)
    .add("catch", PhpTokenKind.KW_CATCH)
    .add("endif", PhpTokenKind.KW_ENDIF)
    .add("empty", PhpTokenKind.KW_EMPTY)
    .add("false", PhpTokenKind.KW_FALSE)
    .add("final", PhpTokenKind.KW_FINAL)
    .add("isset", PhpTokenKind.KW_ISSET)
    .add("match", PhpTokenKind.KW_MATCH)
    .add("print", PhpTokenKind.KW_PRINT)
    .add("throw", PhpTokenKind.KW_THROW)
    .add("trait", PhpTokenKind.KW_TRAIT)
    .add("unset", PhpTokenKind.KW_UNSET)
    .add("while", PhpTokenKind.KW_WHILE)
    .add("yield", PhpTokenKind.KW_YIELD)
    .add("elseif", PhpTokenKind.KW_ELSEIF)
    .add("endfor", PhpTokenKind.KW_ENDFOR)
    .add("global", PhpTokenKind.KW_GLOBAL)
    .add("public", PhpTokenKind.KW_PUBLIC)
    .add("parent", PhpTokenKind.KW_PARENT)
    .add("return", PhpTokenKind.KW_RETURN)
    .add("static", PhpTokenKind.KW_STATIC)
    .add("switch", PhpTokenKind.KW_SWITCH)
    .add("default", PhpTokenKind.KW_DEFAULT)
    .add("extends", PhpTokenKind.KW_EXTENDS)
    .add("finally", PhpTokenKind.KW_FINALLY)
    .add("foreach", PhpTokenKind.KW_FOREACH)
    .add("include", PhpTokenKind.KW_INCLUDE)
    .add("private", PhpTokenKind.KW_PRIVATE)
    .add("require", PhpTokenKind.KW_REQUIRE)
    .add("abstract", PhpTokenKind.KW_ABSTRACT)
    .add("callable", PhpTokenKind.KW_CALLABLE)
    .add("continue", PhpTokenKind.KW_CONTINUE)
    .add("endwhile", PhpTokenKind.KW_ENDWHILE)
    .add("function", PhpTokenKind.KW_FUNCTION)
    .add("readonly", PhpTokenKind.KW_READONLY)
    .add("endswitch", PhpTokenKind.KW_ENDSWITCH)
    .add("interface", PhpTokenKind.KW_INTERFACE)
    .add("insteadof", PhpTokenKind.KW_INSTEADOF)
    .add("namespace", PhpTokenKind.KW_NAMESPACE)
    .add("protected", PhpTokenKind.KW_PROTECTED)
    .add("endforeach", PhpTokenKind.KW_ENDFOREACH)
    .add("implements", PhpTokenKind.KW_IMPLEMENTS)
    .add("instanceof", PhpTokenKind.KW_INSTANCEOF)
    .add("include_once", PhpTokenKind.KW_INCLUDE_ONCE)
    .add("require_once", PhpTokenKind.KW_REQUIRE_ONCE)
    .add("declare", PhpTokenKind.KW_DECLARE)
    .add("enddeclare", PhpTokenKind.KW_ENDDECLARE)
    .add("eval", PhpTokenKind.KW_EVAL)
    .add("exit", PhpTokenKind.KW_EXIT)
    .add("die", PhpTokenKind.KW_DIE)
    .add("__halt_compiler", PhpTokenKind.KW_HALT_COMPILER)
    .add("__file__", PhpTokenKind.MAGIC_FILE)
    .add("__dir__", PhpTokenKind.MAGIC_DIR)
    .add("__line__", PhpTokenKind.MAGIC_LINE)
    .add("__function__", PhpTokenKind.MAGIC_FUNCTION)
    .add("__class__", PhpTokenKind.MAGIC_CLASS)
    .add("__trait__", PhpTokenKind.MAGIC_TRAIT)
    .add("__method__", PhpTokenKind.MAGIC_METHOD)
    .add("__namespace__", PhpTokenKind.MAGIC_NAMESPACE)
    .add("__property__", PhpTokenKind.MAGIC_PROPERTY)
    .build()

private const val CTX_INLINE_HTML: Int = 0
private const val CTX_CODE: Int = 1
private const val CTX_DOUBLE_QUOTES: Int = 2
private const val CTX_BACKTICK: Int = 3
private const val CTX_HEREDOC: Int = 4
private const val CTX_NOWDOC: Int = 5
private const val CTX_VAR_OFFSET: Int = 6
private const val CTX_AFTER_PROP: Int = 7
private const val CTX_CURLY_INTERP: Int = 8
private const val CTX_BLOCK_COMMENT: Int = 9
private const val CTX_DOC_COMMENT: Int = 10

private val PHP_STATE_TO_CTX: IntArray = intArrayOf(
    CTX_INLINE_HTML,    // STATE_HTML = 0
    CTX_CODE,           // STATE_PHP_SCRIPT = 1
    CTX_HEREDOC,        // STATE_HEREDOC = 2
    CTX_NOWDOC,         // STATE_NOWDOC = 3
    CTX_DOUBLE_QUOTES,  // STATE_DOUBLE_QUOTE = 4
    CTX_BACKTICK,       // STATE_BACKTICK = 5
    CTX_AFTER_PROP,     // STATE_IN_STRING_PROP = 6
    CTX_VAR_OFFSET,     // STATE_IN_STRING_VAR = 7
    CTX_CURLY_INTERP    // STATE_IN_STRING_EXPR = 8
)

// Contiguous route IDs 0..45 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_QUESTION_CODE: Int = 3
private const val R_QUESTION_INTERP: Int = 4
private const val R_HASH: Int = 5
private const val R_SLASH: Int = 6
private const val R_SQUOTE: Int = 7
private const val R_DQUOTE: Int = 8
private const val R_BACKTICK: Int = 9
private const val R_DOLLAR: Int = 10
private const val R_LBRACE: Int = 11
private const val R_RBRACE: Int = 12
private const val R_LPAREN: Int = 13
private const val R_RPAREN: Int = 14
private const val R_LBRACKET: Int = 15
private const val R_RBRACKET: Int = 16
private const val R_SEMI: Int = 17
private const val R_COMMA: Int = 18
private const val R_TILDE: Int = 19
private const val R_AT: Int = 20
private const val R_BACKSLASH: Int = 21
private const val R_COLON: Int = 22
private const val R_DOT: Int = 23
private const val R_EQ: Int = 24
private const val R_BANG: Int = 25
private const val R_MINUS: Int = 26
private const val R_PLUS: Int = 27
private const val R_STAR: Int = 28
private const val R_LT: Int = 29
private const val R_GT: Int = 30
private const val R_AMP: Int = 31
private const val R_PIPE: Int = 32
private const val R_CARET: Int = 33
private const val R_PERCENT: Int = 34
private const val R_NON_ASCII: Int = 35
private const val R_INVALID: Int = 36
private const val R_HTML_TEXT: Int = 37
private const val R_DQ_BODY: Int = 38
private const val R_BT_BODY: Int = 39
private const val R_HEREDOC_BODY: Int = 40
private const val R_NOWDOC_BODY: Int = 41
private const val R_STR_VAR_OFFSET: Int = 42
private const val R_STR_PROP: Int = 43
private const val R_CONT_BLOCK_COMMENT: Int = 44
private const val R_CONT_DOC_COMMENT: Int = 45

private fun LexRouteTableBuilder.ContextBuilder.addPhpCodeRoutes(questionRoute: Int) {
    default(R_INVALID)
    route(128.toChar()..255.toChar(), R_NON_ASCII)
    nonLatin1(R_NON_ASCII)

    route(" \t\u000B\u000C\n\r", R_WS)
    route('a'..'z', R_IDENT)
    route('A'..'Z', R_IDENT)
    route('_', R_IDENT)
    route('0'..'9', R_NUM)

    route('?', questionRoute)
    route('#', R_HASH)
    route('/', R_SLASH)
    route('\'', R_SQUOTE)
    route('"', R_DQUOTE)
    route('`', R_BACKTICK)
    route('$', R_DOLLAR)
    route('{', R_LBRACE)
    route('}', R_RBRACE)
    route('(', R_LPAREN)
    route(')', R_RPAREN)
    route('[', R_LBRACKET)
    route(']', R_RBRACKET)
    route(';', R_SEMI)
    route(',', R_COMMA)
    route('~', R_TILDE)
    route('@', R_AT)
    route('\\', R_BACKSLASH)
    route(':', R_COLON)
    route('.', R_DOT)
    route('=', R_EQ)
    route('!', R_BANG)
    route('-', R_MINUS)
    route('+', R_PLUS)
    route('*', R_STAR)
    route('<', R_LT)
    route('>', R_GT)
    route('&', R_AMP)
    route('|', R_PIPE)
    route('^', R_CARET)
    route('%', R_PERCENT)
}

private val PHP_ROUTES: LexRouteTable = LexRouteTableBuilder(11)
    .context(CTX_INLINE_HTML) {
        default(R_HTML_TEXT)
        nonLatin1(R_HTML_TEXT)
    }
    .context(CTX_CODE) { addPhpCodeRoutes(R_QUESTION_CODE) }
    .context(CTX_DOUBLE_QUOTES) {
        default(R_DQ_BODY)
        nonLatin1(R_DQ_BODY)
    }
    .context(CTX_BACKTICK) {
        default(R_BT_BODY)
        nonLatin1(R_BT_BODY)
    }
    .context(CTX_HEREDOC) {
        default(R_HEREDOC_BODY)
        nonLatin1(R_HEREDOC_BODY)
    }
    .context(CTX_NOWDOC) {
        default(R_NOWDOC_BODY)
        nonLatin1(R_NOWDOC_BODY)
    }
    .context(CTX_VAR_OFFSET) {
        default(R_STR_VAR_OFFSET)
        nonLatin1(R_STR_VAR_OFFSET)
    }
    .context(CTX_AFTER_PROP) {
        default(R_STR_PROP)
        nonLatin1(R_STR_PROP)
    }
    .context(CTX_CURLY_INTERP) { addPhpCodeRoutes(R_QUESTION_INTERP) }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_DOC_COMMENT) {
        default(R_CONT_DOC_COMMENT)
        nonLatin1(R_CONT_DOC_COMMENT)
    }
    .build()

internal class PhpLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null,
    private val shortOpenTag: Boolean = true
) {
    private var pos: Int = 0
    private var budgetOps: Int = 0
    private var stateStack = IntArray(16)
    private var stateDepth: Int = 0
    private var exprBraceDepthStack = IntArray(16)
    private var exprBraceDepthCount: Int = 0

    private var heredocLabel: String? = null
    private var inBlockComment: Boolean = false
    private var inDocComment: Boolean = false
    private var precededByNewline: Boolean = false

    private var rawCapacity: Int = 0
    var rawKinds: IntArray = EMPTY_INT_ARRAY
        private set
    var rawStarts: IntArray = EMPTY_INT_ARRAY
        private set
    var rawEnds: IntArray = EMPTY_INT_ARRAY
        private set
    var rawFlags: IntArray = EMPTY_INT_ARRAY
        private set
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
    var haltedOffset: Int = -1
        private set

    val currentState: Int
        get() = if (stateDepth > 0) stateStack[stateDepth - 1] else PhpTokenKind.STATE_HTML

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        initRawBuffers((len / 3 + len / 10 + 16).coerceAtLeast(16))
        tokenizeRangeInto(0, len, null, 0)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount)
    }

    fun tokenizeRange(
        startOffset: Int,
        endOffset: Int,
        lineIndex: Int,
        initialState: AstLineLexState?
    ): Pair<TokenBuffer, AstLineLexState> {
        val span = endOffset - startOffset
        initRawBuffers((span / 3 + span / 10 + 16).coerceAtLeast(16))
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, lineIndex)
        return TokenBuffer.wrapRawArrays(rawKinds, rawStarts, rawEnds, rawFlags, tokenCount) to endState
    }

    private fun initRawBuffers(initialCap: Int) {
        val cap = initialCap.coerceAtLeast(16)
        rawCapacity = cap
        rawKinds = IntArray(cap + 1)
        rawStarts = IntArray(cap + 1)
        rawEnds = IntArray(cap + 1)
        rawFlags = IntArray(cap + 1)
        tokenCount = 0
        hasComments = false
        errorIndices = null
        errorCount = 0
        commentFoldIndices = null
        commentFoldCount = 0
        haltedOffset = -1
    }

    private fun checkBudget() {
        val check = budgetCheck ?: return
        if ((++budgetOps and 0xFF) == 0) {
            check.invoke()
        }
    }

    private fun tokenizeRangeInto(
        startOffset: Int,
        endOffset: Int,
        initialState: AstLineLexState?,
        lineIndex: Int
    ): AstLineLexState {
        val src = text
        val end = endOffset
        val check = budgetCheck
        val hasBudget = check != null
        val clsTbl = PHP_CHAR_CLASSES.raw()
        val routes = PHP_ROUTES.raw()
        val fallback = PHP_ROUTES.rawNonLatin1()
        val dfaCls = PHP_KW_DFA.rawCharClass()
        val dfaTrans = PHP_KW_DFA.rawTrans()
        val dfaAccept = PHP_KW_DFA.rawAccept()
        val dfaClasses = PHP_KW_DFA.classCount
        val stateToCtx = PHP_STATE_TO_CTX

        var p = startOffset
        pos = p
        budgetOps = 0
        stateDepth = 0
        exprBraceDepthCount = 0
        heredocLabel = null
        inBlockComment = false
        inDocComment = false
        precededByNewline = false

        if (initialState == null) {
            pushState(PhpTokenKind.STATE_HTML)
        } else {
            heredocLabel = initialState.delimiter
            val pm = initialState.primaryMode
            if (pm == PhpTokenKind.STATE_HEREDOC || pm == PhpTokenKind.STATE_NOWDOC ||
                pm == PhpTokenKind.STATE_DOUBLE_QUOTE || pm == PhpTokenKind.STATE_BACKTICK
            ) {
                pushState(PhpTokenKind.STATE_PHP_SCRIPT)
                pushState(pm)
            } else if (pm == PhpTokenKind.STATE_IN_STRING_EXPR) {
                pushState(PhpTokenKind.STATE_PHP_SCRIPT)
                pushState(PhpTokenKind.STATE_DOUBLE_QUOTE)
                pushState(PhpTokenKind.STATE_IN_STRING_EXPR)
                pushExprBraceDepth(1)
            } else {
                pushState(pm)
            }
            if (initialState.modeStackHash == MODE_HASH_DOC_COMMENT) {
                inDocComment = true
            } else if (initialState.modeStackHash == MODE_HASH_BLOCK_COMMENT) {
                inBlockComment = true
            }
        }

        var ctx = when {
            inDocComment -> CTX_DOC_COMMENT
            inBlockComment -> CTX_BLOCK_COMMENT
            else -> {
                val st = currentState
                if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
            }
        }

        while (p < end) {
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            when (route) {
                R_WS -> {
                    var q = p + 1
                    if ((clsTbl[c].toInt() and PHP_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and PHP_MASK_WS) == 0) break
                        if ((mask and PHP_MASK_NL) != 0) precededByNewline = true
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
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128) {
                            st = KeywordDfa.DEAD
                            q++
                            while (q < end) {
                                val u = src[q].code
                                if (u < 128 && (clsTbl[u].toInt() and PHP_MASK_IDENT_PART) == 0) break
                                q++
                            }
                            break
                        }
                        if ((clsTbl[ch].toInt() and PHP_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) {
                            budgetOps = 0
                            check.invoke()
                        }
                    }
                    val acc = dfaAccept[st]
                    if (acc == PhpTokenKind.KW_HALT_COMPILER) {
                        p = handleHaltCompilerSlow(src, p, q, end, ctx)
                        if (haltedOffset >= 0) break
                    } else if (acc >= 0) {
                        emitToken(acc, p, q, PhpTokenKind.FLAG_CASE_INSENSITIVE_KW)
                        p = q
                    } else if (q - p == 1 && (c or 0x20) == 'b'.code && q < end) {
                        val nextCtx = handleBinaryStringSlow(src, p, q, end, ctx)
                        p = pos
                        ctx = nextCtx
                    } else {
                        emitToken(PhpTokenKind.IDENT, p, q)
                        p = q
                    }
                }

                R_NUM -> {
                    pos = p
                    scanNumberLiteral(end, p)
                    p = pos
                    if (hasBudget) checkBudget()
                }

                R_QUESTION_CODE -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '>') {
                        p += 2
                        if (p < end && src[p] == '\r') {
                            p++
                            if (p < end && src[p] == '\n') p++
                            precededByNewline = true
                        } else if (p < end && src[p] == '\n') {
                            p++
                            precededByNewline = true
                        }
                        emitToken(PhpTokenKind.CLOSE_TAG, tokStart, p)
                        replaceTopState(PhpTokenKind.STATE_HTML)
                        ctx = CTX_INLINE_HTML
                    } else if (n1 == '-' && p + 2 < end && src[p + 2] == '>') {
                        p += 3
                        emitToken(PhpTokenKind.NULLSAFE_OP, tokStart, p)
                    } else if (n1 == '?') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            p += 3
                            emitToken(PhpTokenKind.COALESCE_ASSIGN, tokStart, p)
                        } else {
                            p += 2
                            emitToken(PhpTokenKind.COALESCE, tokStart, p)
                        }
                    } else {
                        p += 1
                        emitToken(PhpTokenKind.QUESTION, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_QUESTION_INTERP -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '-' && p + 2 < end && src[p + 2] == '>') {
                        p += 3
                        emitToken(PhpTokenKind.NULLSAFE_OP, tokStart, p)
                    } else if (n1 == '?') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            p += 3
                            emitToken(PhpTokenKind.COALESCE_ASSIGN, tokStart, p)
                        } else {
                            p += 2
                            emitToken(PhpTokenKind.COALESCE, tokStart, p)
                        }
                    } else {
                        p += 1
                        emitToken(PhpTokenKind.QUESTION, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_HASH -> {
                    val tokStart = p
                    if (p + 1 < end && src[p + 1] == '[') {
                        p += 2
                        emitToken(PhpTokenKind.ATTR_START, tokStart, p)
                    } else {
                        p++
                        while (p < end && src[p] != '\n' && src[p] != '\r' &&
                            !(src[p] == '?' && p + 1 < end && src[p + 1] == '>')
                        ) p++
                        emitComment(PhpTokenKind.COMMENT, tokStart, p, isDoc = false, isMultiline = false)
                    }
                    if (hasBudget) checkBudget()
                }

                R_SLASH -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '/' -> {
                            p += 2
                            while (p < end && src[p] != '\n' && src[p] != '\r' &&
                                !(src[p] == '?' && p + 1 < end && src[p + 1] == '>')
                            ) p++
                            emitComment(PhpTokenKind.COMMENT, tokStart, p, isDoc = false, isMultiline = false)
                        }
                        '*' -> {
                            val isDoc = p + 2 < end && src[p + 2] == '*' && !(p + 3 < end && src[p + 3] == '/')
                            pos = p + 2
                            val closed = scanBlockCommentBody(end)
                            p = pos
                            emitComment(
                                if (isDoc) PhpTokenKind.DOC_COMMENT else PhpTokenKind.COMMENT,
                                tokStart,
                                p,
                                isDoc = isDoc,
                                isMultiline = true,
                                extraFlags = if (closed) 0 else PhpTokenKind.FLAG_UNTERMINATED
                            )
                            if (!closed) {
                                inBlockComment = !isDoc
                                inDocComment = isDoc
                                ctx = if (isDoc) CTX_DOC_COMMENT else CTX_BLOCK_COMMENT
                                break
                            }
                        }
                        '=' -> {
                            p += 2
                            emitToken(PhpTokenKind.SLASH_ASSIGN, tokStart, p)
                        }
                        else -> {
                            p += 1
                            emitToken(PhpTokenKind.SLASH, tokStart, p)
                        }
                    }
                    if (hasBudget) checkBudget()
                }

                R_SQUOTE -> {
                    scanSingleQuotedString(end, p)
                    p = pos
                    if (hasBudget) checkBudget()
                }

                R_DQUOTE -> {
                    emitToken(PhpTokenKind.STRING_OPEN, p, p + 1)
                    p++
                    pushState(PhpTokenKind.STATE_DOUBLE_QUOTE)
                    ctx = CTX_DOUBLE_QUOTES
                    if (hasBudget) checkBudget()
                }

                R_BACKTICK -> {
                    emitToken(PhpTokenKind.BACKTICK_OPEN, p, p + 1)
                    p++
                    pushState(PhpTokenKind.STATE_BACKTICK)
                    ctx = CTX_BACKTICK
                    if (hasBudget) checkBudget()
                }

                R_DOLLAR -> {
                    val tokStart = p
                    if (p + 1 < end && isPhpIdentStart(src[p + 1])) {
                        var q = p + 2
                        while (q < end) {
                            val code = src[q].code
                            if (code < 128 && (clsTbl[code].toInt() and PHP_MASK_IDENT_PART) == 0) break
                            q++
                        }
                        p = q
                        emitToken(PhpTokenKind.VARIABLE, tokStart, q)
                    } else {
                        p++
                        emitToken(PhpTokenKind.DOLLAR, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_LBRACE -> {
                    if (ctx == CTX_CURLY_INTERP && exprBraceDepthCount > 0) {
                        exprBraceDepthStack[exprBraceDepthCount - 1]++
                    }
                    emitToken(PhpTokenKind.LBRACE, p, p + 1)
                    p++
                    if (hasBudget) checkBudget()
                }

                R_RBRACE -> {
                    val tokStart = p
                    p++
                    if (ctx == CTX_CURLY_INTERP && exprBraceDepthCount > 0) {
                        val rem = --exprBraceDepthStack[exprBraceDepthCount - 1]
                        if (rem == 0) {
                            popExprBraceDepth()
                            emitToken(PhpTokenKind.INTERP_CLOSE, tokStart, p)
                            popState()
                            val st = currentState
                            ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                            if (hasBudget) checkBudget()
                            continue
                        }
                    }
                    emitToken(PhpTokenKind.RBRACE, tokStart, p)
                    if (hasBudget) checkBudget()
                }

                R_LPAREN -> { emitToken(PhpTokenKind.LPAREN, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_RPAREN -> { emitToken(PhpTokenKind.RPAREN, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_LBRACKET -> { emitToken(PhpTokenKind.LBRACKET, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_RBRACKET -> { emitToken(PhpTokenKind.RBRACKET, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_SEMI -> { emitToken(PhpTokenKind.SEMI, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_COMMA -> { emitToken(PhpTokenKind.COMMA, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_TILDE -> { emitToken(PhpTokenKind.TILDE, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_AT -> { emitToken(PhpTokenKind.AT, p, p + 1); p++; if (hasBudget) checkBudget() }
                R_BACKSLASH -> { emitToken(PhpTokenKind.BACKSLASH, p, p + 1); p++; if (hasBudget) checkBudget() }

                R_COLON -> {
                    val tokStart = p
                    if (p + 1 < end && src[p + 1] == ':') {
                        p += 2
                        emitToken(PhpTokenKind.DOUBLE_COLON, tokStart, p)
                    } else {
                        p += 1
                        emitToken(PhpTokenKind.COLON, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_DOT -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '.' && p + 2 < end && src[p + 2] == '.') {
                        p += 3
                        emitToken(PhpTokenKind.ELLIPSIS, tokStart, p)
                    } else if (n1 in '0'..'9') {
                        pos = p
                        scanNumberLiteral(end, tokStart)
                        p = pos
                    } else if (n1 == '=') {
                        p += 2
                        emitToken(PhpTokenKind.DOT_ASSIGN, tokStart, p)
                    } else {
                        p += 1
                        emitToken(PhpTokenKind.DOT, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_EQ -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> {
                            if (p + 2 < end && src[p + 2] == '=') {
                                p += 3; emitToken(PhpTokenKind.IDENTICAL, tokStart, p)
                            } else {
                                p += 2; emitToken(PhpTokenKind.EQ, tokStart, p)
                            }
                        }
                        '>' -> { p += 2; emitToken(PhpTokenKind.DOUBLE_ARROW, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.ASSIGN, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_BANG -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '=') {
                        if (p + 2 < end && src[p + 2] == '=') {
                            p += 3; emitToken(PhpTokenKind.NOT_IDENTICAL, tokStart, p)
                        } else {
                            p += 2; emitToken(PhpTokenKind.NEQ, tokStart, p)
                        }
                    } else {
                        p += 1; emitToken(PhpTokenKind.BANG, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_MINUS -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { p += 2; emitToken(PhpTokenKind.OBJECT_OP, tokStart, p) }
                        '-' -> { p += 2; emitToken(PhpTokenKind.MINUS_MINUS, tokStart, p) }
                        '=' -> { p += 2; emitToken(PhpTokenKind.MINUS_ASSIGN, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.MINUS, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_PLUS -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { p += 2; emitToken(PhpTokenKind.PLUS_PLUS, tokStart, p) }
                        '=' -> { p += 2; emitToken(PhpTokenKind.PLUS_ASSIGN, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.PLUS, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_STAR -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '*' -> {
                            if (p + 2 < end && src[p + 2] == '=') {
                                p += 3; emitToken(PhpTokenKind.STAR_STAR_ASSIGN, tokStart, p)
                            } else {
                                p += 2; emitToken(PhpTokenKind.STAR_STAR, tokStart, p)
                            }
                        }
                        '=' -> { p += 2; emitToken(PhpTokenKind.STAR_ASSIGN, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.STAR, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_LT -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n1 == '<' && p + 2 < end && src[p + 2] == '<') {
                        if (tryStartHeredocOrNowdoc(end, tokStart)) {
                            p = pos
                            val st = currentState
                            ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                            if (hasBudget) checkBudget()
                            continue
                        }
                    }
                    when (n1) {
                        '<' -> {
                            if (p + 2 < end && src[p + 2] == '=') {
                                p += 3; emitToken(PhpTokenKind.SHL_ASSIGN, tokStart, p)
                            } else {
                                p += 2; emitToken(PhpTokenKind.SHL, tokStart, p)
                            }
                        }
                        '=' -> {
                            if (p + 2 < end && src[p + 2] == '>') {
                                p += 3; emitToken(PhpTokenKind.SPACESHIP, tokStart, p)
                            } else {
                                p += 2; emitToken(PhpTokenKind.LTE, tokStart, p)
                            }
                        }
                        '>' -> { p += 2; emitToken(PhpTokenKind.NEQ, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.LT, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_GT -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> {
                            if (p + 2 < end && src[p + 2] == '=') {
                                p += 3; emitToken(PhpTokenKind.SHR_ASSIGN, tokStart, p)
                            } else {
                                p += 2; emitToken(PhpTokenKind.SHR, tokStart, p)
                            }
                        }
                        '=' -> { p += 2; emitToken(PhpTokenKind.GTE, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.GT, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_AMP -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> { p += 2; emitToken(PhpTokenKind.AND_AND, tokStart, p) }
                        '=' -> { p += 2; emitToken(PhpTokenKind.AMP_ASSIGN, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.AMP, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_PIPE -> {
                    val tokStart = p
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> { p += 2; emitToken(PhpTokenKind.OR_OR, tokStart, p) }
                        '>' -> { p += 2; emitToken(PhpTokenKind.PIPE_OP, tokStart, p) }
                        '=' -> { p += 2; emitToken(PhpTokenKind.PIPE_ASSIGN, tokStart, p) }
                        else -> { p += 1; emitToken(PhpTokenKind.PIPE, tokStart, p) }
                    }
                    if (hasBudget) checkBudget()
                }

                R_CARET -> {
                    val tokStart = p
                    if (p + 1 < end && src[p + 1] == '=') {
                        p += 2; emitToken(PhpTokenKind.CARET_ASSIGN, tokStart, p)
                    } else {
                        p += 1; emitToken(PhpTokenKind.CARET, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_PERCENT -> {
                    val tokStart = p
                    if (p + 1 < end && src[p + 1] == '=') {
                        p += 2; emitToken(PhpTokenKind.PERCENT_ASSIGN, tokStart, p)
                    } else {
                        p += 1; emitToken(PhpTokenKind.PERCENT, tokStart, p)
                    }
                    if (hasBudget) checkBudget()
                }

                R_NON_ASCII -> {
                    val tokStart = p
                    var q = p + 1
                    while (q < end) {
                        val code = src[q].code
                        if (code < 128 && (clsTbl[code].toInt() and PHP_MASK_IDENT_PART) == 0) break
                        q++
                    }
                    p = q
                    emitToken(PhpTokenKind.IDENT, tokStart, q)
                    if (hasBudget) checkBudget()
                }

                R_INVALID -> {
                    emitToken(PhpTokenKind.INVALID, p, p + 1)
                    p++
                    if (hasBudget) checkBudget()
                }

                R_HTML_TEXT -> {
                    pos = p
                    ctx = scanHtmlState(end)
                    p = pos
                }

                R_DQ_BODY -> {
                    pos = p
                    scanInterpolatedStringState(end, '"')
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_BT_BODY -> {
                    pos = p
                    scanInterpolatedStringState(end, '`')
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_HEREDOC_BODY -> {
                    pos = p
                    scanHeredocState(end, interpolate = true)
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_NOWDOC_BODY -> {
                    pos = p
                    scanHeredocState(end, interpolate = false)
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_STR_VAR_OFFSET -> {
                    pos = p
                    scanInStringVarState(end)
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_STR_PROP -> {
                    pos = p
                    scanInStringPropState(end)
                    p = pos
                    val st = currentState
                    ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                }

                R_CONT_BLOCK_COMMENT, R_CONT_DOC_COMMENT -> {
                    val isDoc = inDocComment
                    val cStart = p
                    pos = p
                    val closed = scanBlockCommentBody(end)
                    p = pos
                    if (p > cStart) {
                        emitComment(
                            if (isDoc) PhpTokenKind.DOC_COMMENT else PhpTokenKind.COMMENT,
                            cStart,
                            p,
                            isDoc = isDoc,
                            isMultiline = true,
                            extraFlags = if (closed) 0 else PhpTokenKind.FLAG_UNTERMINATED
                        )
                    }
                    if (closed) {
                        inBlockComment = false
                        inDocComment = false
                        val st = currentState
                        ctx = if (st in stateToCtx.indices) stateToCtx[st] else CTX_CODE
                    } else {
                        break
                    }
                }
            }
        }

        val count = tokenCount
        rawKinds[count] = PhpTokenKind.EOF
        rawStarts[count] = end
        rawEnds[count] = end
        rawFlags[count] = 0

        val modeHash = when {
            inDocComment -> MODE_HASH_DOC_COMMENT
            inBlockComment -> MODE_HASH_BLOCK_COMMENT
            else -> encodeStateHash()
        }
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = modeHash,
            primaryMode = currentState,
            delimiter = heredocLabel
        )
    }

    private fun scanHtmlState(endOffset: Int): Int {
        val src = text
        val check = budgetCheck
        val start = pos
        var p = start
        while (p < endOffset) {
            val c = src[p]
            if (c == '<' && p + 1 < endOffset && src[p + 1] == '?') {
                if (p > start) {
                    emitToken(PhpTokenKind.INLINE_HTML, start, p)
                }
                val tagStart = p
                if (p + 4 < endOffset &&
                    (src[p + 2].code or 0x20) == 'p'.code &&
                    (src[p + 3].code or 0x20) == 'h'.code &&
                    (src[p + 4].code or 0x20) == 'p'.code &&
                    (p + 5 >= endOffset || isHtmlTagBoundary(src[p + 5]))
                ) {
                    pos = p + 5
                    emitToken(PhpTokenKind.OPEN_TAG, tagStart, pos)
                    replaceTopState(PhpTokenKind.STATE_PHP_SCRIPT)
                    return CTX_CODE
                } else if (p + 2 < endOffset && src[p + 2] == '=') {
                    pos = p + 3
                    emitToken(PhpTokenKind.OPEN_TAG_ECHO, tagStart, pos)
                    replaceTopState(PhpTokenKind.STATE_PHP_SCRIPT)
                    return CTX_CODE
                } else if (shortOpenTag) {
                    pos = p + 2
                    emitToken(PhpTokenKind.OPEN_TAG, tagStart, pos)
                    replaceTopState(PhpTokenKind.STATE_PHP_SCRIPT)
                    return CTX_CODE
                } else {
                    p += 2
                    continue
                }
            }
            if (c == '\n' || c == '\r') precededByNewline = true
            p++
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }
        pos = p
        if (p > start) {
            emitToken(PhpTokenKind.INLINE_HTML, start, p)
        }
        return CTX_INLINE_HTML
    }

    private fun tryStartHeredocOrNowdoc(endOffset: Int, start: Int): Boolean {
        val src = text
        var p = start + 3
        while (p < endOffset && (src[p] == ' ' || src[p] == '\t')) p++
        if (p >= endOffset) return false
        val quote = src[p]
        val isNowdoc = quote == '\''
        val isQuoted = quote == '\'' || quote == '"'
        if (isQuoted) p++
        if (p >= endOffset || !isPhpIdentStart(src[p])) return false
        val labelStart = p
        p++
        while (p < endOffset && isPhpIdentPart(src[p])) p++
        val labelEnd = p
        if (isQuoted) {
            if (p >= endOffset || src[p] != quote) return false
            p++
        }
        while (p < endOffset && (src[p] == ' ' || src[p] == '\t')) p++
        if (p < endOffset && src[p] != '\n' && src[p] != '\r') return false
        val label = src.substring(labelStart, labelEnd)
        if (p < endOffset) {
            if (src[p] == '\r' && p + 1 < endOffset && src[p + 1] == '\n') p += 2 else p++
        }
        pos = p
        heredocLabel = label
        if (isNowdoc) {
            emitToken(PhpTokenKind.NOWDOC_START, start, p)
            pushState(PhpTokenKind.STATE_NOWDOC)
        } else {
            emitToken(PhpTokenKind.HEREDOC_START, start, p)
            pushState(PhpTokenKind.STATE_HEREDOC)
        }
        return true
    }

    private fun scanHeredocState(endOffset: Int, interpolate: Boolean) {
        val label = heredocLabel
        if (label == null) {
            popState()
            return
        }
        val src = text
        val check = budgetCheck
        val partStart = pos
        var p = partStart
        while (p < endOffset) {
            val atLineStart = p == 0 || src[p - 1] == '\n' || src[p - 1] == '\r'
            if (atLineStart) {
                var q = p
                while (q < endOffset && (src[q] == ' ' || src[q] == '\t')) q++
                if (q + label.length <= endOffset &&
                    src.regionMatches(q, label, 0, label.length, ignoreCase = false) &&
                    (q + label.length == endOffset || !isPhpIdentPart(src[q + label.length]))
                ) {
                    if (p > partStart) {
                        emitToken(PhpTokenKind.STRING_PART, partStart, p, PhpTokenKind.FLAG_MULTILINE)
                    }
                    val endTokStart = q
                    pos = q + label.length
                    emitToken(
                        if (interpolate) PhpTokenKind.HEREDOC_END else PhpTokenKind.NOWDOC_END,
                        endTokStart,
                        pos
                    )
                    heredocLabel = null
                    popState()
                    return
                }
            }

            val c = src[p]
            if (interpolate) {
                if (c == '\\') {
                    p++
                    if (p < endOffset) p++
                    continue
                } else if (c == '{' && p + 1 < endOffset && src[p + 1] == '$') {
                    if (p > partStart) {
                        emitToken(PhpTokenKind.STRING_PART, partStart, p, PhpTokenKind.FLAG_MULTILINE)
                    }
                    pos = p + 1
                    emitToken(PhpTokenKind.INTERP_OPEN, p, pos)
                    pushState(PhpTokenKind.STATE_IN_STRING_EXPR)
                    pushExprBraceDepth(1)
                    return
                } else if (c == '$') {
                    if (p + 1 < endOffset && src[p + 1] == '{') {
                        if (p > partStart) {
                            emitToken(PhpTokenKind.STRING_PART, partStart, p, PhpTokenKind.FLAG_MULTILINE)
                        }
                        pos = p + 2
                        emitToken(PhpTokenKind.INTERP_OPEN, p, pos)
                        pushState(PhpTokenKind.STATE_IN_STRING_EXPR)
                        pushExprBraceDepth(1)
                        return
                    } else if (p + 1 < endOffset && isPhpIdentStart(src[p + 1])) {
                        if (p > partStart) {
                            emitToken(PhpTokenKind.STRING_PART, partStart, p, PhpTokenKind.FLAG_MULTILINE)
                        }
                        pos = p
                        scanInterpolatedVariable(endOffset)
                        return
                    }
                }
            }
            if (c == '\n' || c == '\r') precededByNewline = true
            p++
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }
        pos = p
        if (p > partStart) {
            emitToken(
                PhpTokenKind.STRING_PART,
                partStart,
                p,
                PhpTokenKind.FLAG_MULTILINE or PhpTokenKind.FLAG_UNTERMINATED
            )
        }
    }

    private fun scanInterpolatedStringState(endOffset: Int, quote: Char) {
        val src = text
        val check = budgetCheck
        val partStart = pos
        var p = partStart
        var extra = 0
        while (p < endOffset) {
            val c = src[p]
            if (c == quote) {
                if (p > partStart) {
                    emitToken(PhpTokenKind.STRING_PART, partStart, p, extra)
                }
                val closeStart = p
                p++
                pos = p
                val closeKind = if (quote == '"') PhpTokenKind.STRING_CLOSE else PhpTokenKind.BACKTICK_CLOSE
                emitToken(closeKind, closeStart, p)
                popState()
                return
            } else if (c == '\\') {
                extra = extra or PhpTokenKind.FLAG_ESCAPED
                p++
                if (p < endOffset) {
                    if (src[p] == '\n' || src[p] == '\r') extra = extra or PhpTokenKind.FLAG_MULTILINE
                    p++
                }
            } else if (c == '{' && p + 1 < endOffset && src[p + 1] == '$') {
                if (p > partStart) {
                    emitToken(PhpTokenKind.STRING_PART, partStart, p, extra)
                }
                pos = p + 1
                emitToken(PhpTokenKind.INTERP_OPEN, p, pos)
                pushState(PhpTokenKind.STATE_IN_STRING_EXPR)
                pushExprBraceDepth(1)
                return
            } else if (c == '$') {
                if (p + 1 < endOffset && src[p + 1] == '{') {
                    if (p > partStart) {
                        emitToken(PhpTokenKind.STRING_PART, partStart, p, extra)
                    }
                    pos = p + 2
                    emitToken(PhpTokenKind.INTERP_OPEN, p, pos)
                    pushState(PhpTokenKind.STATE_IN_STRING_EXPR)
                    pushExprBraceDepth(1)
                    return
                } else if (p + 1 < endOffset && isPhpIdentStart(src[p + 1])) {
                    if (p > partStart) {
                        emitToken(PhpTokenKind.STRING_PART, partStart, p, extra)
                    }
                    pos = p
                    scanInterpolatedVariable(endOffset)
                    return
                } else {
                    p++
                }
            } else {
                if (c == '\n' || c == '\r') {
                    extra = extra or PhpTokenKind.FLAG_MULTILINE
                    precededByNewline = true
                }
                p++
            }
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }
        pos = p
        if (p > partStart) {
            emitToken(PhpTokenKind.STRING_PART, partStart, p, extra or PhpTokenKind.FLAG_UNTERMINATED)
        }
    }

    private fun scanInterpolatedVariable(endOffset: Int) {
        val src = text
        val vStart = pos
        var p = vStart + 2
        while (p < endOffset && isPhpIdentPart(src[p])) p++
        pos = p
        emitToken(PhpTokenKind.VARIABLE, vStart, p)
        if (p + 1 < endOffset && src[p] == '-' && src[p + 1] == '>') {
            if (p + 2 < endOffset && isPhpIdentStart(src[p + 2])) {
                pushState(PhpTokenKind.STATE_IN_STRING_PROP)
            }
        } else if (p + 2 < endOffset && src[p] == '?' && src[p + 1] == '-' && src[p + 2] == '>') {
            if (p + 3 < endOffset && isPhpIdentStart(src[p + 3])) {
                pushState(PhpTokenKind.STATE_IN_STRING_PROP)
            }
        } else if (p < endOffset && src[p] == '[') {
            pushState(PhpTokenKind.STATE_IN_STRING_VAR)
        }
    }

    private fun scanInStringPropState(endOffset: Int) {
        val src = text
        var p = pos
        val opStart = p
        if (p + 2 < endOffset && src[p] == '?' && src[p + 1] == '-' && src[p + 2] == '>') {
            p += 3
            emitToken(PhpTokenKind.NULLSAFE_OP, opStart, p)
        } else if (p + 1 < endOffset && src[p] == '-' && src[p + 1] == '>') {
            p += 2
            emitToken(PhpTokenKind.OBJECT_OP, opStart, p)
        }
        if (p < endOffset && isPhpIdentStart(src[p])) {
            val idStart = p
            p++
            while (p < endOffset && isPhpIdentPart(src[p])) p++
            emitToken(PhpTokenKind.IDENT, idStart, p)
        }
        pos = p
        popState()
    }

    private fun scanInStringVarState(endOffset: Int) {
        val src = text
        var p = pos
        if (p < endOffset && src[p] == '[') {
            val lbStart = p
            p++
            emitToken(PhpTokenKind.LBRACKET, lbStart, p)
            if (p < endOffset && src[p] == '$') {
                if (p + 1 < endOffset && isPhpIdentStart(src[p + 1])) {
                    val vStart = p
                    p += 2
                    while (p < endOffset && isPhpIdentPart(src[p])) p++
                    emitToken(PhpTokenKind.VARIABLE, vStart, p)
                }
            } else if (p < endOffset && (src[p] in '0'..'9' || src[p] == '-')) {
                val nStart = p
                if (src[p] == '-') p++
                while (p < endOffset && src[p] in '0'..'9') p++
                emitToken(PhpTokenKind.NUMBER, nStart, p)
            } else if (p < endOffset && isPhpIdentStart(src[p])) {
                val idStart = p
                p++
                while (p < endOffset && isPhpIdentPart(src[p])) p++
                emitToken(PhpTokenKind.IDENT, idStart, p)
            }
            if (p < endOffset && src[p] == ']') {
                val rbStart = p
                p++
                emitToken(PhpTokenKind.RBRACKET, rbStart, p)
            }
        }
        pos = p
        popState()
    }

    private fun scanSingleQuotedString(
        endOffset: Int,
        quoteStart: Int,
        emitStart: Int = quoteStart,
        extraBaseFlags: Int = 0
    ) {
        val src = text
        var p = quoteStart + 1
        var extra = extraBaseFlags
        var closed = false
        while (p < endOffset) {
            val c = src[p]
            if (c == '\'') {
                p++
                closed = true
                break
            } else if (c == '\\') {
                extra = extra or PhpTokenKind.FLAG_ESCAPED
                p++
                if (p < endOffset) {
                    if (src[p] == '\n' || src[p] == '\r') extra = extra or PhpTokenKind.FLAG_MULTILINE
                    p++
                }
            } else {
                if (c == '\n' || c == '\r') {
                    extra = extra or PhpTokenKind.FLAG_MULTILINE
                    precededByNewline = true
                }
                p++
            }
        }
        pos = p
        if (!closed) extra = extra or PhpTokenKind.FLAG_UNTERMINATED
        emitToken(PhpTokenKind.STRING_SINGLE, emitStart, p, extra)
    }

    private fun scanNumberLiteral(endOffset: Int, start: Int) {
        val src = text
        val clsTbl = PHP_CHAR_CLASSES.raw()
        var p = pos
        if (src[p] == '0' && p + 1 < endOffset) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    p += 2
                    while (p < endOffset) {
                        val ch = src[p]
                        val code = ch.code
                        if ((code < 256 && (clsTbl[code].toInt() and PHP_MASK_HEX) != 0) || ch == '_') p++ else break
                    }
                    pos = p
                    emitToken(PhpTokenKind.NUMBER, start, p)
                    return
                }
                'b', 'B' -> {
                    p += 2
                    while (p < endOffset && (src[p] == '0' || src[p] == '1' || src[p] == '_')) p++
                    pos = p
                    emitToken(PhpTokenKind.NUMBER, start, p)
                    return
                }
                'o', 'O' -> {
                    p += 2
                    while (p < endOffset && (src[p] in '0'..'7' || src[p] == '_')) p++
                    pos = p
                    emitToken(PhpTokenKind.NUMBER, start, p)
                    return
                }
            }
        }
        var extraFlags = 0
        val leadingZero = src[p] == '0' && p + 1 < endOffset && src[p + 1] in '0'..'9'
        var hasInvalidOctalDigit = false
        while (p < endOffset && (src[p] in '0'..'9' || src[p] == '_')) {
            if (leadingZero && (src[p] == '8' || src[p] == '9')) hasInvalidOctalDigit = true
            p++
        }
        var isFloat = false
        if (p < endOffset && src[p] == '.' && !(p + 1 < endOffset && src[p + 1] == '.')) {
            isFloat = true
            p++
            while (p < endOffset && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (p < endOffset && (src[p] == 'e' || src[p] == 'E')) {
            isFloat = true
            p++
            if (p < endOffset && (src[p] == '+' || src[p] == '-')) p++
            while (p < endOffset && (src[p] in '0'..'9' || src[p] == '_')) p++
        }
        if (leadingZero && !isFloat && hasInvalidOctalDigit) {
            extraFlags = PhpTokenKind.FLAG_INVALID_OCTAL
        }
        pos = p
        emitToken(PhpTokenKind.NUMBER, start, p, extraFlags)
    }

    private fun scanBlockCommentBody(endOffset: Int): Boolean {
        val src = text
        var p = pos
        while (p < endOffset) {
            val c = src[p]
            if (c == '*' && p + 1 < endOffset && src[p + 1] == '/') {
                pos = p + 2
                return true
            }
            if (c == '\n' || c == '\r') precededByNewline = true
            p++
        }
        pos = p
        return false
    }

    private fun isPhpIdentStart(c: Char): Boolean {
        val code = c.code
        return if (code < 128) (PHP_CHAR_CLASSES.raw()[code].toInt() and PHP_MASK_IDENT_START) != 0 else true
    }

    private fun isPhpIdentPart(c: Char): Boolean {
        val code = c.code
        return if (code < 128) (PHP_CHAR_CLASSES.raw()[code].toInt() and PHP_MASK_IDENT_PART) != 0 else true
    }

    private fun isHtmlTagBoundary(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '?'

    private fun appendRawToken(kind: Int, start: Int, end: Int, packedFlags: Int): Int {
        val idx = tokenCount
        if (idx == rawCapacity) {
            val newCap = rawCapacity shl 1
            rawKinds = rawKinds.copyOf(newCap + 1)
            rawStarts = rawStarts.copyOf(newCap + 1)
            rawEnds = rawEnds.copyOf(newCap + 1)
            rawFlags = rawFlags.copyOf(newCap + 1)
            rawCapacity = newCap
        }
        rawKinds[idx] = kind
        rawStarts[idx] = start
        rawEnds[idx] = end
        rawFlags[idx] = packedFlags
        tokenCount = idx + 1
        return idx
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

    private fun emitToken(kind: Int, start: Int, end: Int, extraFlags: Int = 0) {
        val nl = if (precededByNewline) PhpTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        precededByNewline = false
        val packed = PHP_CAT_ORDINAL_LUT[kind] or nl or extraFlags
        val idx = appendRawToken(kind, start, end, packed)
        if (kind == PhpTokenKind.INVALID ||
            (extraFlags and (PhpTokenKind.FLAG_UNTERMINATED or PhpTokenKind.FLAG_INVALID_OCTAL)) != 0
        ) {
            recordErrorIndex(idx)
        }
    }

    private fun emitComment(
        kind: Int,
        start: Int,
        end: Int,
        isDoc: Boolean,
        isMultiline: Boolean,
        extraFlags: Int = 0
    ) {
        val nl = if (precededByNewline) PhpTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
        precededByNewline = false
        var flags = nl or extraFlags
        if (isDoc) flags = flags or PhpTokenKind.FLAG_DOC_COMMENT
        if (isMultiline) flags = flags or PhpTokenKind.FLAG_MULTILINE
        val catOrd = if (isDoc) PHP_CAT_DOC_COMMENT else PHP_CAT_COMMENT
        val idx = appendRawToken(kind, start, end, catOrd or flags)
        hasComments = true
        if ((extraFlags and PhpTokenKind.FLAG_UNTERMINATED) != 0) {
            recordErrorIndex(idx)
        }
        if (isMultiline) {
            recordCommentFoldIndex(idx)
        }
    }

    private fun pushState(state: Int) {
        if (stateDepth == stateStack.size) stateStack = stateStack.copyOf(stateStack.size shl 1)
        stateStack[stateDepth++] = state
    }

    private fun replaceTopState(state: Int) {
        if (stateDepth == 0) pushState(state) else stateStack[stateDepth - 1] = state
    }

    private fun popState() {
        if (stateDepth > 0) stateDepth--
    }

    private fun pushExprBraceDepth(depth: Int) {
        if (exprBraceDepthCount == exprBraceDepthStack.size) {
            exprBraceDepthStack = exprBraceDepthStack.copyOf(exprBraceDepthStack.size shl 1)
        }
        exprBraceDepthStack[exprBraceDepthCount++] = depth
    }

    private fun popExprBraceDepth() {
        if (exprBraceDepthCount > 0) exprBraceDepthCount--
    }

    private fun encodeStateHash(): Long {
        var h = 0L
        val count = minOf(stateDepth, 8)
        for (i in 0 until count) {
            h = (h shl 4) or (stateStack[i].toLong() and 0xFL)
        }
        return h
    }

    private fun handleHaltCompilerSlow(src: String, start: Int, q: Int, end: Int, ctx: Int): Int {
        emitToken(PhpTokenKind.KW_HALT_COMPILER, start, q, PhpTokenKind.FLAG_CASE_INSENSITIVE_KW)
        var p = q
        if (ctx == CTX_CODE) {
            var h = p
            while (h < end && (src[h] == ' ' || src[h] == '\t' || src[h] == '\n' || src[h] == '\r')) h++
            if (h < end && src[h] == '(') {
                emitToken(PhpTokenKind.LPAREN, h, h + 1)
                h++
                while (h < end && (src[h] == ' ' || src[h] == '\t' || src[h] == '\n' || src[h] == '\r')) h++
                if (h < end && src[h] == ')') {
                    emitToken(PhpTokenKind.RPAREN, h, h + 1)
                    h++
                    while (h < end && (src[h] == ' ' || src[h] == '\t' || src[h] == '\n' || src[h] == '\r')) h++
                    if (h < end && src[h] == ';') {
                        emitToken(PhpTokenKind.SEMI, h, h + 1)
                        h++
                    }
                    haltedOffset = h
                    return end
                }
            }
        }
        return p
    }

    private fun handleBinaryStringSlow(src: String, p: Int, q: Int, end: Int, currentCtx: Int): Int {
        val nextCh = src[q]
        return if (nextCh == '\'') {
            scanSingleQuotedString(end, q, emitStart = p, extraBaseFlags = PhpTokenKind.FLAG_BINARY)
            currentCtx
        } else if (nextCh == '"') {
            emitToken(PhpTokenKind.STRING_OPEN, p, q + 1, PhpTokenKind.FLAG_BINARY)
            pos = q + 1
            pushState(PhpTokenKind.STATE_DOUBLE_QUOTE)
            CTX_DOUBLE_QUOTES
        } else {
            emitToken(PhpTokenKind.IDENT, p, q)
            pos = q
            currentCtx
        }
    }

    private companion object {
        const val MODE_HASH_BLOCK_COMMENT: Long = -1L
        const val MODE_HASH_DOC_COMMENT: Long = -2L
        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
