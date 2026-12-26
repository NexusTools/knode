package com.nexustools.knode.ast.toml

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for TOML 1.0 and 1.1 documents.
 */
sealed class TomlAstNode : AstNode {
    data class TableNode(
        val path: List<String>,
        val isArrayTable: Boolean,
        val headerRange: TextRange,
        val entries: List<KeyValueNode>,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.MODULE
    }

    data class KeyValueNode(
        val keyPath: List<String>,
        val keyRange: TextRange,
        val value: TomlAstNode,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.PROPERTY
    }

    data class InlineTableNode(
        val entries: List<KeyValueNode>,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class ArrayNode(
        val elements: List<TomlAstNode>,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class StringNode(
        val value: String,
        val isLiteral: Boolean,
        val isMultiline: Boolean,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class NumberNode(
        val raw: String,
        val isFloat: Boolean,
        val radix: Int,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class BooleanNode(
        val value: Boolean,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class DateTimeNode(
        val raw: String,
        val kindTag: DateTimeKind,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class CommentNode(
        val text: String,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstNodeKind.COMMENT
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange
    ) : TomlAstNode() {
        override val kind: String get() = AstTokenCategoryFallback.ERROR
    }

    enum class DateTimeKind {
        OFFSET_DATETIME,
        LOCAL_DATETIME,
        LOCAL_DATE,
        LOCAL_TIME
    }

    private object AstTokenCategoryFallback {
        const val ERROR: String = AstNodeKind.ERROR
    }
}
