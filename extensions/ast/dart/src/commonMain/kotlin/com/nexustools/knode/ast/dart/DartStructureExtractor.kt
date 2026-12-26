package com.nexustools.knode.ast.dart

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
 * Extracts Dart structural outline, imports, exports, folding ranges, and bracket pairs.
 */
internal object DartStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val exports = ArrayList<AstExportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                val k = tokens.kindAt(i)
                if ((k == DartTokenKind.BLOCK_COMMENT || k == DartTokenKind.DOC_COMMENT) &&
                    (tokens.flagsAt(i) and DartTokenKind.FLAG_MULTILINE) != 0
                ) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "/* ... */", folding)
                }
            }
        }

        if (program != null) {
            var firstImportRange: TextRange? = null
            var lastImportRange: TextRange? = null

            for (node in program.children) {
                when (node) {
                    is DartAstNode.ImportDirective -> {
                        imports.add(
                            AstImportRef(
                                specifier = node.uri,
                                range = node.range,
                                alias = node.alias,
                                isWildcard = node.alias == null && node.showNames.isEmpty()
                            )
                        )
                        if (firstImportRange == null) firstImportRange = node.range
                        lastImportRange = node.range
                    }
                    is DartAstNode.ExportDirective -> {
                        exports.add(
                            AstExportRef(
                                name = node.showNames.firstOrNull() ?: "*",
                                range = node.range,
                                sourceSpecifier = node.uri
                            )
                        )
                    }
                    is DartAstNode.ClassDecl -> {
                        val children = extractMemberSymbols(doc, node.members, folding)
                        val detail = if (node.modifiers.isEmpty()) "class" else node.modifiers.joinToString(" ")
                        outline.add(AstOutlineSymbol(node.name, detail, AstOutlineSymbolKind.CLASS, node.range, node.nameRange, children))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "{...}", folding)
                    }
                    is DartAstNode.MixinDecl -> {
                        val children = extractMemberSymbols(doc, node.members, folding)
                        outline.add(AstOutlineSymbol(node.name, "mixin", AstOutlineSymbolKind.TRAIT, node.range, node.nameRange, children))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "{...}", folding)
                    }
                    is DartAstNode.ExtensionDecl -> {
                        val children = extractMemberSymbols(doc, node.members, folding)
                        val label = node.name ?: "<unnamed extension>"
                        outline.add(
                            AstOutlineSymbol(
                                label,
                                "extension",
                                AstOutlineSymbolKind.CLASS,
                                node.range,
                                node.nameRange ?: node.range,
                                children
                            )
                        )
                        if (node.name != null && !node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "{...}", folding)
                    }
                    is DartAstNode.ExtensionTypeDecl -> {
                        val children = extractMemberSymbols(doc, node.members, folding)
                        outline.add(AstOutlineSymbol(node.name, "extension type", AstOutlineSymbolKind.STRUCT, node.range, node.nameRange, children))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "{...}", folding)
                    }
                    is DartAstNode.EnumDecl -> {
                        val children = ArrayList<AstOutlineSymbol>()
                        for (c in node.constants) {
                            children.add(AstOutlineSymbol(c.name, null, AstOutlineSymbolKind.ENUM_MEMBER, c.range, c.nameRange))
                        }
                        children.addAll(extractMemberSymbols(doc, node.members, folding))
                        outline.add(AstOutlineSymbol(node.name, "enum", AstOutlineSymbolKind.ENUM, node.range, node.nameRange, children))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "{...}", folding)
                    }
                    is DartAstNode.TypedefDecl -> {
                        outline.add(AstOutlineSymbol(node.name, "typedef", AstOutlineSymbolKind.TYPE_PARAMETER, node.range, node.nameRange))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                    }
                    is DartAstNode.FunctionDecl -> {
                        outline.add(
                            AstOutlineSymbol(
                                node.name,
                                node.generatorKind ?: if (node.isGetter) "get" else if (node.isSetter) "set" else "fn",
                                AstOutlineSymbolKind.FUNCTION,
                                node.range,
                                node.nameRange
                            )
                        )
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "{...}", folding)
                    }
                    is DartAstNode.VariableDecl -> {
                        val kind = if (node.isConst) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE
                        outline.add(AstOutlineSymbol(node.name, null, kind, node.range, node.nameRange))
                        if (!node.name.startsWith("_")) exports.add(AstExportRef(node.name, node.range))
                    }
                    else -> {}
                }
            }

            if (firstImportRange != null && lastImportRange != null) {
                addFoldIfMultiline(doc, firstImportRange.merge(lastImportRange), AstFoldingKind.IMPORTS, "imports...", folding)
            }
        }

        return AstStructuralInfo(folding, brackets, outline, imports, exports)
    }

    private fun extractMemberSymbols(
        doc: SourceDocument,
        members: List<DartAstNode>,
        folding: MutableList<AstFoldingRange>
    ): List<AstOutlineSymbol> {
        val out = ArrayList<AstOutlineSymbol>()
        for (m in members) {
            when (m) {
                is DartAstNode.FunctionDecl -> {
                    val symKind = if (m.isGetter || m.isSetter) AstOutlineSymbolKind.PROPERTY else AstOutlineSymbolKind.METHOD
                    out.add(AstOutlineSymbol(m.name, m.generatorKind, symKind, m.range, m.nameRange))
                    addFoldIfMultiline(doc, m.range, AstFoldingKind.FUNCTION, "{...}", folding)
                }
                is DartAstNode.ConstructorDecl -> {
                    val label = if (m.constructorName != null) "${m.className}.${m.constructorName}" else m.className
                    out.add(AstOutlineSymbol(label, if (m.isFactory) "factory" else "ctor", AstOutlineSymbolKind.CONSTRUCTOR, m.range, m.nameRange))
                    addFoldIfMultiline(doc, m.range, AstFoldingKind.FUNCTION, "{...}", folding)
                }
                is DartAstNode.VariableDecl -> {
                    out.add(AstOutlineSymbol(m.name, if (m.isLate) "late" else null, AstOutlineSymbolKind.FIELD, m.range, m.nameRange))
                }
                else -> {}
            }
        }
        return out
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
        if (endLine > startLine) out.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
    }

    private fun extractBrackets(tokens: TokenBuffer): List<AstBracketPair> {
        val pairs = ArrayList<AstBracketPair>()
        var stack = IntArray(64)
        var top = 0
        for (i in 0 until tokens.size) {
            when (tokens.kindAt(i)) {
                DartTokenKind.LPAREN, DartTokenKind.LBRACK, DartTokenKind.LBRACE -> {
                    if (top == stack.size) stack = stack.copyOf(stack.size shl 1)
                    stack[top++] = i
                }
                DartTokenKind.RPAREN, DartTokenKind.RBRACK, DartTokenKind.RBRACE -> {
                    if (top > 0) {
                        val openIdx = stack[top - 1]
                        val ok = tokens.kindAt(openIdx)
                        val ck = tokens.kindAt(i)
                        if ((ok == DartTokenKind.LPAREN && ck == DartTokenKind.RPAREN) ||
                            (ok == DartTokenKind.LBRACK && ck == DartTokenKind.RBRACK) ||
                            (ok == DartTokenKind.LBRACE && ck == DartTokenKind.RBRACE)
                        ) {
                            top--
                            pairs.add(
                                AstBracketPair(
                                    tokens.rangeAt(openIdx),
                                    tokens.rangeAt(i),
                                    when (ok) { DartTokenKind.LPAREN -> '('; DartTokenKind.LBRACK -> '['; else -> '{' },
                                    when (ck) { DartTokenKind.RPAREN -> ')'; DartTokenKind.RBRACK -> ']'; else -> '}' }
                                )
                            )
                        }
                    }
                }
            }
        }
        return pairs
    }
}
