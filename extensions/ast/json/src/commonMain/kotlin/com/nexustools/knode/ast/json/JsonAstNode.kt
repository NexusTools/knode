package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for JSON, JSONC, and JSON5 documents.
 */
sealed class JsonAstNode : AstNode {
    data class ObjectNode(
        val members: List<MemberNode>,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class MemberNode(
        val key: String,
        val keyRange: TextRange,
        val keyQuoted: Boolean,
        val value: JsonAstNode,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.PROPERTY
    }

    data class ArrayNode(
        val elements: List<JsonAstNode>,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class StringNode(
        val value: String,
        val isSingleQuoted: Boolean,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class NumberNode(
        val raw: String,
        val isHex: Boolean,
        val isSpecial: Boolean,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class BooleanNode(
        val value: Boolean,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class NullNode(
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class CommentNode(
        val text: String,
        val isBlock: Boolean,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.COMMENT
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange
    ) : JsonAstNode() {
        override val kind: String get() = AstNodeKind.ERROR
    }
}
