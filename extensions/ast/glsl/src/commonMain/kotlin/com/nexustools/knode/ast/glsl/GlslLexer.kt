package com.nexustools.knode.ast.glsl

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

private const val G_MASK_WS: Int = 1
private const val G_MASK_IDENT_START: Int = 2
private const val G_MASK_IDENT_PART: Int = 4
private const val G_MASK_HEX: Int = 8
private const val G_MASK_NUM_EXTRA: Int = 16

private val GLSL_CHAR_CLASSES: LexCharClassTable = LexCharClassTable.Builder()
    .add(G_MASK_WS, " \t\u000B\u000C\n\r")
    .add(G_MASK_IDENT_START or G_MASK_IDENT_PART, 'a'..'z')
    .add(G_MASK_IDENT_START or G_MASK_IDENT_PART, 'A'..'Z')
    .add(G_MASK_IDENT_START or G_MASK_IDENT_PART, "_")
    .add(G_MASK_IDENT_PART or G_MASK_HEX, '0'..'9')
    .add(G_MASK_HEX, 'a'..'f')
    .add(G_MASK_HEX, 'A'..'F')
    .add(G_MASK_NUM_EXTRA, ".eExXuUiIfFhHlL")
    .build()

private val GLSL_KW_DFA: KeywordDfa = KeywordDfaBuilder().apply {
    val control = arrayOf(
        "if", "else", "for", "while", "do", "switch", "case", "default",
        "break", "continue", "return", "discard", "loop", "continuing", "fallthrough"
    )
    for (k in control) add(k, GlslTokenKind.CONTROL_KEYWORD)

    val kws = arrayOf(
        "struct", "fn", "var", "let", "const", "override", "alias", "enable", "diagnostic",
        "layout", "true", "false"
    )
    for (k in kws) add(k, GlslTokenKind.KEYWORD)

    val quals = arrayOf(
        "uniform", "buffer", "in", "out", "inout", "varying", "attribute", "shared",
        "centroid", "flat", "smooth", "noperspective", "coherent", "volatile",
        "restrict", "readonly", "writeonly", "highp", "mediump", "lowp",
        "precision", "invariant", "precise", "patch", "sample", "subroutine",
        "private", "workgroup", "storage", "function", "read", "write", "read_write",
        "push_constant"
    )
    for (k in quals) add(k, GlslTokenKind.QUALIFIER)

    val types = arrayOf(
        "void", "bool", "int", "uint", "float", "double",
        "i32", "u32", "f32", "f16", "atomic", "ptr", "array",
        "vec2", "vec3", "vec4",
        "ivec2", "ivec3", "ivec4",
        "uvec2", "uvec3", "uvec4",
        "bvec2", "bvec3", "bvec4",
        "dvec2", "dvec3", "dvec4",
        "vec2f", "vec3f", "vec4f", "vec2i", "vec3i", "vec4i", "vec2u", "vec3u", "vec4u",
        "mat2", "mat3", "mat4",
        "mat2x2", "mat2x3", "mat2x4",
        "mat3x2", "mat3x3", "mat3x4",
        "mat4x2", "mat4x3", "mat4x4",
        "mat2x2f", "mat3x3f", "mat4x4f",
        "sampler", "sampler_comparison",
        "sampler1D", "sampler2D", "sampler3D", "samplerCube",
        "sampler2DArray", "sampler2DShadow", "samplerCubeShadow",
        "isampler2D", "usampler2D", "image2D", "iimage2D", "uimage2D",
        "texture2D", "textureCube", "subpassInput",
        "texture_1d", "texture_2d", "texture_3d", "texture_cube", "texture_storage_2d", "texture_depth_2d"
    )
    for (k in types) add(k, GlslTokenKind.TYPE)
}.build()

private const val CTX_NORMAL: Int = 0
private const val CTX_BLOCK_COMMENT: Int = 1
private const val CTX_PREPROC_CONT: Int = 2

// Contiguous dense route IDs 0..22 -> JVM tableswitch
private const val R_WS: Int = 0
private const val R_HASH: Int = 1
private const val R_AT: Int = 2
private const val R_SLASH: Int = 3
private const val R_DQUOTE: Int = 4
private const val R_LBRACE: Int = 5
private const val R_RBRACE: Int = 6
private const val R_LPAREN: Int = 7
private const val R_RPAREN: Int = 8
private const val R_LBRACKET: Int = 9
private const val R_RBRACKET: Int = 10
private const val R_COLON: Int = 11
private const val R_SEMI: Int = 12
private const val R_COMMA: Int = 13
private const val R_DOT: Int = 14
private const val R_LT: Int = 15
private const val R_GT: Int = 16
private const val R_MINUS: Int = 17
private const val R_OP: Int = 18
private const val R_DIGIT: Int = 19
private const val R_IDENT: Int = 20
private const val R_INVALID: Int = 21
private const val R_CONT: Int = 22

private val GLSL_ROUTES: LexRouteTable = LexRouteTableBuilder(3)
    .context(CTX_NORMAL) {
        default(R_INVALID)
        nonLatin1(R_INVALID)
        route(" \t\u000B\u000C\n\r", R_WS)
        route('#', R_HASH)
        route('@', R_AT)
        route('/', R_SLASH)
        route('"', R_DQUOTE)
        route('{', R_LBRACE)
        route('}', R_RBRACE)
        route('(', R_LPAREN)
        route(')', R_RPAREN)
        route('[', R_LBRACKET)
        route(']', R_RBRACKET)
        route(':', R_COLON)
        route(';', R_SEMI)
        route(',', R_COMMA)
        route('.', R_DOT)
        route('<', R_LT)
        route('>', R_GT)
        route('-', R_MINUS)
        route("+*%=!&|^~?", R_OP)
        route('0'..'9', R_DIGIT)
        route('a'..'z', R_IDENT)
        route('A'..'Z', R_IDENT)
        route('_', R_IDENT)
    }
    .context(CTX_BLOCK_COMMENT) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .context(CTX_PREPROC_CONT) {
        default(R_CONT)
        nonLatin1(R_CONT)
    }
    .build()

private val EMPTY_INT_ARRAY: IntArray = IntArray(0)

internal class GlslLexer(
    private val text: String,
    private val dialect: GlslDialect,
    private val budgetCheck: (() -> Unit)? = null
) {
    private var outKinds: IntArray = EMPTY_INT_ARRAY
    private var outStarts: IntArray = EMPTY_INT_ARRAY
    private var outEnds: IntArray = EMPTY_INT_ARRAY
    private var outFlags: IntArray = EMPTY_INT_ARRAY
    private var outCap: Int = 0
    private var outCount: Int = 0

    private var commentDepth: Int = 0

    fun tokenizeAll(): TokenBuffer {
        val len = text.length
        val cap = ((len ushr 1) + 16).coerceAtLeast(16)
        tokenizeRangeInto(0, len, null, 0, cap)
        val c = outCount
        outKinds[c] = GlslTokenKind.EOF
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
        outKinds[c] = GlslTokenKind.EOF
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
        val clsTbl = GLSL_CHAR_CLASSES.raw()
        val routes = GLSL_ROUTES.raw()
        val fallback = GLSL_ROUTES.rawNonLatin1()
        val dfaCls = GLSL_KW_DFA.rawCharClass()
        val dfaTrans = GLSL_KW_DFA.rawTrans()
        val dfaAccept = GLSL_KW_DFA.rawAccept()
        val dfaClasses = GLSL_KW_DFA.classCount
        val isWgsl = dialect.isWgsl

        var kinds = IntArray(initialCap)
        var starts = IntArray(initialCap)
        var ends = IntArray(initialCap)
        var flags = IntArray(initialCap)
        var cap = initialCap
        var count = 0
        outKinds = kinds; outStarts = starts; outEnds = ends; outFlags = flags; outCap = cap

        var p = startOffset
        var budgetOps = 0
        commentDepth = (initialState?.modeStackHash ?: 0L).toInt()
        var ctx = when (initialState?.primaryMode ?: MODE_NORMAL) {
            MODE_BLOCK_COMMENT -> CTX_BLOCK_COMMENT
            MODE_PREPROC_CONT -> CTX_PREPROC_CONT
            else -> CTX_NORMAL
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
                    while (q < end) {
                        val w = src[q].code
                        if (w >= 256 || (clsTbl[w].toInt() and G_MASK_WS) == 0) break
                        q++
                    }
                    if (check != null) {
                        budgetOps += (q - p)
                        if (budgetOps >= 256) { budgetOps = 0; check.invoke() }
                    }
                    p = q
                    continue
                }

                R_HASH -> {
                    if (isAtLogicalLineStart(src, p)) {
                        val packed = scanPreprocessorSlow(src, p + 1, end, p)
                        tokKind = GlslTokenKind.PREPROCESSOR
                        tokEnd = (packed ushr 32).toInt()
                        if (packed.toInt() != 0) ctx = CTX_PREPROC_CONT
                    } else {
                        tokKind = GlslTokenKind.OPERATOR
                        tokEnd = p + 1
                    }
                }

                R_AT -> {
                    var q = p + 1
                    while (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and G_MASK_IDENT_PART) != 0) q++
                    tokKind = GlslTokenKind.ATTRIBUTE
                    tokEnd = q
                }

                R_SLASH -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '/') {
                        var q = p + 2
                        while (q < end && src[q] != '\n' && src[q] != '\r') q++
                        tokKind = GlslTokenKind.LINE_COMMENT
                        tokEnd = q
                    } else if (n == '*') {
                        val packed = scanBlockCommentSlow(src, p + 2, end, 1, isWgsl)
                        tokKind = GlslTokenKind.BLOCK_COMMENT
                        tokEnd = (packed ushr 32).toInt()
                        if (packed.toInt() != 0) {
                            tokFlags = GlslTokenKind.FLAG_UNTERMINATED
                            ctx = CTX_BLOCK_COMMENT
                        }
                    } else {
                        tokKind = GlslTokenKind.OPERATOR
                        tokEnd = if (n == '=') p + 2 else p + 1
                    }
                }

                R_DQUOTE -> {
                    val packed = scanStringSlow(src, p, end)
                    tokKind = GlslTokenKind.STRING
                    tokEnd = (packed ushr 32).toInt()
                    tokFlags = packed.toInt()
                }

                R_LBRACE -> { tokKind = GlslTokenKind.LBRACE; tokEnd = p + 1 }
                R_RBRACE -> { tokKind = GlslTokenKind.RBRACE; tokEnd = p + 1 }
                R_LPAREN -> { tokKind = GlslTokenKind.LPAREN; tokEnd = p + 1 }
                R_RPAREN -> { tokKind = GlslTokenKind.RPAREN; tokEnd = p + 1 }
                R_LBRACKET -> { tokKind = GlslTokenKind.LBRACKET; tokEnd = p + 1 }
                R_RBRACKET -> { tokKind = GlslTokenKind.RBRACKET; tokEnd = p + 1 }
                R_COLON -> { tokKind = GlslTokenKind.COLON; tokEnd = p + 1 }
                R_SEMI -> { tokKind = GlslTokenKind.SEMI; tokEnd = p + 1 }
                R_COMMA -> { tokKind = GlslTokenKind.COMMA; tokEnd = p + 1 }

                R_DOT -> {
                    if (p + 1 < end && src[p + 1] in '0'..'9') {
                        tokKind = GlslTokenKind.NUMBER
                        tokEnd = scanNumberSlow(src, p, end, clsTbl)
                    } else {
                        tokKind = GlslTokenKind.DOT
                        tokEnd = p + 1
                    }
                }

                R_LT -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '<') {
                        tokKind = GlslTokenKind.OPERATOR
                        tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    } else if (n == '=') {
                        tokKind = GlslTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = GlslTokenKind.LANGLE; tokEnd = p + 1
                    }
                }

                R_GT -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '>') {
                        tokKind = GlslTokenKind.OPERATOR
                        tokEnd = if (p + 2 < end && src[p + 2] == '=') p + 3 else p + 2
                    } else if (n == '=') {
                        tokKind = GlslTokenKind.OPERATOR; tokEnd = p + 2
                    } else {
                        tokKind = GlslTokenKind.RANGLE; tokEnd = p + 1
                    }
                }

                R_MINUS -> {
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    if (n == '>') { tokKind = GlslTokenKind.ARROW; tokEnd = p + 2 }
                    else if (n == '-' || n == '=') { tokKind = GlslTokenKind.OPERATOR; tokEnd = p + 2 }
                    else { tokKind = GlslTokenKind.OPERATOR; tokEnd = p + 1 }
                }

                R_OP -> {
                    tokKind = GlslTokenKind.OPERATOR
                    val n = if (p + 1 < end) src[p + 1] else '\u0000'
                    tokEnd = if (n == '=' || (n.code == c && (c == '+'.code || c == '&'.code || c == '|'.code))) p + 2 else p + 1
                }

                R_DIGIT -> {
                    var q = p + 1
                    while (q < end && src[q] in '0'..'9') q++
                    tokKind = GlslTokenKind.NUMBER
                    if (q < end && src[q].code < 128 && (clsTbl[src[q].code].toInt() and G_MASK_NUM_EXTRA) != 0) {
                        tokEnd = scanNumberSlow(src, p, end, clsTbl)
                    } else {
                        tokEnd = q
                    }
                }

                R_IDENT -> {
                    var st = dfaTrans[KeywordDfa.START * dfaClasses + (dfaCls[c].toInt() and 0xFF)].toInt()
                    var q = p + 1
                    while (q < end) {
                        val ch = src[q].code
                        if (ch >= 128 || (clsTbl[ch].toInt() and G_MASK_IDENT_PART) == 0) break
                        st = dfaTrans[st * dfaClasses + (dfaCls[ch].toInt() and 0xFF)].toInt()
                        q++
                    }
                    val acc = dfaAccept[st]
                    tokKind = if (acc >= 0) acc else GlslTokenKind.IDENTIFIER
                    tokEnd = q
                }

                R_CONT -> {
                    if (ctx == CTX_BLOCK_COMMENT) {
                        val packed = scanBlockCommentSlow(src, p, end, commentDepth.coerceAtLeast(1), isWgsl)
                        tokKind = GlslTokenKind.BLOCK_COMMENT
                        tokEnd = (packed ushr 32).toInt()
                        if (packed.toInt() != 0) {
                            tokFlags = GlslTokenKind.FLAG_UNTERMINATED
                        } else {
                            ctx = CTX_NORMAL
                        }
                    } else {
                        val packed = scanPreprocessorSlow(src, p, end, p)
                        tokKind = GlslTokenKind.PREPROCESSOR
                        tokEnd = (packed ushr 32).toInt()
                        if (packed.toInt() == 0) ctx = CTX_NORMAL
                    }
                }

                else -> { tokKind = GlslTokenKind.INVALID; tokEnd = p + 1 }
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
        val endMode = when (ctx) {
            CTX_BLOCK_COMMENT -> MODE_BLOCK_COMMENT
            CTX_PREPROC_CONT -> MODE_PREPROC_CONT
            else -> MODE_NORMAL
        }
        return AstLineLexState(
            lineIndex = lineIndex,
            modeStackHash = commentDepth.toLong(),
            primaryMode = endMode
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

    private fun scanBlockCommentSlow(
        src: String,
        scanFrom: Int,
        end: Int,
        initialDepth: Int,
        allowNested: Boolean
    ): Long {
        var depth = initialDepth
        var p = scanFrom
        while (p < end) {
            val ch = src[p]
            if (allowNested && ch == '/' && p + 1 < end && src[p + 1] == '*') {
                depth++
                p += 2
                continue
            }
            if (ch == '*' && p + 1 < end && src[p + 1] == '/') {
                depth--
                p += 2
                if (depth == 0) {
                    commentDepth = 0
                    return (p.toLong() shl 32)
                }
                continue
            }
            p++
        }
        commentDepth = depth
        return (p.toLong() shl 32) or 1L
    }

    private fun scanPreprocessorSlow(src: String, scanFrom: Int, end: Int, lineStart: Int): Long {
        var p = scanFrom
        while (p < end) {
            val ch = src[p]
            if (ch == '\r' || ch == '\n') {
                var q = p - 1
                while (q >= lineStart && (src[q] == ' ' || src[q] == '\t')) q--
                if (q >= lineStart && src[q] == '\\') {
                    p += if (ch == '\r' && p + 1 < end && src[p + 1] == '\n') 2 else 1
                    if (p >= end) return (p.toLong() shl 32) or 1L
                    continue
                }
                break
            }
            p++
        }
        return (p.toLong() shl 32)
    }

    private fun scanStringSlow(src: String, start: Int, end: Int): Long {
        var p = start + 1
        while (p < end) {
            val ch = src[p]
            if (ch == '"') return ((p + 1).toLong() shl 32)
            if (ch == '\\' && p + 1 < end) { p += 2; continue }
            if (ch == '\n' || ch == '\r') return (p.toLong() shl 32) or GlslTokenKind.FLAG_UNTERMINATED.toLong()
            p++
        }
        return (p.toLong() shl 32) or GlslTokenKind.FLAG_UNTERMINATED.toLong()
    }

    private fun scanNumberSlow(src: String, start: Int, end: Int, clsTbl: ByteArray): Int {
        var p = start
        if (p + 1 < end && src[p] == '0' && (src[p + 1] == 'x' || src[p + 1] == 'X')) {
            p += 2
            while (p < end && src[p].code < 128 && (clsTbl[src[p].code].toInt() and G_MASK_HEX) != 0) p++
        } else {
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
        }
        if (p < end && (src[p] == 'u' || src[p] == 'U' || src[p] == 'i' ||
                src[p] == 'f' || src[p] == 'F' || src[p] == 'h')
        ) {
            p++
        } else if (p + 1 < end && src[p] == 'l' && src[p + 1] == 'f') {
            p += 2
        }
        return p
    }

    private fun isAtLogicalLineStart(src: String, offset: Int): Boolean {
        var p = offset - 1
        while (p >= 0 && (src[p] == ' ' || src[p] == '\t')) p--
        return p < 0 || src[p] == '\n' || src[p] == '\r'
    }

    companion object {
        const val MODE_NORMAL: Int = 0
        const val MODE_BLOCK_COMMENT: Int = 1
        const val MODE_PREPROC_CONT: Int = 2

        fun tokenize(doc: SourceDocument, dialect: GlslDialect, options: AstParseOptions): TokenBuffer =
            GlslLexer(doc.text, dialect, options.budgetCheck).tokenizeAll()

        fun tokenizeLineRange(
            doc: SourceDocument,
            startLine: Int,
            endLine: Int,
            initialState: AstLineLexState?,
            dialect: GlslDialect = GlslDialect.resolve(doc, AstParseOptions())
        ): AstLineLexResult {
            val clampedStart = startLine.coerceIn(0, doc.lineCount - 1)
            val clampedEnd = endLine.coerceIn(clampedStart, doc.lineCount - 1)
            val startOffset = doc.lineRange(clampedStart).start
            val endOffset = doc.lineRange(clampedEnd).end
            return GlslLexer(doc.text, dialect, null).tokenizeRange(startOffset, endOffset, clampedEnd, initialState)
        }
    }
}
