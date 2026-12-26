package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

internal class KotlinParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions,
    private val tokenKinds: IntArray,
    private val tokenStarts: IntArray,
    private val tokenEnds: IntArray,
    private val tokenFlags: IntArray,
    private val totalTokens: Int,
    private val hasComments: Boolean,
    private val errorIndices: IntArray?,
    private val errorCount: Int,
    private val commentFoldIndices: IntArray?,
    private val commentFoldCount: Int
) {
    constructor(
        doc: SourceDocument,
        tokens: TokenBuffer,
        options: AstParseOptions
    ) : this(
        doc = doc,
        tokens = tokens,
        options = options,
        tokenKinds = IntArray(tokens.size + 1) { if (it < tokens.size) tokens.kindAt(it) else KotlinTokenKind.EOF },
        tokenStarts = IntArray(tokens.size + 1) { if (it < tokens.size) tokens.startAt(it) else doc.length },
        tokenEnds = IntArray(tokens.size + 1) { if (it < tokens.size) tokens.endAt(it) else doc.length },
        tokenFlags = IntArray(tokens.size + 1) { if (it < tokens.size) tokens.flagsAt(it) else 0 },
        totalTokens = tokens.size,
        hasComments = true,
        errorIndices = null,
        errorCount = 0,
        commentFoldIndices = null,
        commentFoldCount = 0
    )

    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null
    private val hasBudget: Boolean = options.budgetCheck != null
    private val collectComments: Boolean = options.collectComments

    private var diagnostics: ArrayList<AstDiagnostic>? = null
    private val outlineSymbols = ArrayList<AstOutlineSymbol>((totalTokens / 8).coerceAtLeast(16))
    private var imports: ArrayList<AstImportRef>? = null
    private val exports = ArrayList<AstExportRef>((totalTokens / 8).coerceAtLeast(16))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 4).coerceAtLeast(16))

    private val initialFoldCap = (totalTokens / 8).coerceAtLeast(16)
    private var foldStarts = IntArray(initialFoldCap)
    private var foldEnds = IntArray(initialFoldCap)
    private var foldKinds = IntArray(initialFoldCap)
    private var foldNames = arrayOfNulls<String>(initialFoldCap)
    private var foldClassKinds = arrayOfNulls<String>(initialFoldCap)
    private var closeOrder = IntArray(initialFoldCap)
    private var foldCount: Int = 0
    private var closeCount: Int = 0

    private var fallbackCommentFoldIndices: IntArray? = null
    private var fallbackCommentFoldCount: Int = 0

    private var tokenCursor: Int = 0
    private var curKind: Int = KotlinTokenKind.EOF
    private var curFlags: Int = 0

    private var bracketStarts = IntArray(64)
    private var bracketEnds = IntArray(64)
    private var bracketChars = CharArray(64)
    private var bracketDepth: Int = 0
    private var ops: Int = 0

    fun parseRange(
        startTokenIdx: Int = 0,
        endTokenIdx: Int = totalTokens,
        rootStartOffset: Int = 0,
        rootEndOffset: Int = doc.length
    ): AstParseResult {
        tokenCursor = startTokenIdx
        syncCurrentToken(endTokenIdx)
        val rootCst = if (cst != null) cst.startNode(CST_PROGRAM, rootStartOffset) else -1
        val topNodes = ArrayList<KotlinAstNode>(((endTokenIdx - startTokenIdx) / 10).coerceAtLeast(16))

        emitLexDiagnostics(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            if (hasBudget) checkBudget()
            val prevCursor = tokenCursor
            if (curKind == KotlinTokenKind.SHEBANG) {
                advanceToken(endTokenIdx)
                continue
            }
            val node = parseTopLevelItem(endTokenIdx, outlineSymbols)
            if (node != null) topNodes.add(node)
            if (tokenCursor == prevCursor) {
                reportError(currentRange(), "KT_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "KT_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
        }

        if (rootCst >= 0 && cst != null) cst.finishNode(rootEndOffset)

        val resolvedFolds = resolveFoldingRanges()

        return AstParseResult(
            languageId = "kotlin",
            document = doc,
            program = AstProgram(doc, "kotlin", topNodes, TextRange.of(rootStartOffset, rootEndOffset)),
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics ?: emptyList(),
            structuralInfo = AstStructuralInfo(
                foldingRanges = resolvedFolds,
                bracketPairs = bracketPairs,
                outlineSymbols = outlineSymbols,
                imports = imports ?: emptyList(),
                exports = exports
            )
        )
    }

    private fun emitLexDiagnostics(startIdx: Int, endIdx: Int) {
        val errIdxArr = errorIndices
        if (errIdxArr != null) {
            val count = errorCount
            if (count == 0) return
            for (k in 0 until count) {
                val i = errIdxArr[k]
                if (i < startIdx || i >= endIdx) continue
                emitLexDiagnosticForToken(i)
            }
            return
        }
        var i = startIdx
        while (i < endIdx) {
            val kind = tokenKinds[i]
            val flags = tokenFlags[i]
            if ((flags and KotlinTokenKind.FLAG_UNTERMINATED) != 0 || kind == KotlinTokenKind.INVALID) {
                emitLexDiagnosticForToken(i)
            }
            if ((kind == KotlinTokenKind.COMMENT || kind == KotlinTokenKind.DOC_COMMENT) &&
                (flags and KotlinTokenKind.FLAG_MULTILINE) != 0
            ) {
                recordFallbackCommentFold(i)
            }
            i++
        }
    }

    private fun emitLexDiagnosticForToken(i: Int) {
        val kind = tokenKinds[i]
        val flags = tokenFlags[i]
        val range = TextRange.of(tokenStarts[i], tokenEnds[i])
        if ((flags and KotlinTokenKind.FLAG_UNTERMINATED) != 0) {
            val msg = if (kind == KotlinTokenKind.COMMENT || kind == KotlinTokenKind.DOC_COMMENT) {
                "Unterminated block comment"
            } else {
                "Unterminated string, character, or identifier literal"
            }
            reportError(range, "KT_UNTERMINATED_LITERAL", msg)
        } else if (kind == KotlinTokenKind.INVALID) {
            reportError(range, "KT_INVALID_TOKEN", "Unexpected character '${text.substring(tokenStarts[i], tokenEnds[i])}'")
        }
    }

    private fun recordFallbackCommentFold(tokIdx: Int) {
        var arr = fallbackCommentFoldIndices
        val c = fallbackCommentFoldCount
        if (arr == null) {
            arr = IntArray(16)
            fallbackCommentFoldIndices = arr
        } else if (c == arr.size) {
            arr = arr.copyOf(c shl 1)
            fallbackCommentFoldIndices = arr
        }
        arr[c] = tokIdx
        fallbackCommentFoldCount = c + 1
    }

    private fun openFold(startOffset: Int): Int {
        val slot = foldCount
        if (slot == foldStarts.size) {
            val newCap = slot shl 1
            foldStarts = foldStarts.copyOf(newCap)
            foldEnds = foldEnds.copyOf(newCap)
            foldKinds = foldKinds.copyOf(newCap)
            foldNames = foldNames.copyOf(newCap)
            foldClassKinds = foldClassKinds.copyOf(newCap)
            closeOrder = closeOrder.copyOf(newCap)
        }
        foldStarts[slot] = startOffset
        foldCount = slot + 1
        return slot
    }

    private fun closeFold(slot: Int, endOffset: Int, kindId: Int, name: String?, classKind: String? = null) {
        foldEnds[slot] = endOffset
        foldKinds[slot] = kindId
        foldNames[slot] = name
        foldClassKinds[slot] = classKind
        closeOrder[closeCount++] = slot
    }

    private fun resolveFoldingRanges(): List<AstFoldingRange> {
        val cIndices = if (errorIndices != null) commentFoldIndices else fallbackCommentFoldIndices
        val cCount = if (errorIndices != null) commentFoldCount else fallbackCommentFoldCount
        val aCount = foldCount
        if (aCount == 0 && cCount == 0) return emptyList()

        var maxEnd = 0
        for (i in 0 until aCount) {
            if (foldEnds[i] > maxEnd) maxEnd = foldEnds[i]
        }
        if (cIndices != null) {
            for (i in 0 until cCount) {
                val e = tokenEnds[cIndices[i]]
                if (e > maxEnd) maxEnd = e
            }
        }

        val src = text
        val limit = maxEnd.coerceAtMost(src.length)
        var lineCap = (limit ushr 4).coerceAtLeast(16)
        var lineStarts = IntArray(lineCap)
        var lineCount = 1
        lineStarts[0] = 0
        var p = 0
        while (p < limit) {
            val ch = src[p]
            if (ch <= '\r' && (ch == '\n' || ch == '\r')) {
                if (ch == '\r' && p + 1 < src.length && src[p + 1] == '\n') {
                    p += 2
                } else {
                    p += 1
                }
                if (lineCount == lineCap) {
                    lineCap = lineCap shl 1
                    lineStarts = lineStarts.copyOf(lineCap)
                }
                lineStarts[lineCount++] = p
            } else {
                p++
            }
        }
        if (lineCount == lineCap) {
            lineStarts = lineStarts.copyOf(lineCount + 1)
        }
        lineStarts[lineCount] = Int.MAX_VALUE

        val startLines = IntArray(aCount)
        var sLineIdx = 0
        var prevS = 0
        for (i in 0 until aCount) {
            val s = foldStarts[i]
            if (s < prevS) {
                sLineIdx = binarySearchLine(lineStarts, lineCount, s)
            } else {
                while (lineStarts[sLineIdx + 1] <= s) sLineIdx++
            }
            prevS = s
            startLines[i] = sLineIdx + 1
        }

        val endLines = IntArray(aCount)
        var eLineIdx = 0
        var prevE = 0
        for (j in 0 until closeCount) {
            val slot = closeOrder[j]
            val e = foldEnds[slot]
            if (e < prevE) {
                eLineIdx = binarySearchLine(lineStarts, lineCount, e)
            } else {
                while (lineStarts[eLineIdx + 1] <= e) eLineIdx++
            }
            prevE = e
            endLines[slot] = eLineIdx + 1
        }

        val out = ArrayList<AstFoldingRange>(aCount + cCount)
        if (cCount == 0 || cIndices == null) {
            for (i in 0 until aCount) {
                val sl = startLines[i]
                val el = endLines[i]
                if (el > sl) {
                    out.add(buildAstFoldingRange(foldStarts[i], foldEnds[i], sl, el, foldKinds[i], foldNames[i], foldClassKinds[i]))
                }
            }
            return out
        }

        var ci = 0
        var ai = 0
        var csLineIdx = 0
        var ceLineIdx = 0
        var cPrevS = 0
        var cPrevE = 0
        while (ai < aCount && ci < cCount) {
            val aStart = foldStarts[ai]
            val cTok = cIndices[ci]
            val cStart = tokenStarts[cTok]
            if (aStart <= cStart) {
                val sl = startLines[ai]
                val el = endLines[ai]
                if (el > sl) {
                    out.add(buildAstFoldingRange(aStart, foldEnds[ai], sl, el, foldKinds[ai], foldNames[ai], foldClassKinds[ai]))
                }
                ai++
            } else {
                val cEnd = tokenEnds[cTok]
                if (cStart < cPrevS) csLineIdx = binarySearchLine(lineStarts, lineCount, cStart)
                else while (lineStarts[csLineIdx + 1] <= cStart) csLineIdx++
                cPrevS = cStart
                if (cEnd < cPrevE) ceLineIdx = binarySearchLine(lineStarts, lineCount, cEnd)
                else while (lineStarts[ceLineIdx + 1] <= cEnd) ceLineIdx++
                cPrevE = cEnd
                val sl = csLineIdx + 1
                val el = ceLineIdx + 1
                if (el > sl) {
                    out.add(AstFoldingRange(TextRange.of(cStart, cEnd), sl, el, AstFoldingKind.COMMENT, "/* ... */"))
                }
                ci++
            }
        }
        while (ai < aCount) {
            val sl = startLines[ai]
            val el = endLines[ai]
            if (el > sl) {
                out.add(buildAstFoldingRange(foldStarts[ai], foldEnds[ai], sl, el, foldKinds[ai], foldNames[ai], foldClassKinds[ai]))
            }
            ai++
        }
        while (ci < cCount) {
            val cTok = cIndices[ci]
            val cStart = tokenStarts[cTok]
            val cEnd = tokenEnds[cTok]
            if (cStart < cPrevS) csLineIdx = binarySearchLine(lineStarts, lineCount, cStart)
            else while (lineStarts[csLineIdx + 1] <= cStart) csLineIdx++
            cPrevS = cStart
            if (cEnd < cPrevE) ceLineIdx = binarySearchLine(lineStarts, lineCount, cEnd)
            else while (lineStarts[ceLineIdx + 1] <= cEnd) ceLineIdx++
            cPrevE = cEnd
            val sl = csLineIdx + 1
            val el = ceLineIdx + 1
            if (el > sl) {
                out.add(AstFoldingRange(TextRange.of(cStart, cEnd), sl, el, AstFoldingKind.COMMENT, "/* ... */"))
            }
            ci++
        }
        return out
    }

    private fun buildAstFoldingRange(
        startOffset: Int,
        endOffset: Int,
        startLine: Int,
        endLine: Int,
        kindId: Int,
        name: String?,
        classKind: String?
    ): AstFoldingRange {
        val range = TextRange.of(startOffset, endOffset)
        return when (kindId) {
            FOLD_CLASS -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "${classKind ?: "class"} ${name ?: ""} { ... }")
            FOLD_FUNCTION -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "fun ${name ?: ""}(...)")
            else -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.BLOCK)
        }
    }

    private fun binarySearchLine(starts: IntArray, lineCount: Int, offset: Int): Int {
        var lo = 0
        var hi = lineCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= offset) lo = mid + 1 else hi = mid - 1
        }
        return hi.coerceAtLeast(0)
    }

    private fun parseTopLevelItem(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): KotlinAstNode? {
        if (collectComments && isCommentKind(curKind)) {
            val isDoc = curKind == KotlinTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return KotlinAstNode.CommentNode(isDoc, r)
        }
        val start = currentStart()
        val annotations = parseAnnotations(limit)
        if (tokenCursor >= limit) return null

        // Kotlin 2.0+ context(a: A, b: B) receiver/parameter declaration
        if (curKind == KotlinTokenKind.KW_CONTEXT && peekNonCommentKind(1, limit) == KotlinTokenKind.LPAREN) {
            advanceToken(limit)
            skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
        }

        val modifiers = parseModifiers(limit)
        if (tokenCursor >= limit) return null

        return when (curKind) {
            KotlinTokenKind.KW_PACKAGE -> parsePackageDecl(limit, targetOutline, start)
            KotlinTokenKind.KW_IMPORT -> parseImportDecl(limit)
            KotlinTokenKind.KW_TYPEALIAS -> parseTypeAliasDecl(limit, modifiers, targetOutline, start)
            KotlinTokenKind.KW_CLASS, KotlinTokenKind.KW_INTERFACE, KotlinTokenKind.KW_OBJECT ->
                parseClassDecl(limit, modifiers, annotations, targetOutline, start)
            KotlinTokenKind.KW_FUN -> {
                if (peekNonCommentKind(1, limit) == KotlinTokenKind.KW_INTERFACE) {
                    advanceToken(limit)
                    val funMods = if (modifiers.isEmpty()) LIST_FUN else modifiers + "fun"
                    parseClassDecl(limit, funMods, annotations, targetOutline, start)
                } else {
                    parseFunctionDecl(limit, modifiers, annotations, targetOutline, start)
                }
            }
            KotlinTokenKind.KW_VAL, KotlinTokenKind.KW_VAR ->
                parsePropertyDecl(limit, modifiers, annotations, targetOutline, start)
            KotlinTokenKind.KW_CONSTRUCTOR -> parseConstructorDecl(limit, modifiers, start)
            KotlinTokenKind.KW_INIT -> {
                advanceToken(limit)
                val body = if (curKind == KotlinTokenKind.LBRACE) parseBlockStmt(limit) else null
                KotlinAstNode.StatementNode("Init", if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            else -> parseStatementOrDsl(limit, targetOutline)
        }
    }

    private fun parseAnnotations(limit: Int): List<String> {
        if (curKind != KotlinTokenKind.AT) return emptyList()
        var single: String? = null
        var list: ArrayList<String>? = null
        while (tokenCursor < limit && curKind == KotlinTokenKind.AT) {
            advanceToken(limit) // @
            val nameStart = currentStart()
            var nameEnd = nameStart
            if (isIdentifierLike(curKind) || isSoftKeyword(curKind)) {
                nameEnd = currentEnd()
                advanceToken(limit)
                if (curKind == KotlinTokenKind.COLON) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        nameEnd = currentEnd()
                        advanceToken(limit)
                    }
                }
                while (tokenCursor < limit && curKind == KotlinTokenKind.DOT) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        nameEnd = currentEnd()
                        advanceToken(limit)
                    }
                }
                val annName = interner.intern(text, nameStart, nameEnd)
                if (single == null && list == null) single = annName
                else (list ?: ArrayList<String>(4).also { it.add(single!!); list = it }).add(annName)
            }
            if (curKind == KotlinTokenKind.LPAREN) {
                skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
            }
            advancePastComments(limit)
        }
        return list ?: if (single != null) listOf(single) else emptyList()
    }

    private fun parseModifiers(limit: Int): List<String> {
        if (tokenCursor >= limit || !isModifierKeyword(curKind)) return emptyList()
        var singleKind = 0
        var mods: ArrayList<String>? = null
        while (tokenCursor < limit) {
            val k = curKind
            if (isModifierKeyword(k)) {
                val nxt = peekNonCommentKind(1, limit)
                if (k == KotlinTokenKind.KW_COMPANION && nxt != KotlinTokenKind.KW_OBJECT) break
                if ((k == KotlinTokenKind.KW_DATA || k == KotlinTokenKind.KW_VALUE || k == KotlinTokenKind.KW_SEALED ||
                        k == KotlinTokenKind.KW_INNER || k == KotlinTokenKind.KW_ENUM || k == KotlinTokenKind.KW_ANNOTATION ||
                        k == KotlinTokenKind.KW_OPEN) &&
                    (nxt == KotlinTokenKind.ASSIGN || nxt == KotlinTokenKind.LPAREN || nxt == KotlinTokenKind.DOT || nxt == KotlinTokenKind.COLON)
                ) {
                    break
                }
                if (singleKind == 0 && mods == null) {
                    singleKind = k
                } else {
                    val list = mods ?: ArrayList<String>(3).also {
                        it.add(modifierName(singleKind))
                        mods = it
                    }
                    list.add(modifierName(k))
                }
                advanceToken(limit)
            } else {
                break
            }
        }
        return mods ?: if (singleKind != 0) modifierSingletonList(singleKind) else emptyList()
    }

    private fun modifierName(kind: Int): String = when (kind) {
        KotlinTokenKind.KW_DATA -> "data"
        KotlinTokenKind.KW_SEALED -> "sealed"
        KotlinTokenKind.KW_VALUE -> "value"
        KotlinTokenKind.KW_INLINE -> "inline"
        KotlinTokenKind.KW_INNER -> "inner"
        KotlinTokenKind.KW_ENUM -> "enum"
        KotlinTokenKind.KW_ANNOTATION -> "annotation"
        KotlinTokenKind.KW_OPEN -> "open"
        KotlinTokenKind.KW_ABSTRACT -> "abstract"
        KotlinTokenKind.KW_FINAL -> "final"
        KotlinTokenKind.KW_OVERRIDE -> "override"
        KotlinTokenKind.KW_PUBLIC -> "public"
        KotlinTokenKind.KW_PRIVATE -> "private"
        KotlinTokenKind.KW_PROTECTED -> "protected"
        KotlinTokenKind.KW_INTERNAL -> "internal"
        KotlinTokenKind.KW_COMPANION -> "companion"
        KotlinTokenKind.KW_SUSPEND -> "suspend"
        KotlinTokenKind.KW_TAILREC -> "tailrec"
        KotlinTokenKind.KW_OPERATOR -> "operator"
        KotlinTokenKind.KW_INFIX -> "infix"
        KotlinTokenKind.KW_CONST -> "const"
        KotlinTokenKind.KW_LATEINIT -> "lateinit"
        KotlinTokenKind.KW_EXTERNAL -> "external"
        KotlinTokenKind.KW_EXPECT -> "expect"
        KotlinTokenKind.KW_ACTUAL -> "actual"
        KotlinTokenKind.KW_VARARG -> "vararg"
        else -> ""
    }

    private fun modifierSingletonList(kind: Int): List<String> = when (kind) {
        KotlinTokenKind.KW_DATA -> LIST_DATA
        KotlinTokenKind.KW_SEALED -> LIST_SEALED
        KotlinTokenKind.KW_VALUE -> LIST_VALUE
        KotlinTokenKind.KW_INLINE -> LIST_INLINE
        KotlinTokenKind.KW_INNER -> LIST_INNER
        KotlinTokenKind.KW_ENUM -> LIST_ENUM
        KotlinTokenKind.KW_ANNOTATION -> LIST_ANNOTATION
        KotlinTokenKind.KW_OPEN -> LIST_OPEN
        KotlinTokenKind.KW_ABSTRACT -> LIST_ABSTRACT
        KotlinTokenKind.KW_FINAL -> LIST_FINAL
        KotlinTokenKind.KW_OVERRIDE -> LIST_OVERRIDE
        KotlinTokenKind.KW_PUBLIC -> LIST_PUBLIC
        KotlinTokenKind.KW_PRIVATE -> LIST_PRIVATE
        KotlinTokenKind.KW_PROTECTED -> LIST_PROTECTED
        KotlinTokenKind.KW_INTERNAL -> LIST_INTERNAL
        KotlinTokenKind.KW_COMPANION -> LIST_COMPANION
        KotlinTokenKind.KW_SUSPEND -> LIST_SUSPEND
        KotlinTokenKind.KW_CONST -> LIST_CONST
        else -> listOf(modifierName(kind))
    }

    private fun parsePackageDecl(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): KotlinAstNode {
        advanceToken(limit) // package
        val fqStart = currentStart()
        val fqName = parseDottedName(limit)
        val selRange = TextRange.of(fqStart, previousEnd(fqStart))
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        targetOutline?.add(AstOutlineSymbol(fqName, "package", AstOutlineSymbolKind.PACKAGE, range, selRange))
        return KotlinAstNode.PackageDecl(fqName, selRange, range)
    }

    private fun parseImportDecl(limit: Int): KotlinAstNode {
        val start = currentStart()
        advanceToken(limit) // import
        var fqName = parseDottedName(limit)
        var isWildcard = false
        if (curKind == KotlinTokenKind.DOT && peekNonCommentKind(1, limit) == KotlinTokenKind.STAR) {
            advanceToken(limit)
            advanceToken(limit)
            isWildcard = true
            fqName = if (fqName.isEmpty()) "*" else "$fqName.*"
        } else if (curKind == KotlinTokenKind.STAR) {
            advanceToken(limit)
            isWildcard = true
        }
        var alias: String? = null
        if (curKind == KotlinTokenKind.KW_AS) {
            advanceToken(limit)
            if (isIdentifierLike(curKind)) {
                alias = internCurrent()
                advanceToken(limit)
            }
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(start, previousEnd(start))
        if (fqName.isNotEmpty()) {
            addImport(AstImportRef(fqName, range, alias = alias, isWildcard = isWildcard))
        }
        return KotlinAstNode.ImportDecl(fqName, alias, isWildcard, range)
    }

    private fun parseTypeAliasDecl(
        limit: Int,
        modifiers: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): KotlinAstNode {
        advanceToken(limit) // typealias
        var name = "<anonymous>"
        var selRange = currentRange()
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)
        var aliased = ""
        if (curKind == KotlinTokenKind.ASSIGN) {
            advanceToken(limit)
            val tStart = currentStart()
            skipTypeRef(limit)
            aliased = interner.intern(text, tStart, previousEnd(tStart))
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        targetOutline?.add(AstOutlineSymbol(name, "typealias", AstOutlineSymbolKind.TYPE_PARAMETER, range, selRange))
        return KotlinAstNode.TypeAliasDecl(name, selRange, typeParams, aliased, modifiers, range)
    }

    private fun resolveClassKind(modifiers: List<String>, kwKind: Int, kw: String): String {
        if (modifiers.isEmpty()) return kw
        if (modifiers.size == 1) {
            val m = modifiers[0]
            if (kwKind == KotlinTokenKind.KW_CLASS) {
                return when (m) {
                    "data" -> "data class"
                    "sealed" -> "sealed class"
                    "enum" -> "enum class"
                    "value" -> "value class"
                    "inline" -> "inline class"
                    "annotation" -> "annotation class"
                    "inner" -> "inner class"
                    else -> "class"
                }
            } else if (kwKind == KotlinTokenKind.KW_OBJECT && m == "companion") {
                return "companion object"
            } else if (kwKind == KotlinTokenKind.KW_INTERFACE && m == "fun") {
                return "fun interface"
            }
        }
        return buildString {
            for (i in 0 until modifiers.size) {
                val m = modifiers[i]
                if (m == "data" || m == "sealed" || m == "value" || m == "inline" ||
                    m == "enum" || m == "annotation" || m == "companion" || m == "inner" || m == "fun"
                ) {
                    append(m).append(' ')
                }
            }
            append(kw)
        }
    }

    private fun parseClassDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): KotlinAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_CLASS, declStart) else -1
        val foldSlot = openFold(declStart)
        val kwKind = curKind
        val kw = when (kwKind) {
            KotlinTokenKind.KW_CLASS -> "class"
            KotlinTokenKind.KW_INTERFACE -> "interface"
            else -> "object"
        }
        val classKind = resolveClassKind(modifiers, kwKind, kw)
        val isEnum = kwKind == KotlinTokenKind.KW_CLASS && "enum" in modifiers
        advanceToken(limit) // class / interface / object

        var name = if (kwKind == KotlinTokenKind.KW_OBJECT && "companion" in modifiers) "Companion" else "<anonymous>"
        var selRange: TextRange? = null
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)

        var primaryParams: List<KotlinAstNode.ParameterDecl> = emptyList()
        while (tokenCursor < limit && (curKind == KotlinTokenKind.KW_PRIVATE || curKind == KotlinTokenKind.KW_PROTECTED ||
                curKind == KotlinTokenKind.KW_INTERNAL || curKind == KotlinTokenKind.KW_PUBLIC || curKind == KotlinTokenKind.AT)
        ) {
            if (curKind == KotlinTokenKind.AT) parseAnnotations(limit) else advanceToken(limit)
        }
        if (curKind == KotlinTokenKind.KW_CONSTRUCTOR) advanceToken(limit)
        if (curKind == KotlinTokenKind.LPAREN) {
            primaryParams = parseParameterList(limit)
        }

        var superTypes: ArrayList<String>? = null
        if (curKind == KotlinTokenKind.COLON) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != KotlinTokenKind.LBRACE && curKind != KotlinTokenKind.KW_WHERE) {
                val sStart = currentStart()
                skipSingleSuperType(limit)
                val sEnd = previousEnd(sStart)
                if (sEnd > sStart) {
                    (superTypes ?: ArrayList<String>(2).also { superTypes = it })
                        .add(interner.intern(text, sStart, sEnd))
                }
                if (curKind == KotlinTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        if (curKind == KotlinTokenKind.KW_WHERE) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != KotlinTokenKind.LBRACE) advanceToken(limit)
        }

        var singleMember: KotlinAstNode? = null
        var secondMember: KotlinAstNode? = null
        var members: ArrayList<KotlinAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == KotlinTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != KotlinTokenKind.RBRACE) {
                val prev = tokenCursor
                if (curKind == KotlinTokenKind.SEMI) {
                    advanceToken(limit)
                    continue
                }
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                if (isEnum && isIdentifierLike(curKind) && !isDeclStartAhead(limit)) {
                    val eStart = currentStart()
                    val eName = internCurrent()
                    val eSel = currentRange()
                    advanceToken(limit)
                    if (curKind == KotlinTokenKind.LPAREN) skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
                    if (curKind == KotlinTokenKind.LBRACE) parseBlockStmt(limit)
                    val eRange = TextRange.of(eStart, previousEnd(eStart))
                    mo.add(AstOutlineSymbol(eName, null, AstOutlineSymbolKind.ENUM_MEMBER, eRange, eSel))
                    if (curKind == KotlinTokenKind.COMMA || curKind == KotlinTokenKind.SEMI) advanceToken(limit)
                    continue
                }
                val mItem = parseTopLevelItem(limit, mo)
                if (mItem != null) {
                    val m1 = singleMember
                    val m2 = secondMember
                    if (m1 == null) {
                        singleMember = mItem
                    } else if (m2 == null && members == null) {
                        secondMember = mItem
                    } else {
                        var list = members
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(m1)
                            if (m2 != null) list.add(m2)
                            members = list
                        }
                        list.add(mItem)
                    }
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == KotlinTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "KT_EXPECTED_RBRACE", "Expected '}' closing $classKind '$name'", listOf("}"))
            }
        }

        val range = TextRange.of(declStart, previousEnd(declStart))
        val resolvedSel = selRange ?: range
        closeFold(foldSlot, range.end, FOLD_CLASS, name, classKind)
        if (modifiers.isEmpty() || ("private" !in modifiers && "internal" !in modifiers)) {
            exports.add(AstExportRef(name, range))
        }
        val symKind = when {
            kwKind == KotlinTokenKind.KW_INTERFACE -> AstOutlineSymbolKind.INTERFACE
            isEnum -> AstOutlineSymbolKind.ENUM
            else -> AstOutlineSymbolKind.CLASS
        }
        targetOutline?.add(AstOutlineSymbol(name, classKind, symKind, range, resolvedSel, memberOutlines ?: emptyList()))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        val memberList = members ?: when {
            singleMember == null -> emptyList()
            secondMember == null -> listOf(singleMember)
            else -> listOf(singleMember, secondMember)
        }
        return KotlinAstNode.ClassDecl(name, resolvedSel, classKind, typeParams, primaryParams, superTypes ?: emptyList(), memberList, modifiers, annotations, range)
    }

    private fun parseFunctionDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): KotlinAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_FUNCTION, declStart) else -1
        val foldSlot = openFold(declStart)
        advanceToken(limit) // fun
        val typeParams = parseTypeParameterList(limit)

        var receiverType: String? = null
        var name = "<anonymous>"
        var selRange: TextRange? = null

        val firstStart = currentStart()
        if (curKind == KotlinTokenKind.LPAREN) {
            skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
            if (curKind == KotlinTokenKind.ARROW) {
                advanceToken(limit)
                skipTypeRef(limit)
            }
            if (curKind == KotlinTokenKind.DOT) {
                receiverType = interner.intern(text, firstStart, previousEnd(firstStart))
                advanceToken(limit)
                if (isIdentifierLike(curKind)) {
                    name = internCurrent()
                    selRange = currentRange()
                    advanceToken(limit)
                }
            }
        } else if (isIdentifierLike(curKind) && peekNonCommentKind(1, limit) == KotlinTokenKind.LPAREN) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            val savedCursor = tokenCursor
            skipReceiverTypeCandidate(limit)
            if (curKind == KotlinTokenKind.DOT) {
                receiverType = interner.intern(text, firstStart, previousEnd(firstStart))
                advanceToken(limit)
                if (isIdentifierLike(curKind)) {
                    name = internCurrent()
                    selRange = currentRange()
                    advanceToken(limit)
                }
            } else {
                tokenCursor = savedCursor
                syncCurrentToken(limit)
                if (isIdentifierLike(curKind)) {
                    name = internCurrent()
                    selRange = currentRange()
                    advanceToken(limit)
                }
            }
        }

        val params = parseParameterList(limit)
        var returnType: String? = null
        if (curKind == KotlinTokenKind.COLON) {
            advanceToken(limit)
            val rStart = currentStart()
            skipTypeRef(limit, stopAtAssign = true, stopAtBrace = true, stopAtWhere = true)
            returnType = interner.intern(text, rStart, previousEnd(rStart))
        }
        if (curKind == KotlinTokenKind.KW_WHERE) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != KotlinTokenKind.LBRACE && curKind != KotlinTokenKind.ASSIGN) {
                advanceToken(limit)
            }
        }

        var body: KotlinAstNode.BlockStmt? = null
        if (curKind == KotlinTokenKind.LBRACE) {
            body = parseBlockStmt(limit, addFold = false)
        } else if (curKind == KotlinTokenKind.ASSIGN) {
            advanceToken(limit)
            parseExpression(limit)
        }
        consumeOptionalSemicolon(limit)

        val range = TextRange.of(declStart, previousEnd(declStart))
        val resolvedSel = selRange ?: range
        closeFold(foldSlot, range.end, FOLD_FUNCTION, name)
        if (modifiers.isEmpty() || ("private" !in modifiers && "internal" !in modifiers)) {
            exports.add(AstExportRef(name, range))
        }
        targetOutline?.add(AstOutlineSymbol(name, returnType, AstOutlineSymbolKind.FUNCTION, range, resolvedSel))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return KotlinAstNode.FunctionDecl(name, resolvedSel, receiverType, typeParams, params, returnType, body, modifiers, annotations, range)
    }

    private fun parsePropertyDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): KotlinAstNode {
        val isVar = curKind == KotlinTokenKind.KW_VAR
        advanceToken(limit) // val / var
        parseTypeParameterList(limit)

        var receiverType: String? = null
        var name = "<anonymous>"
        var selRange: TextRange? = null

        if (curKind == KotlinTokenKind.LPAREN) {
            val dStart = currentStart()
            skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
            name = interner.intern(text, dStart, previousEnd(dStart))
            selRange = TextRange.of(dStart, previousEnd(dStart))
        } else {
            val nxt = if (isIdentifierLike(curKind)) peekNonCommentKind(1, limit) else KotlinTokenKind.EOF
            if (isIdentifierLike(curKind) && (nxt == KotlinTokenKind.ASSIGN || nxt == KotlinTokenKind.COLON || nxt == KotlinTokenKind.KW_BY)) {
                name = internCurrent()
                selRange = currentRange()
                advanceToken(limit)
            } else {
                val firstStart = currentStart()
                val saved = tokenCursor
                skipReceiverTypeCandidate(limit)
                if (curKind == KotlinTokenKind.DOT) {
                    receiverType = interner.intern(text, firstStart, previousEnd(firstStart))
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        name = internCurrent()
                        selRange = currentRange()
                        advanceToken(limit)
                    }
                } else {
                    tokenCursor = saved
                    syncCurrentToken(limit)
                    if (isIdentifierLike(curKind)) {
                        name = internCurrent()
                        selRange = currentRange()
                        advanceToken(limit)
                    }
                }
            }
        }

        var typeText: String? = null
        if (curKind == KotlinTokenKind.COLON) {
            advanceToken(limit)
            val tStart = currentStart()
            skipTypeRef(limit, stopAtAssign = true, stopAtBy = true)
            typeText = interner.intern(text, tStart, previousEnd(tStart))
        }

        var isDelegated = false
        if (curKind == KotlinTokenKind.KW_BY) {
            isDelegated = true
            advanceToken(limit)
            parseExpression(limit)
        } else if (curKind == KotlinTokenKind.ASSIGN) {
            advanceToken(limit)
            parseExpression(limit)
        }

        while (tokenCursor < limit && (curKind == KotlinTokenKind.KW_GET || curKind == KotlinTokenKind.KW_SET) &&
            peekNonCommentKind(1, limit) == KotlinTokenKind.LPAREN
        ) {
            advanceToken(limit)
            skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
            if (curKind == KotlinTokenKind.LBRACE) parseBlockStmt(limit)
            else if (curKind == KotlinTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
        }
        consumeOptionalSemicolon(limit)

        val range = TextRange.of(declStart, previousEnd(declStart))
        val resolvedSel = selRange ?: range
        val symKind = if (modifiers.isNotEmpty() && "const" in modifiers) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.PROPERTY
        targetOutline?.add(AstOutlineSymbol(name, typeText, symKind, range, resolvedSel))
        return KotlinAstNode.PropertyDecl(name, resolvedSel, isVar, receiverType, typeText, isDelegated, modifiers, annotations, range)
    }

    private fun parseConstructorDecl(limit: Int, modifiers: List<String>, declStart: Int): KotlinAstNode {
        advanceToken(limit) // constructor
        val params = parseParameterList(limit)
        if (curKind == KotlinTokenKind.COLON) {
            advanceToken(limit)
            if (curKind == KotlinTokenKind.KW_THIS || curKind == KotlinTokenKind.KW_SUPER) advanceToken(limit)
            if (curKind == KotlinTokenKind.LPAREN) skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
        }
        val body = if (curKind == KotlinTokenKind.LBRACE) parseBlockStmt(limit) else null
        return KotlinAstNode.ConstructorDecl(params, body, modifiers, TextRange.of(declStart, previousEnd(declStart)))
    }

    private fun parseParameterList(limit: Int): List<KotlinAstNode.ParameterDecl> {
        if (curKind != KotlinTokenKind.LPAREN) return emptyList()
        if (peekNonCommentKind(1, limit) == KotlinTokenKind.RPAREN) {
            pushOpenBracket(tokenCursor, '(')
            advanceToken(limit)
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
            return emptyList()
        }
        var singleParam: KotlinAstNode.ParameterDecl? = null
        var secondParam: KotlinAstNode.ParameterDecl? = null
        var params: ArrayList<KotlinAstNode.ParameterDecl>? = null
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != KotlinTokenKind.RPAREN) {
            val pStart = currentStart()
            parseAnnotations(limit)
            var isVal = false
            var isVar = false
            var isVararg = false
            while (tokenCursor < limit) {
                when (curKind) {
                    KotlinTokenKind.KW_VAL -> { isVal = true; advanceToken(limit) }
                    KotlinTokenKind.KW_VAR -> { isVar = true; advanceToken(limit) }
                    KotlinTokenKind.KW_VARARG -> { isVararg = true; advanceToken(limit) }
                    KotlinTokenKind.KW_NOINLINE, KotlinTokenKind.KW_CROSSINLINE,
                    KotlinTokenKind.KW_OVERRIDE, KotlinTokenKind.KW_PRIVATE,
                    KotlinTokenKind.KW_PROTECTED, KotlinTokenKind.KW_INTERNAL,
                    KotlinTokenKind.KW_PUBLIC -> advanceToken(limit)
                    else -> break
                }
            }
            val pName: String
            val pSel: TextRange
            if (isIdentifierLike(curKind)) {
                pName = internCurrent()
                pSel = currentRange()
                advanceToken(limit)
            } else {
                advanceToken(limit)
                continue
            }
            var typeText: String? = null
            if (curKind == KotlinTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeRef(limit, stopAtAssign = true, stopAtCommaOrParen = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            var hasDefault = false
            if (curKind == KotlinTokenKind.ASSIGN) {
                hasDefault = true
                advanceToken(limit)
                parseExpression(limit, stopOnCommaOrParen = true)
            }
            val pDecl = KotlinAstNode.ParameterDecl(pName, typeText, isVal, isVar, isVararg, hasDefault, pSel, TextRange.of(pStart, previousEnd(pStart)))
            val p1 = singleParam
            val p2 = secondParam
            if (p1 == null) {
                singleParam = pDecl
            } else if (p2 == null && params == null) {
                secondParam = pDecl
            } else {
                var list = params
                if (list == null) {
                    list = ArrayList(4)
                    list.add(p1)
                    if (p2 != null) list.add(p2)
                    params = list
                }
                list.add(pDecl)
            }
            if (curKind == KotlinTokenKind.COMMA) advanceToken(limit) else if (curKind != KotlinTokenKind.RPAREN) break
        }
        if (curKind == KotlinTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "KT_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params ?: when {
            singleParam == null -> emptyList()
            secondParam == null -> listOf(singleParam)
            else -> listOf(singleParam, secondParam)
        }
    }

    private fun parseTypeParameterList(limit: Int): List<String> {
        if (curKind != KotlinTokenKind.LT) return emptyList()
        var single: String? = null
        var list: ArrayList<String>? = null
        advanceToken(limit) // <
        var depth = 1
        var itemStart = currentStart()
        while (tokenCursor < limit && depth > 0) {
            val k = curKind
            if (k == KotlinTokenKind.LT) depth++
            else if (k == KotlinTokenKind.GT) {
                depth--
                if (depth == 0) {
                    val end = previousEnd(itemStart)
                    if (end > itemStart) {
                        val tp = interner.intern(text, itemStart, end)
                        if (single == null && list == null) single = tp
                        else (list ?: ArrayList<String>(4).also { it.add(single!!); list = it }).add(tp)
                    }
                    advanceToken(limit)
                    break
                }
            } else if (k == KotlinTokenKind.COMMA && depth == 1) {
                val end = previousEnd(itemStart)
                if (end > itemStart) {
                    val tp = interner.intern(text, itemStart, end)
                    if (single == null && list == null) single = tp
                    else (list ?: ArrayList<String>(4).also { it.add(single!!); list = it }).add(tp)
                }
                advanceToken(limit)
                itemStart = currentStart()
                continue
            }
            advanceToken(limit)
        }
        return list ?: if (single != null) listOf(single) else emptyList()
    }

    private fun parseBlockStmt(limit: Int, addFold: Boolean = true): KotlinAstNode.BlockStmt {
        val start = currentStart()
        val foldSlot = if (addFold) openFold(start) else -1
        var singleStmt: KotlinAstNode? = null
        var secondStmt: KotlinAstNode? = null
        var stmts: ArrayList<KotlinAstNode>? = null
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != KotlinTokenKind.RBRACE) {
            val prev = tokenCursor
            if (curKind == KotlinTokenKind.SEMI) {
                advanceToken(limit)
                continue
            }
            val item = parseTopLevelItem(limit, null)
            if (item != null) {
                val s1 = singleStmt
                val s2 = secondStmt
                if (s1 == null) singleStmt = item
                else if (s2 == null && stmts == null) secondStmt = item
                else {
                    var list = stmts
                    if (list == null) {
                        list = ArrayList(4)
                        list.add(s1)
                        if (s2 != null) list.add(s2)
                        stmts = list
                    }
                    list.add(item)
                }
            }
            if (tokenCursor == prev) advanceToken(limit)
        }
        if (curKind == KotlinTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "KT_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val range = TextRange.of(start, previousEnd(start))
        if (foldSlot >= 0) closeFold(foldSlot, range.end, FOLD_BLOCK, null)
        val resultStmts = stmts ?: when {
            singleStmt == null -> emptyList()
            secondStmt == null -> listOf(singleStmt)
            else -> listOf(singleStmt, secondStmt)
        }
        return KotlinAstNode.BlockStmt(resultStmts, range)
    }

    private fun parseStatementOrDsl(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): KotlinAstNode? {
        val start = currentStart()
        when (curKind) {
            KotlinTokenKind.LBRACE -> return parseBlockStmt(limit)
            KotlinTokenKind.SEMI -> {
                val r = currentRange()
                advanceToken(limit)
                return KotlinAstNode.StatementNode("Empty", range = r)
            }
            KotlinTokenKind.KW_RETURN, KotlinTokenKind.KW_THROW -> {
                val st = if (curKind == KotlinTokenKind.KW_RETURN) "return" else "throw"
                advanceToken(limit)
                if (curKind == KotlinTokenKind.AT && peekNonCommentKind(1, limit) == KotlinTokenKind.IDENT) {
                    advanceToken(limit)
                    advanceToken(limit)
                }
                if (tokenCursor < limit && !isPrecededByNewline() &&
                    curKind != KotlinTokenKind.SEMI && curKind != KotlinTokenKind.RBRACE
                ) {
                    parseExpression(limit)
                }
                consumeOptionalSemicolon(limit)
                return KotlinAstNode.StatementNode(st, range = TextRange.of(start, previousEnd(start)))
            }
            KotlinTokenKind.KW_FOR, KotlinTokenKind.KW_WHILE, KotlinTokenKind.KW_DO,
            KotlinTokenKind.KW_TRY, KotlinTokenKind.KW_IF, KotlinTokenKind.KW_WHEN -> {
                val st = when (curKind) {
                    KotlinTokenKind.KW_FOR -> "for"
                    KotlinTokenKind.KW_WHILE -> "while"
                    KotlinTokenKind.KW_DO -> "do"
                    KotlinTokenKind.KW_TRY -> "try"
                    KotlinTokenKind.KW_IF -> "if"
                    else -> "when"
                }
                advanceToken(limit)
                if (curKind == KotlinTokenKind.LPAREN) skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
                if (curKind == KotlinTokenKind.LBRACE) {
                    val b = parseBlockStmt(limit)
                    return KotlinAstNode.StatementNode(st, listOf(b), TextRange.of(start, b.range.end))
                }
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                return KotlinAstNode.StatementNode(st, listOf(expr), TextRange.of(start, previousEnd(start)))
            }
            else -> {
                if (isIdentifierLike(curKind)) {
                    val calleeStart = currentStart()
                    val selRange = currentRange()
                    val calleeEnd = skipDottedNameEnd(limit)
                    if (curKind == KotlinTokenKind.LPAREN) {
                        skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
                    }
                    if (curKind == KotlinTokenKind.LBRACE && !isPrecededByNewline()) {
                        val calleeName = interner.intern(text, calleeStart, calleeEnd)
                        val block = parseBlockStmt(limit)
                        val range = TextRange.of(calleeStart, block.range.end)
                        targetOutline?.add(AstOutlineSymbol(calleeName, "dsl", AstOutlineSymbolKind.SECTION, range, selRange))
                        return KotlinAstNode.DslBlockNode(calleeName, selRange, block.statements, range)
                    }
                }
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                return expr
            }
        }
    }

    private fun parseExpression(limit: Int, stopOnCommaOrParen: Boolean = false): KotlinAstNode {
        val start = currentStart()
        var singleChild: KotlinAstNode? = null
        var secondChild: KotlinAstNode? = null
        var children: ArrayList<KotlinAstNode>? = null
        var paren = 0
        var bracket = 0
        var started = false
        while (tokenCursor < limit) {
            val k = curKind
            if (paren == 0 && bracket == 0) {
                if (k == KotlinTokenKind.SEMI || k == KotlinTokenKind.RBRACE || k == KotlinTokenKind.RPAREN || k == KotlinTokenKind.RBRACKET) {
                    break
                }
                if (stopOnCommaOrParen && k == KotlinTokenKind.COMMA) break
                if (started && isPrecededByNewline() && isExpressionBoundaryAfterNewline(k)) {
                    break
                }
            }
            started = true
            when (k) {
                KotlinTokenKind.LPAREN -> {
                    pushOpenBracket(tokenCursor, '(')
                    paren++
                    advanceToken(limit)
                }
                KotlinTokenKind.RPAREN -> {
                    popCloseBracket(tokenCursor, '(', ')')
                    paren--
                    advanceToken(limit)
                }
                KotlinTokenKind.LBRACKET -> {
                    pushOpenBracket(tokenCursor, '[')
                    bracket++
                    advanceToken(limit)
                }
                KotlinTokenKind.RBRACKET -> {
                    popCloseBracket(tokenCursor, '[', ']')
                    bracket--
                    advanceToken(limit)
                }
                KotlinTokenKind.LBRACE -> {
                    val b = parseBlockStmt(limit)
                    val c1 = singleChild
                    val c2 = secondChild
                    if (c1 == null) singleChild = b
                    else if (c2 == null && children == null) secondChild = b
                    else {
                        var list = children
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(c1)
                            if (c2 != null) list.add(c2)
                            children = list
                        }
                        list.add(b)
                    }
                }
                else -> advanceToken(limit)
            }
        }
        val childList = children ?: when {
            singleChild == null -> emptyList()
            secondChild == null -> listOf(singleChild)
            else -> listOf(singleChild, secondChild)
        }
        return KotlinAstNode.ExpressionNode("Expr", childList, TextRange.of(start, previousEnd(start)))
    }

    private fun isExpressionBoundaryAfterNewline(kind: Int): Boolean {
        if (isDeclStarter(kind) || kind == KotlinTokenKind.AT || kind == KotlinTokenKind.KW_RETURN ||
            kind == KotlinTokenKind.KW_THROW || kind == KotlinTokenKind.KW_FOR || kind == KotlinTokenKind.KW_WHILE ||
            kind == KotlinTokenKind.KW_IF || kind == KotlinTokenKind.KW_WHEN || kind == KotlinTokenKind.KW_TRY
        ) {
            return true
        }
        if (isIdentifierLike(kind)) {
            val prevKind = if (tokenCursor > 0) tokenKinds[tokenCursor - 1] else KotlinTokenKind.EOF
            if (!isInfixOrContinuationEnd(prevKind)) return true
        }
        return false
    }

    private fun isInfixOrContinuationEnd(kind: Int): Boolean = when (kind) {
        KotlinTokenKind.DOT, KotlinTokenKind.SAFE_CALL, KotlinTokenKind.ELVIS,
        KotlinTokenKind.PLUS, KotlinTokenKind.MINUS, KotlinTokenKind.STAR, KotlinTokenKind.SLASH,
        KotlinTokenKind.ASSIGN, KotlinTokenKind.PLUS_ASSIGN, KotlinTokenKind.MINUS_ASSIGN,
        KotlinTokenKind.AND_AND, KotlinTokenKind.OR_OR, KotlinTokenKind.COMMA,
        KotlinTokenKind.COLON, KotlinTokenKind.ARROW, KotlinTokenKind.DOUBLE_ARROW,
        KotlinTokenKind.LPAREN, KotlinTokenKind.LBRACKET -> true
        else -> false
    }

    private fun isDeclStarter(kind: Int): Boolean = when (kind) {
        KotlinTokenKind.KW_PACKAGE, KotlinTokenKind.KW_IMPORT, KotlinTokenKind.KW_CLASS,
        KotlinTokenKind.KW_INTERFACE, KotlinTokenKind.KW_OBJECT, KotlinTokenKind.KW_FUN,
        KotlinTokenKind.KW_VAL, KotlinTokenKind.KW_VAR, KotlinTokenKind.KW_TYPEALIAS,
        KotlinTokenKind.KW_CONSTRUCTOR, KotlinTokenKind.KW_INIT -> true
        else -> isModifierKeyword(kind)
    }

    private fun isDeclStartAhead(limit: Int): Boolean {
        var idx = tokenCursor
        while (idx < limit) {
            val k = tokenKinds[idx]
            if (isCommentKind(k)) { idx++; continue }
            return k == KotlinTokenKind.KW_FUN || k == KotlinTokenKind.KW_VAL || k == KotlinTokenKind.KW_VAR ||
                k == KotlinTokenKind.KW_CLASS || k == KotlinTokenKind.KW_INTERFACE || k == KotlinTokenKind.KW_OBJECT ||
                k == KotlinTokenKind.KW_COMPANION || k == KotlinTokenKind.KW_CONSTRUCTOR || k == KotlinTokenKind.KW_INIT ||
                k == KotlinTokenKind.AT || isModifierKeyword(k)
        }
        return false
    }

    private fun skipReceiverTypeCandidate(limit: Int) {
        if (!isIdentifierLike(curKind)) return
        advanceToken(limit)
        while (tokenCursor < limit && curKind == KotlinTokenKind.DOT &&
            peekNonCommentKind(1, limit) == KotlinTokenKind.IDENT
        ) {
            val k2 = peekNonCommentKind(2, limit)
            if (k2 != KotlinTokenKind.DOT && k2 != KotlinTokenKind.LT && k2 != KotlinTokenKind.QUESTION) break
            advanceToken(limit)
            advanceToken(limit)
        }
        if (curKind == KotlinTokenKind.LT) parseTypeParameterList(limit)
        if (curKind == KotlinTokenKind.QUESTION) advanceToken(limit)
    }

    private fun skipSingleSuperType(limit: Int) {
        while (tokenCursor < limit) {
            val k = curKind
            if (k == KotlinTokenKind.COMMA || k == KotlinTokenKind.LBRACE || k == KotlinTokenKind.KW_WHERE) break
            if (k == KotlinTokenKind.LPAREN) skipBalancedGroup(limit, KotlinTokenKind.LPAREN, KotlinTokenKind.RPAREN)
            else if (k == KotlinTokenKind.LT) parseTypeParameterList(limit)
            else advanceToken(limit)
        }
    }

    private fun skipTypeRef(
        limit: Int,
        stopAtAssign: Boolean = false,
        stopAtBrace: Boolean = false,
        stopAtWhere: Boolean = false,
        stopAtBy: Boolean = false,
        stopAtCommaOrParen: Boolean = false
    ) {
        var paren = 0
        var angle = 0
        while (tokenCursor < limit) {
            val k = curKind
            if (paren == 0 && angle == 0) {
                if (k == KotlinTokenKind.SEMI) break
                if (stopAtAssign && k == KotlinTokenKind.ASSIGN) break
                if (stopAtBrace && k == KotlinTokenKind.LBRACE) break
                if (stopAtWhere && k == KotlinTokenKind.KW_WHERE) break
                if (stopAtBy && k == KotlinTokenKind.KW_BY) break
                if (stopAtCommaOrParen && (k == KotlinTokenKind.COMMA || k == KotlinTokenKind.RPAREN)) break
                if (isPrecededByNewline() && k != KotlinTokenKind.ARROW) break
            }
            when (k) {
                KotlinTokenKind.LPAREN -> paren++
                KotlinTokenKind.RPAREN -> if (paren > 0) paren-- else break
                KotlinTokenKind.LT -> angle++
                KotlinTokenKind.GT -> if (angle > 0) angle--
            }
            advanceToken(limit)
        }
    }

    private fun skipDottedNameEnd(limit: Int): Int {
        if (!isIdentifierLike(curKind)) return currentStart()
        var end = currentEnd()
        advanceToken(limit)
        while (tokenCursor < limit && curKind == KotlinTokenKind.DOT &&
            isIdentifierLike(peekNonCommentKind(1, limit))
        ) {
            advanceToken(limit)
            end = currentEnd()
            advanceToken(limit)
        }
        return end
    }

    private fun parseDottedName(limit: Int): String {
        val start = currentStart()
        if (!isIdentifierLike(curKind)) return ""
        val end = skipDottedNameEnd(limit)
        return interner.intern(text, start, end)
    }

    private fun skipBalancedGroup(limit: Int, openKind: Int, closeKind: Int) {
        if (curKind != openKind) return
        val openChar = when (openKind) {
            KotlinTokenKind.LPAREN -> '('
            KotlinTokenKind.LBRACKET -> '['
            else -> '{'
        }
        val closeChar = when (closeKind) {
            KotlinTokenKind.RPAREN -> ')'
            KotlinTokenKind.RBRACKET -> ']'
            else -> '}'
        }
        var depth = 0
        while (tokenCursor < limit) {
            val k = curKind
            if (k == openKind) {
                pushOpenBracket(tokenCursor, openChar)
                depth++
                advanceToken(limit)
            } else if (k == closeKind) {
                popCloseBracket(tokenCursor, openChar, closeChar)
                depth--
                advanceToken(limit)
                if (depth <= 0) break
            } else {
                advanceToken(limit)
            }
        }
    }

    private fun consumeOptionalSemicolon(limit: Int) {
        if (tokenCursor < limit && curKind == KotlinTokenKind.SEMI) advanceToken(limit)
    }

    private fun pushOpenBracket(tokIdx: Int, openChar: Char) {
        if (bracketDepth == bracketStarts.size) {
            val cap = bracketStarts.size shl 1
            bracketStarts = bracketStarts.copyOf(cap)
            bracketEnds = bracketEnds.copyOf(cap)
            bracketChars = bracketChars.copyOf(cap)
        }
        bracketStarts[bracketDepth] = tokenStarts[tokIdx]
        bracketEnds[bracketDepth] = tokenEnds[tokIdx]
        bracketChars[bracketDepth] = openChar
        bracketDepth++
    }

    private fun popCloseBracket(tokIdx: Int, expectedOpen: Char, closeChar: Char) {
        if (bracketDepth > 0 && bracketChars[bracketDepth - 1] == expectedOpen) {
            bracketDepth--
            bracketPairs.add(
                AstBracketPair(
                    openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth]),
                    closeRange = TextRange.of(tokenStarts[tokIdx], tokenEnds[tokIdx]),
                    openChar = expectedOpen,
                    closeChar = closeChar
                )
            )
        }
    }

    private fun syncCurrentToken(limit: Int) {
        val idx = tokenCursor
        if (idx < limit) {
            curKind = tokenKinds[idx]
            curFlags = tokenFlags[idx]
        } else {
            curKind = KotlinTokenKind.EOF
            curFlags = 0
        }
    }

    private fun advancePastComments(limit: Int) {
        if (collectComments || !hasComments) return
        var idx = tokenCursor
        while (idx < limit && isCommentKind(tokenKinds[idx])) {
            cst?.addLeaf(tokenKinds[idx], tokenStarts[idx], tokenEnds[idx])
            idx++
        }
        if (idx != tokenCursor) {
            tokenCursor = idx
            syncCurrentToken(limit)
        }
    }

    private fun advanceToken(limit: Int) {
        var idx = tokenCursor
        if (idx < limit) {
            cst?.addLeaf(curKind, tokenStarts[idx], tokenEnds[idx])
            idx++
            if (hasComments) {
                while (idx < limit && isCommentKind(tokenKinds[idx])) {
                    cst?.addLeaf(tokenKinds[idx], tokenStarts[idx], tokenEnds[idx])
                    idx++
                }
            }
            tokenCursor = idx
            if (idx < limit) {
                curKind = tokenKinds[idx]
                curFlags = tokenFlags[idx]
            } else {
                curKind = KotlinTokenKind.EOF
                curFlags = 0
            }
        }
    }

    private fun peekNonCommentKind(offset: Int, limit: Int): Int {
        if (!hasComments) {
            val idx = tokenCursor + offset
            return if (idx < limit) tokenKinds[idx] else KotlinTokenKind.EOF
        }
        var idx = tokenCursor
        var rem = offset
        while (idx < limit) {
            val k = tokenKinds[idx]
            if (!isCommentKind(k)) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return KotlinTokenKind.EOF
    }

    private fun currentStart(): Int = if (tokenCursor < totalTokens) tokenStarts[tokenCursor] else doc.length
    private fun currentEnd(): Int = if (tokenCursor < totalTokens) tokenEnds[tokenCursor] else doc.length
    private fun currentRange(): TextRange =
        if (tokenCursor < totalTokens) TextRange.of(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else TextRange.of(doc.length, doc.length)

    private fun previousEnd(fallback: Int): Int =
        if (tokenCursor > 0) {
            val e = tokenEnds[tokenCursor - 1]
            if (e > fallback) e else fallback
        } else fallback

    private fun isPrecededByNewline(): Boolean =
        (curFlags and KotlinTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0

    private fun sliceCurrent(): String =
        if (tokenCursor < totalTokens) text.substring(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""

    private fun internCurrent(): String =
        if (tokenCursor < totalTokens) interner.intern(text, tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""

    private fun isCommentKind(kind: Int): Boolean = kind == KotlinTokenKind.COMMENT || kind == KotlinTokenKind.DOC_COMMENT
    private fun isIdentifierLike(kind: Int): Boolean = kind == KotlinTokenKind.IDENT || isSoftKeyword(kind)
    private fun isSoftKeyword(kind: Int): Boolean = kind in KotlinTokenKind.KW_DATA..KotlinTokenKind.KW_CONTEXT
    private fun isModifierKeyword(kind: Int): Boolean = kind in KotlinTokenKind.KW_DATA..KotlinTokenKind.KW_CONST ||
        kind == KotlinTokenKind.KW_LATEINIT || kind == KotlinTokenKind.KW_EXTERNAL || kind == KotlinTokenKind.KW_EXPECT ||
        kind == KotlinTokenKind.KW_ACTUAL || kind == KotlinTokenKind.KW_VARARG

    private fun addImport(ref: AstImportRef) {
        val list = imports ?: ArrayList<AstImportRef>(8).also { imports = it }
        list.add(ref)
    }

    private fun reportError(range: TextRange, code: String, message: String, expected: List<String> = emptyList()) {
        val list = diagnostics ?: ArrayList<AstDiagnostic>(8).also { diagnostics = it }
        if (list.size < options.maxDiagnostics) {
            list.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
        }
    }

    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }

    private companion object {
        const val CST_PROGRAM: Int = 1
        const val CST_CLASS: Int = 2
        const val CST_FUNCTION: Int = 3

        const val FOLD_BLOCK: Int = 0
        const val FOLD_CLASS: Int = 1
        const val FOLD_FUNCTION: Int = 2

        val LIST_DATA = listOf("data")
        val LIST_SEALED = listOf("sealed")
        val LIST_VALUE = listOf("value")
        val LIST_INLINE = listOf("inline")
        val LIST_INNER = listOf("inner")
        val LIST_ENUM = listOf("enum")
        val LIST_ANNOTATION = listOf("annotation")
        val LIST_OPEN = listOf("open")
        val LIST_ABSTRACT = listOf("abstract")
        val LIST_FINAL = listOf("final")
        val LIST_OVERRIDE = listOf("override")
        val LIST_PUBLIC = listOf("public")
        val LIST_PRIVATE = listOf("private")
        val LIST_PROTECTED = listOf("protected")
        val LIST_INTERNAL = listOf("internal")
        val LIST_COMPANION = listOf("companion")
        val LIST_SUSPEND = listOf("suspend")
        val LIST_CONST = listOf("const")
        val LIST_FUN = listOf("fun")
    }
}
