package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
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
 * Extracts HTML/XML/SVG element outline hierarchy (including SVG `<svg>`, `<g>`, `<path id>`, `<defs>`),
 * stylesheet/script/use imports, tag folding ranges, and `<` / `>` bracket pairs.
 */
internal object HtmlStructureExtractor {

    fun extract(doc: SourceDocument, program: AstProgram?, tokens: TokenBuffer?): AstStructuralInfo {
        val folding = ArrayList<AstFoldingRange>()
        val outline = ArrayList<AstOutlineSymbol>()
        val imports = ArrayList<AstImportRef>()
        val brackets = if (tokens != null) extractBrackets(tokens) else emptyList()

        if (tokens != null) {
            for (i in 0 until tokens.size) {
                val k = tokens.kindAt(i)
                if (k == HtmlTokenKind.COMMENT) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.COMMENT, "<!-- ... -->", folding)
                } else if (k == HtmlTokenKind.CDATA) {
                    addFoldIfMultiline(doc, tokens.rangeAt(i), AstFoldingKind.REGION, "<![CDATA[...]]>", folding)
                }
            }
        }

        if (program != null) {
            collectNodes(doc, program.children, outline, imports, folding)
        }

        return AstStructuralInfo(
            foldingRanges = folding,
            bracketPairs = brackets,
            outlineSymbols = outline,
            imports = imports,
            exports = emptyList()
        )
    }

    private fun collectNodes(
        doc: SourceDocument,
        nodes: List<AstNode>,
        outlineOut: MutableList<AstOutlineSymbol>,
        imports: MutableList<AstImportRef>,
        folding: MutableList<AstFoldingRange>
    ) {
        for (node in nodes) {
            when (node) {
                is HtmlAstNode.ProcessingInstructionNode -> {
                    if (node.target.equals("xml-stylesheet", ignoreCase = true) && node.href != null) {
                        imports.add(AstImportRef(node.href, node.range))
                    }
                }
                is HtmlAstNode.ElementNode -> {
                    val lower = node.tagName.lowercase()
                    when (lower) {
                        "link", "use" -> {
                            val href = node.attributeValue("href") ?: node.attributeValue("xlink:href")
                            if (href != null) imports.add(AstImportRef(href, node.range))
                        }
                        "script", "img", "source", "iframe" -> {
                            val src = node.attributeValue("src")
                            if (src != null) imports.add(AstImportRef(src, node.range))
                        }
                    }

                    val childSymbols = ArrayList<AstOutlineSymbol>()
                    collectNodes(doc, node.children, childSymbols, imports, folding)

                    val label = if (node.elementId != null) "${node.tagName}#${node.elementId}" else node.tagName
                    val detailParts = ArrayList<String>()
                    if (node.isSvgElement) detailParts.add("svg")
                    if (node.elementId != null) detailParts.add("id=${node.elementId}")
                    if (node.elementClasses.isNotEmpty()) detailParts.add(".${node.elementClasses.joinToString(".")}")
                    val detail = if (detailParts.isEmpty()) null else detailParts.joinToString(" ")

                    outlineOut.add(
                        AstOutlineSymbol(
                            name = label,
                            detail = detail,
                            kind = AstOutlineSymbolKind.TAG,
                            range = node.range,
                            selectionRange = node.tagNameRange,
                            children = childSymbols
                        )
                    )
                    if (!node.isVoidTag && !node.isSelfClosing) {
                        addFoldIfMultiline(doc, node.range, AstFoldingKind.TAG, "<${node.tagName}>...</${node.tagName}>", folding)
                    }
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
                HtmlTokenKind.TAG_OPEN, HtmlTokenKind.TAG_CLOSE_OPEN -> {
                    if (top == stack.size) stack = stack.copyOf(stack.size shl 1)
                    stack[top++] = i
                }
                HtmlTokenKind.TAG_CLOSE, HtmlTokenKind.TAG_SELF_CLOSE -> {
                    if (top > 0) {
                        val openIdx = stack[--top]
                        pairs.add(AstBracketPair(tokens.rangeAt(openIdx), tokens.rangeAt(i), '<', '>'))
                    }
                }
            }
        }
        return pairs
    }
}
