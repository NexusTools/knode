package com.nexustools.knode.ast.swift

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

internal class SwiftParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private var tokenCursor: Int = 0
    private val totalTokens: Int = tokens.size
    private val tokenKinds: IntArray = tokens.rawKinds()
    private val tokenStarts: IntArray = tokens.rawStarts()
    private val tokenEnds: IntArray = tokens.rawEnds()
    private val tokenFlags: IntArray = tokens.rawFlags()

    private val diagnostics = ArrayList<AstDiagnostic>()
    private val outlineSymbols = ArrayList<AstOutlineSymbol>((totalTokens / 12).coerceAtLeast(16))
    private val imports = ArrayList<AstImportRef>()
    private val exports = ArrayList<AstExportRef>((totalTokens / 16).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((totalTokens / 16).coerceAtLeast(16))
    private val bracketPairs = ArrayList<AstBracketPair>((totalTokens / 6).coerceAtLeast(16))

    private var bracketStarts = IntArray(32)
    private var bracketEnds = IntArray(32)
    private var bracketChars = CharArray(32)
    private var bracketDepth: Int = 0
    private var ops: Int = 0

    fun parseRange(
        startTokenIdx: Int = 0,
        endTokenIdx: Int = totalTokens,
        rootStartOffset: Int = 0,
        rootEndOffset: Int = doc.length
    ): AstParseResult {
        tokenCursor = startTokenIdx
        val rootCst = cst?.startNode(CST_PROGRAM, rootStartOffset)
        val topNodes = ArrayList<SwiftAstNode>(((endTokenIdx - startTokenIdx) / 16).coerceAtLeast(8))

        collectLexDiagnosticsAndFolds(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            checkBudget()
            val prevCursor = tokenCursor
            val node = parseTopLevelItem(endTokenIdx, outlineSymbols)
            if (node != null) topNodes.add(node)
            if (tokenCursor == prevCursor) {
                reportError(currentRange(), "SWIFT_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "SWIFT_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
        }

        rootCst?.let { cst.finishNode(rootEndOffset) }

        val lineCursor = doc.newLineCursor()
        val resolvedFolds = if (foldingRanges.isEmpty()) emptyList() else {
            foldingRanges.sortBy { it.range.start }
            foldingRanges.map { f ->
                val sLine = lineCursor.positionAt(f.range.start).line
                val eLine = lineCursor.positionAt(f.range.end).line
                if (eLine > sLine) f.copy(startLine = sLine, endLine = eLine) else f
            }.filter { it.endLine > it.startLine }
        }

        return AstParseResult(
            languageId = "swift",
            document = doc,
            program = AstProgram(doc, "swift", topNodes, TextRange.of(rootStartOffset, rootEndOffset)),
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = AstStructuralInfo(
                foldingRanges = resolvedFolds,
                bracketPairs = bracketPairs,
                outlineSymbols = outlineSymbols,
                imports = imports,
                exports = exports
            )
        )
    }

    private fun collectLexDiagnosticsAndFolds(startIdx: Int, endIdx: Int) {
        var i = startIdx
        val kinds = tokenKinds
        val starts = tokenStarts
        val ends = tokenEnds
        val flagsArr = tokenFlags
        while (i < endIdx) {
            val kind = kinds[i]
            val flags = flagsArr[i]
            if ((flags and SwiftTokenKind.FLAG_UNTERMINATED) != 0) {
                val msg = if (kind == SwiftTokenKind.COMMENT || kind == SwiftTokenKind.DOC_COMMENT) {
                    "Unterminated block comment"
                } else if (kind == SwiftTokenKind.REGEX) {
                    "Unterminated regex literal"
                } else {
                    "Unterminated string or identifier literal"
                }
                reportError(TextRange.of(starts[i], ends[i]), "SWIFT_UNTERMINATED_LITERAL", msg)
            } else if (kind == SwiftTokenKind.INVALID) {
                reportError(
                    TextRange.of(starts[i], ends[i]),
                    "SWIFT_INVALID_TOKEN",
                    "Unexpected character '${text.substring(starts[i], ends[i])}'"
                )
            }
            if ((kind == SwiftTokenKind.COMMENT || kind == SwiftTokenKind.DOC_COMMENT) &&
                (flags and SwiftTokenKind.FLAG_MULTILINE) != 0
            ) {
                foldingRanges.add(AstFoldingRange(TextRange.of(starts[i], ends[i]), 1, 1, AstFoldingKind.COMMENT, "/* ... */"))
            }
            i++
        }
    }

    private fun parseTopLevelItem(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): SwiftAstNode? {
        if (options.collectComments && isCommentKind(currentKind())) {
            val isDoc = currentKind() == SwiftTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return SwiftAstNode.CommentNode(isDoc, r)
        }
        val start = currentStart()
        if (currentKind() == SwiftTokenKind.DIRECTIVE) {
            val dir = sliceCurrent()
            advanceToken(limit)
            if (currentKind() == SwiftTokenKind.LPAREN) skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
            if (currentKind() == SwiftTokenKind.LBRACE) {
                val block = parseBlockStmt(limit)
                return SwiftAstNode.StatementNode(dir, listOf(block), TextRange.of(start, block.range.end))
            }
            return SwiftAstNode.StatementNode(dir, range = TextRange.of(start, previousEnd(start)))
        }

        val attributes = parseAttributes(limit)
        if (tokenCursor >= limit) return null
        val modifiers = parseModifiers(limit)
        if (tokenCursor >= limit) return null

        return when (currentKind()) {
            SwiftTokenKind.KW_IMPORT -> parseImportDecl(limit, attributes, start)
            SwiftTokenKind.KW_TYPEALIAS, SwiftTokenKind.KW_ASSOCIATEDTYPE ->
                parseTypeAliasDecl(limit, modifiers, targetOutline, start)
            SwiftTokenKind.KW_ACTOR, SwiftTokenKind.KW_STRUCT, SwiftTokenKind.KW_CLASS,
            SwiftTokenKind.KW_ENUM, SwiftTokenKind.KW_PROTOCOL, SwiftTokenKind.KW_EXTENSION ->
                parseTypeDecl(limit, modifiers, attributes, targetOutline, start)
            SwiftTokenKind.KW_FUNC -> parseFunctionDecl(limit, modifiers, attributes, targetOutline, start)
            SwiftTokenKind.KW_INIT -> parseInitializerDecl(limit, modifiers, start, targetOutline)
            SwiftTokenKind.KW_DEINIT -> {
                advanceToken(limit)
                val body = if (currentKind() == SwiftTokenKind.LBRACE) parseBlockStmt(limit) else null
                SwiftAstNode.StatementNode("Deinit", listOfNotNull(body), TextRange.of(start, previousEnd(start)))
            }
            SwiftTokenKind.KW_LET, SwiftTokenKind.KW_VAR ->
                parsePropertyDecl(limit, modifiers, attributes, targetOutline, start)
            SwiftTokenKind.KW_CASE -> parseEnumCaseDecl(limit, modifiers, targetOutline, start)
            SwiftTokenKind.KW_MACRO -> {
                advanceToken(limit)
                val mName = if (currentKind() == SwiftTokenKind.IDENT) internCurrent().also { advanceToken(limit) } else ""
                if (currentKind() == SwiftTokenKind.LPAREN) skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
                if (currentKind() == SwiftTokenKind.ARROW) {
                    advanceToken(limit)
                    skipTypeText(limit)
                }
                if (currentKind() == SwiftTokenKind.ASSIGN) {
                    advanceToken(limit)
                    parseExpression(limit)
                }
                val r = TextRange.of(start, previousEnd(start))
                targetOutline?.add(AstOutlineSymbol(mName, "macro", AstOutlineSymbolKind.FUNCTION, r, r))
                SwiftAstNode.StatementNode("Macro:$mName", range = r)
            }
            else -> parseStatementOrBuilder(limit, targetOutline)
        }
    }

    private fun parseAttributes(limit: Int): List<String> {
        if (currentKind() != SwiftTokenKind.AT) return emptyList()
        val list = ArrayList<String>()
        while (tokenCursor < limit && currentKind() == SwiftTokenKind.AT) {
            advanceToken(limit)
            if (isIdentifierLike(currentKind())) {
                list.add(internCurrent())
                advanceToken(limit)
            }
            if (currentKind() == SwiftTokenKind.LPAREN) skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
            advancePastComments(limit)
        }
        return list
    }

    private fun parseModifiers(limit: Int): List<String> {
        val mods = ArrayList<String>()
        while (tokenCursor < limit && isModifierKeyword(currentKind())) {
            val k = currentKind()
            mods.add(sliceCurrent())
            advanceToken(limit)
            if ((k == SwiftTokenKind.KW_PRIVATE || k == SwiftTokenKind.KW_FILEPRIVATE ||
                    k == SwiftTokenKind.KW_INTERNAL || k == SwiftTokenKind.KW_PUBLIC ||
                    k == SwiftTokenKind.KW_PACKAGE) &&
                currentKind() == SwiftTokenKind.LPAREN && peekNonCommentKind(1, limit) == SwiftTokenKind.KW_SET
            ) {
                skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
            }
        }
        return mods
    }

    private fun parseImportDecl(limit: Int, attributes: List<String>, declStart: Int): SwiftAstNode {
        advanceToken(limit) // import
        var importKind: String? = null
        if (currentKind() == SwiftTokenKind.KW_STRUCT || currentKind() == SwiftTokenKind.KW_CLASS ||
            currentKind() == SwiftTokenKind.KW_ENUM || currentKind() == SwiftTokenKind.KW_PROTOCOL ||
            currentKind() == SwiftTokenKind.KW_FUNC || currentKind() == SwiftTokenKind.KW_TYPEALIAS ||
            currentKind() == SwiftTokenKind.KW_VAR || currentKind() == SwiftTokenKind.KW_LET
        ) {
            importKind = sliceCurrent()
            advanceToken(limit)
        }
        val modName = parseDottedName(limit)
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        if (modName.isNotEmpty()) imports.add(AstImportRef(modName, range))
        return SwiftAstNode.ImportDecl(modName, importKind, attributes, range)
    }

    private fun parseTypeAliasDecl(
        limit: Int,
        modifiers: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): SwiftAstNode {
        val kw = sliceCurrent()
        advanceToken(limit)
        var name = "<anonymous>"
        var selRange = currentRange()
        if (isIdentifierLike(currentKind())) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val tp = parseTypeParameterList(limit)
        var aliased = ""
        if (currentKind() == SwiftTokenKind.COLON) {
            advanceToken(limit)
            aliased = skipTypeText(limit)
        }
        if (currentKind() == SwiftTokenKind.ASSIGN) {
            advanceToken(limit)
            aliased = skipTypeText(limit)
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        targetOutline?.add(AstOutlineSymbol(name, kw, AstOutlineSymbolKind.TYPE_PARAMETER, range, selRange))
        return SwiftAstNode.TypeAliasDecl(name, selRange, tp, aliased, modifiers, range)
    }

    private fun parseTypeDecl(
        limit: Int,
        modifiers: List<String>,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): SwiftAstNode {
        val nodeCst = cst?.startNode(CST_TYPE, declStart)
        val declKind = sliceCurrent()
        advanceToken(limit) // actor / struct / class / enum / protocol / extension
        val nameStart = currentStart()
        var name = parseDottedName(limit).ifEmpty { "<anonymous>" }
        var selRange = TextRange.of(nameStart, previousEnd(nameStart))
        val tp = parseTypeParameterList(limit)

        val inherited = ArrayList<String>()
        if (currentKind() == SwiftTokenKind.COLON) {
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != SwiftTokenKind.LBRACE && currentKind() != SwiftTokenKind.KW_WHERE) {
                val t = skipTypeText(limit, stopOnCommaOrBraceOrWhere = true)
                if (t.isNotEmpty()) inherited.add(t)
                if (currentKind() == SwiftTokenKind.COMMA) advanceToken(limit) else break
            }
        }
        if (currentKind() == SwiftTokenKind.KW_WHERE) {
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != SwiftTokenKind.LBRACE) advanceToken(limit)
        }

        val members = ArrayList<SwiftAstNode>()
        val memberOutlines = ArrayList<AstOutlineSymbol>()
        if (currentKind() == SwiftTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != SwiftTokenKind.RBRACE) {
                val prev = tokenCursor
                if (currentKind() == SwiftTokenKind.SEMI) {
                    advanceToken(limit)
                    continue
                }
                parseTopLevelItem(limit, memberOutlines)?.let { members.add(it) }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (currentKind() == SwiftTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            } else {
                reportError(currentRange(), "SWIFT_EXPECTED_RBRACE", "Expected '}' closing $declKind '$name'", listOf("}"))
            }
        } else {
            reportError(currentRange(), "SWIFT_EXPECTED_LBRACE", "Expected '{' for $declKind '$name'", listOf("{"))
        }

        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.CLASS, "$declKind $name { ... }"))
        if ("public" in modifiers || "open" in modifiers || "package" in modifiers) {
            exports.add(AstExportRef(name, range))
        }
        val symKind = when (declKind) {
            "struct" -> AstOutlineSymbolKind.STRUCT
            "enum" -> AstOutlineSymbolKind.ENUM
            "protocol" -> AstOutlineSymbolKind.PROTOCOL
            else -> AstOutlineSymbolKind.CLASS
        }
        targetOutline?.add(AstOutlineSymbol(name, declKind, symKind, range, selRange, memberOutlines))
        nodeCst?.let { cst.finishNode(range.end) }
        return SwiftAstNode.TypeDecl(name, selRange, declKind, tp, inherited, members, modifiers, attributes, range)
    }

    private fun parseEnumCaseDecl(
        limit: Int,
        modifiers: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): SwiftAstNode {
        val isIndirect = "indirect" in modifiers
        advanceToken(limit) // case
        var firstNode: SwiftAstNode? = null
        while (tokenCursor < limit) {
            val cStart = currentStart()
            if (!isIdentifierLike(currentKind())) break
            val name = internCurrent()
            val selRange = currentRange()
            advanceToken(limit)
            val assoc = ArrayList<String>()
            if (currentKind() == SwiftTokenKind.LPAREN) {
                advanceToken(limit)
                while (tokenCursor < limit && currentKind() != SwiftTokenKind.RPAREN) {
                    val vStart = currentStart()
                    var pDepth = 0
                    while (tokenCursor < limit) {
                        val k = currentKind()
                        if (pDepth == 0 && (k == SwiftTokenKind.COMMA || k == SwiftTokenKind.RPAREN)) break
                        if (k == SwiftTokenKind.LPAREN) pDepth++
                        else if (k == SwiftTokenKind.RPAREN) pDepth--
                        advanceToken(limit)
                    }
                    val vEnd = previousEnd(vStart)
                    if (vEnd > vStart) assoc.add(interner.intern(text, vStart, vEnd))
                    if (currentKind() == SwiftTokenKind.COMMA) advanceToken(limit) else break
                }
                if (currentKind() == SwiftTokenKind.RPAREN) advanceToken(limit)
            }
            if (currentKind() == SwiftTokenKind.ASSIGN) {
                advanceToken(limit)
                parseExpression(limit, stopOnComma = true)
            }
            val cRange = TextRange.of(cStart, previousEnd(cStart))
            targetOutline?.add(AstOutlineSymbol(name, "case", AstOutlineSymbolKind.ENUM_MEMBER, cRange, selRange))
            val node = SwiftAstNode.EnumCaseDecl(name, selRange, assoc, isIndirect, cRange)
            if (firstNode == null) firstNode = node
            if (currentKind() == SwiftTokenKind.COMMA) advanceToken(limit) else break
        }
        consumeOptionalSemicolon(limit)
        return firstNode ?: SwiftAstNode.StatementNode("EnumCase", range = TextRange.of(declStart, previousEnd(declStart)))
    }

    private fun parseFunctionDecl(
        limit: Int,
        modifiers: List<String>,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): SwiftAstNode {
        val nodeCst = cst?.startNode(CST_FUNCTION, declStart)
        advanceToken(limit) // func
        var name = "<anonymous>"
        var selRange = currentRange()
        if (isIdentifierLike(currentKind())) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val tp = parseTypeParameterList(limit)
        val params = parseParameterList(limit)

        var isAsync = false
        var throwsType: String? = null
        if (currentKind() == SwiftTokenKind.KW_ASYNC) {
            isAsync = true
            advanceToken(limit)
        }
        if (currentKind() == SwiftTokenKind.KW_THROWS || currentKind() == SwiftTokenKind.KW_RETHROWS) {
            val kw = sliceCurrent()
            advanceToken(limit)
            if (currentKind() == SwiftTokenKind.LPAREN) {
                val tStart = currentStart()
                skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
                throwsType = interner.intern(text, tStart, previousEnd(tStart))
            } else {
                throwsType = kw
            }
        }
        var returnType: String? = null
        if (currentKind() == SwiftTokenKind.ARROW) {
            advanceToken(limit)
            returnType = skipTypeText(limit, stopOnBrace = true, stopOnWhere = true)
        }
        if (currentKind() == SwiftTokenKind.KW_WHERE) {
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != SwiftTokenKind.LBRACE && !isPrecededByNewline()) advanceToken(limit)
        }

        val body = if (currentKind() == SwiftTokenKind.LBRACE) parseBlockStmt(limit) else null
        val range = TextRange.of(declStart, body?.range?.end ?: previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.FUNCTION, "func $name(...)"))
        if ("public" in modifiers || "open" in modifiers || "package" in modifiers) {
            exports.add(AstExportRef(name, range))
        }
        targetOutline?.add(AstOutlineSymbol(name, returnType, AstOutlineSymbolKind.FUNCTION, range, selRange))
        nodeCst?.let { cst.finishNode(range.end) }
        return SwiftAstNode.FunctionDecl(name, selRange, tp, params, returnType, isAsync, throwsType, body, modifiers, attributes, range)
    }

    private fun parseInitializerDecl(
        limit: Int,
        modifiers: List<String>,
        declStart: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): SwiftAstNode {
        advanceToken(limit) // init
        var isFailable = false
        if (currentKind() == SwiftTokenKind.QUESTION || currentKind() == SwiftTokenKind.BANG) {
            isFailable = true
            advanceToken(limit)
        }
        parseTypeParameterList(limit)
        val params = parseParameterList(limit)
        var isAsync = false
        var throwsType: String? = null
        if (currentKind() == SwiftTokenKind.KW_ASYNC) {
            isAsync = true
            advanceToken(limit)
        }
        if (currentKind() == SwiftTokenKind.KW_THROWS || currentKind() == SwiftTokenKind.KW_RETHROWS) {
            throwsType = sliceCurrent()
            advanceToken(limit)
            if (currentKind() == SwiftTokenKind.LPAREN) skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
        }
        val body = if (currentKind() == SwiftTokenKind.LBRACE) parseBlockStmt(limit) else null
        val range = TextRange.of(declStart, body?.range?.end ?: previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.FUNCTION, "init(...)"))
        targetOutline?.add(AstOutlineSymbol("init", "(${params.size} params)", AstOutlineSymbolKind.CONSTRUCTOR, range, range))
        return SwiftAstNode.InitializerDecl(params, isFailable, isAsync, throwsType, body, modifiers, range)
    }

    private fun parsePropertyDecl(
        limit: Int,
        modifiers: List<String>,
        attributes: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): SwiftAstNode {
        val isVar = currentKind() == SwiftTokenKind.KW_VAR
        advanceToken(limit) // let / var
        var name = "<anonymous>"
        var selRange = currentRange()
        if (isIdentifierLike(currentKind())) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        } else if (currentKind() == SwiftTokenKind.LPAREN) {
            val dStart = currentStart()
            skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
            name = interner.intern(text, dStart, previousEnd(dStart))
        }
        var typeText: String? = null
        if (currentKind() == SwiftTokenKind.COLON) {
            advanceToken(limit)
            typeText = skipTypeText(limit, stopOnAssign = true, stopOnBrace = true)
        }
        if (currentKind() == SwiftTokenKind.ASSIGN) {
            advanceToken(limit)
            parseExpression(limit)
        }
        val accessors = ArrayList<String>()
        if (currentKind() == SwiftTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != SwiftTokenKind.RBRACE) {
                val prev = tokenCursor
                if (currentKind() == SwiftTokenKind.KW_GET || currentKind() == SwiftTokenKind.KW_SET ||
                    currentKind() == SwiftTokenKind.KW_WILLSET || currentKind() == SwiftTokenKind.KW_DIDSET
                ) {
                    accessors.add(sliceCurrent())
                    advanceToken(limit)
                    if (currentKind() == SwiftTokenKind.LPAREN) skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
                    if (currentKind() == SwiftTokenKind.LBRACE) parseBlockStmt(limit)
                } else {
                    parseTopLevelItem(limit, null)
                }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (currentKind() == SwiftTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        consumeOptionalSemicolon(limit)
        val range = TextRange.of(declStart, previousEnd(declStart))
        targetOutline?.add(AstOutlineSymbol(name, typeText, AstOutlineSymbolKind.PROPERTY, range, selRange))
        return SwiftAstNode.PropertyDecl(name, selRange, isVar, typeText, accessors, modifiers, attributes, range)
    }

    private fun parseParameterList(limit: Int): List<SwiftAstNode.ParameterDecl> {
        val params = ArrayList<SwiftAstNode.ParameterDecl>()
        if (currentKind() != SwiftTokenKind.LPAREN) return params
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() != SwiftTokenKind.RPAREN) {
            val pStart = currentStart()
            var extLabel: String? = null
            var intName = ""
            var pSel = currentRange()
            if (isIdentifierLike(currentKind())) {
                val first = internCurrent()
                pSel = currentRange()
                advanceToken(limit)
                if (isIdentifierLike(currentKind())) {
                    extLabel = first
                    intName = internCurrent()
                    pSel = currentRange()
                    advanceToken(limit)
                } else {
                    intName = first
                }
            } else {
                advanceToken(limit)
                continue
            }
            var isInout = false
            var typeText: String? = null
            if (currentKind() == SwiftTokenKind.COLON) {
                advanceToken(limit)
                parseAttributes(limit)
                if (currentKind() == SwiftTokenKind.KW_INOUT) {
                    isInout = true
                    advanceToken(limit)
                }
                typeText = skipTypeText(limit, stopOnAssign = true, stopOnCommaOrParen = true)
            }
            var isVariadic = false
            if (currentKind() == SwiftTokenKind.ELLIPSIS) {
                isVariadic = true
                advanceToken(limit)
            }
            var hasDefault = false
            if (currentKind() == SwiftTokenKind.ASSIGN) {
                hasDefault = true
                advanceToken(limit)
                parseExpression(limit, stopOnComma = true)
            }
            params.add(SwiftAstNode.ParameterDecl(extLabel, intName, typeText, isInout, isVariadic, hasDefault, pSel, TextRange.of(pStart, previousEnd(pStart))))
            if (currentKind() == SwiftTokenKind.COMMA) advanceToken(limit) else if (currentKind() != SwiftTokenKind.RPAREN) break
        }
        if (currentKind() == SwiftTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "SWIFT_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params
    }

    private fun parseTypeParameterList(limit: Int): List<String> {
        if (currentKind() != SwiftTokenKind.LT) return emptyList()
        val list = ArrayList<String>()
        advanceToken(limit) // <
        var depth = 1
        var itemStart = currentStart()
        while (tokenCursor < limit && depth > 0) {
            val k = currentKind()
            if (k == SwiftTokenKind.LT) depth++
            else if (k == SwiftTokenKind.GT) {
                depth--
                if (depth == 0) {
                    val end = previousEnd(itemStart)
                    if (end > itemStart) list.add(interner.intern(text, itemStart, end))
                    advanceToken(limit)
                    break
                }
            } else if (k == SwiftTokenKind.COMMA && depth == 1) {
                val end = previousEnd(itemStart)
                if (end > itemStart) list.add(interner.intern(text, itemStart, end))
                advanceToken(limit)
                itemStart = currentStart()
                continue
            }
            advanceToken(limit)
        }
        return list
    }

    private fun skipTypeText(
        limit: Int,
        stopOnAssign: Boolean = false,
        stopOnBrace: Boolean = false,
        stopOnWhere: Boolean = false,
        stopOnCommaOrBraceOrWhere: Boolean = false,
        stopOnCommaOrParen: Boolean = false
    ): String {
        val start = currentStart()
        var paren = 0
        var bracket = 0
        var angle = 0
        while (tokenCursor < limit) {
            val k = currentKind()
            if (paren == 0 && bracket == 0 && angle == 0) {
                if (k == SwiftTokenKind.SEMI || k == SwiftTokenKind.ELLIPSIS) break
                if (stopOnAssign && k == SwiftTokenKind.ASSIGN) break
                if (stopOnBrace && k == SwiftTokenKind.LBRACE) break
                if (stopOnWhere && k == SwiftTokenKind.KW_WHERE) break
                if (stopOnCommaOrBraceOrWhere && (k == SwiftTokenKind.COMMA || k == SwiftTokenKind.LBRACE || k == SwiftTokenKind.KW_WHERE)) break
                if (stopOnCommaOrParen && (k == SwiftTokenKind.COMMA || k == SwiftTokenKind.RPAREN)) break
                if (isPrecededByNewline() && k != SwiftTokenKind.ARROW) break
            }
            when (k) {
                SwiftTokenKind.LPAREN -> paren++
                SwiftTokenKind.RPAREN -> if (paren > 0) paren-- else break
                SwiftTokenKind.LBRACKET -> bracket++
                SwiftTokenKind.RBRACKET -> if (bracket > 0) bracket-- else break
                SwiftTokenKind.LT -> angle++
                SwiftTokenKind.GT -> if (angle > 0) angle--
            }
            advanceToken(limit)
        }
        val end = previousEnd(start)
        return if (end > start) interner.intern(text, start, end) else ""
    }

    private fun parseBlockStmt(limit: Int): SwiftAstNode.BlockStmt {
        val start = currentStart()
        val stmts = ArrayList<SwiftAstNode>()
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() != SwiftTokenKind.RBRACE) {
            val prev = tokenCursor
            if (currentKind() == SwiftTokenKind.SEMI) {
                advanceToken(limit)
                continue
            }
            parseTopLevelItem(limit, null)?.let { stmts.add(it) }
            if (tokenCursor == prev) advanceToken(limit)
        }
        if (currentKind() == SwiftTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "SWIFT_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val range = TextRange.of(start, previousEnd(start))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.BLOCK))
        return SwiftAstNode.BlockStmt(stmts, range)
    }

    private fun parseStatementOrBuilder(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): SwiftAstNode? {
        val start = currentStart()
        when (currentKind()) {
            SwiftTokenKind.LBRACE -> return parseBlockStmt(limit)
            SwiftTokenKind.SEMI -> {
                val r = currentRange()
                advanceToken(limit)
                return SwiftAstNode.StatementNode("Empty", range = r)
            }
            SwiftTokenKind.KW_GUARD, SwiftTokenKind.KW_IF, SwiftTokenKind.KW_WHILE,
            SwiftTokenKind.KW_FOR, SwiftTokenKind.KW_SWITCH, SwiftTokenKind.KW_DO, SwiftTokenKind.KW_DEFER -> {
                val st = sliceCurrent()
                advanceToken(limit)
                val children = ArrayList<SwiftAstNode>()
                while (tokenCursor < limit && currentKind() != SwiftTokenKind.LBRACE && currentKind() != SwiftTokenKind.RBRACE &&
                    !(isPrecededByNewline() && isDeclStarter(currentKind()))
                ) {
                    advanceToken(limit)
                }
                if (currentKind() == SwiftTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                if (currentKind() == SwiftTokenKind.KW_ELSE || currentKind() == SwiftTokenKind.KW_CATCH) {
                    advanceToken(limit)
                    if (currentKind() == SwiftTokenKind.LBRACE) children.add(parseBlockStmt(limit))
                }
                return SwiftAstNode.StatementNode(st, children, TextRange.of(start, previousEnd(start)))
            }
            SwiftTokenKind.KW_RETURN, SwiftTokenKind.KW_THROW -> {
                val st = sliceCurrent()
                advanceToken(limit)
                if (tokenCursor < limit && !isPrecededByNewline() &&
                    currentKind() != SwiftTokenKind.SEMI && currentKind() != SwiftTokenKind.RBRACE
                ) {
                    parseExpression(limit)
                }
                consumeOptionalSemicolon(limit)
                return SwiftAstNode.StatementNode(st, range = TextRange.of(start, previousEnd(start)))
            }
            else -> {
                if (isIdentifierLike(currentKind())) {
                    val calleeStart = currentStart()
                    val selRange = currentRange()
                    val calleeName = parseDottedName(limit)
                    if (currentKind() == SwiftTokenKind.LPAREN) {
                        skipBalancedGroup(limit, SwiftTokenKind.LPAREN, SwiftTokenKind.RPAREN)
                    }
                    if (currentKind() == SwiftTokenKind.LBRACE && !isPrecededByNewline()) {
                        val block = parseBlockStmt(limit)
                        return SwiftAstNode.ResultBuilderBlockNode(calleeName, selRange, block.statements, TextRange.of(calleeStart, block.range.end))
                    }
                }
                val expr = parseExpression(limit)
                consumeOptionalSemicolon(limit)
                return expr
            }
        }
    }

    private fun parseExpression(limit: Int, stopOnComma: Boolean = false): SwiftAstNode {
        val start = currentStart()
        val children = ArrayList<SwiftAstNode>()
        var paren = 0
        var bracket = 0
        var started = false
        while (tokenCursor < limit) {
            val k = currentKind()
            if (paren == 0 && bracket == 0) {
                if (k == SwiftTokenKind.SEMI || k == SwiftTokenKind.RBRACE || k == SwiftTokenKind.RPAREN || k == SwiftTokenKind.RBRACKET) break
                if (stopOnComma && k == SwiftTokenKind.COMMA) break
                if (started && isPrecededByNewline() && (isDeclStarter(k) || isIdentifierLike(k))) {
                    val prevK = if (tokenCursor > 0) tokenKinds[tokenCursor - 1] else SwiftTokenKind.EOF
                    if (prevK != SwiftTokenKind.DOT && prevK != SwiftTokenKind.ASSIGN && prevK != SwiftTokenKind.COMMA) break
                }
            }
            started = true
            when (k) {
                SwiftTokenKind.LPAREN -> { pushOpenBracket(tokenCursor, '('); paren++; advanceToken(limit) }
                SwiftTokenKind.RPAREN -> { popCloseBracket(tokenCursor, '(', ')'); paren--; advanceToken(limit) }
                SwiftTokenKind.LBRACKET -> { pushOpenBracket(tokenCursor, '['); bracket++; advanceToken(limit) }
                SwiftTokenKind.RBRACKET -> { popCloseBracket(tokenCursor, '[', ']'); bracket--; advanceToken(limit) }
                SwiftTokenKind.LBRACE -> children.add(parseBlockStmt(limit))
                else -> advanceToken(limit)
            }
        }
        return SwiftAstNode.ExpressionNode("Expr", children, TextRange.of(start, previousEnd(start)))
    }

    private fun parseDottedName(limit: Int): String {
        val start = currentStart()
        if (!isIdentifierLike(currentKind())) return ""
        var end = currentEnd()
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() == SwiftTokenKind.DOT && isIdentifierLike(peekNonCommentKind(1, limit))) {
            advanceToken(limit)
            end = currentEnd()
            advanceToken(limit)
        }
        return interner.intern(text, start, end)
    }

    private fun skipBalancedGroup(limit: Int, openKind: Int, closeKind: Int) {
        if (currentKind() != openKind) return
        val openChar = when (openKind) {
            SwiftTokenKind.LPAREN -> '('
            SwiftTokenKind.LBRACKET -> '['
            else -> '{'
        }
        val closeChar = when (closeKind) {
            SwiftTokenKind.RPAREN -> ')'
            SwiftTokenKind.RBRACKET -> ']'
            else -> '}'
        }
        var depth = 0
        while (tokenCursor < limit) {
            val k = currentKind()
            if (k == openKind) { pushOpenBracket(tokenCursor, openChar); depth++; advanceToken(limit) }
            else if (k == closeKind) {
                popCloseBracket(tokenCursor, openChar, closeChar)
                depth--
                advanceToken(limit)
                if (depth <= 0) break
            } else advanceToken(limit)
        }
    }

    private fun consumeOptionalSemicolon(limit: Int) {
        if (tokenCursor < limit && currentKind() == SwiftTokenKind.SEMI) advanceToken(limit)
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

    private fun advancePastComments(limit: Int) {
        if (options.collectComments) return
        val kinds = tokenKinds
        while (tokenCursor < limit && isCommentKind(kinds[tokenCursor])) {
            cst?.addLeaf(kinds[tokenCursor], tokenStarts[tokenCursor], tokenEnds[tokenCursor])
            tokenCursor++
        }
    }

    private fun advanceToken(limit: Int) {
        if (tokenCursor < limit) {
            val kinds = tokenKinds
            cst?.addLeaf(kinds[tokenCursor], tokenStarts[tokenCursor], tokenEnds[tokenCursor])
            tokenCursor++
            while (tokenCursor < limit && isCommentKind(kinds[tokenCursor])) {
                cst?.addLeaf(kinds[tokenCursor], tokenStarts[tokenCursor], tokenEnds[tokenCursor])
                tokenCursor++
            }
        }
    }

    private fun peekNonCommentKind(offset: Int, limit: Int): Int {
        var idx = tokenCursor
        var rem = offset
        val kinds = tokenKinds
        while (idx < limit) {
            val k = kinds[idx]
            if (!isCommentKind(k)) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return SwiftTokenKind.EOF
    }

    private fun currentKind(): Int = if (tokenCursor < totalTokens) tokenKinds[tokenCursor] else SwiftTokenKind.EOF
    private fun currentStart(): Int = if (tokenCursor < totalTokens) tokenStarts[tokenCursor] else doc.length
    private fun currentEnd(): Int = if (tokenCursor < totalTokens) tokenEnds[tokenCursor] else doc.length
    private fun currentRange(): TextRange = if (tokenCursor < totalTokens) TextRange.of(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else TextRange.of(doc.length, doc.length)
    private fun previousEnd(fallback: Int): Int = if (tokenCursor > 0) tokenEnds[tokenCursor - 1].coerceAtLeast(fallback) else fallback
    private fun isPrecededByNewline(): Boolean =
        tokenCursor < totalTokens && (tokenFlags[tokenCursor] and SwiftTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0
    private fun sliceCurrent(): String = if (tokenCursor < totalTokens) text.substring(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""
    private fun internCurrent(): String =
        if (tokenCursor < totalTokens) interner.intern(text, tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""
    private fun isCommentKind(kind: Int): Boolean = kind == SwiftTokenKind.COMMENT || kind == SwiftTokenKind.DOC_COMMENT
    private fun isIdentifierLike(kind: Int): Boolean = kind == SwiftTokenKind.IDENT || kind in SwiftTokenKind.KW_GET..SwiftTokenKind.KW_DIDSET

    private fun isModifierKeyword(kind: Int): Boolean = kind in SwiftTokenKind.KW_PUBLIC..SwiftTokenKind.KW_DISTRIBUTED ||
        kind == SwiftTokenKind.KW_INDIRECT || kind == SwiftTokenKind.KW_WEAK || kind == SwiftTokenKind.KW_UNOWNED ||
        kind == SwiftTokenKind.KW_LAZY || kind == SwiftTokenKind.KW_NONISOLATED || kind == SwiftTokenKind.KW_ISOLATED ||
        kind == SwiftTokenKind.KW_DISTRIBUTED

    private fun isDeclStarter(kind: Int): Boolean = kind in SwiftTokenKind.KW_IMPORT..SwiftTokenKind.KW_MACRO ||
        isModifierKeyword(kind) || kind == SwiftTokenKind.AT

    private fun reportError(range: TextRange, code: String, message: String, expected: List<String> = emptyList()) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
        }
    }

    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }

    private companion object {
        const val CST_PROGRAM: Int = 1
        const val CST_TYPE: Int = 2
        const val CST_FUNCTION: Int = 3
    }
}
