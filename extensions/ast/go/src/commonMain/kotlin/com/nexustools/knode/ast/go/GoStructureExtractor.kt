package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Extracts imports, exported symbols, outline hierarchy, folding ranges, and bracket pairs for Go.
 */
internal object GoStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val exports = ArrayList<AstExportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                val k = tokens.kindAt(i)
                if (k == GoTokenKind.BLOCK_COMMENT && (tokens.flagsAt(i) and GoTokenKind.FLAG_MULTILINE) != 0) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "/* ... */", folding)
                }
            }
        }

        if (program != null) {
            for (node in program.children) {
                when (node) {
                    is GoAstNode.PackageClause -> {
                        outline.add(
                            AstOutlineSymbol(
                                name = node.name,
                                detail = "package",
                                kind = AstOutlineSymbolKind.PACKAGE,
                                range = node.range,
                                selectionRange = node.nameRange
                            )
                        )
                    }
                    is GoAstNode.ImportDecl -> {
                        for (spec in node.specs) {
                            imports.add(
                                AstImportRef(
                                    specifier = spec.path,
                                    range = spec.range,
                                    alias = spec.alias,
                                    isWildcard = spec.isDotImport
                                )
                            )
                        }
                        if (node.isGrouped) {
                            addFoldIfMultiline(doc, node.range, AstFoldingKind.IMPORTS, "import (...)", folding)
                        }
                    }
                    is GoAstNode.FuncDecl -> {
                        val recvText = node.receiver?.typeRef?.let { formatType(it) }
                        val symKind = if (node.isMethod) AstOutlineSymbolKind.METHOD else AstOutlineSymbolKind.FUNCTION
                        outline.add(
                            AstOutlineSymbol(
                                name = node.name,
                                detail = recvText?.let { "($it)" } ?: "func",
                                kind = symKind,
                                range = node.range,
                                selectionRange = node.nameRange
                            )
                        )
                        if (node.isExported && !node.isMethod) {
                            exports.add(AstExportRef(node.name, node.range))
                        }
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "{...}", folding)
                        node.body?.let { collectNestedBlockFolds(doc, it, folding) }
                    }
                    is GoAstNode.TypeDecl -> {
                        for (spec in node.specs) {
                            val children = ArrayList<AstOutlineSymbol>()
                            val symKind = when (val t = spec.typeRef) {
                                is GoAstNode.StructTypeNode -> {
                                    for (field in t.fields) {
                                        for (idx in field.names.indices) {
                                            children.add(
                                                AstOutlineSymbol(
                                                    name = field.names[idx],
                                                    detail = field.typeRef?.let { formatType(it) },
                                                    kind = AstOutlineSymbolKind.FIELD,
                                                    range = field.range,
                                                    selectionRange = field.nameRanges[idx]
                                                )
                                            )
                                        }
                                    }
                                    addFoldIfMultiline(doc, spec.range, AstFoldingKind.CLASS, "{...}", folding)
                                    AstOutlineSymbolKind.STRUCT
                                }
                                is GoAstNode.InterfaceTypeNode -> {
                                    for (m in t.members) {
                                        val mName = m.name ?: continue
                                        val mSel = m.nameRange ?: m.range
                                        children.add(
                                            AstOutlineSymbol(
                                                name = mName,
                                                detail = "method",
                                                kind = AstOutlineSymbolKind.METHOD,
                                                range = m.range,
                                                selectionRange = mSel
                                            )
                                        )
                                    }
                                    addFoldIfMultiline(doc, spec.range, AstFoldingKind.CLASS, "{...}", folding)
                                    AstOutlineSymbolKind.INTERFACE
                                }
                                else -> AstOutlineSymbolKind.TYPE_PARAMETER
                            }
                            outline.add(
                                AstOutlineSymbol(
                                    name = spec.name,
                                    detail = if (spec.isAlias) "alias" else "type",
                                    kind = symKind,
                                    range = spec.range,
                                    selectionRange = spec.nameRange,
                                    children = children
                                )
                            )
                            if (spec.isExported) {
                                exports.add(AstExportRef(spec.name, spec.range))
                            }
                        }
                    }
                    is GoAstNode.VarOrConstDecl -> {
                        for (spec in node.specs) {
                            val symKind = if (spec.isConst) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE
                            for (i in spec.names.indices) {
                                val name = spec.names[i]
                                outline.add(
                                    AstOutlineSymbol(
                                        name = name,
                                        detail = spec.typeRef?.let { formatType(it) },
                                        kind = symKind,
                                        range = spec.range,
                                        selectionRange = spec.nameRanges[i]
                                    )
                                )
                                if (name.firstOrNull()?.isUpperCase() == true) {
                                    exports.add(AstExportRef(name, spec.range))
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }
        }

        return AstStructuralInfo(
            foldingRanges = folding,
            bracketPairs = brackets,
            outlineSymbols = outline,
            imports = imports,
            exports = exports
        )
    }

    private fun collectNestedBlockFolds(
        doc: SourceDocument,
        block: GoAstNode.BlockStmt,
        out: MutableList<AstFoldingRange>
    ) {
        for (stmt in block.statements) {
            when (stmt) {
                is GoAstNode.BlockStmt -> {
                    addFoldIfMultiline(doc, stmt.range, AstFoldingKind.BLOCK, "{...}", out)
                    collectNestedBlockFolds(doc, stmt, out)
                }
                is GoAstNode.IfStmt -> {
                    addFoldIfMultiline(doc, stmt.thenBranch.range, AstFoldingKind.BLOCK, "{...}", out)
                    collectNestedBlockFolds(doc, stmt.thenBranch, out)
                    when (val e = stmt.elseBranch) {
                        is GoAstNode.BlockStmt -> {
                            addFoldIfMultiline(doc, e.range, AstFoldingKind.BLOCK, "{...}", out)
                            collectNestedBlockFolds(doc, e, out)
                        }
                        is GoAstNode.IfStmt -> {
                            addFoldIfMultiline(doc, e.thenBranch.range, AstFoldingKind.BLOCK, "{...}", out)
                            collectNestedBlockFolds(doc, e.thenBranch, out)
                        }
                        else -> {}
                    }
                }
                is GoAstNode.ForStmt -> {
                    addFoldIfMultiline(doc, stmt.body.range, AstFoldingKind.BLOCK, "{...}", out)
                    collectNestedBlockFolds(doc, stmt.body, out)
                }
                is GoAstNode.SwitchStmt -> {
                    addFoldIfMultiline(doc, stmt.range, AstFoldingKind.BLOCK, "{...}", out)
                }
                is GoAstNode.SelectStmt -> {
                    addFoldIfMultiline(doc, stmt.range, AstFoldingKind.BLOCK, "{...}", out)
                }
                else -> {}
            }
        }
    }

    private fun addFoldIfMultiline(
        doc: SourceDocument,
        range: TextRange,
        kind: AstFoldingKind,
        placeholder: String,
        out: MutableList<AstFoldingRange>
    ) {
        if (range.isEmpty) return
        val startLine = doc.positionAt(range.start).line
        val endLine = doc.positionAt((range.end - 1).coerceAtLeast(range.start)).line
        if (endLine > startLine) {
            out.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
        }
    }

    private fun extractBrackets(tokens: TokenBuffer): List<AstBracketPair> {
        val pairs = ArrayList<AstBracketPair>()
        val stackIdx = IntArray(64)
        var top = 0
        var stackArr = stackIdx

        for (i in 0 until tokens.size) {
            when (tokens.kindAt(i)) {
                GoTokenKind.LPAREN, GoTokenKind.LBRACK, GoTokenKind.LBRACE -> {
                    if (top == stackArr.size) stackArr = stackArr.copyOf(stackArr.size shl 1)
                    stackArr[top++] = i
                }
                GoTokenKind.RPAREN, GoTokenKind.RBRACK, GoTokenKind.RBRACE -> {
                    if (top > 0) {
                        val openIdx = stackArr[top - 1]
                        val openKind = tokens.kindAt(openIdx)
                        val closeKind = tokens.kindAt(i)
                        if (matchesBracket(openKind, closeKind)) {
                            top--
                            pairs.add(
                                AstBracketPair(
                                    openRange = tokens.rangeAt(openIdx),
                                    closeRange = tokens.rangeAt(i),
                                    openChar = bracketChar(openKind),
                                    closeChar = bracketChar(closeKind)
                                )
                            )
                        }
                    }
                }
            }
        }
        return pairs
    }

    private fun matchesBracket(open: Int, close: Int): Boolean = when (open) {
        GoTokenKind.LPAREN -> close == GoTokenKind.RPAREN
        GoTokenKind.LBRACK -> close == GoTokenKind.RBRACK
        GoTokenKind.LBRACE -> close == GoTokenKind.RBRACE
        else -> false
    }

    private fun bracketChar(kind: Int): Char = when (kind) {
        GoTokenKind.LPAREN -> '('
        GoTokenKind.RPAREN -> ')'
        GoTokenKind.LBRACK -> '['
        GoTokenKind.RBRACK -> ']'
        GoTokenKind.LBRACE -> '{'
        GoTokenKind.RBRACE -> '}'
        else -> ' '
    }

    private fun formatType(typeRef: GoAstNode.TypeRefNode): String = when (typeRef) {
        is GoAstNode.NamedTypeNode -> buildString {
            if (typeRef.qualifier != null) append(typeRef.qualifier).append('.')
            append(typeRef.name)
            if (typeRef.typeArgs.isNotEmpty()) {
                append('[')
                append(typeRef.typeArgs.joinToString(", ") { formatType(it) })
                append(']')
            }
        }
        is GoAstNode.PointerTypeNode -> "*${formatType(typeRef.element)}"
        is GoAstNode.SliceTypeNode -> "[]${formatType(typeRef.element)}"
        is GoAstNode.ArrayTypeNode -> "[...]${formatType(typeRef.element)}"
        is GoAstNode.MapTypeNode -> "map[${formatType(typeRef.keyType)}]${formatType(typeRef.valueType)}"
        is GoAstNode.ChanTypeNode -> when (typeRef.direction) {
            "send" -> "chan<- ${formatType(typeRef.element)}"
            "recv" -> "<-chan ${formatType(typeRef.element)}"
            else -> "chan ${formatType(typeRef.element)}"
        }
        is GoAstNode.FuncTypeNode -> "func(...)"
        is GoAstNode.StructTypeNode -> "struct{...}"
        is GoAstNode.InterfaceTypeNode -> "interface{...}"
        is GoAstNode.UnionTypeNode -> (if (typeRef.isTilde) "~" else "") + typeRef.terms.joinToString(" | ") { formatType(it) }
    }
}
