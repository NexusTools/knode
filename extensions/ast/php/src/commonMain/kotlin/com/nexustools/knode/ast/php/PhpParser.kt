package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.lex.CanonicalKeyInterner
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

internal class PhpParser(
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
        tokenKinds = IntArray(tokens.size + 1) { if (it < tokens.size) tokens.kindAt(it) else PhpTokenKind.EOF },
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
    private val canonicalInterner = CanonicalKeyInterner(interner)
    private val canonicalSeparatedCache = HashMap<String, String>(64)
    private val canonicalConstCache = HashMap<String, String>(32)
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null
    private val hasBudget: Boolean = options.budgetCheck != null
    private val collectComments: Boolean = options.collectComments

    private var diagnostics: ArrayList<AstDiagnostic>? = null
    private val outlineSymbols = ArrayList<AstOutlineSymbol>((totalTokens / 24).coerceAtLeast(8))
    private var imports: ArrayList<AstImportRef>? = null
    private val exports = ArrayList<AstExportRef>((totalTokens / 32).coerceAtLeast(8))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 8).coerceAtLeast(16))

    private val initialFoldCap = (totalTokens / 24).coerceAtLeast(16)
    private var foldStarts = IntArray(initialFoldCap)
    private var foldEnds = IntArray(initialFoldCap)
    private var foldKinds = IntArray(initialFoldCap)
    private var foldNames = arrayOfNulls<String>(initialFoldCap)
    private var closeOrder = IntArray(initialFoldCap)
    private var foldCount: Int = 0
    private var closeCount: Int = 0

    private var fallbackCommentFoldIndices: IntArray? = null
    private var fallbackCommentFoldCount: Int = 0

    private var tokenCursor: Int = 0
    private var curKind: Int = PhpTokenKind.EOF
    private var currentNamespace: String = ""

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
        val topNodes = ArrayList<PhpAstNode>(((endTokenIdx - startTokenIdx) / 32).coerceAtLeast(8))

        emitLexDiagnostics(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            if (hasBudget) checkBudget()
            val prevCursor = tokenCursor
            when (curKind) {
                PhpTokenKind.INLINE_HTML, PhpTokenKind.OPEN_TAG, PhpTokenKind.OPEN_TAG_ECHO, PhpTokenKind.CLOSE_TAG -> {
                    advanceToken(endTokenIdx)
                }
                else -> {
                    val node = parseTopLevelItem(endTokenIdx, outlineSymbols)
                    if (node != null) topNodes.add(node)
                }
            }
            if (tokenCursor == prevCursor) {
                reportError(currentRange(), "PHP_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "PHP_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
        }

        if (rootCst >= 0 && cst != null) cst.finishNode(rootEndOffset)

        val resolvedFolds = resolveFoldingRanges()

        return AstParseResult(
            languageId = "php",
            document = doc,
            program = AstProgram(doc, "php", topNodes, TextRange.of(rootStartOffset, rootEndOffset)),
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
            if ((flags and PhpTokenKind.FLAG_UNTERMINATED) != 0 || kind == PhpTokenKind.INVALID) {
                emitLexDiagnosticForToken(i)
            }
            if ((kind == PhpTokenKind.COMMENT || kind == PhpTokenKind.DOC_COMMENT) &&
                (flags and PhpTokenKind.FLAG_MULTILINE) != 0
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
        if ((flags and PhpTokenKind.FLAG_UNTERMINATED) != 0) {
            val msg = if (kind == PhpTokenKind.COMMENT || kind == PhpTokenKind.DOC_COMMENT) {
                "Unterminated block comment"
            } else {
                "Unterminated PHP string or heredoc/nowdoc"
            }
            reportError(range, "PHP_UNTERMINATED_LITERAL", msg)
        } else if (kind == PhpTokenKind.INVALID) {
            reportError(range, "PHP_INVALID_TOKEN", "Unexpected character '${text.substring(tokenStarts[i], tokenEnds[i])}'")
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
            closeOrder = closeOrder.copyOf(newCap)
        }
        foldStarts[slot] = startOffset
        foldCount = slot + 1
        return slot
    }

    private fun closeFold(slot: Int, endOffset: Int, kindId: Int, name: String?) {
        foldEnds[slot] = endOffset
        foldKinds[slot] = kindId
        foldNames[slot] = name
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
        var lineCap = (limit ushr 5).coerceAtLeast(16)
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
                    out.add(buildAstFoldingRange(foldStarts[i], foldEnds[i], sl, el, foldKinds[i], foldNames[i]))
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
                    out.add(buildAstFoldingRange(aStart, foldEnds[ai], sl, el, foldKinds[ai], foldNames[ai]))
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
                out.add(buildAstFoldingRange(foldStarts[ai], foldEnds[ai], sl, el, foldKinds[ai], foldNames[ai]))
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
        name: String?
    ): AstFoldingRange {
        val range = TextRange.of(startOffset, endOffset)
        return when (kindId) {
            FOLD_CLASS -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "class ${name ?: ""} { ... }")
            FOLD_INTERFACE -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "interface ${name ?: ""} { ... }")
            FOLD_TRAIT -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "trait ${name ?: ""} { ... }")
            FOLD_ENUM -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "enum ${name ?: ""} { ... }")
            FOLD_METHOD -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "${name ?: ""}(...)")
            FOLD_FUNCTION -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "function ${name ?: ""}(...)")
            FOLD_NAMESPACE -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.REGION, "namespace ${name ?: ""}")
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

    private fun canonicalizeSeparatedCached(name: String): String {
        val cached = canonicalSeparatedCache[name]
        if (cached != null) return cached
        val res = canonicalInterner.canonicalizeSeparatedLower(name)
        canonicalSeparatedCache[name] = res
        return res
    }

    private fun canonicalizeConstCached(name: String): String {
        val cached = canonicalConstCache[name]
        if (cached != null) return cached
        val res = canonicalInterner.canonicalizePrefixLowerLeafExact(name)
        canonicalConstCache[name] = res
        return res
    }

    private fun parseTopLevelItem(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): PhpAstNode? {
        if (collectComments && isCommentKind(curKind)) {
            val isDoc = curKind == PhpTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return PhpAstNode.CommentNode(isDoc, r)
        }
        val attributes = parseAttributes(limit)
        if (tokenCursor >= limit) return null
        val start = currentStart()

        var isAbstract = false
        var isFinal = false
        var isReadonly = false
        while (tokenCursor < limit) {
            when (curKind) {
                PhpTokenKind.KW_ABSTRACT -> {
                    isAbstract = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_FINAL -> {
                    isFinal = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_READONLY -> {
                    if (peekNonCommentKind(1, limit) == PhpTokenKind.KW_CLASS) {
                        isReadonly = true
                        advanceToken(limit)
                    } else break
                }
                else -> break
            }
        }

        return when (curKind) {
            PhpTokenKind.KW_NAMESPACE -> parseNamespaceDecl(limit, targetOutline, start)
            PhpTokenKind.KW_USE -> parseUseDecl(limit)
            PhpTokenKind.KW_CLASS -> parseClassDecl(limit, isAbstract, isFinal, isReadonly, attributes, targetOutline, start)
            PhpTokenKind.KW_INTERFACE -> parseInterfaceDecl(limit, attributes, targetOutline, start)
            PhpTokenKind.KW_TRAIT -> parseTraitDecl(limit, attributes, targetOutline, start)
            PhpTokenKind.KW_ENUM -> parseEnumDecl(limit, attributes, targetOutline, start)
            PhpTokenKind.KW_FUNCTION -> parseFunctionDecl(limit, attributes, targetOutline, start)
            PhpTokenKind.KW_CONST -> parseTopConstDecl(limit, attributes, targetOutline, start)
            else -> parseStatement(limit, targetOutline)
        }
    }

    private fun parseAttributes(limit: Int): List<String> {
        if (curKind != PhpTokenKind.ATTR_START) return emptyList()
        var single: String? = null
        var list: ArrayList<String>? = null
        while (tokenCursor < limit && curKind == PhpTokenKind.ATTR_START) {
            advanceToken(limit) // #[
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACKET) {
                val attrStart = currentStart()
                val name = parseQualifiedNameText(limit)
                if (name.isNotEmpty()) {
                    if (single == null && list == null) single = name
                    else (list ?: ArrayList<String>(4).also { it.add(single!!); list = it }).add(name)
                }
                if (curKind == PhpTokenKind.LPAREN) {
                    skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                }
                if (curKind == PhpTokenKind.COMMA) {
                    advanceToken(limit)
                } else if (curKind != PhpTokenKind.RBRACKET) {
                    if (currentStart() == attrStart) advanceToken(limit)
                }
            }
            if (curKind == PhpTokenKind.RBRACKET) {
                advanceToken(limit)
            } else {
                reportError(currentRange(), "PHP_EXPECTED_RBRACKET", "Expected ']' closing attribute", listOf("]"))
            }
            advancePastComments(limit)
        }
        return list ?: if (single != null) listOf(single) else emptyList()
    }

    private fun parseNamespaceDecl(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        advanceToken(limit) // namespace
        val selStart = currentStart()
        val nsName = parseQualifiedNameText(limit)
        val selRange = TextRange.of(selStart, previousEnd(selStart))
        val prevNs = currentNamespace
        currentNamespace = nsName
        val canonicalKey = if (nsName.isEmpty()) "" else canonicalizeSeparatedCached(nsName)

        if (curKind == PhpTokenKind.LBRACE) {
            val foldSlot = openFold(declStart)
            var members: ArrayList<PhpAstNode>? = null
            var memberOutlines: ArrayList<AstOutlineSymbol>? = null
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                val prev = tokenCursor
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                parseTopLevelItem(limit, mo)?.let {
                    (members ?: ArrayList<PhpAstNode>(4).also { members = it }).add(it)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == PhpTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
            currentNamespace = prevNs
            val range = TextRange.of(declStart, previousEnd(declStart))
            closeFold(foldSlot, range.end, FOLD_NAMESPACE, nsName)
            targetOutline?.add(AstOutlineSymbol(nsName.ifEmpty { "<global>" }, "namespace", AstOutlineSymbolKind.NAMESPACE, range, selRange, memberOutlines ?: emptyList()))
            return PhpAstNode.NamespaceDecl(nsName, canonicalKey, selRange, members ?: emptyList(), isBraced = true, range = range)
        } else {
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(declStart, previousEnd(declStart))
            targetOutline?.add(AstOutlineSymbol(nsName, "namespace", AstOutlineSymbolKind.NAMESPACE, range, selRange))
            return PhpAstNode.NamespaceDecl(nsName, canonicalKey, selRange, emptyList(), isBraced = false, range = range)
        }
    }

    private fun parseUseDecl(limit: Int): PhpAstNode {
        val start = currentStart()
        advanceToken(limit) // use
        var useKind = "class"
        if (curKind == PhpTokenKind.KW_FUNCTION) {
            useKind = "function"
            advanceToken(limit)
        } else if (curKind == PhpTokenKind.KW_CONST) {
            useKind = "const"
            advanceToken(limit)
        }

        val items = ArrayList<PhpAstNode.UseDecl>(2)
        while (tokenCursor < limit) {
            val itemStart = currentStart()
            val prefix = parseQualifiedNameText(limit)
            if (curKind == PhpTokenKind.BACKSLASH && peekNonCommentKind(1, limit) == PhpTokenKind.LBRACE) {
                advanceToken(limit) // backslash
                pushOpenBracket(tokenCursor, '{')
                advanceToken(limit) // {
                while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                    var subKind = useKind
                    if (curKind == PhpTokenKind.KW_FUNCTION) {
                        subKind = "function"
                        advanceToken(limit)
                    } else if (curKind == PhpTokenKind.KW_CONST) {
                        subKind = "const"
                        advanceToken(limit)
                    }
                    val subStart = currentStart()
                    val subName = parseQualifiedNameText(limit)
                    var alias: String? = null
                    if (curKind == PhpTokenKind.KW_AS) {
                        advanceToken(limit)
                        if (isIdentifierLike(curKind)) {
                            alias = internCurrent()
                            advanceToken(limit)
                        }
                    }
                    val full = if (prefix.isEmpty()) subName else "$prefix\\$subName"
                    val key = canonicalizeForUseKind(full, subKind)
                    val r = TextRange.of(subStart, previousEnd(subStart))
                    addImport(AstImportRef(full, r, alias = alias))
                    items.add(PhpAstNode.UseDecl(full, key, alias, subKind, r))
                    if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else if (curKind != PhpTokenKind.RBRACE) break
                }
                if (curKind == PhpTokenKind.RBRACE) {
                    popCloseBracket(tokenCursor, '{', '}')
                    advanceToken(limit)
                }
            } else if (prefix.isNotEmpty()) {
                var alias: String? = null
                if (curKind == PhpTokenKind.KW_AS) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        alias = internCurrent()
                        advanceToken(limit)
                    }
                }
                val key = canonicalizeForUseKind(prefix, useKind)
                val r = TextRange.of(itemStart, previousEnd(itemStart))
                addImport(AstImportRef(prefix, r, alias = alias))
                items.add(PhpAstNode.UseDecl(prefix, key, alias, useKind, r))
            }
            if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else break
        }
        consumeOptionalSemicolon(limit)
        val totalRange = TextRange.of(start, previousEnd(start))
        return if (items.size == 1) items[0].copy(range = totalRange)
        else PhpAstNode.StatementNode("UseGroup", items, totalRange)
    }

    private fun canonicalizeForUseKind(name: String, useKind: String): String =
        if (useKind == "const") canonicalizeConstCached(name) else canonicalizeSeparatedCached(name)

    private fun qualifyWithNamespace(shortName: String): String =
        if (currentNamespace.isEmpty()) shortName else "$currentNamespace\\$shortName"

    private fun parseClassDecl(
        limit: Int,
        isAbstract: Boolean,
        isFinal: Boolean,
        isReadonly: Boolean,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_CLASS, declStart) else -1
        val foldSlot = openFold(declStart)
        advanceToken(limit) // class
        var name = "<anonymous>"
        var selRange = TextRange.of(declStart, currentEnd())
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        var superClass: String? = null
        if (curKind == PhpTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            superClass = parseQualifiedNameText(limit).ifEmpty { null }
        }
        var implementsList: ArrayList<String>? = null
        if (curKind == PhpTokenKind.KW_IMPLEMENTS) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.LBRACE) {
                val impl = parseQualifiedNameText(limit)
                if (impl.isNotEmpty()) {
                    (implementsList ?: ArrayList<String>(2).also { implementsList = it }).add(impl)
                }
                if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        var members: ArrayList<PhpAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == PhpTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                val prev = tokenCursor
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                parseClassMember(limit, mo)?.let {
                    (members ?: ArrayList<PhpAstNode>(4).also { members = it }).add(it)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == PhpTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "PHP_EXPECTED_RBRACE", "Expected '}' closing class '$name'", listOf("}"))
            }
        } else {
            reportError(currentRange(), "PHP_EXPECTED_LBRACE", "Expected '{' for class '$name'", listOf("{"))
        }

        val qualified = qualifyWithNamespace(name)
        val canonicalKey = canonicalizeSeparatedCached(qualified)
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_CLASS, name)
        exports.add(AstExportRef(qualified, range))
        targetOutline?.add(
            AstOutlineSymbol(
                name = name,
                detail = if (superClass != null) "extends $superClass" else null,
                kind = AstOutlineSymbolKind.CLASS,
                range = range,
                selectionRange = selRange,
                children = memberOutlines ?: emptyList()
            )
        )
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return PhpAstNode.ClassDecl(name, canonicalKey, selRange, superClass, implementsList ?: emptyList(), members ?: emptyList(), isAbstract, isFinal, isReadonly, attributes, range)
    }

    private fun parseInterfaceDecl(
        limit: Int,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        val foldSlot = openFold(declStart)
        advanceToken(limit) // interface
        var name = "<anonymous>"
        var selRange = TextRange.of(declStart, currentEnd())
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        var extendsList: ArrayList<String>? = null
        if (curKind == PhpTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.LBRACE) {
                val ext = parseQualifiedNameText(limit)
                if (ext.isNotEmpty()) {
                    (extendsList ?: ArrayList<String>(2).also { extendsList = it }).add(ext)
                }
                if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        var members: ArrayList<PhpAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == PhpTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                val prev = tokenCursor
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                parseClassMember(limit, mo)?.let {
                    (members ?: ArrayList<PhpAstNode>(4).also { members = it }).add(it)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == PhpTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val qualified = qualifyWithNamespace(name)
        val canonicalKey = canonicalizeSeparatedCached(qualified)
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_INTERFACE, name)
        exports.add(AstExportRef(qualified, range))
        targetOutline?.add(AstOutlineSymbol(name, "interface", AstOutlineSymbolKind.INTERFACE, range, selRange, memberOutlines ?: emptyList()))
        return PhpAstNode.InterfaceDecl(name, canonicalKey, selRange, extendsList ?: emptyList(), members ?: emptyList(), attributes, range)
    }

    private fun parseTraitDecl(
        limit: Int,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        val foldSlot = openFold(declStart)
        advanceToken(limit) // trait
        var name = "<anonymous>"
        var selRange = TextRange.of(declStart, currentEnd())
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        var members: ArrayList<PhpAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == PhpTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                val prev = tokenCursor
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                parseClassMember(limit, mo)?.let {
                    (members ?: ArrayList<PhpAstNode>(4).also { members = it }).add(it)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == PhpTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val canonicalKey = canonicalizeSeparatedCached(qualifyWithNamespace(name))
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_TRAIT, name)
        targetOutline?.add(AstOutlineSymbol(name, "trait", AstOutlineSymbolKind.TRAIT, range, selRange, memberOutlines ?: emptyList()))
        return PhpAstNode.TraitDecl(name, canonicalKey, selRange, members ?: emptyList(), attributes, range)
    }

    private fun parseEnumDecl(
        limit: Int,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        val foldSlot = openFold(declStart)
        advanceToken(limit) // enum
        var name = "<anonymous>"
        var selRange = TextRange.of(declStart, currentEnd())
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        var backingType: String? = null
        if (curKind == PhpTokenKind.COLON) {
            advanceToken(limit)
            if (isIdentifierLike(curKind)) {
                backingType = internCurrent()
                advanceToken(limit)
            }
        }
        var implementsList: ArrayList<String>? = null
        if (curKind == PhpTokenKind.KW_IMPLEMENTS) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.LBRACE) {
                val impl = parseQualifiedNameText(limit)
                if (impl.isNotEmpty()) {
                    (implementsList ?: ArrayList<String>(2).also { implementsList = it }).add(impl)
                }
                if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        var members: ArrayList<PhpAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == PhpTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                val prev = tokenCursor
                val mAttr = parseAttributes(limit)
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                if (curKind == PhpTokenKind.KW_CASE) {
                    val cStart = currentStart()
                    advanceToken(limit)
                    var cName = ""
                    var cSel = currentRange()
                    if (isIdentifierLike(curKind)) {
                        cName = internCurrent()
                        cSel = currentRange()
                        advanceToken(limit)
                    }
                    var hasVal = false
                    if (curKind == PhpTokenKind.ASSIGN) {
                        hasVal = true
                        advanceToken(limit)
                        parseExpression(limit)
                    }
                    consumeOptionalSemicolon(limit)
                    val cRange = TextRange.of(cStart, previousEnd(cStart))
                    (members ?: ArrayList<PhpAstNode>(4).also { members = it })
                        .add(PhpAstNode.EnumCaseDecl(cName, cSel, hasVal, mAttr, cRange))
                    mo.add(AstOutlineSymbol(cName, null, AstOutlineSymbolKind.ENUM_MEMBER, cRange, cSel))
                } else {
                    parseClassMember(limit, mo, preAttrs = mAttr)?.let {
                        (members ?: ArrayList<PhpAstNode>(4).also { members = it }).add(it)
                    }
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == PhpTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val qualified = qualifyWithNamespace(name)
        val canonicalKey = canonicalizeSeparatedCached(qualified)
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_ENUM, name)
        exports.add(AstExportRef(qualified, range))
        targetOutline?.add(AstOutlineSymbol(name, backingType?.let { "enum: $it" } ?: "enum", AstOutlineSymbolKind.ENUM, range, selRange, memberOutlines ?: emptyList()))
        return PhpAstNode.EnumDecl(name, canonicalKey, selRange, backingType, implementsList ?: emptyList(), members ?: emptyList(), attributes, range)
    }

    private fun parseClassMember(
        limit: Int,
        memberOutlines: MutableList<AstOutlineSymbol>,
        preAttrs: List<String> = emptyList()
    ): PhpAstNode? {
        val attributes = if (preAttrs.isNotEmpty()) preAttrs else parseAttributes(limit)
        if (curKind == PhpTokenKind.RBRACE) return null
        val start = currentStart()

        if (curKind == PhpTokenKind.KW_USE) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != PhpTokenKind.SEMI && curKind != PhpTokenKind.LBRACE) {
                advanceToken(limit)
            }
            if (curKind == PhpTokenKind.LBRACE) skipBalancedGroup(limit, PhpTokenKind.LBRACE, PhpTokenKind.RBRACE)
            else consumeOptionalSemicolon(limit)
            return PhpAstNode.StatementNode("TraitUse", range = TextRange.of(start, previousEnd(start)))
        }

        var visibility = "public"
        var setVisibility: String? = null
        var isStatic = false
        var isFinal = false
        var isAbstract = false
        var isReadonly = false

        loop@ while (tokenCursor < limit) {
            when (curKind) {
                PhpTokenKind.KW_PUBLIC, PhpTokenKind.KW_PROTECTED, PhpTokenKind.KW_PRIVATE -> {
                    val visText = when (curKind) {
                        PhpTokenKind.KW_PUBLIC -> "public"
                        PhpTokenKind.KW_PROTECTED -> "protected"
                        else -> "private"
                    }
                    advanceToken(limit)
                    if (curKind == PhpTokenKind.LPAREN && peekNonCommentKind(1, limit) == PhpTokenKind.KW_SET) {
                        advanceToken(limit) // (
                        advanceToken(limit) // set
                        if (curKind == PhpTokenKind.RPAREN) advanceToken(limit)
                        setVisibility = visText
                    } else {
                        visibility = visText
                    }
                }
                PhpTokenKind.KW_STATIC -> {
                    isStatic = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_FINAL -> {
                    isFinal = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_ABSTRACT -> {
                    isAbstract = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_READONLY -> {
                    isReadonly = true
                    advanceToken(limit)
                }
                PhpTokenKind.KW_VAR -> advanceToken(limit)
                else -> break@loop
            }
        }

        if (curKind == PhpTokenKind.KW_CONST) {
            advanceToken(limit)
            val cName = if (isIdentifierLike(curKind) || isKeywordToken(curKind)) {
                internCurrent().also { advanceToken(limit) }
            } else ""
            val selRange = TextRange.of(start, previousEnd(start))
            if (curKind == PhpTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
            consumeOptionalSemicolon(limit)
            val cRange = TextRange.of(start, previousEnd(start))
            val canonical = canonicalizeConstCached(cName)
            memberOutlines.add(AstOutlineSymbol(cName, "const", AstOutlineSymbolKind.CONSTANT, cRange, selRange))
            return PhpAstNode.ConstDecl(cName, canonical, selRange, visibility = visibility, isFinal = isFinal, attributes = attributes, range = cRange)
        }

        if (curKind == PhpTokenKind.KW_FUNCTION) {
            val foldSlot = openFold(start)
            advanceToken(limit)
            if (curKind == PhpTokenKind.AMP) advanceToken(limit)
            var mName = "<anonymous>"
            var selRange = currentRange()
            if (isIdentifierLike(curKind) || isKeywordToken(curKind)) {
                mName = internCurrent()
                selRange = currentRange()
                advanceToken(limit)
            }
            val params = parseParameterList(limit)
            var retType: String? = null
            if (curKind == PhpTokenKind.COLON) {
                advanceToken(limit)
                retType = parsePhpTypeText(limit)
            }
            val body = if (curKind == PhpTokenKind.LBRACE) {
                parseBlockStmt(limit, addFold = false)
            } else {
                consumeOptionalSemicolon(limit)
                null
            }
            val range = TextRange.of(start, body?.range?.end ?: previousEnd(start))
            val isCtor = mName.length == 11 && mName.equals("__construct", ignoreCase = true)
            val symKind = if (isCtor) AstOutlineSymbolKind.CONSTRUCTOR else AstOutlineSymbolKind.METHOD
            closeFold(foldSlot, range.end, FOLD_METHOD, mName)
            memberOutlines.add(AstOutlineSymbol(mName, retType, symKind, range, selRange))
            val canonical = canonicalizeSeparatedCached(mName)
            return PhpAstNode.MethodDecl(mName, canonical, selRange, params, retType, body, visibility, isStatic, isFinal, isAbstract, isCtor, attributes, range)
        }

        var typeText: String? = null
        if (curKind != PhpTokenKind.VARIABLE) {
            typeText = parsePhpTypeText(limit)
        }
        if (curKind == PhpTokenKind.VARIABLE) {
            val pName = internCurrent()
            val selRange = currentRange()
            advanceToken(limit)
            if (curKind == PhpTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
            var hasHooks = false
            var hookNames: ArrayList<String>? = null
            if (curKind == PhpTokenKind.LBRACE) {
                hasHooks = true
                pushOpenBracket(tokenCursor, '{')
                advanceToken(limit)
                while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
                    val prev = tokenCursor
                    if (curKind == PhpTokenKind.KW_GET || curKind == PhpTokenKind.KW_SET) {
                        val hName = if (curKind == PhpTokenKind.KW_GET) "get" else "set"
                        (hookNames ?: ArrayList<String>(2).also { hookNames = it }).add(hName)
                        advanceToken(limit)
                        if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                        if (curKind == PhpTokenKind.DOUBLE_ARROW) {
                            advanceToken(limit)
                            parseExpression(limit)
                            consumeOptionalSemicolon(limit)
                        } else if (curKind == PhpTokenKind.LBRACE) {
                            parseBlockStmt(limit)
                        }
                    } else {
                        advanceToken(limit)
                    }
                    if (tokenCursor == prev) advanceToken(limit)
                }
                if (curKind == PhpTokenKind.RBRACE) {
                    popCloseBracket(tokenCursor, '{', '}')
                    advanceToken(limit)
                }
            } else {
                consumeOptionalSemicolon(limit)
            }
            val range = TextRange.of(start, previousEnd(start))
            memberOutlines.add(AstOutlineSymbol(pName, typeText, AstOutlineSymbolKind.PROPERTY, range, selRange))
            return PhpAstNode.PropertyDecl(pName, selRange, typeText, visibility, setVisibility, isReadonly, isStatic, hasHooks, hookNames ?: emptyList(), attributes, range)
        }

        advanceToken(limit)
        return null
    }

    private fun parseFunctionDecl(
        limit: Int,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_FUNCTION, declStart) else -1
        advanceToken(limit) // function
        var returnsByRef = false
        if (curKind == PhpTokenKind.AMP) {
            returnsByRef = true
            advanceToken(limit)
        }
        // Closure `function (...) use (...) { ... }`
        if (curKind == PhpTokenKind.LPAREN) {
            val params = parseParameterList(limit)
            if (curKind == PhpTokenKind.KW_USE) {
                advanceToken(limit)
                if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
            }
            var ret: String? = null
            if (curKind == PhpTokenKind.COLON) {
                advanceToken(limit)
                ret = parsePhpTypeText(limit)
            }
            val body = if (curKind == PhpTokenKind.LBRACE) parseBlockStmt(limit) else null
            val range = TextRange.of(declStart, body?.range?.end ?: previousEnd(declStart))
            if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
            return PhpAstNode.FunctionDecl("<closure>", "", TextRange.of(declStart, declStart), params, ret, returnsByRef, body, attributes, range)
        }

        val foldSlot = openFold(declStart)
        var name = "<anonymous>"
        var selRange = currentRange()
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val params = parseParameterList(limit)
        var returnType: String? = null
        if (curKind == PhpTokenKind.COLON) {
            advanceToken(limit)
            returnType = parsePhpTypeText(limit)
        }
        val body = if (curKind == PhpTokenKind.LBRACE) parseBlockStmt(limit, addFold = false) else {
            consumeOptionalSemicolon(limit)
            null
        }
        val range = TextRange.of(declStart, body?.range?.end ?: previousEnd(declStart))
        val qualified = qualifyWithNamespace(name)
        val canonicalKey = canonicalizeSeparatedCached(qualified)
        closeFold(foldSlot, range.end, FOLD_FUNCTION, name)
        exports.add(AstExportRef(qualified, range))
        targetOutline?.add(AstOutlineSymbol(name, returnType, AstOutlineSymbolKind.FUNCTION, range, selRange))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return PhpAstNode.FunctionDecl(name, canonicalKey, selRange, params, returnType, returnsByRef, body, attributes, range)
    }

    private fun parseTopConstDecl(
        limit: Int,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): PhpAstNode {
        advanceToken(limit) // const
        var name = ""
        var selRange = currentRange()
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        if (curKind == PhpTokenKind.ASSIGN) {
            advanceToken(limit)
            parseExpression(limit)
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        val qualified = qualifyWithNamespace(name)
        val canonicalKey = canonicalizeConstCached(qualified)
        exports.add(AstExportRef(qualified, range))
        targetOutline?.add(AstOutlineSymbol(name, "const", AstOutlineSymbolKind.CONSTANT, range, selRange))
        return PhpAstNode.ConstDecl(name, canonicalKey, selRange, attributes = attributes, range = range)
    }

    private fun parseParameterList(limit: Int): List<PhpAstNode.ParameterDecl> {
        if (curKind != PhpTokenKind.LPAREN) return emptyList()
        if (peekNonCommentKind(1, limit) == PhpTokenKind.RPAREN) {
            pushOpenBracket(tokenCursor, '(')
            advanceToken(limit)
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
            return emptyList()
        }
        var singleParam: PhpAstNode.ParameterDecl? = null
        var params: ArrayList<PhpAstNode.ParameterDecl>? = null
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != PhpTokenKind.RPAREN) {
            val pStart = currentStart()
            val attrs = parseAttributes(limit)
            var visibility: String? = null
            var isReadonly = false
            while (tokenCursor < limit) {
                when (curKind) {
                    PhpTokenKind.KW_PUBLIC, PhpTokenKind.KW_PROTECTED, PhpTokenKind.KW_PRIVATE -> {
                        visibility = when (curKind) {
                            PhpTokenKind.KW_PUBLIC -> "public"
                            PhpTokenKind.KW_PROTECTED -> "protected"
                            else -> "private"
                        }
                        advanceToken(limit)
                        if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                    }
                    PhpTokenKind.KW_READONLY -> {
                        isReadonly = true
                        advanceToken(limit)
                    }
                    else -> break
                }
            }
            var typeText: String? = null
            if (curKind != PhpTokenKind.VARIABLE && curKind != PhpTokenKind.AMP && curKind != PhpTokenKind.ELLIPSIS) {
                typeText = parsePhpTypeText(limit)
            }
            var isByRef = false
            var isVariadic = false
            if (curKind == PhpTokenKind.AMP) {
                isByRef = true
                advanceToken(limit)
            }
            if (curKind == PhpTokenKind.ELLIPSIS) {
                isVariadic = true
                advanceToken(limit)
            }
            if (curKind == PhpTokenKind.VARIABLE) {
                val pName = internCurrent()
                val pSel = currentRange()
                advanceToken(limit)
                var hasDefault = false
                if (curKind == PhpTokenKind.ASSIGN) {
                    hasDefault = true
                    advanceToken(limit)
                    parseExpression(limit)
                }
                val pDecl = PhpAstNode.ParameterDecl(pName, typeText, visibility, isReadonly, isVariadic, isByRef, hasDefault, attrs, pSel, TextRange.of(pStart, previousEnd(pStart)))
                if (singleParam == null && params == null) {
                    singleParam = pDecl
                } else {
                    val list = params ?: ArrayList<PhpAstNode.ParameterDecl>(4).also { it.add(singleParam!!); params = it }
                    list.add(pDecl)
                }
            } else {
                advanceToken(limit)
            }
            if (curKind == PhpTokenKind.COMMA) advanceToken(limit) else if (curKind != PhpTokenKind.RPAREN) break
        }
        if (curKind == PhpTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "PHP_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params ?: if (singleParam != null) listOf(singleParam) else emptyList()
    }

    private fun parsePhpTypeText(limit: Int): String? {
        val start = currentStart()
        var paren = 0
        var consumed = false
        while (tokenCursor < limit) {
            val k = curKind
            if (k == PhpTokenKind.LPAREN) {
                paren++
                consumed = true
                advanceToken(limit)
            } else if (k == PhpTokenKind.RPAREN) {
                if (paren > 0) {
                    paren--
                    advanceToken(limit)
                } else break
            } else if (k == PhpTokenKind.QUESTION || k == PhpTokenKind.BACKSLASH ||
                k == PhpTokenKind.PIPE || k == PhpTokenKind.AMP ||
                k == PhpTokenKind.IDENT || k == PhpTokenKind.KW_ARRAY || k == PhpTokenKind.KW_CALLABLE ||
                k == PhpTokenKind.KW_STATIC || k == PhpTokenKind.KW_SELF || k == PhpTokenKind.KW_PARENT ||
                k == PhpTokenKind.KW_NULL || k == PhpTokenKind.KW_FALSE || k == PhpTokenKind.KW_TRUE
            ) {
                if (k == PhpTokenKind.AMP && peekNonCommentKind(1, limit) == PhpTokenKind.VARIABLE) break
                consumed = true
                advanceToken(limit)
            } else {
                break
            }
        }
        val end = previousEnd(start)
        return if (consumed && end > start) interner.intern(text, start, end) else null
    }

    private fun parseQualifiedNameText(limit: Int): String {
        val start = currentStart()
        var consumed = false
        if (curKind == PhpTokenKind.KW_NAMESPACE && peekNonCommentKind(1, limit) == PhpTokenKind.BACKSLASH) {
            consumed = true
            advanceToken(limit)
        }
        while (tokenCursor < limit) {
            val k = curKind
            if (k == PhpTokenKind.BACKSLASH || isIdentifierLike(k) || (consumed && isKeywordToken(k))) {
                if (k == PhpTokenKind.BACKSLASH && peekNonCommentKind(1, limit) == PhpTokenKind.LBRACE) {
                    break
                }
                consumed = true
                advanceToken(limit)
            } else {
                break
            }
        }
        val end = previousEnd(start)
        return if (consumed && end > start) interner.intern(text, start, end) else ""
    }

    private fun parseBlockStmt(limit: Int, addFold: Boolean = true): PhpAstNode.BlockStmt {
        val start = currentStart()
        val foldSlot = if (addFold) openFold(start) else -1
        var singleStmt: PhpAstNode? = null
        var stmts: ArrayList<PhpAstNode>? = null
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != PhpTokenKind.RBRACE) {
            val prev = tokenCursor
            when (curKind) {
                PhpTokenKind.CLOSE_TAG, PhpTokenKind.OPEN_TAG, PhpTokenKind.OPEN_TAG_ECHO, PhpTokenKind.INLINE_HTML -> advanceToken(limit)
                else -> parseTopLevelItem(limit, null)?.let {
                    if (singleStmt == null && stmts == null) {
                        singleStmt = it
                    } else {
                        val list = stmts ?: ArrayList<PhpAstNode>(4).also { l -> l.add(singleStmt!!); stmts = l }
                        list.add(it)
                    }
                }
            }
            if (tokenCursor == prev) advanceToken(limit)
        }
        if (curKind == PhpTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "PHP_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val range = TextRange.of(start, previousEnd(start))
        if (foldSlot >= 0) closeFold(foldSlot, range.end, FOLD_BLOCK, null)
        val resultStmts = stmts ?: if (singleStmt != null) listOf(singleStmt) else emptyList()
        return PhpAstNode.BlockStmt(resultStmts, range)
    }

    private fun parseStatement(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): PhpAstNode? {
        val start = currentStart()
        return when (curKind) {
            PhpTokenKind.LBRACE -> parseBlockStmt(limit)
            PhpTokenKind.SEMI -> {
                val r = currentRange()
                advanceToken(limit)
                PhpAstNode.StatementNode("Empty", range = r)
            }
            PhpTokenKind.KW_IF -> {
                advanceToken(limit)
                if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                val body = if (curKind == PhpTokenKind.LBRACE) parseBlockStmt(limit) else parseStatement(limit, targetOutline)
                PhpAstNode.StatementNode("If", if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            PhpTokenKind.KW_FOREACH, PhpTokenKind.KW_FOR, PhpTokenKind.KW_WHILE -> {
                val name = when (curKind) {
                    PhpTokenKind.KW_FOREACH -> "foreach"
                    PhpTokenKind.KW_FOR -> "for"
                    else -> "while"
                }
                advanceToken(limit)
                if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                val body = if (curKind == PhpTokenKind.LBRACE) parseBlockStmt(limit) else parseStatement(limit, targetOutline)
                PhpAstNode.StatementNode(name, if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            PhpTokenKind.KW_TRY -> {
                advanceToken(limit)
                val children = ArrayList<PhpAstNode>(3)
                if (curKind == PhpTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                while (curKind == PhpTokenKind.KW_CATCH) {
                    advanceToken(limit)
                    if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                    if (curKind == PhpTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                }
                if (curKind == PhpTokenKind.KW_FINALLY) {
                    advanceToken(limit)
                    if (curKind == PhpTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                }
                PhpAstNode.StatementNode("Try", children, TextRange.of(start, previousEnd(start)))
            }
            PhpTokenKind.KW_RETURN, PhpTokenKind.KW_THROW, PhpTokenKind.KW_ECHO -> {
                val stmtType = when (curKind) {
                    PhpTokenKind.KW_RETURN -> "return"
                    PhpTokenKind.KW_THROW -> "throw"
                    else -> "echo"
                }
                advanceToken(limit)
                if (curKind != PhpTokenKind.SEMI && curKind != PhpTokenKind.CLOSE_TAG) {
                    parseExpression(limit)
                }
                consumeOptionalSemicolon(limit)
                PhpAstNode.StatementNode(stmtType, range = TextRange.of(start, previousEnd(start)))
            }
            else -> {
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                expr
            }
        }
    }

    private fun parseExpression(limit: Int): PhpAstNode {
        val start = currentStart()
        var singleChild: PhpAstNode? = null
        var children: ArrayList<PhpAstNode>? = null
        var paren = 0
        var bracket = 0
        while (tokenCursor < limit) {
            val k = curKind
            if (paren == 0 && bracket == 0 && (k == PhpTokenKind.SEMI || k == PhpTokenKind.COMMA ||
                    k == PhpTokenKind.RPAREN || k == PhpTokenKind.RBRACKET || k == PhpTokenKind.RBRACE ||
                    k == PhpTokenKind.CLOSE_TAG || k == PhpTokenKind.COLON)
            ) {
                break
            }
            when (k) {
                PhpTokenKind.LPAREN -> {
                    pushOpenBracket(tokenCursor, '(')
                    paren++
                    advanceToken(limit)
                }
                PhpTokenKind.RPAREN -> {
                    popCloseBracket(tokenCursor, '(', ')')
                    paren--
                    advanceToken(limit)
                }
                PhpTokenKind.LBRACKET -> {
                    pushOpenBracket(tokenCursor, '[')
                    bracket++
                    advanceToken(limit)
                }
                PhpTokenKind.RBRACKET -> {
                    popCloseBracket(tokenCursor, '[', ']')
                    bracket--
                    advanceToken(limit)
                }
                PhpTokenKind.LBRACE -> {
                    val b = parseBlockStmt(limit)
                    if (singleChild == null && children == null) singleChild = b
                    else (children ?: ArrayList<PhpAstNode>(2).also { it.add(singleChild!!); children = it }).add(b)
                }
                PhpTokenKind.KW_MATCH -> {
                    val mStart = currentStart()
                    advanceToken(limit)
                    if (curKind == PhpTokenKind.LPAREN) skipBalancedGroup(limit, PhpTokenKind.LPAREN, PhpTokenKind.RPAREN)
                    if (curKind == PhpTokenKind.LBRACE) skipBalancedGroup(limit, PhpTokenKind.LBRACE, PhpTokenKind.RBRACE)
                    val node = PhpAstNode.ExpressionNode("Match", range = TextRange.of(mStart, previousEnd(mStart)))
                    if (singleChild == null && children == null) singleChild = node
                    else (children ?: ArrayList<PhpAstNode>(2).also { it.add(singleChild!!); children = it }).add(node)
                }
                PhpTokenKind.KW_FN -> {
                    val fnStart = currentStart()
                    advanceToken(limit)
                    parseParameterList(limit)
                    if (curKind == PhpTokenKind.COLON) {
                        advanceToken(limit)
                        parsePhpTypeText(limit)
                    }
                    if (curKind == PhpTokenKind.DOUBLE_ARROW) advanceToken(limit)
                    val body = parseExpression(limit)
                    val node = PhpAstNode.ExpressionNode("ArrowFunction", listOf(body), TextRange.of(fnStart, body.range.end))
                    if (singleChild == null && children == null) singleChild = node
                    else (children ?: ArrayList<PhpAstNode>(2).also { it.add(singleChild!!); children = it }).add(node)
                }
                PhpTokenKind.KW_FUNCTION -> {
                    val fn = parseFunctionDecl(limit, emptyList(), null, currentStart())
                    if (singleChild == null && children == null) singleChild = fn
                    else (children ?: ArrayList<PhpAstNode>(2).also { it.add(singleChild!!); children = it }).add(fn)
                }
                else -> advanceToken(limit)
            }
        }
        val childList = children ?: if (singleChild != null) listOf(singleChild) else emptyList()
        return PhpAstNode.ExpressionNode("Expr", childList, TextRange.of(start, previousEnd(start)))
    }

    private fun skipBalancedGroup(limit: Int, openKind: Int, closeKind: Int) {
        if (curKind != openKind) return
        val openChar = when (openKind) {
            PhpTokenKind.LPAREN -> '('
            PhpTokenKind.LBRACKET -> '['
            else -> '{'
        }
        val closeChar = when (closeKind) {
            PhpTokenKind.RPAREN -> ')'
            PhpTokenKind.RBRACKET -> ']'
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
        if (tokenCursor < limit && curKind == PhpTokenKind.SEMI) advanceToken(limit)
    }

    private fun pushOpenBracket(tokIdx: Int, openChar: Char) {
        if (bracketDepth == bracketStarts.size) {
            val newCap = bracketStarts.size shl 1
            bracketStarts = bracketStarts.copyOf(newCap)
            bracketEnds = bracketEnds.copyOf(newCap)
            bracketChars = bracketChars.copyOf(newCap)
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
        curKind = if (idx < limit) tokenKinds[idx] else PhpTokenKind.EOF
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
            curKind = if (idx < limit) tokenKinds[idx] else PhpTokenKind.EOF
        }
    }

    private fun peekNonCommentKind(offset: Int, limit: Int): Int {
        if (!hasComments) {
            val idx = tokenCursor + offset
            return if (idx < limit) tokenKinds[idx] else PhpTokenKind.EOF
        }
        var idx = tokenCursor
        var remaining = offset
        while (idx < limit) {
            val k = tokenKinds[idx]
            if (!isCommentKind(k)) {
                if (remaining == 0) return k
                remaining--
            }
            idx++
        }
        return PhpTokenKind.EOF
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

    private fun sliceCurrent(): String =
        if (tokenCursor < totalTokens) text.substring(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""

    private fun internCurrent(): String =
        if (tokenCursor < totalTokens) interner.intern(text, tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""

    private fun isCommentKind(kind: Int): Boolean = kind == PhpTokenKind.COMMENT || kind == PhpTokenKind.DOC_COMMENT
    private fun isIdentifierLike(kind: Int): Boolean = kind == PhpTokenKind.IDENT || kind == PhpTokenKind.KW_GET || kind == PhpTokenKind.KW_SET
    private fun isKeywordToken(kind: Int): Boolean = kind >= PhpTokenKind.KW_IF && kind < PhpTokenKind.EOF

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
        const val FOLD_INTERFACE: Int = 2
        const val FOLD_TRAIT: Int = 3
        const val FOLD_ENUM: Int = 4
        const val FOLD_METHOD: Int = 5
        const val FOLD_FUNCTION: Int = 6
        const val FOLD_NAMESPACE: Int = 7
    }
}
