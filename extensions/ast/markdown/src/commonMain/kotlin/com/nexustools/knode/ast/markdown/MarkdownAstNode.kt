package com.nexustools.knode.ast.markdown

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for CommonMark, GFM, and YAML frontmatter Markdown documents.
 */
sealed class MarkdownAstNode : AstNode {
    data class FrontmatterNode(
        val rawContent: String,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.PACKAGE
    }

    data class HeadingNode(
        val level: Int,
        val text: String,
        val isSetext: Boolean,
        val textRange: TextRange,
        val inlines: List<InlineNode>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.MODULE
    }

    data class FencedCodeBlockNode(
        val language: String?,
        val infoString: String,
        val code: String,
        val fenceChar: Char,
        val fenceLength: Int,
        val codeRange: TextRange,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class IndentedCodeBlockNode(
        val code: String,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class TableNode(
        val headers: List<List<InlineNode>>,
        val alignments: List<TableAlignment>,
        val rows: List<List<List<InlineNode>>>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.STRUCT
    }

    data class ListNode(
        val ordered: Boolean,
        val items: List<ListItemNode>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class ListItemNode(
        val isTask: Boolean,
        val isChecked: Boolean,
        val inlines: List<InlineNode>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    data class BlockquoteNode(
        val children: List<MarkdownAstNode>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class ThematicBreakNode(
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    data class ParagraphNode(
        val inlines: List<InlineNode>,
        override val range: TextRange
    ) : MarkdownAstNode() {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    sealed class InlineNode : MarkdownAstNode() {
        data class TextNode(
            val text: String,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.LITERAL
        }

        data class CodeSpanNode(
            val code: String,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.LITERAL
        }

        data class EmphasisNode(
            val strong: Boolean,
            val children: List<InlineNode>,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.EXPRESSION
        }

        data class StrikethroughNode(
            val children: List<InlineNode>,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.EXPRESSION
        }

        data class LinkNode(
            val label: String,
            val url: String,
            val title: String?,
            val isImage: Boolean,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.IMPORT
        }

        data class AutolinkNode(
            val url: String,
            val isBare: Boolean,
            override val range: TextRange
        ) : InlineNode() {
            override val kind: String get() = AstNodeKind.IMPORT
        }
    }

    enum class TableAlignment {
        NONE,
        LEFT,
        CENTER,
        RIGHT
    }
}
