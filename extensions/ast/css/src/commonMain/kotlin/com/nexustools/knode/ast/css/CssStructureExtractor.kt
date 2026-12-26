package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Extracts CSS Level 4, SCSS, and GenericUI backend directive outline symbols,
 * imports (`@use`/`@forward`/`@import`), exports (`@mixin`/`$var`/`@forward`),
 * folding ranges, and bracket pairs.
 */
internal object CssStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val exports = ArrayList<AstExportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                if (tokens.kindAt(i) == CssTokenKind.BLOCK_COMMENT &&
                    (tokens.flagsAt(i) and CssTokenKind.FLAG_MULTILINE) != 0
                ) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "/* ... */", folding)
                }
            }
        }

        if (program != null) {
            collectNodes(doc, program.children, outline, imports, exports, folding, topLevel = true)
        }

        return AstStructuralInfo(folding, brackets, outline, imports, exports)
    }

    private fun collectNodes(
        doc: SourceDocument,
        nodes: List<AstNode>,
        outlineOut: MutableList<AstOutlineSymbol>,
        imports: MutableList<AstImportRef>,
        exports: MutableList<AstExportRef>,
        folding: MutableList<AstFoldingRange>,
        topLevel: Boolean
    ) {
        for (node in nodes) {
            when (node) {
                is CssAstNode.UseDirectiveNode -> {
                    imports.add(AstImportRef(node.specifier, node.range, alias = node.namespaceAlias, isWildcard = node.namespaceAlias == "*"))
                }
                is CssAstNode.ImportDirectiveNode -> {
                    imports.add(AstImportRef(node.specifier, node.range))
                }
                is CssAstNode.ForwardDirectiveNode -> {
                    imports.add(AstImportRef(node.specifier, node.range))
                    exports.add(AstExportRef(node.prefix ?: "*", node.range, sourceSpecifier = node.specifier))
                }
                is CssAstNode.BackendDirectiveNode -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    collectNodes(doc, node.body, children, imports, exports, folding, topLevel = false)
                    val label = if (node.directiveName == "backend") {
                        "@backend(${node.targets.joinToString(", ")})"
                    } else {
                        "@${node.directiveName}"
                    }
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = label,
                            detail = "GenericUI backend: ${node.targets.joinToString(", ")}",
                            kind = AstOutlineSymbolKind.SECTION,
                            range = node.range,
                            selectionRange = node.range,
                            children = children
                        )
                    )
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.REGION, "$label { ... }", folding)
                }
                is CssAstNode.AtRuleNode -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    node.body?.let { collectNodes(doc, it, children, imports, exports, folding, topLevel = false) }
                    val label = if (node.prelude.isNotEmpty()) "@${node.name} ${node.prelude}" else "@${node.name}"
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = label,
                            detail = "@${node.name}",
                            kind = AstOutlineSymbolKind.MODULE,
                            range = node.range,
                            selectionRange = node.range,
                            children = children
                        )
                    )
                    if (node.body != null) {
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.REGION, "@${node.name} { ... }", folding)
                    }
                }
                is CssAstNode.MixinDeclNode -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    collectNodes(doc, node.body, children, imports, exports, folding, topLevel = false)
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = "@mixin(${node.params.joinToString(", ")})",
                            kind = AstOutlineSymbolKind.FUNCTION,
                            range = node.range,
                            selectionRange = node.nameRange,
                            children = children
                        )
                    )
                    if (topLevel) exports.add(AstExportRef(node.name, node.range))
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "@mixin ${node.name} { ... }", folding)
                }
                is CssAstNode.VariableDeclNode -> {
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = node.name,
                            detail = node.value,
                            kind = AstOutlineSymbolKind.VARIABLE,
                            range = node.range,
                            selectionRange = node.nameRange
                        )
                    )
                    if (topLevel) exports.add(AstExportRef(node.name, node.range))
                }
                is CssAstNode.RuleSetNode -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    for (decl in node.declarations) {
                        if (decl.isCustomProperty) {
                            children.add(
                                AstOutlineSymbol(
                                    name = decl.property,
                                    detail = decl.value,
                                    kind = AstOutlineSymbolKind.PROPERTY,
                                    range = decl.range,
                                    selectionRange = decl.propertyRange
                                )
                            )
                        }
                    }
                    collectNodes(doc, node.nestedNodes, children, imports, exports, folding, topLevel = false)
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = node.selectorText,
                            detail = "${node.declarations.size} declarations",
                            kind = AstOutlineSymbolKind.RULE,
                            range = node.range,
                            selectionRange = node.selectorRange,
                            children = children
                        )
                    )
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.BLOCK, "{...}", folding)
                }
                is CssAstNode.DeclarationNode -> {
                    outlineOut.add(
                        AstOutlineSymbol(
                            name = node.property,
                            detail = node.value,
                            kind = AstOutlineSymbolKind.PROPERTY,
                            range = node.range,
                            selectionRange = node.propertyRange
                        )
                    )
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
        if (endLine > startLine) out.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
    }

    private fun extractBrackets(tokens: TokenBuffer): List<AstBracketPair> {
        val pairs = ArrayList<AstBracketPair>()
        var stack = IntArray(64)
        var top = 0
        for (i in 0 until tokens.size) {
            when (tokens.kindAt(i)) {
                CssTokenKind.LPAREN, CssTokenKind.LBRACK, CssTokenKind.LBRACE -> {
                    if (top == stack.size) stack = stack.copyOf(stack.size shl 1)
                    stack[top++] = i
                }
                CssTokenKind.RPAREN, CssTokenKind.RBRACK, CssTokenKind.RBRACE -> {
                    if (top > 0) {
                        val openIdx = stack[top - 1]
                        val ok = tokens.kindAt(openIdx)
                        val ck = tokens.kindAt(i)
                        if ((ok == CssTokenKind.LPAREN && ck == CssTokenKind.RPAREN) ||
                            (ok == CssTokenKind.LBRACK && ck == CssTokenKind.RBRACK) ||
                            (ok == CssTokenKind.LBRACE && ck == CssTokenKind.RBRACE)
                        ) {
                            top--
                            pairs.add(
                                AstBracketPair(
                                    tokens.rangeAt(openIdx),
                                    tokens.rangeAt(i),
                                    when (ok) { CssTokenKind.LPAREN -> '('; CssTokenKind.LBRACK -> '['; else -> '{' },
                                    when (ck) { CssTokenKind.RPAREN -> ')'; CssTokenKind.RBRACK -> ']'; else -> '}' }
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
