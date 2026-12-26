package com.nexustools.knode.ast.rust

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

internal class RustParser(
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
            cst.startNode(RustSyntaxKind.SOURCE_FILE, 0)
            cstDepth++
        }

        collectBracketPairsAndCommentFolds()

        val items = mutableListOf<RustAstNode>()
        val useGroup = mutableListOf<TextRange>()

        while (!isAtEof()) {
            skipTrivia()
            if (isAtEof()) break
            val item = parseItem(inImplOrTrait = false)
            items.add(item)
            if (item is RustAstNode.UseItem) {
                useGroup.add(item.range)
            } else if (useGroup.size >= 2) {
                addFoldingIfMultiline(useGroup.first().start, useGroup.last().end, AstFoldingKind.IMPORTS)
                useGroup.clear()
            } else {
                useGroup.clear()
            }
        }
        if (useGroup.size >= 2) {
            addFoldingIfMultiline(useGroup.first().start, useGroup.last().end, AstFoldingKind.IMPORTS)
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

        val program = AstProgram(doc, AstLanguageId.RUST, items)
        val structural = AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = buildOutlineSymbols(items),
            imports = imports,
            exports = exports
        )
        return AstParseResult(
            languageId = AstLanguageId.RUST,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = cst?.build(),
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseItem(inImplOrTrait: Boolean): RustAstNode {
        if (peekKind() == RustTokenKind.RBRACE) {
            val r = peekRange()
            reportError(r, "RS_UNEXPECTED_RBRACE", "Unexpected '}'")
            advanceToken()
            return RustAstNode.ErrorNode("Unexpected '}'", r)
        }
        val start = peekStart()
        val attributes = parseAttributes()
        if (isAtEof()) {
            return if (attributes.isNotEmpty()) attributes.last() else RustAstNode.ErrorNode("EOF", TextRange.of(start, doc.length))
        }
        if (peekKind() == RustTokenKind.RBRACE) {
            return attributes.lastOrNull() ?: RustAstNode.ErrorNode("Unexpected '}'", peekRange())
        }

        val visibility = parseVisibility()
        if (isAtEof()) {
            return RustAstNode.ErrorNode("Expected item after visibility", TextRange.of(start, doc.length))
        }

        return when {
            kw("mod") -> parseModItem(start, visibility, attributes)
            kw("use") -> parseUseItem(start, visibility, attributes)
            kw("struct") -> parseStructItem(start, visibility, attributes)
            kw("enum") -> parseEnumItem(start, visibility, attributes)
            kw("trait") || (kw("unsafe") && isKeywordAt(1, "trait")) -> parseTraitItem(start, visibility, attributes)
            kw("impl") || (kw("unsafe") && isKeywordAt(1, "impl")) -> parseImplItem(start)
            kw("const") && !isFnStartAfterQualifiers() -> parseConstOrStaticItem(start, visibility, isStatic = false)
            kw("static") -> parseConstOrStaticItem(start, visibility, isStatic = true)
            kw("type") -> parseTypeAliasItem(start, visibility)
            kw("macro_rules") && peekKind(1) == RustTokenKind.BANG -> parseMacroDef(start, visibility, attributes)
            isFnStartAfterQualifiers() -> parseFnItem(start, visibility, attributes)
            (kw("extern") && !isFnStartAfterQualifiers()) || (kw("unsafe") && isKeywordAt(1, "extern")) -> parseExternBlock(start)
            isMacroInvocationStart() -> parseMacroCall(start)
            else -> parseStatementOrExpr(start)
        }
    }

    private fun parseAttributes(): List<RustAstNode.AttributeNode> {
        val list = mutableListOf<RustAstNode.AttributeNode>()
        while (peekKind() == RustTokenKind.HASH) {
            val isInner = peekKind(1) == RustTokenKind.BANG
            val bracketOffset = if (isInner) 2 else 1
            if (peekKind(bracketOffset) != RustTokenKind.LBRACKET) break
            val aStart = peekStart()
            val cstOpen = startCst(RustSyntaxKind.ATTRIBUTE, aStart)
            advanceToken() // '#'
            if (isInner) advanceToken() // '!'
            skipBalancedDelimiters(RustTokenKind.LBRACKET, RustTokenKind.RBRACKET)
            val aEnd = previousEnd().coerceAtLeast(aStart)
            finishCst(cstOpen, aEnd)
            list.add(RustAstNode.AttributeNode(isInner, safeSlice(aStart, aEnd), TextRange.of(aStart, aEnd)))
        }
        return list
    }

    private fun parseVisibility(): String? {
        if (!kw("pub")) return null
        val vStart = peekStart()
        val cstOpen = startCst(RustSyntaxKind.VISIBILITY, vStart)
        advanceToken() // 'pub'
        if (peekKind() == RustTokenKind.LPAREN) {
            skipBalancedDelimiters(RustTokenKind.LPAREN, RustTokenKind.RPAREN)
        }
        val vEnd = previousEnd().coerceAtLeast(vStart)
        finishCst(cstOpen, vEnd)
        return safeSlice(vStart, vEnd)
    }

    private fun parseModItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.ModItem {
        val cstOpen = startCst(RustSyntaxKind.MOD_ITEM, start)
        advanceToken() // 'mod'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        var items: MutableList<RustAstNode>? = null
        if (peekKind() == RustTokenKind.LBRACE) {
            items = mutableListOf()
            advanceToken()
            while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                items.add(parseItem(inImplOrTrait = false))
            }
            if (peekKind() == RustTokenKind.RBRACE) advanceToken()
            else reportError(peekRange(), "RS_UNCLOSED_MOD", "Expected '}' to close mod '$name'")
        } else if (peekKind() == RustTokenKind.SEMICOLON) {
            advanceToken()
        }
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.BLOCK)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.ModItem(name, nameRange, visibility, attributes, items, TextRange.of(start, endOff))
    }

    private fun parseUseItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.UseItem {
        val cstOpen = startCst(RustSyntaxKind.USE_ITEM, start)
        advanceToken() // 'use'
        val pStart = peekStart()
        var pEnd = pStart
        val specs = mutableListOf<String>()
        while (!isAtEof() && peekKind() != RustTokenKind.SEMICOLON) {
            pEnd = peekEnd()
            advanceToken()
        }
        val pathText = safeSlice(pStart, pEnd).trim()
        if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
        val fullRange = TextRange.of(start, previousEnd().coerceAtLeast(pEnd))
        finishCst(cstOpen, fullRange.end)

        expandUseSpecifiers(pathText, fullRange, visibility != null, specs)
        return RustAstNode.UseItem(pathText, visibility, attributes, specs, fullRange)
    }

    private fun expandUseSpecifiers(
        pathText: String,
        range: TextRange,
        isReExport: Boolean,
        outSpecs: MutableList<String>
    ) {
        if (pathText.isEmpty()) return
        val braceIdx = pathText.indexOf('{')
        if (braceIdx >= 0 && pathText.endsWith("}")) {
            val prefix = pathText.substring(0, braceIdx).trim().removeSuffix("::")
            val inner = pathText.substring(braceIdx + 1, pathText.length - 1)
            for (part in inner.split(',')) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) continue
                val asIdx = trimmed.indexOf(" as ")
                val leaf = if (asIdx >= 0) trimmed.substring(0, asIdx).trim() else trimmed
                val alias = if (asIdx >= 0) trimmed.substring(asIdx + 4).trim() else null
                val full = if (leaf == "self") prefix else if (prefix.isEmpty()) leaf else "$prefix::$leaf"
                outSpecs.add(full)
                imports.add(AstImportRef(specifier = full, range = range, alias = alias, isWildcard = leaf == "*"))
                if (isReExport) exports.add(AstExportRef(name = alias ?: leaf, range = range, sourceSpecifier = full))
            }
        } else {
            val asIdx = pathText.indexOf(" as ")
            val spec = if (asIdx >= 0) pathText.substring(0, asIdx).trim() else pathText
            val alias = if (asIdx >= 0) pathText.substring(asIdx + 4).trim() else null
            val isWild = spec.endsWith("::*") || spec == "*"
            outSpecs.add(spec)
            imports.add(AstImportRef(specifier = spec, range = range, alias = alias, isWildcard = isWild))
            if (isReExport) {
                val name = alias ?: spec.substringAfterLast("::")
                exports.add(AstExportRef(name = name, range = range, sourceSpecifier = spec))
            }
        }
    }

    private fun parseStructItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.StructItem {
        val cstOpen = startCst(RustSyntaxKind.STRUCT_ITEM, start)
        advanceToken() // 'struct'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null
        if (kw("where")) skipWhereClause()

        val fields = mutableListOf<RustAstNode.FieldDecl>()
        var isTuple = false
        when (peekKind()) {
            RustTokenKind.LBRACE -> {
                advanceToken()
                while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                    val fStart = peekStart()
                    parseAttributes()
                    val fVis = parseVisibility()
                    var fName = ""
                    var fRange = TextRange.of(peekStart(), peekStart())
                    if (peekKind() == RustTokenKind.IDENTIFIER) {
                        fName = internCurrent()
                        fRange = peekRange()
                        advanceToken()
                    }
                    if (peekKind() == RustTokenKind.COLON) advanceToken()
                    val tStart = peekStart()
                    var tEnd = tStart
                    var depth = 0
                    while (!isAtEof()) {
                        val k = peekKind()
                        if (depth == 0 && (k == RustTokenKind.COMMA || k == RustTokenKind.RBRACE)) break
                        if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
                        else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
                        tEnd = peekEnd()
                        advanceToken()
                    }
                    val fEnd = previousEnd().coerceAtLeast(fStart)
                    if (fName.isNotEmpty()) {
                        fields.add(RustAstNode.FieldDecl(fName, fRange, safeSlice(tStart, tEnd).trim(), fVis, TextRange.of(fStart, fEnd)))
                    }
                    if (peekKind() == RustTokenKind.COMMA) advanceToken()
                }
                if (peekKind() == RustTokenKind.RBRACE) advanceToken()
            }
            RustTokenKind.LPAREN -> {
                isTuple = true
                advanceToken()
                while (!isAtEof() && peekKind() != RustTokenKind.RPAREN) {
                    val fStart = peekStart()
                    parseAttributes()
                    val fVis = parseVisibility()
                    val tStart = peekStart()
                    var tEnd = tStart
                    var depth = 0
                    while (!isAtEof()) {
                        val k = peekKind()
                        if (depth == 0 && (k == RustTokenKind.COMMA || k == RustTokenKind.RPAREN)) break
                        if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
                        else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
                        tEnd = peekEnd()
                        advanceToken()
                    }
                    val fEnd = previousEnd().coerceAtLeast(fStart)
                    fields.add(RustAstNode.FieldDecl(null, null, safeSlice(tStart, tEnd).trim(), fVis, TextRange.of(fStart, fEnd)))
                    if (peekKind() == RustTokenKind.COMMA) advanceToken()
                }
                if (peekKind() == RustTokenKind.RPAREN) advanceToken()
                if (kw("where")) skipWhereClause()
                if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            }
            RustTokenKind.SEMICOLON -> advanceToken()
        }

        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.CLASS)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.StructItem(name, nameRange, visibility, attributes, generics, fields, isTuple, TextRange.of(start, endOff))
    }

    private fun parseEnumItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.EnumItem {
        val cstOpen = startCst(RustSyntaxKind.ENUM_ITEM, start)
        advanceToken() // 'enum'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null
        if (kw("where")) skipWhereClause()

        val variants = mutableListOf<RustAstNode.EnumVariant>()
        if (peekKind() == RustTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                val vStart = peekStart()
                parseAttributes()
                if (peekKind() == RustTokenKind.IDENTIFIER) {
                    val vName = internCurrent()
                    val vRange = peekRange()
                    advanceToken()
                    var payload: String? = null
                    if (peekKind() == RustTokenKind.LPAREN) {
                        val pStart = peekStart()
                        skipBalancedDelimiters(RustTokenKind.LPAREN, RustTokenKind.RPAREN)
                        payload = safeSlice(pStart, previousEnd().coerceAtLeast(pStart))
                    } else if (peekKind() == RustTokenKind.LBRACE) {
                        val pStart = peekStart()
                        skipBalancedDelimiters(RustTokenKind.LBRACE, RustTokenKind.RBRACE)
                        payload = safeSlice(pStart, previousEnd().coerceAtLeast(pStart))
                    }
                    if (peekKind() == RustTokenKind.ASSIGN) {
                        advanceToken()
                        while (!isAtEof() && peekKind() != RustTokenKind.COMMA && peekKind() != RustTokenKind.RBRACE) advanceToken()
                    }
                    val vEnd = previousEnd().coerceAtLeast(vRange.end)
                    variants.add(RustAstNode.EnumVariant(vName, vRange, payload, TextRange.of(vStart, vEnd)))
                    if (peekKind() == RustTokenKind.COMMA) advanceToken()
                } else {
                    advanceToken()
                }
            }
            if (peekKind() == RustTokenKind.RBRACE) advanceToken()
        }
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.CLASS)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.EnumItem(name, nameRange, visibility, attributes, generics, variants, TextRange.of(start, endOff))
    }

    private fun parseTraitItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.TraitItem {
        val cstOpen = startCst(RustSyntaxKind.TRAIT_ITEM, start)
        val isUnsafe = kw("unsafe")
        if (isUnsafe) advanceToken()
        advanceToken() // 'trait'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null
        while (!isAtEof() && peekKind() != RustTokenKind.LBRACE && peekKind() != RustTokenKind.SEMICOLON) {
            advanceToken()
        }
        val members = mutableListOf<RustAstNode>()
        if (peekKind() == RustTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                members.add(parseItem(inImplOrTrait = true))
            }
            if (peekKind() == RustTokenKind.RBRACE) advanceToken()
        } else if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.CLASS)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.TraitItem(name, nameRange, visibility, attributes, generics, isUnsafe, members, TextRange.of(start, endOff))
    }

    private fun parseImplItem(start: Int): RustAstNode.ImplItem {
        val cstOpen = startCst(RustSyntaxKind.IMPL_ITEM, start)
        val isUnsafe = kw("unsafe")
        if (isUnsafe) advanceToken()
        advanceToken() // 'impl'
        if (kw("const")) advanceToken()
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null

        val firstStart = peekStart()
        var firstEnd = firstStart
        var traitName: String? = null
        var targetStart = firstStart
        var targetEnd = firstStart
        var seenFor = false
        var depth = 0
        while (!isAtEof() && !(depth == 0 && peekKind() == RustTokenKind.LBRACE)) {
            val k = peekKind()
            if (depth == 0 && kw("where")) {
                skipWhereClause()
                break
            }
            if (depth == 0 && kw("for")) {
                traitName = safeSlice(firstStart, firstEnd).trim()
                seenFor = true
                advanceToken()
                targetStart = peekStart()
                targetEnd = targetStart
                continue
            }
            if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
            else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
            else if (k == RustTokenKind.RSHIFT && depth > 0) depth = (depth - 2).coerceAtLeast(0)
            if (seenFor) targetEnd = peekEnd() else firstEnd = peekEnd()
            advanceToken()
        }
        val targetType = if (seenFor) safeSlice(targetStart, targetEnd).trim() else safeSlice(firstStart, firstEnd).trim()
        val targetRange = if (seenFor) TextRange.of(targetStart, targetEnd.coerceAtLeast(targetStart)) else TextRange.of(firstStart, firstEnd.coerceAtLeast(firstStart))

        val members = mutableListOf<RustAstNode>()
        if (peekKind() == RustTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                members.add(parseItem(inImplOrTrait = true))
            }
            if (peekKind() == RustTokenKind.RBRACE) advanceToken()
            else reportError(peekRange(), "RS_UNCLOSED_IMPL", "Expected '}' to close impl block")
        }
        val endOff = previousEnd().coerceAtLeast(targetRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.CLASS)
        return RustAstNode.ImplItem(targetType, targetRange, traitName, generics, isUnsafe, members, TextRange.of(start, endOff))
    }

    private fun parseFnItem(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.FnItem {
        val cstOpen = startCst(RustSyntaxKind.FN_ITEM, start)
        val qualifiers = mutableListOf<String>()
        while (!isAtEof() && !kw("fn")) {
            if (kw("async") || kw("unsafe") || kw("const") || kw("gen") || kw("safe")) {
                qualifiers.add(sliceCurrent())
                advanceToken()
            } else if (kw("extern")) {
                qualifiers.add("extern")
                advanceToken()
                if (peekKind() == RustTokenKind.STRING) {
                    qualifiers.add(sliceCurrent())
                    advanceToken()
                }
            } else {
                break
            }
        }
        if (kw("fn")) advanceToken()

        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null
        val params = if (peekKind() == RustTokenKind.LPAREN) parseParameterList() else emptyList()

        var returnType: String? = null
        if (peekKind() == RustTokenKind.ARROW) {
            advanceToken()
            val rtStart = peekStart()
            var rtEnd = rtStart
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && (k == RustTokenKind.LBRACE || k == RustTokenKind.SEMICOLON || kw("where"))) break
                if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
                else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
                else if (k == RustTokenKind.RSHIFT && depth > 0) depth = (depth - 2).coerceAtLeast(0)
                rtEnd = peekEnd()
                advanceToken()
            }
            returnType = safeSlice(rtStart, rtEnd).trim().ifEmpty { null }
        }
        if (kw("where")) skipWhereClause()

        val body = if (peekKind() == RustTokenKind.LBRACE) {
            parseBlockExpr()
        } else {
            if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            else reportError(peekRange(), "RS_EXPECTED_FN_BODY", "Expected '{' or ';' after fn signature")
            null
        }
        val endOff = (body?.range?.end ?: previousEnd()).coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.FUNCTION)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.FnItem(name, nameRange, visibility, attributes, qualifiers, generics, params, returnType, body, TextRange.of(start, endOff))
    }

    private fun parseConstOrStaticItem(
        start: Int,
        visibility: String?,
        isStatic: Boolean
    ): RustAstNode.ConstOrStaticItem {
        val cstOpen = startCst(RustSyntaxKind.CONST_OR_STATIC, start)
        advanceToken() // 'const' or 'static'
        var isMut = false
        if (isStatic && kw("mut")) {
            isMut = true
            advanceToken()
        }
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        var typeText = ""
        if (peekKind() == RustTokenKind.COLON) {
            advanceToken()
            val tStart = peekStart()
            var tEnd = tStart
            while (!isAtEof() && peekKind() != RustTokenKind.ASSIGN && peekKind() != RustTokenKind.SEMICOLON) {
                tEnd = peekEnd()
                advanceToken()
            }
            typeText = safeSlice(tStart, tEnd).trim()
        }
        while (!isAtEof() && peekKind() != RustTokenKind.SEMICOLON) advanceToken()
        if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.ConstOrStaticItem(name, nameRange, isStatic, isMut, visibility, typeText, TextRange.of(start, endOff))
    }

    private fun parseTypeAliasItem(start: Int, visibility: String?): RustAstNode.TypeAliasItem {
        val cstOpen = startCst(RustSyntaxKind.TYPE_ALIAS, start)
        advanceToken() // 'type'
        var name = "<anonymous>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        val generics = if (peekKind() == RustTokenKind.LT) captureAngleList() else null
        while (!isAtEof() && peekKind() != RustTokenKind.ASSIGN && peekKind() != RustTokenKind.SEMICOLON) advanceToken()
        var target = ""
        if (peekKind() == RustTokenKind.ASSIGN) {
            advanceToken()
            val tStart = peekStart()
            var tEnd = tStart
            while (!isAtEof() && peekKind() != RustTokenKind.SEMICOLON) {
                tEnd = peekEnd()
                advanceToken()
            }
            target = safeSlice(tStart, tEnd).trim()
        }
        if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        if (visibility != null) exports.add(AstExportRef(name, TextRange.of(start, endOff)))
        return RustAstNode.TypeAliasItem(name, nameRange, visibility, generics, target, TextRange.of(start, endOff))
    }

    private fun parseMacroDef(
        start: Int,
        visibility: String?,
        attributes: List<RustAstNode.AttributeNode>
    ): RustAstNode.MacroDef {
        val cstOpen = startCst(RustSyntaxKind.MACRO_DEF, start)
        advanceToken() // 'macro_rules'
        advanceToken() // '!'
        var name = "<macro>"
        var nameRange = TextRange.of(peekStart(), peekStart())
        if (peekKind() == RustTokenKind.IDENTIFIER) {
            name = internCurrent()
            nameRange = peekRange()
            advanceToken()
        }
        when (peekKind()) {
            RustTokenKind.LBRACE -> skipBalancedDelimiters(RustTokenKind.LBRACE, RustTokenKind.RBRACE)
            RustTokenKind.LPAREN -> {
                skipBalancedDelimiters(RustTokenKind.LPAREN, RustTokenKind.RPAREN)
                if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            }
            RustTokenKind.LBRACKET -> {
                skipBalancedDelimiters(RustTokenKind.LBRACKET, RustTokenKind.RBRACKET)
                if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            }
        }
        val endOff = previousEnd().coerceAtLeast(nameRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.FUNCTION)
        return RustAstNode.MacroDef(name, nameRange, visibility, attributes, TextRange.of(start, endOff))
    }

    private fun parseMacroCall(start: Int): RustAstNode.MacroCall {
        val cstOpen = startCst(RustSyntaxKind.MACRO_CALL, start)
        val pStart = peekStart()
        var pEnd = pStart
        while (!isAtEof() && peekKind() != RustTokenKind.BANG) {
            pEnd = peekEnd()
            advanceToken()
        }
        val path = safeSlice(pStart, pEnd).trim()
        val pathRange = TextRange.of(pStart, pEnd.coerceAtLeast(pStart))
        if (peekKind() == RustTokenKind.BANG) advanceToken()
        when (peekKind()) {
            RustTokenKind.LPAREN -> {
                skipBalancedDelimiters(RustTokenKind.LPAREN, RustTokenKind.RPAREN)
                if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            }
            RustTokenKind.LBRACKET -> {
                skipBalancedDelimiters(RustTokenKind.LBRACKET, RustTokenKind.RBRACKET)
                if (peekKind() == RustTokenKind.SEMICOLON) advanceToken()
            }
            RustTokenKind.LBRACE -> skipBalancedDelimiters(RustTokenKind.LBRACE, RustTokenKind.RBRACE)
        }
        val endOff = previousEnd().coerceAtLeast(pathRange.end)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.BLOCK)
        return RustAstNode.MacroCall(path, pathRange, TextRange.of(start, endOff))
    }

    private fun parseExternBlock(start: Int): RustAstNode.ExternBlock {
        val cstOpen = startCst(RustSyntaxKind.EXTERN_BLOCK, start)
        val isUnsafe = kw("unsafe")
        if (isUnsafe) advanceToken()
        if (kw("extern")) advanceToken()
        var abi: String? = null
        if (peekKind() == RustTokenKind.STRING) {
            abi = sliceCurrent()
            advanceToken()
        }
        val items = mutableListOf<RustAstNode>()
        if (peekKind() == RustTokenKind.LBRACE) {
            advanceToken()
            while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
                items.add(parseItem(inImplOrTrait = true))
            }
            if (peekKind() == RustTokenKind.RBRACE) advanceToken()
        }
        val endOff = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.BLOCK)
        return RustAstNode.ExternBlock(abi, isUnsafe, items, TextRange.of(start, endOff))
    }

    private fun parseParameterList(): List<RustAstNode.Parameter> {
        val start = peekStart()
        val cstOpen = startCst(RustSyntaxKind.PARAMETER_LIST, start)
        advanceToken() // '('
        val params = mutableListOf<RustAstNode.Parameter>()
        while (!isAtEof() && peekKind() != RustTokenKind.RPAREN) {
            val pStart = peekStart()
            var patEnd = pStart
            var typeText: String? = null
            var isSelf = false
            var depth = 0
            while (!isAtEof()) {
                val k = peekKind()
                if (depth == 0 && (k == RustTokenKind.COMMA || k == RustTokenKind.RPAREN)) break
                if (depth == 0 && k == RustTokenKind.COLON) {
                    advanceToken()
                    val tStart = peekStart()
                    var tEnd = tStart
                    var tDepth = 0
                    while (!isAtEof()) {
                        val tk = peekKind()
                        if (tDepth == 0 && (tk == RustTokenKind.COMMA || tk == RustTokenKind.RPAREN)) break
                        if (tk == RustTokenKind.LPAREN || tk == RustTokenKind.LBRACKET || tk == RustTokenKind.LT) tDepth++
                        else if ((tk == RustTokenKind.RPAREN || tk == RustTokenKind.RBRACKET || tk == RustTokenKind.GT) && tDepth > 0) tDepth--
                        tEnd = peekEnd()
                        advanceToken()
                    }
                    typeText = safeSlice(tStart, tEnd).trim()
                    break
                }
                if (kw("self")) isSelf = true
                if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
                else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
                patEnd = peekEnd()
                advanceToken()
            }
            val pEnd = previousEnd().coerceAtLeast(pStart)
            val patText = safeSlice(pStart, patEnd).trim()
            if (patText.isNotEmpty()) {
                params.add(RustAstNode.Parameter(patText, typeText, isSelf, TextRange.of(pStart, pEnd)))
            }
            if (peekKind() == RustTokenKind.COMMA) advanceToken()
        }
        if (peekKind() == RustTokenKind.RPAREN) advanceToken()
        else reportError(peekRange(), "RS_UNCLOSED_PARAMS", "Expected ')' to close parameter list")
        finishCst(cstOpen, previousEnd().coerceAtLeast(start))
        return params
    }

    private fun parseBlockExpr(): RustAstNode.BlockExpr {
        val start = peekStart()
        val cstOpen = startCst(RustSyntaxKind.BLOCK, start)
        advanceToken() // '{'
        val stmts = mutableListOf<RustAstNode>()
        while (!isAtEof() && peekKind() != RustTokenKind.RBRACE) {
            stmts.add(parseStatementOrExpr(peekStart()))
        }
        if (peekKind() == RustTokenKind.RBRACE) advanceToken()
        else reportError(peekRange(), "RS_UNCLOSED_BLOCK", "Expected '}' to close block")
        val endOff = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOff)
        addFoldingIfMultiline(start, endOff, AstFoldingKind.BLOCK)
        return RustAstNode.BlockExpr(stmts, TextRange.of(start, endOff))
    }

    private fun parseStatementOrExpr(start: Int): RustAstNode {
        if (peekKind() == RustTokenKind.LBRACE) {
            return parseBlockExpr()
        }
        val cstOpen = startCst(RustSyntaxKind.STATEMENT, start)
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && k == RustTokenKind.SEMICOLON) {
                advanceToken()
                break
            }
            if (depth == 0 && k == RustTokenKind.RBRACE) break
            if (k == RustTokenKind.LBRACE) {
                parseBlockExpr()
                if (depth == 0 && peekKind() == RustTokenKind.SEMICOLON) {
                    advanceToken()
                    break
                }
                if (depth == 0 && !kw("else")) break
                continue
            }
            if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET) depth++
            else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET) && depth > 0) depth--
            advanceToken()
        }
        val endOff = previousEnd().coerceAtLeast(start)
        finishCst(cstOpen, endOff)
        return RustAstNode.Statement("stmt", safeSlice(start, endOff).trim(), TextRange.of(start, endOff))
    }

    private fun isFnStartAfterQualifiers(): Boolean {
        var look = 0
        while (pos + look < tokens.size && look < 6) {
            if (isKeywordAt(look, "fn")) return true
            if (isKeywordAt(look, "async") || isKeywordAt(look, "unsafe") || isKeywordAt(look, "const") || isKeywordAt(look, "gen") || isKeywordAt(look, "safe")) {
                look++
            } else if (isKeywordAt(look, "extern")) {
                look++
                if (peekKind(look) == RustTokenKind.STRING) look++
            } else {
                return false
            }
        }
        return false
    }

    private fun isMacroInvocationStart(): Boolean {
        var look = 0
        while (pos + look < tokens.size && look < 12) {
            val k = peekKind(look)
            if (k == RustTokenKind.BANG) {
                val after = peekKind(look + 1)
                return after == RustTokenKind.LPAREN || after == RustTokenKind.LBRACKET || after == RustTokenKind.LBRACE
            }
            if (k == RustTokenKind.IDENTIFIER || k == RustTokenKind.PATH_SEP) {
                look++
            } else {
                return false
            }
        }
        return false
    }

    private fun captureAngleList(): String {
        val start = peekStart()
        var depth = 0
        while (!isAtEof()) {
            when (peekKind()) {
                RustTokenKind.LT -> depth++
                RustTokenKind.GT -> { depth--; advanceToken(); if (depth <= 0) break; continue }
                RustTokenKind.RSHIFT -> { depth -= 2; advanceToken(); if (depth <= 0) break; continue }
                RustTokenKind.LBRACE, RustTokenKind.SEMICOLON -> break
            }
            advanceToken()
        }
        return safeSlice(start, previousEnd().coerceAtLeast(start))
    }

    private fun skipWhereClause() {
        advanceToken() // 'where'
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (depth == 0 && (k == RustTokenKind.LBRACE || k == RustTokenKind.SEMICOLON)) break
            if (k == RustTokenKind.LPAREN || k == RustTokenKind.LBRACKET || k == RustTokenKind.LT) depth++
            else if ((k == RustTokenKind.RPAREN || k == RustTokenKind.RBRACKET || k == RustTokenKind.GT) && depth > 0) depth--
            advanceToken()
        }
    }

    private fun skipBalancedDelimiters(openKind: Int, closeKind: Int) {
        if (peekKind() != openKind) return
        var depth = 0
        while (!isAtEof()) {
            val k = peekKind()
            if (k == openKind) depth++
            else if (k == closeKind) {
                depth--
                advanceToken()
                if (depth <= 0) return
                continue
            }
            advanceToken()
        }
    }

    private fun buildOutlineSymbols(nodes: List<RustAstNode>, inContainer: Boolean = false): List<AstOutlineSymbol> {
        val result = mutableListOf<AstOutlineSymbol>()
        for (node in nodes) {
            when (node) {
                is RustAstNode.ModItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.visibility,
                        kind = AstOutlineSymbolKind.MODULE,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = node.items?.let { buildOutlineSymbols(it, inContainer = false) }.orEmpty()
                    )
                )
                is RustAstNode.StructItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.generics,
                        kind = AstOutlineSymbolKind.STRUCT,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = node.fields.mapNotNull { f ->
                            if (f.name != null && f.nameRange != null) {
                                AstOutlineSymbol(f.name, f.typeText, AstOutlineSymbolKind.FIELD, f.range, f.nameRange)
                            } else null
                        }
                    )
                )
                is RustAstNode.EnumItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.generics,
                        kind = AstOutlineSymbolKind.ENUM,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = node.variants.map { v ->
                            AstOutlineSymbol(v.name, v.payloadText, AstOutlineSymbolKind.ENUM_MEMBER, v.range, v.nameRange)
                        }
                    )
                )
                is RustAstNode.TraitItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.generics,
                        kind = AstOutlineSymbolKind.TRAIT,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = buildOutlineSymbols(node.members, inContainer = true)
                    )
                )
                is RustAstNode.ImplItem -> {
                    val label = if (node.traitName != null) "${node.traitName} for ${node.targetType}" else node.targetType
                    result.add(
                        AstOutlineSymbol(
                            name = label,
                            detail = "impl",
                            kind = AstOutlineSymbolKind.CLASS,
                            range = node.range,
                            selectionRange = node.targetRange,
                            children = buildOutlineSymbols(node.members, inContainer = true)
                        )
                    )
                }
                is RustAstNode.FnItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = "(${node.parameters.joinToString(", ") { it.patternText + (if (it.typeText != null) ": ${it.typeText}" else "") }})" +
                            (if (node.returnType != null) " -> ${node.returnType}" else ""),
                        kind = if (inContainer) AstOutlineSymbolKind.METHOD else AstOutlineSymbolKind.FUNCTION,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is RustAstNode.ConstOrStaticItem -> result.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = node.typeText,
                        kind = if (node.isStatic) AstOutlineSymbolKind.VARIABLE else AstOutlineSymbolKind.CONSTANT,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
                is RustAstNode.TypeAliasItem -> result.add(
                    AstOutlineSymbol(node.name, node.targetText, AstOutlineSymbolKind.TYPE_PARAMETER, node.range, node.nameRange)
                )
                is RustAstNode.MacroDef -> result.add(
                    AstOutlineSymbol(node.name, "macro_rules!", AstOutlineSymbolKind.FUNCTION, node.range, node.nameRange)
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
                RustTokenKind.LPAREN, RustTokenKind.LBRACKET, RustTokenKind.LBRACE -> {
                    if (stackTop == stack.size) {
                        stack = stack.copyOf(stack.size shl 1)
                        kinds = kinds.copyOf(kinds.size shl 1)
                    }
                    stack[stackTop] = i
                    kinds[stackTop] = k
                    stackTop++
                }
                RustTokenKind.RPAREN, RustTokenKind.RBRACKET, RustTokenKind.RBRACE -> {
                    val expected = when (k) {
                        RustTokenKind.RPAREN -> RustTokenKind.LPAREN
                        RustTokenKind.RBRACKET -> RustTokenKind.LBRACKET
                        else -> RustTokenKind.LBRACE
                    }
                    if (stackTop > 0 && kinds[stackTop - 1] == expected) {
                        stackTop--
                        val openIdx = stack[stackTop]
                        val oc = when (expected) { RustTokenKind.LPAREN -> '('; RustTokenKind.LBRACKET -> '['; else -> '{' }
                        val cc = when (k) { RustTokenKind.RPAREN -> ')'; RustTokenKind.RBRACKET -> ']'; else -> '}' }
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
                RustTokenKind.COMMENT, RustTokenKind.DOC_COMMENT -> {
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
            if (k == RustTokenKind.COMMENT || k == RustTokenKind.DOC_COMMENT || k == RustTokenKind.WHITESPACE || k == RustTokenKind.NEWLINE) {
                if (cst != null) {
                    cst.addLeaf(RustSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], k)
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
            cst.addLeaf(RustSyntaxKind.LEAF_TOKEN, tokenStarts[pos], tokenEnds[pos], tokenKinds[pos])
        }
        pos++
    }

    private fun advanceToken() {
        advanceRaw()
        skipTrivia()
    }

    private fun isAtEof(): Boolean = resolveNonTriviaIndex(0) >= totalTokens || peekKind() == RustTokenKind.EOF

    private fun peekKind(offset: Int = 0): Int {
        val idx = resolveNonTriviaIndex(offset)
        return if (idx < totalTokens) tokenKinds[idx] else RustTokenKind.EOF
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
            if (k != RustTokenKind.WHITESPACE && k != RustTokenKind.NEWLINE && k != RustTokenKind.EOF) {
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
            if (k == RustTokenKind.COMMENT || k == RustTokenKind.DOC_COMMENT || k == RustTokenKind.WHITESPACE || k == RustTokenKind.NEWLINE) {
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

internal class RustIncrementalSession(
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
        val lineLexer = RustLexer(doc.text)
        for (i in startLine until count) {
            val res = lineLexer.tokenizeLineRange(doc, i, i, prev)
            out[i] = res.endState
            prev = res.endState
        }
        return out
    }

    private fun parseDoc(doc: SourceDocument): AstParseResult {
        val lexer = RustLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return RustParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }
}
