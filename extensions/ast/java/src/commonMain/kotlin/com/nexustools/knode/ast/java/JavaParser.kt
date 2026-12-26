package com.nexustools.knode.ast.java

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

internal class JavaParser(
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
        val topNodes = ArrayList<JavaAstNode>(((endTokenIdx - startTokenIdx) / 16).coerceAtLeast(8))

        collectLexDiagnosticsAndFolds(startTokenIdx, endTokenIdx)
        advancePastComments(endTokenIdx)

        while (tokenCursor < endTokenIdx) {
            checkBudget()
            val prevCursor = tokenCursor
            val node = parseTopLevelDecl(endTokenIdx, outlineSymbols)
            if (node != null) topNodes.add(node)
            if (tokenCursor == prevCursor) {
                reportError(currentRange(), "JAVA_UNEXPECTED_TOKEN", "Unexpected token '${sliceCurrent()}'")
                advanceToken(endTokenIdx)
            }
            advancePastComments(endTokenIdx)
        }

        while (bracketDepth > 0) {
            bracketDepth--
            val openRange = TextRange.of(bracketStarts[bracketDepth], bracketEnds[bracketDepth])
            reportError(openRange, "JAVA_UNCLOSED_DELIMITER", "Unclosed '${bracketChars[bracketDepth]}'")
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
            languageId = "java",
            document = doc,
            program = AstProgram(doc, "java", topNodes, TextRange.of(rootStartOffset, rootEndOffset)),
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
            if ((flags and JavaTokenKind.FLAG_UNTERMINATED) != 0) {
                val msg = if (kind == JavaTokenKind.COMMENT || kind == JavaTokenKind.DOC_COMMENT) {
                    "Unterminated block comment"
                } else {
                    "Unterminated string, text block, or character literal"
                }
                reportError(TextRange.of(starts[i], ends[i]), "JAVA_UNTERMINATED_LITERAL", msg)
            } else if (kind == JavaTokenKind.INVALID) {
                reportError(
                    TextRange.of(starts[i], ends[i]),
                    "JAVA_INVALID_TOKEN",
                    "Unexpected character '${text.substring(starts[i], ends[i])}'"
                )
            }
            if ((kind == JavaTokenKind.COMMENT || kind == JavaTokenKind.DOC_COMMENT) &&
                (flags and JavaTokenKind.FLAG_MULTILINE) != 0
            ) {
                foldingRanges.add(AstFoldingRange(TextRange.of(starts[i], ends[i]), 1, 1, AstFoldingKind.COMMENT, "/* ... */"))
            }
            i++
        }
    }

    private fun parseTopLevelDecl(
        limit: Int,
        targetOutline: MutableList<AstOutlineSymbol>?
    ): JavaAstNode? {
        if (options.collectComments && isCommentKind(currentKind())) {
            val isDoc = currentKind() == JavaTokenKind.DOC_COMMENT
            val r = currentRange()
            advanceToken(limit)
            return JavaAstNode.CommentNode(isDoc, r)
        }
        val start = currentStart()
        val annotations = parseAnnotations(limit)
        if (tokenCursor >= limit) return null

        if (currentKind() == JavaTokenKind.KW_PACKAGE) {
            advanceToken(limit)
            val fqStart = currentStart()
            val fqName = parseDottedName(limit)
            val selRange = TextRange.of(fqStart, previousEnd(fqStart))
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(start, previousEnd(start))
            targetOutline?.add(AstOutlineSymbol(fqName, "package", AstOutlineSymbolKind.PACKAGE, range, selRange))
            return JavaAstNode.PackageDecl(fqName, selRange, range)
        }

        if (currentKind() == JavaTokenKind.KW_IMPORT) {
            advanceToken(limit)
            var isStatic = false
            if (currentKind() == JavaTokenKind.KW_STATIC) {
                isStatic = true
                advanceToken(limit)
            }
            var fqName = parseDottedName(limit)
            var isWildcard = false
            if (currentKind() == JavaTokenKind.DOT && peekNonCommentKind(1, limit) == JavaTokenKind.STAR) {
                advanceToken(limit)
                advanceToken(limit)
                isWildcard = true
                fqName = "$fqName.*"
            }
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(start, previousEnd(start))
            if (fqName.isNotEmpty()) imports.add(AstImportRef(fqName, range, isWildcard = isWildcard))
            return JavaAstNode.ImportDecl(fqName, isStatic, isWildcard, range)
        }

        if (currentKind() == JavaTokenKind.KW_OPEN && peekNonCommentKind(1, limit) == JavaTokenKind.KW_MODULE) {
            advanceToken(limit)
            return parseModuleDecl(limit, isOpen = true, targetOutline, start)
        }
        if (currentKind() == JavaTokenKind.KW_MODULE) {
            return parseModuleDecl(limit, isOpen = false, targetOutline, start)
        }

        val modifiers = parseModifiers(limit)
        return when (currentKind()) {
            JavaTokenKind.KW_CLASS -> parseClassDecl(limit, modifiers, annotations, targetOutline, start)
            JavaTokenKind.AT -> {
                if (peekNonCommentKind(1, limit) == JavaTokenKind.KW_INTERFACE) {
                    advanceToken(limit)
                    parseInterfaceDecl(limit, isAnnotation = true, modifiers, annotations, targetOutline, start)
                } else {
                    advanceToken(limit)
                    null
                }
            }
            JavaTokenKind.KW_INTERFACE -> parseInterfaceDecl(limit, isAnnotation = false, modifiers, annotations, targetOutline, start)
            JavaTokenKind.KW_RECORD -> parseRecordDecl(limit, modifiers, annotations, targetOutline, start)
            JavaTokenKind.KW_ENUM -> parseEnumDecl(limit, modifiers, annotations, targetOutline, start)
            else -> {
                advanceToken(limit)
                null
            }
        }
    }

    private fun parseModuleDecl(
        limit: Int,
        isOpen: Boolean,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): JavaAstNode {
        advanceToken(limit) // module
        val nStart = currentStart()
        val name = parseDottedName(limit)
        val selRange = TextRange.of(nStart, previousEnd(nStart))
        val requiresList = ArrayList<String>()
        val exportsList = ArrayList<String>()
        val opensList = ArrayList<String>()
        val usesList = ArrayList<String>()
        val providesList = ArrayList<String>()

        if (currentKind() == JavaTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            while (tokenCursor < limit && currentKind() != JavaTokenKind.RBRACE) {
                val dStart = currentStart()
                when (currentKind()) {
                    JavaTokenKind.KW_REQUIRES -> {
                        advanceToken(limit)
                        if (currentKind() == JavaTokenKind.KW_TRANSITIVE || currentKind() == JavaTokenKind.KW_STATIC) advanceToken(limit)
                        val mod = parseDottedName(limit)
                        consumeOptionalSemicolon(limit)
                        if (mod.isNotEmpty()) {
                            requiresList.add(mod)
                            imports.add(AstImportRef(mod, TextRange.of(dStart, previousEnd(dStart))))
                        }
                    }
                    JavaTokenKind.KW_EXPORTS, JavaTokenKind.KW_OPENS -> {
                        val isExports = currentKind() == JavaTokenKind.KW_EXPORTS
                        advanceToken(limit)
                        val pkg = parseDottedName(limit)
                        if (currentKind() == JavaTokenKind.KW_TO) {
                            advanceToken(limit)
                            while (tokenCursor < limit && currentKind() != JavaTokenKind.SEMI) advanceToken(limit)
                        }
                        consumeOptionalSemicolon(limit)
                        if (pkg.isNotEmpty()) {
                            if (isExports) {
                                exportsList.add(pkg)
                                exports.add(AstExportRef(pkg, TextRange.of(dStart, previousEnd(dStart))))
                            } else {
                                opensList.add(pkg)
                            }
                        }
                    }
                    JavaTokenKind.KW_USES -> {
                        advanceToken(limit)
                        val svc = parseDottedName(limit)
                        consumeOptionalSemicolon(limit)
                        if (svc.isNotEmpty()) usesList.add(svc)
                    }
                    JavaTokenKind.KW_PROVIDES -> {
                        advanceToken(limit)
                        val svc = parseDottedName(limit)
                        if (currentKind() == JavaTokenKind.KW_WITH) {
                            advanceToken(limit)
                            while (tokenCursor < limit && currentKind() != JavaTokenKind.SEMI) advanceToken(limit)
                        }
                        consumeOptionalSemicolon(limit)
                        if (svc.isNotEmpty()) providesList.add(svc)
                    }
                    else -> advanceToken(limit)
                }
            }
            if (currentKind() == JavaTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.REGION, "module $name { ... }"))
        targetOutline?.add(AstOutlineSymbol(name, "module", AstOutlineSymbolKind.MODULE, range, selRange))
        return JavaAstNode.ModuleDecl(name, isOpen, requiresList, exportsList, opensList, usesList, providesList, selRange, range)
    }

    private fun parseClassDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): JavaAstNode {
        val nodeCst = cst?.startNode(CST_CLASS, declStart)
        advanceToken(limit) // class
        var name = "<anonymous>"
        var selRange = currentRange()
        if (currentKind() == JavaTokenKind.IDENT) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)
        var superClass: String? = null
        if (currentKind() == JavaTokenKind.KW_EXTENDS) {
            advanceToken(limit)
            superClass = parseTypeText(limit)
        }
        val implementsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_IMPLEMENTS)
        val permitsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_PERMITS)

        val members = ArrayList<JavaAstNode>()
        val memberOutlines = ArrayList<AstOutlineSymbol>()
        parseTypeBody(limit, name, members, memberOutlines)

        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.CLASS, "class $name { ... }"))
        if ("public" in modifiers) exports.add(AstExportRef(name, range))
        targetOutline?.add(AstOutlineSymbol(name, superClass?.let { "extends $it" } ?: "class", AstOutlineSymbolKind.CLASS, range, selRange, memberOutlines))
        nodeCst?.let { cst.finishNode(range.end) }
        return JavaAstNode.ClassDecl(name, selRange, typeParams, superClass, implementsList, permitsList, members, modifiers, annotations, range)
    }

    private fun parseInterfaceDecl(
        limit: Int,
        isAnnotation: Boolean,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): JavaAstNode {
        advanceToken(limit) // interface
        var name = "<anonymous>"
        var selRange = currentRange()
        if (currentKind() == JavaTokenKind.IDENT) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)
        val extendsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_EXTENDS)
        val permitsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_PERMITS)

        val members = ArrayList<JavaAstNode>()
        val memberOutlines = ArrayList<AstOutlineSymbol>()
        parseTypeBody(limit, name, members, memberOutlines)

        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.CLASS, "interface $name { ... }"))
        if ("public" in modifiers) exports.add(AstExportRef(name, range))
        targetOutline?.add(AstOutlineSymbol(name, if (isAnnotation) "@interface" else "interface", AstOutlineSymbolKind.INTERFACE, range, selRange, memberOutlines))
        return JavaAstNode.InterfaceDecl(name, selRange, isAnnotation, typeParams, extendsList, permitsList, members, modifiers, annotations, range)
    }

    private fun parseRecordDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): JavaAstNode {
        advanceToken(limit) // record
        var name = "<anonymous>"
        var selRange = currentRange()
        if (currentKind() == JavaTokenKind.IDENT) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val typeParams = parseTypeParameterList(limit)
        val components = parseParameterList(limit)
        val implementsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_IMPLEMENTS)

        val members = ArrayList<JavaAstNode>()
        val memberOutlines = ArrayList<AstOutlineSymbol>()
        parseTypeBody(limit, name, members, memberOutlines)

        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.CLASS, "record $name { ... }"))
        if ("public" in modifiers) exports.add(AstExportRef(name, range))
        targetOutline?.add(AstOutlineSymbol(name, "record", AstOutlineSymbolKind.STRUCT, range, selRange, memberOutlines))
        return JavaAstNode.RecordDecl(name, selRange, typeParams, components, implementsList, members, modifiers, annotations, range)
    }

    private fun parseEnumDecl(
        limit: Int,
        modifiers: List<String>,
        annotations: List<String>,
        targetOutline: MutableList<AstOutlineSymbol>?,
        declStart: Int
    ): JavaAstNode {
        advanceToken(limit) // enum
        var name = "<anonymous>"
        var selRange = currentRange()
        if (currentKind() == JavaTokenKind.IDENT) {
            name = internCurrent()
            selRange = currentRange()
            advanceToken(limit)
        }
        val implementsList = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_IMPLEMENTS)
        val constants = ArrayList<String>()
        val members = ArrayList<JavaAstNode>()
        val memberOutlines = ArrayList<AstOutlineSymbol>()

        if (currentKind() == JavaTokenKind.LBRACE) {
            pushOpenBracket(tokenCursor, '{')
            advanceToken(limit)
            // Parse enum constants before `;` or `}`
            while (tokenCursor < limit && currentKind() != JavaTokenKind.RBRACE && currentKind() != JavaTokenKind.SEMI) {
                parseAnnotations(limit)
                if (currentKind() == JavaTokenKind.IDENT) {
                    val cStart = currentStart()
                    val cName = internCurrent()
                    val cSel = currentRange()
                    constants.add(cName)
                    advanceToken(limit)
                    if (currentKind() == JavaTokenKind.LPAREN) skipBalancedGroup(limit, JavaTokenKind.LPAREN, JavaTokenKind.RPAREN)
                    if (currentKind() == JavaTokenKind.LBRACE) parseBlockStmt(limit)
                    memberOutlines.add(AstOutlineSymbol(cName, null, AstOutlineSymbolKind.ENUM_MEMBER, TextRange.of(cStart, previousEnd(cStart)), cSel))
                } else {
                    advanceToken(limit)
                }
                if (currentKind() == JavaTokenKind.COMMA) advanceToken(limit) else break
            }
            if (currentKind() == JavaTokenKind.SEMI) advanceToken(limit)
            while (tokenCursor < limit && currentKind() != JavaTokenKind.RBRACE) {
                val prev = tokenCursor
                parseTypeMember(limit, name, memberOutlines)?.let { members.add(it) }
                if (tokenCursor == prev) advanceToken(limit)
            }
            if (currentKind() == JavaTokenKind.RBRACE) {
                popCloseBracket(tokenCursor, '{', '}')
                advanceToken(limit)
            }
        }
        val range = TextRange.of(declStart, previousEnd(declStart))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.CLASS, "enum $name { ... }"))
        if ("public" in modifiers) exports.add(AstExportRef(name, range))
        targetOutline?.add(AstOutlineSymbol(name, "enum", AstOutlineSymbolKind.ENUM, range, selRange, memberOutlines))
        return JavaAstNode.EnumDecl(name, selRange, implementsList, constants, members, modifiers, annotations, range)
    }

    private fun parseTypeBody(
        limit: Int,
        enclosingName: String,
        members: MutableList<JavaAstNode>,
        memberOutlines: MutableList<AstOutlineSymbol>
    ) {
        if (currentKind() != JavaTokenKind.LBRACE) {
            reportError(currentRange(), "JAVA_EXPECTED_LBRACE", "Expected '{' for '$enclosingName' body", listOf("{"))
            return
        }
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() != JavaTokenKind.RBRACE) {
            val prev = tokenCursor
            if (currentKind() == JavaTokenKind.SEMI) {
                advanceToken(limit)
                continue
            }
            parseTypeMember(limit, enclosingName, memberOutlines)?.let { members.add(it) }
            if (tokenCursor == prev) advanceToken(limit)
        }
        if (currentKind() == JavaTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "JAVA_EXPECTED_RBRACE", "Expected '}' closing '$enclosingName'", listOf("}"))
        }
    }

    private fun parseTypeMember(
        limit: Int,
        enclosingName: String,
        memberOutlines: MutableList<AstOutlineSymbol>
    ): JavaAstNode? {
        val start = currentStart()
        val annotations = parseAnnotations(limit)
        if (currentKind() == JavaTokenKind.RBRACE) return null
        val modifiers = parseModifiers(limit)

        if (currentKind() == JavaTokenKind.LBRACE) {
            val block = parseBlockStmt(limit)
            return JavaAstNode.StatementNode(if ("static" in modifiers) "StaticInit" else "InstanceInit", listOf(block), TextRange.of(start, block.range.end))
        }

        // Nested types
        when (currentKind()) {
            JavaTokenKind.KW_CLASS -> return parseClassDecl(limit, modifiers, annotations, memberOutlines, start)
            JavaTokenKind.KW_INTERFACE -> return parseInterfaceDecl(limit, isAnnotation = false, modifiers, annotations, memberOutlines, start)
            JavaTokenKind.KW_RECORD -> return parseRecordDecl(limit, modifiers, annotations, memberOutlines, start)
            JavaTokenKind.KW_ENUM -> return parseEnumDecl(limit, modifiers, annotations, memberOutlines, start)
            JavaTokenKind.AT -> if (peekNonCommentKind(1, limit) == JavaTokenKind.KW_INTERFACE) {
                advanceToken(limit)
                return parseInterfaceDecl(limit, isAnnotation = true, modifiers, annotations, memberOutlines, start)
            }
        }

        // Compact record constructor `Point { ... }`
        if (currentKind() == JavaTokenKind.IDENT && sliceCurrent() == enclosingName && peekNonCommentKind(1, limit) == JavaTokenKind.LBRACE) {
            val selRange = currentRange()
            advanceToken(limit)
            val body = parseBlockStmt(limit)
            val range = TextRange.of(start, body.range.end)
            memberOutlines.add(AstOutlineSymbol(enclosingName, "compact", AstOutlineSymbolKind.CONSTRUCTOR, range, selRange))
            return JavaAstNode.ConstructorDecl(enclosingName, selRange, emptyList(), isCompact = true, body = body, modifiers = modifiers, annotations = annotations, range = range)
        }

        val typeParams = parseTypeParameterList(limit)

        // Regular constructor `Name(...) { ... }`
        if (currentKind() == JavaTokenKind.IDENT && sliceCurrent() == enclosingName && peekNonCommentKind(1, limit) == JavaTokenKind.LPAREN) {
            val selRange = currentRange()
            advanceToken(limit)
            val params = parseParameterList(limit)
            if (currentKind() == JavaTokenKind.KW_THROWS) {
                advanceToken(limit)
                while (tokenCursor < limit && currentKind() != JavaTokenKind.LBRACE && currentKind() != JavaTokenKind.SEMI) advanceToken(limit)
            }
            val body = if (currentKind() == JavaTokenKind.LBRACE) parseBlockStmt(limit) else {
                consumeOptionalSemicolon(limit)
                null
            }
            val range = TextRange.of(start, previousEnd(start))
            foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.FUNCTION, "$enclosingName(...)"))
            memberOutlines.add(AstOutlineSymbol(enclosingName, "(${params.size} params)", AstOutlineSymbolKind.CONSTRUCTOR, range, selRange))
            return JavaAstNode.ConstructorDecl(enclosingName, selRange, params, isCompact = false, body = body, modifiers = modifiers, annotations = annotations, range = range)
        }

        val typeText = parseTypeText(limit)
        if (typeText.isEmpty() || currentKind() != JavaTokenKind.IDENT) {
            advanceToken(limit)
            return null
        }

        val memberName = internCurrent()
        val selRange = currentRange()
        advanceToken(limit)

        if (currentKind() == JavaTokenKind.LPAREN) {
            val params = parseParameterList(limit)
            while (currentKind() == JavaTokenKind.LBRACKET) skipBalancedGroup(limit, JavaTokenKind.LBRACKET, JavaTokenKind.RBRACKET)
            val throwsTypes = parseTypeListAfterKeyword(limit, JavaTokenKind.KW_THROWS)
            if (currentKind() == JavaTokenKind.KW_DEFAULT) {
                advanceToken(limit)
                skipUntilSemicolon(limit)
                consumeOptionalSemicolon(limit)
                val range = TextRange.of(start, previousEnd(start))
                memberOutlines.add(AstOutlineSymbol(memberName, typeText, AstOutlineSymbolKind.METHOD, range, selRange))
                return JavaAstNode.MethodDecl(memberName, selRange, typeParams, params, typeText, throwsTypes, null, modifiers, annotations, range)
            }
            val body = if (currentKind() == JavaTokenKind.LBRACE) parseBlockStmt(limit) else {
                consumeOptionalSemicolon(limit)
                null
            }
            val range = TextRange.of(start, body?.range?.end ?: previousEnd(start))
            foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.FUNCTION, "$memberName(...)"))
            memberOutlines.add(AstOutlineSymbol(memberName, typeText, AstOutlineSymbolKind.METHOD, range, selRange))
            return JavaAstNode.MethodDecl(memberName, selRange, typeParams, params, typeText, throwsTypes, body, modifiers, annotations, range)
        } else {
            val names = ArrayList<String>()
            names.add(memberName)
            while (tokenCursor < limit) {
                if (currentKind() == JavaTokenKind.LBRACKET) skipBalancedGroup(limit, JavaTokenKind.LBRACKET, JavaTokenKind.RBRACKET)
                if (currentKind() == JavaTokenKind.ASSIGN) {
                    advanceToken(limit)
                    skipInitializerExpr(limit)
                }
                if (currentKind() == JavaTokenKind.COMMA) {
                    advanceToken(limit)
                    if (currentKind() == JavaTokenKind.IDENT) {
                        names.add(internCurrent())
                        advanceToken(limit)
                    }
                } else break
            }
            consumeOptionalSemicolon(limit)
            val range = TextRange.of(start, previousEnd(start))
            for (n in names) {
                memberOutlines.add(AstOutlineSymbol(n, typeText, AstOutlineSymbolKind.FIELD, range, selRange))
            }
            return JavaAstNode.FieldDecl(names, typeText, selRange, modifiers, annotations, range)
        }
    }

    private fun parseBlockStmt(limit: Int): JavaAstNode.BlockStmt {
        val start = currentStart()
        val stmts = ArrayList<JavaAstNode>()
        pushOpenBracket(tokenCursor, '{')
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() != JavaTokenKind.RBRACE) {
            val prev = tokenCursor
            when (currentKind()) {
                JavaTokenKind.LBRACE -> stmts.add(parseBlockStmt(limit))
                JavaTokenKind.SEMI -> advanceToken(limit)
                JavaTokenKind.KW_SWITCH -> stmts.add(parseSwitchNode(limit))
                JavaTokenKind.KW_IF, JavaTokenKind.KW_FOR, JavaTokenKind.KW_WHILE,
                JavaTokenKind.KW_TRY, JavaTokenKind.KW_RETURN, JavaTokenKind.KW_THROW,
                JavaTokenKind.KW_YIELD -> {
                    val sStart = currentStart()
                    val st = sliceCurrent()
                    advanceToken(limit)
                    if (currentKind() == JavaTokenKind.LPAREN) skipBalancedGroup(limit, JavaTokenKind.LPAREN, JavaTokenKind.RPAREN)
                    if (currentKind() == JavaTokenKind.LBRACE) {
                        stmts.add(JavaAstNode.StatementNode(st, listOf(parseBlockStmt(limit)), TextRange.of(sStart, previousEnd(sStart))))
                    } else {
                        skipUntilSemicolon(limit)
                        consumeOptionalSemicolon(limit)
                        stmts.add(JavaAstNode.StatementNode(st, range = TextRange.of(sStart, previousEnd(sStart))))
                    }
                }
                else -> {
                    val sStart = currentStart()
                    skipStatementOrExpr(limit)
                    stmts.add(JavaAstNode.StatementNode("Stmt", range = TextRange.of(sStart, previousEnd(sStart))))
                }
            }
            if (tokenCursor == prev) advanceToken(limit)
        }
        if (currentKind() == JavaTokenKind.RBRACE) {
            popCloseBracket(tokenCursor, '{', '}')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "JAVA_EXPECTED_RBRACE", "Expected '}' closing block", listOf("}"))
        }
        val range = TextRange.of(start, previousEnd(start))
        foldingRanges.add(AstFoldingRange(range, 1, 1, AstFoldingKind.BLOCK))
        return JavaAstNode.BlockStmt(stmts, range)
    }

    private fun parseSwitchNode(limit: Int): JavaAstNode {
        val start = currentStart()
        advanceToken(limit) // switch
        if (currentKind() == JavaTokenKind.LPAREN) skipBalancedGroup(limit, JavaTokenKind.LPAREN, JavaTokenKind.RPAREN)
        val body = if (currentKind() == JavaTokenKind.LBRACE) parseBlockStmt(limit) else null
        return JavaAstNode.StatementNode("Switch", listOfNotNull(body), TextRange.of(start, previousEnd(start)))
    }

    private fun skipStatementOrExpr(limit: Int) {
        var paren = 0
        var bracket = 0
        while (tokenCursor < limit) {
            val k = currentKind()
            if (paren == 0 && bracket == 0 && (k == JavaTokenKind.SEMI || k == JavaTokenKind.RBRACE)) {
                if (k == JavaTokenKind.SEMI) advanceToken(limit)
                break
            }
            when (k) {
                JavaTokenKind.LPAREN -> { pushOpenBracket(tokenCursor, '('); paren++; advanceToken(limit) }
                JavaTokenKind.RPAREN -> { popCloseBracket(tokenCursor, '(', ')'); if (paren > 0) paren--; advanceToken(limit) }
                JavaTokenKind.LBRACKET -> { pushOpenBracket(tokenCursor, '['); bracket++; advanceToken(limit) }
                JavaTokenKind.RBRACKET -> { popCloseBracket(tokenCursor, '[', ']'); if (bracket > 0) bracket--; advanceToken(limit) }
                JavaTokenKind.LBRACE -> parseBlockStmt(limit)
                else -> advanceToken(limit)
            }
        }
    }

    private fun skipInitializerExpr(limit: Int) {
        var paren = 0
        var bracket = 0
        while (tokenCursor < limit) {
            val k = currentKind()
            if (paren == 0 && bracket == 0 && (k == JavaTokenKind.COMMA || k == JavaTokenKind.SEMI || k == JavaTokenKind.RBRACE)) break
            when (k) {
                JavaTokenKind.LPAREN -> { pushOpenBracket(tokenCursor, '('); paren++; advanceToken(limit) }
                JavaTokenKind.RPAREN -> { popCloseBracket(tokenCursor, '(', ')'); if (paren > 0) paren--; advanceToken(limit) }
                JavaTokenKind.LBRACKET -> { pushOpenBracket(tokenCursor, '['); bracket++; advanceToken(limit) }
                JavaTokenKind.RBRACKET -> { popCloseBracket(tokenCursor, '[', ']'); if (bracket > 0) bracket--; advanceToken(limit) }
                JavaTokenKind.LBRACE -> skipBalancedGroup(limit, JavaTokenKind.LBRACE, JavaTokenKind.RBRACE)
                else -> advanceToken(limit)
            }
        }
    }

    private fun skipUntilSemicolon(limit: Int) {
        var paren = 0
        var bracket = 0
        while (tokenCursor < limit) {
            val k = currentKind()
            if (paren == 0 && bracket == 0 && (k == JavaTokenKind.SEMI || k == JavaTokenKind.RBRACE)) break
            when (k) {
                JavaTokenKind.LPAREN -> { pushOpenBracket(tokenCursor, '('); paren++; advanceToken(limit) }
                JavaTokenKind.RPAREN -> { popCloseBracket(tokenCursor, '(', ')'); if (paren > 0) paren--; advanceToken(limit) }
                JavaTokenKind.LBRACKET -> { pushOpenBracket(tokenCursor, '['); bracket++; advanceToken(limit) }
                JavaTokenKind.RBRACKET -> { popCloseBracket(tokenCursor, '[', ']'); if (bracket > 0) bracket--; advanceToken(limit) }
                JavaTokenKind.LBRACE -> parseBlockStmt(limit)
                else -> advanceToken(limit)
            }
        }
    }

    private fun parseParameterList(limit: Int): List<JavaAstNode.ParameterDecl> {
        val params = ArrayList<JavaAstNode.ParameterDecl>()
        if (currentKind() != JavaTokenKind.LPAREN) return params
        pushOpenBracket(tokenCursor, '(')
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() != JavaTokenKind.RPAREN) {
            val pStart = currentStart()
            parseAnnotations(limit)
            var isFinal = false
            if (currentKind() == JavaTokenKind.KW_FINAL) {
                isFinal = true
                advanceToken(limit)
            }
            val typeText = parseTypeText(limit)
            var isVarargs = false
            if (currentKind() == JavaTokenKind.ELLIPSIS) {
                isVarargs = true
                advanceToken(limit)
            }
            if (currentKind() == JavaTokenKind.IDENT) {
                val pName = internCurrent()
                val pSel = currentRange()
                advanceToken(limit)
                while (currentKind() == JavaTokenKind.LBRACKET) skipBalancedGroup(limit, JavaTokenKind.LBRACKET, JavaTokenKind.RBRACKET)
                params.add(JavaAstNode.ParameterDecl(pName, typeText, isVarargs, isFinal, pSel, TextRange.of(pStart, previousEnd(pStart))))
            } else {
                advanceToken(limit)
            }
            if (currentKind() == JavaTokenKind.COMMA) advanceToken(limit) else if (currentKind() != JavaTokenKind.RPAREN) break
        }
        if (currentKind() == JavaTokenKind.RPAREN) {
            popCloseBracket(tokenCursor, '(', ')')
            advanceToken(limit)
        } else {
            reportError(currentRange(), "JAVA_EXPECTED_RPAREN", "Expected ')' closing parameter list", listOf(")"))
        }
        return params
    }

    private fun parseTypeListAfterKeyword(limit: Int, kw: Int): List<String> {
        if (currentKind() != kw) return emptyList()
        advanceToken(limit)
        val list = ArrayList<String>()
        while (tokenCursor < limit && currentKind() != JavaTokenKind.LBRACE && currentKind() != JavaTokenKind.SEMI &&
            currentKind() != JavaTokenKind.KW_IMPLEMENTS && currentKind() != JavaTokenKind.KW_PERMITS
        ) {
            val t = parseTypeText(limit)
            if (t.isNotEmpty()) list.add(t)
            if (currentKind() == JavaTokenKind.COMMA) advanceToken(limit) else break
        }
        return list
    }

    private fun parseTypeText(limit: Int): String {
        val start = currentStart()
        var consumed = false
        if (isPrimitiveOrVar(currentKind())) {
            consumed = true
            advanceToken(limit)
        } else if (currentKind() == JavaTokenKind.IDENT) {
            consumed = true
            advanceToken(limit)
            if (currentKind() == JavaTokenKind.LT) parseTypeParameterList(limit)
            while (currentKind() == JavaTokenKind.DOT && peekNonCommentKind(1, limit) == JavaTokenKind.IDENT) {
                advanceToken(limit)
                advanceToken(limit)
                if (currentKind() == JavaTokenKind.LT) parseTypeParameterList(limit)
            }
        }
        if (!consumed) return ""
        while (currentKind() == JavaTokenKind.LBRACKET && peekNonCommentKind(1, limit) == JavaTokenKind.RBRACKET) {
            skipBalancedGroup(limit, JavaTokenKind.LBRACKET, JavaTokenKind.RBRACKET)
        }
        return interner.intern(text, start, previousEnd(start))
    }

    private fun parseTypeParameterList(limit: Int): List<String> {
        if (currentKind() != JavaTokenKind.LT) return emptyList()
        val list = ArrayList<String>()
        advanceToken(limit) // <
        var depth = 1
        var itemStart = currentStart()
        while (tokenCursor < limit && depth > 0) {
            val k = currentKind()
            if (k == JavaTokenKind.LT) depth++
            else if (k == JavaTokenKind.GT) {
                depth--
                if (depth == 0) {
                    val end = previousEnd(itemStart)
                    if (end > itemStart) list.add(interner.intern(text, itemStart, end))
                    advanceToken(limit)
                    break
                }
            } else if (k == JavaTokenKind.SHR && depth >= 2) {
                depth -= 2
                if (depth == 0) {
                    val end = previousEnd(itemStart)
                    if (end > itemStart) list.add(interner.intern(text, itemStart, end))
                    advanceToken(limit)
                    break
                }
            } else if (k == JavaTokenKind.COMMA && depth == 1) {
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

    private fun parseAnnotations(limit: Int): List<String> {
        if (currentKind() != JavaTokenKind.AT || peekNonCommentKind(1, limit) == JavaTokenKind.KW_INTERFACE) return emptyList()
        val list = ArrayList<String>()
        while (tokenCursor < limit && currentKind() == JavaTokenKind.AT && peekNonCommentKind(1, limit) != JavaTokenKind.KW_INTERFACE) {
            advanceToken(limit)
            val name = parseDottedName(limit)
            if (name.isNotEmpty()) list.add(name)
            if (currentKind() == JavaTokenKind.LPAREN) skipBalancedGroup(limit, JavaTokenKind.LPAREN, JavaTokenKind.RPAREN)
            advancePastComments(limit)
        }
        return list
    }

    private fun parseModifiers(limit: Int): List<String> {
        val mods = ArrayList<String>()
        while (tokenCursor < limit) {
            when (currentKind()) {
                JavaTokenKind.KW_PUBLIC, JavaTokenKind.KW_PROTECTED, JavaTokenKind.KW_PRIVATE,
                JavaTokenKind.KW_STATIC, JavaTokenKind.KW_FINAL, JavaTokenKind.KW_ABSTRACT,
                JavaTokenKind.KW_SEALED, JavaTokenKind.KW_NON_SEALED, JavaTokenKind.KW_NATIVE,
                JavaTokenKind.KW_SYNCHRONIZED, JavaTokenKind.KW_VOLATILE, JavaTokenKind.KW_TRANSIENT,
                JavaTokenKind.KW_STRICTFP, JavaTokenKind.KW_DEFAULT -> {
                    mods.add(sliceCurrent())
                    advanceToken(limit)
                }
                else -> break
            }
        }
        return mods
    }

    private fun parseDottedName(limit: Int): String {
        val start = currentStart()
        if (currentKind() != JavaTokenKind.IDENT) return ""
        var end = currentEnd()
        advanceToken(limit)
        while (tokenCursor < limit && currentKind() == JavaTokenKind.DOT && peekNonCommentKind(1, limit) == JavaTokenKind.IDENT) {
            advanceToken(limit)
            end = currentEnd()
            advanceToken(limit)
        }
        return interner.intern(text, start, end)
    }

    private fun skipBalancedGroup(limit: Int, openKind: Int, closeKind: Int) {
        if (currentKind() != openKind) return
        val openChar = when (openKind) {
            JavaTokenKind.LPAREN -> '('
            JavaTokenKind.LBRACKET -> '['
            else -> '{'
        }
        val closeChar = when (closeKind) {
            JavaTokenKind.RPAREN -> ')'
            JavaTokenKind.RBRACKET -> ']'
            else -> '}'
        }
        var depth = 0
        while (tokenCursor < limit) {
            val k = currentKind()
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
        if (tokenCursor < limit && currentKind() == JavaTokenKind.SEMI) advanceToken(limit)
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
        return JavaTokenKind.EOF
    }

    private fun currentKind(): Int = if (tokenCursor < totalTokens) tokenKinds[tokenCursor] else JavaTokenKind.EOF
    private fun currentStart(): Int = if (tokenCursor < totalTokens) tokenStarts[tokenCursor] else doc.length
    private fun currentEnd(): Int = if (tokenCursor < totalTokens) tokenEnds[tokenCursor] else doc.length
    private fun currentRange(): TextRange = if (tokenCursor < totalTokens) TextRange.of(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else TextRange.of(doc.length, doc.length)
    private fun previousEnd(fallback: Int): Int = if (tokenCursor > 0) tokenEnds[tokenCursor - 1].coerceAtLeast(fallback) else fallback
    private fun sliceCurrent(): String = if (tokenCursor < totalTokens) text.substring(tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""
    private fun internCurrent(): String =
        if (tokenCursor < totalTokens) interner.intern(text, tokenStarts[tokenCursor], tokenEnds[tokenCursor]) else ""
    private fun isCommentKind(kind: Int): Boolean = kind == JavaTokenKind.COMMENT || kind == JavaTokenKind.DOC_COMMENT
    private fun isPrimitiveOrVar(kind: Int): Boolean =
        kind in JavaTokenKind.KW_VOID..JavaTokenKind.KW_VAR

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
        const val CST_CLASS: Int = 2
    }
}
