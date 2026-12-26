package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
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

internal class TypeScriptParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions,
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
    private val isTsx = (options.dialectFlags and JavaScriptTokenKind.DIALECT_JSX) != 0 ||
        doc.path.endsWith(".tsx", ignoreCase = true)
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
        val topNodes = ArrayList<TypeScriptAstNode>(((endTokenIdx - startTokenIdx) / 10).coerceAtLeast(16))

        emitLexDiagnostics(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            if (hasBudget) checkBudget()
            val prevCursor = tokenCursor
            val node = parseTopLevelItem(endTokenIdx, outlineSymbols, isDeclared = false)
            if (node != null) {
                topNodes.add(node)
            }
            if (tokenCursor == prevCursor) {
                reportError(currentRange(), "TS_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "TS_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
        }

        if (rootCst >= 0 && cst != null) cst.finishNode(rootEndOffset)

        val resolvedFolds = resolveFoldingRanges()

        val program = AstProgram(
            document = doc,
            languageId = "typescript",
            children = topNodes,
            range = TextRange.of(rootStartOffset, rootEndOffset)
        )
        return AstParseResult(
            languageId = "typescript",
            document = doc,
            program = program,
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
            reportError(range, "TS_UNTERMINATED_LITERAL", msg)
        } else if (kind == JavaScriptTokenKind.INVALID) {
            reportError(range, "TS_INVALID_TOKEN", "Unexpected character '${text.substring(start, end)}'")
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
            FOLD_INTERFACE -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "interface ${name ?: ""} { ... }")
            FOLD_ENUM -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "enum ${name ?: ""} { ... }")
            FOLD_CLASS -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.CLASS, "class ${name ?: ""} { ... }")
            FOLD_METHOD -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "${name ?: ""}(...)")
            FOLD_FUNCTION -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.FUNCTION, "function ${name ?: ""}(...)")
            FOLD_REGION -> AstFoldingRange(range, startLine, endLine, AstFoldingKind.REGION, "${name ?: ""} { ... }")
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
        isDeclared: Boolean
    ): TypeScriptAstNode? {
        if (collectComments && isCommentKind(curKind)) {
            val isDoc = curKind == JavaScriptTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return TypeScriptAstNode.CommentNode(isDoc, r)
        }

        val decorators = parseDecorators(limit)
        val declStart = currentStart()
        var declared = isDeclared
        if (!declared && curKind == JavaScriptTokenKind.KW_DECLARE) {
            declared = true
            advanceToken(limit)
        }

        return when (curKind) {
            JavaScriptTokenKind.KW_IMPORT -> parseImportDecl(limit)
            JavaScriptTokenKind.KW_EXPORT -> parseExportDecl(limit, decorators, targetOutline, declared)
            JavaScriptTokenKind.KW_TYPE -> {
                val next = peekNonCommentKind(1, limit)
                if (isIdentifierLike(next)) {
                    parseTypeAliasDecl(limit, declared, targetOutline, declStart)
                } else {
                    parseStatement(limit, targetOutline)
                }
            }
            JavaScriptTokenKind.KW_INTERFACE -> parseInterfaceDecl(limit, declared, targetOutline, declStart)
            JavaScriptTokenKind.KW_ENUM -> parseEnumDecl(limit, isConst = false, isDeclared = declared, targetOutline, declStart)
            JavaScriptTokenKind.KW_NAMESPACE, JavaScriptTokenKind.KW_MODULE ->
                parseNamespaceDecl(limit, declared, targetOutline, declStart)
            JavaScriptTokenKind.KW_GLOBAL -> {
                if (declared && peekNonCommentKind(1, limit) == JavaScriptTokenKind.LBRACE) {
                    parseNamespaceDecl(limit, declared, targetOutline, declStart)
                } else {
                    parseStatement(limit, targetOutline)
                }
            }
            JavaScriptTokenKind.KW_ABSTRACT -> {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.KW_CLASS) {
                    advanceToken(limit)
                    parseClassDecl(limit, isAbstract = true, isDeclared = declared, decorators, targetOutline, declStart)
                } else {
                    parseStatement(limit, targetOutline)
                }
            }
            JavaScriptTokenKind.KW_CLASS ->
                parseClassDecl(limit, isAbstract = false, isDeclared = declared, decorators, targetOutline, declStart)
            JavaScriptTokenKind.KW_FUNCTION ->
                parseFunctionDecl(limit, isAsync = false, isDeclared = declared, decorators, targetOutline, declStart)
            JavaScriptTokenKind.KW_ASYNC -> {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.KW_FUNCTION) {
                    advanceToken(limit)
                    parseFunctionDecl(limit, isAsync = true, isDeclared = declared, decorators, targetOutline, declStart)
                } else {
                    parseStatement(limit, targetOutline)
                }
            }
            JavaScriptTokenKind.KW_CONST -> {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.KW_ENUM) {
                    advanceToken(limit)
                    parseEnumDecl(limit, isConst = true, isDeclared = declared, targetOutline, declStart)
                } else {
                    parseVariableDecl(limit, declared, targetOutline, declStart)
                }
            }
            JavaScriptTokenKind.KW_LET, JavaScriptTokenKind.KW_VAR ->
                parseVariableDecl(limit, declared, targetOutline, declStart)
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
                if (prevSingle == null && list == null) single = decName
                else {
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

    private fun parseImportDecl(limit: Int): TypeScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_IMPORT, start) else -1
        advanceToken(limit) // import

        if (curKind == JavaScriptTokenKind.LPAREN) {
            skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
            consumeOptionalSemicolon(limit)
            val end = previousEnd(start)
            if (nodeCst >= 0 && cst != null) cst.finishNode(end)
            return TypeScriptAstNode.StatementNode("ImportCall", range = TextRange.of(start, end))
        }

        var isTypeOnly = false
        if (curKind == JavaScriptTokenKind.KW_TYPE) {
            val nxt = peekNonCommentKind(1, limit)
            if (nxt != JavaScriptTokenKind.KW_FROM && nxt != JavaScriptTokenKind.COMMA && nxt != JavaScriptTokenKind.ASSIGN) {
                isTypeOnly = true
                advanceToken(limit)
            }
        }

        if (curKind == JavaScriptTokenKind.STRING) {
            val curIdx = tokenCursor
            val spec = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
            advanceToken(limit)
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(start, previousEnd(start))
            addImport(AstImportRef(spec, range, isTypeOnly = isTypeOnly))
            if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
            return TypeScriptAstNode.ImportDecl(spec, isTypeOnly = isTypeOnly, range = range)
        }

        var defaultBinding: String? = null
        var namespaceBinding: String? = null
        var alias: String? = null
        var isWildcard = false
        var named: ArrayList<TypeScriptAstNode.ImportSpecifier>? = null

        if (isIdentifierLike(curKind)) {
            defaultBinding = internCurrent()
            alias = defaultBinding
            advanceToken(limit)
            // import Foo = require('mod')
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                advanceToken(limit)
                val rhsStart = currentStart()
                var spec = ""
                if (curKind == JavaScriptTokenKind.IDENT) {
                    val reqIdx = tokenCursor
                    val reqS = tokenStarts[reqIdx]
                    val reqE = tokenEnds[reqIdx]
                    if (reqE - reqS == 7 && text.regionMatches(reqS, "require", 0, 7)) {
                        advanceToken(limit)
                        if (curKind == JavaScriptTokenKind.LPAREN) {
                            advanceToken(limit)
                            if (curKind == JavaScriptTokenKind.STRING) {
                                val strIdx = tokenCursor
                                spec = unquoteRange(tokenStarts[strIdx], tokenEnds[strIdx])
                                advanceToken(limit)
                            }
                            if (curKind == JavaScriptTokenKind.RPAREN) advanceToken(limit)
                        }
                    } else {
                        while (tokenCursor < limit && curKind != JavaScriptTokenKind.SEMI && !isPrecededByNewline()) {
                            advanceToken(limit)
                        }
                        spec = interner.intern(text, rhsStart, previousEnd(rhsStart))
                    }
                } else {
                    while (tokenCursor < limit && curKind != JavaScriptTokenKind.SEMI && !isPrecededByNewline()) {
                        advanceToken(limit)
                    }
                    spec = interner.intern(text, rhsStart, previousEnd(rhsStart))
                }
                consumeOptionalSemicolon(limit)
                val range = TextRange.of(start, previousEnd(start))
                if (spec.isNotEmpty()) addImport(AstImportRef(spec, range, alias = defaultBinding, isTypeOnly = isTypeOnly))
                if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
                return TypeScriptAstNode.ImportDecl(spec, defaultBinding = defaultBinding, isTypeOnly = isTypeOnly, isImportEquals = true, range = range)
            }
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
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val itemStart = currentStart()
                var itemTypeOnly = isTypeOnly
                if (curKind == JavaScriptTokenKind.KW_TYPE) {
                    val nxt = peekNonCommentKind(1, limit)
                    if (nxt != JavaScriptTokenKind.COMMA && nxt != JavaScriptTokenKind.RBRACE && nxt != JavaScriptTokenKind.KW_AS) {
                        itemTypeOnly = true
                        advanceToken(limit)
                    }
                }
                if (!isIdentifierLike(curKind)) {
                    reportError(currentRange(), "TS_EXPECTED_IDENT", "Expected import specifier")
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
                val list = named ?: ArrayList<TypeScriptAstNode.ImportSpecifier>(4).also { named = it }
                list.add(TypeScriptAstNode.ImportSpecifier(imported, local, itemTypeOnly, TextRange.of(itemStart, itemEnd)))
                if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else if (curKind != JavaScriptTokenKind.RBRACE) break
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "TS_EXPECTED_RBRACE", "Expected '}' closing import specifiers", listOf("}"))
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
                reportError(currentRange(), "TS_EXPECTED_MODULE_SPEC", "Expected module specifier string")
            }
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(start, previousEnd(start))
        if (specifier.isNotEmpty()) {
            addImport(AstImportRef(specifier, range, alias = alias, isWildcard = isWildcard, isTypeOnly = isTypeOnly))
        }
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return TypeScriptAstNode.ImportDecl(specifier, defaultBinding, namespaceBinding, named ?: emptyList(), isTypeOnly, range = range)
    }

    private fun parseExportDecl(
        limit: Int,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        isDeclared: Boolean
    ): TypeScriptAstNode {
        val start = currentStart()
        val nodeCst = if (cst != null) cst.startNode(CST_EXPORT, start) else -1
        advanceToken(limit) // export

        var singleName: String? = null
        var extraNames: ArrayList<String>? = null
        var isDefault = false
        var isTypeOnly = false
        var sourceSpecifier: String? = null
        var decl: TypeScriptAstNode? = null

        if (curKind == JavaScriptTokenKind.KW_TYPE) {
            val nxt = peekNonCommentKind(1, limit)
            if (nxt == JavaScriptTokenKind.LBRACE || nxt == JavaScriptTokenKind.STAR) {
                isTypeOnly = true
                advanceToken(limit)
            }
        }

        if (curKind == JavaScriptTokenKind.ASSIGN) {
            advanceToken(limit)
            decl = parseExpression(limit)
            consumeOptionalSemicolon(limit)
            singleName = "="
        } else if (curKind == JavaScriptTokenKind.KW_DEFAULT) {
            isDefault = true
            advanceToken(limit)
            decl = parseTopLevelItem(limit, targetOutline, isDeclared)
            when (decl) {
                is TypeScriptAstNode.ClassDecl -> singleName = decl.name
                is TypeScriptAstNode.InterfaceDecl -> singleName = decl.name
                is TypeScriptAstNode.TypeAliasDecl -> singleName = decl.name
                is TypeScriptAstNode.EnumDecl -> singleName = decl.name
                is TypeScriptAstNode.NamespaceDecl -> singleName = decl.name
                is TypeScriptAstNode.FunctionDecl -> singleName = decl.name
                is TypeScriptAstNode.VariableDecl -> {
                    val vNames = decl.names
                    if (vNames.size == 1) singleName = vNames[0]
                    else if (vNames.size > 1) extraNames = ArrayList(vNames)
                }
                else -> {}
            }
            if (singleName == null && extraNames == null) singleName = "default"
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
                if (curKind == JavaScriptTokenKind.KW_TYPE) {
                    val nxt = peekNonCommentKind(1, limit)
                    if (nxt != JavaScriptTokenKind.COMMA && nxt != JavaScriptTokenKind.RBRACE) {
                        advanceToken(limit)
                    }
                }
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
            decl = parseTopLevelItem(limit, targetOutline, isDeclared)
            when (decl) {
                is TypeScriptAstNode.ClassDecl -> singleName = decl.name
                is TypeScriptAstNode.InterfaceDecl -> singleName = decl.name
                is TypeScriptAstNode.TypeAliasDecl -> singleName = decl.name
                is TypeScriptAstNode.EnumDecl -> singleName = decl.name
                is TypeScriptAstNode.NamespaceDecl -> singleName = decl.name
                is TypeScriptAstNode.FunctionDecl -> singleName = decl.name
                is TypeScriptAstNode.VariableDecl -> {
                    val vNames = decl.names
                    if (vNames.size == 1) singleName = vNames[0]
                    else if (vNames.size > 1) extraNames = ArrayList(vNames)
                }
                else -> {}
            }
        }

        val range = TextRange.of(start, previousEnd(start))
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
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return TypeScriptAstNode.ExportDecl(exportedNames, isDefault, isTypeOnly, sourceSpecifier, decl, range)
    }

    private fun parseTypeAliasDecl(
        limit: Int,
        isDeclared: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_TYPE_ALIAS, declStart) else -1
        advanceToken(limit) // type
        var name = "<anonymous>"
        var selRange: TextRange? = null
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)
        var typeText = ""
        if (curKind == JavaScriptTokenKind.ASSIGN) {
            advanceToken(limit)
            val tStart = currentStart()
            skipTypeExpression(limit)
            val tEnd = previousEnd(tStart)
            typeText = interner.intern(text, tStart, tEnd)
        } else {
            reportError(currentRange(), "TS_EXPECTED_ASSIGN", "Expected '=' in type alias '$name'")
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        val resolvedSel = selRange ?: range
        targetOutline?.add(AstOutlineSymbol(name, "type", AstOutlineSymbolKind.TYPE_PARAMETER, range, resolvedSel))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return TypeScriptAstNode.TypeAliasDecl(name, resolvedSel, typeParams, typeText, isDeclared, range)
    }

    private fun parseInterfaceDecl(
        limit: Int,
        isDeclared: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_INTERFACE, declStart) else -1
        val foldSlot = openFold(declStart)
        advanceToken(limit) // interface
        val name: String
        val selRange: TextRange
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            name = "<anonymous>"
            selRange = TextRange.of(declStart, currentEnd())
        }
        val typeParams = parseTypeParameterList(limit)
        var extendsTypes: ArrayList<String>? = null
        if (curKind == JavaScriptTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.LBRACE) {
                val eStart = currentStart()
                skipSingleTypeReference(limit)
                val eEnd = previousEnd(eStart)
                if (eEnd > eStart) {
                    val list = extendsTypes ?: ArrayList<String>(2).also { extendsTypes = it }
                    list.add(interner.intern(text, eStart, eEnd))
                }
                if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        var singleMember: TypeScriptAstNode? = null
        var secondMember: TypeScriptAstNode? = null
        var members: ArrayList<TypeScriptAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == JavaScriptTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val prev = tokenCursor
                if (curKind == JavaScriptTokenKind.SEMI || curKind == JavaScriptTokenKind.COMMA) {
                    advanceToken(limit)
                    continue
                }
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                val member = parseInterfaceMember(limit, mo)
                if (member != null) {
                    val m1 = singleMember
                    val m2 = secondMember
                    if (m1 == null) singleMember = member
                    else if (m2 == null && members == null) secondMember = member
                    else {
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
                reportError(currentRange(), "TS_EXPECTED_RBRACE", "Expected '}' closing interface '$name'", listOf("}"))
            }
        } else {
            reportError(currentRange(), "TS_EXPECTED_LBRACE", "Expected '{' in interface '$name'", listOf("{"))
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_INTERFACE, name)
        val extList = extendsTypes ?: emptyList()
        targetOutline?.add(
            AstOutlineSymbol(
                name = name,
                detail = when {
                    extList.isEmpty() -> "interface"
                    extList.size == 1 -> "extends ${extList[0]}"
                    else -> "extends ${extList.joinToString()}"
                },
                kind = AstOutlineSymbolKind.INTERFACE,
                range = range,
                selectionRange = selRange,
                children = memberOutlines ?: emptyList()
            )
        )
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        val memberList = members ?: when {
            singleMember == null -> emptyList()
            secondMember == null -> listOf(singleMember)
            else -> listOf(singleMember, secondMember)
        }
        return TypeScriptAstNode.InterfaceDecl(name, selRange, typeParams, extList, memberList, isDeclared, range)
    }

    private fun parseInterfaceMember(
        limit: Int,
        memberOutlines: MutableList<AstOutlineSymbol>
    ): TypeScriptAstNode? {
        val mStart = currentStart()
        var isReadonly = false
        if (curKind == JavaScriptTokenKind.KW_READONLY) {
            isReadonly = true
            advanceToken(limit)
        }
        if (curKind == JavaScriptTokenKind.LBRACKET) {
            skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
            var typeText: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            consumeInterfaceMemberTerminator(limit)
            val mRange = TextRange.of(mStart, previousEnd(mStart))
            return TypeScriptAstNode.FieldDecl("[index]", mRange, typeText = typeText, isReadonly = isReadonly, range = mRange)
        }
        if (curKind == JavaScriptTokenKind.LPAREN || curKind == JavaScriptTokenKind.LT) {
            val tp = parseTypeParameterList(limit)
            val params = parseParameterList(limit)
            var ret: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtSemicolonOrCommaOrBrace = true)
                ret = interner.intern(text, tStart, previousEnd(tStart))
            }
            consumeInterfaceMemberTerminator(limit)
            val mRange = TextRange.of(mStart, previousEnd(mStart))
            return TypeScriptAstNode.MethodDecl("()", mRange, tp, params, ret, range = mRange)
        }
        val selRange = currentRange()
        if (!isIdentifierLike(curKind) && !isKeywordToken(curKind) && curKind != JavaScriptTokenKind.STRING) {
            advanceToken(limit)
            return null
        }
        val name = internCurrent()
        advanceToken(limit)
        var isOptional = false
        if (curKind == JavaScriptTokenKind.QUESTION) {
            isOptional = true
            advanceToken(limit)
        }
        if (curKind == JavaScriptTokenKind.LPAREN || curKind == JavaScriptTokenKind.LT) {
            val tp = parseTypeParameterList(limit)
            val params = parseParameterList(limit)
            var ret: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtSemicolonOrCommaOrBrace = true)
                ret = interner.intern(text, tStart, previousEnd(tStart))
            }
            consumeInterfaceMemberTerminator(limit)
            val mRange = TextRange.of(mStart, previousEnd(mStart))
            memberOutlines.add(AstOutlineSymbol(name, ret, AstOutlineSymbolKind.METHOD, mRange, selRange))
            return TypeScriptAstNode.MethodDecl(name, selRange, tp, params, ret, range = mRange)
        } else {
            var typeText: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            consumeInterfaceMemberTerminator(limit)
            val mRange = TextRange.of(mStart, previousEnd(mStart))
            memberOutlines.add(AstOutlineSymbol(name, typeText, AstOutlineSymbolKind.PROPERTY, mRange, selRange))
            return TypeScriptAstNode.FieldDecl(name, selRange, typeText = typeText, isReadonly = isReadonly, isOptional = isOptional, range = mRange)
        }
    }

    private fun consumeInterfaceMemberTerminator(limit: Int) {
        if (tokenCursor < limit && (curKind == JavaScriptTokenKind.SEMI || curKind == JavaScriptTokenKind.COMMA)) {
            advanceToken(limit)
        }
    }

    private fun parseEnumDecl(
        limit: Int,
        isConst: Boolean,
        isDeclared: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_ENUM, declStart) else -1
        val foldSlot = openFold(declStart)
        advanceToken(limit) // enum
        val name: String
        val selRange: TextRange
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            name = "<anonymous>"
            selRange = TextRange.of(declStart, currentEnd())
        }
        var members: ArrayList<TypeScriptAstNode.EnumMemberDecl>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == JavaScriptTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val mStart = currentStart()
                if (isIdentifierLike(curKind) || curKind == JavaScriptTokenKind.STRING) {
                    val mName = internCurrent()
                    val mSel = currentRange()
                    advanceToken(limit)
                    var hasInit = false
                    if (curKind == JavaScriptTokenKind.ASSIGN) {
                        hasInit = true
                        advanceToken(limit)
                        parseExpression(limit)
                    }
                    val mRange = TextRange.of(mStart, previousEnd(mStart))
                    (members ?: ArrayList<TypeScriptAstNode.EnumMemberDecl>(4).also { members = it })
                        .add(TypeScriptAstNode.EnumMemberDecl(mName, mSel, hasInit, mRange))
                    (memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it })
                        .add(AstOutlineSymbol(mName, null, AstOutlineSymbolKind.ENUM_MEMBER, mRange, mSel))
                } else {
                    advanceToken(limit)
                }
                if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else if (curKind != JavaScriptTokenKind.RBRACE) break
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_ENUM, name)
        targetOutline?.add(AstOutlineSymbol(name, "enum", AstOutlineSymbolKind.ENUM, range, selRange, memberOutlines ?: emptyList()))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return TypeScriptAstNode.EnumDecl(name, selRange, isConst, isDeclared, members ?: emptyList(), range)
    }

    private fun parseNamespaceDecl(
        limit: Int,
        isDeclared: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val foldSlot = openFold(declStart)
        val isModule = curKind == JavaScriptTokenKind.KW_MODULE
        advanceToken(limit) // namespace / module / global
        val nameStart = currentStart()
        var selRange = currentRange()
        var name = "global"
        if (curKind == JavaScriptTokenKind.STRING) {
            val curIdx = tokenCursor
            name = unquoteRange(tokenStarts[curIdx], tokenEnds[curIdx])
            selRange = currentRange()
            advanceToken(limit)
        } else if (isIdentifierLike(curKind)) {
            var nameEnd = currentEnd()
            advanceToken(limit)
            while (tokenCursor < limit && curKind == JavaScriptTokenKind.DOT) {
                advanceToken(limit)
                if (isIdentifierLike(curKind)) {
                    nameEnd = currentEnd()
                    advanceToken(limit)
                }
            }
            name = interner.intern(text, nameStart, nameEnd)
            selRange = TextRange.of(nameStart, nameEnd)
        }
        var members: ArrayList<TypeScriptAstNode>? = null
        var memberOutlines: ArrayList<AstOutlineSymbol>? = null
        if (curKind == JavaScriptTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
                val prev = tokenCursor
                val mo = memberOutlines ?: ArrayList<AstOutlineSymbol>(4).also { memberOutlines = it }
                parseTopLevelItem(limit, mo, isDeclared)?.let {
                    (members ?: ArrayList<TypeScriptAstNode>(4).also { members = it }).add(it)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (curKind == JavaScriptTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        } else {
            consumeOptionalSemicolon(limit)
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_REGION, name)
        targetOutline?.add(AstOutlineSymbol(name, if (isModule) "module" else "namespace", AstOutlineSymbolKind.NAMESPACE, range, selRange, memberOutlines ?: emptyList()))
        return TypeScriptAstNode.NamespaceDecl(name, selRange, isModule, isDeclared, members ?: emptyList(), range)
    }

    private fun parseClassDecl(
        limit: Int,
        isAbstract: Boolean,
        isDeclared: Boolean,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_CLASS, declStart) else -1
        val foldSlot = openFold(declStart)
        advanceToken(limit) // class
        val name: String
        val selRange: TextRange
        if (isIdentifierLike(curKind)) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else {
            name = "<anonymous>"
            selRange = TextRange.of(declStart, currentEnd())
        }
        val typeParams = parseTypeParameterList(limit)
        var superClass: String? = null
        if (curKind == JavaScriptTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            val supStart = currentStart()
            val sup = parseExpression(limit, stopOnBrace = true, stopOnImplements = true)
            superClass = interner.intern(text, supStart, sup.range.end)
        }
        var implementsList: ArrayList<String>? = null
        if (curKind == JavaScriptTokenKind.KW_IMPLEMENTS) {
            advanceToken(limit)
            while (tokenCursor < limit && curKind != JavaScriptTokenKind.LBRACE) {
                val iStart = currentStart()
                skipSingleTypeReference(limit)
                val iEnd = previousEnd(iStart)
                if (iEnd > iStart) {
                    (implementsList ?: ArrayList<String>(2).also { implementsList = it })
                        .add(interner.intern(text, iStart, iEnd))
                }
                if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        var singleMember: TypeScriptAstNode? = null
        var secondMember: TypeScriptAstNode? = null
        var members: ArrayList<TypeScriptAstNode>? = null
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
                    if (m1 == null) singleMember = member
                    else if (m2 == null && members == null) secondMember = member
                    else {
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
                reportError(currentRange(), "TS_EXPECTED_RBRACE", "Expected '}' closing class '$name'", listOf("}"))
            }
        } else {
            reportError(currentRange(), "TS_EXPECTED_LBRACE", "Expected '{' for class '$name'", listOf("{"))
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_CLASS, name)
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
        val memberList = members ?: when {
            singleMember == null -> emptyList()
            secondMember == null -> listOf(singleMember)
            else -> listOf(singleMember, secondMember)
        }
        return TypeScriptAstNode.ClassDecl(name, selRange, typeParams, superClass, implementsList ?: emptyList(), memberList, isAbstract, isDeclared, decorators, range)
    }

    private fun parseClassMember(
        limit: Int,
        memberOutlines: MutableList<AstOutlineSymbol>
    ): TypeScriptAstNode? {
        val decorators = parseDecorators(limit)
        if (curKind == JavaScriptTokenKind.RBRACE) return null
        val start = currentStart()
        var visibility: String? = null
        var isStatic = false
        var isAbstract = false
        var isOverride = false
        var isReadonly = false
        var isAsync = false

        loop@ while (tokenCursor < limit) {
            when (curKind) {
                JavaScriptTokenKind.KW_PUBLIC -> { visibility = "public"; advanceToken(limit) }
                JavaScriptTokenKind.KW_PRIVATE -> { visibility = "private"; advanceToken(limit) }
                JavaScriptTokenKind.KW_PROTECTED -> { visibility = "protected"; advanceToken(limit) }
                JavaScriptTokenKind.KW_STATIC -> {
                    isStatic = true
                    advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.LBRACE) {
                        val block = parseBlockStmt(limit)
                        return TypeScriptAstNode.StatementNode("StaticBlock", listOf(block), TextRange.of(start, block.range.end))
                    }
                }
                JavaScriptTokenKind.KW_ABSTRACT -> {
                    isAbstract = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.KW_OVERRIDE -> {
                    isOverride = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.KW_READONLY -> {
                    isReadonly = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.KW_ASYNC -> {
                    val nxt = peekNonCommentKind(1, limit)
                    if (nxt != JavaScriptTokenKind.LPAREN && nxt != JavaScriptTokenKind.COLON) {
                        isAsync = true
                        advanceToken(limit)
                    } else break@loop
                }
                JavaScriptTokenKind.KW_GET, JavaScriptTokenKind.KW_SET -> {
                    val nxt = peekNonCommentKind(1, limit)
                    if (nxt != JavaScriptTokenKind.LPAREN && nxt != JavaScriptTokenKind.COLON && nxt != JavaScriptTokenKind.ASSIGN) {
                        advanceToken(limit)
                    } else break@loop
                }
                else -> break@loop
            }
        }

        if (curKind == JavaScriptTokenKind.LBRACKET) {
            skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
            var typeText: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            consumeOptionalSemicolon(limit)
            val r = TextRange.of(start, previousEnd(start))
            return TypeScriptAstNode.FieldDecl("[index]", r, typeText, visibility, isStatic, isReadonly, range = r)
        }

        var isPrivateField = false
        val memberName: String
        val selRange = currentRange()
        if (curKind == JavaScriptTokenKind.PRIVATE_IDENT) {
            isPrivateField = true
            memberName = internCurrent()
            advanceToken(limit)
        } else if (isIdentifierLike(curKind) || isKeywordToken(curKind) || curKind == JavaScriptTokenKind.STRING) {
            memberName = internCurrent()
            advanceToken(limit)
        } else {
            reportError(currentRange(), "TS_EXPECTED_MEMBER", "Expected class member name")
            return null
        }

        var isOptional = false
        if (curKind == JavaScriptTokenKind.QUESTION || curKind == JavaScriptTokenKind.BANG) {
            isOptional = curKind == JavaScriptTokenKind.QUESTION
            advanceToken(limit)
        }

        if (curKind == JavaScriptTokenKind.LPAREN || curKind == JavaScriptTokenKind.LT) {
            val foldSlot = openFold(start)
            val tp = parseTypeParameterList(limit)
            val params = parseParameterList(limit)
            var ret: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtBrace = true, stopAtSemicolonOrCommaOrBrace = true)
                ret = interner.intern(text, tStart, previousEnd(tStart))
            }
            val body = if (curKind == JavaScriptTokenKind.LBRACE) parseBlockStmt(limit, addFold = false) else {
                consumeOptionalSemicolon(limit)
                null
            }
            val range = TextRange.of(start, body?.range?.end ?: previousEnd(start))
            val isCtor = !isStatic && memberName == "constructor"
            val symKind = if (isCtor) AstOutlineSymbolKind.CONSTRUCTOR else AstOutlineSymbolKind.METHOD
            closeFold(foldSlot, range.end, FOLD_METHOD, memberName)
            memberOutlines.add(AstOutlineSymbol(memberName, ret, symKind, range, selRange))
            return TypeScriptAstNode.MethodDecl(
                name = memberName,
                selectionRange = selRange,
                typeParameters = tp,
                parameters = params,
                returnType = ret,
                body = body,
                visibility = visibility,
                isStatic = isStatic,
                isAbstract = isAbstract,
                isOverride = isOverride,
                isAsync = isAsync,
                isConstructor = isCtor,
                decorators = decorators,
                range = range
            )
        } else {
            var typeText: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtAssign = true, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(start, previousEnd(start))
            memberOutlines.add(AstOutlineSymbol(memberName, typeText, AstOutlineSymbolKind.FIELD, range, selRange))
            return TypeScriptAstNode.FieldDecl(memberName, selRange, typeText, visibility, isStatic, isReadonly, isOptional, isPrivateField, decorators, range)
        }
    }

    private fun parseFunctionDecl(
        limit: Int,
        isAsync: Boolean,
        isDeclared: Boolean,
        decorators: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val nodeCst = if (cst != null) cst.startNode(CST_FUNCTION, declStart) else -1
        val foldSlot = openFold(declStart)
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
            selRange = TextRange.of(declStart, currentEnd())
        }
        val tp = parseTypeParameterList(limit)
        val params = parseParameterList(limit)
        var returnType: String? = null
        if (curKind == JavaScriptTokenKind.COLON) {
            advanceToken(limit)
            val tStart = currentStart()
            skipTypeExpression(limit, stopAtBrace = true, stopAtSemicolonOrCommaOrBrace = true)
            returnType = interner.intern(text, tStart, previousEnd(tStart))
        }
        val body = if (curKind == JavaScriptTokenKind.LBRACE) {
            parseBlockStmt(limit, addFold = false)
        } else {
            consumeOptionalSemicolon(limit)
            null
        }
        val range = TextRange.of(declStart, body?.range?.end ?: previousEnd(declStart))
        closeFold(foldSlot, range.end, FOLD_FUNCTION, name)
        targetOutline?.add(AstOutlineSymbol(name, returnType, AstOutlineSymbolKind.FUNCTION, range, selRange))
        if (nodeCst >= 0 && cst != null) cst.finishNode(range.end)
        return TypeScriptAstNode.FunctionDecl(name, selRange, tp, params, returnType, body, isAsync, isGenerator, isDeclared, decorators, range)
    }

    private fun parseVariableDecl(
        limit: Int,
        isDeclared: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): TypeScriptAstNode {
        val declKind = when (curKind) {
            JavaScriptTokenKind.KW_CONST -> "const"
            JavaScriptTokenKind.KW_LET -> "let"
            else -> "var"
        }
        advanceToken(limit) // const / let / var
        var singleName: String? = null
        var multiNames: ArrayList<String>? = null
        var selRange: TextRange? = null
        var typeText: String? = null

        while (tokenCursor < limit) {
            val bStart = currentStart()
            if (curKind == JavaScriptTokenKind.LBRACE) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                val n = interner.intern(text, bStart, previousEnd(bStart))
                val prev = singleName
                if (prev == null && multiNames == null) singleName = n
                else {
                    var l = multiNames
                    if (l == null) {
                        l = ArrayList(4)
                        if (prev != null) l.add(prev)
                        multiNames = l
                    }
                    l.add(n)
                }
            } else if (curKind == JavaScriptTokenKind.LBRACKET) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                val n = interner.intern(text, bStart, previousEnd(bStart))
                val prev = singleName
                if (prev == null && multiNames == null) singleName = n
                else {
                    var l = multiNames
                    if (l == null) {
                        l = ArrayList(4)
                        if (prev != null) l.add(prev)
                        multiNames = l
                    }
                    l.add(n)
                }
            } else if (isIdentifierLike(curKind)) {
                val n = internCurrent()
                val prev = singleName
                if (prev == null && multiNames == null) {
                    selRange = currentRange()
                    singleName = n
                } else {
                    var l = multiNames
                    if (l == null) {
                        l = ArrayList(4)
                        if (prev != null) l.add(prev)
                        multiNames = l
                    }
                    l.add(n)
                }
                advanceToken(limit)
            } else {
                break
            }
            if (curKind == JavaScriptTokenKind.BANG) advanceToken(limit)
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtAssign = true, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
            if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else break
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        val resolvedSel = selRange ?: range
        val symKind = if (declKind == "const") AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE
        val mn = multiNames
        val sn = singleName
        val names: List<String> = mn ?: if (sn != null) listOf(sn) else emptyList()
        if (targetOutline != null) {
            if (mn != null) {
                for (i in 0 until mn.size) {
                    val n = mn[i]
                    if (!n.startsWith("{") && !n.startsWith("[")) {
                        targetOutline.add(AstOutlineSymbol(n, typeText ?: declKind, symKind, range, resolvedSel))
                    }
                }
            } else if (sn != null) {
                if (!sn.startsWith("{") && !sn.startsWith("[")) {
                    targetOutline.add(AstOutlineSymbol(sn, typeText ?: declKind, symKind, range, resolvedSel))
                }
            }
        }
        return TypeScriptAstNode.VariableDecl(declKind, names, typeText, resolvedSel, isDeclared, range)
    }

    private fun parseParameterList(limit: Int): List<TypeScriptAstNode.ParameterDecl> {
        if (curKind != JavaScriptTokenKind.LPAREN) return emptyList()
        if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.RPAREN) {
            pushOpenBracket(tokenCursor, '(')
            advanceToken(limit)
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
            return emptyList()
        }
        var singleParam: TypeScriptAstNode.ParameterDecl? = null
        var secondParam: TypeScriptAstNode.ParameterDecl? = null
        var params: ArrayList<TypeScriptAstNode.ParameterDecl>? = null
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && curKind != JavaScriptTokenKind.RPAREN) {
            val pStart = currentStart()
            var visibility: String? = null
            var isReadonly = false
            while (tokenCursor < limit) {
                when (curKind) {
                    JavaScriptTokenKind.KW_PUBLIC -> { visibility = "public"; advanceToken(limit) }
                    JavaScriptTokenKind.KW_PRIVATE -> { visibility = "private"; advanceToken(limit) }
                    JavaScriptTokenKind.KW_PROTECTED -> { visibility = "protected"; advanceToken(limit) }
                    JavaScriptTokenKind.KW_READONLY -> { isReadonly = true; advanceToken(limit) }
                    JavaScriptTokenKind.KW_OVERRIDE -> advanceToken(limit)
                    else -> break
                }
            }
            var isRest = false
            if (curKind == JavaScriptTokenKind.ELLIPSIS) {
                isRest = true
                advanceToken(limit)
            }
            val pName: String
            val pSel: TextRange
            if (curKind == JavaScriptTokenKind.LBRACE) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.RBRACE)
                val pEnd0 = previousEnd(pStart)
                pName = interner.intern(text, pStart, pEnd0)
                pSel = TextRange.of(pStart, pEnd0)
            } else if (curKind == JavaScriptTokenKind.LBRACKET) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.RBRACKET)
                val pEnd0 = previousEnd(pStart)
                pName = interner.intern(text, pStart, pEnd0)
                pSel = TextRange.of(pStart, pEnd0)
            } else if (isIdentifierLike(curKind) || curKind == JavaScriptTokenKind.KW_THIS) {
                pName = internCurrent()
                pSel = currentRange()
                advanceToken(limit)
            } else if (curKind == JavaScriptTokenKind.RBRACE || curKind == JavaScriptTokenKind.SEMI) {
                break
            } else {
                reportError(currentRange(), "TS_EXPECTED_PARAM", "Expected parameter name")
                advanceToken(limit)
                continue
            }
            var isOptional = false
            if (curKind == JavaScriptTokenKind.QUESTION) {
                isOptional = true
                advanceToken(limit)
            }
            var typeText: String? = null
            if (curKind == JavaScriptTokenKind.COLON) {
                advanceToken(limit)
                val tStart = currentStart()
                skipTypeExpression(limit, stopAtAssign = true, stopAtParenClose = true, stopAtSemicolonOrCommaOrBrace = true)
                typeText = interner.intern(text, tStart, previousEnd(tStart))
            }
            if (curKind == JavaScriptTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit)
            }
            val pDecl = TypeScriptAstNode.ParameterDecl(pName, typeText, isOptional, isRest, visibility, isReadonly, pSel, TextRange.of(pStart, previousEnd(pStart)))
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
            if (curKind == JavaScriptTokenKind.COMMA) advanceToken(limit) else if (curKind != JavaScriptTokenKind.RPAREN) break
        }
        if (curKind == JavaScriptTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "TS_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params ?: when {
            singleParam == null -> emptyList()
            secondParam == null -> listOf(singleParam)
            else -> listOf(singleParam, secondParam)
        }
    }

    private fun parseTypeParameterList(limit: Int): List<String> {
        if (curKind != JavaScriptTokenKind.LT) return emptyList()
        var single: String? = null
        var list: ArrayList<String>? = null
        advanceToken(limit) // <
        var depth = 1
        var currentStart = currentStart()
        while (tokenCursor < limit && depth > 0) {
            val k = curKind
            if (k == JavaScriptTokenKind.LT) {
                depth++
            } else if (k == JavaScriptTokenKind.GT) {
                depth--
                if (depth == 0) {
                    val end = previousEnd(currentStart)
                    if (end > currentStart) {
                        val tp = interner.intern(text, currentStart, end)
                        val prevTp = single
                        if (prevTp == null && list == null) single = tp
                        else {
                            var l = list
                            if (l == null) {
                                l = ArrayList(4)
                                if (prevTp != null) l.add(prevTp)
                                list = l
                            }
                            l.add(tp)
                        }
                    }
                    advanceToken(limit)
                    break
                }
            } else if (k == JavaScriptTokenKind.SHR && depth >= 2) {
                depth -= 2
                if (depth == 0) {
                    val end = previousEnd(currentStart)
                    if (end > currentStart) {
                        val tp = interner.intern(text, currentStart, end)
                        val prevTp = single
                        if (prevTp == null && list == null) single = tp
                        else {
                            var l = list
                            if (l == null) {
                                l = ArrayList(4)
                                if (prevTp != null) l.add(prevTp)
                                list = l
                            }
                            l.add(tp)
                        }
                    }
                    advanceToken(limit)
                    break
                }
            } else if (k == JavaScriptTokenKind.COMMA && depth == 1) {
                val end = previousEnd(currentStart)
                if (end > currentStart) {
                    val tp = interner.intern(text, currentStart, end)
                    val prevTp = single
                    if (prevTp == null && list == null) single = tp
                    else {
                        var l = list
                        if (l == null) {
                            l = ArrayList(4)
                            if (prevTp != null) l.add(prevTp)
                            list = l
                        }
                        l.add(tp)
                    }
                }
                advanceToken(limit)
                currentStart = currentStart()
                continue
            }
            advanceToken(limit)
        }
        return list ?: if (single != null) listOf(single) else emptyList()
    }

    private fun skipSingleTypeReference(limit: Int) {
        while (tokenCursor < limit) {
            val k = curKind
            if (k == JavaScriptTokenKind.COMMA || k == JavaScriptTokenKind.LBRACE || k == JavaScriptTokenKind.SEMI || k == JavaScriptTokenKind.RBRACE) {
                break
            }
            if (k == JavaScriptTokenKind.LT) {
                parseTypeParameterList(limit)
            } else if (k == JavaScriptTokenKind.LPAREN) {
                skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
            } else {
                advanceToken(limit)
            }
        }
    }

    private fun skipTypeExpression(
        limit: Int,
        stopAtAssign: Boolean = false,
        stopAtBrace: Boolean = false,
        stopAtParenClose: Boolean = false,
        stopAtSemicolonOrCommaOrBrace: Boolean = false
    ) {
        var paren = 0
        var bracket = 0
        var brace = 0
        var angle = 0
        var started = false
        var prevKind = JavaScriptTokenKind.EOF
        while (tokenCursor < limit) {
            val k = curKind
            if (paren == 0 && bracket == 0 && brace == 0 && angle == 0) {
                if (k == JavaScriptTokenKind.SEMI) break
                if (stopAtAssign && k == JavaScriptTokenKind.ASSIGN) break
                if (stopAtBrace && k == JavaScriptTokenKind.LBRACE) break
                if (stopAtParenClose && k == JavaScriptTokenKind.RPAREN) break
                if (stopAtSemicolonOrCommaOrBrace && (k == JavaScriptTokenKind.COMMA || k == JavaScriptTokenKind.RBRACE)) break
                if (started && isPrecededByNewline()) {
                    if (isStatementStarter(k)) break
                    if (!isTypeContinuationOperator(k) && !isTypeContinuationTrailing(prevKind)) break
                }
            }
            started = true
            prevKind = k
            when (k) {
                JavaScriptTokenKind.LPAREN -> paren++
                JavaScriptTokenKind.RPAREN -> if (paren > 0) paren-- else break
                JavaScriptTokenKind.LBRACKET -> bracket++
                JavaScriptTokenKind.RBRACKET -> if (bracket > 0) bracket-- else break
                JavaScriptTokenKind.LBRACE -> brace++
                JavaScriptTokenKind.RBRACE -> if (brace > 0) brace-- else break
                JavaScriptTokenKind.LT -> angle++
                JavaScriptTokenKind.GT -> if (angle > 0) angle--
                JavaScriptTokenKind.SHR -> if (angle >= 2) angle -= 2 else if (angle == 1) angle = 0
            }
            advanceToken(limit)
        }
    }

    private fun isTypeContinuationOperator(kind: Int): Boolean = when (kind) {
        JavaScriptTokenKind.PIPE, JavaScriptTokenKind.AMP, JavaScriptTokenKind.ARROW,
        JavaScriptTokenKind.QUESTION, JavaScriptTokenKind.COLON, JavaScriptTokenKind.DOT,
        JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.KW_EXTENDS, JavaScriptTokenKind.KW_IS -> true
        else -> false
    }

    private fun isTypeContinuationTrailing(kind: Int): Boolean = when (kind) {
        JavaScriptTokenKind.PIPE, JavaScriptTokenKind.AMP, JavaScriptTokenKind.ARROW,
        JavaScriptTokenKind.QUESTION, JavaScriptTokenKind.COLON, JavaScriptTokenKind.ASSIGN,
        JavaScriptTokenKind.COMMA, JavaScriptTokenKind.LT, JavaScriptTokenKind.LPAREN,
        JavaScriptTokenKind.LBRACKET, JavaScriptTokenKind.LBRACE, JavaScriptTokenKind.KW_EXTENDS,
        JavaScriptTokenKind.KW_KEYOF, JavaScriptTokenKind.KW_INFER, JavaScriptTokenKind.KW_TYPEOF,
        JavaScriptTokenKind.KW_READONLY, JavaScriptTokenKind.KW_IS, JavaScriptTokenKind.KW_ASSERTS,
        JavaScriptTokenKind.KW_UNIQUE -> true
        else -> false
    }

    private fun parseBlockStmt(limit: Int, addFold: Boolean = true): TypeScriptAstNode.BlockStmt {
        val start = currentStart()
        val foldSlot = if (addFold) openFold(start) else -1
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        var singleStmt: TypeScriptAstNode? = null
        var secondStmt: TypeScriptAstNode? = null
        var stmts: ArrayList<TypeScriptAstNode>? = null
        while (tokenCursor < limit && curKind != JavaScriptTokenKind.RBRACE) {
            val prev = tokenCursor
            val item = parseTopLevelItem(limit, null, isDeclared = false)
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
            reportError(currentRange(), "TS_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val range = TextRange.of(start, previousEnd(start))
        if (foldSlot >= 0) closeFold(foldSlot, range.end, FOLD_BLOCK, null)
        val resultStmts = stmts ?: when {
            singleStmt == null -> emptyList()
            secondStmt == null -> listOf(singleStmt)
            else -> listOf(singleStmt, secondStmt)
        }
        return TypeScriptAstNode.BlockStmt(resultStmts, range)
    }

    private fun parseStatement(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): TypeScriptAstNode? {
        val start = currentStart()
        return when (curKind) {
            JavaScriptTokenKind.LBRACE -> parseBlockStmt(limit)
            JavaScriptTokenKind.SEMI -> {
                val r = currentRange()
                advanceToken(limit)
                TypeScriptAstNode.StatementNode("Empty", range = r)
            }
            JavaScriptTokenKind.KW_IF -> {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val cons = parseStatement(limit, targetOutline)
                var alt: TypeScriptAstNode? = null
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
                TypeScriptAstNode.StatementNode("If", children, TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_FOR, JavaScriptTokenKind.KW_WHILE -> {
                val kindName = if (curKind == JavaScriptTokenKind.KW_FOR) "For" else "While"
                advanceToken(limit)
                if (kindName == "For" && curKind == JavaScriptTokenKind.KW_AWAIT) advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val body = parseStatement(limit, targetOutline)
                TypeScriptAstNode.StatementNode(kindName, if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_SWITCH -> {
                advanceToken(limit)
                if (curKind == JavaScriptTokenKind.LPAREN) skipBalancedGroup(limit, JavaScriptTokenKind.LPAREN, JavaScriptTokenKind.RPAREN)
                val body = if (curKind == JavaScriptTokenKind.LBRACE) parseBlockStmt(limit) else null
                TypeScriptAstNode.StatementNode("Switch", if (body != null) listOf(body) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_TRY -> {
                advanceToken(limit)
                val children = ArrayList<TypeScriptAstNode>(3)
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
                TypeScriptAstNode.StatementNode("Try", children, TextRange.of(start, previousEnd(start)))
            }
            JavaScriptTokenKind.KW_RETURN, JavaScriptTokenKind.KW_THROW -> {
                val stmtType = if (curKind == JavaScriptTokenKind.KW_RETURN) "Return" else "Throw"
                advanceToken(limit)
                val hasArg = tokenCursor < limit && !isPrecededByNewline() &&
                    curKind != JavaScriptTokenKind.SEMI && curKind != JavaScriptTokenKind.RBRACE
                val expr = if (hasArg) parseExpression(limit) else null
                consumeOptionalSemicolon(limit)
                TypeScriptAstNode.StatementNode(stmtType, if (expr != null) listOf(expr) else emptyList(), TextRange.of(start, previousEnd(start)))
            }
            else -> {
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                expr
            }
        }
    }

    private fun parseExpression(
        limit: Int,
        stopOnBrace: Boolean = false,
        stopOnImplements: Boolean = false
    ): TypeScriptAstNode {
        if (tokenCursor >= limit) return TypeScriptAstNode.ExpressionNode("Empty", range = currentRange())
        val start = currentStart()
        var singleChild: TypeScriptAstNode? = null
        var secondChild: TypeScriptAstNode? = null
        var children: ArrayList<TypeScriptAstNode>? = null
        var paren = 0
        var bracket = 0
        var expectPrimary = true
        var seenArrowAtTop = false
        var lastArrowBody: TypeScriptAstNode.BlockStmt? = null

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
                if (stopOnImplements && k == JavaScriptTokenKind.KW_IMPLEMENTS) break
                if (!expectPrimary && isPrecededByNewline() && !isExpressionContinuation(k)) break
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
                JavaScriptTokenKind.KW_AS, JavaScriptTokenKind.KW_SATISFIES -> {
                    advanceToken(limit)
                    if (k == JavaScriptTokenKind.KW_AS && curKind == JavaScriptTokenKind.KW_CONST) {
                        advanceToken(limit)
                    } else {
                        skipTypeExpression(limit, stopAtAssign = true, stopAtBrace = stopOnBrace, stopAtParenClose = true, stopAtSemicolonOrCommaOrBrace = true)
                    }
                    expectPrimary = false
                }
                JavaScriptTokenKind.LT -> {
                    if (expectPrimary && looksLikeJsxElement(limit)) {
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
                JavaScriptTokenKind.ARROW -> {
                    if (paren == 0 && bracket == 0) seenArrowAtTop = true
                    expectPrimary = true
                    advanceToken(limit)
                }
                JavaScriptTokenKind.IDENT, JavaScriptTokenKind.PRIVATE_IDENT, JavaScriptTokenKind.KW_THIS,
                JavaScriptTokenKind.KW_SUPER, JavaScriptTokenKind.KW_TRUE, JavaScriptTokenKind.KW_FALSE,
                JavaScriptTokenKind.KW_NULL, JavaScriptTokenKind.NUMBER, JavaScriptTokenKind.STRING,
                JavaScriptTokenKind.REGEX, JavaScriptTokenKind.TEMPLATE_NO_SUBST,
                JavaScriptTokenKind.PLUS_PLUS, JavaScriptTokenKind.MINUS_MINUS, JavaScriptTokenKind.BANG -> {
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
        if (seenArrowAtTop) {
            return TypeScriptAstNode.FunctionDecl("<arrow>", TextRange.of(start, start), body = lastArrowBody, range = range)
        }
        val childList = children ?: when {
            singleChild == null -> emptyList()
            secondChild == null -> listOf(singleChild)
            else -> listOf(singleChild, secondChild)
        }
        return TypeScriptAstNode.ExpressionNode("Expr", childList, range)
    }

    private fun isExpressionContinuation(kind: Int): Boolean = when (kind) {
        JavaScriptTokenKind.DOT, JavaScriptTokenKind.OPTIONAL_CHAIN, JavaScriptTokenKind.QUESTION,
        JavaScriptTokenKind.COLON, JavaScriptTokenKind.ARROW, JavaScriptTokenKind.ASSIGN,
        JavaScriptTokenKind.KW_AS, JavaScriptTokenKind.KW_SATISFIES,
        JavaScriptTokenKind.PLUS, JavaScriptTokenKind.MINUS, JavaScriptTokenKind.STAR,
        JavaScriptTokenKind.SLASH, JavaScriptTokenKind.PERCENT, JavaScriptTokenKind.STAR_STAR,
        JavaScriptTokenKind.EQ, JavaScriptTokenKind.NEQ, JavaScriptTokenKind.STRICT_EQ,
        JavaScriptTokenKind.STRICT_NEQ, JavaScriptTokenKind.LT, JavaScriptTokenKind.GT,
        JavaScriptTokenKind.LTE, JavaScriptTokenKind.GTE, JavaScriptTokenKind.AND_AND,
        JavaScriptTokenKind.OR_OR, JavaScriptTokenKind.NULLISH, JavaScriptTokenKind.AMP,
        JavaScriptTokenKind.PIPE, JavaScriptTokenKind.CARET -> true
        else -> false
    }

    private fun looksLikeJsxElement(limit: Int): Boolean {
        val next1 = peekNonCommentKind(1, limit)
        if (next1 == JavaScriptTokenKind.GT) return true
        if (!isIdentifierLike(next1)) return false
        val next2 = peekNonCommentKind(2, limit)
        if (!isTsx) {
            return next2 == JavaScriptTokenKind.SLASH || isIdentifierLike(next2)
        }
        if (next2 == JavaScriptTokenKind.COMMA || next2 == JavaScriptTokenKind.KW_EXTENDS) return false
        return true
    }

    private fun parseJsxElement(limit: Int): TypeScriptAstNode {
        val start = currentStart()
        advanceToken(limit) // <
        var tagName = ""
        if (curKind == JavaScriptTokenKind.GT) {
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
            if (curKind == JavaScriptTokenKind.LT) {
                parseTypeParameterList(limit)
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
                advanceToken(limit)
                advanceToken(limit)
                return TypeScriptAstNode.JsxElementNode(tagName, isSelfClosing = true, range = TextRange.of(start, previousEnd(start)))
            }
            if (curKind == JavaScriptTokenKind.GT) advanceToken(limit)
        }
        var children: ArrayList<TypeScriptAstNode>? = null
        while (tokenCursor < limit) {
            val k = curKind
            if (k == JavaScriptTokenKind.LT) {
                if (peekNonCommentKind(1, limit) == JavaScriptTokenKind.SLASH) {
                    advanceToken(limit)
                    advanceToken(limit)
                    while (tokenCursor < limit && curKind != JavaScriptTokenKind.GT) advanceToken(limit)
                    if (curKind == JavaScriptTokenKind.GT) advanceToken(limit)
                    break
                } else {
                    (children ?: ArrayList<TypeScriptAstNode>(4).also { children = it }).add(parseJsxElement(limit))
                }
            } else if (k == JavaScriptTokenKind.LBRACE) {
                pushOpenBracket(tokenCursor, '{')
                advanceToken(limit)
                if (curKind != JavaScriptTokenKind.RBRACE) {
                    (children ?: ArrayList<TypeScriptAstNode>(4).also { children = it }).add(parseExpression(limit))
                }
                if (curKind == JavaScriptTokenKind.RBRACE) {
                    popCloseBracket(tokenCursor, '{', '}')
                    advanceToken(limit)
                }
            } else {
                advanceToken(limit)
            }
        }
        return TypeScriptAstNode.JsxElementNode(tagName, isSelfClosing = false, children = children ?: emptyList(), range = TextRange.of(start, previousEnd(start)))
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

    private fun isStatementStarter(kind: Int): Boolean = when (kind) {
        JavaScriptTokenKind.KW_IMPORT, JavaScriptTokenKind.KW_EXPORT, JavaScriptTokenKind.KW_TYPE,
        JavaScriptTokenKind.KW_INTERFACE, JavaScriptTokenKind.KW_ENUM, JavaScriptTokenKind.KW_NAMESPACE,
        JavaScriptTokenKind.KW_DECLARE, JavaScriptTokenKind.KW_CLASS, JavaScriptTokenKind.KW_ABSTRACT,
        JavaScriptTokenKind.KW_FUNCTION, JavaScriptTokenKind.KW_ASYNC, JavaScriptTokenKind.KW_CONST,
        JavaScriptTokenKind.KW_LET, JavaScriptTokenKind.KW_VAR, JavaScriptTokenKind.KW_IF,
        JavaScriptTokenKind.KW_FOR, JavaScriptTokenKind.KW_WHILE, JavaScriptTokenKind.KW_SWITCH,
        JavaScriptTokenKind.KW_TRY, JavaScriptTokenKind.KW_RETURN, JavaScriptTokenKind.KW_THROW -> true
        else -> false
    }

    private fun consumeOptionalSemicolon(limit: Int) {
        if (tokenCursor < limit && curKind == JavaScriptTokenKind.SEMI) advanceToken(limit)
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
        kind == JavaScriptTokenKind.IDENT || (kind in JavaScriptTokenKind.KW_ASYNC..JavaScriptTokenKind.KW_GLOBAL &&
            kind != JavaScriptTokenKind.KW_ENUM && kind != JavaScriptTokenKind.KW_INTERFACE && kind != JavaScriptTokenKind.KW_IMPLEMENTS)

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
        const val CST_IMPORT: Int = 2
        const val CST_EXPORT: Int = 3
        const val CST_TYPE_ALIAS: Int = 4
        const val CST_INTERFACE: Int = 5
        const val CST_ENUM: Int = 6
        const val CST_CLASS: Int = 7
        const val CST_FUNCTION: Int = 8

        const val FOLD_BLOCK: Int = 0
        const val FOLD_INTERFACE: Int = 1
        const val FOLD_ENUM: Int = 2
        const val FOLD_CLASS: Int = 3
        const val FOLD_METHOD: Int = 4
        const val FOLD_FUNCTION: Int = 5
        const val FOLD_REGION: Int = 6
    }
}
