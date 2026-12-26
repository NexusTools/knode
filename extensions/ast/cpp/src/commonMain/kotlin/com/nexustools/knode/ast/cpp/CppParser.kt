package com.nexustools.knode.ast.cpp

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

internal class CppParser(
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
    private val ppIfStack = IntArray(64)
    private var ppIfTop = 0
    private var cstDepth = 0
    private var pos = 0

    fun parseProgram(): AstParseResult {
        if (cst != null) {
            cst.startNode(CppSyntaxKind.TRANSLATION_UNIT, 0)
            cstDepth++
        }

        collectBracketPairsAndCommentFolds()

        val decls = mutableListOf<CppAstNode>()
        val importGroup = mutableListOf<TextRange>()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            val node = parseTopLevelItem(classNameContext = null)
            decls.add(node)
            if (node is CppAstNode.ImportDecl || (node is CppAstNode.PreprocessorDirective && node.directive == "include")) {
                importGroup.add(node.range)
            } else if (importGroup.size >= 2) {
                addFoldingIfMultiline(importGroup.first().start, importGroup.last().end, AstFoldingKind.IMPORTS)
                importGroup.clear()
            } else {
                importGroup.clear()
            }
        }
        if (importGroup.size >= 2) {
            addFoldingIfMultiline(importGroup.first().start, importGroup.last().end, AstFoldingKind.IMPORTS)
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

        val program = AstProgram(doc, AstLanguageId.CPP, decls)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = buildOutlineSymbols(decls),
            imports = imports,
            exports = exports
        )
        return AstParseResult(
            languageId = AstLanguageId.CPP,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseTopLevelItem(classNameContext: String?): CppAstNode {
        if (peekKind() == CppTokenKind.PREPROCESSOR_DIRECTIVE) {
            return parsePreprocessorDirective()
        }
        val attrs = parseAttributes()
        if (isAtEof()) {
            return CppAstNode.ErrorNode("Dangling attribute", TextRange.of(doc.length, doc.length))
        }

        var isExported = false
        if (kw("export")) {
            isExported = true
            val expStart = peekStart()
            advanceToken()
            if (peekKind() == CppTokenKind.LBRACE) {
                val block = parseBlockStmt()
                exports.add(AstExportRef("export { ... }", TextRange.of(expStart, block.range.end)))
                return block
            }
        }

        if (kw("module") && isModuleDeclStart()) {
            return parseModuleDecl(isExported)
        }
        if (kw("import") && isImportDeclStart()) {
            return parseImportDecl(isExported)
        }

        var templateParams: String? = null
        if (kw("template") && peekKind(1) == CppTokenKind.LT) {
            val tStart = peekStart()
            val cstOpen = startCst(CppSyntaxKind.TEMPLATE_DECL, tStart)
            advanceToken() // 'template'
            val angleStart = peekStart()
            skipTemplateAngleList()
            val angleEnd = previousEnd().coerceAtLeast(angleStart)
            templateParams = safeSlice(angleStart, angleEnd)
            // Optional requires clause after template<...>
            if (kw("requires")) {
                skipRequiresConstraint()
            }
            finishCst(cstOpen, previousEnd().coerceAtLeast(tStart))
        }

        if (kw("concept")) {
            return parseConceptDecl(templateParams)
        }
        if ((kw("inline") && isKeywordAt(1, "namespace")) || kw("namespace")) {
            return parseNamespaceDecl()
        }
        if (kw("using")) {
            return parseUsingDecl()
        }
        if (kw("extern") && peekKind(1) == CppTokenKind.STRING && peekKind(2) == CppTokenKind.LBRACE) {
            advanceToken()
            advanceToken()
            return parseBlockStmt()
        }
        if ((kw("class") || kw("struct") || kw("union")) && isClassOrStructDeclStart()) {
            return parseClassDecl(templateParams, attrs, isExported)
        }
        if (kw("enum") && isEnumDeclStart()) {
            return parseEnumDecl()
        }
        if (kw("static_assert")) {
            return parseSimpleStatement("static_assert")
        }
        if (classNameContext != null && (kw("public") || kw("protected") || kw("private")) && peekKind(1) == CppTokenKind.COLON) {
            val start = peekStart()
            val textAcc = sliceCurrent()
            advanceToken()
            advanceToken()
            return CppAstNode.Statement("access_specifier", textAcc, TextRange.of(start, previousEnd().coerceAtLeast(start)))
        }
        if (kw("friend")) {
            return parseSimpleStatement("friend")
        }
        if (kw("typedef")) {
            return parseSimpleStatement("typedef")
        }

        if (peekKind() == CppTokenKind.RBRACE) {
            if (classNameContext != null) {
                return CppAstNode.ErrorNode("Unexpected '}'", peekRange())
            }
            val r = peekRange()
            reportError(r, "CPP_UNEXPECTED_RBRACE", "Unexpected '}'")
            advanceToken()
            return CppAstNode.ErrorNode("Unexpected '}'", r)
        }
        return parseFunctionOrVariableDecl(templateParams, attrs, isExported, classNameContext)
    }

    private fun parseModuleDecl(isExported: Boolean): CppAstNode.ModuleDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.MODULE_DECL, start)
        advanceToken() // 'module'
        if (peekKind() == CppTokenKind.SEMICOLON) {
            advanceToken()
            val r = TextRange.of(start, previousEnd().coerceAtLeast(start))
            finishCst(cstOpen, r.end)
            return CppAstNode.ModuleDecl("<global>", r, isExported, isGlobalFragment = true, range = r)
        }
        val nameStart = peekStart()
        var nameEnd = nameStart
        while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON && peekKind() != CppTokenKind.LBRACKET) {
            nameEnd = peekEnd()
            advanceToken()
        }
        val modName = safeSlice(nameStart, nameEnd).trim()
        val nameRange = TextRange.of(nameStart, nameEnd.coerceAtLeast(nameStart))
        while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) advanceToken()
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val fullRange = TextRange.of(start, previousEnd().coerceAtLeast(nameRange.end))
        finishCst(cstOpen, fullRange.end)
        if (isExported && modName.isNotEmpty()) {
            exports.add(AstExportRef(name = modName, range = fullRange))
        }
        return CppAstNode.ModuleDecl(modName, nameRange, isExported, isGlobalFragment = false, range = fullRange)
    }

    private fun parseImportDecl(isExported: Boolean): CppAstNode.ImportDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.IMPORT_DECL, start)
        advanceToken() // 'import'
        val specStart = peekStart()
        var specEnd = specStart
        var isHeader = false
        if (peekKind() == CppTokenKind.LT) {
            isHeader = true
            advanceToken()
            while (!isAtEof() && peekKind() != CppTokenKind.GT && peekKind() != CppTokenKind.SEMICOLON) {
                specEnd = peekEnd()
                advanceToken()
            }
            if (peekKind() == CppTokenKind.GT) {
                specEnd = peekEnd()
                advanceToken()
            }
        } else if (peekKind() == CppTokenKind.STRING) {
            isHeader = true
            specEnd = peekEnd()
            advanceToken()
        } else {
            while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) {
                specEnd = peekEnd()
                advanceToken()
            }
        }
        val specifier = safeSlice(specStart, specEnd).trim().trim('<', '>', '"')
        while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) advanceToken()
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val fullRange = TextRange.of(start, previousEnd().coerceAtLeast(specEnd))
        finishCst(cstOpen, fullRange.end)
        imports.add(AstImportRef(specifier = specifier, range = fullRange))
        if (isExported) {
            exports.add(AstExportRef(name = specifier, range = fullRange, sourceSpecifier = specifier))
        }
        return CppAstNode.ImportDecl(specifier, isExported, isHeader, fullRange)
    }

    private fun parseNamespaceDecl(): CppAstNode {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.NAMESPACE_DECL, start)
        val isInline = kw("inline")
        if (isInline) advanceToken()
        advanceToken() // 'namespace'

        val nameStart = peekStart()
        var nameEnd = nameStart
        while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.ASSIGN && peekKind() != CppTokenKind.SEMICOLON) {
            nameEnd = peekEnd()
            advanceToken()
        }
        val name = safeSlice(nameStart, nameEnd).trim().ifEmpty { "<anonymous>" }
        val nameRange = TextRange.of(nameStart, nameEnd.coerceAtLeast(nameStart))

        if (peekKind() == CppTokenKind.ASSIGN) {
            advanceToken()
            val targetStart = peekStart()
            var targetEnd = targetStart
            while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) {
                targetEnd = peekEnd()
                advanceToken()
            }
            if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
            val fullEnd = previousEnd().coerceAtLeast(targetEnd)
            finishCst(cstOpen, fullEnd)
            return CppAstNode.UsingAliasDecl(name, nameRange, safeSlice(targetStart, targetEnd).trim(), isNamespaceUsing = false, range = TextRange.of(start, fullEnd))
        }

        val members = mutableListOf<CppAstNode>()
        if (peekKind() == CppTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CppTokenKind.RBRACE) {
                members.add(parseTopLevelItem(classNameContext = null))
            }
            if (peekKind() == CppTokenKind.RBRACE) advanceToken()
        } else {
            reportError(peekRange(), "CPP_EXPECTED_NS_BRACE", "Expected '{' after namespace '$name'")
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return CppAstNode.NamespaceDecl(name, nameRange, isInline, members, TextRange.of(start, endOffset))
    }

    private fun parseConceptDecl(templateParams: String?): CppAstNode.ConceptDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.CONCEPT_DECL, start)
        advanceToken() // 'concept'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == CppTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        if (peekKind() == CppTokenKind.ASSIGN) advanceToken()
        val exprStart = peekStart()
        var exprEnd = exprStart
        var braceDepth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (braceDepth == 0 && k == CppTokenKind.SEMICOLON) break
            if (k == CppTokenKind.LBRACE) braceDepth++
            else if (k == CppTokenKind.RBRACE && braceDepth > 0) braceDepth--
            exprEnd = peekEnd()
            advanceToken()
        }
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(exprEnd)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return CppAstNode.ConceptDecl(
            name = name,
            nameRange = nameRange,
            templateParams = templateParams,
            constraintExpr = safeSlice(exprStart, exprEnd).trim(),
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseUsingDecl(): CppAstNode.UsingAliasDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.USING_DECL, start)
        advanceToken() // 'using'
        if (kw("namespace")) {
            advanceToken()
            val nStart = peekStart()
            var nEnd = nStart
            while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) {
                nEnd = peekEnd()
                advanceToken()
            }
            val nsName = safeSlice(nStart, nEnd).trim()
            val nsRange = TextRange.of(nStart, nEnd.coerceAtLeast(nStart))
            if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
            val fullEnd = previousEnd().coerceAtLeast(nEnd)
            finishCst(cstOpen, fullEnd)
            return CppAstNode.UsingAliasDecl(nsName, nsRange, nsName, isNamespaceUsing = true, range = TextRange.of(start, fullEnd))
        }
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == CppTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        if (peekKind() == CppTokenKind.ASSIGN) advanceToken()
        val tStart = peekStart()
        var tEnd = tStart
        while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON) {
            tEnd = peekEnd()
            advanceToken()
        }
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val fullEnd = previousEnd().coerceAtLeast(tEnd)
        finishCst(cstOpen, fullEnd)
        return CppAstNode.UsingAliasDecl(name, nameRange, safeSlice(tStart, tEnd).trim(), isNamespaceUsing = false, range = TextRange.of(start, fullEnd))
    }

    private fun parseClassDecl(
        templateParams: String?,
        attributes: List<String>,
        isExported: Boolean
    ): CppAstNode.ClassDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.CLASS_DECL, start)
        val classKey = sliceCurrent()
        advanceToken() // class / struct / union

        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() == CppTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
            // Template specialization e.g. struct Foo<int>
            if (peekKind() == CppTokenKind.LT && looksLikeTemplateArgList()) {
                skipTemplateAngleList()
            }
        }
        if (kw("final")) advanceToken()

        val bases = mutableListOf<String>()
        if (peekKind() == CppTokenKind.COLON) {
            advanceToken()
            var bStart = peekStart()
            var bEnd = bStart
            var angleDepth = 0
            while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON) {
                val k = peekKind()
                if (k == CppTokenKind.LT) angleDepth++
                else if (k == CppTokenKind.GT && angleDepth > 0) angleDepth--
                else if (k == CppTokenKind.RSHIFT && angleDepth > 0) angleDepth = (angleDepth - 2).coerceAtLeast(0)
                else if (k == CppTokenKind.COMMA && angleDepth == 0) {
                    val b = safeSlice(bStart, bEnd).trim()
                    if (b.isNotEmpty()) bases.add(b)
                    advanceToken()
                    bStart = peekStart()
                    bEnd = bStart
                    continue
                }
                bEnd = peekEnd()
                advanceToken()
            }
            val lastBase = safeSlice(bStart, bEnd).trim()
            if (lastBase.isNotEmpty()) bases.add(lastBase)
        }

        val members = mutableListOf<CppAstNode>()
        if (peekKind() == CppTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CppTokenKind.RBRACE) {
                members.add(parseTopLevelItem(classNameContext = name))
            }
            if (peekKind() == CppTokenKind.RBRACE) advanceToken()
        }
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        if (isExported && name != null) {
            exports.add(AstExportRef(name = name, range = TextRange.of(start, endOffset)))
        }
        return CppAstNode.ClassDecl(
            name = name,
            nameRange = nameRange,
            classKey = classKey,
            templateParams = templateParams,
            baseClauses = bases,
            attributes = attributes,
            isExported = isExported,
            members = members,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseEnumDecl(): CppAstNode.EnumDecl {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.ENUM_DECL, start)
        advanceToken() // 'enum'
        var isScoped = false
        if (kw("class") || kw("struct")) {
            isScoped = true
            advanceToken()
        }
        var name: String? = null
        var nameRange: TextRange? = null
        if (peekKind() == CppTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        var underlyingType: String? = null
        if (peekKind() == CppTokenKind.COLON) {
            advanceToken()
            val uStart = peekStart()
            var uEnd = uStart
            while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON) {
                uEnd = peekEnd()
                advanceToken()
            }
            underlyingType = safeSlice(uStart, uEnd).trim().ifEmpty { null }
        }
        val members = mutableListOf<CppAstNode.EnumMember>()
        if (peekKind() == CppTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CppTokenKind.RBRACE) {
                if (peekKind() == CppTokenKind.IDENTIFIER) {
                    val mStart = peekStart()
                    val mName = internCurrent()
                    val mRange = peekRange()
                    advanceToken()
                    var valText: String? = null
                    if (peekKind() == CppTokenKind.ASSIGN) {
                        advanceToken()
                        val vStart = peekStart()
                        var vEnd = vStart
                        var depth = 0
                        while (!isAtEof()) {
                            val k = peekKind()
                            if (depth == 0 && (k == CppTokenKind.COMMA || k == CppTokenKind.RBRACE)) break
                            if (k == CppTokenKind.LPAREN) depth++
                            else if (k == CppTokenKind.RPAREN && depth > 0) depth--
                            vEnd = peekEnd()
                            advanceToken()
                        }
                        valText = safeSlice(vStart, vEnd).trim()
                    }
                    val mEnd = previousEnd().coerceAtLeast(mRange.end)
                    members.add(CppAstNode.EnumMember(mName, mRange, valText, TextRange.of(mStart, mEnd)))
                    if (peekKind() == CppTokenKind.COMMA) advanceToken()
                } else {
                    advanceToken()
                }
            }
            if (peekKind() == CppTokenKind.RBRACE) advanceToken()
        }
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        return CppAstNode.EnumDecl(name, nameRange, isScoped, underlyingType, members, TextRange.of(start, endOffset))
    }

    private fun parseFunctionOrVariableDecl(
        templateParams: String?,
        attributes: List<String>,
        isExported: Boolean,
        classNameContext: String?
    ): CppAstNode {
        val start = peekStart()
        var declName = ""
        var declNameRange = TextRange.of(start, start)
        var isDestructor = false
        var isOperator = false
        var isConstructor = false

        // Scan declarator header up to '(', '=', ';', or '{'
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CppTokenKind.SEMICOLON || k == CppTokenKind.ASSIGN || k == CppTokenKind.LBRACE) {
                break
            }
            if (classNameContext != null && k == CppTokenKind.RBRACE) {
                break
            }
            if (k == CppTokenKind.LPAREN) {
                break
            }
            if (k == CppTokenKind.TILDE && peekKind(1) == CppTokenKind.IDENTIFIER) {
                isDestructor = true
                val tStart = peekStart()
                advanceToken()
                declName = "~" + sliceCurrent()
                declNameRange = TextRange.of(tStart, peekEnd())
                advanceToken()
                continue
            }
            if (kw("operator")) {
                isOperator = true
                isConstructor = false
                val opStart = peekStart()
                advanceToken()
                var opEnd = previousEnd()
                // Operator token(s): `()`, `[]`, `+`, `<=>`, `""_lit`, `bool`, etc.
                if (peekKind() == CppTokenKind.LPAREN && peekKind(1) == CppTokenKind.RPAREN) {
                    advanceToken()
                    opEnd = peekEnd()
                    advanceToken()
                } else if (peekKind() == CppTokenKind.LBRACKET && peekKind(1) == CppTokenKind.RBRACKET) {
                    advanceToken()
                    opEnd = peekEnd()
                    advanceToken()
                } else if (!isAtEof() && peekKind() != CppTokenKind.LPAREN) {
                    while (!isAtEof() && peekKind() != CppTokenKind.LPAREN && peekKind() != CppTokenKind.SEMICOLON) {
                        opEnd = peekEnd()
                        advanceToken()
                    }
                }
                declName = safeSlice(opStart, opEnd).trim()
                declNameRange = TextRange.of(opStart, opEnd.coerceAtLeast(opStart))
                continue
            }
            if (k == CppTokenKind.LT && looksLikeTemplateArgList()) {
                skipTemplateAngleList()
                continue
            }
            if (k == CppTokenKind.IDENTIFIER) {
                val nStart = peekStart()
                val raw = sliceCurrent()
                val nEnd = peekEnd()
                // Include qualified name e.g. Foo::bar
                if (peekKind(1) == CppTokenKind.SCOPE && (peekKind(2) == CppTokenKind.IDENTIFIER || peekKind(2) == CppTokenKind.TILDE || isKeywordAt(2, "operator"))) {
                    advanceToken()
                    advanceToken()
                    continue
                }
                declName = interner.intern(raw)
                declNameRange = TextRange.of(nStart, nEnd)
                if (classNameContext != null &&
                    raw == classNameContext &&
                    !isDestructor &&
                    !isOperator &&
                    peekKind(1) == CppTokenKind.LPAREN &&
                    peekKind(2) != CppTokenKind.STAR
                ) {
                    isConstructor = true
                }
            }
            advanceToken()
        }

        if (peekKind() == CppTokenKind.LPAREN && declName.isNotEmpty()) {
            val cstOpen = startCst(CppSyntaxKind.FUNCTION_DECL, start)
            val retType = safeSlice(start, declNameRange.start.coerceAtLeast(start)).trim()
            val params = parseParameterList()
            val qualifiers = mutableListOf<String>()
            var requiresClause: String? = null
            var trailingReturn: String? = null
            while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON) {
                if (kw("const") || kw("volatile") || kw("noexcept") || kw("override") || kw("final")) {
                    qualifiers.add(sliceCurrent())
                    advanceToken()
                    if (qualifiers.last() == "noexcept" && peekKind() == CppTokenKind.LPAREN) {
                        skipBalancedParens()
                    }
                    continue
                }
                if (peekKind() == CppTokenKind.ARROW) {
                    advanceToken()
                    val rStart = peekStart()
                    var rEnd = rStart
                    while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON && !kw("requires")) {
                        rEnd = peekEnd()
                        advanceToken()
                    }
                    trailingReturn = safeSlice(rStart, rEnd).trim()
                    continue
                }
                if (kw("requires")) {
                    advanceToken()
                    val reqStart = peekStart()
                    var reqEnd = reqStart
                    while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON) {
                        reqEnd = peekEnd()
                        advanceToken()
                    }
                    requiresClause = safeSlice(reqStart, reqEnd).trim()
                    continue
                }
                if (peekKind() == CppTokenKind.COLON && isConstructor) {
                    // Member initializer list `: m_a(a), m_b{b}`
                    while (!isAtEof() && peekKind() != CppTokenKind.LBRACE && peekKind() != CppTokenKind.SEMICOLON) {
                        advanceToken()
                    }
                    continue
                }
                if (peekKind() == CppTokenKind.ASSIGN) {
                    // `= default;`, `= delete;`, `= 0;`
                    advanceToken()
                    if (!isAtEof()) {
                        qualifiers.add("= " + sliceCurrent())
                        advanceToken()
                    }
                    continue
                }
                advanceToken()
            }

            val body = if (peekKind() == CppTokenKind.LBRACE) {
                parseBlockStmt()
            } else {
                if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
                else reportError(peekRange(), "CPP_EXPECTED_SEMI_OR_BODY", "Expected ';' or '{' after function declaration")
                null
            }
            val endOffset = (body?.range?.end ?: previousEnd()).coerceAtLeast(declNameRange.end)
            finishCst(cstOpen, endOffset)
            addFoldingIfMultiline(start, endOffset, AstFoldingKind.FUNCTION)
            if (isExported) exports.add(AstExportRef(name = declName, range = TextRange.of(start, endOffset)))
            return CppAstNode.FunctionDecl(
                name = declName,
                nameRange = declNameRange,
                returnType = trailingReturn ?: retType,
                templateParams = templateParams,
                parameters = params,
                qualifiers = qualifiers,
                attributes = attributes,
                requiresClause = requiresClause,
                isConstructor = isConstructor,
                isDestructor = isDestructor,
                isOperator = isOperator,
                isExported = isExported,
                body = body,
                range = TextRange.of(start, endOffset)
            )
        }

        // Variable / statement
        var initText: String? = null
        if (peekKind() == CppTokenKind.ASSIGN) {
            advanceToken()
            val iStart = peekStart()
            var iEnd = iStart
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && k == CppTokenKind.SEMICOLON) break
                if (k == CppTokenKind.LPAREN || k == CppTokenKind.LBRACE || k == CppTokenKind.LBRACKET) depth++
                else if ((k == CppTokenKind.RPAREN || k == CppTokenKind.RBRACE || k == CppTokenKind.RBRACKET) && depth > 0) depth--
                iEnd = peekEnd()
                advanceToken()
            }
            initText = safeSlice(iStart, iEnd).trim()
        } else {
            while (!isAtEof() && peekKind() != CppTokenKind.SEMICOLON && peekKind() != CppTokenKind.LBRACE) {
                advanceToken()
            }
        }
        if (peekKind() == CppTokenKind.SEMICOLON) advanceToken()
        else if (peekKind() == CppTokenKind.LBRACE) parseBlockStmt()
        val endOffset = previousEnd().coerceAtLeast(start)
        return if (declName.isNotEmpty()) {
            val tText = safeSlice(start, declNameRange.start.coerceAtLeast(start)).trim()
            if (isExported) exports.add(AstExportRef(name = declName, range = TextRange.of(start, endOffset)))
            CppAstNode.VariableDecl(declName, declNameRange, tText, initText, isExported, TextRange.of(start, endOffset))
        } else {
            CppAstNode.Statement("stmt", safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
        }
    }

    private fun parseParameterList(): List<CppAstNode.Parameter> {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.PARAMETER_LIST, start)
        advanceToken() // '('
        val params = mutableListOf<CppAstNode.Parameter>()
        while (!isAtEof() && peekKind() != CppTokenKind.RPAREN) {
            val pStart = peekStart()
            if (peekKind() == CppTokenKind.ELLIPSIS) {
                val r = peekRange()
                advanceToken()
                params.add(CppAstNode.Parameter(null, null, "...", isVariadic = true, range = r))
                if (peekKind() == CppTokenKind.COMMA) advanceToken()
                continue
            }
            var pName: String? = null
            var pNameRange: TextRange? = null
            var defVal: String? = null
            var parenDepth = 0
            var angleDepth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (parenDepth == 0 && angleDepth == 0 && (k == CppTokenKind.COMMA || k == CppTokenKind.RPAREN)) break
                if (parenDepth == 0 && angleDepth == 0 && k == CppTokenKind.ASSIGN) {
                    advanceToken()
                    val dStart = peekStart()
                    var dEnd = dStart
                    var dParen = 0
                    while (!isAtEof()) {
                        val dk = peekKind()
                        if (dParen == 0 && (dk == CppTokenKind.COMMA || dk == CppTokenKind.RPAREN)) break
                        if (dk == CppTokenKind.LPAREN || dk == CppTokenKind.LBRACE) dParen++
                        else if ((dk == CppTokenKind.RPAREN || dk == CppTokenKind.RBRACE) && dParen > 0) dParen--
                        dEnd = peekEnd()
                        advanceToken()
                    }
                    defVal = safeSlice(dStart, dEnd).trim()
                    break
                }
                when (k) {
                    CppTokenKind.LPAREN, CppTokenKind.LBRACKET -> parenDepth++
                    CppTokenKind.RPAREN, CppTokenKind.RBRACKET -> if (parenDepth > 0) parenDepth--
                    CppTokenKind.LT -> if (parenDepth == 0) angleDepth++
                    CppTokenKind.GT -> if (parenDepth == 0 && angleDepth > 0) angleDepth--
                    CppTokenKind.RSHIFT -> if (parenDepth == 0 && angleDepth > 0) angleDepth = (angleDepth - 2).coerceAtLeast(0)
                    CppTokenKind.IDENTIFIER -> if (parenDepth == 0 && angleDepth == 0) {
                        pName = internCurrent()
                        pNameRange = peekRange()
                    }
                }
                advanceToken()
            }
            val pEnd = previousEnd().coerceAtLeast(pStart)
            val tEnd = (pNameRange?.start ?: pEnd).coerceAtLeast(pStart)
            val tText = safeSlice(pStart, tEnd).trim()
            if (tText.isNotEmpty() || pName != null) {
                params.add(CppAstNode.Parameter(pName, pNameRange, tText, defVal, isVariadic = false, range = TextRange.of(pStart, pEnd)))
            }
            if (peekKind() == CppTokenKind.COMMA) advanceToken()
        }
        if (peekKind() == CppTokenKind.RPAREN) advanceToken()
        else reportError(peekRange(), "CPP_UNCLOSED_PARAMS", "Expected ')' to close parameter list")
        finishCst(cstOpen, previousEnd().coerceAtLeast(start))
        return params
    }

    private fun parseBlockStmt(): CppAstNode.BlockStmt {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.BLOCK, start)
        advanceToken() // '{'
        val stmts = mutableListOf<CppAstNode>()
        while (!isAtEof() && peekKind() != CppTokenKind.RBRACE) {
            if (peekKind() == CppTokenKind.PREPROCESSOR_DIRECTIVE) {
                stmts.add(parsePreprocessorDirective())
            } else if (peekKind() == CppTokenKind.LBRACE) {
                stmts.add(parseBlockStmt())
            } else {
                stmts.add(parseSimpleStatement("stmt"))
            }
        }
        if (peekKind() == CppTokenKind.RBRACE) advanceToken()
        else reportError(peekRange(), "CPP_UNCLOSED_BLOCK", "Expected '}' to close block")
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return CppAstNode.BlockStmt(stmts, TextRange.of(start, endOffset))
    }

    private fun parseSimpleStatement(stmtKind: String): CppAstNode.Statement {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.STATEMENT, start)
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && k == CppTokenKind.SEMICOLON) {
                advanceToken()
                break
            }
            if (depth == 0 && k == CppTokenKind.RBRACE) break
            if (k == CppTokenKind.LBRACE) {
                // Handles lambda bodies or nested compound blocks inside statements
                parseBlockStmt()
                if (depth == 0 && peekKind() == CppTokenKind.SEMICOLON) {
                    advanceToken()
                    break
                }
                continue
            }
            if (k == CppTokenKind.LPAREN || k == CppTokenKind.LBRACKET) depth++
            else if ((k == CppTokenKind.RPAREN || k == CppTokenKind.RBRACKET) && depth > 0) depth--
            advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        return CppAstNode.Statement(stmtKind, safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
    }

    private fun parsePreprocessorDirective(): CppAstNode {
        val start = peekStart()
        val cstOpen = startCst(CppSyntaxKind.PREPROCESSOR, start)
        val dirRaw = sliceCurrent()
        val dirName = dirRaw.removePrefix("#").removePrefix("%:").trim()
        advanceRaw()

        if (dirName == "if" || dirName == "ifdef" || dirName == "ifndef") {
            if (ppIfTop < ppIfStack.size) ppIfStack[ppIfTop++] = start
        } else if (dirName == "endif" && ppIfTop > 0) {
            val openOff = ppIfStack[--ppIfTop]
            addFoldingIfMultiline(openOff, findLineEndOffset(), AstFoldingKind.REGION)
        }

        if (dirName == "define") {
            var name = "<macro>"
            var nameRange = TextRange.of(start, peekStartRaw())
            if (peekKindRaw() == CppTokenKind.IDENTIFIER || peekKindRaw() == CppTokenKind.KEYWORD) {
                name = internRaw()
                nameRange = peekRangeRaw()
                advanceRaw()
            }
            var params: MutableList<String>? = null
            var isFnLike = false
            if (peekKindRaw() == CppTokenKind.LPAREN && peekStartRaw() == nameRange.end) {
                isFnLike = true
                params = mutableListOf()
                advanceRaw()
                while (!isAtEof() && peekKindRaw() != CppTokenKind.NEWLINE && peekKindRaw() != CppTokenKind.RPAREN) {
                    if (peekKindRaw() == CppTokenKind.IDENTIFIER || peekKindRaw() == CppTokenKind.ELLIPSIS) params.add(sliceRaw())
                    advanceRaw()
                }
                if (peekKindRaw() == CppTokenKind.RPAREN) advanceRaw()
            }
            val bodyStart = peekStartRaw()
            var bodyEnd = bodyStart
            while (!isAtEof() && peekKindRaw() != CppTokenKind.NEWLINE) {
                bodyEnd = peekEndRaw()
                advanceRaw()
            }
            if (peekKindRaw() == CppTokenKind.NEWLINE) advanceRaw()
            val fullEnd = bodyEnd.coerceAtLeast(nameRange.end)
            finishCst(cstOpen, fullEnd)
            return CppAstNode.MacroDefinition(name, nameRange, params, isFnLike, safeSlice(bodyStart, bodyEnd).trim(), TextRange.of(start, fullEnd))
        }

        var headerPath: String? = null
        val bodyStart = peekStartRaw()
        var bodyEnd = bodyStart
        while (!isAtEof() && peekKindRaw() != CppTokenKind.NEWLINE) {
            if (peekKindRaw() == CppTokenKind.PREPROCESSOR_HEADER && headerPath == null) {
                headerPath = sliceRaw().trim('<', '>', '"')
            }
            bodyEnd = peekEndRaw()
            advanceRaw()
        }
        if (peekKindRaw() == CppTokenKind.NEWLINE) advanceRaw()
        val fullRange = TextRange.of(start, bodyEnd.coerceAtLeast(start + dirRaw.length))
        finishCst(cstOpen, fullRange.end)
        if ((dirName == "include" || dirName == "embed") && headerPath != null) {
            imports.add(AstImportRef(specifier = headerPath, range = fullRange))
        }
        return CppAstNode.PreprocessorDirective(dirName, headerPath, safeSlice(bodyStart, bodyEnd).trim(), fullRange)
    }

    private fun parseAttributes(): List<String> {
        val list = mutableListOf<String>()
        while (peekKind() == CppTokenKind.DOUBLE_LBRACKET) {
            val start = peekStart()
            val cstOpen = startCst(CppSyntaxKind.ATTRIBUTE, start)
            advanceToken()
            var depth = 1
            while (!isAtEof() && depth > 0) {
                if (peekKind() == CppTokenKind.DOUBLE_LBRACKET) depth++
                else if (peekKind() == CppTokenKind.DOUBLE_RBRACKET) {
                    depth--
                    if (depth == 0) {
                        val end = peekEnd()
                        advanceToken()
                        list.add(safeSlice(start, end))
                        finishCst(cstOpen, end)
                        break
                    }
                }
                advanceToken()
            }
            if (depth > 0) finishCst(cstOpen, previousEnd())
        }
        return list
    }

    private fun skipTemplateAngleList() {
        if (peekKind() != CppTokenKind.LT) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            when (k) {
                CppTokenKind.LT -> depth++
                CppTokenKind.GT -> {
                    depth--
                    advanceToken()
                    if (depth <= 0) return
                    continue
                }
                CppTokenKind.RSHIFT -> {
                    depth -= 2
                    advanceToken()
                    if (depth <= 0) return
                    continue
                }
                CppTokenKind.LPAREN -> skipBalancedParens()
                CppTokenKind.SEMICOLON -> return
            }
            advanceToken()
        }
    }

    private fun looksLikeTemplateArgList(): Boolean {
        if (peekKind() != CppTokenKind.LT) return false
        var look = 1
        var depth = 1
        var parenDepth = 0
        while (pos + look < tokens.size && look < 64) {
            val k = peekKind(look)
            when (k) {
                CppTokenKind.LPAREN -> parenDepth++
                CppTokenKind.RPAREN -> if (parenDepth > 0) parenDepth-- else return false
                CppTokenKind.LT -> if (parenDepth == 0) depth++
                CppTokenKind.GT -> if (parenDepth == 0) {
                    depth--
                    if (depth == 0) {
                        val after = peekKind(look + 1)
                        return after == CppTokenKind.SCOPE || after == CppTokenKind.LPAREN ||
                            after == CppTokenKind.LBRACE || after == CppTokenKind.IDENTIFIER ||
                            after == CppTokenKind.STAR || after == CppTokenKind.AMP ||
                            after == CppTokenKind.COLON || after == CppTokenKind.SEMICOLON ||
                            after == CppTokenKind.COMMA || after == CppTokenKind.GT
                    }
                }
                CppTokenKind.RSHIFT -> if (parenDepth == 0) {
                    depth -= 2
                    if (depth <= 0) return true
                }
                CppTokenKind.SEMICOLON -> return false
            }
            look++
        }
        return false
    }

    private fun skipRequiresConstraint() {
        advanceToken() // 'requires'
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CppTokenKind.LBRACE || k == CppTokenKind.SEMICOLON || kw("class") || kw("struct") || kw("concept") || kw("template")) {
                break
            }
            if (k == CppTokenKind.LPAREN) skipBalancedParens()
            else advanceToken()
        }
    }

    private fun skipBalancedParens() {
        if (peekKind() != CppTokenKind.LPAREN) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CppTokenKind.LPAREN) depth++
            else if (k == CppTokenKind.RPAREN) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun buildOutlineSymbols(nodes: List<CppAstNode>, inClass: Boolean = false): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is CppAstNode.ModuleDecl -> if (!node.isGlobalFragment) result.add(
                    AstOutlineSymbol(node.moduleName, if (node.isExported) "export module" else "module", AstOutlineSymbolKind.MODULE, node.range, node.nameRange)
                )
                is CppAstNode.NamespaceDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = if (node.isInline) "inline namespace" else "namespace",
                        kind = AstOutlineSymbolKind.NAMESPACE,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = buildOutlineSymbols(node.members, inClass = false)
                    )
                )
                is CppAstNode.ConceptDecl -> result.add(
                    AstOutlineSymbol(node.name, "concept", AstOutlineSymbolKind.INTERFACE, node.range, node.nameRange)
                )
                is CppAstNode.ClassDecl -> if (node.name != null && node.nameRange != null) {
                    val kind = if (node.classKey == "struct" || node.classKey == "union") AstOutlineSymbolKind.STRUCT else AstOutlineSymbolKind.CLASS
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = node.classKey,
                            kind = kind,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.members, inClass = true)
                        )
                    )
                }
                is CppAstNode.EnumDecl -> if (node.name != null && node.nameRange != null) {
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = node.underlyingType,
                            kind = AstOutlineSymbolKind.ENUM,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = node.members.map { m ->
                                AstOutlineSymbol(m.name, m.valueText, AstOutlineSymbolKind.ENUM_MEMBER, m.range, m.nameRange)
                            }
                        )
                    )
                }
                is CppAstNode.UsingAliasDecl -> if (!node.isNamespaceUsing) result.add(
                    AstOutlineSymbol(node.name, node.targetText, AstOutlineSymbolKind.TYPE_PARAMETER, node.range, node.nameRange)
                )
                is CppAstNode.FunctionDecl -> {
                    val kind = when {
                        node.isConstructor || node.isDestructor -> AstOutlineSymbolKind.CONSTRUCTOR
                        inClass -> AstOutlineSymbolKind.METHOD
                        else -> AstOutlineSymbolKind.FUNCTION
                    }
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = "(${node.parameters.joinToString(", ") { it.typeText }}) -> ${node.returnType}",
                            kind = kind,
                            range = node.range,
                            selectionRange = node.nameRange
                        )
                    )
                }
                is CppAstNode.VariableDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.typeText,
                        kind = if (inClass) AstOutlineSymbolKind.FIELD else AstOutlineSymbolKind.VARIABLE,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is CppAstNode.MacroDefinition -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = if (node.isFunctionLike) "(${node.parameters.orEmpty().joinToString(", ")})" else null,
                        kind = if (node.isFunctionLike) AstOutlineSymbolKind.FUNCTION else AstOutlineSymbolKind.CONSTANT,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                else -> Unit
            }
        }
        return result
    }

    private fun isModuleDeclStart(): Boolean {
        val k1 = peekKind(1)
        return k1 == CppTokenKind.IDENTIFIER || k1 == CppTokenKind.SEMICOLON
    }

    private fun isImportDeclStart(): Boolean {
        val k1 = peekKind(1)
        return k1 == CppTokenKind.IDENTIFIER || k1 == CppTokenKind.LT || k1 == CppTokenKind.STRING || k1 == CppTokenKind.COLON
    }

    private fun isClassOrStructDeclStart(): Boolean {
        var look = 1
        if (peekKind(look) == CppTokenKind.IDENTIFIER) look++
        if (peekKind(look) == CppTokenKind.LT) {
            var depth = 0
            while (pos + look < tokens.size) {
                val k = peekKind(look)
                if (k == CppTokenKind.LT) depth++
                else if (k == CppTokenKind.GT) { depth--; if (depth == 0) { look++; break } }
                else if (k == CppTokenKind.RSHIFT) { depth -= 2; if (depth <= 0) { look++; break } }
                else if (k == CppTokenKind.SEMICOLON) return false
                look++
            }
        }
        if (isKeywordAt(look, "final")) look++
        val next = peekKind(look)
        return next == CppTokenKind.LBRACE || next == CppTokenKind.COLON || next == CppTokenKind.SEMICOLON
    }

    private fun isEnumDeclStart(): Boolean {
        var look = 1
        if (isKeywordAt(look, "class") || isKeywordAt(look, "struct")) look++
        if (peekKind(look) == CppTokenKind.IDENTIFIER) look++
        val next = peekKind(look)
        return next == CppTokenKind.LBRACE || next == CppTokenKind.COLON || next == CppTokenKind.SEMICOLON
    }

    private fun collectBracketPairsAndCommentFolds() {
        var stack = IntArray(128)
        var kinds = IntArray(128)
        var stackTop = 0
        val count = totalTokens
        for (i in 0 until count) {
            val k = tokenKinds[i]
            when (k) {
                CppTokenKind.LPAREN, CppTokenKind.LBRACKET, CppTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                CppTokenKind.RPAREN, CppTokenKind.RBRACKET, CppTokenKind.RBRACE -> {
                    val expected = when (k) {
                        CppTokenKind.RPAREN -> CppTokenKind.LPAREN
                        CppTokenKind.RBRACKET -> CppTokenKind.LBRACKET
                        else -> CppTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expected) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val oc = when (expected) { CppTokenKind.LPAREN -> '('; CppTokenKind.LBRACKET -> '['; else -> '{' }
                        val cc = when (k) { CppTokenKind.RPAREN -> ')'; CppTokenKind.RBRACKET -> ']'; else -> '}' }
                        bracketPairs.add(
                            AstBracketPair(
                                TextRange.of(tokenStarts[openIdx], tokenEnds[openIdx]),
                                TextRange.of(tokenStarts[i], tokenEnds[i]),
                                oc,
                                cc
                            )
                        )
                    }
                }
                CppTokenKind.COMMENT, CppTokenKind.DOC_COMMENT -> {
                    addFoldingIfMultiline(tokenStarts[i], tokenEnds[i], AstFoldingKind.COMMENT)
                }
                else -> Unit
            }
        }
    }

    private fun addFoldingIfMultiline(startOffset: Int, endOffset: Int, kind: AstFoldingKind) {
        if (endOffset <= startOffset || endOffset > doc.length) return
        val sLine = doc.positionAt(startOffset).line
        val eLine = doc.positionAt(endOffset).line
        if (eLine > sLine) {
            foldingRanges.add(AstFoldingRange(TextRange.of(startOffset, endOffset), sLine, eLine, kind))
        }
    }

    private fun findLineEndOffset(): Int {
        var look = pos
        while (look < totalTokens && tokenKinds[look] != CppTokenKind.NEWLINE && tokenKinds[look] != CppTokenKind.EOF) {
            look++
        }
        return if (look > 0) tokenEnds[(look - 1).coerceAtLeast(0)] else doc.length
    }

    private fun skipTrivia() {
        while (pos < totalTokens) {
            val k = tokenKinds[pos]
            if (k == CppTokenKind.COMMENT || k == CppTokenKind.DOC_COMMENT || k == CppTokenKind.WHITESPACE || k == CppTokenKind.NEWLINE) {
                if (cst != null) {
                    cst.addLeaf(CppSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], k)
                }
                pos++
            } else {
                break
            }
        }
    }

    private fun advanceRaw() {
        if (pos >= totalTokens) return
        if (cst != null) {
            cst.addLeaf(CppSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
    }

    private fun advanceToken() {
        advanceRaw()
        skipTrivia()
    }

    private fun isAtEof(): Boolean = resolveNonTriviaIndex(0) >= totalTokens || peekKind() == CppTokenKind.EOF
    private fun peekKindRaw(): Int = if (pos < totalTokens) tokenKinds[pos] else CppTokenKind.EOF
    private fun peekStartRaw(): Int = if (pos < totalTokens) tokenStarts[pos] else doc.length
    private fun peekEndRaw(): Int = if (pos < totalTokens) tokenEnds[pos] else doc.length
    private fun peekRangeRaw(): TextRange = if (pos < totalTokens) TextRange.of(tokenStarts[pos], tokenEnds[pos]) else TextRange.of(doc.length, doc.length)
    private fun sliceRaw(): String = if (pos < totalTokens) text.substring(tokenStarts[pos], tokenEnds[pos]) else ""
    private fun internRaw(): String = if (pos < totalTokens) interner.intern(text, tokenStarts[pos], tokenEnds[pos]) else ""

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else CppTokenKind.EOF
    }

    private fun peekStart(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenStarts[idx] else doc.length
    }

    private fun peekEnd(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenEnds[idx] else doc.length
    }

    private fun peekRange(offset: Int = 0): TextRange {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) TextRange.of(tokenStarts[idx], tokenEnds[idx]) else TextRange.of(doc.length, doc.length)
    }

    private fun previousEnd(): Int {
        var i = (pos - 1).coerceAtMost(totalTokens - 1)
        while (i >= 0) {
            val k = tokenKinds[i]
            if (k != CppTokenKind.WHITESPACE && k != CppTokenKind.NEWLINE && k != CppTokenKind.EOF) {
                return tokenEnds[i]
            }
            i--
        }
        return 0
    }

    private fun resolveNonTriviaIndex(offset: Int): Int {
        var idx = pos
        var rem = offset
        while (idx < totalTokens) {
            val k = tokenKinds[idx]
            if (k == CppTokenKind.COMMENT || k == CppTokenKind.DOC_COMMENT || k == CppTokenKind.WHITESPACE || k == CppTokenKind.NEWLINE) {
                idx++
                continue
            }
            if (rem == 0) return idx
            rem--
            idx++
        }
        return totalTokens
    }

    private fun kw(keyword: String): Boolean = isKeywordAt(0, keyword)

    private fun isKeywordAt(offset: Int, keyword: String): Boolean {
        val idx = resolveNonTriviaIndex(offset)
        if (idx >= totalTokens) return false
        return KeywordMatcher.equalsRange(text, tokenStarts[idx], tokenEnds[idx], keyword)
    }

    private fun sliceCurrent(): String {
        val idx = resolveNonTriviaIndex(0)
        return if (idx < totalTokens) text.substring(tokenStarts[idx], tokenEnds[idx]) else ""
    }

    private fun internCurrent(): String {
        val idx = resolveNonTriviaIndex(0)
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

internal class CppIncrementalSession(
    initialDoc: SourceDocument,
    private val options: AstParseOptions
) : AstIncrementalSession {
    private var lineStates: Array<AstLineLexState> = computeStates(initialDoc)
    override var currentResult: AstParseResult = parseDoc(initialDoc)
        private set

    override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
        val oldDoc = currentResult.document
        val dirtyLine = (oldDoc.positionAt(edit.startOffset.coerceAtMost(oldDoc.length)).line - 1).coerceAtLeast(0)
        val updated = edit.applyTo(oldDoc.text)
        val newDoc = SourceDocument(oldDoc.path, updated)
        lineStates = recomputeStatesFrom(newDoc, dirtyLine, lineStates)
        currentResult = parseDoc(newDoc)
        return currentResult
    }

    override fun replaceDocument(text: String): AstParseResult {
        val newDoc = SourceDocument(currentResult.document.path, text)
        lineStates = computeStates(newDoc)
        currentResult = parseDoc(newDoc)
        return currentResult
    }

    private fun computeStates(doc: SourceDocument): Array<AstLineLexState> =
        recomputeStatesFrom(doc, 0, emptyArray())

    private fun recomputeStatesFrom(
        doc: SourceDocument,
        startLine: Int,
        prevStates: Array<AstLineLexState>
    ): Array<AstLineLexState> {
        val count = doc.lineCount.coerceAtLeast(1)
        val out = Array(count) { idx ->
            if (idx < startLine && idx < prevStates.size) prevStates[idx] else AstLineLexState(idx, 0L, 0)
        }
        var prev: AstLineLexState? = if (startLine > 0 && startLine - 1 < out.size) out[startLine - 1] else null
        val lineLexer = CppLexer(doc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            out[i] = res.endState
            prev = res.endState
        }
        return out
    }

    private fun parseDoc(doc: SourceDocument): AstParseResult {
        val lexer = CppLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CppParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }
}
