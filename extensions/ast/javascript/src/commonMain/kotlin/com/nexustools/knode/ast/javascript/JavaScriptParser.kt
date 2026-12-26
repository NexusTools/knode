package com.nexustools.knode.ast.javascript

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

internal class JavaScriptParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions,
    private val languageId: String = "javascript",
    private val hasComments: Boolean = true,
    private val errorIndices: IntArray? = null,
    private val errorCount: Int = 0,
    private val commentFoldIndices: IntArray? = null,
    private val commentFoldCount: Int = 0
) {
    private val totalTokens: Int = tokens.size
    private val tokenKinds: IntArray = tokens.rawKinds()
    private val tokenStarts: IntArray = tokens.rawStarts()
    private val tokenEnds: IntArray = tokens.rawEnds()
    private val tokenFlags: IntArray = tokens.rawFlags()
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null
    private val hasBudget: Boolean = options.budgetCheck != null
    private val collectComments: Boolean = options.collectComments

    private var diagnostics: ArrayList<AstDiagnostic>? = null
    private val outlineSymbols = ArrayList<AstOutlineSymbol>((totalTokens / 8).coerceAtLeast(16))
    private var imports: ArrayList<AstImportRef>? = null
    private val exports = ArrayList<AstExportRef>((totalTokens / 12).coerceAtLeast(16))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 4).coerceAtLeast(16))

    private val initialFoldCap = (totalTokens / 8).coerceAtLeast(16)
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
    private var curKind: Int = JavaScriptTokenKind.EOF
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
        val topNodes = ArrayList<JavaScriptAstNode>(((endTokenIdx - startTokenIdx) / 10).coerceAtLeast(16))

        emitLexDiagnostics(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            if (hasBudget) checkBudget()
            val prevCursor = tokenCursor
            val node = parseTopLevelItem(endTokenIdx, outlineSymbols)
            if (node != null) {
                topNodes.add(node)
            }
            if (tokenCursor == prevCursor) {
                val errRange = currentRange()
                reportError(errRange, "JS_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "JS_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
        }

        if (rootCst >= 0 && cst != null) {
            cst.finishNode(rootEndOffset)
        }

        val resolvedFolds = resolveFoldingRanges()

        val program = AstProgram(
            document = doc,
            languageId = languageId,
            children = topNodes,
            range = TextRange.of(rootStartOffset, rootEndOffset)
        )
        val structural = AstStructuralInfo(
            foldingRanges = resolvedFolds,
            bracketPairs = bracketPairs,
            outlineSymbols = outlineSymbols,
            imports = imports ?: emptyList(),
            exports = exports
        )
        return AstParseResult(
            languageId = languageId,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics ?: emptyList(),
            structuralInfo = structural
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
        // Fallback for standalone TokenBuffer slices (e.g. incremental parsing)
        var i = startIdx
        val kinds = tokenKinds
        val flagsArr = tokenFlags
        while (i < endIdx) {
            val kind = kinds[i]
            val flags = flagsArr[i]
            if ((flags and JavaScriptTokenKind.FLAG_UNTERMINATED) != 0 || kind == JavaScriptTokenKind.INVALID) {
                emitLexDiagnosticForToken(i)
            }
            if ((kind == JavaScriptTokenKind.COMMENT || kind == JavaScriptTokenKind.DOC_COMMENT) &&
                (flags and JavaScriptTokenKind.FLAG_MULTILINE) != 0
            ) {
                recordFallbackCommentFold(i)
            }
            i++
        }
    }

    private fun emitLexDiagnosticForToken(i: Int) {
        val kind = tokenKinds[i]
        val flags = tokenFlags[i]
        val start = tokenStarts[i]
        val end = tokenEnds[i]
        val range = TextRange.of(start, end)
        if ((flags and JavaScriptTokenKind.FLAG_UNTERMINATED) != 0) {
            val msg = when (kind) {
                JavaScriptTokenKind.REGEX -> "Unterminated regular expression literal"
                JavaScriptTokenKind.COMMENT, JavaScriptTokenKind.DOC_COMMENT -> "Unterminated block comment"
                else -> "Unterminated string or template literal"
            }
            reportError(range, "JS_UNTERMINATED_LITERAL", msg)
        } else if (kind == JavaScriptTokenKind.INVALID) {
            reportError(range, "JS_INVALID_TOKEN", "Unexpected character '${text.substring(start, end)}'")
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
                    out.add(buildAstFoldingRange(foldStarts[i], foldEnds[i], sl, el, foldKinds[i], foldNames[i]))
                }
            }
            return out
        }

        // Resolve comment folds monotonically and merge with AST folds by startOffset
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
            FOLD_METHOD -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "${name ?: ""}(...)")
            FOLD_FUNCTION -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "function ${name ?: ""}(...)")
            FOLD_IMPORTS -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.IMPORTS, "import ...")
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
        targetOutline: MutableList<AstOutlineSymbol>?,
        inheritedDecorators: List<String> = emptyList()
    ): JavaScriptAstNode? {
        if (collectComments && isCommentKind(curKind)) {
            val isDoc = curKind == JavaScriptTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return JavaScriptAstNode.CommentNode(isDoc, r)
        }
        val parsedDecorators = parseDecorators(limit)
        val decorators = if (inheritedDecorators.isEmpty()) parsedDecorators
        else if (parsedDecorators.isEmpty()) inheritedDecorators
        else inheritedDecorators + parsedDecorators
        return when (curKind) {
            JavaScriptTokenKind.KW_IMPORT -> parseImportDecl(limit)
            JavaScriptTokenKind.KW_EXPORT -> parseExportDecl(limit, decorators, targetOutline)
            JavaScriptTokenKind.KW_CLASS -> parseClassDecl(limit, decorators, targetOutline)
            JavaScriptTokenKind.KW_FUNCTION -> parseFunctionDecl(limit, isAsync = false, decorators, targetOutline)
            JavaScriptTokenKind.KW_ASYNC -> {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.KW_FUNCTION) {
                    val asyncStart = currentStart()
                    advanceToken(limit)
                    parseFunctionDecl(limit, isAsync = true, decorators, targetOutline, overrideStart = asyncStart)
                } else {
                    parseStatement(limit, targetOutline)
                }
            }
            JavaScriptTokenKind.KW_CONST, JavaScriptTokenKind.KW_LET, JavaScriptTokenKind.KW_VAR ->
                parseVariableDecl(limit, targetOutline)
            else -> parseStatement(limit, targetOutline)
        }
    }

    private fun parseDecorators(limit: Int): List<String> {
        if (curKind != JavaScriptTokenKind.AT) return emptyList()
        var single: String? = null
        var list: ArrayList<String>? = null
        while (tokenCursor < limit && curKind == JavaScriptTokenKind.AT) {
            advanceToken(limit)
            val nameStart = currentStart()
            var nameEnd = nameStart
            if (isIdentifierLike(curKind)) {
                nameEnd = currentEnd()
                advanceToken(limit)
                while (tokenCursor < limit && curKind == JavaScriptTokenKind.DOT) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        nameEnd = currentEnd()
                        advanceToken(limit)
                    }
                }
                val decName = interner.intern(text, nameStart, nameEnd)
                val prevSingle = single
                if (prevSingle == null && list == null) {
                    single = decName
                } else {
                    var l = list
                    if (l == null) {
                        l = ArrayList(4)
                        if (prevSingle != null) l.add(prevSingle)
                        list = l
                    }
                    l.add(decName)
                }
            }
            if (tokenCursor < limit && curKind == JavaScriptTokenKind.LPAREN) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
            }
            advancePastComments(limit)
        }
        return list ?: if (single != null) listOf(single) else emptyList()
    }

    private fun parseImportDecl(limit: Int): JavaScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_IMPORT, start) else -1
        advanceToken(limit) // import
        var defaultBinding: String? = null
        var namespaceBinding: String? = null
        var named: ArrayList<JavaScriptAstNode.ImportSpecifier>? = null
        var isWildcard = false
        var alias: String? = null

        // import('...') dynamic import expression used as statement
        if (curKind == JavaScriptTokenKind.LPAREN) {
            skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
            consumeOptionalSemicolon(limit)
            val end = previousEnd(start)
            if (nodeCst >= 0 && cst != null) cst.finishNode(end)
            return JavaScriptAstNode.StatementNode("ImportCall", range = TextRange.of(start, end))
        }

        if (curKind == JavaScriptTokenKind.STRING) {
            val foldSlot = openFold(start)
            val curIdx = tokenCursor
            val spec = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
            advanceToken(limit)
            consumeOptionalSemicolon(limit)
            val end = previousEnd(start)
            val range = TextRange.of(start, end)
            addImport(AstImportRef(spec, range))
            closeFold(foldSlot, end, FOLD_IMPORTS, null)
            if (nodeCst >= 0 && cst != null) cst.finishNode(end)
            return JavaScriptAstNode.ImportDecl(spec, range = range)
        }

        if (isIdentifierLike(curKind)) {
            defaultBinding = internCurrent()
            alias = defaultBinding
            advanceToken(limit)
            if (curKind == JavaScriptTokenKind.COMMA) {
                advanceToken(limit)
            }
        }

        if (curKind == JavaScriptTokenKind.STAR) {
            isWildcard = true
            advanceToken(limit)
            if (curKind == JavaScriptTokenKind.KW_AS) {
                advanceToken(limit)
                if (isIdentifierLike(curKind)) {
                    namespaceBinding = internCurrent()
                    alias = namespaceBinding
                    advanceToken(limit)
                }
            }
        } else if (curKind == JavaScriptTokenKind.LBRACE) {
            val openIdx = tokenCursor
            pushOpenBracket(openIdx, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val itemStart = currentStart()
                if (!isIdentifierLike(curKind)) {
                    reportError(currentRange(), "JS_EXPECTED_IDENT", "Expected import specifier")
                    advanceToken(limit)
                    continue
                }
                val imported = internCurrent()
                var local = imported
                var itemEnd = currentEnd()
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.KW_AS) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        local = internCurrent()
                        itemEnd = currentEnd()
                        advanceToken(limit)
                    }
                }
                val list = named ?: ArrayList<JavaScriptAstNode.ImportSpecifier>(4).also { named = it }
                list.add(JavaScriptAstNode.ImportSpecifier(imported, local, TextRange.of(itemStart, itemEnd)))
                if (curKind == JavaScriptTokenKind.COMMA) {
                    advanceToken(limit)
                } else if (curKind != JavaScriptTokenKind.RBRACE) {
                    break
                }
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "JS_EXPECTED_RBRACE", "Expected '}' in import specifier list", listOf("}"))
            }
        }

        var specifier = ""
        if (curKind == JavaScriptTokenKind.KW_FROM) {
            advanceToken(limit)
            if (curKind == JavaScriptTokenKind.STRING) {
                val curIdx = tokenCursor
                specifier = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
                advanceToken(limit)
            } else {
                reportError(currentRange(), "JS_EXPECTED_MODULE_SPEC", "Expected module specifier string")
            }
        }
        consumeOptionalSemicolon(limit)
        val end = previousEnd(start)
        val range = TextRange.of(start, end)
        if (specifier.isNotEmpty()) {
            addImport(AstImportRef(specifier, range, alias = alias, isWildcard = isWildcard))
        }
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        return JavaScriptAstNode.ImportDecl(
            moduleSpecifier = specifier,
            defaultBinding = defaultBinding,
            namespaceBinding = namespaceBinding,
            namedSpecifiers = named ?: emptyList(),
            range = range
        )
    }

    private fun parseExportDecl(
        limit: Int,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): JavaScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_EXPORT, start) else -1
        advanceToken(limit) // export
        var singleName: String? = null
        var extraNames: ArrayList<String>? = null
        var isDefault = false
        var sourceSpecifier: String? = null
        var decl: JavaScriptAstNode? = null

        if (curKind == JavaScriptTokenKind.KW_DEFAULT) {
            isDefault = true
            advanceToken(limit)
            when (curKind) {
                JavaScriptTokenKind.KW_CLASS -> {
                    val c = parseClassDecl(limit, decorators, targetOutline) as JavaScriptAstNode.ClassDecl
                    decl = c
                    singleName = c.name
                }
                JavaScriptTokenKind.KW_FUNCTION -> {
                    val f = parseFunctionDecl(limit, isAsync = false, decorators, targetOutline) as JavaScriptAstNode.FunctionDecl
                    decl = f
                    singleName = f.name
                }
                JavaScriptTokenKind.KW_ASYNC -> {
                    if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.KW_FUNCTION) {
                        val asyncStart = currentStart()
                        advanceToken(limit)
                        val f = parseFunctionDecl(limit, isAsync = true, decorators, targetOutline, overrideStart = asyncStart) as JavaScriptAstNode.FunctionDecl
                        decl = f
                        singleName = f.name
                    } else {
                        decl = parseExpression(limit)
                        consumeOptionalSemicolon(limit)
                        singleName = "default"
                    }
                }
                else -> {
                    decl = parseExpression(limit)
                    consumeOptionalSemicolon(limit)
                    singleName = "default"
                }
            }
        } else if (curKind == JavaScriptTokenKind.STAR) {
            advanceToken(limit)
            if (curKind == JavaScriptTokenKind.KW_AS) {
                advanceToken(limit)
                if (isIdentifierLike(curKind)) {
                    singleName = internCurrent()
                    advanceToken(limit)
                }
            } else {
                singleName = "*"
            }
            if (curKind == JavaScriptTokenKind.KW_FROM) {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.STRING) {
                    val curIdx = tokenCursor
                    sourceSpecifier = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
                    advanceToken(limit)
                }
            }
            consumeOptionalSemicolon(limit)
        } else if (curKind == JavaScriptTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                if (isIdentifierLike(curKind)) {
                    var name = internCurrent()
                    advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.KW_AS) {
                        advanceToken(limit)
                        if (isIdentifierLike(curKind)) {
                            name = internCurrent()
                            advanceToken(limit)
                        }
                    }
                    val prev = singleName
                    if (prev == null && extraNames == null) {
                        singleName = name
                    } else {
                        var l = extraNames
                        if (l == null) {
                            l = ArrayList(4)
                            if (prev != null) l.add(prev)
                            extraNames = l
                        }
                        l.add(name)
                    }
                } else {
                    advanceToken(limit)
                }
                if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else if (curKind != JavaScriptTokenKind.RBRACE) break
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
            if (curKind == JavaScriptTokenKind.KW_FROM) {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.STRING) {
                    val curIdx = tokenCursor
                    sourceSpecifier = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
                    advanceToken(limit)
                }
            }
            consumeOptionalSemicolon(limit)
        } else {
            decl = parseTopLevelItem(limit, targetOutline, decorators)
            when (decl) {
                is JavaScriptAstNode.ClassDecl -> singleName = decl.name
                is JavaScriptAstNode.FunctionDecl -> singleName = decl.name
                is JavaScriptAstNode.VariableDecl -> {
                    val vNames = decl.names
                    if (vNames.size == 1) {
                        singleName = vNames[0]
                    } else if (vNames.size > 1) {
                        extraNames = ArrayList(vNames)
                    }
                }
                else -> {}
            }
        }

        val end = previousEnd(start)
        val range = TextRange.of(start, end)
        val exportedNames: List<String>
        val exList = extraNames
        val sName = singleName
        if (exList != null) {
            exportedNames = exList
            for (i in 0 until exList.size) {
                exports.add(AstExportRef(exList[i], range, isDefault = isDefault, sourceSpecifier = sourceSpecifier))
            }
        } else if (sName != null) {
            exportedNames = listOf(sName)
            exports.add(AstExportRef(sName, range, isDefault = isDefault, sourceSpecifier = sourceSpecifier))
        } else {
            exportedNames = emptyList()
        }
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        return JavaScriptAstNode.ExportDecl(exportedNames, isDefault, sourceSpecifier, decl, range = range)
    }

    private fun parseClassDecl(
        limit: Int,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): JavaScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_CLASS, start) else -1
        val foldSlot = openFold(start)
        advanceToken(limit) // class
        val name: String
        val selRange: TextRange
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            name = "<anonymous>"
            selRange = TextRange.of(start, currentEnd())
        }
        var superClass: String? = null
        if (curKind == JavaScriptTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            val supStart = currentStart()
            val supExpr = parseExpression(limit, stopOnBrace = true)
            superClass = interner.intern(text, supStart, supExpr.range.end)
        }

        var singleMember: JavaScriptAstNode? = null
        var secondMember: JavaScriptAstNode? = null
        var members: ArrayList<JavaScriptAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == JavaScriptTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val prev = tokenCursor
                if (curKind == JavaScriptTokenKind.SEMI) {
                    advanceToken(limit)
                    continue
                }
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                val member = parseClassMember(limit, mo)
                if (member != null) {
                    val m1 = singleMember
                    val m2 = secondMember
                    if (m1 == null) {
                        singleMember = member
                    } else if (m2 == null && members == null) {
                        secondMember = member
                    } else {
                        var list = members
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(m1)
                            if (m2 != null) list.add(m2)
                            members = list
                        }
                        list.add(member)
                    }
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "JS_EXPECTED_RBRACE", "Expected '}' closing class '$name'", listOf("}"))
            }
        } else {
            reportError(currentRange(), "JS_EXPECTED_LBRACE", "Expected '{' for class body", listOf("{"))
        }

        val end = previousEnd(start)
        val range = TextRange.of(start, end)
        closeFold(foldSlot, end, FOLD_CLASS, name)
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
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        val memberList = members ?: when {
            singleMember == null -> emptyList()
            secondMember == null -> listOf(singleMember)
            else -> listOf(singleMember, secondMember)
        }
        return JavaScriptAstNode.ClassDecl(name, selRange, superClass, memberList, decorators, range)
    }

    private fun parseClassMember(
        limit: Int,
        memberOutlines: MutableList<AstOutlineSymbol>
    ): JavaScriptAstNode? {
        val decorators = parseDecorators(limit)
        if (curKind == JavaScriptTokenKind.RBRACE) return null
        val start = currentStart()
        var isStatic = false
        var isAsync = false
        var isGetter = false
        var isSetter = false
        var isGenerator = false

        if (curKind == JavaScriptTokenKind.KW_STATIC) {
            isStatic = true
            advanceToken(limit)
            if (curKind == JavaScriptTokenKind.LBRACE) {
                val block = parseBlockStmt(limit)
                return JavaScriptAstNode.StatementNode("StaticBlock", listOf(block), TextRange.of(start, block.range.end))
            }
        }
        if (curKind == JavaScriptTokenKind.KW_ASYNC) {
            val nxt = peekNonCommentKind(1, limit)
            if (nxt != JavaScriptTokenKind.LPAREN && nxt != JavaScriptTokenKind.ASSIGN && nxt != JavaScriptTokenKind.SEMI) {
                isAsync = true
                advanceToken(limit)
            }
        }
        if (curKind == JavaScriptTokenKind.KW_GET || curKind == JavaScriptTokenKind.KW_SET) {
            val nxt = peekNonCommentKind(1, limit)
            if (nxt != JavaScriptTokenKind.LPAREN && nxt != JavaScriptTokenKind.ASSIGN && nxt != JavaScriptTokenKind.SEMI) {
                isGetter = curKind == JavaScriptTokenKind.KW_GET
                isSetter = curKind == JavaScriptTokenKind.KW_SET
                advanceToken(limit)
            }
        }
        if (curKind == JavaScriptTokenKind.STAR) {
            isGenerator = true
            advanceToken(limit)
        }

        var isPrivate = false
        val memberName: String
        var selRange = currentRange()
        when (curKind) {
            JavaScriptTokenKind.PRIVATE_IDENT -> {
                isPrivate = true
                memberName = internCurrent()
                advanceToken(limit)
            }
            JavaScriptTokenKind.LBRACKET -> {
                val compStart = currentStart()
                skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                val compEnd = previousEnd(compStart)
                memberName = interner.intern(text, compStart, compEnd)
                selRange = TextRange.of(compStart, compEnd)
            }
            JavaScriptTokenKind.STRING, JavaScriptTokenKind.NUMBER -> {
                memberName = internCurrent()
                advanceToken(limit)
            }
            else -> {
                if (isIdentifierLike(curKind) || isKeywordToken(curKind)) {
                    memberName = internCurrent()
                    advanceToken(limit)
                } else {
                    reportError(currentRange(), "JS_EXPECTED_MEMBER_NAME", "Expected class member name")
                    return null
                }
            }
        }

        if (curKind == JavaScriptTokenKind.LPAREN) {
            val foldSlot = openFold(start)
            val params = parseParameterList(limit)
            val body = if (curKind == JavaScriptTokenKind.LBRACE) parseBlockStmt(limit, addFold = false) else null
            val end = body?.range?.end ?: previousEnd(start)
            val range = TextRange.of(start, end)
            val isCtor = !isStatic && memberName == "constructor"
            val symKind = if (isCtor) AstOutlineSymbolKind.CONSTRUCTOR else AstOutlineSymbolKind.METHOD
            closeFold(foldSlot, end, FOLD_METHOD, memberName)
            memberOutlines.add(AstOutlineSymbol(memberName, paramCountDetail(params.size), symKind, range, selRange))
            return JavaScriptAstNode.MethodDecl(
                name = memberName,
                selectionRange = selRange,
                parameters = params,
                body = body,
                isStatic = isStatic,
                isAsync = isAsync,
                isGenerator = isGenerator,
                isPrivate = isPrivate,
                isGetter = isGetter,
                isSetter = isSetter,
                isConstructor = isCtor,
                decorators = decorators,
                range = range
            )
        } else {
            var hasInit = false
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                hasInit = true
                advanceToken(limit)
                parseExpression(limit)
            }
            consumeOptionalSemicolon(limit)
            val end = previousEnd(start)
            val range = TextRange.of(start, end)
            memberOutlines.add(AstOutlineSymbol(memberName, null, AstOutlineSymbolKind.FIELD, range, selRange))
            return JavaScriptAstNode.FieldDecl(memberName, selRange, isStatic, isPrivate, hasInit, decorators, range)
        }
    }

    private fun parseFunctionDecl(
        limit: Int,
        isAsync: Boolean,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        overrideStart: Int? = null
    ): JavaScriptAstNode {
        val start = overrideStart ?: currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_FUNCTION, start) else -1
        val foldSlot = openFold(start)
        advanceToken(limit) // function
        var isGenerator = false
        if (curKind == JavaScriptTokenKind.STAR) {
            isGenerator = true
            advanceToken(limit)
        }
        val name: String
        val selRange: TextRange
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            name = "<anonymous>"
            selRange = TextRange.of(start, currentEnd())
        }
        val params = if (curKind == JavaScriptTokenKind.LPAREN) {
            parseParameterList(limit)
        } else {
            reportError(currentRange(), "JS_EXPECTED_LPAREN", "Expected '(' after function name", listOf("("))
            emptyList()
        }
        val body = if (curKind == JavaScriptTokenKind.LBRACE) {
            parseBlockStmt(limit, addFold = false)
        } else {
            reportError(currentRange(), "JS_EXPECTED_LBRACE", "Expected '{' for function body", listOf("{"))
            null
        }
        val end = body?.range?.end ?: previousEnd(start)
        val range = TextRange.of(start, end)
        closeFold(foldSlot, end, FOLD_FUNCTION, name)
        targetOutline?.add(
            AstOutlineSymbol(
                name = name,
                detail = paramCountDetail(params.size),
                kind = AstOutlineSymbolKind.FUNCTION,
                range = range,
                selectionRange = selRange
            )
        )
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        return JavaScriptAstNode.FunctionDecl(
            name = name,
            selectionRange = selRange,
            parameters = params,
            body = body,
            isAsync = isAsync,
            isGenerator = isGenerator,
            decorators = decorators,
            range = range
        )
    }

    private fun parseVariableDecl(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): JavaScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_VAR_DECL, start) else -1
        val declKind = when (curKind) {
            JavaScriptTokenKind.KW_CONST -> "const"
            JavaScriptTokenKind.KW_LET -> "let"
            else -> "var"
        }
        advanceToken(limit) // const / let / var
        var singleBoundName: String? = null
        var multiNames: ArrayList<String>? = null
        var primarySelRange: TextRange? = null
        var initFn: JavaScriptAstNode.FunctionDecl? = null

        while (tokenCursor < limit) {
            val bindingStart = currentStart()
            var singleName: String? = null
            var singleRange = TextRange.EMPTY
            when (curKind) {
                JavaScriptTokenKind.LBRACE -> {
                    skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                    val n = interner.intern(text, bindingStart, previousEnd(bindingStart))
                    val prev = singleBoundName
                    if (prev == null && multiNames == null) singleBoundName = n
                    else {
                        var l = multiNames
                        if (l == null) {
                            l = ArrayList(4)
                            if (prev != null) l.add(prev)
                            multiNames = l
                        }
                        l.add(n)
                    }
                }
                JavaScriptTokenKind.LBRACKET -> {
                    skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                    val n = interner.intern(text, bindingStart, previousEnd(bindingStart))
                    val prev = singleBoundName
                    if (prev == null && multiNames == null) singleBoundName = n
                    else {
                        var l = multiNames
                        if (l == null) {
                            l = ArrayList(4)
                            if (prev != null) l.add(prev)
                            multiNames = l
                        }
                        l.add(n)
                    }
                }
                else -> {
                    if (isIdentifierLike(curKind)) {
                        singleName = internCurrent()
                        singleRange = currentRange()
                        val prev = singleBoundName
                        if (prev == null && multiNames == null) {
                            primarySelRange = singleRange
                            singleBoundName = singleName
                        } else {
                            var l = multiNames
                            if (l == null) {
                                l = ArrayList(4)
                                if (prev != null) l.add(prev)
                                multiNames = l
                            }
                            l.add(singleName)
                        }
                        advanceToken(limit)
                    } else {
                        reportError(currentRange(), "JS_EXPECTED_IDENT", "Expected variable identifier")
                        break
                    }
                }
            }

            if (curKind == JavaScriptTokenKind.ASSIGN) {
                advanceToken(limit)
                val expr = parseExpression(limit)
                if (expr is JavaScriptAstNode.FunctionDecl && singleName != null) {
                    initFn = expr.copy(name = singleName, selectionRange = singleRange)
                }
            }

            if (curKind == JavaScriptTokenKind.COMMA) {
                advanceToken(limit)
            } else {
                break
            }
        }

        consumeOptionalSemicolon(limit)
        val end = previousEnd(start)
        val range = TextRange.of(start, end)
        val resolvedSelRange = primarySelRange ?: range
        val isConst = declKind == "const"
        val symKind = if (initFn != null) AstOutlineSymbolKind.FUNCTION
        else if (isConst) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE

        val mn = multiNames
        val sb = singleBoundName
        val names: List<String> = mn ?: if (sb != null) listOf(sb) else emptyList()
        if (targetOutline != null) {
            if (mn != null) {
                for (i in 0 until mn.size) {
                    val n = mn[i]
                    if (!n.startsWith("{") && !n.startsWith("[")) {
                        targetOutline.add(AstOutlineSymbol(n, declKind, symKind, range, resolvedSelRange))
                    }
                }
            } else if (sb != null) {
                if (!sb.startsWith("{") && !sb.startsWith("[")) {
                    targetOutline.add(AstOutlineSymbol(sb, declKind, symKind, range, resolvedSelRange))
                }
            }
        }
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        return JavaScriptAstNode.VariableDecl(declKind, names, resolvedSelRange, isConst, initFn, range)
    }

    private fun parseParameterList(limit: Int): List<JavaScriptAstNode.ParameterDecl> {
        if (curKind != JavaScriptTokenKind.LPAREN) return emptyList()
        if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.RPAREN) {
            pushOpenBracket(tokenCursor, '(')
            advanceToken(limit)
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
            return emptyList()
        }
        var singleParam: JavaScriptAstNode.ParameterDecl? = null
        var secondParam: JavaScriptAstNode.ParameterDecl? = null
        var params: ArrayList<JavaScriptAstNode.ParameterDecl>? = null
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != JavaScriptTokenKind.RPAREN) {
            val pStart = currentStart()
            var isRest = false
            if (curKind == JavaScriptTokenKind.ELLIPSIS) {
                isRest = true
                advanceToken(limit)
            }
            val pName: String
            val pSel: TextRange
            when (curKind) {
                JavaScriptTokenKind.LBRACE -> {
                    skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                    val pEnd0 = previousEnd(pStart)
                    pName = interner.intern(text, pStart, pEnd0)
                    pSel = TextRange.of(pStart, pEnd0)
                }
                JavaScriptTokenKind.LBRACKET -> {
                    skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                    val pEnd0 = previousEnd(pStart)
                    pName = interner.intern(text, pStart, pEnd0)
                    pSel = TextRange.of(pStart, pEnd0)
                }
                else -> {
                    if (isIdentifierLike(curKind)) {
                        pName = internCurrent()
                        pSel = currentRange()
                        advanceToken(limit)
                    } else {
                        reportError(currentRange(), "JS_EXPECTED_PARAM", "Expected parameter name")
                        advanceToken(limit)
                        continue
                    }
                }
            }
            var hasDefault = false
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                hasDefault = true
                advanceToken(limit)
                parseExpression(limit)
            }
            val pEnd = previousEnd(pStart)
            val pDecl = JavaScriptAstNode.ParameterDecl(pName, isRest, hasDefault, pSel, TextRange.of(pStart, pEnd))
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
            if (curKind == JavaScriptTokenKind.COMMA) {
                advanceToken(limit)
            } else if (curKind != JavaScriptTokenKind.RPAREN) {
                break
            }
        }
        if (curKind == JavaScriptTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "JS_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params ?: when {
            singleParam == null -> emptyList()
            secondParam == null -> listOf(singleParam)
            else -> listOf(singleParam, secondParam)
        }
    }

    private fun parseBlockStmt(limit: Int, addFold: Boolean = true): JavaScriptAstNode.BlockStmt {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_BLOCK, start) else -1
        val foldSlot = if (addFold) openFold(start) else -1
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        var singleStmt: JavaScriptAstNode? = null
        var secondStmt: JavaScriptAstNode? = null
        var stmts: ArrayList<JavaScriptAstNode>? = null
        while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
            val prev = tokenCursor
            val item = parseTopLevelItem(limit, null)
            if (item != null) {
                val s1 = singleStmt
                val s2 = secondStmt
                if (s1 == null) {
                    singleStmt = item
                } else if (s2 == null && stmts == null) {
                    secondStmt = item
                } else {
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
        if (curKind == JavaScriptTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "JS_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val end = previousEnd(start)
        val range = TextRange.of(start, end)
        if (foldSlot >= 0) closeFold(foldSlot, end, FOLD_BLOCK, null)
        if (nodeCst >= 0 && cst != null) cst.finishNode(end)
        val resultStmts = stmts ?: when {
            singleStmt == null -> emptyList()
            secondStmt == null -> listOf(singleStmt)
            else -> listOf(singleStmt, secondStmt)
        }
        return JavaScriptAstNode.BlockStmt(resultStmts, range)
    }

    private fun parseStatement(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): JavaScriptAstNode? {
        val start = currentStart()
        return when (curKind) {
            JavaScriptTokenKind.LBRACE -> parseBlockStmt(limit)
            JavaScriptTokenKind.SEMI -> {
                val r = currentRange()
                advanceToken(limit)
                JavaScriptAstNode.StatementNode("Empty", range = r)
            }
            JavaScriptTokenKind.KW_IF -> {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val cons = parseStatement(limit, targetOutline)
                var alt: JavaScriptAstNode? = null
                if (curKind == JavaScriptTokenKind.KW_ELSE) {
                    advanceToken(limit)
                    alt = parseStatement(limit, targetOutline)
                }
                val children = when {
                    cons != null && alt != null -> listOf(cons, alt)
                    cons != null -> listOf(cons)
                    alt != null -> listOf(alt)
                    else -> emptyList()
                }
                JavaScriptAstNode.StatementNode("If", children, TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_FOR, JavaScriptTokenKind.KW_WHILE -> {
                val kindName = if (curKind == JavaScriptTokenKind.KW_FOR) "For" else "While"
                advanceToken(limit)
                if (kindName == "For" && curKind == JavaScriptTokenKind.KW_AWAIT) advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val body = parseStatement(limit, targetOutline)
                JavaScriptAstNode.StatementNode(kindName, if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_DO -> {
                advanceToken(limit)
                val body = parseStatement(limit, targetOutline)
                if (curKind == JavaScriptTokenKind.KW_WHILE) {
                    advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                }
                consumeOptionalSemicolon(limit)
                JavaScriptAstNode.StatementNode("DoWhile", if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_SWITCH -> {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val body = if (curKind == JavaScriptTokenKind.LBRACE) parseBlockStmt(limit) else null
                JavaScriptAstNode.StatementNode("Switch", if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_TRY -> {
                advanceToken(limit)
                val children = ArrayList<JavaScriptAstNode>(3)
                if (curKind == JavaScriptTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                if (curKind == JavaScriptTokenKind.KW_CATCH) {
                    advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                    if (curKind == JavaScriptTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                }
                if (curKind == JavaScriptTokenKind.KW_FINALLY) {
                    advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                }
                JavaScriptAstNode.StatementNode("Try", children, TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_RETURN, JavaScriptTokenKind.KW_THROW -> {
                val stmtType = if (curKind == JavaScriptTokenKind.KW_RETURN) "Return" else "Throw"
                advanceToken(limit)
                val hasArg = tokenCursor < limit && !isPrecededByNewline() &&
                    curKind != JavaScriptTokenKind.SEMI && curKind != JavaScriptTokenKind.RBRACE
                val expr = if (hasArg) parseExpression(limit) else null
                consumeOptionalSemicolon(limit)
                JavaScriptAstNode.StatementNode(stmtType, if (expr != null) listOf(expr) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_BREAK, JavaScriptTokenKind.KW_CONTINUE, JavaScriptTokenKind.KW_DEBUGGER -> {
                val isJump = curKind != JavaScriptTokenKind.KW_DEBUGGER
                val stmtType = when (curKind) {
                    JavaScriptTokenKind.KW_BREAK -> "break"
                    JavaScriptTokenKind.KW_CONTINUE -> "continue"
                    else -> "debugger"
                }
                advanceToken(limit)
                if (isJump && tokenCursor < limit && !isPrecededByNewline() && isIdentifierLike(curKind)) {
                    advanceToken(limit)
                }
                consumeOptionalSemicolon(limit)
                JavaScriptAstNode.StatementNode(stmtType, range = TextRange.of(start, previousEnd(start)))
            }
            else -> {
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                expr
            }
        }
    }

    private fun parseExpression(limit: Int, stopOnBrace: Boolean = false): JavaScriptAstNode {
        if (tokenCursor >= limit) return JavaScriptAstNode.ExpressionNode("Empty", range = currentRange())
        val start = currentStart()
        var singleChild: JavaScriptAstNode? = null
        var secondChild: JavaScriptAstNode? = null
        var children: ArrayList<JavaScriptAstNode>? = null
        var paren = 0
        var bracket = 0
        var expectPrimary = true
        var isRequireCall = false
        var exportTarget: String? = null
        var seenArrowAtTop = false
        var lastArrowBody: JavaScriptAstNode.BlockStmt? = null

        // Check CommonJS `module.exports = ...` or `exports.foo = ...` at start of expression
        if (curKind == JavaScriptTokenKind.IDENT) {
            val curIdx = tokenCursor
            val s0 = tokenStarts[curIdx]
            val e0 = tokenEnds[curIdx]
            val len0 = e0 - s0
            if (len0 == 6 && text[s0] == 'm' && text.regionMatches(s0, "module", 0, 6) &&
                peekNonCommentKind(1, limit) == JavaScriptTokenKind.DOT &&
                peekNonCommentKind(2, limit) == JavaScriptTokenKind.IDENT &&
                peekNonCommentKind(3, limit) == JavaScriptTokenKind.ASSIGN
            ) {
                val exportsIdx = findNthNonComment(2, limit)
                if (exportsIdx >= 0) {
                    val exS = tokenStarts[exportsIdx]
                    val exE = tokenEnds[exportsIdx]
                    if (exE - exS == 7 && text.regionMatches(exS, "exports", 0, 7)) {
                        exportTarget = "default"
                    }
                }
            } else if (len0 == 7 && text[s0] == 'e' && text.regionMatches(s0, "exports", 0, 7) &&
                peekNonCommentKind(1, limit) == JavaScriptTokenKind.DOT &&
                peekNonCommentKind(2, limit) == JavaScriptTokenKind.IDENT &&
                peekNonCommentKind(3, limit) == JavaScriptTokenKind.ASSIGN
            ) {
                val nameIdx = findNthNonComment(2, limit)
                if (nameIdx >= 0) {
                    exportTarget = interner.intern(text, tokenStarts[nameIdx], tokenEnds[nameIdx])
                }
            }
        }

        while (tokenCursor < limit) {
            if (hasBudget) checkBudget()
            val k = curKind
            if (paren == 0 && bracket == 0) {
                if (k == JavaScriptTokenKind.SEMI || k == JavaScriptTokenKind.RBRACE ||
                    k == JavaScriptTokenKind.RPAREN || k == JavaScriptTokenKind.RBRACKET
                ) {
                    break
                }
                if (stopOnBrace && k == JavaScriptTokenKind.LBRACE) break
                if (!expectPrimary && isPrecededByNewline() && !isExpressionContinuation(k)) {
                    break
                }
            }

            when (k) {
                JavaScriptTokenKind.LPAREN -> {
                    pushOpenBracket(tokenCursor, '(')
                    paren++
                    expectPrimary = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.RPAREN -> {
                    popCloseBracket(tokenCursor, '(', ')')
                    if (paren > 0) paren--
                    expectPrimary = false
                    advanceToken(limit)
                }
                JavaScriptTokenKind.LBRACKET -> {
                    pushOpenBracket(tokenCursor, '[')
                    bracket++
                    expectPrimary = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.RBRACKET -> {
                    popCloseBracket(tokenCursor, '[', ']')
                    if (bracket > 0) bracket--
                    expectPrimary = false
                    advanceToken(limit)
                }
                JavaScriptTokenKind.LBRACE -> {
                    if (paren == 0 && bracket == 0 && seenArrowAtTop) {
                        val b = parseBlockStmt(limit, addFold = false)
                        lastArrowBody = b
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
                    } else {
                        skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                    }
                    expectPrimary = false
                }
                JavaScriptTokenKind.LT -> {
                    val nxt = if (expectPrimary) peekNonCommentKind(1, limit) else JavaScriptTokenKind.EOF
                    if (expectPrimary && (nxt == JavaScriptTokenKind.GT || isIdentifierLike(nxt))) {
                        val jsx = parseJsxElement(limit)
                        val c1 = singleChild
                        val c2 = secondChild
                        if (c1 == null) singleChild = jsx
                        else if (c2 == null && children == null) secondChild = jsx
                        else {
                            var list = children
                            if (list == null) {
                                list = ArrayList(4)
                                list.add(c1)
                                if (c2 != null) list.add(c2)
                                children = list
                            }
                            list.add(jsx)
                        }
                        expectPrimary = false
                    } else {
                        expectPrimary = true
                        advanceToken(limit)
                    }
                }
                JavaScriptTokenKind.KW_FUNCTION -> {
                    val fn = parseFunctionDecl(limit, isAsync = false, emptyList(), null)
                    val c1 = singleChild
                    val c2 = secondChild
                    if (c1 == null) singleChild = fn
                    else if (c2 == null && children == null) secondChild = fn
                    else {
                        var list = children
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(c1)
                            if (c2 != null) list.add(c2)
                            children = list
                        }
                        list.add(fn)
                    }
                    expectPrimary = false
                }
                JavaScriptTokenKind.KW_CLASS -> {
                    val cls = parseClassDecl(limit, emptyList(), null)
                    val c1 = singleChild
                    val c2 = secondChild
                    if (c1 == null) singleChild = cls
                    else if (c2 == null && children == null) secondChild = cls
                    else {
                        var list = children
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(c1)
                            if (c2 != null) list.add(c2)
                            children = list
                        }
                        list.add(cls)
                    }
                    expectPrimary = false
                }
                JavaScriptTokenKind.TEMPLATE_HEAD -> {
                    val tpl = parseTemplateExpr(limit, currentStart())
                    children?.add(tpl)
                    expectPrimary = false
                }
                JavaScriptTokenKind.ARROW -> {
                    if (paren == 0 && bracket == 0) seenArrowAtTop = true
                    expectPrimary = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.IDENT -> {
                    val curIdx = tokenCursor
                    val s = tokenStarts[curIdx]
                    val e = tokenEnds[curIdx]
                    if (e - s == 7 && text[s] == 'r' && text.regionMatches(s, "require", 0, 7) &&
                        peekNonCommentKind(1, limit) == JavaScriptTokenKind.LPAREN
                    ) {
                        val argIdx = findNthNonComment(2, limit)
                        val closeIdx = findNthNonComment(3, limit)
                        if (argIdx >= 0 && closeIdx >= 0 &&
                            tokenKinds[argIdx] == JavaScriptTokenKind.STRING &&
                            tokenKinds[closeIdx] == JavaScriptTokenKind.RPAREN
                        ) {
                            val spec = unquoteRange(tokenStarts[argIdx], tokenEnds[argIdx])
                            addImport(AstImportRef(spec, TextRange.of(s, tokenEnds[closeIdx])))
                            isRequireCall = true
                        }
                    }
                    expectPrimary = false
                    advanceToken(limit)
                }
                JavaScriptTokenKind.PRIVATE_IDENT, JavaScriptTokenKind.KW_THIS, JavaScriptTokenKind.KW_SUPER,
                JavaScriptTokenKind.KW_TRUE, JavaScriptTokenKind.KW_FALSE, JavaScriptTokenKind.KW_NULL,
                JavaScriptTokenKind.NUMBER, JavaScriptTokenKind.STRING, JavaScriptTokenKind.REGEX,
                JavaScriptTokenKind.TEMPLATE_NO_SUBST, JavaScriptTokenKind.PLUS_PLUS, JavaScriptTokenKind.MINUS_MINUS -> {
                    expectPrimary = false
                    advanceToken(limit)
                }
                else -> {
                    expectPrimary = true
                    advanceToken(limit)
                }
            }
        }

        val range = TextRange.of(start, previousEnd(start))
        if (exportTarget != null) {
            exports.add(AstExportRef(exportTarget, range, isDefault = exportTarget == "default"))
        }
        if (seenArrowAtTop) {
            return JavaScriptAstNode.FunctionDecl("<arrow>", TextRange.of(start, start), emptyList(), lastArrowBody, isArrow = true, range = range)
        }
        val exprType = if (isRequireCall) "RequireCall" else "Expr"
        val childList = children ?: when {
            singleChild == null -> emptyList()
            secondChild == null -> listOf(singleChild)
            else -> listOf(singleChild, secondChild)
        }
        return JavaScriptAstNode.ExpressionNode(exprType, childList, range)
    }

    private fun isExpressionContinuation(kind: Int): Boolean = when (kind) {
        JavaScriptTokenKind.DOT, JavaScriptTokenKind.OPTIONAL_CHAIN, JavaScriptTokenKind.QUESTION,
        JavaScriptTokenKind.COLON, JavaScriptTokenKind.ARROW, JavaScriptTokenKind.ASSIGN,
        JavaScriptTokenKind.PLUS, JavaScriptTokenKind.MINUS, JavaScriptTokenKind.STAR,
        JavaScriptTokenKind.SLASH, JavaScriptTokenKind.PERCENT, JavaScriptTokenKind.STAR_STAR,
        JavaScriptTokenKind.EQ, JavaScriptTokenKind.NEQ, JavaScriptTokenKind.STRICT_EQ,
        JavaScriptTokenKind.STRICT_NEQ, JavaScriptTokenKind.LT, JavaScriptTokenKind.GT,
        JavaScriptTokenKind.LTE, JavaScriptTokenKind.GTE, JavaScriptTokenKind.AND_AND,
        JavaScriptTokenKind.OR_OR, JavaScriptTokenKind.NULLISH, JavaScriptTokenKind.AMP,
        JavaScriptTokenKind.PIPE, JavaScriptTokenKind.CARET, JavaScriptTokenKind.SHL,
        JavaScriptTokenKind.SHR, JavaScriptTokenKind.USHR, JavaScriptTokenKind.KW_IN,
        JavaScriptTokenKind.KW_INSTANCEOF -> true
        else -> false
    }

    private fun findNthNonComment(offset: Int, limit: Int): Int {
        if (!hasComments) {
            val idx = tokenCursor + offset
            return if (idx < limit) idx else -1
        }
        var idx = tokenCursor
        var rem = offset
        while (idx < limit) {
            val k = tokenKinds[idx]
            if (!isCommentKind(k)) {
                if (rem == 0) return idx
                rem--
            }
            idx++
        }
        return -1
    }

    private fun parseTemplateExpr(limit: Int, start: Int): JavaScriptAstNode {
        var singleChild: JavaScriptAstNode? = null
        var secondChild: JavaScriptAstNode? = null
        var children: ArrayList<JavaScriptAstNode>? = null
        advanceToken(limit) // TEMPLATE_HEAD
        while (tokenCursor < limit) {
            if (curKind == JavaScriptTokenKind.TEMPLATE_EXPR_START) {
                advanceToken(limit)
                if (curKind != JavaScriptTokenKind.TEMPLATE_EXPR_END) {
                    val expr = parseExpression(limit)
                    val c1 = singleChild
                    val c2 = secondChild
                    if (c1 == null) singleChild = expr
                    else if (c2 == null && children == null) secondChild = expr
                    else {
                        var list = children
                        if (list == null) {
                            list = ArrayList(4)
                            list.add(c1)
                            if (c2 != null) list.add(c2)
                            children = list
                        }
                        list.add(expr)
                    }
                }
                if (curKind == JavaScriptTokenKind.TEMPLATE_EXPR_END) {
                    advanceToken(limit)
                }
            } else if (curKind == JavaScriptTokenKind.TEMPLATE_MIDDLE) {
                advanceToken(limit)
            } else if (curKind == JavaScriptTokenKind.TEMPLATE_TAIL) {
                advanceToken(limit)
                break
            } else {
                break
            }
        }
        val childList = children ?: when {
            singleChild == null -> emptyList()
            secondChild == null -> listOf(singleChild)
            else -> listOf(singleChild, secondChild)
        }
        return JavaScriptAstNode.ExpressionNode("Template", childList, TextRange.of(start, previousEnd(start)))
    }

    private fun parseJsxElement(limit: Int): JavaScriptAstNode {
        val start = currentStart()
        advanceToken(limit) // <
        var tagName = ""
        if (curKind == JavaScriptTokenKind.GT) {
            // Fragment <>...</>
            advanceToken(limit)
        } else {
            val tagStart = currentStart()
            var tagEnd = tagStart
            if (isIdentifierLike(curKind)) {
                tagEnd = currentEnd()
                advanceToken(limit)
                while (tokenCursor < limit && (curKind == JavaScriptTokenKind.DOT || curKind == JavaScriptTokenKind.COLON)) {
                    advanceToken(limit)
                    if (isIdentifierLike(curKind)) {
                        tagEnd = currentEnd()
                        advanceToken(limit)
                    }
                }
                tagName = interner.intern(text, tagStart, tagEnd)
            }
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.GT &&
                !(curKind == JavaScriptTokenKind.SLASH && peekNonCommentKind(1, limit) == JavaScriptTokenKind.GT)
            ) {
                val prev = tokenCursor
                if (curKind == JavaScriptTokenKind.LBRACE) {
                    skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                } else {
                    advanceToken(limit)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == JavaScriptTokenKind.SLASH && peekNonCommentKind(1, limit) == JavaScriptTokenKind.GT) {
                advanceToken(limit) // /
                advanceToken(limit) // >
                return JavaScriptAstNode.JsxElementNode(tagName, isSelfClosing = true, range = TextRange.of(start, previousEnd(start)))
            }
            if (curKind == JavaScriptTokenKind.GT) {
                advanceToken(limit)
            }
        }

        // JSX children up to matching </tagName> or </>
        var children: ArrayList<JavaScriptAstNode>? = null
        while (tokenCursor < limit) {
            val k = curKind
            if (k == JavaScriptTokenKind.LT) {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.SLASH) {
                    advanceToken(limit) // <
                    advanceToken(limit) // /
                    while (tokenCursor < limit && curKind != JavaScriptTokenKind.GT) {
                        advanceToken(limit)
                    }
                    if (curKind == JavaScriptTokenKind.GT) advanceToken(limit)
                    break
                } else {
                    val list = children ?: ArrayList<JavaScriptAstNode>(4).also { children = it }
                    list.add(parseJsxElement(limit))
                }
            } else if (k == JavaScriptTokenKind.LBRACE) {
                pushOpenBracket(tokenCursor, '{')
                advanceToken(limit)
                if (curKind != JavaScriptTokenKind.RBRACE) {
                    val list = children ?: ArrayList<JavaScriptAstNode>(4).also { children = it }
                    list.add(parseExpression(limit))
                }
                if (curKind == JavaScriptTokenKind.RBRACE) {
                    popCloseBracket(tokenCursor, '{', '}')
                    advanceToken(limit)
                }
            } else {
                advanceToken(limit)
            }
        }
        return JavaScriptAstNode.JsxElementNode(tagName, isSelfClosing = false, children = children ?: emptyList(), range = TextRange.of(start, previousEnd(start)))
    }

    private fun skipBalancedGroup(limit: Int, openKind: Int, closeKind: Int) {
        if (curKind != openKind) return
        val openChar = when (openKind) {
            JavaScriptTokenKind.LPAREN -> '('
            JavaScriptTokenKind.LBRACKET -> '['
            else -> '{'
        }
        val closeChar = when (closeKind) {
            JavaScriptTokenKind.RPAREN -> ')'
            JavaScriptTokenKind.RBRACKET -> ']'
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
        if (tokenCursor < limit && curKind == JavaScriptTokenKind.SEMI) {
            advanceToken(limit)
        }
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
        if (idx < limit) {
            curKind = tokenKinds[idx]
            curFlags = tokenFlags[idx]
        } else {
            curKind = JavaScriptTokenKind.EOF
            curFlags = 0
        }
    }

    private fun advancePastComments(limit: Int) {
        if (collectComments || !hasComments) return
        var idx = tokenCursor
        val c = cst
        val kinds = tokenKinds
        while (idx < limit) {
            val k = kinds[idx]
            if (!isCommentKind(k)) break
            c?.addLeaf(k, tokenStarts[idx], tokenEnds[idx])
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
            val c = cst
            if (c != null) {
                c.addLeaf(curKind, tokenStarts[idx], tokenEnds[idx])
            }
            idx++
            if (hasComments) {
                val kinds = tokenKinds
                while (idx < limit) {
                    val k = kinds[idx]
                    if (!isCommentKind(k)) break
                    c?.addLeaf(k, tokenStarts[idx], tokenEnds[idx])
                    idx++
                }
            }
            tokenCursor = idx
            if (idx < limit) {
                curKind = tokenKinds[idx]
                curFlags = tokenFlags[idx]
            } else {
                curKind = JavaScriptTokenKind.EOF
                curFlags = 0
            }
        }
    }

    private fun peekNonCommentKind(offset: Int, limit: Int): Int {
        if (!hasComments) {
            val idx = tokenCursor + offset
            return if (idx < limit) tokenKinds[idx] else JavaScriptTokenKind.EOF
        }
        var idx = tokenCursor
        var remaining = offset
        val kinds = tokenKinds
        while (idx < limit) {
            val k = kinds[idx]
            if (!isCommentKind(k)) {
                if (remaining == 0) return k
                remaining--
            }
            idx++
        }
        return JavaScriptTokenKind.EOF
    }

    private fun currentStart(): Int {
        val idx = tokenCursor
        return if (idx < totalTokens) tokenStarts[idx] else doc.length
    }

    private fun currentEnd(): Int {
        val idx = tokenCursor
        return if (idx < totalTokens) tokenEnds[idx] else doc.length
    }

    private fun currentRange(): TextRange {
        val idx = tokenCursor
        return if (idx < totalTokens) TextRange.of(tokenStarts[idx], tokenEnds[idx]) else TextRange.of(doc.length, doc.length)
    }

    private fun previousEnd(fallback: Int): Int {
        val idx = tokenCursor
        if (idx > 0) {
            val e = tokenEnds[idx - 1]
            if (e > fallback) return e
        }
        return fallback
    }

    private fun isPrecededByNewline(): Boolean =
        (curFlags and JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0

    private fun sliceCurrent(): String {
        val idx = tokenCursor
        return if (idx < totalTokens) text.substring(tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun internCurrent(): String {
        val idx = tokenCursor
        return if (idx < totalTokens) interner.intern(text, tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun isCommentKind(kind: Int): Boolean =
        kind == JavaScriptTokenKind.COMMENT || kind == JavaScriptTokenKind.DOC_COMMENT

    private fun isIdentifierLike(kind: Int): Boolean =
        kind == JavaScriptTokenKind.IDENT || kind == JavaScriptTokenKind.KW_ASYNC ||
            kind == JavaScriptTokenKind.KW_FROM || kind == JavaScriptTokenKind.KW_AS ||
            kind == JavaScriptTokenKind.KW_OF || kind == JavaScriptTokenKind.KW_GET ||
            kind == JavaScriptTokenKind.KW_SET || kind == JavaScriptTokenKind.KW_ACCESSOR ||
            kind == JavaScriptTokenKind.KW_USING

    private fun isKeywordToken(kind: Int): Boolean =
        kind >= JavaScriptTokenKind.KW_IF && kind < JavaScriptTokenKind.EOF

    private fun unquoteRange(start: Int, end: Int): String =
        if (end - start >= 2 && (text[start] == '\'' || text[start] == '"') && text[end - 1] == text[start]) {
            text.substring(start + 1, end - 1)
        } else {
            text.substring(start, end)
        }

    private fun addImport(ref: AstImportRef) {
        val list = imports ?: ArrayList<AstImportRef>(8).also { imports = it }
        list.add(ref)
    }

    private fun reportError(
        range: TextRange,
        code: String,
        message: String,
        expected: List<String> = emptyList()
    ) {
        val list = diagnostics ?: ArrayList<AstDiagnostic>(8).also { diagnostics = it }
        if (list.size < options.maxDiagnostics) {
            list.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
        }
    }

    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) {
            check.invoke()
        }
    }

    private companion object {
        const val CST_PROGRAM: Int = 1
        const val CST_IMPORT: Int = 2
        const val CST_EXPORT: Int = 3
        const val CST_CLASS: Int = 4
        const val CST_FUNCTION: Int = 5
        const val CST_VAR_DECL: Int = 6
        const val CST_BLOCK: Int = 7

        const val FOLD_BLOCK: Int = 0
        const val FOLD_CLASS: Int = 1
        const val FOLD_METHOD: Int = 2
        const val FOLD_FUNCTION: Int = 3
        const val FOLD_IMPORTS: Int = 4

        private val PARAM_DETAILS = arrayOf(
            "()", "(1 params)", "(2 params)", "(3 params)", "(4 params)",
            "(5 params)", "(6 params)", "(7 params)", "(8 params)"
        )

        fun paramCountDetail(count: Int): String =
            if (count in 0..8) PARAM_DETAILS[count] else "($count params)"
    }
}
