package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.lex.KeywordMatcher
import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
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

internal class PythonParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions,
    initialDiagnostics: List<AstDiagnostic>
) {
    private val text: String = doc.text
    private val totalTokens: Int = tokens.size
    private val tokenKinds: IntArray = tokens.rawKinds()
    private val tokenStarts: IntArray = tokens.rawStarts()
    private val tokenEnds: IntArray = tokens.rawEnds()
    private val interner: SymbolInterner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics: MutableList<AstDiagnostic> = initialDiagnostics.toMutableList()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val foldingRanges = ArrayList<AstFoldingRange>((totalTokens / 16).coerceAtLeast(16))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 8).coerceAtLeast(16))
    private val imports = ArrayList<AstImportRef>(16)
    private val exports = ArrayList<AstExportRef>(16)
    private var cstDepth = 0
    private var pos = 0

    fun parseProgram(): AstParseResult {
        if (cst != null) {
            cst.startNode(PythonSyntaxKind.PROGRAM, 0)
            cstDepth++
        }

        val statements = mutableListOf<PythonAstNode>()
        val importGroupStart = mutableListOf<TextRange>()

        collectBracketPairsAndCommentFolds()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            if (peekKind() == PythonTokenKind.DEDENT) {
                advanceToken()
                continue
            }
            val stmt = parseStatement()
            statements.add(stmt)
            if (stmt is PythonAstNode.ImportStmt) {
                importGroupStart.add(stmt.range)
            } else if (importGroupStart.size >= 2) {
                addImportGroupFold(importGroupStart)
                importGroupStart.clear()
            } else {
                importGroupStart.clear()
            }
        }
        if (importGroupStart.size >= 2) {
            addImportGroupFold(importGroupStart)
        }

        if (cst != null) {
            while (cstDepth > 1) {
                cst.finishNode(doc.length)
                cstDepth--
            }
            if (cstDepth == 1) {
                cst.finishNode(doc.length)
                cstDepth--
            }
        }

        val program = AstProgram(doc, AstLanguageId.PYTHON, statements)
        val outlineSymbols = buildOutlineSymbols(statements)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = outlineSymbols,
            imports = imports,
            exports = exports
        )
        return AstParseResult(
            languageId = AstLanguageId.PYTHON,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseStatement(): PythonAstNode {
        skipNewlines()
        val decorators = mutableListOf<PythonAstNode.Decorator>()
        while (peekKind() == PythonTokenKind.AT) {
            decorators.add(parseDecorator())
            skipNewlines()
        }

        val tokKind = peekKind()
        if (tokKind == PythonTokenKind.EOF || tokKind == PythonTokenKind.DEDENT) {
            val errRange = if (decorators.isNotEmpty()) decorators.last().range else peekRange()
            reportError(errRange, "PY_EXPECTED_DECL", "Expected declaration after decorator")
            return PythonAstNode.ErrorNode("Expected declaration after decorator", errRange)
        }

        val tokRange = peekRange()
        if (tokKind == PythonTokenKind.KEYWORD || tokKind == PythonTokenKind.CONTROL_KEYWORD || tokKind == PythonTokenKind.SOFT_KEYWORD) {
            return when {
                kw("def") -> parseFunctionDef(isAsync = false, decorators = decorators)
                kw("async") && isKeywordAt(1, "def") -> {
                    val asyncStart = tokRange.start
                    advanceToken()
                    parseFunctionDef(isAsync = true, decorators = decorators, overrideStart = asyncStart)
                }
                kw("async") && (isKeywordAt(1, "for") || isKeywordAt(1, "with")) -> parseControlStmt()
                kw("class") -> parseClassDef(decorators = decorators)
                kw("type") && isTypeAliasStart() -> parseTypeAlias()
                kw("import") || kw("from") -> parseImportStmt()
                kw("match") && isMatchStmtStart() -> parseMatchStmt()
                kw("if") || kw("for") || kw("while") || kw("with") || kw("try") -> parseControlStmt()
                else -> parseSimpleOrCompoundLineStmt()
            }
        }
        return parseSimpleOrCompoundLineStmt()
    }

    private fun parseDecorator(): PythonAstNode.Decorator {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.DECORATOR, start)
        advanceToken() // '@'
        val exprStart = peekStart()
        var exprEnd = exprStart
        var name = ""
        var firstIdent = true
        while (!isAtEof() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.EOF) {
            if (firstIdent && peekKind() == PythonTokenKind.IDENTIFIER) {
                name = sliceCurrent()
                firstIdent = false
            }
            exprEnd = peekEnd()
            advanceToken()
        }
        consumeNewlineIfPresent()
        val fullEnd = exprEnd.coerceAtLeast(start + 1)
        finishCst(cstOpen, fullEnd)
        return PythonAstNode.Decorator(
            name = name,
            expressionText = safeSlice(exprStart, exprEnd).trim(),
            range = TextRange.of(start, fullEnd)
        )
    }

    private fun parseFunctionDef(
        isAsync: Boolean,
        decorators: List<PythonAstNode.Decorator>,
        overrideStart: Int? = null
    ): PythonAstNode.FunctionDef {
        val headerStart = overrideStart ?: peekStart()
        val fullStart = decorators.firstOrNull()?.range?.start ?: headerStart
        val cstOpen = startCst(PythonSyntaxKind.FUNCTION_DEF, fullStart)
        advanceToken() // 'def'

        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        } else {
            reportError(peekRange(), "PY_EXPECTED_FUNC_NAME", "Expected function name after 'def'")
        }

        val typeParams = if (peekKind() == PythonTokenKind.LBRACKET) parseTypeParams() else emptyList()
        val params = if (peekKind() == PythonTokenKind.LPAREN) {
            parseParameterList()
        } else {
            reportError(peekRange(), "PY_EXPECTED_PARAMS", "Expected '(' after function name")
            emptyList()
        }

        var returnType: String? = null
        if (peekKind() == PythonTokenKind.ARROW) {
            advanceToken()
            val rtStart = peekStart()
            var rtEnd = rtStart
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && (k == PythonTokenKind.COLON || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF)) break
                if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                rtEnd = peekEnd()
                advanceToken()
            }
            returnType = safeSlice(rtStart, rtEnd).trim().ifEmpty { null }
        }

        val body = parseSuiteBlock(expectColon = true)
        val endOffset = body.range.end.coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(headerStart, endOffset, AstFoldingKind.FUNCTION)
        return PythonAstNode.FunctionDef(
            name = name,
            nameRange = nameRange,
            isAsync = isAsync,
            decorators = decorators,
            typeParams = typeParams,
            parameters = params,
            returnType = returnType,
            body = body,
            range = TextRange.of(fullStart, endOffset)
        )
    }

    private fun parseClassDef(decorators: List<PythonAstNode.Decorator>): PythonAstNode.ClassDef {
        val headerStart = peekStart()
        val fullStart = decorators.firstOrNull()?.range?.start ?: headerStart
        val cstOpen = startCst(PythonSyntaxKind.CLASS_DEF, fullStart)
        advanceToken() // 'class'

        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        } else {
            reportError(peekRange(), "PY_EXPECTED_CLASS_NAME", "Expected class name after 'class'")
        }

        val typeParams = if (peekKind() == PythonTokenKind.LBRACKET) parseTypeParams() else emptyList()
        val bases = mutableListOf<String>()
        if (peekKind() == PythonTokenKind.LPAREN) {
            advanceToken()
            var depth = 1
            var argStart = peekStart()
            var argEnd = argStart
            while (!isAtEof() && depth > 0) {
                val k = peekKind()
                when {
                    k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE -> {
                        depth++
                        argEnd = peekEnd()
                        advanceToken()
                    }
                    k == PythonTokenKind.RPAREN -> {
                        depth--
                        if (depth == 0) {
                            val slice = safeSlice(argStart, argEnd).trim()
                            if (slice.isNotEmpty()) bases.add(slice)
                            advanceToken()
                            break
                        }
                        argEnd = peekEnd()
                        advanceToken()
                    }
                    k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE -> {
                        if (depth > 1) depth--
                        argEnd = peekEnd()
                        advanceToken()
                    }
                    k == PythonTokenKind.COMMA && depth == 1 -> {
                        val slice = safeSlice(argStart, argEnd).trim()
                        if (slice.isNotEmpty()) bases.add(slice)
                        advanceToken()
                        argStart = peekStart()
                        argEnd = argStart
                    }
                    else -> {
                        argEnd = peekEnd()
                        advanceToken()
                    }
                }
            }
        }

        val body = parseSuiteBlock(expectColon = true)
        val endOffset = body.range.end.coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(headerStart, endOffset, AstFoldingKind.CLASS)
        return PythonAstNode.ClassDef(
            name = name,
            nameRange = nameRange,
            decorators = decorators,
            typeParams = typeParams,
            bases = bases,
            body = body,
            range = TextRange.of(fullStart, endOffset)
        )
    }

    private fun parseTypeAlias(): PythonAstNode.TypeAlias {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.TYPE_ALIAS, start)
        advanceToken() // 'type'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val typeParams = if (peekKind() == PythonTokenKind.LBRACKET) parseTypeParams() else emptyList()
        if (peekKind() == PythonTokenKind.ASSIGN) {
            advanceToken()
        } else {
            reportError(peekRange(), "PY_EXPECTED_ASSIGN", "Expected '=' in PEP 695 type alias")
        }
        val valStart = peekStart()
        var valEnd = valStart
        while (!isAtEof() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.SEMICOLON && peekKind() != PythonTokenKind.DEDENT) {
            valEnd = peekEnd()
            advanceToken()
        }
        consumeStatementTerminator()
        val fullEnd = valEnd.coerceAtLeast(nameRange.end)
        finishCst(cstOpen, fullEnd)
        return PythonAstNode.TypeAlias(
            name = name,
            nameRange = nameRange,
            typeParams = typeParams,
            valueText = safeSlice(valStart, valEnd).trim(),
            range = TextRange.of(start, fullEnd)
        )
    }

    private fun parseTypeParams(): List<PythonAstNode.TypeParameter> {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.TYPE_PARAMS, start)
        advanceToken() // '['
        val result = mutableListOf<PythonAstNode.TypeParameter>()
        var lastEnd = start + 1
        while (!isAtEof() && peekKind() != PythonTokenKind.RBRACKET) {
            val itemStart = peekStart()
            var paramKind = "TypeVar"
            if (peekKind() == PythonTokenKind.STAR) {
                paramKind = "TypeVarTuple"
                advanceToken()
            } else if (peekKind() == PythonTokenKind.DOUBLE_STAR) {
                paramKind = "ParamSpec"
                advanceToken()
            }
            val pName = if (peekKind() == PythonTokenKind.IDENTIFIER) {
                val n = internCurrent()
                advanceToken()
                n
            } else {
                ""
            }
            var bound: String? = null
            if (peekKind() == PythonTokenKind.COLON) {
                advanceToken()
                val bStart = peekStart()
                var bEnd = bStart
                var depth = 0
                while (!isAtEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == PythonTokenKind.COMMA || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.ASSIGN)) break
                    if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                    else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                    bEnd = peekEnd()
                    advanceToken()
                }
                bound = safeSlice(bStart, bEnd).trim().ifEmpty { null }
            }
            var defaultType: String? = null
            if (peekKind() == PythonTokenKind.ASSIGN) {
                advanceToken()
                val dStart = peekStart()
                var dEnd = dStart
                var depth = 0
                while (!isAtEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == PythonTokenKind.COMMA || k == PythonTokenKind.RBRACKET)) break
                    if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                    else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                    dEnd = peekEnd()
                    advanceToken()
                }
                defaultType = safeSlice(dStart, dEnd).trim().ifEmpty { null }
            }
            val itemEnd = previousEnd().coerceAtLeast(itemStart)
            lastEnd = itemEnd
            if (pName.isNotEmpty()) {
                result.add(
                    PythonAstNode.TypeParameter(
                        name = pName,
                        paramKind = paramKind,
                        bound = bound,
                        defaultType = defaultType,
                        range = TextRange.of(itemStart, itemEnd)
                    )
                )
            }
            if (peekKind() == PythonTokenKind.COMMA) {
                advanceToken()
            } else if (peekKind() != PythonTokenKind.RBRACKET) {
                advanceToken()
            }
        }
        if (peekKind() == PythonTokenKind.RBRACKET) {
            lastEnd = peekEnd()
            advanceToken()
        }
        finishCst(cstOpen, lastEnd)
        return result
    }

    private fun parseParameterList(): List<PythonAstNode.Parameter> {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.PARAMETER_LIST, start)
        advanceToken() // '('
        val params = mutableListOf<PythonAstNode.Parameter>()
        var lastEnd = start + 1
        while (!isAtEof() && peekKind() != PythonTokenKind.RPAREN) {
            val pStart = peekStart()
            val pCst = startCst(PythonSyntaxKind.PARAMETER, pStart)
            var isVarArg = false
            var isKwArg = false
            var isPosOnlyMarker = false
            var isKwOnlyMarker = false
            var pName = ""
            var pNameRange = TextRange.of(pStart, pStart)

            when (peekKind()) {
                PythonTokenKind.OPERATOR -> {
                    if (sliceCurrent() == "/") {
                        isPosOnlyMarker = true
                        pName = "/"
                        pNameRange = peekRange()
                        advanceToken()
                    }
                }
                PythonTokenKind.STAR -> {
                    advanceToken()
                    if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
                        isVarArg = true
                        pName = internCurrent()
                        pNameRange = peekRange()
                        advanceToken()
                    } else {
                        isKwOnlyMarker = true
                        pName = "*"
                    }
                }
                PythonTokenKind.DOUBLE_STAR -> {
                    isKwArg = true
                    advanceToken()
                    if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
                        pName = internCurrent()
                        pNameRange = peekRange()
                        advanceToken()
                    }
                }
                PythonTokenKind.IDENTIFIER, PythonTokenKind.SOFT_KEYWORD -> {
                    pName = internCurrent()
                    pNameRange = peekRange()
                    advanceToken()
                }
                else -> {
                    advanceToken()
                }
            }

            var typeAnn: String? = null
            if (peekKind() == PythonTokenKind.COLON) {
                advanceToken()
                val tStart = peekStart()
                var tEnd = tStart
                var depth = 0
                while (!isAtEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == PythonTokenKind.COMMA || k == PythonTokenKind.RPAREN || k == PythonTokenKind.ASSIGN)) break
                    if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                    else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                    tEnd = peekEnd()
                    advanceToken()
                }
                typeAnn = safeSlice(tStart, tEnd).trim().ifEmpty { null }
            }

            var defVal: String? = null
            if (peekKind() == PythonTokenKind.ASSIGN) {
                advanceToken()
                val dStart = peekStart()
                var dEnd = dStart
                var depth = 0
                while (!isAtEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == PythonTokenKind.COMMA || k == PythonTokenKind.RPAREN)) break
                    if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                    else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                    dEnd = peekEnd()
                    advanceToken()
                }
                defVal = safeSlice(dStart, dEnd).trim().ifEmpty { null }
            }

            val pEnd = previousEnd().coerceAtLeast(pStart)
            lastEnd = pEnd
            finishCst(pCst, pEnd)
            if (pName.isNotEmpty()) {
                params.add(
                    PythonAstNode.Parameter(
                        name = pName,
                        nameRange = pNameRange,
                        typeAnnotation = typeAnn,
                        defaultValue = defVal,
                        isVarArg = isVarArg,
                        isKwArg = isKwArg,
                        isPosOnlyMarker = isPosOnlyMarker,
                        isKwOnlyMarker = isKwOnlyMarker,
                        range = TextRange.of(pStart, pEnd)
                    )
                )
            }
            if (peekKind() == PythonTokenKind.COMMA) {
                advanceToken()
            } else if (peekKind() != PythonTokenKind.RPAREN) {
                // Error recovery inside parameter list
                if (peekKind() == PythonTokenKind.COLON || peekKind() == PythonTokenKind.NEWLINE) break
                advanceToken()
            }
        }
        if (peekKind() == PythonTokenKind.RPAREN) {
            lastEnd = peekEnd()
            advanceToken()
        } else {
            reportError(peekRange(), "PY_UNCLOSED_PARAMS", "Expected ')' to close parameter list")
        }
        finishCst(cstOpen, lastEnd)
        return params
    }

    private fun parseImportStmt(): PythonAstNode.ImportStmt {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.IMPORT_STMT, start)
        val isFrom = kw("from")
        advanceToken()

        var dots = 0
        val moduleBuilder = StringBuilder()
        if (isFrom) {
            while (!isAtEof()) {
                val k = peekKind()
                if (k == PythonTokenKind.DOT) {
                    dots++
                    moduleBuilder.append('.')
                    advanceToken()
                } else if (k == PythonTokenKind.ELLIPSIS) {
                    dots += 3
                    moduleBuilder.append("...")
                    advanceToken()
                } else {
                    break
                }
            }
            while (!isAtEof() && !kw("import") && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.EOF) {
                moduleBuilder.append(sliceCurrent())
                advanceToken()
            }
            if (kw("import")) {
                advanceToken()
            } else {
                reportError(peekRange(), "PY_EXPECTED_IMPORT", "Expected 'import' in from-import statement")
            }
        }

        val names = mutableListOf<PythonAstNode.ImportedName>()
        var isWildcard = false
        var inParens = false
        if (peekKind() == PythonTokenKind.LPAREN) {
            inParens = true
            advanceToken()
        }
        while (!isAtEof()) {
            val k = peekKind()
            if (inParens && k == PythonTokenKind.RPAREN) {
                advanceToken()
                break
            }
            if (!inParens && (k == PythonTokenKind.NEWLINE || k == PythonTokenKind.SEMICOLON || k == PythonTokenKind.EOF || k == PythonTokenKind.DEDENT)) {
                break
            }
            if (k == PythonTokenKind.STAR) {
                isWildcard = true
                val r = peekRange()
                advanceToken()
                names.add(PythonAstNode.ImportedName("*", null, r))
                if (peekKind() == PythonTokenKind.COMMA) advanceToken()
                continue
            }
            if (k == PythonTokenKind.IDENTIFIER || k == PythonTokenKind.SOFT_KEYWORD) {
                val nStart = peekStart()
                val nb = StringBuilder(sliceCurrent())
                var nEnd = peekEnd()
                advanceToken()
                while (!isFrom && peekKind() == PythonTokenKind.DOT) {
                    nb.append('.')
                    advanceToken()
                    if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
                        nb.append(sliceCurrent())
                        nEnd = peekEnd()
                        advanceToken()
                    }
                }
                var alias: String? = null
                if (kw("as")) {
                    advanceToken()
                    if (peekKind() == PythonTokenKind.IDENTIFIER || peekKind() == PythonTokenKind.SOFT_KEYWORD) {
                        alias = internCurrent()
                        nEnd = peekEnd()
                        advanceToken()
                    }
                }
                names.add(PythonAstNode.ImportedName(nb.toString(), alias, TextRange.of(nStart, nEnd)))
                if (peekKind() == PythonTokenKind.COMMA) advanceToken()
            } else {
                advanceToken()
            }
        }

        val endOffset = previousEnd().coerceAtLeast(start)
        consumeStatementTerminator()
        val fullRange = TextRange.of(start, endOffset)
        finishCst(cstOpen, endOffset)

        val modName = moduleBuilder.toString().trim()
        if (isFrom) {
            if (names.isEmpty()) {
                imports.add(AstImportRef(specifier = modName, range = fullRange, isWildcard = isWildcard))
            } else {
                for (n in names) {
                    val spec = if (modName.isEmpty()) n.name else "$modName.${n.name}"
                    imports.add(
                        AstImportRef(
                            specifier = spec,
                            range = n.range,
                            alias = n.alias,
                            isWildcard = n.name == "*"
                        )
                    )
                }
            }
        } else {
            for (n in names) {
                imports.add(AstImportRef(specifier = n.name, range = n.range, alias = n.alias))
            }
        }

        return PythonAstNode.ImportStmt(
            module = modName,
            isFromImport = isFrom,
            relativeDots = dots,
            names = names,
            isWildcard = isWildcard,
            range = fullRange
        )
    }

    private fun parseMatchStmt(): PythonAstNode.MatchStmt {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.MATCH_STMT, start)
        advanceToken() // 'match'
        val subjStart = peekStart()
        var subjEnd = subjStart
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && (k == PythonTokenKind.COLON || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF)) break
            if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
            else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
            subjEnd = peekEnd()
            advanceToken()
        }
        if (peekKind() == PythonTokenKind.COLON) advanceToken()
        consumeNewlineIfPresent()

        val cases = mutableListOf<PythonAstNode.CaseClause>()
        if (peekKind() == PythonTokenKind.INDENT) {
            advanceToken()
            while (!isAtEof() && peekKind() != PythonTokenKind.DEDENT) {
                skipNewlines()
                if (peekKind() == PythonTokenKind.DEDENT || isAtEof()) break
                if (kw("case")) {
                    cases.add(parseCaseClause())
                } else {
                    // Recover unexpected statement inside match
                    parseStatement()
                }
            }
            if (peekKind() == PythonTokenKind.DEDENT) advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(subjEnd)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return PythonAstNode.MatchStmt(
            subjectText = safeSlice(subjStart, subjEnd).trim(),
            cases = cases,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseCaseClause(): PythonAstNode.CaseClause {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.CASE_CLAUSE, start)
        advanceToken() // 'case'
        val patStart = peekStart()
        var patEnd = patStart
        var guardStart = -1
        var guardEnd = -1
        var depth = 0
        var inGuard = false
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && (k == PythonTokenKind.COLON || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF)) break
            if (depth == 0 && !inGuard && kw("if")) {
                inGuard = true
                advanceToken()
                guardStart = peekStart()
                guardEnd = guardStart
                continue
            }
            if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
            else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
            if (inGuard) {
                guardEnd = peekEnd()
            } else {
                patEnd = peekEnd()
            }
            advanceToken()
        }
        val body = parseSuiteBlock(expectColon = true)
        val endOffset = body.range.end.coerceAtLeast(patEnd)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return PythonAstNode.CaseClause(
            patternText = safeSlice(patStart, patEnd).trim(),
            guardText = if (inGuard && guardStart >= 0) safeSlice(guardStart, guardEnd).trim() else null,
            body = body,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseControlStmt(): PythonAstNode.ControlStmt {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.CONTROL_STMT, start)
        val kwBuilder = StringBuilder(sliceCurrent())
        advanceToken()
        if (kwBuilder.toString() == "async" && (kw("for") || kw("with"))) {
            kwBuilder.append(' ').append(sliceCurrent())
            advanceToken()
        }
        val keyword = kwBuilder.toString()
        val hdrStart = peekStart()
        var hdrEnd = hdrStart
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && (k == PythonTokenKind.COLON || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF)) break
            if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
            else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
            hdrEnd = peekEnd()
            advanceToken()
        }
        val body = parseSuiteBlock(expectColon = true)
        val branches = mutableListOf<PythonAstNode.ControlStmt>()
        while (!isAtEof()) {
            skipNewlines()
            if (kw("elif") || kw("else") || kw("except") || kw("finally")) {
                branches.add(parseControlBranch())
            } else {
                break
            }
        }
        val endOffset = (branches.lastOrNull()?.range?.end ?: body.range.end).coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return PythonAstNode.ControlStmt(
            keyword = keyword,
            headerText = safeSlice(hdrStart, hdrEnd).trim(),
            body = body,
            branches = branches,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseControlBranch(): PythonAstNode.ControlStmt {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.CONTROL_STMT, start)
        var keyword = sliceCurrent()
        advanceToken()
        if (keyword == "except" && peekKind() == PythonTokenKind.STAR) {
            keyword = "except*"
            advanceToken()
        }
        val hdrStart = peekStart()
        var hdrEnd = hdrStart
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && (k == PythonTokenKind.COLON || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF)) break
            if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
            else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
            hdrEnd = peekEnd()
            advanceToken()
        }
        val body = parseSuiteBlock(expectColon = true)
        finishCst(cstOpen, body.range.end)
        return PythonAstNode.ControlStmt(
            keyword = keyword,
            headerText = safeSlice(hdrStart, hdrEnd).trim(),
            body = body,
            range = TextRange.of(start, body.range.end)
        )
    }

    private fun parseSimpleOrCompoundLineStmt(): PythonAstNode {
        val start = peekStart()
        val cstOpen = startCst(PythonSyntaxKind.SIMPLE_STMT, start)
        val firstKind = peekKind()
        val firstText = sliceCurrent()
        val firstRange = peekRange()

        // Detect simple assignment `name = ...` or annotated assignment `name: Type = ...`
        if (firstKind == PythonTokenKind.IDENTIFIER || firstKind == PythonTokenKind.SOFT_KEYWORD) {
            val nextKind = peekKind(1)
            if (nextKind == PythonTokenKind.ASSIGN || nextKind == PythonTokenKind.COLON) {
                advanceToken()
                var typeAnn: String? = null
                if (peekKind() == PythonTokenKind.COLON) {
                    advanceToken()
                    val tStart = peekStart()
                    var tEnd = tStart
                    var depth = 0
                    while (!isAtEof()) {
                        val k = peekKind()
                        if (depth == 0 && (k == PythonTokenKind.ASSIGN || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.SEMICOLON || k == PythonTokenKind.EOF)) break
                        if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
                        else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
                        tEnd = peekEnd()
                        advanceToken()
                    }
                    typeAnn = safeSlice(tStart, tEnd).trim().ifEmpty { null }
                }
                var op = ""
                var valStart = peekStart()
                var valEnd = valStart
                if (peekKind() == PythonTokenKind.ASSIGN) {
                    op = "="
                    advanceToken()
                    valStart = peekStart()
                    valEnd = valStart
                    if (firstText == "__all__") {
                        collectAllExports()
                    }
                    while (!isAtEof() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.SEMICOLON && peekKind() != PythonTokenKind.DEDENT) {
                        valEnd = peekEnd()
                        advanceToken()
                    }
                }
                val endOffset = previousEnd().coerceAtLeast(firstRange.end)
                consumeStatementTerminator()
                finishCst(cstOpen, endOffset)
                return PythonAstNode.AssignmentStmt(
                    targetName = interner.intern(firstText),
                    targetRange = firstRange,
                    typeAnnotation = typeAnn,
                    operatorText = op,
                    valueText = safeSlice(valStart, valEnd).trim(),
                    range = TextRange.of(start, endOffset)
                )
            }
        }

        val stmtKind = when {
            firstKind == PythonTokenKind.CONTROL_KEYWORD || firstKind == PythonTokenKind.KEYWORD -> firstText
            else -> "expr"
        }
        var endOffset = start
        while (!isAtEof() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.SEMICOLON && peekKind() != PythonTokenKind.DEDENT) {
            endOffset = peekEnd()
            advanceToken()
        }
        endOffset = endOffset.coerceAtLeast(start)
        consumeStatementTerminator()
        finishCst(cstOpen, endOffset)
        return PythonAstNode.SimpleStmt(
            statementKind = stmtKind,
            text = safeSlice(start, endOffset).trim(),
            range = TextRange.of(start, endOffset)
        )
    }

    private fun collectAllExports() {
        var look = pos
        val size = tokens.size
        if (look >= size) return
        val openKind = tokens.kindAt(look)
        if (openKind != PythonTokenKind.LBRACKET && openKind != PythonTokenKind.LPAREN) return
        val closeKind = if (openKind == PythonTokenKind.LBRACKET) PythonTokenKind.RBRACKET else PythonTokenKind.RPAREN
        look++
        while (look < size) {
            val k = tokens.kindAt(look)
            if (k == closeKind || k == PythonTokenKind.EOF) break
            if (k == PythonTokenKind.STRING) {
                val r = tokens.rangeAt(look)
                val raw = doc.slice(r)
                val unquoted = raw.trim('\'', '"')
                if (unquoted.isNotEmpty()) {
                    exports.add(AstExportRef(name = unquoted, range = r))
                }
            }
            look++
        }
    }

    private fun parseSuiteBlock(expectColon: Boolean): PythonAstNode.Block {
        val blockStart = peekStart()
        if (expectColon) {
            if (peekKind() == PythonTokenKind.COLON) {
                advanceToken()
            } else {
                reportError(peekRange(), "PY_EXPECTED_COLON", "Expected ':' before suite block")
            }
        }
        val cstOpen = startCst(PythonSyntaxKind.BLOCK, blockStart)
        val stmts = mutableListOf<PythonAstNode>()
        if (peekKind() == PythonTokenKind.NEWLINE) {
            consumeNewlineIfPresent()
            skipNewlines()
            if (peekKind() == PythonTokenKind.INDENT) {
                advanceToken()
                while (!isAtEof() && peekKind() != PythonTokenKind.DEDENT) {
                    skipNewlines()
                    if (peekKind() == PythonTokenKind.DEDENT || isAtEof()) break
                    stmts.add(parseStatement())
                }
                if (peekKind() == PythonTokenKind.DEDENT) {
                    advanceToken()
                }
            } else {
                reportError(peekRange(), "PY_EXPECTED_INDENT", "Expected an indented block")
            }
        } else if (!isAtEof() && peekKind() != PythonTokenKind.DEDENT) {
            // Single-line suite: `def f(): return 1`
            while (!isAtEof() && peekKind() != PythonTokenKind.NEWLINE && peekKind() != PythonTokenKind.DEDENT) {
                stmts.add(parseSimpleOrCompoundLineStmt())
            }
            consumeNewlineIfPresent()
        }
        val endOffset = (stmts.lastOrNull()?.range?.end ?: previousEnd()).coerceAtLeast(blockStart)
        finishCst(cstOpen, endOffset)
        return PythonAstNode.Block(stmts, TextRange.of(blockStart, endOffset))
    }

    private fun buildOutlineSymbols(nodes: List<PythonAstNode>, inClass: Boolean = false): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is PythonAstNode.FunctionDef -> {
                    val paramsSig = node.parameters.joinToString(", ") { p ->
                        buildString {
                            if (p.isVarArg) append('*')
                            if (p.isKwArg) append("**")
                            append(p.name)
                            if (p.typeAnnotation != null) append(": ").append(p.typeAnnotation)
                        }
                    }
                    val detail = buildString {
                        if (node.isAsync) append("async ")
                        append('(').append(paramsSig).append(')')
                        if (node.returnType != null) append(" -> ").append(node.returnType)
                    }
                    val isProperty = node.decorators.any { it.name == "property" }
                    val kind = when {
                        isProperty -> AstOutlineSymbolKind.PROPERTY
                        inClass && node.name == "__init__" -> AstOutlineSymbolKind.CONSTRUCTOR
                        inClass -> AstOutlineSymbolKind.METHOD
                        else -> AstOutlineSymbolKind.FUNCTION
                    }
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = detail,
                            kind = kind,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.body.statements, inClass = false)
                        )
                    )
                }
                is PythonAstNode.ClassDef -> {
                    val detail = if (node.bases.isNotEmpty()) "(${node.bases.joinToString(", ")})" else null
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = detail,
                            kind = AstOutlineSymbolKind.CLASS,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.body.statements, inClass = true)
                        )
                    )
                }
                is PythonAstNode.TypeAlias -> {
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = node.valueText,
                            kind = AstOutlineSymbolKind.TYPE_PARAMETER,
                            range = node.range,
                            selectionRange = node.nameRange
                        )
                    )
                }
                is PythonAstNode.AssignmentStmt -> {
                    val kind = if (inClass) AstOutlineSymbolKind.FIELD else AstOutlineSymbolKind.VARIABLE
                    result.add(
                        AstOutlineSymbol(
                            name = node.targetName,
                            detail = node.typeAnnotation,
                            kind = kind,
                            range = node.range,
                            selectionRange = node.targetRange
                        )
                    )
                }
                else -> Unit
            }
        }
        return result
    }

    private fun collectBracketPairsAndCommentFolds() {
        val openIndices = IntArray(128)
        val openKinds = IntArray(128)
        var stackTop = 0
        var stack = openIndices
        var kinds = openKinds

        var commentGroupStartLine = -1
        var commentGroupStartOffset = -1
        var commentGroupEndLine = -1
        var commentGroupEndOffset = -1

        val count = totalTokens
        for (i in 0 until count) {
            val k = tokenKinds[i]
            when (k) {
                PythonTokenKind.LPAREN, PythonTokenKind.LBRACKET, PythonTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                PythonTokenKind.RPAREN, PythonTokenKind.RBRACKET, PythonTokenKind.RBRACE -> {
                    val expectedOpen = when (k) {
                        PythonTokenKind.RPAREN -> PythonTokenKind.LPAREN
                        PythonTokenKind.RBRACKET -> PythonTokenKind.LBRACKET
                        else -> PythonTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expectedOpen) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val openChar = when (expectedOpen) {
                            PythonTokenKind.LPAREN -> '('
                            PythonTokenKind.LBRACKET -> '['
                            else -> '{'
                        }
                        val closeChar = when (k) {
                            PythonTokenKind.RPAREN -> ')'
                            PythonTokenKind.RBRACKET -> ']'
                            else -> '}'
                        }
                        bracketPairs.add(
                            AstBracketPair(
                                openRange = TextRange.of(tokenStarts[openIdx], tokenEnds[openIdx]),
                                closeRange = TextRange.of(tokenStarts[i], tokenEnds[i]),
                                openChar = openChar,
                                closeChar = closeChar
                            )
                        )
                    }
                }
                PythonTokenKind.COMMENT -> {
                    val rs = tokenStarts[i]
                    val re = tokenEnds[i]
                    val sLine = doc.positionAt(rs).line
                    val eLine = doc.positionAt(re).line
                    if (commentGroupStartLine < 0) {
                        commentGroupStartLine = sLine
                        commentGroupStartOffset = rs
                        commentGroupEndLine = eLine
                        commentGroupEndOffset = re
                    } else if (sLine <= commentGroupEndLine + 1) {
                        commentGroupEndLine = eLine
                        commentGroupEndOffset = re
                    } else {
                        if (commentGroupEndLine > commentGroupStartLine) {
                            foldingRanges.add(
                                AstFoldingRange(
                                    range = TextRange.of(commentGroupStartOffset, commentGroupEndOffset),
                                    startLine = commentGroupStartLine,
                                    endLine = commentGroupEndLine,
                                    kind = AstFoldingKind.COMMENT,
                                    placeholder = "# ..."
                                )
                            )
                        }
                        commentGroupStartLine = sLine
                        commentGroupStartOffset = rs
                        commentGroupEndLine = eLine
                        commentGroupEndOffset = re
                    }
                }
                PythonTokenKind.STRING -> {
                    addFoldingIfMultiline(tokenStarts[i], tokenEnds[i], AstFoldingKind.COMMENT)
                }
                PythonTokenKind.NEWLINE, PythonTokenKind.WHITESPACE -> Unit
                else -> {
                    if (commentGroupStartLine >= 0 && commentGroupEndLine > commentGroupStartLine) {
                        foldingRanges.add(
                            AstFoldingRange(
                                range = TextRange.of(commentGroupStartOffset, commentGroupEndOffset),
                                startLine = commentGroupStartLine,
                                endLine = commentGroupEndLine,
                                kind = AstFoldingKind.COMMENT,
                                placeholder = "# ..."
                            )
                        )
                    }
                    commentGroupStartLine = -1
                }
            }
        }
        if (commentGroupStartLine >= 0 && commentGroupEndLine > commentGroupStartLine) {
            foldingRanges.add(
                AstFoldingRange(
                    range = TextRange.of(commentGroupStartOffset, commentGroupEndOffset),
                    startLine = commentGroupStartLine,
                    endLine = commentGroupEndLine,
                    kind = AstFoldingKind.COMMENT,
                    placeholder = "# ..."
                )
            )
        }
    }

    private fun addImportGroupFold(ranges: List<TextRange>) {
        val first = ranges.first()
        val last = ranges.last()
        addFoldingIfMultiline(first.start, last.end, AstFoldingKind.IMPORTS)
    }

    private fun addFoldingIfMultiline(startOffset: Int, endOffset: Int, kind: AstFoldingKind) {
        if (endOffset <= startOffset || endOffset > doc.length) return
        val startLine = doc.positionAt(startOffset).line
        val endLine = doc.positionAt(endOffset).line
        if (endLine > startLine) {
            foldingRanges.add(
                AstFoldingRange(
                    range = TextRange.of(startOffset, endOffset),
                    startLine = startLine,
                    endLine = endLine,
                    kind = kind
                )
            )
        }
    }

    private fun isTypeAliasStart(): Boolean {
        val k1 = peekKind(1)
        if (k1 != PythonTokenKind.IDENTIFIER && k1 != PythonTokenKind.SOFT_KEYWORD) return false
        val k2 = peekKind(2)
        return k2 == PythonTokenKind.LBRACKET || k2 == PythonTokenKind.ASSIGN
    }

    private fun isMatchStmtStart(): Boolean {
        val k1 = peekKind(1)
        if (k1 == PythonTokenKind.ASSIGN || k1 == PythonTokenKind.DOT || k1 == PythonTokenKind.LPAREN || k1 == PythonTokenKind.COMMA) {
            return false
        }
        var look = 1
        var depth = 0
        while (pos + look < tokens.size) {
            val k = peekKind(look)
            if (depth == 0 && k == PythonTokenKind.COLON) return true
            if (depth == 0 && (k == PythonTokenKind.NEWLINE || k == PythonTokenKind.EOF || k == PythonTokenKind.ASSIGN)) return false
            if (k == PythonTokenKind.LPAREN || k == PythonTokenKind.LBRACKET || k == PythonTokenKind.LBRACE) depth++
            else if ((k == PythonTokenKind.RPAREN || k == PythonTokenKind.RBRACKET || k == PythonTokenKind.RBRACE) && depth > 0) depth--
            look++
        }
        return false
    }

    private fun skipTrivia() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == PythonTokenKind.COMMENT || k == PythonTokenKind.NEWLINE || k == PythonTokenKind.WHITESPACE) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
            } else {
                break
            }
        }
    }

    private fun skipNewlines() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == PythonTokenKind.NEWLINE || k == PythonTokenKind.COMMENT || k == PythonTokenKind.WHITESPACE) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
            } else {
                break
            }
        }
    }

    private fun consumeNewlineIfPresent() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == PythonTokenKind.COMMENT || k == PythonTokenKind.WHITESPACE) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
            } else if (k == PythonTokenKind.NEWLINE) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
                break
            } else {
                break
            }
        }
    }

    private fun consumeStatementTerminator() {
        while (pos < tokens.size) {
            val k = tokens.kindAt(pos)
            if (k == PythonTokenKind.COMMENT || k == PythonTokenKind.WHITESPACE) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
            } else if (k == PythonTokenKind.NEWLINE || k == PythonTokenKind.SEMICOLON) {
                if (cst != null) {
                    val r = tokens.rangeAt(pos)
                    cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, r.start, r.end, k)
                }
                pos++
                break
            } else {
                break
            }
        }
    }

    private fun advanceToken() {
        if (pos >= totalTokens) return
        if (cst != null) {
            cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
        while (pos < totalTokens && (tokenKinds[pos] == PythonTokenKind.COMMENT || tokenKinds[pos] == PythonTokenKind.WHITESPACE)) {
            if (cst != null) {
                cst.addLeaf(PythonSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
            }
            pos++
        }
    }

    private fun isAtEof(): Boolean {
        var idx = pos
        while (idx < totalTokens) {
            val k = tokenKinds[idx]
            if (k == PythonTokenKind.COMMENT || k == PythonTokenKind.WHITESPACE) {
                idx++
            } else {
                return k == PythonTokenKind.EOF
            }
        }
        return true
    }

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonCommentIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else PythonTokenKind.EOF
    }

    private fun peekStart(offset: Int = 0): Int {
        val idx = resolveNonCommentIndex(offset)
        return if (idx < totalTokens) tokenStarts[idx] else doc.length
    }

    private fun peekEnd(offset: Int = 0): Int {
        val idx = resolveNonCommentIndex(offset)
        return if (idx < totalTokens) tokenEnds[idx] else doc.length
    }

    private fun peekRange(offset: Int = 0): TextRange {
        val idx = resolveNonCommentIndex(offset)
        return if (idx < totalTokens) TextRange.of(tokenStarts[idx], tokenEnds[idx]) else TextRange.of(doc.length, doc.length)
    }

    private fun previousEnd(): Int {
        var i = (pos - 1).coerceAtMost(totalTokens - 1)
        while (i >= 0) {
            val k = tokenKinds[i]
            if (k != PythonTokenKind.NEWLINE && k != PythonTokenKind.DEDENT && k != PythonTokenKind.INDENT && k != PythonTokenKind.EOF) {
                return tokenEnds[i]
            }
            i--
        }
        return 0
    }

    private fun resolveNonCommentIndex(offset: Int): Int {
        var idx = pos
        var remaining = offset
        while (idx < totalTokens) {
            val k = tokenKinds[idx]
            if (k == PythonTokenKind.COMMENT || k == PythonTokenKind.WHITESPACE) {
                idx++
                continue
            }
            if (remaining == 0) return idx
            remaining--
            idx++
        }
        return totalTokens
    }

    private fun kw(keyword: String): Boolean = isKeywordAt(0, keyword)

    private fun isKeywordAt(offset: Int, keyword: String): Boolean {
        val idx = resolveNonCommentIndex(offset)
        if (idx >= totalTokens) return false
        return KeywordMatcher.equalsRange(text, tokenStarts[idx], tokenEnds[idx], keyword)
    }

    private fun sliceCurrent(): String {
        val idx = resolveNonCommentIndex(0)
        return if (idx < totalTokens) text.substring(tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun internCurrent(): String {
        val idx = resolveNonCommentIndex(0)
        return if (idx < totalTokens) interner.intern(text, tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun safeSlice(start: Int, end: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        return text.substring(s, e)
    }

    private fun reportError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
    }

    private fun startCst(kind: Int, startOffset: Int): Boolean {
        val builder = cst ?: return false
        builder.startNode(kind, startOffset.coerceIn(0, doc.length))
        cstDepth++
        return true
    }

    private fun finishCst(opened: Boolean, endOffset: Int) {
        if (!opened) return
        val builder = cst ?: return
        if (cstDepth > 1) {
            builder.finishNode(endOffset.coerceIn(0, doc.length))
            cstDepth--
        }
    }
}

internal class PythonIncrementalSession(
    initialDoc: SourceDocument,
    private val options: AstParseOptions
) : AstIncrementalSession {
    private var lineStates: Array<AstLineLexState> = computeLineStates(initialDoc)
    override var currentResult: AstParseResult = parseDocument(initialDoc)
        private set

    override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
        val oldDoc = currentResult.document
        val dirtyStartLine = oldDoc.positionAt(edit.startOffset.coerceAtMost(oldDoc.length)).line - 1
        val updatedText = edit.applyTo(oldDoc.text)
        val newDoc = SourceDocument(oldDoc.path, updatedText)
        updateLineStates(newDoc, dirtyStartLine.coerceAtLeast(0))
        currentResult = parseDocument(newDoc)
        return currentResult
    }

    override fun replaceDocument(text: String): AstParseResult {
        val newDoc = SourceDocument(currentResult.document.path, text)
        lineStates = computeLineStates(newDoc)
        currentResult = parseDocument(newDoc)
        return currentResult
    }

    private fun computeLineStates(doc: SourceDocument): Array<AstLineLexState> {
        val count = doc.lineCount.coerceAtLeast(1)
        val states = arrayOfNulls<AstLineLexState>(count)
        val lineLexer = PythonLexer(doc.text)
        var prev: AstLineLexState? = null
        for (i in 0 until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            states[i] = res.endState
            prev = res.endState
        }
        return Array(count) { idx -> states[idx] ?: AstLineLexState(idx, 0L, 0) }
    }

    private fun updateLineStates(newDoc: SourceDocument, startLine: Int) {
        val count = newDoc.lineCount.coerceAtLeast(1)
        val oldStates = lineStates
        val nextStates = Array(count) { idx ->
            if (idx < startLine && idx < oldStates.size) oldStates[idx]
            else AstLineLexState(idx, 0L, 0)
        }
        var prev: AstLineLexState? = if (startLine > 0 && startLine - 1 < nextStates.size) {
            nextStates[startLine - 1]
        } else {
            null
        }
        val lineLexer = PythonLexer(newDoc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(newDoc, i, i, prev)
            nextStates[i] = res.endState
            prev = res.endState
        }
        lineStates = nextStates
    }

    private fun parseDocument(doc: SourceDocument): AstParseResult {
        val lex = PythonLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lex.tokenizeAll()
        return PythonParser(doc, tokens, options, lex.diagnosticsList ?: emptyList()).parseProgram()
    }
}
