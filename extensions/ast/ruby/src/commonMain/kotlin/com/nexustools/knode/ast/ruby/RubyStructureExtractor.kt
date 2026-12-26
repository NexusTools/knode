package com.nexustools.knode.ast.ruby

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
 * Extracts Ruby outline symbols, requires, exports, folding ranges, and bracket pairs.
 */
internal object RubyStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val exports = ArrayList<AstExportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                val k = tokens.kindAt(i)
                if (k == RubyTokenKind.DOC_BLOCK || k == RubyTokenKind.HEREDOC_BODY) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "...", folding)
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
                is RubyAstNode.RequireStmt -> {
                    imports.add(AstImportRef(node.specifier, node.range))
                }
                is RubyAstNode.ModuleDecl -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    collectNodes(doc, node.body, children, imports, exports, folding, topLevel = false)
                    outlineOut.add(AstOutlineSymbol(node.name, "module", AstOutlineSymbolKind.MODULE, node.range, node.nameRange, children))
                    if (topLevel) exports.add(AstExportRef(node.name, node.range))
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "module ... end", folding)
                }
                is RubyAstNode.ClassDecl -> {
                    val children = ArrayList<AstOutlineSymbol>()
                    collectNodes(doc, node.body, children, imports, exports, folding, topLevel = false)
                    val label = if (node.isSingleton) "class << self" else node.name
                    outlineOut.add(
                        AstOutlineSymbol(
                            label,
                            node.superclass?.let { "< $it" } ?: "class",
                            AstOutlineSymbolKind.CLASS,
                            node.range,
                            node.nameRange,
                            children
                        )
                    )
                    if (topLevel && !node.isSingleton) exports.add(AstExportRef(node.name, node.range))
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.CLASS, "class ... end", folding)
                }
                is RubyAstNode.DefDecl -> {
                    val displayName = if (node.receiver != null) "${node.receiver}.${node.name}" else node.name
                    val symKind = if (topLevel && node.receiver == null) AstOutlineSymbolKind.FUNCTION else AstOutlineSymbolKind.METHOD
                    outlineOut.add(AstOutlineSymbol(displayName, if (node.isEndless) "endless" else "def", symKind, node.range, node.nameRange))
                    if (topLevel) exports.add(AstExportRef(displayName, node.range))
                    addFoldIfMultiline(doc, node.range, AstFoldingKind.FUNCTION, "def ... end", folding)
                }
                is RubyAstNode.AttrDecl -> {
                    for (n in node.names) {
                        outlineOut.add(AstOutlineSymbol(n, node.accessorKind, AstOutlineSymbolKind.PROPERTY, node.range, node.range))
                    }
                }
                is RubyAstNode.ConstantAssign -> {
                    outlineOut.add(AstOutlineSymbol(node.name, "const", AstOutlineSymbolKind.CONSTANT, node.range, node.nameRange))
                    if (topLevel) exports.add(AstExportRef(node.name, node.range))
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
                RubyTokenKind.LPAREN, RubyTokenKind.LBRACK, RubyTokenKind.LBRACE -> {
                    if (top == stack.size) stack = stack.copyOf(stack.size shl 1)
                    stack[top++] = i
                }
                RubyTokenKind.RPAREN, RubyTokenKind.RBRACK, RubyTokenKind.RBRACE -> {
                    if (top > 0) {
                        val openIdx = stack[top - 1]
                        val ok = tokens.kindAt(openIdx)
                        val ck = tokens.kindAt(i)
                        if ((ok == RubyTokenKind.LPAREN && ck == RubyTokenKind.RPAREN) ||
                            (ok == RubyTokenKind.LBRACK && ck == RubyTokenKind.RBRACK) ||
                            (ok == RubyTokenKind.LBRACE && ck == RubyTokenKind.RBRACE)
                        ) {
                            top--
                            pairs.add(
                                AstBracketPair(
                                    tokens.rangeAt(openIdx),
                                    tokens.rangeAt(i),
                                    when (ok) { RubyTokenKind.LPAREN -> '('; RubyTokenKind.LBRACK -> '['; else -> '{' },
                                    when (ck) { RubyTokenKind.RPAREN -> ')'; RubyTokenKind.RBRACK -> ']'; else -> '}' }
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
