package com.nexustools.knode.ast.glsl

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

internal class GlslParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val tokenCount: Int = tokens.size
    private val rawKinds: IntArray = tokens.rawKinds()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val bracketPairs = ArrayList<AstBracketPair>((tokenCount ushr 4).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((tokenCount ushr 5).coerceAtLeast(8))
    private val imports = ArrayList<AstImportRef>()
    private val exports = ArrayList<AstExportRef>()
    private val comments = ArrayList<GlslAstNode.CommentNode>()
    private val preprocIfStack = ArrayList<Int>()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val decls = ArrayList<GlslAstNode>()

        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size || abortParsing) break

            val k = currentKind()
            if (k == GlslTokenKind.PREPROCESSOR) {
                decls.add(parsePreprocessor())
            } else if (k == GlslTokenKind.SEMI) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else {
                val decl = parseTopLevelDecl()
                if (decl != null) decls.add(decl)
            }
        }

        if (preprocIfStack.isNotEmpty() && !abortParsing) {
            for (openOffset in preprocIfStack) {
                emitError(TextRange.of(openOffset, openOffset + 1), "GLSL_UNCLOSED_IFDEF", "Unclosed preprocessor '#if' block")
            }
        }

        val allNodes = ArrayList<GlslAstNode>(decls.size + comments.size)
        allNodes.addAll(decls)
        if (options.collectComments && comments.isNotEmpty()) {
            allNodes.addAll(comments)
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, GlslAstLanguagePlugin.id, allNodes)
        val structural = buildStructuralInfo(decls)
        return AstParseResult(
            languageId = GlslAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parsePreprocessor(): GlslAstNode.PreprocessorNode {
        val r = tokens.rangeAt(pos)
        val raw = tokens.sliceAt(pos, doc)
        cst?.addLeaf(GlslTokenKind.PREPROCESSOR, r.start, r.end)
        pos++

        val body = raw.removePrefix("#").trim()
        val directive = body.takeWhile { !it.isWhitespace() }
        val rest = body.substring(directive.length).trim()

        var definedName: String? = null
        var includePath: String? = null

        when (directive) {
            "define" -> {
                definedName = rest.takeWhile { it.isLetterOrDigit() || it == '_' }.ifEmpty { null }
            }
            "include" -> {
                val inc = rest.trim().removeSurrounding("\"").removeSurrounding("<", ">")
                if (inc.isNotEmpty()) {
                    includePath = inc
                    imports.add(AstImportRef(inc, r))
                }
            }
            "if", "ifdef", "ifndef" -> {
                preprocIfStack.add(r.start)
            }
            "endif" -> {
                if (preprocIfStack.isNotEmpty()) {
                    val startOff = preprocIfStack.removeAt(preprocIfStack.size - 1)
                    addFoldingIfMultiline(TextRange.of(startOff, r.end), AstFoldingKind.REGION, "#if ... #endif")
                } else {
                    emitError(r, "GLSL_UNMATCHED_ENDIF", "Unexpected '#endif' without matching '#if'")
                }
            }
        }

        return GlslAstNode.PreprocessorNode(directive, raw, definedName, includePath, r)
    }

    private fun parseTopLevelDecl(): GlslAstNode? {
        val startOffset = tokens.startAt(pos)
        val attributes = ArrayList<String>()
        val qualifiers = ArrayList<String>()
        var layoutText: String? = null

        // Leading WGSL @attributes or GLSL layout(...) / qualifiers
        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == GlslTokenKind.ATTRIBUTE) {
                attributes.add(parseAttribute())
            } else if (k == GlslTokenKind.KEYWORD && tokens.sliceAt(pos, doc) == "layout") {
                layoutText = parseLayoutClause()
            } else if (k == GlslTokenKind.QUALIFIER) {
                qualifiers.add(tokens.sliceAt(pos, doc))
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else {
                break
            }
        }

        skipComments()
        if (pos >= tokens.size || abortParsing) {
            return if (attributes.isNotEmpty() || layoutText != null) {
                val endOff = if (pos > 0) tokens.endAt(pos - 1) else startOffset
                GlslAstNode.ErrorNode("Dangling qualifiers/attributes", TextRange.of(startOffset, endOff))
            } else {
                null
            }
        }

        val k = currentKind()
        val kw = if (k == GlslTokenKind.KEYWORD || k == GlslTokenKind.IDENTIFIER) tokens.sliceAt(pos, doc) else ""

        if (k == GlslTokenKind.KEYWORD && kw == "struct") {
            return parseStruct(startOffset, attributes)
        }
        if (k == GlslTokenKind.KEYWORD && kw == "fn") {
            return parseWgslFunction(startOffset, attributes)
        }
        if (k == GlslTokenKind.KEYWORD && kw == "alias") {
            return parseWgslAlias(startOffset)
        }
        if (k == GlslTokenKind.KEYWORD && (kw == "var" || kw == "let" || kw == "const" || kw == "override")) {
            return parseWgslOrConstVar(startOffset, kw, qualifiers, attributes, layoutText)
        }
        if (k == GlslTokenKind.KEYWORD && (kw == "enable" || kw == "diagnostic")) {
            return parseSimpleDirectiveStatement(startOffset)
        }

        // GLSL interface block: `uniform BlockName { ... } instance?;`
        if (qualifiers.isNotEmpty() && (k == GlslTokenKind.IDENTIFIER || k == GlslTokenKind.TYPE) &&
            isFollowedByLBraceAfterIdent(pos)
        ) {
            return parseInterfaceBlock(startOffset, qualifiers, layoutText)
        }

        // GLSL precision statement: `precision mediump float;`
        if (qualifiers.isNotEmpty() && qualifiers.contains("precision")) {
            skipToSemiOrBrace()
            val endOff = if (pos > 0) tokens.endAt(pos - 1) else startOffset
            return GlslAstNode.GlobalVariableNode(
                name = "precision",
                nameRange = TextRange.of(startOffset, endOff),
                typeName = "",
                qualifiers = qualifiers,
                attributes = attributes,
                layoutText = layoutText,
                isConst = false,
                range = TextRange.of(startOffset, endOff)
            )
        }

        // GLSL function or global variable: `<type> <name> (...) { ... }` vs `<type> <name> ... ;`
        if (k == GlslTokenKind.TYPE || k == GlslTokenKind.IDENTIFIER) {
            val typeStart = pos
            val typeName = parseTypeSpec()
            skipComments()
            if (pos < tokens.size && (currentKind() == GlslTokenKind.IDENTIFIER || currentKind() == GlslTokenKind.KEYWORD)) {
                val nameRange = tokens.rangeAt(pos)
                val name = intern(tokens.sliceAt(pos, doc))
                cst?.addLeaf(currentKind(), nameRange.start, nameRange.end)
                pos++
                skipComments()
                if (pos < tokens.size && currentKind() == GlslTokenKind.LPAREN) {
                    return parseGlslFunction(startOffset, typeName, name, nameRange, attributes)
                }
                // Otherwise global variable / uniform / in / out
                val isConst = qualifiers.contains("const")
                consumeVarInitializerAndArray()
                val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
                return GlslAstNode.GlobalVariableNode(
                    name = name,
                    nameRange = nameRange,
                    typeName = typeName,
                    qualifiers = qualifiers,
                    attributes = attributes,
                    layoutText = layoutText,
                    isConst = isConst,
                    range = TextRange.of(startOffset, endOff)
                )
            } else {
                val r = if (typeStart < tokens.size) tokens.rangeAt(typeStart) else TextRange.of(startOffset, startOffset)
                emitError(r, "GLSL_EXPECTED_DECLARATION", "Expected identifier in declaration")
                skipToSemiOrBrace()
                val endOff = if (pos > 0) tokens.endAt(pos - 1) else r.end
                return GlslAstNode.ErrorNode("Expected identifier", TextRange.of(startOffset, endOff))
            }
        }

        val r = tokens.rangeAt(pos)
        emitError(r, "GLSL_UNEXPECTED_TOKEN", "Unexpected token '${tokens.sliceAt(pos, doc)}'")
        cst?.addLeaf(k, r.start, r.end)
        pos++
        return GlslAstNode.ErrorNode("Unexpected token", r)
    }

    private fun parseAttribute(): String {
        val atRange = tokens.rangeAt(pos)
        val atName = tokens.sliceAt(pos, doc)
        cst?.addLeaf(GlslTokenKind.ATTRIBUTE, atRange.start, atRange.end)
        pos++
        if (pos < tokens.size && currentKind() == GlslTokenKind.LPAREN) {
            val lp = tokens.rangeAt(pos)
            val argText = consumeBalancedParensRaw()
            return "$atName($argText)"
        }
        return atName
    }

    private fun parseLayoutClause(): String {
        val lr = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.KEYWORD, lr.start, lr.end)
        pos++
        skipComments()
        if (pos < tokens.size && currentKind() == GlslTokenKind.LPAREN) {
            val inner = consumeBalancedParensRaw()
            return "layout($inner)"
        }
        emitError(lr, "GLSL_EXPECTED_LAYOUT_PARENS", "Expected '(' after 'layout'")
        return "layout"
    }

    private fun parseStruct(startOffset: Int, attributes: List<String>): GlslAstNode.StructNode {
        val kwRange = tokens.rangeAt(pos)
        cst?.startNode(CST_STRUCT, startOffset)
        cst?.addLeaf(GlslTokenKind.KEYWORD, kwRange.start, kwRange.end)
        pos++
        skipComments()

        var name = "<anonymous>"
        var nameRange = kwRange
        if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
            nameRange = tokens.rangeAt(pos)
            name = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(GlslTokenKind.IDENTIFIER, nameRange.start, nameRange.end)
            pos++
        } else {
            emitError(kwRange, "GLSL_EXPECTED_STRUCT_NAME", "Expected struct name")
        }

        skipComments()
        val fields = if (pos < tokens.size && currentKind() == GlslTokenKind.LBRACE) {
            parseFieldBlock()
        } else {
            emitError(nameRange, "GLSL_EXPECTED_LBRACE", "Expected '{' in struct '$name'")
            emptyList()
        }

        if (pos < tokens.size && currentKind() == GlslTokenKind.SEMI) {
            val sr = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.SEMI, sr.start, sr.end)
            pos++
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        val fullRange = TextRange.of(startOffset, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.CLASS, "struct $name {...}")
        return GlslAstNode.StructNode(name, nameRange, fields, attributes, fullRange)
    }

    private fun parseInterfaceBlock(
        startOffset: Int,
        qualifiers: List<String>,
        layoutText: String?
    ): GlslAstNode.InterfaceBlockNode {
        val blockRange = tokens.rangeAt(pos)
        val blockName = intern(tokens.sliceAt(pos, doc))
        cst?.startNode(CST_BLOCK_DECL, startOffset)
        cst?.addLeaf(currentKind(), blockRange.start, blockRange.end)
        pos++
        skipComments()

        val fields = parseFieldBlock()
        skipComments()
        var instanceName: String? = null
        if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
            val ir = tokens.rangeAt(pos)
            instanceName = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(GlslTokenKind.IDENTIFIER, ir.start, ir.end)
            pos++
            consumeBracketsIfAny()
        }
        if (pos < tokens.size && currentKind() == GlslTokenKind.SEMI) {
            val sr = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.SEMI, sr.start, sr.end)
            pos++
        } else {
            emitError(blockRange, "GLSL_EXPECTED_SEMI", "Expected ';' after interface block '$blockName'")
        }

        val endOff = if (pos > 0) tokens.endAt(pos - 1) else blockRange.end
        val fullRange = TextRange.of(startOffset, endOff)
        cst?.finishNode(endOff)
        val qual = qualifiers.firstOrNull() ?: "uniform"
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "$qual $blockName {...}")
        return GlslAstNode.InterfaceBlockNode(qual, blockName, blockRange, instanceName, fields, layoutText, fullRange)
    }

    private fun parseFieldBlock(): List<GlslAstNode.FieldNode> {
        val fields = ArrayList<GlslAstNode.FieldNode>()
        if (pos >= tokens.size || currentKind() != GlslTokenKind.LBRACE) return fields

        val openRange = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.LBRACE, openRange.start, openRange.end)
        pos++

        var closeRange: TextRange? = null
        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == GlslTokenKind.RBRACE) {
                closeRange = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.RBRACE, closeRange.start, closeRange.end)
                pos++
                break
            }
            val fieldStart = tokens.startAt(pos)
            val attrs = ArrayList<String>()
            while (pos < tokens.size && currentKind() == GlslTokenKind.ATTRIBUTE) {
                attrs.add(parseAttribute())
                skipComments()
            }
            if (pos >= tokens.size || currentKind() == GlslTokenKind.RBRACE) break

            val qualifiers = ArrayList<String>()
            while (pos < tokens.size && currentKind() == GlslTokenKind.QUALIFIER) {
                qualifiers.add(tokens.sliceAt(pos, doc))
                val qr = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.QUALIFIER, qr.start, qr.end)
                pos++
                skipComments()
            }
            if (pos >= tokens.size || currentKind() == GlslTokenKind.RBRACE) break

            // Distinguish WGSL `field: Type,` vs GLSL `Type field;`
            if (pos + 1 < tokens.size && tokens.kindAt(pos + 1) == GlslTokenKind.COLON) {
                val fRange = tokens.rangeAt(pos)
                val fName = intern(tokens.sliceAt(pos, doc))
                cst?.addLeaf(currentKind(), fRange.start, fRange.end)
                pos++
                val colR = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.COLON, colR.start, colR.end)
                pos++
                skipComments()
                val fType = parseTypeSpec()
                val fEnd = if (pos > 0) tokens.endAt(pos - 1) else fRange.end
                if (pos < tokens.size && (currentKind() == GlslTokenKind.COMMA || currentKind() == GlslTokenKind.SEMI)) {
                    val sr = tokens.rangeAt(pos)
                    cst?.addLeaf(currentKind(), sr.start, sr.end)
                    pos++
                }
                fields.add(GlslAstNode.FieldNode(fName, fRange, fType, attrs, TextRange.of(fieldStart, fEnd)))
            } else {
                val fType = parseTypeSpec()
                skipComments()
                if (pos < tokens.size && (currentKind() == GlslTokenKind.IDENTIFIER || currentKind() == GlslTokenKind.KEYWORD)) {
                    val fRange = tokens.rangeAt(pos)
                    val fName = intern(tokens.sliceAt(pos, doc))
                    cst?.addLeaf(currentKind(), fRange.start, fRange.end)
                    pos++
                    consumeBracketsIfAny()
                    val fEnd = if (pos > 0) tokens.endAt(pos - 1) else fRange.end
                    if (pos < tokens.size && currentKind() == GlslTokenKind.SEMI) {
                        val sr = tokens.rangeAt(pos)
                        cst?.addLeaf(GlslTokenKind.SEMI, sr.start, sr.end)
                        pos++
                    }
                    fields.add(GlslAstNode.FieldNode(fName, fRange, fType, attrs, TextRange.of(fieldStart, fEnd)))
                } else {
                    val br = tokens.rangeAt(pos)
                    cst?.addLeaf(currentKind(), br.start, br.end)
                    pos++
                }
            }
        }

        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '{', '}'))
        } else {
            emitError(openRange, "GLSL_UNCLOSED_BRACE", "Unclosed '{' in struct or block")
        }
        return fields
    }

    private fun parseGlslFunction(
        startOffset: Int,
        returnType: String,
        name: String,
        nameRange: TextRange,
        attributes: List<String>
    ): GlslAstNode.FunctionNode {
        cst?.startNode(CST_FUNCTION, startOffset)
        val params = parseParameterList(isWgsl = false)
        skipComments()
        if (pos < tokens.size && currentKind() == GlslTokenKind.LBRACE) {
            consumeBalancedBraces()
        } else if (pos < tokens.size && currentKind() == GlslTokenKind.SEMI) {
            val sr = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.SEMI, sr.start, sr.end)
            pos++
        } else {
            emitError(nameRange, "GLSL_EXPECTED_BODY", "Expected '{' or ';' after function '$name'")
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        val fullRange = TextRange.of(startOffset, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.FUNCTION, "$returnType $name(...) {...}")
        val isEntry = name == "main"
        if (isEntry) exports.add(AstExportRef(name, nameRange))
        return GlslAstNode.FunctionNode(name, nameRange, returnType, params, attributes, isEntry, fullRange)
    }

    private fun parseWgslFunction(startOffset: Int, attributes: List<String>): GlslAstNode.FunctionNode {
        val fnKwRange = tokens.rangeAt(pos)
        cst?.startNode(CST_FUNCTION, startOffset)
        cst?.addLeaf(GlslTokenKind.KEYWORD, fnKwRange.start, fnKwRange.end)
        pos++
        skipComments()

        var name = "<anonymous>"
        var nameRange = fnKwRange
        if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
            nameRange = tokens.rangeAt(pos)
            name = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(GlslTokenKind.IDENTIFIER, nameRange.start, nameRange.end)
            pos++
        } else {
            emitError(fnKwRange, "WGSL_EXPECTED_FN_NAME", "Expected function name after 'fn'")
        }

        skipComments()
        val params = if (pos < tokens.size && currentKind() == GlslTokenKind.LPAREN) {
            parseParameterList(isWgsl = true)
        } else {
            emitError(nameRange, "WGSL_EXPECTED_LPAREN", "Expected '(' in function '$name'")
            emptyList()
        }

        skipComments()
        var returnType = "void"
        if (pos < tokens.size && currentKind() == GlslTokenKind.ARROW) {
            val ar = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.ARROW, ar.start, ar.end)
            pos++
            skipComments()
            while (pos < tokens.size && currentKind() == GlslTokenKind.ATTRIBUTE) {
                parseAttribute()
                skipComments()
            }
            returnType = parseTypeSpec()
        }

        skipComments()
        if (pos < tokens.size && currentKind() == GlslTokenKind.LBRACE) {
            consumeBalancedBraces()
        } else {
            emitError(nameRange, "WGSL_EXPECTED_BODY", "Expected '{' for function '$name'")
        }

        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        val fullRange = TextRange.of(startOffset, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.FUNCTION, "fn $name(...) {...}")
        val isEntry = attributes.any { it.startsWith("@vertex") || it.startsWith("@fragment") || it.startsWith("@compute") }
        if (isEntry) exports.add(AstExportRef(name, nameRange))
        return GlslAstNode.FunctionNode(name, nameRange, returnType, params, attributes, isEntry, fullRange)
    }

    private fun parseParameterList(isWgsl: Boolean): List<GlslAstNode.ParameterNode> {
        val params = ArrayList<GlslAstNode.ParameterNode>()
        if (pos >= tokens.size || currentKind() != GlslTokenKind.LPAREN) return params

        val openRange = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.LPAREN, openRange.start, openRange.end)
        pos++

        var closeRange: TextRange? = null
        while (pos < tokens.size && !abortParsing) {
            skipComments()
            if (pos >= tokens.size) break
            if (currentKind() == GlslTokenKind.RPAREN) {
                closeRange = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.RPAREN, closeRange.start, closeRange.end)
                pos++
                break
            }
            val pStart = tokens.startAt(pos)
            val quals = ArrayList<String>()
            while (pos < tokens.size && (currentKind() == GlslTokenKind.QUALIFIER || currentKind() == GlslTokenKind.ATTRIBUTE)) {
                if (currentKind() == GlslTokenKind.ATTRIBUTE) {
                    quals.add(parseAttribute())
                } else {
                    quals.add(tokens.sliceAt(pos, doc))
                    val qr = tokens.rangeAt(pos)
                    cst?.addLeaf(GlslTokenKind.QUALIFIER, qr.start, qr.end)
                    pos++
                }
                skipComments()
            }
            if (pos >= tokens.size || currentKind() == GlslTokenKind.RPAREN) continue

            if (isWgsl) {
                val pName = tokens.sliceAt(pos, doc)
                val pnr = tokens.rangeAt(pos)
                cst?.addLeaf(currentKind(), pnr.start, pnr.end)
                pos++
                skipComments()
                var pType = ""
                if (pos < tokens.size && currentKind() == GlslTokenKind.COLON) {
                    val cr = tokens.rangeAt(pos)
                    cst?.addLeaf(GlslTokenKind.COLON, cr.start, cr.end)
                    pos++
                    skipComments()
                    pType = parseTypeSpec()
                }
                val pEnd = if (pos > 0) tokens.endAt(pos - 1) else pnr.end
                params.add(GlslAstNode.ParameterNode(pName, pType, quals, TextRange.of(pStart, pEnd)))
            } else {
                val pType = parseTypeSpec()
                skipComments()
                var pName = ""
                if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
                    val pnr = tokens.rangeAt(pos)
                    pName = tokens.sliceAt(pos, doc)
                    cst?.addLeaf(GlslTokenKind.IDENTIFIER, pnr.start, pnr.end)
                    pos++
                    consumeBracketsIfAny()
                }
                val pEnd = if (pos > 0) tokens.endAt(pos - 1) else pStart
                if (pType != "void" || pName.isNotEmpty()) {
                    params.add(GlslAstNode.ParameterNode(pName, pType, quals, TextRange.of(pStart, pEnd)))
                }
            }

            skipComments()
            if (pos < tokens.size && currentKind() == GlslTokenKind.COMMA) {
                val cm = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.COMMA, cm.start, cm.end)
                pos++
            } else if (pos < tokens.size && currentKind() != GlslTokenKind.RPAREN) {
                break
            }
        }

        if (closeRange != null) {
            bracketPairs.add(AstBracketPair(openRange, closeRange, '(', ')'))
        } else {
            emitError(openRange, "GLSL_UNCLOSED_PAREN", "Unclosed '(' in parameter list")
        }
        return params
    }

    private fun parseWgslAlias(startOffset: Int): GlslAstNode.TypeAliasNode {
        val kwRange = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.KEYWORD, kwRange.start, kwRange.end)
        pos++
        skipComments()

        var name = "<alias>"
        var nameRange = kwRange
        if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
            nameRange = tokens.rangeAt(pos)
            name = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(GlslTokenKind.IDENTIFIER, nameRange.start, nameRange.end)
            pos++
        }
        skipComments()
        if (pos < tokens.size && currentKind() == GlslTokenKind.OPERATOR && tokens.sliceAt(pos, doc) == "=") {
            val eqR = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.OPERATOR, eqR.start, eqR.end)
            pos++
        }
        skipComments()
        val target = parseTypeSpec()
        if (pos < tokens.size && currentKind() == GlslTokenKind.SEMI) {
            val sr = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.SEMI, sr.start, sr.end)
            pos++
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        return GlslAstNode.TypeAliasNode(name, nameRange, target, TextRange.of(startOffset, endOff))
    }

    private fun parseWgslOrConstVar(
        startOffset: Int,
        kw: String,
        qualifiers: List<String>,
        attributes: List<String>,
        layoutText: String?
    ): GlslAstNode.GlobalVariableNode {
        val kwRange = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.KEYWORD, kwRange.start, kwRange.end)
        pos++

        val allQuals = ArrayList<String>(qualifiers.size + 1)
        allQuals.add(kw)
        allQuals.addAll(qualifiers)

        // Optional WGSL address space `var<uniform>` / `var<storage, read_write>`
        if (pos < tokens.size && currentKind() == GlslTokenKind.LANGLE) {
            val addrSpace = consumeBalancedAnglesRaw()
            if (addrSpace.isNotEmpty()) allQuals.add(addrSpace)
        }

        skipComments()
        // Check GLSL `const float PI = 3.14;` vs WGSL `var<uniform> ubo: Uniforms;`
        var name = "<var>"
        var nameRange = kwRange
        var typeName = ""
        if (pos + 1 < tokens.size && (tokens.kindAt(pos + 1) == GlslTokenKind.COLON ||
                (tokens.kindAt(pos + 1) == GlslTokenKind.OPERATOR && tokens.sliceAt(pos + 1, doc) == "="))
        ) {
            nameRange = tokens.rangeAt(pos)
            name = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(currentKind(), nameRange.start, nameRange.end)
            pos++
            skipComments()
            if (pos < tokens.size && currentKind() == GlslTokenKind.COLON) {
                val cr = tokens.rangeAt(pos)
                cst?.addLeaf(GlslTokenKind.COLON, cr.start, cr.end)
                pos++
                skipComments()
                typeName = parseTypeSpec()
            }
        } else {
            typeName = parseTypeSpec()
            skipComments()
            if (pos < tokens.size && currentKind() == GlslTokenKind.IDENTIFIER) {
                nameRange = tokens.rangeAt(pos)
                name = intern(tokens.sliceAt(pos, doc))
                cst?.addLeaf(GlslTokenKind.IDENTIFIER, nameRange.start, nameRange.end)
                pos++
            }
        }

        consumeVarInitializerAndArray()
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        return GlslAstNode.GlobalVariableNode(
            name = name,
            nameRange = nameRange,
            typeName = typeName,
            qualifiers = allQuals,
            attributes = attributes,
            layoutText = layoutText,
            isConst = kw == "const" || kw == "override",
            range = TextRange.of(startOffset, endOff)
        )
    }

    private fun parseSimpleDirectiveStatement(startOffset: Int): GlslAstNode.PreprocessorNode {
        val kwRange = tokens.rangeAt(pos)
        val dir = tokens.sliceAt(pos, doc)
        skipToSemiOrBrace()
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else kwRange.end
        val fullRange = TextRange.of(startOffset, endOff)
        return GlslAstNode.PreprocessorNode(dir, doc.slice(fullRange), range = fullRange)
    }

    private fun parseTypeSpec(): String {
        if (pos >= tokens.size) return ""
        val startOffset = tokens.startAt(pos)
        val r = tokens.rangeAt(pos)
        cst?.addLeaf(currentKind(), r.start, r.end)
        pos++
        if (pos < tokens.size && currentKind() == GlslTokenKind.LANGLE) {
            consumeBalancedAnglesRaw()
        }
        consumeBracketsIfAny()
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else r.end
        return doc.text.substring(startOffset, endOff).trim()
    }

    private fun consumeBalancedAnglesRaw(): String {
        if (pos >= tokens.size || currentKind() != GlslTokenKind.LANGLE) return ""
        val openR = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.LANGLE, openR.start, openR.end)
        pos++
        var depth = 1
        val innerStart = openR.end
        var innerEnd = innerStart
        while (pos < tokens.size && depth > 0) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == GlslTokenKind.LANGLE) depth++
            if (k == GlslTokenKind.RANGLE) {
                depth--
                if (depth == 0) {
                    innerEnd = r.start
                    cst?.addLeaf(k, r.start, r.end)
                    pos++
                    break
                }
            }
            innerEnd = r.end
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
        return doc.text.substring(innerStart, innerEnd).trim()
    }

    private fun consumeBalancedParensRaw(): String {
        val openR = tokens.rangeAt(pos)
        cst?.addLeaf(GlslTokenKind.LPAREN, openR.start, openR.end)
        pos++
        var depth = 1
        val innerStart = openR.end
        var innerEnd = innerStart
        var closeR: TextRange? = null
        while (pos < tokens.size && depth > 0) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == GlslTokenKind.LPAREN) depth++
            if (k == GlslTokenKind.RPAREN) {
                depth--
                if (depth == 0) {
                    innerEnd = r.start
                    closeR = r
                    cst?.addLeaf(k, r.start, r.end)
                    pos++
                    break
                }
            }
            innerEnd = r.end
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
        if (closeR != null) {
            bracketPairs.add(AstBracketPair(openR, closeR, '(', ')'))
        } else {
            emitError(openR, "GLSL_UNCLOSED_PAREN", "Unclosed '('")
        }
        return doc.text.substring(innerStart, innerEnd).trim()
    }

    private fun consumeBalancedBraces() {
        val openR = tokens.rangeAt(pos)
        val braceStack = ArrayList<TextRange>()
        braceStack.add(openR)
        cst?.addLeaf(GlslTokenKind.LBRACE, openR.start, openR.end)
        pos++

        while (pos < tokens.size && braceStack.isNotEmpty()) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            when (k) {
                GlslTokenKind.LBRACE -> {
                    braceStack.add(r)
                    cst?.addLeaf(k, r.start, r.end)
                }
                GlslTokenKind.RBRACE -> {
                    val matchOpen = braceStack.removeAt(braceStack.size - 1)
                    bracketPairs.add(AstBracketPair(matchOpen, r, '{', '}'))
                    cst?.addLeaf(k, r.start, r.end)
                }
                GlslTokenKind.LPAREN -> {
                    consumeBalancedParensRaw()
                    continue
                }
                GlslTokenKind.LBRACKET -> {
                    consumeBracketsIfAny()
                    continue
                }
                GlslTokenKind.LINE_COMMENT, GlslTokenKind.BLOCK_COMMENT -> {
                    skipComments()
                    continue
                }
                else -> cst?.addLeaf(k, r.start, r.end)
            }
            pos++
        }
        if (braceStack.isNotEmpty()) {
            emitError(braceStack.first(), "GLSL_UNCLOSED_BRACE", "Unclosed '{' in function body")
        }
    }

    private fun consumeBracketsIfAny() {
        while (pos < tokens.size && currentKind() == GlslTokenKind.LBRACKET) {
            val openR = tokens.rangeAt(pos)
            cst?.addLeaf(GlslTokenKind.LBRACKET, openR.start, openR.end)
            pos++
            var closeR: TextRange? = null
            while (pos < tokens.size) {
                val k = currentKind()
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                if (k == GlslTokenKind.RBRACKET) {
                    closeR = r
                    break
                }
            }
            if (closeR != null) {
                bracketPairs.add(AstBracketPair(openR, closeR, '[', ']'))
            } else {
                emitError(openR, "GLSL_UNCLOSED_BRACKET", "Unclosed '['")
                break
            }
        }
    }

    private fun consumeVarInitializerAndArray() {
        while (pos < tokens.size && !abortParsing) {
            val k = currentKind()
            if (k == GlslTokenKind.SEMI) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                return
            }
            if (k == GlslTokenKind.RBRACE) return
            if (k == GlslTokenKind.LBRACE) {
                consumeBalancedBraces()
                continue
            }
            if (k == GlslTokenKind.LPAREN) {
                consumeBalancedParensRaw()
                continue
            }
            if (k == GlslTokenKind.LBRACKET) {
                consumeBracketsIfAny()
                continue
            }
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
    }

    private fun skipToSemiOrBrace() {
        while (pos < tokens.size) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == GlslTokenKind.SEMI) {
                cst?.addLeaf(k, r.start, r.end)
                pos++
                return
            }
            if (k == GlslTokenKind.RBRACE) return
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
    }

    private fun isFollowedByLBraceAfterIdent(idx: Int): Boolean {
        var j = idx + 1
        while (j < tokens.size && (tokens.kindAt(j) == GlslTokenKind.LINE_COMMENT ||
                tokens.kindAt(j) == GlslTokenKind.BLOCK_COMMENT)
        ) {
            j++
        }
        return j < tokens.size && tokens.kindAt(j) == GlslTokenKind.LBRACE
    }

    private fun skipComments() {
        while (pos < tokens.size) {
            val k = currentKind()
            if (k != GlslTokenKind.LINE_COMMENT && k != GlslTokenKind.BLOCK_COMMENT) break
            val r = tokens.rangeAt(pos)
            if ((tokens.flagsAt(pos) and GlslTokenKind.FLAG_UNTERMINATED) != 0) {
                emitError(r, "GLSL_UNTERMINATED_COMMENT", "Unterminated block comment")
            }
            val isBlock = k == GlslTokenKind.BLOCK_COMMENT
            if (isBlock) addFoldingIfMultiline(r, AstFoldingKind.COMMENT, "/* ... */")
            comments.add(GlslAstNode.CommentNode(tokens.sliceAt(pos, doc), isBlock, r))
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }
    }

    private fun intern(s: String): String =
        options.symbolInterner?.intern(s) ?: s

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else GlslTokenKind.EOF

    private fun emitError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
        if (!options.errorRecovery) {
            abortParsing = true
        }
    }

    private fun addFoldingIfMultiline(range: TextRange, kind: AstFoldingKind, placeholder: String) {
        val startLine = doc.positionAt(range.start).line
        val endLine = doc.positionAt(range.end).line
        if (endLine > startLine) {
            foldingRanges.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
        }
    }

    private fun buildStructuralInfo(decls: List<GlslAstNode>): AstStructuralInfo {
        val symbols = ArrayList<AstOutlineSymbol>()
        for (d in decls) {
            when (d) {
                is GlslAstNode.PreprocessorNode -> {
                    if (d.directive == "define" && d.definedName != null) {
                        symbols.add(
                            AstOutlineSymbol(
                                name = d.definedName,
                                detail = "#define",
                                kind = AstOutlineSymbolKind.CONSTANT,
                                range = d.range,
                                selectionRange = d.range
                            )
                        )
                    }
                }
                is GlslAstNode.StructNode -> {
                    val fieldSyms = d.fields.map { f ->
                        AstOutlineSymbol(
                            name = f.name,
                            detail = f.typeName,
                            kind = AstOutlineSymbolKind.FIELD,
                            range = f.range,
                            selectionRange = f.nameRange
                        )
                    }
                    symbols.add(
                        AstOutlineSymbol(
                            name = d.name,
                            detail = "struct",
                            kind = AstOutlineSymbolKind.STRUCT,
                            range = d.range,
                            selectionRange = d.nameRange,
                            children = fieldSyms
                        )
                    )
                }
                is GlslAstNode.InterfaceBlockNode -> {
                    val fieldSyms = d.fields.map { f ->
                        AstOutlineSymbol(
                            name = f.name,
                            detail = f.typeName,
                            kind = AstOutlineSymbolKind.FIELD,
                            range = f.range,
                            selectionRange = f.nameRange
                        )
                    }
                    symbols.add(
                        AstOutlineSymbol(
                            name = d.blockName,
                            detail = d.layoutText ?: d.qualifier,
                            kind = AstOutlineSymbolKind.NAMESPACE,
                            range = d.range,
                            selectionRange = d.nameRange,
                            children = fieldSyms
                        )
                    )
                }
                is GlslAstNode.FunctionNode -> {
                    val sig = "(${d.parameters.joinToString(", ") { "${it.typeName} ${it.name}".trim() }}) -> ${d.returnType}"
                    symbols.add(
                        AstOutlineSymbol(
                            name = d.name,
                            detail = sig,
                            kind = AstOutlineSymbolKind.FUNCTION,
                            range = d.range,
                            selectionRange = d.nameRange
                        )
                    )
                }
                is GlslAstNode.GlobalVariableNode -> {
                    val detail = buildString {
                        if (d.qualifiers.isNotEmpty()) append(d.qualifiers.joinToString(" ")).append(' ')
                        append(d.typeName)
                    }.trim().ifEmpty { null }
                    symbols.add(
                        AstOutlineSymbol(
                            name = d.name,
                            detail = detail,
                            kind = if (d.isConst) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE,
                            range = d.range,
                            selectionRange = d.nameRange
                        )
                    )
                }
                is GlslAstNode.TypeAliasNode -> {
                    symbols.add(
                        AstOutlineSymbol(
                            name = d.name,
                            detail = d.targetType,
                            kind = AstOutlineSymbolKind.INTERFACE,
                            range = d.range,
                            selectionRange = d.nameRange
                        )
                    )
                }
                else -> Unit
            }
        }
        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = symbols,
            imports = imports,
            exports = exports
        )
    }

    private companion object {
        const val CST_PROGRAM: Int = 100
        const val CST_STRUCT: Int = 101
        const val CST_BLOCK_DECL: Int = 102
        const val CST_FUNCTION: Int = 103
    }
}
