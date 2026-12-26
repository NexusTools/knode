package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for HTML5, XML, and SVG documents.
 */
sealed interface HtmlAstNode : AstNode {

    data class DoctypeNode(
        val raw: String,
        override val range: TextRange,
        override val kind: String = "Doctype"
    ) : HtmlAstNode

    data class ProcessingInstructionNode(
        val target: String,
        val raw: String,
        val href: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : HtmlAstNode

    data class AttributeNode(
        val name: String,
        val nameRange: TextRange,
        val value: String?,
        val valueRange: TextRange?,
        val quoteStyle: String, // "double", "single", "unquoted", "boolean"
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : HtmlAstNode

    data class ElementNode(
        val tagName: String,
        val tagNameRange: TextRange,
        val namespacePrefix: String?,
        val attributes: List<AttributeNode>,
        val children: List<HtmlAstNode>,
        val isSelfClosing: Boolean,
        val isVoidTag: Boolean,
        val isRawText: Boolean,
        val isSvgElement: Boolean,
        val elementId: String?,
        val elementClasses: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : HtmlAstNode {
        fun attributeValue(name: String): String? =
            attributes.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value
    }

    data class TextNode(
        val text: String,
        val containsEntity: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : HtmlAstNode

    data class CdataNode(
        val content: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : HtmlAstNode

    data class CommentNode(
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : HtmlAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : HtmlAstNode
}
