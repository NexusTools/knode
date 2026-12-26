package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val GO_MASK_IDENT_START: Int = 1
private const val GO_MASK_IDENT_PART: Int = 2
private const val GO_MASK_HEX: Int = 4
private const val GO_MASK_WS: Int = 8
private const val GO_MASK_NL: Int = 16
private const val GO_MASK_NUM_SPECIAL: Int = 32

private val GO_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(GO_MASK_IDENT_START or GO_MASK_IDENT_PART, 'a'..'z')
    .add(GO_MASK_IDENT_START or GO_MASK_IDENT_PART, 'A'..'Z')
    .add(GO_MASK_IDENT_START or GO_MASK_IDENT_PART, "_")
    .add(GO_MASK_IDENT_PART, '0'..'9')
    .add(GO_MASK_HEX, '0'..'9')
    .add(GO_MASK_HEX, 'a'..'f')
    .add(GO_MASK_HEX, 'A'..'F')
    .add(GO_MASK_WS, " \t\u000B\u000C\n\r")
    .add(GO_MASK_NL, "\n\r")
    .add(GO_MASK_NUM_SPECIAL, ".eEpP_xXbBoOi")
    .build()

private val GO_KW_DFA: KeywordDfa = KeywordDfaBuilder()
    .add("go", GoTokenKind.KW_GO)
    .add("if", GoTokenKind.KW_IF)
    .add("for", GoTokenKind.KW_FOR)
    .add("map", GoTokenKind.KW_MAP)
    .add("var", GoTokenKind.KW_VAR)
    .add("case", GoTokenKind.KW_CASE)
    .add("chan", GoTokenKind.KW_CHAN)
    .add("else", GoTokenKind.KW_ELSE)
    .add("func", GoTokenKind.KW_FUNC)
    .add("goto", GoTokenKind.KW_GOTO)
    .add("type", GoTokenKind.KW_TYPE)
    .add("break", GoTokenKind.KW_BREAK)
    .add("const", GoTokenKind.KW_CONST)
    .add("defer", GoTokenKind.KW_DEFER)
    .add("range", GoTokenKind.KW_RANGE)
    .add("import", GoTokenKind.KW_IMPORT)
    .add("return", GoTokenKind.KW_RETURN)
    .add("select", GoTokenKind.KW_SELECT)
    .add("struct", GoTokenKind.KW_STRUCT)
    .add("switch", GoTokenKind.KW_SWITCH)
    .add("default", GoTokenKind.KW_DEFAULT)
    .add("package", GoTokenKind.KW_PACKAGE)
    .add("continue", GoTokenKind.KW_CONTINUE)
    .add("interface", GoTokenKind.KW_INTERFACE)
    .add("fallthrough", GoTokenKind.KW_FALLTHROUGH)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_RAW_STRING: Int = 2

// Contiguous dense route IDs 0..32 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_DQUOTE: Int = 3
private const val R_SQUOTE: Int = 4
private const val R_BACKTICK: Int = 5
private const val R_SLASH: Int = 6
private const val R_PLUS: Int = 7
private const val R_MINUS: Int = 8
private const val R_STAR: Int = 9
private const val R_PERCENT: Int = 10
private const val R_CARET: Int = 11
private const val R_BANG: Int = 12
private const val R_EQ: Int = 13
private const val R_TILDE: Int = 14
private const val R_LT: Int = 15
private const val R_GT: Int = 16
private const val R_AMP: Int = 17
private const val R_PIPE: Int = 18
private const val R_COLON: Int = 19
private const val R_DOT: Int = 20
private const val R_LPAREN: Int = 21
private const val R_RPAREN: Int = 22
private const val R_LBRACK: Int = 23
private const val R_RBRACK: Int = 24
private const val R_LBRACE: Int = 25
private const val R_RBRACE: Int = 26
private const val R_COMMA: Int = 27
private const val R_SEMI: Int = 28
private const val R_NON_ASCII: Int = 29
private const val R_INVALID: Int = 30
private const val R_CONT_BLOCK_COMMENT: Int = 31
private const val R_CONT_RAW_STRING: Int = 32

private val GO_ROUTES: LexRouteTable = LexRouteTableBuilder(3)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000B\u000C\n\r", R_WS)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
        route('0'..'9', R_NUM)

        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('`', R_BACKTICK)
        route('/', R_SLASH)
        route('+', R_PLUS)
        route('-', R_MINUS)
        route('*', R_STAR)
        route('%', R_PERCENT)
        route('^', R_CARET)
        route('!', R_BANG)
        route('=', R_EQ)
        route('~', R_TILDE)
        route('<', R_LT)
        route('>', R_GT)
        route('&', R_AMP)
        route('|', R_PIPE)
        route(':', R_COLON)
        route('.', R_DOT)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('[', R_LBRACK)
        route(']', R_RBRACK)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route(',', R_COMMA)
        route(';', R_SEMI)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_RAW_STRING) {
        default(R_CONT_RAW_STRING)
        nonLatin1(R_CONT_RAW_STRING)
    }
    .build()

/**
 * Layer 0 Go 1.24 lexer backed by [LexRouteTable], [LexCharClassTable], and [KeywordDfa]
 * writing zero-copy primitive SoA arrays into [TokenBuffer].
 */
internal class GoLexer(
    private val text: String,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var rawKinds: IntArray = EMPTY_INT_ARRAY
    private var rawStarts: IntArray = EMPTY_INT_ARRAY
    private var rawEnds: IntArray = EMPTY_INT_ARRAY
    private var rawFlags: IntArray = EMPTY_INT_ARRAY
    private var rawCap: Int = 0
    private var tokenCount: Int = 0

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
        val clsTbl = GO_CHAR_CLASSES.raw()
        val routes = GO_ROUTES.raw()
        val fallback = GO_ROUTES.rawNonLatin1()
        val dfaCls = GO_KW_DFA.rawCharClass()
        val dfaTrans = GO_KW_DFA.rawTrans()
        val dfaAccept = GO_KW_DFA.rawAccept()
        val dfaClasses = GO_KW_DFA.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap

        var p = startOffset
        var budgetOps = 0
        var precededByNewline = startOffset > 0 && (src[startOffset - 1] == '\n' || src[startOffset - 1] == '\r')
        var ctx = when (initialState?.primaryMode) {
            MODE_BLOCK_COMMENT -> CTX_BLOCK_COMMENT
            MODE_RAW_STRING -> CTX_RAW_STRING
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
                    if ((clsTbl[c].toInt() and GO_MASK_NL) != 0) precededByNewline = true
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256) break
                        val mask = clsTbl[w].toInt()
                        if ((mask and GO_MASK_WS) == 0) break
                        if ((mask and GO_MASK_NL) != 0) precededByNewline = true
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
                        if (ch >= 128 || (clsTbl[ch].toInt() and GO_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                        st = KeywordDfa.DEAD
                        q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else GoTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    if (q < end) {
                        val ch = src[q].code
                        if (ch < 128 && (clsTbl[ch].toInt() and GO_MASK_NUM_SPECIAL) != 0) {
                            val packed = scanNumberEndAndKind(src, p, end, clsTbl)
                            tokEnd = (packed ushr 32).toInt()
                            tokKind = packed.toInt()
                        } else {
                            tokEnd = q
                            tokKind = GoTokenKind.INT_LITERAL
                        }
                    } else {
                        tokEnd = q
                        tokKind = GoTokenKind.INT_LITERAL
                    }
                }

                R_DQUOTE -> {
                    val packed = scanQuotedEndAndFlags(src, p, end, '"')
                    tokKind = GoTokenKind.STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_SQUOTE -> {
                    val packed = scanQuotedEndAndFlags(src, p, end, '\'')
                    tokKind = GoTokenKind.RUNE_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_BACKTICK -> {
                    val packed = scanRawStringEndAndFlags(src, p + 1, end)
                    tokKind = GoTokenKind.RAW_STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                    if ((tokExtra and GoTokenKind.FLAG_UNTERMINATED) != 0 && end < src.length) {
                        tokExtra = tokExtra and GoTokenKind.FLAG_UNTERMINATED.inv() or GoTokenKind.FLAG_MULTILINE
                        ctx = CTX_RAW_STRING
                    }
                }

                R_CONT_RAW_STRING -> {
                    val packed = scanRawStringEndAndFlags(src, p, end)
                    tokKind = GoTokenKind.RAW_STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt() or GoTokenKind.FLAG_MULTILINE
                    if ((tokExtra and GoTokenKind.FLAG_UNTERMINATED) == 0) {
                        ctx = CTX_NORMAL
                    } else if (end < src.length) {
                        tokExtra = tokExtra and GoTokenKind.FLAG_UNTERMINATED.inv()
                    }
                }

                R_SLASH -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '/' -> {
                            var q = p + 2
                            while (q < end && src[q] != '\n' && src[q] != '\r') q++
                            tokKind = GoTokenKind.LINE_COMMENT; tokEnd = q
                        }
                        '*' -> {
                            val packed = scanBlockCommentEndAndFlags(src, p + 2, end)
                            tokKind = GoTokenKind.BLOCK_COMMENT
                            tokEnd = (packed ushr 32).toInt()
                            tokExtra = packed.toInt()
                            if ((tokExtra and GoTokenKind.FLAG_UNTERMINATED) != 0 && end < src.length) {
                                tokExtra = tokExtra and GoTokenKind.FLAG_UNTERMINATED.inv() or GoTokenKind.FLAG_MULTILINE
                                ctx = CTX_BLOCK_COMMENT
                            }
                            if ((tokExtra and GoTokenKind.FLAG_MULTILINE) != 0) precededByNewline = true
                        }
                        '=' -> { tokKind = GoTokenKind.SLASH_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = GoTokenKind.SLASH; tokEnd = p + 1 }
                    }
                }

                R_CONT_BLOCK_COMMENT -> {
                    val packed = scanBlockCommentEndAndFlags(src, p, end)
                    tokKind = GoTokenKind.BLOCK_COMMENT
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt() or GoTokenKind.FLAG_MULTILINE
                    if ((tokExtra and GoTokenKind.FLAG_UNTERMINATED) == 0) {
                        ctx = CTX_NORMAL
                    } else if (end < src.length) {
                        tokExtra = tokExtra and GoTokenKind.FLAG_UNTERMINATED.inv()
                    }
                }

                R_PLUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '+' -> { tokKind = GoTokenKind.INC; tokEnd = p + 2 }
                        '=' -> { tokKind = GoTokenKind.PLUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = GoTokenKind.PLUS; tokEnd = p + 1 }
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '-' -> { tokKind = GoTokenKind.DEC; tokEnd = p + 2 }
                        '=' -> { tokKind = GoTokenKind.MINUS_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = GoTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_STAR -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) GoTokenKind.STAR_ASSIGN else GoTokenKind.STAR
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_PERCENT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) GoTokenKind.PERCENT_ASSIGN else GoTokenKind.PERCENT
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_CARET -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) GoTokenKind.CARET_ASSIGN else GoTokenKind.CARET
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_BANG -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) GoTokenKind.NEQ else GoTokenKind.BANG
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_EQ -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) GoTokenKind.EQ else GoTokenKind.ASSIGN
                    tokEnd = if (eq) p + 2 else p + 1
                }

                R_TILDE -> { tokKind = GoTokenKind.TILDE; tokEnd = p + 1 }

                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '-' -> { tokKind = GoTokenKind.ARROW; tokEnd = p + 2 }
                        '=' -> { tokKind = GoTokenKind.LTE; tokEnd = p + 2 }
                        '<' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = GoTokenKind.SHL_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = GoTokenKind.SHL; tokEnd = p + 2
                        }
                        else -> { tokKind = GoTokenKind.LT; tokEnd = p + 1 }
                    }
                }

                R_GT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '=' -> { tokKind = GoTokenKind.GTE; tokEnd = p + 2 }
                        '>' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = GoTokenKind.SHR_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = GoTokenKind.SHR; tokEnd = p + 2
                        }
                        else -> { tokKind = GoTokenKind.GT; tokEnd = p + 1 }
                    }
                }

                R_AMP -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '&' -> { tokKind = GoTokenKind.LAND; tokEnd = p + 2 }
                        '=' -> { tokKind = GoTokenKind.AMP_ASSIGN; tokEnd = p + 2 }
                        '^' -> if (p + 2 < end && src[p + 2] == '=') {
                            tokKind = GoTokenKind.AMP_CARET_ASSIGN; tokEnd = p + 3
                        } else {
                            tokKind = GoTokenKind.AMP_CARET; tokEnd = p + 2
                        }
                        else -> { tokKind = GoTokenKind.AMP; tokEnd = p + 1 }
                    }
                }

                R_PIPE -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '|' -> { tokKind = GoTokenKind.LOR; tokEnd = p + 2 }
                        '=' -> { tokKind = GoTokenKind.PIPE_ASSIGN; tokEnd = p + 2 }
                        else -> { tokKind = GoTokenKind.PIPE; tokEnd = p + 1 }
                    }
                }

                R_COLON -> {
                    val def = p + 1 < end && src[p + 1] == '='
                    tokKind = if (def) GoTokenKind.DEFINE else GoTokenKind.COLON
                    tokEnd = if (def) p + 2 else p + 1
                }

                R_DOT -> {
                    if (p + 2 < end && src[p + 1] == '.' && src[p + 2] == '.') {
                        tokKind = GoTokenKind.ELLIPSIS; tokEnd = p + 3
                    } else if (p + 1 < end && src[p + 1] in '0'..'9') {
                        val packed = scanNumberEndAndKind(src, p, end, clsTbl)
                        tokEnd = (packed ushr 32).toInt()
                        tokKind = packed.toInt()
                    } else {
                        tokKind = GoTokenKind.DOT; tokEnd = p + 1
                    }
                }

                R_LPAREN -> { tokKind = GoTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = GoTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACK -> { tokKind = GoTokenKind.LBRACK; tokEnd = p + 1 }
                R_RBRACK -> { tokKind = GoTokenKind.RBRACK; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = GoTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = GoTokenKind.RBRACE; tokEnd = p + 1 }
                R_COMMA -> { tokKind = GoTokenKind.COMMA; tokEnd = p + 1 }
                R_SEMI -> { tokKind = GoTokenKind.SEMI; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = GoTokenKind.IDENTIFIER
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = GoTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                else -> { tokKind = GoTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count >= cap) {
                tokenCount = count
                growOutArrays(1)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            val nlFlag = if (precededByNewline) GoTokenKind.FLAG_PRECEDED_BY_NEWLINE else 0
            precededByNewline = tokKind == GoTokenKind.BLOCK_COMMENT && (tokExtra and GoTokenKind.FLAG_MULTILINE) != 0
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
            CTX_RAW_STRING -> MODE_RAW_STRING
            else -> MODE_NORMAL
        }
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = outMode.toLong(), primaryMode = outMode)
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

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and GO_MASK_IDENT_PART) != 0) q++ else break
            } else if (ch.isLetterOrDigit()) {
                q++
            } else {
                break
            }
        }
        return q
    }

    private fun scanQuotedEndAndFlags(src: String, start: Int, end: Int, quote: Char): Long {
        var p = start + 1
        var closed = false
        while (p < end) {
            val c = src[p]
            if (c == '\n' || c == '\r') break
            p++
            if (c == '\\' && p < end && src[p] != '\n' && src[p] != '\r') {
                p++
            } else if (c == quote) {
                closed = true
                break
            }
        }
        val extra = if (closed) 0 else GoTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanRawStringEndAndFlags(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        var multiline = false
        var closed = false
        while (p < end) {
            val c = src[p++]
            if (c == '\n' || c == '\r') multiline = true
            if (c == '`') {
                closed = true
                break
            }
        }
        var extra = if (multiline) GoTokenKind.FLAG_MULTILINE else 0
        if (!closed) extra = extra or GoTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanBlockCommentEndAndFlags(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        var multiline = false
        var closed = false
        while (p < end) {
            val c = src[p++]
            if (c == '\n' || c == '\r') multiline = true
            if (c == '*' && p < end && src[p] == '/') {
                p++
                closed = true
                break
            }
        }
        var extra = if (multiline) GoTokenKind.FLAG_MULTILINE else 0
        if (!closed) extra = extra or GoTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (extra.toLong() and 0xFFFFFFFFL)
    }

    private fun scanNumberEndAndKind(src: String, start: Int, end: Int, clsTbl: ByteArray): Long {
        var p = start
        var isFloat = false
        var isHex = false
        if (src[p] == '.') {
            isFloat = true
            p++
            p = scanDigits(src, p, end, 10, clsTbl)
        } else if (src[p] == '0' && p + 1 < end) {
            when (src[p + 1]) {
                'x', 'X' -> {
                    isHex = true; p += 2
                    p = scanDigits(src, p, end, 16, clsTbl)
                    if (p < end && src[p] == '.') {
                        isFloat = true; p++
                        p = scanDigits(src, p, end, 16, clsTbl)
                    }
                }
                'b', 'B' -> { p += 2; p = scanDigits(src, p, end, 2, clsTbl) }
                'o', 'O' -> { p += 2; p = scanDigits(src, p, end, 8, clsTbl) }
                else -> { p++; p = scanDigits(src, p, end, 10, clsTbl) }
            }
        } else {
            p = scanDigits(src, p, end, 10, clsTbl)
        }

        if (!isHex && !isFloat && p < end && src[p] == '.' && !(p + 1 < end && src[p + 1] == '.')) {
            isFloat = true
            p++
            p = scanDigits(src, p, end, 10, clsTbl)
        }
        if (p < end) {
            val e = src[p]
            if ((isHex && (e == 'p' || e == 'P')) || (!isHex && (e == 'e' || e == 'E'))) {
                isFloat = true
                p++
                if (p < end && (src[p] == '+' || src[p] == '-')) p++
                p = scanDigits(src, p, end, 10, clsTbl)
            }
        }
        val kind = if (p < end && src[p] == 'i') {
            p++
            GoTokenKind.IMAG_LITERAL
        } else if (isFloat) {
            GoTokenKind.FLOAT_LITERAL
        } else {
            GoTokenKind.INT_LITERAL
        }
        return (p.toLong() shl 32) or (kind.toLong() and 0xFFFFFFFFL)
    }

    private fun scanDigits(src: String, start: Int, end: Int, base: Int, clsTbl: ByteArray): Int {
        var p = start
        while (p < end) {
            val ch = src[p]
            if (ch == '_') { p++; continue }
            val ok = when (base) {
                16 -> ch.code < 128 && (clsTbl[ch.code].toInt() and GO_MASK_HEX) != 0
                8 -> ch in '0'..'7'
                2 -> ch == '0' || ch == '1'
                else -> ch in '0'..'9'
            }
            if (!ok) break
            p++
        }
        return p
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_RAW_STRING: Int = 2

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
