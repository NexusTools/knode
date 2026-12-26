package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument

private const val SH_MASK_WS: Int = 1
private const val SH_MASK_IDENT_START: Int = 2
private const val SH_MASK_IDENT_PART: Int = 4
private const val SH_MASK_DELIM: Int = 8
private const val SH_MASK_DIGIT: Int = 16

private val SHELL_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(SH_MASK_WS, " \t")
    .add(SH_MASK_IDENT_START or SH_MASK_IDENT_PART, 'a'..'z')
    .add(SH_MASK_IDENT_START or SH_MASK_IDENT_PART, 'A'..'Z')
    .add(SH_MASK_IDENT_START or SH_MASK_IDENT_PART, "_")
    .add(SH_MASK_IDENT_PART or SH_MASK_DIGIT, '0'..'9')
    .add(SH_MASK_DELIM, " \t\n\r|&;<>(){}\"'`\$")
    .build()

private fun addShellKeywords(builder: KeywordDfaBuilder) {
    val control = arrayOf(
        "if", "then", "elif", "else", "fi",
        "case", "esac", "for", "while", "until", "select", "do", "done",
        "elseif", "switch", "foreach", "try", "catch", "finally",
        "break", "continue", "return", "exit"
    )
    for (kw in control) builder.add(kw, ShellTokenKind.CONTROL_KEYWORD)

    val kws = arrayOf(
        "function", "in", "export", "readonly", "local", "declare", "typeset",
        "source", "param", "filter", "begin", "process", "end"
    )
    for (kw in kws) builder.add(kw, ShellTokenKind.KEYWORD)
}

private val POSIX_KW_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = false).apply {
    addShellKeywords(this)
}.build()

private val PS_KW_DFA: KeywordDfa = KeywordDfaBuilder(caseInsensitive = true).apply {
    addShellKeywords(this)
}.build()

private const val CTX_NORMAL: Int = 0
private const val CTX_HEREDOC: Int = 1
private const val CTX_PS_BLOCK_COMMENT: Int = 2
private const val CTX_DOUBLE_QUOTE: Int = 3
private const val CTX_SINGLE_QUOTE: Int = 4

// Contiguous dense route IDs 0..20 -> JVM tableswitch
private const val R_WS: Int = 0
private const val R_NL: Int = 1
private const val R_BSLASH: Int = 2
private const val R_HASH: Int = 3
private const val R_PIPE: Int = 4
private const val R_AMP: Int = 5
private const val R_SEMI: Int = 6
private const val R_LT: Int = 7
private const val R_GT: Int = 8
private const val R_LPAREN: Int = 9
private const val R_RPAREN: Int = 10
private const val R_LBRACE: Int = 11
private const val R_RBRACE: Int = 12
private const val R_LBRACKET: Int = 13
private const val R_RBRACKET: Int = 14
private const val R_DQUOTE: Int = 15
private const val R_SQUOTE: Int = 16
private const val R_BACKTICK: Int = 17
private const val R_DOLLAR: Int = 18
private const val R_WORD: Int = 19
private const val R_CONT: Int = 20

private val SHELL_ROUTES: LexRouteTable = LexRouteTableBuilder(5)
    .context(CTX_NORMAL) {
        default(R_WORD)
        nonLatin1(R_WORD)
        route(" \t", R_WS)
        route("\n\r", R_NL)
        route('\\', R_BSLASH)
        route('#', R_HASH)
        route('|', R_PIPE)
        route('&', R_AMP)
        route(';', R_SEMI)
        route('<', R_LT)
        route('>', R_GT)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route('"', R_DQUOTE)
        route('\'', R_SQUOTE)
        route('`', R_BACKTICK)
        route('$', R_DOLLAR)
    }
    .context(CTX_HEREDOC) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_PS_BLOCK_COMMENT) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_DOUBLE_QUOTE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_SINGLE_QUOTE) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class ShellLexer(
    private val text: String,
    private val dialect: ShellDialect,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private var pendingHeredocDelim: String? = null
    private var activeHeredocDelim: String? = null
    private var heredocStripTabs: Boolean = false

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        val c = outCount
        outKinds[c] = ShellTokenKind.EOF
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
    ): AstLineLexResult {
        val span = endOffset - startOffset
        val cap = ((span ushr 1) + 16).coerceAtLeast(16)
        val endState = tokenizeRangeInto(startOffset, endOffset, initialState, lineIndex, cap)
        val c = outCount
        outKinds[c] = ShellTokenKind.EOF
        outStarts[c] = endOffset
        outEnds[c] = endOffset
        outFlags[c] = 0
        val buf = TokenBuffer.wrapRawArrays(outKinds, outStarts, outEnds, outFlags, c)
        return AstLineLexResult(buf, endState)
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
        val clsTbl = SHELL_CHAR_CLASSES.raw()
        val routes = SHELL_ROUTES.raw()
        val fallback = SHELL_ROUTES.rawNonLatin1()
        val dfa = if (dialect.isPowerShell) PS_KW_DFA else POSIX_KW_DFA
        val dfaCls = dfa.rawCharClass()
        val dfaTrans = dfa.rawTrans()
        val dfaAccept = dfa.rawAccept()
        val dfaClasses = dfa.classCount
        val isPs = dialect.isPowerShell

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        var p = startOffset
        var budgetOps = 0
        pendingHeredocDelim = null
        activeHeredocDelim = null
        heredocStripTabs = false
        var ctx = CTX_NORMAL
        if (initialState != null) {
            heredocStripTabs = (initialState.modeStackHash and 1L) != 0L
            when (initialState.primaryMode) {
                MODE_HEREDOC -> {
                    activeHeredocDelim = initialState.delimiter
                    ctx = CTX_HEREDOC
                }
                MODE_PS_BLOCK_COMMENT -> ctx = CTX_PS_BLOCK_COMMENT
                MODE_DOUBLE_QUOTE -> ctx = CTX_DOUBLE_QUOTE
                MODE_SINGLE_QUOTE -> ctx = CTX_SINGLE_QUOTE
            }
        }

        while (p < end) {
            val tokStart = p
            val c = src[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else fallback[ctx].toInt()
            var tokKind: Int
            var tokEnd: Int
            var tokFlags = 0

            when (route) {
                R_WS -> {
                    var q = p + 1
                    while (q < end && (src[q] == ' ' || src[q] == '\t')) q++
                    p = q
                    continue
                }

                R_NL -> {
                    tokKind = ShellTokenKind.NEWLINE
                    tokEnd = if (c == '\r'.code && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
                    if (pendingHeredocDelim != null) {
                        activeHeredocDelim = pendingHeredocDelim
                        pendingHeredocDelim = null
                        ctx = CTX_HEREDOC
                    }
                }

                R_BSLASH -> {
                    if (p + 1 < end && (src[p + 1] == '\n' || src[p + 1] == '\r')) {
                        p += if (src[p + 1] == '\r' && p + 2 < end && src[p + 2] == '\n') 3 else 2
                        continue
                    }
                    val packed = scanWordSlow(src, p, end, clsTbl, dfaCls, dfaTrans, dfaAccept, dfaClasses)
                    tokKind = packed.toInt() and 0xFF
                    tokEnd = (packed ushr 32).toInt()
                }

                R_HASH -> {
                    var q = p + 1
                    while (q < end && src[q] != '\n' && src[q] != '\r') q++
                    tokKind = ShellTokenKind.COMMENT
                    tokEnd = q
                }

                R_PIPE -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '|') { tokKind = ShellTokenKind.OR_IF; tokEnd = p + 2 }
                    else if (n == '&') { tokKind = ShellTokenKind.PIPE; tokEnd = p + 2 }
                    else { tokKind = ShellTokenKind.PIPE; tokEnd = p + 1 }
                }

                R_AMP -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '&') { tokKind = ShellTokenKind.AND_IF; tokEnd = p + 2 }
                    else if (n == '>') {
                        val adv = if (p + 2 < end && src[p + 2] == '>') p + 3 else p + 2
                        tokKind = ShellTokenKind.REDIRECT; tokEnd = adv
                    } else { tokKind = ShellTokenKind.AMP; tokEnd = p + 1 }
                }

                R_SEMI -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == ';') {
                        val adv = if (p + 2 < end && src[p + 2] == '&') p + 3 else p + 2
                        tokKind = ShellTokenKind.DOUBLE_SEMI; tokEnd = adv
                    } else if (n == '&') {
                        tokKind = ShellTokenKind.DOUBLE_SEMI; tokEnd = p + 2
                    } else { tokKind = ShellTokenKind.SEMI; tokEnd = p + 1 }
                }

                R_LT -> {
                    val packed = scanLtSlow(src, p, end, clsTbl, isPs)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                    if ((packed.toInt() and CONT_PS_COMMENT_BIT) != 0) ctx = CTX_PS_BLOCK_COMMENT
                }

                R_GT -> {
                    tokKind = ShellTokenKind.REDIRECT
                    tokEnd = scanRedirectEnd(src, p, end)
                }

                R_LPAREN -> { tokKind = ShellTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = ShellTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACE -> { tokKind = ShellTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = ShellTokenKind.RBRACE; tokEnd = p + 1 }

                R_LBRACKET -> {
                    if (p + 1 < end && src[p + 1] == '[') { tokKind = ShellTokenKind.DOUBLE_LBRACKET; tokEnd = p + 2 }
                    else { tokKind = ShellTokenKind.LBRACKET; tokEnd = p + 1 }
                }

                R_RBRACKET -> {
                    if (p + 1 < end && src[p + 1] == ']') { tokKind = ShellTokenKind.DOUBLE_RBRACKET; tokEnd = p + 2 }
                    else { tokKind = ShellTokenKind.RBRACKET; tokEnd = p + 1 }
                }

                R_DQUOTE -> {
                    val packed = scanDoubleQuotedSlow(src, p + 1, end, isPs)
                    tokKind = ShellTokenKind.STRING_DOUBLE
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = (low ushr 8) and 0xFFFF
                    if ((low and CONT_STAY_BIT) != 0) ctx = CTX_DOUBLE_QUOTE
                }

                R_SQUOTE -> {
                    val packed = scanSingleQuotedSlow(src, p + 1, end, isPs)
                    tokKind = ShellTokenKind.STRING_SINGLE
                    tokEnd = (packed ushr 32).toInt()
                    val low = packed.toInt()
                    tokFlags = (low ushr 8) and 0xFFFF
                    if ((low and CONT_STAY_BIT) != 0) ctx = CTX_SINGLE_QUOTE
                }

                R_BACKTICK -> {
                    if (isPs) {
                        tokKind = ShellTokenKind.WORD; tokEnd = p + 1
                    } else {
                        val packed = scanBacktickSlow(src, p, end)
                        tokKind = ShellTokenKind.BACKTICK_SUBST
                        tokEnd = (packed ushr 32).toInt()
                        tokFlags = packed.toInt()
                    }
                }

                R_DOLLAR -> {
                    val packed = scanDollarSlow(src, p, end, clsTbl, isPs)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                    val contMode = (packed.toInt() ushr 24) and 0xFF
                    if (contMode == 1) ctx = CTX_DOUBLE_QUOTE
                    else if (contMode == 2) ctx = CTX_SINGLE_QUOTE
                }

                R_WORD -> {
                    val packed = scanWordOrPsSlow(src, p, end, clsTbl, dfaCls, dfaTrans, dfaAccept, dfaClasses, isPs)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                }

                R_CONT -> {
                    val packed = handleContSlow(src, p, end, ctx, isPs)
                    tokKind = packed.toInt() and 0xFF
                    tokFlags = (packed.toInt() ushr 8) and 0xFFFF
                    tokEnd = (packed ushr 32).toInt()
                    if ((packed.toInt() and CONT_STAY_BIT) == 0) ctx = CTX_NORMAL
                }

                else -> { tokKind = ShellTokenKind.INVALID; tokEnd = p + 1 }
            }

            // Single shared emit site
            if (count + 1 >= cap) {
                outCount = count
                growOutArrays(2)
                cap = outCap; kinds = outKinds; starts = outStarts; ends = outEnds; flags = outFlags
            }
            kinds[count] = tokKind
            starts[count] = tokStart
            ends[count] = tokEnd
            flags[count] = tokFlags
            count++
            p = tokEnd
            if (check != null && ((++budgetOps and 0xFF) == 0)) check.invoke()
        }

        outCount = count
        val finalMode = when (ctx) {
            CTX_HEREDOC -> MODE_HEREDOC
            CTX_PS_BLOCK_COMMENT -> MODE_PS_BLOCK_COMMENT
            CTX_DOUBLE_QUOTE -> MODE_DOUBLE_QUOTE
            CTX_SINGLE_QUOTE -> MODE_SINGLE_QUOTE
            else -> if (pendingHeredocDelim != null) MODE_HEREDOC else MODE_NORMAL
        }
        val finalDelim = activeHeredocDelim ?: pendingHeredocDelim
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = if (heredocStripTabs) 1L else 0L,
            primaryMode = finalMode,
            delimiter = finalDelim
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

    private fun handleContSlow(src: String, start: Int, end: Int, ctx: Int, isPs: Boolean): Long {
        if (ctx == CTX_PS_BLOCK_COMMENT) {
            var p = start
            while (p < end) {
                if (src[p] == '#' && p + 1 < end && src[p + 1] == '>') {
                    val fl = ShellTokenKind.FLAG_BLOCK_COMMENT shl 8
                    return ((p + 2).toLong() shl 32) or (ShellTokenKind.COMMENT or fl).toLong()
                }
                p++
            }
            val fl = (ShellTokenKind.FLAG_BLOCK_COMMENT or ShellTokenKind.FLAG_UNTERMINATED) shl 8
            return (p.toLong() shl 32) or (ShellTokenKind.COMMENT or fl or CONT_STAY_BIT).toLong()
        }
        if (ctx == CTX_DOUBLE_QUOTE) return scanDoubleQuotedSlow(src, start, end, isPs)
        if (ctx == CTX_SINGLE_QUOTE) return scanSingleQuotedSlow(src, start, end, isPs)

        // CTX_HEREDOC
        var p = start
        if (p < end && (src[p] == '\n' || src[p] == '\r')) {
            val nlEnd = if (src[p] == '\r' && p + 1 < end && src[p + 1] == '\n') p + 2 else p + 1
            return (nlEnd.toLong() shl 32) or (ShellTokenKind.NEWLINE or CONT_STAY_BIT).toLong()
        }
        while (p < end && src[p] != '\n' && src[p] != '\r') p++
        val delim = activeHeredocDelim ?: ""
        val matchStart = if (heredocStripTabs) {
            var t = start
            while (t < p && src[t] == '\t') t++
            t
        } else start
        val isMatch = delim.length == p - matchStart && src.regionMatches(matchStart, delim, 0, delim.length)
        return if (isMatch) {
            activeHeredocDelim = null
            heredocStripTabs = false
            (p.toLong() shl 32) or ShellTokenKind.HEREDOC_END.toLong()
        } else {
            (p.toLong() shl 32) or (ShellTokenKind.HEREDOC_BODY or CONT_STAY_BIT).toLong()
        }
    }

    private fun scanLtSlow(src: String, start: Int, end: Int, clsTbl: ByteArray, isPs: Boolean): Long {
        if (isPs && start + 1 < end && src[start + 1] == '#') {
            var p = start + 2
            while (p < end) {
                if (src[p] == '#' && p + 1 < end && src[p + 1] == '>') {
                    val fl = ShellTokenKind.FLAG_BLOCK_COMMENT shl 8
                    return ((p + 2).toLong() shl 32) or (ShellTokenKind.COMMENT or fl).toLong()
                }
                p++
            }
            val fl = (ShellTokenKind.FLAG_BLOCK_COMMENT or ShellTokenKind.FLAG_UNTERMINATED) shl 8
            return (p.toLong() shl 32) or (ShellTokenKind.COMMENT or fl or CONT_PS_COMMENT_BIT).toLong()
        }
        if (start + 2 < end && src[start + 1] == '<' && src[start + 2] == '<') {
            return ((start + 3).toLong() shl 32) or ShellTokenKind.REDIRECT.toLong()
        }
        if (start + 1 < end && src[start + 1] == '<') {
            var p = start + 2
            var strip = false
            if (p < end && src[p] == '-') { strip = true; p++ }
            while (p < end && (src[p] == ' ' || src[p] == '\t')) p++
            var quoted = false
            val delim: String
            if (p < end && (src[p] == '\'' || src[p] == '"')) {
                quoted = true
                val q = src[p++]
                val ds = p
                while (p < end && src[p] != q && src[p] != '\n' && src[p] != '\r') p++
                delim = src.substring(ds, p)
                if (p < end && src[p] == q) p++
            } else {
                val ds = p
                while (p < end) {
                    val ch = src[p].code
                    if (ch < 256 && (clsTbl[ch].toInt() and SH_MASK_DELIM) != 0) break
                    p++
                }
                delim = src.substring(ds, p)
            }
            var fl = 0
            if (strip) fl = fl or ShellTokenKind.FLAG_HEREDOC_STRIP_TABS
            if (quoted) fl = fl or ShellTokenKind.FLAG_HEREDOC_QUOTED
            if (delim.isNotEmpty()) {
                pendingHeredocDelim = delim
                heredocStripTabs = strip
            }
            return (p.toLong() shl 32) or (ShellTokenKind.HEREDOC_OP or (fl shl 8)).toLong()
        }
        return (scanRedirectEnd(src, start, end).toLong() shl 32) or ShellTokenKind.REDIRECT.toLong()
    }

    private fun scanRedirectEnd(src: String, start: Int, end: Int): Int {
        val op = src[start]
        var p = start + 1
        if (p < end) {
            val next = src[p]
            if ((op == '>' && (next == '>' || next == '|' || next == '&')) ||
                (op == '<' && (next == '>' || next == '&'))
            ) {
                p++
                if (next == '&') {
                    while (p < end && (src[p] in '0'..'9' || src[p] == '-')) p++
                }
            }
        }
        return p
    }

    private fun scanDoubleQuotedSlow(src: String, scanFrom: Int, end: Int, isPs: Boolean): Long {
        val esc = if (isPs) '`' else '\\'
        var p = scanFrom
        while (p < end) {
            val ch = src[p]
            if (ch == '"') return ((p + 1).toLong() shl 32) or ShellTokenKind.STRING_DOUBLE.toLong()
            if (ch == esc) { p += if (p + 1 < end) 2 else 1; continue }
            p++
        }
        val fl = ShellTokenKind.FLAG_UNTERMINATED shl 8
        return (p.toLong() shl 32) or (ShellTokenKind.STRING_DOUBLE or fl or CONT_STAY_BIT).toLong()
    }

    private fun scanSingleQuotedSlow(src: String, scanFrom: Int, end: Int, isPs: Boolean): Long {
        var p = scanFrom
        while (p < end) {
            if (src[p] == '\'') {
                if (isPs && p + 1 < end && src[p + 1] == '\'') { p += 2; continue }
                return ((p + 1).toLong() shl 32) or ShellTokenKind.STRING_SINGLE.toLong()
            }
            p++
        }
        val fl = ShellTokenKind.FLAG_UNTERMINATED shl 8
        return (p.toLong() shl 32) or (ShellTokenKind.STRING_SINGLE or fl or CONT_STAY_BIT).toLong()
    }

    private fun scanBacktickSlow(src: String, start: Int, end: Int): Long {
        var p = start + 1
        while (p < end) {
            val ch = src[p]
            if (ch == '`') return ((p + 1).toLong() shl 32)
            if (ch == '\\' && p + 1 < end) { p += 2; continue }
            p++
        }
        return (p.toLong() shl 32) or ShellTokenKind.FLAG_UNTERMINATED.toLong()
    }

    private fun scanDollarSlow(src: String, start: Int, end: Int, clsTbl: ByteArray, isPs: Boolean): Long {
        if (start + 1 >= end) return ((start + 1).toLong() shl 32) or ShellTokenKind.WORD.toLong()
        val ch = src[start + 1]
        if (ch == '(') return ((start + 2).toLong() shl 32) or ShellTokenKind.CMD_SUBST_START.toLong()
        if (ch == '{') {
            var p = start + 2
            var depth = 1
            while (p < end && depth > 0) {
                val c = src[p]
                if (c == '\\' && p + 1 < end) { p += 2; continue }
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    p++
                    if (depth == 0) return (p.toLong() shl 32) or ShellTokenKind.PARAM_EXPANSION.toLong()
                    continue
                }
                p++
            }
            val fl = ShellTokenKind.FLAG_UNTERMINATED shl 8
            return (p.toLong() shl 32) or (ShellTokenKind.PARAM_EXPANSION or fl).toLong()
        }
        if (ch == '\'') {
            val packed = scanSingleQuotedSlow(src, start + 2, end, isPs)
            val sEnd = (packed ushr 32).toInt()
            val low = packed.toInt()
            val cont = if ((low and CONT_STAY_BIT) != 0) (2 shl 24) else 0
            return (sEnd.toLong() shl 32) or (low and 0xFFFFFF or cont).toLong()
        }
        if (ch == '"') {
            val packed = scanDoubleQuotedSlow(src, start + 2, end, isPs)
            val sEnd = (packed ushr 32).toInt()
            val low = packed.toInt()
            val cont = if ((low and CONT_STAY_BIT) != 0) (1 shl 24) else 0
            return (sEnd.toLong() shl 32) or (low and 0xFFFFFF or cont).toLong()
        }
        if (ch == '@' || ch == '*' || ch == '#' || ch == '?' || ch == '-' || ch == '$' || ch == '!') {
            return ((start + 2).toLong() shl 32) or ShellTokenKind.VARIABLE.toLong()
        }
        if (ch in '0'..'9') {
            var p = start + 2
            if (isPs) while (p < end && src[p] in '0'..'9') p++
            return (p.toLong() shl 32) or ShellTokenKind.VARIABLE.toLong()
        }
        if (ch.code < 128 && (clsTbl[ch.code].toInt() and SH_MASK_IDENT_START) != 0) {
            var p = start + 2
            while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and SH_MASK_IDENT_PART) != 0) p++
            var fl = 0
            if (isPs && p < end && src[p] == ':') {
                val scope = src.substring(start + 1, p).lowercase()
                if (scope == "env" || scope == "script" || scope == "global" || scope == "local") {
                    if (scope == "env") fl = ShellTokenKind.FLAG_PS_ENV_VAR
                    p++
                    while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and SH_MASK_IDENT_PART) != 0) p++
                }
            }
            return (p.toLong() shl 32) or (ShellTokenKind.VARIABLE or (fl shl 8)).toLong()
        }
        return ((start + 1).toLong() shl 32) or ShellTokenKind.WORD.toLong()
    }

    private fun scanWordOrPsSlow(
        src: String,
        start: Int,
        end: Int,
        clsTbl: ByteArray,
        dfaCls: ByteArray,
        dfaTrans: ShortArray,
        dfaAccept: IntArray,
        dfaClasses: Int,
        isPs: Boolean
    ): Long {
        val c = src[start]
        if (isPs && c == '@' && start + 1 < end && (src[start + 1] == '"' || src[start + 1] == '\'')) {
            val quote = src[start + 1]
            var p = start + 2
            val kind = if (quote == '"') ShellTokenKind.STRING_DOUBLE else ShellTokenKind.STRING_SINGLE
            while (p < end) {
                if (src[p] == quote && p + 1 < end && src[p + 1] == '@') {
                    return ((p + 2).toLong() shl 32) or kind.toLong()
                }
                p++
            }
            val fl = ShellTokenKind.FLAG_UNTERMINATED shl 8
            return (p.toLong() shl 32) or (kind or fl).toLong()
        }
        if (c in '0'..'9') {
            var p = start
            while (p < end && src[p] in '0'..'9') p++
            if (p < end && (src[p] == '>' || src[p] == '<')) {
                return (scanRedirectEnd(src, p, end).toLong() shl 32) or ShellTokenKind.REDIRECT.toLong()
            }
        }
        return scanWordSlow(src, start, end, clsTbl, dfaCls, dfaTrans, dfaAccept, dfaClasses)
    }

    private fun scanWordSlow(
        src: String,
        start: Int,
        end: Int,
        clsTbl: ByteArray,
        dfaCls: ByteArray,
        dfaTrans: ShortArray,
        dfaAccept: IntArray,
        dfaClasses: Int
    ): Long {
        var p = start
        var st = KeywordDfa.START
        var allDigits = true
        var validIdentPrefix = true

        while (p < end) {
            val ch = src[p]
            val code = ch.code
            if (code < 128 && (clsTbl[code].toInt() and SH_MASK_DELIM) != 0) break
            if (ch == '=' && p > start && validIdentPrefix) {
                return ((p + 1).toLong() shl 32) or ShellTokenKind.ASSIGNMENT_WORD.toLong()
            }
            if (ch == '\\' && p + 1 < end) {
                st = KeywordDfa.DEAD
                allDigits = false
                validIdentPrefix = false
                p += 2
                continue
            }
            if (code < 128) {
                val m = clsTbl[code].toInt()
                if ((m and SH_MASK_DIGIT) == 0) allDigits = false
                val reqMask = if (p == start) SH_MASK_IDENT_START else SH_MASK_IDENT_PART
                if ((m and reqMask) == 0) validIdentPrefix = false
                if (st != KeywordDfa.DEAD) {
                    st = dfaTrans[st * dfaClasses + (dfaCls[code].toInt() and 0xFF)].toInt()
                }
            } else {
                st = KeywordDfa.DEAD
                allDigits = false
                validIdentPrefix = false
            }
            p++
        }
        if (p == start) {
            return ((start + 1).toLong() shl 32) or ShellTokenKind.INVALID.toLong()
        }
        val kind = if (allDigits) {
            ShellTokenKind.NUMBER
        } else {
            val acc = dfaAccept[st]
            if (acc >= 0) acc else ShellTokenKind.WORD
        }
        return (p.toLong() shl 32) or kind.toLong()
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_HEREDOC: Int = 1
        const val MODE_PS_BLOCK_COMMENT: Int = 2
        const val MODE_DOUBLE_QUOTE: Int = 3
        const val MODE_SINGLE_QUOTE: Int = 4

        private const val CONT_STAY_BIT: Int = 1 shl 24
        private const val CONT_PS_COMMENT_BIT: Int = 1 shl 25

        fun tokenize(doc: SourceDocument, dialect: ShellDialect, options: AstParseOptions): TokenBuffer =
            ShellLexer(doc.text, dialect, options.budgetCheck).tokenizeAll()

        fun tokenizeLineRange(
            doc: SourceDocument,
            startLine: Int,
            endLine: Int,
            initialState: AstLineLexState?,
            dialect: ShellDialect = ShellDialect.resolve(doc, AstParseOptions())
        ): AstLineLexResult {
            val clampedStart = startLine.coerceIn(0, doc.lineCount - 1)
            val clampedEnd = endLine.coerceIn(clampedStart, doc.lineCount - 1)
            val startOffset = doc.lineRange(clampedStart).start
            val endOffset = doc.lineRange(clampedEnd).end
            return ShellLexer(doc.text, dialect, null).tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
