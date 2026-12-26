package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val SQL_MASK_IDENT_START: Int = 1
private const val SQL_MASK_IDENT_PART: Int = 2
private const val SQL_MASK_HEX: Int = 4
private const val SQL_MASK_WS: Int = 8
private const val SQL_MASK_NUM_SPECIAL: Int = 16

private val SQL_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(SQL_MASK_IDENT_START or SQL_MASK_IDENT_PART, 'a'..'z')
    .add(SQL_MASK_IDENT_START or SQL_MASK_IDENT_PART, 'A'..'Z')
    .add(SQL_MASK_IDENT_START or SQL_MASK_IDENT_PART, "_")
    .add(SQL_MASK_IDENT_PART, '0'..'9')
    .add(SQL_MASK_HEX, '0'..'9')
    .add(SQL_MASK_HEX, 'a'..'f')
    .add(SQL_MASK_HEX, 'A'..'F')
    .add(SQL_MASK_WS, " \t\u000B\u000C\n\r")
    .add(SQL_MASK_NUM_SPECIAL, ".eExX")
    .build()

private val SQL_KW_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = true)
    .add("as", SqlTokenKind.KW_AS)
    .add("by", SqlTokenKind.KW_BY)
    .add("do", SqlTokenKind.KW_DO)
    .add("if", SqlTokenKind.KW_IF)
    .add("in", SqlTokenKind.KW_IN)
    .add("is", SqlTokenKind.KW_IS)
    .add("of", SqlTokenKind.KW_OF)
    .add("on", SqlTokenKind.KW_ON)
    .add("or", SqlTokenKind.KW_OR)
    .add("to", SqlTokenKind.KW_TO)
    .add("add", SqlTokenKind.KW_ADD)
    .add("all", SqlTokenKind.KW_ALL)
    .add("and", SqlTokenKind.KW_AND)
    .add("asc", SqlTokenKind.KW_ASC)
    .add("end", SqlTokenKind.KW_END)
    .add("for", SqlTokenKind.KW_FOR)
    .add("key", SqlTokenKind.KW_KEY)
    .add("not", SqlTokenKind.KW_NOT)
    .add("row", SqlTokenKind.KW_ROW)
    .add("set", SqlTokenKind.KW_SET)
    .add("case", SqlTokenKind.KW_CASE)
    .add("cast", SqlTokenKind.KW_CAST)
    .add("desc", SqlTokenKind.KW_DESC)
    .add("drop", SqlTokenKind.KW_DROP)
    .add("each", SqlTokenKind.KW_EACH)
    .add("else", SqlTokenKind.KW_ELSE)
    .add("from", SqlTokenKind.KW_FROM)
    .add("full", SqlTokenKind.KW_FULL)
    .add("into", SqlTokenKind.KW_INTO)
    .add("join", SqlTokenKind.KW_JOIN)
    .add("left", SqlTokenKind.KW_LEFT)
    .add("like", SqlTokenKind.KW_LIKE)
    .add("next", SqlTokenKind.KW_NEXT)
    .add("null", SqlTokenKind.KW_NULL)
    .add("only", SqlTokenKind.KW_ONLY)
    .add("over", SqlTokenKind.KW_OVER)
    .add("rows", SqlTokenKind.KW_ROWS)
    .add("temp", SqlTokenKind.KW_TEMP)
    .add("then", SqlTokenKind.KW_THEN)
    .add("true", SqlTokenKind.KW_TRUE)
    .add("view", SqlTokenKind.KW_VIEW)
    .add("when", SqlTokenKind.KW_WHEN)
    .add("with", SqlTokenKind.KW_WITH)
    .add("after", SqlTokenKind.KW_AFTER)
    .add("alter", SqlTokenKind.KW_ALTER)
    .add("begin", SqlTokenKind.KW_BEGIN)
    .add("check", SqlTokenKind.KW_CHECK)
    .add("cross", SqlTokenKind.KW_CROSS)
    .add("false", SqlTokenKind.KW_FALSE)
    .add("fetch", SqlTokenKind.KW_FETCH)
    .add("group", SqlTokenKind.KW_GROUP)
    .add("ilike", SqlTokenKind.KW_ILIKE)
    .add("index", SqlTokenKind.KW_INDEX)
    .add("inner", SqlTokenKind.KW_INNER)
    .add("limit", SqlTokenKind.KW_LIMIT)
    .add("merge", SqlTokenKind.KW_MERGE)
    .add("order", SqlTokenKind.KW_ORDER)
    .add("outer", SqlTokenKind.KW_OUTER)
    .add("range", SqlTokenKind.KW_RANGE)
    .add("right", SqlTokenKind.KW_RIGHT)
    .add("table", SqlTokenKind.KW_TABLE)
    .add("union", SqlTokenKind.KW_UNION)
    .add("using", SqlTokenKind.KW_USING)
    .add("where", SqlTokenKind.KW_WHERE)
    .add("before", SqlTokenKind.KW_BEFORE)
    .add("column", SqlTokenKind.KW_COLUMN)
    .add("create", SqlTokenKind.KW_CREATE)
    .add("delete", SqlTokenKind.KW_DELETE)
    .add("except", SqlTokenKind.KW_EXCEPT)
    .add("exists", SqlTokenKind.KW_EXISTS)
    .add("having", SqlTokenKind.KW_HAVING)
    .add("insert", SqlTokenKind.KW_INSERT)
    .add("offset", SqlTokenKind.KW_OFFSET)
    .add("rename", SqlTokenKind.KW_RENAME)
    .add("schema", SqlTokenKind.KW_SCHEMA)
    .add("select", SqlTokenKind.KW_SELECT)
    .add("unique", SqlTokenKind.KW_UNIQUE)
    .add("update", SqlTokenKind.KW_UPDATE)
    .add("values", SqlTokenKind.KW_VALUES)
    .add("window", SqlTokenKind.KW_WINDOW)
    .add("between", SqlTokenKind.KW_BETWEEN)
    .add("cascade", SqlTokenKind.KW_CASCADE)
    .add("current", SqlTokenKind.KW_CURRENT)
    .add("default", SqlTokenKind.KW_DEFAULT)
    .add("foreign", SqlTokenKind.KW_FOREIGN)
    .add("instead", SqlTokenKind.KW_INSTEAD)
    .add("matched", SqlTokenKind.KW_MATCHED)
    .add("natural", SqlTokenKind.KW_NATURAL)
    .add("nothing", SqlTokenKind.KW_NOTHING)
    .add("primary", SqlTokenKind.KW_PRIMARY)
    .add("replace", SqlTokenKind.KW_REPLACE)
    .add("returns", SqlTokenKind.KW_RETURNS)
    .add("trigger", SqlTokenKind.KW_TRIGGER)
    .add("conflict", SqlTokenKind.KW_CONFLICT)
    .add("database", SqlTokenKind.KW_DATABASE)
    .add("distinct", SqlTokenKind.KW_DISTINCT)
    .add("function", SqlTokenKind.KW_FUNCTION)
    .add("language", SqlTokenKind.KW_LANGUAGE)
    .add("restrict", SqlTokenKind.KW_RESTRICT)
    .add("truncate", SqlTokenKind.KW_TRUNCATE)
    .add("extension", SqlTokenKind.KW_EXTENSION)
    .add("following", SqlTokenKind.KW_FOLLOWING)
    .add("intersect", SqlTokenKind.KW_INTERSECT)
    .add("partition", SqlTokenKind.KW_PARTITION)
    .add("preceding", SqlTokenKind.KW_PRECEDING)
    .add("procedure", SqlTokenKind.KW_PROCEDURE)
    .add("recursive", SqlTokenKind.KW_RECURSIVE)
    .add("returning", SqlTokenKind.KW_RETURNING)
    .add("temporary", SqlTokenKind.KW_TEMPORARY)
    .add("unbounded", SqlTokenKind.KW_UNBOUNDED)
    .add("constraint", SqlTokenKind.KW_CONSTRAINT)
    .add("references", SqlTokenKind.KW_REFERENCES)
    .add("materialized", SqlTokenKind.KW_MATERIALIZED)
    .build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_DOLLAR_STRING: Int = 2

// Contiguous dense route IDs 0..31 to guarantee JVM tableswitch compilation
private const val R_WS: Int = 0
private const val R_IDENT: Int = 1
private const val R_NUM: Int = 2
private const val R_SQUOTE: Int = 3
private const val R_DQUOTE: Int = 4
private const val R_BACKTICK: Int = 5
private const val R_LBRACK: Int = 6
private const val R_RBRACK: Int = 7
private const val R_DOLLAR: Int = 8
private const val R_HASH: Int = 9
private const val R_SLASH: Int = 10
private const val R_MINUS: Int = 11
private const val R_PLUS: Int = 12
private const val R_STAR: Int = 13
private const val R_PERCENT: Int = 14
private const val R_PIPE: Int = 15
private const val R_COLON: Int = 16
private const val R_EQ: Int = 17
private const val R_BANG: Int = 18
private const val R_LT: Int = 19
private const val R_GT: Int = 20
private const val R_QUESTION: Int = 21
private const val R_AT: Int = 22
private const val R_LPAREN: Int = 23
private const val R_RPAREN: Int = 24
private const val R_COMMA: Int = 25
private const val R_DOT: Int = 26
private const val R_SEMI: Int = 27
private const val R_NON_ASCII: Int = 28
private const val R_INVALID: Int = 29
private const val R_CONT_BLOCK_COMMENT: Int = 30
private const val R_CONT_DOLLAR_STRING: Int = 31

private val SQL_ROUTES: LexRouteTable = LexRouteTableBuilder(3)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        route(128.toChar()..255.toChar(), R_NON_ASCII)
        nonLatin1(R_NON_ASCII)

        route(" \t\u000B\u000C\n\r", R_WS)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
        route('0'..'9', R_NUM)

        route('\'', R_SQUOTE)
        route('"', R_DQUOTE)
        route('`', R_BACKTICK)
        route('[', R_LBRACK)
        route(']', R_RBRACK)
        route('$', R_DOLLAR)
        route('#', R_HASH)
        route('/', R_SLASH)
        route('-', R_MINUS)
        route('+', R_PLUS)
        route('*', R_STAR)
        route('%', R_PERCENT)
        route('|', R_PIPE)
        route(':', R_COLON)
        route('=', R_EQ)
        route('!', R_BANG)
        route('<', R_LT)
        route('>', R_GT)
        route('?', R_QUESTION)
        route('@', R_AT)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route(',', R_COMMA)
        route('.', R_DOT)
        route(';', R_SEMI)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT_BLOCK_COMMENT)
        nonLatin1(R_CONT_BLOCK_COMMENT)
    }
    .context(CTX_DOLLAR_STRING) {
        default(R_CONT_DOLLAR_STRING)
        nonLatin1(R_CONT_DOLLAR_STRING)
    }
    .build()

/**
 * Layer 0 SQL lexer backed by [LexRouteTable], [LexCharClassTable], and case-insensitive [KeywordDfa]
 * supporting ANSI, PostgreSQL (`$tag$...$tag$`, `::`, `->>`), MySQL (`` ` ``, `#`), and SQLite (`[...]`).
 */
internal class SqlLexer(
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
        val clsTbl = SQL_CHAR_CLASSES.raw()
        val routes = SQL_ROUTES.raw()
        val fallback = SQL_ROUTES.rawNonLatin1()
        val dfaCls = SQL_KW_DFA.rawCharClass()
        val dfaTrans = SQL_KW_DFA.rawTrans()
        val dfaAccept = SQL_KW_DFA.rawAccept()
        val dfaClasses = SQL_KW_DFA.classCount

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags; rawCap = cap

        var p = startOffset
        var budgetOps = 0
        var dollarDelim = initialState?.delimiter
        var ctx = when (initialState?.primaryMode) {
            MODE_BLOCK_COMMENT -> CTX_BLOCK_COMMENT
            MODE_DOLLAR_STRING -> CTX_DOLLAR_STRING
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
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256 || (clsTbl[w].toInt() and SQL_MASK_WS) == 0) break
                        q++
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) { budgetOps = 0; check.invoke() }
                    }
                    p = q
                    continue
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and SQL_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    if (q == p + 1 && q < end && src[q] == '\'' &&
                        (c == 'e'.code || c == 'E'.code || c == 'n'.code || c == 'N'.code ||
                            c == 'b'.code || c == 'B'.code || c == 'x'.code || c == 'X'.code)
                    ) {
                        val allowBackslash = c == 'e'.code || c == 'E'.code
                        val packed = scanSingleQuotedString(src, q + 1, end, allowBackslash)
                        tokKind = SqlTokenKind.STRING_LITERAL
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                    } else {
                        if (q < end && src[q].code >= 128 && src[q].isLetterOrDigit()) {
                            st = KeywordDfa.DEAD
                            q = scanNonAsciiIdentTail(src, q + 1, end, clsTbl)
                        }
                        val acc = dfaAccept[st]
                        tokKind = if (acc >= 0) acc else SqlTokenKind.IDENTIFIER
                        tokEnd = q
                    }
                }

                R_NUM -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    tokEnd = if (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and SQL_MASK_NUM_SPECIAL) != 0) {
                        scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        q
                    }
                    tokKind = SqlTokenKind.NUMBER_LITERAL
                }

                R_SQUOTE -> {
                    val packed = scanSingleQuotedString(src, p + 1, end, allowBackslash = true)
                    tokKind = SqlTokenKind.STRING_LITERAL
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_DQUOTE -> {
                    val packed = scanDoubleEscapeIdent(src, p + 1, end, '"')
                    tokKind = SqlTokenKind.QUOTED_IDENTIFIER
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_BACKTICK -> {
                    val packed = scanDoubleEscapeIdent(src, p + 1, end, '`')
                    tokKind = SqlTokenKind.QUOTED_IDENTIFIER
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt()
                }

                R_LBRACK -> {
                    var q = p + 1
                    var closed = false
                    while (q < end) {
                        val ch = src[q++]
                        if (ch == '\n' || ch == '\r') break
                        if (ch == ']') { closed = true; break }
                    }
                    tokKind = SqlTokenKind.QUOTED_IDENTIFIER
                    tokEnd = q
                    tokExtra = if (closed) 0 else SqlTokenKind.FLAG_UNTERMINATED
                }

                R_DOLLAR -> {
                    val delim = tryParseDollarTag(src, p, end, clsTbl)
                    if (delim != null) {
                        dollarDelim = delim
                        val packed = scanDollarString(src, p + delim.length, end, delim)
                        tokKind = SqlTokenKind.DOLLAR_STRING
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                        if ((tokExtra and SqlTokenKind.FLAG_UNTERMINATED) != 0 && end < src.length) {
                            tokExtra = tokExtra and SqlTokenKind.FLAG_UNTERMINATED.inv() or SqlTokenKind.FLAG_MULTILINE
                            ctx = CTX_DOLLAR_STRING
                        }
                    } else {
                        var q = p + 1
                        while (q < end && src[q] in '0'..'9') q++
                        tokKind = SqlTokenKind.PARAMETER; tokEnd = q
                    }
                }

                R_CONT_DOLLAR_STRING -> {
                    val delim = dollarDelim ?: "$$"
                    val packed = scanDollarString(src, p, end, delim)
                    tokKind = SqlTokenKind.DOLLAR_STRING
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt() or SqlTokenKind.FLAG_MULTILINE
                    if ((tokExtra and SqlTokenKind.FLAG_UNTERMINATED) == 0) {
                        ctx = CTX_NORMAL
                        dollarDelim = null
                    } else if (end < src.length) {
                        tokExtra = tokExtra and SqlTokenKind.FLAG_UNTERMINATED.inv()
                    }
                }

                R_HASH -> {
                    if (p + 1 < end && src[p + 1] == '>') {
                        tokKind = SqlTokenKind.JSON_PATH
                        tokEnd = if (p + 2 < end && src[p + 2] == '>') p + 3 else p + 2
                    } else {
                        var q = p + 1
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = SqlTokenKind.LINE_COMMENT; tokEnd = q
                    }
                }

                R_SLASH -> {
                    if (p + 1 < end && src[p + 1] == '*') {
                        val packed = scanBlockComment(src, p + 2, end)
                        tokKind = SqlTokenKind.BLOCK_COMMENT
                        tokEnd = (packed ushr 32).toInt()
                        tokExtra = packed.toInt()
                        if ((tokExtra and SqlTokenKind.FLAG_UNTERMINATED) != 0 && end < src.length) {
                            tokExtra = tokExtra and SqlTokenKind.FLAG_UNTERMINATED.inv() or SqlTokenKind.FLAG_MULTILINE
                            ctx = CTX_BLOCK_COMMENT
                        }
                    } else {
                        tokKind = SqlTokenKind.SLASH; tokEnd = p + 1
                    }
                }

                R_CONT_BLOCK_COMMENT -> {
                    val packed = scanBlockComment(src, p, end)
                    tokKind = SqlTokenKind.BLOCK_COMMENT
                    tokEnd = (packed ushr 32).toInt()
                    tokExtra = packed.toInt() or SqlTokenKind.FLAG_MULTILINE
                    if ((tokExtra and SqlTokenKind.FLAG_UNTERMINATED) == 0) {
                        ctx = CTX_NORMAL
                    } else if (end < src.length) {
                        tokExtra = tokExtra and SqlTokenKind.FLAG_UNTERMINATED.inv()
                    }
                }

                R_MINUS -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '-' -> {
                            var q = p + 2
                            while (q < end && src[q] != '\n' && src[q] != '\r') q++
                            tokKind = SqlTokenKind.LINE_COMMENT; tokEnd = q
                        }
                        '>' -> if (p + 2 < end && src[p + 2] == '>') {
                            tokKind = SqlTokenKind.JSON_TEXT; tokEnd = p + 3
                        } else {
                            tokKind = SqlTokenKind.JSON_ARROW; tokEnd = p + 2
                        }
                        else -> { tokKind = SqlTokenKind.MINUS; tokEnd = p + 1 }
                    }
                }

                R_PLUS -> { tokKind = SqlTokenKind.PLUS; tokEnd = p + 1 }
                R_STAR -> { tokKind = SqlTokenKind.STAR; tokEnd = p + 1 }
                R_PERCENT -> { tokKind = SqlTokenKind.PERCENT; tokEnd = p + 1 }
                R_PIPE -> {
                    if (p + 1 < end && src[p + 1] == '|') {
                        tokKind = SqlTokenKind.CONCAT; tokEnd = p + 2
                    } else {
                        tokKind = SqlTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                R_COLON -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when {
                        n1 == ':' -> { tokKind = SqlTokenKind.TYPECAST; tokEnd = p + 2 }
                        n1 == '=' -> { tokKind = SqlTokenKind.ASSIGN; tokEnd = p + 2 }
                        n1.code < 128 && (clsTbl[n1.code].toInt() and SQL_MASK_IDENT_START) != 0 -> {
                            var q = p + 2
                            while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and SQL_MASK_IDENT_PART) != 0) q++
                            tokKind = SqlTokenKind.PARAMETER; tokEnd = q
                        }
                        else -> { tokKind = SqlTokenKind.INVALID; tokEnd = p + 1 }
                    }
                }

                R_AT -> {
                    if (p + 1 < end && src[p + 1].code < 128 && (clsTbl[src[p + 1].code].toInt() and SQL_MASK_IDENT_START) != 0) {
                        var q = p + 2
                        while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and SQL_MASK_IDENT_PART) != 0) q++
                        tokKind = SqlTokenKind.PARAMETER; tokEnd = q
                    } else {
                        tokKind = SqlTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                R_QUESTION -> { tokKind = SqlTokenKind.PARAMETER; tokEnd = p + 1 }
                R_EQ -> { tokKind = SqlTokenKind.EQ; tokEnd = p + 1 }
                R_BANG -> {
                    if (p + 1 < end && src[p + 1] == '=') {
                        tokKind = SqlTokenKind.NEQ; tokEnd = p + 2
                    } else {
                        tokKind = SqlTokenKind.INVALID; tokEnd = p + 1
                    }
                }
                R_LT -> {
                    val n1 = if (p + 1 < end) src[p + 1] else '\u0000'
                    when (n1) {
                        '>' -> { tokKind = SqlTokenKind.NEQ; tokEnd = p + 2 }
                        '=' -> { tokKind = SqlTokenKind.LTE; tokEnd = p + 2 }
                        else -> { tokKind = SqlTokenKind.LT; tokEnd = p + 1 }
                    }
                }
                R_GT -> {
                    val eq = p + 1 < end && src[p + 1] == '='
                    tokKind = if (eq) SqlTokenKind.GTE else SqlTokenKind.GT
                    tokEnd = if (eq) p + 2 else p + 1
                }
                R_DOT -> {
                    if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = SqlTokenKind.NUMBER_LITERAL; tokEnd = scanNumberEnd(src, p, end, clsTbl)
                    } else {
                        tokKind = SqlTokenKind.DOT; tokEnd = p + 1
                    }
                }
                R_LPAREN -> { tokKind = SqlTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = SqlTokenKind.RPAREN; tokEnd = p + 1 }
                R_RBRACK -> { tokKind = SqlTokenKind.RBRACK; tokEnd = p + 1 }
                R_COMMA -> { tokKind = SqlTokenKind.COMMA; tokEnd = p + 1 }
                R_SEMI -> { tokKind = SqlTokenKind.SEMI; tokEnd = p + 1 }

                R_NON_ASCII -> {
                    if (src[p].isLetter()) {
                        tokKind = SqlTokenKind.IDENTIFIER
                        tokEnd = scanNonAsciiIdentTail(src, p + 1, end, clsTbl)
                    } else {
                        tokKind = SqlTokenKind.INVALID; tokEnd = p + 1
                    }
                }

                else -> { tokKind = SqlTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count >= cap) {
                tokenCount = count
                growOutArrays(1)
                cap = rawCap; kinds = rawKinds; starts = rawStarts; ends = rawEnds; flags = rawFlags
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = tokExtra
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        rawKinds = kinds; rawStarts = starts; rawEnds = ends; rawFlags = flags
        tokenCount = count
        val outMode = when (ctx) {
            CTX_BLOCK_COMMENT -> MODE_BLOCK_COMMENT
            CTX_DOLLAR_STRING -> MODE_DOLLAR_STRING
            else -> MODE_NORMAL
        }
        val hash = (dollarDelim?.hashCode() ?: outMode).toLong()
        return AstLineLexState(lineIndex = lineIndex, modeStackHash = hash, primaryMode = outMode, delimiter = dollarDelim)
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

    private fun scanSingleQuotedString(src: String, scanFrom: Int, end: Int, allowBackslash: Boolean): Long {
        var p = scanFrom
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == '\n' || ch == '\r') multiline = true
            if (allowBackslash && ch == '\\' && p < end) { p++; continue }
            if (ch == '\'') {
                if (p < end && src[p] == '\'') p++ else { closed = true; break }
            }
        }
        var flags = if (multiline) SqlTokenKind.FLAG_MULTILINE else 0
        if (!closed) flags = flags or SqlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanDoubleEscapeIdent(src: String, scanFrom: Int, end: Int, quote: Char): Long {
        var p = scanFrom
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == quote) {
                if (p < end && src[p] == quote) p++ else { closed = true; break }
            }
        }
        val flags = if (closed) 0 else SqlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun tryParseDollarTag(src: String, start: Int, end: Int, clsTbl: ByteArray): String? {
        if (start + 1 >= end) return null
        if (src[start + 1] == '$') return "$$"
        val c1 = src[start + 1].code
        if (c1 >= 128 || (clsTbl[c1].toInt() and SQL_MASK_IDENT_START) == 0) return null
        var p = start + 2
        while (p < end) {
            val ch = src[p].code
            if (ch >= 128 || (clsTbl[ch].toInt() and SQL_MASK_IDENT_PART) == 0) break
            p++
        }
        return if (p < end && src[p] == '$') src.substring(start, p + 1) else null
    }

    private fun scanDollarString(src: String, scanFrom: Int, end: Int, delim: String): Long {
        var p = scanFrom
        val dLen = delim.length
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '$' && p + dLen <= end && src.regionMatches(p, delim, 0, dLen)) {
                p += dLen
                closed = true
                break
            }
            p++
        }
        var flags = if (multiline) SqlTokenKind.FLAG_MULTILINE else 0
        if (!closed) flags = flags or SqlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanBlockComment(src: String, scanFrom: Int, end: Int): Long {
        var p = scanFrom
        var multiline = false
        var closed = false
        while (p < end) {
            val ch = src[p++]
            if (ch == '\n' || ch == '\r') multiline = true
            if (ch == '*' && p < end && src[p] == '/') { p++; closed = true; break }
        }
        var flags = if (multiline) SqlTokenKind.FLAG_MULTILINE else 0
        if (!closed) flags = flags or SqlTokenKind.FLAG_UNTERMINATED
        return (p.toLong() shl 32) or (flags.toLong() and 0xFFFFFFFFL)
    }

    private fun scanNonAsciiIdentTail(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var q = start
        while (q < end) {
            val ch = src[q]
            val code = ch.code
            if (code < 128) {
                if ((clsTbl[code].toInt() and SQL_MASK_IDENT_PART) != 0) q++ else break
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
            while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and SQL_MASK_HEX) != 0) p++
            return p
        }
        while (p < end && src[p] in '0'..'9') p++
        if (p < end && src[p] == '.') {
            p++
            while (p < end && src[p] in '0'..'9') p++
        }
        if (p < end && (src[p] == 'e' || src[p] == 'E')) {
            p++
            if (p < end && (src[p] == '+' || src[p] == '-')) p++
            while (p < end && src[p] in '0'..'9') p++
        }
        return p
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_DOLLAR_STRING: Int = 2

        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}
