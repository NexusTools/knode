package com.nexustools.knode.ast.csharp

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

internal class CSharpParser(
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
    private val regionStack = IntArray(64)
    private var regionTop = 0
    private val ppIfStack = IntArray(64)
    private var ppIfTop = 0
    private var cstDepth = 0
    private var pos = 0

    fun parseProgram(): AstParseResult {
        if (cst != null) {
            cst.startNode(CSharpSyntaxKind.COMPILATION_UNIT, 0)
            cstDepth++
        }

        collectBracketPairsAndCommentFolds()

        val decls = mutableListOf<CSharpAstNode>()
        val usingGroup = mutableListOf<TextRange>()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            val node = parseTopLevelOrMember(containerTypeName = null)
            decls.add(node)
            if (node is CSharpAstNode.UsingDirective) {
                usingGroup.add(node.range)
            } else if (usingGroup.size >= 2) {
                addFoldingIfMultiline(usingGroup.first().start, usingGroup.last().end, AstFoldingKind.IMPORTS)
                usingGroup.clear()
            } else {
                usingGroup.clear()
            }
        }
        if (usingGroup.size >= 2) {
            addFoldingIfMultiline(usingGroup.first().start, usingGroup.last().end, AstFoldingKind.IMPORTS)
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

        val program = AstProgram(doc, AstLanguageId.CSHARP, decls)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = buildOutlineSymbols(decls),
            imports = imports,
            exports = exports
        )
        return AstParseResult(
            languageId = AstLanguageId.CSHARP,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseTopLevelOrMember(containerTypeName: String?): CSharpAstNode {
        if (peekKind() == CSharpTokenKind.PREPROCESSOR_DIRECTIVE) {
            return parsePreprocessorDirective()
        }
        if (peekKind() == CSharpTokenKind.RBRACE) {
            val r = peekRange()
            reportError(r, "CS_UNEXPECTED_RBRACE", "Unexpected '}'")
            advanceToken()
            return CSharpAstNode.ErrorNode("Unexpected '}'", r)
        }

        val start = peekStart()
        val attributes = parseAttributes()
        if (isAtEof()) {
            return CSharpAstNode.ErrorNode("Dangling attribute", TextRange.of(start, doc.length))
        }

        if ((kw("global") && isKeywordAt(1, "using")) || kw("using")) {
            return parseUsingDirective()
        }

        val modifiers = parseModifiers()
        if (isAtEof()) {
            return CSharpAstNode.ErrorNode("Dangling modifier", TextRange.of(start, doc.length))
        }

        if (kw("namespace")) {
            return parseNamespaceDecl(start)
        }
        if (kw("enum")) {
            return parseEnumDecl(start, modifiers, attributes)
        }
        if (isTypeDeclStart()) {
            return parseTypeDecl(start, modifiers, attributes)
        }
        if (kw("delegate")) {
            return parseSimpleStatement("delegate", start)
        }
        if (containerTypeName != null) {
            return parseMemberDecl(start, modifiers, attributes, containerTypeName)
        }
        return parseMemberOrTopLevelStmt(start, modifiers, attributes)
    }

    private fun parsePreprocessorDirective(): CSharpAstNode.PreprocessorDirective {
        val start = peekStart()
        val cstOpen = startCst(CSharpSyntaxKind.PREPROCESSOR, start)
        val dirRaw = sliceCurrent()
        val dirName = dirRaw.removePrefix("#").trim()
        advanceRaw()

        val argStart = peekStartRaw()
        var argEnd = argStart
        while (!isAtEof() && peekKindRaw() != CSharpTokenKind.NEWLINE) {
            argEnd = peekEndRaw()
            advanceRaw()
        }
        if (peekKindRaw() == CSharpTokenKind.NEWLINE) advanceRaw()
        val fullEnd = argEnd.coerceAtLeast(start + dirRaw.length)
        finishCst(cstOpen, fullEnd)

        when (dirName) {
            "region" -> if (regionTop < regionStack.size) regionStack[regionTop++] = start
            "endregion" -> if (regionTop > 0) {
                val openOff = regionStack[--regionTop]
                addFoldingIfMultiline(openOff, fullEnd, AstFoldingKind.REGION)
            }
            "if" -> if (ppIfTop < ppIfStack.size) ppIfStack[ppIfTop++] = start
            "endif" -> if (ppIfTop > 0) {
                val openOff = ppIfStack[--ppIfTop]
                addFoldingIfMultiline(openOff, fullEnd, AstFoldingKind.REGION)
            }
        }
        return CSharpAstNode.PreprocessorDirective(dirName, safeSlice(argStart, argEnd).trim(), TextRange.of(start, fullEnd))
    }

    private fun parseAttributes(): List<String> {
        val attrs = mutableListOf<String>()
        while (peekKind() == CSharpTokenKind.LBRACKET) {
            val aStart = peekStart()
            val cstOpen = startCst(CSharpSyntaxKind.ATTRIBUTE_LIST, aStart)
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (k == CSharpTokenKind.LBRACKET) depth++
                else if (k == CSharpTokenKind.RBRACKET) {
                    depth--
                    advanceToken()
                    if (depth <= 0) break
                    continue
                }
                advanceToken()
            }
            val aEnd = previousEnd().coerceAtLeast(aStart)
            attrs.add(safeSlice(aStart, aEnd))
            finishCst(cstOpen, aEnd)
        }
        return attrs
    }

    private fun parseModifiers(): List<String> {
        val mods = mutableListOf<String>()
        while (!isAtEof()) {
            if (kw("public") || kw("private") || kw("protected") || kw("internal") ||
                kw("static") || kw("abstract") || kw("sealed") || kw("virtual") ||
                kw("override") || kw("readonly") || kw("const") || kw("volatile") ||
                kw("unsafe") || kw("extern") || kw("new") || kw("partial") ||
                kw("async") || kw("required") || kw("file") || kw("scoped") || kw("ref")
            ) {
                // `ref struct` -> stop before `struct` if `ref` is followed by `struct`? No, keep `ref` in modifiers; isTypeDeclStart checks `record`/`class`/`struct`/`interface`!
                mods.add(sliceCurrent())
                advanceToken()
            } else {
                break
            }
        }
        return mods
    }

    private fun parseUsingDirective(): CSharpAstNode.UsingDirective {
        val start = peekStart()
        val cstOpen = startCst(CSharpSyntaxKind.USING_DIRECTIVE, start)
        var isGlobal = false
        if (kw("global")) {
            isGlobal = true
            advanceToken()
        }
        advanceToken() // 'using'
        var isStatic = false
        if (kw("static")) {
            isStatic = true
            advanceToken()
        }
        var alias: String? = null
        if (peekKind() == CSharpTokenKind.IDENTIFIER && peekKind(1) == CSharpTokenKind.ASSIGN) {
            alias = internCurrent()
            advanceToken()
            advanceToken() // '='
        }
        val tStart = peekStart()
        var tEnd = tStart
        while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON) {
            tEnd = peekEnd()
            advanceToken()
        }
        val target = safeSlice(tStart, tEnd).trim()
        if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
        val fullRange = TextRange.of(start, previousEnd().coerceAtLeast(tEnd))
        finishCst(cstOpen, fullRange.end)
        if (target.isNotEmpty()) {
            imports.add(AstImportRef(specifier = target, range = fullRange, alias = alias))
        }
        return CSharpAstNode.UsingDirective(target, alias, isGlobal, isStatic, fullRange)
    }

    private fun parseNamespaceDecl(start: Int): CSharpAstNode.NamespaceDecl {
        val cstOpen = startCst(CSharpSyntaxKind.NAMESPACE_DECL, start)
        advanceToken() // 'namespace'
        val nameStart = peekStart()
        var nameEnd = nameStart
        while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON && peekKind() != CSharpTokenKind.LBRACE) {
            nameEnd = peekEnd()
            advanceToken()
        }
        val nsName = safeSlice(nameStart, nameEnd).trim().ifEmpty { "<anonymous>" }
        val nameRange = TextRange.of(nameStart, nameEnd.coerceAtLeast(nameStart))
        val members = mutableListOf<CSharpAstNode>()
        val isFileScoped = peekKind() == CSharpTokenKind.SEMICOLON
        if (isFileScoped) {
            advanceToken()
            while (!isAtEof()) {
                skipTrivia()
                if (isAtEof()) break
                members.add(parseTopLevelOrMember(containerTypeName = null))
            }
        } else if (peekKind() == CSharpTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.RBRACE) {
                members.add(parseTopLevelOrMember(containerTypeName = null))
            }
            if (peekKind() == CSharpTokenKind.RBRACE) advanceToken()
            else reportError(peekRange(), "CS_UNCLOSED_NAMESPACE", "Expected '}' to close namespace '$nsName'")
        } else {
            reportError(peekRange(), "CS_EXPECTED_NS_DELIM", "Expected ';' or '{' after namespace name")
        }
        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        if (!isFileScoped) addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return CSharpAstNode.NamespaceDecl(nsName, nameRange, isFileScoped, members, TextRange.of(start, endOffset))
    }

    private fun parseEnumDecl(
        start: Int,
        modifiers: List<String>,
        attributes: List<String>
    ): CSharpAstNode.EnumDecl {
        val cstOpen = startCst(CSharpSyntaxKind.ENUM_DECL, start)
        advanceToken() // 'enum'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == CSharpTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        var underlyingType: String? = null
        if (peekKind() == CSharpTokenKind.COLON) {
            advanceToken()
            val uStart = peekStart()
            var uEnd = uStart
            while (!isAtEof() && peekKind() != CSharpTokenKind.LBRACE) {
                uEnd = peekEnd()
                advanceToken()
            }
            underlyingType = safeSlice(uStart, uEnd).trim().ifEmpty { null }
        }
        val members = mutableListOf<CSharpAstNode.EnumMember>()
        if (peekKind() == CSharpTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.RBRACE) {
                if (peekKind() == CSharpTokenKind.LBRACKET) {
                    parseAttributes()
                    continue
                }
                if (peekKind() == CSharpTokenKind.IDENTIFIER) {
                    val mStart = peekStart()
                    val mName = internCurrent()
                    val mRange = peekRange()
                    advanceToken()
                    var valText: String? = null
                    if (peekKind() == CSharpTokenKind.ASSIGN) {
                        advanceToken()
                        val vStart = peekStart()
                        var vEnd = vStart
                        while (!isAtEof() && peekKind() != CSharpTokenKind.COMMA && peekKind() != CSharpTokenKind.RBRACE) {
                            vEnd = peekEnd()
                            advanceToken()
                        }
                        valText = safeSlice(vStart, vEnd).trim()
                    }
                    val mEnd = previousEnd().coerceAtLeast(mRange.end)
                    members.add(CSharpAstNode.EnumMember(mName, mRange, valText, TextRange.of(mStart, mEnd)))
                    if (peekKind() == CSharpTokenKind.COMMA) advanceToken()
                } else {
                    advanceToken()
                }
            }
            if (peekKind() == CSharpTokenKind.RBRACE) advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        if ("public" in modifiers) exports.add(AstExportRef(name, TextRange.of(start, endOffset)))
        return CSharpAstNode.EnumDecl(name, nameRange, modifiers, attributes, underlyingType, members, TextRange.of(start, endOffset))
    }

    private fun parseTypeDecl(
        start: Int,
        modifiers: List<String>,
        attributes: List<String>
    ): CSharpAstNode.TypeDecl {
        val cstOpen = startCst(CSharpSyntaxKind.TYPE_DECL, start)
        val kindBuilder = StringBuilder(sliceCurrent())
        advanceToken()
        if (kindBuilder.toString() == "record" && (kw("class") || kw("struct"))) {
            kindBuilder.append(' ').append(sliceCurrent())
            advanceToken()
        }
        val typeKind = kindBuilder.toString()

        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == CSharpTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        } else {
            reportError(peekRange(), "CS_EXPECTED_TYPE_NAME", "Expected type name after '$typeKind'")
        }

        val typeParams = if (peekKind() == CSharpTokenKind.LT) captureAngleList() else null
        val primaryCtorParams = if (peekKind() == CSharpTokenKind.LPAREN) parseParameterList() else emptyList()

        val baseTypes = mutableListOf<String>()
        if (peekKind() == CSharpTokenKind.COLON) {
            advanceToken()
            var bStart = peekStart()
            var bEnd = bStart
            var parenDepth = 0
            var angleDepth = 0
            while (!isAtEof() && peekKind() != CSharpTokenKind.LBRACE && peekKind() != CSharpTokenKind.SEMICOLON && !kw("where")) {
                val k = peekKind()
                when (k) {
                    CSharpTokenKind.LPAREN -> parenDepth++
                    CSharpTokenKind.RPAREN -> if (parenDepth > 0) parenDepth--
                    CSharpTokenKind.LT -> angleDepth++
                    CSharpTokenKind.GT -> if (angleDepth > 0) angleDepth--
                    CSharpTokenKind.RSHIFT -> if (angleDepth > 0) angleDepth = (angleDepth - 2).coerceAtLeast(0)
                    CSharpTokenKind.COMMA -> if (parenDepth == 0 && angleDepth == 0) {
                        val b = safeSlice(bStart, bEnd).trim()
                        if (b.isNotEmpty()) baseTypes.add(b)
                        advanceToken()
                        bStart = peekStart()
                        bEnd = bStart
                        continue
                    }
                }
                bEnd = peekEnd()
                advanceToken()
            }
            val last = safeSlice(bStart, bEnd).trim()
            if (last.isNotEmpty()) baseTypes.add(last)
        }

        // Skip generic type constraints `where T : class, allows ref struct`
        while (kw("where")) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.LBRACE && peekKind() != CSharpTokenKind.SEMICOLON && !kw("where")) {
                advanceToken()
            }
        }

        val members = mutableListOf<CSharpAstNode>()
        if (peekKind() == CSharpTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.RBRACE) {
                members.add(parseTopLevelOrMember(containerTypeName = name))
            }
            if (peekKind() == CSharpTokenKind.RBRACE) advanceToken()
            else reportError(peekRange(), "CS_UNCLOSED_TYPE", "Expected '}' to close type '$name'")
        } else if (peekKind() == CSharpTokenKind.SEMICOLON) {
            advanceToken()
        }

        val endOffset = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.CLASS)
        if ("public" in modifiers) exports.add(AstExportRef(name, TextRange.of(start, endOffset)))
        return CSharpAstNode.TypeDecl(
            name = name,
            nameRange = nameRange,
            typeKind = typeKind,
            modifiers = modifiers,
            attributes = attributes,
            typeParameters = typeParams,
            primaryConstructorParams = primaryCtorParams,
            baseTypes = baseTypes,
            members = members,
            range = TextRange.of(start, endOffset)
        )
    }

    private fun parseMemberDecl(
        start: Int,
        modifiers: List<String>,
        attributes: List<String>,
        containerTypeName: String
    ): CSharpAstNode {
        // Finalizer `~ClassName()`
        if (peekKind() == CSharpTokenKind.TILDE && peekKind(1) == CSharpTokenKind.IDENTIFIER) {
            val tStart = peekStart()
            advanceToken()
            val dName = "~" + sliceCurrent()
            val dRange = TextRange.of(tStart, peekEnd())
            advanceToken()
            val params = if (peekKind() == CSharpTokenKind.LPAREN) parseParameterList() else emptyList()
            val body = parseMethodBodyOrSemi()
            val endOff = (body?.range?.end ?: previousEnd()).coerceAtLeast(dRange.end)
            return CSharpAstNode.MethodDecl(dName, dRange, "", modifiers, attributes, null, params, isConstructor = true, isAsync = false, body = body, range = TextRange.of(start, endOff))
        }

        val headerStart = peekStart()
        var memberName = ""
        var memberRange = TextRange.of(headerStart, headerStart)
        var typeParams: String? = null

        while (!isAtEof()) {
            val k = peekKind()
            if (k == CSharpTokenKind.LPAREN || k == CSharpTokenKind.LBRACE ||
                k == CSharpTokenKind.LAMBDA_ARROW || k == CSharpTokenKind.ASSIGN ||
                k == CSharpTokenKind.SEMICOLON || k == CSharpTokenKind.RBRACE
            ) {
                break
            }
            if (k == CSharpTokenKind.LT && looksLikeAngleList()) {
                typeParams = captureAngleList()
                continue
            }
            if (k == CSharpTokenKind.LBRACKET) {
                // Indexer `this[int idx]` or array rank `int[]`
                if (memberName == "this") break
                skipBalancedBrackets()
                continue
            }
            if (k == CSharpTokenKind.IDENTIFIER || kw("this")) {
                memberName = internCurrent()
                memberRange = peekRange()
            }
            advanceToken()
        }

        // Indexer `this[...]`
        if (memberName == "this" && peekKind() == CSharpTokenKind.LBRACKET) {
            skipBalancedBrackets()
            val typeText = safeSlice(headerStart, memberRange.start.coerceAtLeast(headerStart)).trim()
            val accessors = parsePropertyAccessorsOrArrow()
            val endOff = previousEnd().coerceAtLeast(memberRange.end)
            return CSharpAstNode.PropertyDecl("this[]", memberRange, typeText, modifiers, attributes, accessors, isExpressionBodied = false, range = TextRange.of(start, endOff))
        }

        // Method or Constructor
        if (peekKind() == CSharpTokenKind.LPAREN && memberName.isNotEmpty()) {
            val cstOpen = startCst(CSharpSyntaxKind.METHOD_DECL, start)
            val isCtor = memberName == containerTypeName
            val retType = if (isCtor) "" else safeSlice(headerStart, memberRange.start.coerceAtLeast(headerStart)).trim()
            val params = parseParameterList()
            while (kw("where")) {
                advanceToken()
                while (!isAtEof() && peekKind() != CSharpTokenKind.LBRACE && peekKind() != CSharpTokenKind.SEMICOLON && !kw("where")) advanceToken()
            }
            if (peekKind() == CSharpTokenKind.COLON && isCtor) {
                // `: base(...)` or `: this(...)`
                while (!isAtEof() && peekKind() != CSharpTokenKind.LBRACE && peekKind() != CSharpTokenKind.SEMICOLON) advanceToken()
            }
            val body = parseMethodBodyOrSemi()
            val endOff = (body?.range?.end ?: previousEnd()).coerceAtLeast(memberRange.end)
            finishCst(cstOpen, endOff)
            addFoldingIfMultiline(start, endOff, AstFoldingKind.FUNCTION)
            return CSharpAstNode.MethodDecl(
                name = memberName,
                nameRange = memberRange,
                returnType = retType,
                modifiers = modifiers,
                attributes = attributes,
                typeParameters = typeParams,
                parameters = params,
                isConstructor = isCtor,
                isAsync = "async" in modifiers,
                body = body,
                range = TextRange.of(start, endOff)
            )
        }

        // Property `{ get; init; set; }` or `=> expr;`
        if ((peekKind() == CSharpTokenKind.LBRACE || peekKind() == CSharpTokenKind.LAMBDA_ARROW) && memberName.isNotEmpty()) {
            val cstOpen = startCst(CSharpSyntaxKind.PROPERTY_DECL, start)
            val isExprBodied = peekKind() == CSharpTokenKind.LAMBDA_ARROW
            val typeText = safeSlice(headerStart, memberRange.start.coerceAtLeast(headerStart)).trim()
            val accessors = parsePropertyAccessorsOrArrow()
            val endOff = previousEnd().coerceAtLeast(memberRange.end)
            finishCst(cstOpen, endOff)
            addFoldingIfMultiline(start, endOff, AstFoldingKind.FUNCTION)
            return CSharpAstNode.PropertyDecl(memberName, memberRange, typeText, modifiers, attributes, accessors, isExprBodied, TextRange.of(start, endOff))
        }

        // Field / constant / statement
        while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON && peekKind() != CSharpTokenKind.RBRACE) {
            if (peekKind() == CSharpTokenKind.LBRACE) parseBlockStmt() else advanceToken()
        }
        if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
        val endOff = previousEnd().coerceAtLeast(start)
        return if (memberName.isNotEmpty()) {
            val typeText = safeSlice(headerStart, memberRange.start.coerceAtLeast(headerStart)).trim()
            CSharpAstNode.FieldDecl(memberName, memberRange, typeText, modifiers, attributes, "const" in modifiers, TextRange.of(start, endOff))
        } else {
            CSharpAstNode.Statement("member", safeSlice(start, endOff).trim(), TextRange.of(start, endOff))
        }
    }

    private fun parseMemberOrTopLevelStmt(
        start: Int,
        modifiers: List<String>,
        attributes: List<String>
    ): CSharpAstNode {
        // Top-level statement or local function
        return parseSimpleStatement("top_level", start)
    }

    private fun parsePropertyAccessorsOrArrow(): List<String> {
        val accessors = mutableListOf<String>()
        if (peekKind() == CSharpTokenKind.LAMBDA_ARROW) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON) {
                if (peekKind() == CSharpTokenKind.LBRACE) parseBlockStmt() else advanceToken()
            }
            if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
            return listOf("get")
        }
        if (peekKind() == CSharpTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.RBRACE) {
                if (kw("get") || kw("set") || kw("init") || kw("add") || kw("remove")) {
                    accessors.add(sliceCurrent())
                    advanceToken()
                    if (peekKind() == CSharpTokenKind.LBRACE) parseBlockStmt()
                    else if (peekKind() == CSharpTokenKind.LAMBDA_ARROW) {
                        while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON && peekKind() != CSharpTokenKind.RBRACE) advanceToken()
                        if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
                    } else if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
                } else {
                    advanceToken()
                }
            }
            if (peekKind() == CSharpTokenKind.RBRACE) advanceToken()
            // Optional property initializer `= value;`
            if (peekKind() == CSharpTokenKind.ASSIGN) {
                while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON) advanceToken()
                if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
            }
        }
        return accessors
    }

    private fun parseMethodBodyOrSemi(): CSharpAstNode.BlockStmt? {
        if (peekKind() == CSharpTokenKind.LBRACE) {
            return parseBlockStmt()
        }
        if (peekKind() == CSharpTokenKind.LAMBDA_ARROW) {
            val bStart = peekStart()
            advanceToken()
            while (!isAtEof() && peekKind() != CSharpTokenKind.SEMICOLON) {
                if (peekKind() == CSharpTokenKind.LBRACE) parseBlockStmt() else advanceToken()
            }
            if (peekKind() == CSharpTokenKind.SEMICOLON) advanceToken()
            return CSharpAstNode.BlockStmt(emptyList(), TextRange.of(bStart, previousEnd().coerceAtLeast(bStart)))
        }
        if (peekKind() == CSharpTokenKind.SEMICOLON) {
            advanceToken()
        } else {
            reportError(peekRange(), "CS_EXPECTED_BODY", "Expected method body or ';'")
        }
        return null
    }

    private fun parseParameterList(): List<CSharpAstNode.Parameter> {
        val start = peekStart()
        val cstOpen = startCst(CSharpSyntaxKind.PARAMETER_LIST, start)
        advanceToken() // '('
        val params = mutableListOf<CSharpAstNode.Parameter>()
        while (!isAtEof() && peekKind() != CSharpTokenKind.RPAREN) {
            val pStart = peekStart()
            if (peekKind() == CSharpTokenKind.LBRACKET) parseAttributes()
            val pMods = mutableListOf<String>()
            while (kw("ref") || kw("out") || kw("in") || kw("params") || kw("this") || kw("scoped")) {
                pMods.add(sliceCurrent())
                advanceToken()
            }
            var pName = ""
            var pNameRange = TextRange.of(peekStart(), peekStart())
            var defVal: String? = null
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && (k == CSharpTokenKind.COMMA || k == CSharpTokenKind.RPAREN)) break
                if (depth == 0 && k == CSharpTokenKind.ASSIGN) {
                    advanceToken()
                    val dStart = peekStart()
                    var dEnd = dStart
                    var dParen = 0
                    while (!isAtEof()) {
                        val dk = peekKind()
                        if (dParen == 0 && (dk == CSharpTokenKind.COMMA || dk == CSharpTokenKind.RPAREN)) break
                        if (dk == CSharpTokenKind.LPAREN || dk == CSharpTokenKind.LBRACKET || dk == CSharpTokenKind.LBRACE) dParen++
                        else if ((dk == CSharpTokenKind.RPAREN || dk == CSharpTokenKind.RBRACKET || dk == CSharpTokenKind.RBRACE) && dParen > 0) dParen--
                        dEnd = peekEnd()
                        advanceToken()
                    }
                    defVal = safeSlice(dStart, dEnd).trim()
                    break
                }
                if (k == CSharpTokenKind.LPAREN || k == CSharpTokenKind.LBRACKET || k == CSharpTokenKind.LT) depth++
                else if ((k == CSharpTokenKind.RPAREN || k == CSharpTokenKind.RBRACKET || k == CSharpTokenKind.GT) && depth > 0) depth--
                else if (depth == 0 && k == CSharpTokenKind.IDENTIFIER) {
                    pName = internCurrent()
                    pNameRange = peekRange()
                }
                advanceToken()
            }
            val pEnd = previousEnd().coerceAtLeast(pStart)
            if (pName.isNotEmpty()) {
                val typeText = safeSlice(pStart, pNameRange.start.coerceAtLeast(pStart)).trim()
                params.add(CSharpAstNode.Parameter(pName, pNameRange, typeText, pMods, defVal, TextRange.of(pStart, pEnd)))
            }
            if (peekKind() == CSharpTokenKind.COMMA) advanceToken()
        }
        if (peekKind() == CSharpTokenKind.RPAREN) advanceToken()
        else reportError(peekRange(), "CS_UNCLOSED_PARAMS", "Expected ')' to close parameter list")
        finishCst(cstOpen, previousEnd().coerceAtLeast(start))
        return params
    }

    private fun parseBlockStmt(): CSharpAstNode.BlockStmt {
        val start = peekStart()
        val cstOpen = startCst(CSharpSyntaxKind.BLOCK, start)
        advanceToken() // '{'
        val stmts = mutableListOf<CSharpAstNode>()
        while (!isAtEof() && peekKind() != CSharpTokenKind.RBRACE) {
            stmts.add(parseSimpleStatement("stmt", peekStart()))
        }
        if (peekKind() == CSharpTokenKind.RBRACE) advanceToken()
        else reportError(peekRange(), "CS_UNCLOSED_BLOCK", "Expected '}' to close block")
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        addFoldingIfMultiline(start, endOffset, AstFoldingKind.BLOCK)
        return CSharpAstNode.BlockStmt(stmts, TextRange.of(start, endOffset))
    }

    private fun parseSimpleStatement(stmtKind: String, overrideStart: Int? = null): CSharpAstNode.Statement {
        val start = overrideStart ?: peekStart()
        val cstOpen = startCst(CSharpSyntaxKind.STATEMENT, start)
        if (peekKind() == CSharpTokenKind.LBRACE) {
            val blk = parseBlockStmt()
            finishCst(cstOpen, blk.range.end)
            return CSharpAstNode.Statement("block", safeSlice(start, blk.range.end), blk.range)
        }
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && k == CSharpTokenKind.SEMICOLON) {
                advanceToken()
                break
            }
            if (depth == 0 && k == CSharpTokenKind.RBRACE) break
            if (k == CSharpTokenKind.LBRACE) {
                parseBlockStmt()
                if (depth == 0 && peekKind() == CSharpTokenKind.SEMICOLON) {
                    advanceToken()
                    break
                }
                if (depth == 0 && !kw("else") && !kw("catch") && !kw("finally") && !kw("while")) {
                    break
                }
                continue
            }
            if (k == CSharpTokenKind.LPAREN || k == CSharpTokenKind.LBRACKET) depth++
            else if ((k == CSharpTokenKind.RPAREN || k == CSharpTokenKind.RBRACKET) && depth > 0) depth--
            advanceToken()
        }
        val endOffset = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOffset)
        return CSharpAstNode.Statement(stmtKind, safeSlice(start, endOffset).trim(), TextRange.of(start, endOffset))
    }

    private fun isTypeDeclStart(): Boolean {
        if (kw("class") || kw("struct") || kw("interface")) return true
        if (kw("record")) return true
        return false
    }

    private fun captureAngleList(): String {
        val start = peekStart()
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            when (k) {
                CSharpTokenKind.LT -> depth++
                CSharpTokenKind.GT -> { depth--; advanceToken(); if (depth <= 0) break; continue }
                CSharpTokenKind.RSHIFT -> { depth -= 2; advanceToken(); if (depth <= 0) break; continue }
                CSharpTokenKind.SEMICOLON -> break
            }
            advanceToken()
        }
        return safeSlice(start, previousEnd().coerceAtLeast(start))
    }

    private fun looksLikeAngleList(): Boolean {
        if (peekKind() != CSharpTokenKind.LT) return false
        var look = 1
        var depth = 1
        while (pos + look < tokens.size && look < 48) {
            when (peekKind(look)) {
                CSharpTokenKind.LT -> depth++
                CSharpTokenKind.GT -> {
                    depth--
                    if (depth == 0) {
                        val after = peekKind(look + 1)
                        return after == CSharpTokenKind.LPAREN || after == CSharpTokenKind.LBRACE ||
                            after == CSharpTokenKind.IDENTIFIER || after == CSharpTokenKind.COLON ||
                            after == CSharpTokenKind.DOT || after == CSharpTokenKind.QUESTION ||
                            after == CSharpTokenKind.LBRACKET || after == CSharpTokenKind.SEMICOLON
                    }
                }
                CSharpTokenKind.RSHIFT -> {
                    depth -= 2
                    if (depth <= 0) return true
                }
                CSharpTokenKind.SEMICOLON, CSharpTokenKind.LBRACE -> return false
            }
            look++
        }
        return false
    }

    private fun skipBalancedBrackets() {
        if (peekKind() != CSharpTokenKind.LBRACKET) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == CSharpTokenKind.LBRACKET) depth++
            else if (k == CSharpTokenKind.RBRACKET) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun buildOutlineSymbols(nodes: List<CSharpAstNode>): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is CSharpAstNode.NamespaceDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = if (node.isFileScoped) "file-scoped" else "namespace",
                        kind = AstOutlineSymbolKind.NAMESPACE,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = buildOutlineSymbols(node.members)
                    )
                )
                is CSharpAstNode.TypeDecl -> {
                    val kind = when {
                        node.typeKind == "interface" -> AstOutlineSymbolKind.INTERFACE
                        node.typeKind == "struct" || node.typeKind == "record struct" -> AstOutlineSymbolKind.STRUCT
                        else -> AstOutlineSymbolKind.CLASS
                    }
                    result.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = node.typeKind,
                            kind = kind,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = buildOutlineSymbols(node.members)
                        )
                    )
                }
                is CSharpAstNode.EnumDecl -> result.add(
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
                is CSharpAstNode.PropertyDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = "${node.typeText} { ${node.accessors.joinToString("; ")} }",
                        kind = AstOutlineSymbolKind.PROPERTY,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is CSharpAstNode.MethodDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = "(${node.parameters.joinToString(", ") { it.typeText }}) -> ${node.returnType}",
                        kind = if (node.isConstructor) AstOutlineSymbolKind.CONSTRUCTOR else AstOutlineSymbolKind.METHOD,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is CSharpAstNode.FieldDecl -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.typeText,
                        kind = if (node.isConstant) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.FIELD,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                else -> Unit
            }
        }
        return result
    }

    private fun collectBracketPairsAndCommentFolds() {
        var stack = IntArray(128)
        var kinds = IntArray(128)
        var stackTop = 0
        for (i in 0 until totalTokens) {
            val k = tokenKinds[i]
            when (k) {
                CSharpTokenKind.LPAREN, CSharpTokenKind.LBRACKET, CSharpTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                CSharpTokenKind.RPAREN, CSharpTokenKind.RBRACKET, CSharpTokenKind.RBRACE -> {
                    val expected = when (k) {
                        CSharpTokenKind.RPAREN -> CSharpTokenKind.LPAREN
                        CSharpTokenKind.RBRACKET -> CSharpTokenKind.LBRACKET
                        else -> CSharpTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expected) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val oc = when (expected) { CSharpTokenKind.LPAREN -> '('; CSharpTokenKind.LBRACKET -> '['; else -> '{' }
                        val cc = when (k) { CSharpTokenKind.RPAREN -> ')'; CSharpTokenKind.RBRACKET -> ']'; else -> '}' }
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
                CSharpTokenKind.COMMENT, CSharpTokenKind.DOC_COMMENT -> {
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

    private fun skipTrivia() {
        while (pos < totalTokens) {
            val k = tokenKinds[pos]
            if (k == CSharpTokenKind.COMMENT || k == CSharpTokenKind.DOC_COMMENT || k == CSharpTokenKind.WHITESPACE || k == CSharpTokenKind.NEWLINE) {
                if (cst != null) {
                    cst.addLeaf(CSharpSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], k)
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
            cst.addLeaf(CSharpSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
    }

    private fun advanceToken() {
        advanceRaw()
        skipTrivia()
    }

    private fun isAtEof(): Boolean = resolveNonTriviaIndex(0) >= totalTokens || peekKind() == CSharpTokenKind.EOF
    private fun peekKindRaw(): Int = if (pos < totalTokens) tokenKinds[pos] else CSharpTokenKind.EOF
    private fun peekStartRaw(): Int = if (pos < totalTokens) tokenStarts[pos] else doc.length
    private fun peekEndRaw(): Int = if (pos < totalTokens) tokenEnds[pos] else doc.length

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else CSharpTokenKind.EOF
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
            if (k != CSharpTokenKind.WHITESPACE && k != CSharpTokenKind.NEWLINE && k != CSharpTokenKind.EOF) {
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
            if (k == CSharpTokenKind.COMMENT || k == CSharpTokenKind.DOC_COMMENT || k == CSharpTokenKind.WHITESPACE || k == CSharpTokenKind.NEWLINE) {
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

internal class CSharpIncrementalSession(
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
        val lineLexer = CSharpLexer(doc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            out[i] = res.endState
            prev = res.endState
        }
        return out
    }

    private fun parseDoc(doc: SourceDocument): AstParseResult {
        val lexer = CSharpLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CSharpParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }
}
